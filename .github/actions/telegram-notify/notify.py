import asyncio
import html
import os
import sys
from datetime import datetime, timezone
from pathlib import Path
from telethon import TelegramClient
from telethon.sessions import MemorySession
from telethon.tl import functions, types
from telethon.helpers import generate_random_long
from telethon.tl.types import InputRichMessageHTML

MIME_TYPES = {
    ".zip": "application/zip",
    ".apk": "application/vnd.android.package-archive",
    ".sha256": "text/plain",
}


def message_html(kind: str, build_type: str, elapsed_seconds: int, commit_message: str,
                 started_at: datetime) -> str:
    status = '<br><b>Status:</b> <b>FAILED</b>' if kind == "failure" else ""
    duration = f"{elapsed_seconds // 60}m {elapsed_seconds % 60}s"
    title = html.escape(commit_message)
    build_date = started_at.strftime("%Y-%m-%d")
    build_time = started_at.strftime("%H:%M UTC")
    timing = ""
    if kind != "start":
        timing = (
            f"<b>Workflow duration:</b> {duration}<br><br>"
        )
    fields = (
        f"<b>Type:</b> <code>{html.escape(build_type)}</code>{status}<br>"
        f"<b>Build date:</b> {build_date}<br>"
        f"<b>Build time:</b> {build_time}<br><br>"
        f"{timing}"
        f"<details><summary>Commit message</summary>{title}</details>"
    )
    return fields


def sent_message_id(result) -> int:
    for update in result.updates:
        if isinstance(update, types.UpdateNewMessage):
            return update.message.id
        if isinstance(update, types.UpdateShortSentMessage):
            return update.id
        if isinstance(update, types.UpdateMessageID):
            return update.id
    raise RuntimeError("Telegram response did not include the sent message ID")


async def send(client: TelegramClient, chat_id: str, kind: str, text: str,
               zip_path: str = "", delete_message_id: str = "",
               commit_url: str = "", workflow_url: str = "",
               apk_path: str = "", sha_path: str = "") -> int | None:
    if kind not in {"start", "complete", "failure"}:
        raise ValueError(f"Unsupported notification type: {kind}")
    if kind == "complete" and (not zip_path or not Path(zip_path).is_file()):
        print(f"ZIP not found at: {zip_path}, skipping", file=sys.stderr)
        return None

    chat_id = int(chat_id)
    peer = await client.get_input_entity(chat_id)
    blocks = []
    files = []
    if kind == "complete":
        attachments = [(zip_path, Path(zip_path).name, "archive")]
        if apk_path and Path(apk_path).is_file():
            attachments.append((apk_path, "auriya.apk", "apk"))
        if sha_path and Path(sha_path).is_file():
            attachments.append((sha_path, Path(sha_path).name, "sha"))
        for path, name, file_id in attachments:
            uploaded = await client.upload_file(path)
            media = await client(functions.messages.UploadMediaRequest(
                peer=peer,
                media=types.InputMediaUploadedDocument(
                    file=uploaded,
                    mime_type=MIME_TYPES.get(Path(path).suffix.lower(), "application/octet-stream"),
                    attributes=[types.DocumentAttributeFilename(name)],
                ),
            ))
            document = media.document
            blocks.append(f'<tg-document src="tg://document?id={file_id}"></tg-document>')
            files.append(types.InputRichFileDocument(
                id=file_id,
                document=types.InputDocument(
                    id=document.id,
                    access_hash=document.access_hash,
                    file_reference=document.file_reference,
                ),
            ))
    if blocks:
        text = "\n".join(blocks) + "\n" + text
        rich = InputRichMessageHTML(text, files=files)
    else:
        rich = InputRichMessageHTML(text)
    if delete_message_id:
        try:
            await client.delete_messages(chat_id, [int(delete_message_id)])
        except (ValueError, TypeError):
            raise ValueError("delete_message_id must be an integer")
        except Exception as exc:
            print(f"Could not delete start message: {exc}", file=sys.stderr)
    result = await client(functions.messages.SendMessageRequest(
        peer=peer,
        message="",
        random_id=generate_random_long(),
        rich_message=rich,
        reply_markup=types.ReplyInlineMarkup(rows=[types.KeyboardInlineButtonRow(buttons=[
            types.KeyboardInlineButton(text="See commit", type=types.InlineButtonTypeUrl(url=commit_url)),
            types.KeyboardInlineButton(text="Open workflow", type=types.InlineButtonTypeUrl(url=workflow_url)),
        ])]),
        no_webpage=True,
    ))
    message_id = sent_message_id(result)

    return message_id


async def main() -> None:
    api_id = int(os.environ["TG_API_ID"])
    api_hash = os.environ["TG_API_HASH"]
    token = os.environ["BOT_TOKEN"]
    chat_id = os.environ["CHAT_ID"]
    kind = os.environ["NOTIFY_TYPE"]
    client = TelegramClient(MemorySession(), api_id, api_hash)
    await client.start(bot_token=token)
    try:
        delete_message_id = os.getenv("DELETE_MSG_ID", "")
        if kind == "start":
            started_at = datetime.now(timezone.utc)
            elapsed_seconds = 0
        else:
            started_at = datetime.fromisoformat(os.environ["RUN_STARTED_AT"].replace("Z", "+00:00"))
            elapsed_seconds = int((datetime.now(timezone.utc) - started_at).total_seconds())
        commit_message = os.getenv("COMMIT_MSG", "CI Build")
        text = message_html(
            kind, os.getenv("BUILD_TYPE", "Build"), elapsed_seconds,
            commit_message, started_at,
        )
        message_id = await send(
            client, chat_id, kind, text, os.getenv("ZIP_PATH", ""),
            delete_message_id, os.getenv("COMMIT_URL", ""),
            os.getenv("WORKFLOW_URL", ""), os.getenv("APK_PATH", ""),
            os.getenv("SHA_PATH", ""),
        )
    finally:
        await client.disconnect()
    if message_id is not None:
        print(f"message_id={message_id}")
        output = os.getenv("GITHUB_OUTPUT")
        if output:
            with open(output, "a", encoding="utf-8") as file:
                file.write(f"message_id={message_id}\n")
                if kind == "start":
                    file.write(f"started_at={started_at.isoformat()}\n")


if __name__ == "__main__":
    asyncio.run(main())
