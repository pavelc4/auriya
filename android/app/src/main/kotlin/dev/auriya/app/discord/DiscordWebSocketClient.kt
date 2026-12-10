package dev.auriya.app.discord

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

internal object Rfc6455Codec {
    private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

    const val OP_CONTINUATION = 0x0
    const val OP_TEXT = 0x1
    const val OP_CLOSE = 0x8
    const val OP_PING = 0x9
    const val OP_PONG = 0xA

    data class Frame(
        val fin: Boolean,
        val opcode: Int,
        val payload: ByteArray,
    )

    fun computeAcceptKey(secWebSocketKey: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest((secWebSocketKey + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
        return Base64.getEncoder().encodeToString(digest)
    }

    fun writeClientFrame(
        out: OutputStream,
        opcode: Int,
        payload: ByteArray,
        maskKey: ByteArray,
    ) {
        val len = payload.size
        val headerSize =
            when {
                len <= 125 -> 6
                len <= 65535 -> 8
                else -> 14
            }
        val frame = ByteArray(headerSize + len)
        frame[0] = (0x80 or (opcode and 0x0F)).toByte()
        var pos = 2
        when {
            len <= 125 -> frame[1] = (0x80 or len).toByte()
            len <= 65535 -> {
                frame[1] = (0x80 or 126).toByte()
                frame[2] = ((len ushr 8) and 0xFF).toByte()
                frame[3] = (len and 0xFF).toByte()
                pos = 4
            }
            else -> {
                frame[1] = (0x80 or 127).toByte()
                val len64 = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    frame[pos++] = ((len64 ushr shift) and 0xFFL).toByte()
                }
            }
        }
        System.arraycopy(maskKey, 0, frame, pos, 4)
        pos += 4
        for (i in 0 until len) {
            frame[pos + i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
        }
        synchronized(out) {
            out.write(frame)
            out.flush()
        }
    }

    fun readServerFrame(input: InputStream): Frame {
        val din = input as? DataInputStream ?: DataInputStream(input)
        val b0 = din.readUnsignedByte()
        val b1 = din.readUnsignedByte()
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()
        if (length == 126L) {
            length = din.readUnsignedShort().toLong()
        } else if (length == 127L) {
            length = din.readLong()
        }
        if (length < 0 || length > 4L * 1024L * 1024L) {
            throw IOException("Invalid WebSocket frame length: $length")
        }
        val mask =
            if (masked) {
                ByteArray(4).also { din.readFully(it) }
            } else {
                null
            }
        val payload = ByteArray(length.toInt())
        if (payload.isNotEmpty()) {
            din.readFully(payload)
            if (mask != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                }
            }
        }
        return Frame(fin = fin, opcode = opcode, payload = payload)
    }

    fun parseClosePayload(payload: ByteArray): Pair<Int, String> {
        if (payload.size < 2) return 1005 to ""
        val code = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
        val reason =
            if (payload.size > 2) {
                String(payload, 2, payload.size - 2, StandardCharsets.UTF_8)
            } else {
                ""
            }
        return code to reason
    }
}

/**
 * Lightweight RFC 6455 TLS WebSocket client over [SSLSocket] avoiding external networking deps.
 */
internal class DiscordWebSocketClient(
    private val url: String,
    private val onText: (String) -> Unit,
    private val onClosed: (code: Int, reason: String) -> Unit,
    private val onFailure: (Throwable) -> Unit,
) {
    private val rng = SecureRandom()
    private val writeLock = Any()
    private val closed = AtomicBoolean(false)

    @Volatile private var socket: SSLSocket? = null
    @Volatile private var output: OutputStream? = null

    fun connectAsync() {
        thread(name = "auriya-discord-ws", isDaemon = true) {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            } catch (_: Throwable) {
            }
            try {
                openAndLoop()
            } catch (e: EOFException) {
                finishClose(1006, "eof")
            } catch (t: Throwable) {
                if (!closed.get()) {
                    onFailure(t)
                    finishClose(1006, t.message ?: "error")
                }
            }
        }
    }

    fun sendText(text: String): Boolean {
        if (closed.get()) return false
        val out = output ?: return false
        return runCatching {
            val mask = ByteArray(4).also(rng::nextBytes)
            synchronized(writeLock) {
                Rfc6455Codec.writeClientFrame(
                    out = out,
                    opcode = Rfc6455Codec.OP_TEXT,
                    payload = text.toByteArray(StandardCharsets.UTF_8),
                    maskKey = mask,
                )
            }
            true
        }.getOrElse {
            false
        }
    }

    fun close(code: Int = 1000, reason: String = "") {
        if (!closed.compareAndSet(false, true)) return
        val out = output
        if (out != null) {
            try {
                val reasonBytes = reason.toByteArray(StandardCharsets.UTF_8)
                val payload =
                    ByteBuffer.allocate(2 + reasonBytes.size)
                        .putShort(code.toShort())
                        .put(reasonBytes)
                        .array()
                val mask = ByteArray(4).also(rng::nextBytes)
                synchronized(writeLock) {
                    Rfc6455Codec.writeClientFrame(out, Rfc6455Codec.OP_CLOSE, payload, mask)
                }
            } catch (_: Throwable) {
            }
        }
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        socket = null
        output = null
        onClosed(code, reason)
    }

    private fun openAndLoop() {
        val uri = URI(url)
        val host = uri.host ?: throw IOException("Missing WebSocket host")
        val port = if (uri.port > 0) uri.port else 443
        val path =
            buildString {
                append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
                if (!uri.rawQuery.isNullOrEmpty()) {
                    append('?').append(uri.rawQuery)
                }
            }

        val sslSocket =
            (SSLSocketFactory.getDefault().createSocket(host, port) as SSLSocket).apply {
                soTimeout = 90_000
                sslParameters =
                    sslParameters.apply {
                        serverNames = listOf(SNIHostName(host))
                    }
                startHandshake()
            }
        socket = sslSocket
        val out = sslSocket.outputStream
        output = out
        val input = DataInputStream(BufferedInputStream(sslSocket.inputStream, 16 * 1024))

        val keyBytes = ByteArray(16).also(rng::nextBytes)
        val key = Base64.getEncoder().encodeToString(keyBytes)
        val handshake =
            buildString {
                append("GET ").append(path).append(" HTTP/1.1\r\n")
                append("Host: ").append(host).append("\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("User-Agent: Auriya-Android/2.2\r\n\r\n")
            }
        synchronized(writeLock) {
            out.write(handshake.toByteArray(StandardCharsets.US_ASCII))
            out.flush()
        }

        val expectedAccept = Rfc6455Codec.computeAcceptKey(key)
        val statusLine = readHttpLine(input) ?: throw IOException("Empty handshake response")
        if (!statusLine.startsWith("HTTP/1.1 101")) {
            throw IOException("Unexpected WebSocket status: $statusLine")
        }
        var acceptHeader: String? = null
        while (true) {
            val line = readHttpLine(input) ?: throw IOException("Truncated handshake headers")
            if (line.isEmpty()) break
            if (line.startsWith("Sec-WebSocket-Accept:", ignoreCase = true)) {
                acceptHeader = line.substringAfter(':').trim()
            }
        }
        if (acceptHeader != expectedAccept) {
            throw IOException("Mismatched Sec-WebSocket-Accept header")
        }

        var fragmentBuffer: ByteArrayOutputStream? = null
        while (!closed.get()) {
            val frame = Rfc6455Codec.readServerFrame(input)
            when (frame.opcode) {
                Rfc6455Codec.OP_TEXT, Rfc6455Codec.OP_CONTINUATION -> {
                    val buf = fragmentBuffer
                    if (buf != null || !frame.fin) {
                        val activeBuf = buf ?: ByteArrayOutputStream(frame.payload.size * 2).also { fragmentBuffer = it }
                        activeBuf.write(frame.payload)
                        if (frame.fin) {
                            val message = activeBuf.toString(StandardCharsets.UTF_8.name())
                            fragmentBuffer = null
                            onText(message)
                        }
                    } else {
                        onText(String(frame.payload, StandardCharsets.UTF_8))
                    }
                }
                Rfc6455Codec.OP_PING -> {
                    val mask = ByteArray(4).also(rng::nextBytes)
                    synchronized(writeLock) {
                        Rfc6455Codec.writeClientFrame(out, Rfc6455Codec.OP_PONG, frame.payload, mask)
                    }
                }
                Rfc6455Codec.OP_CLOSE -> {
                    val (closeCode, closeReason) = Rfc6455Codec.parseClosePayload(frame.payload)
                    finishClose(closeCode, closeReason)
                    return
                }
            }
        }
    }

    private fun finishClose(code: Int, reason: String) {
        if (!closed.compareAndSet(false, true)) return
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        socket = null
        output = null
        onClosed(code, reason)
    }

    private fun readHttpLine(input: InputStream): String? {
        val sb = StringBuilder()
        var prevCr = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (prevCr && sb.isNotEmpty()) sb.setLength(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
            prevCr = b == '\r'.code
        }
    }
}
