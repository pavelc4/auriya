package dev.auriya.app.ui.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.auriya.app.data.update.isSafeGithubUrl

private sealed interface ReleaseMdBlock {
    data class Heading(
        val level: Int,
        val text: String,
    ) : ReleaseMdBlock

    data class Paragraph(
        val text: String,
    ) : ReleaseMdBlock

    data class Bullet(
        val marker: String,
        val text: String,
        val indent: Int,
    ) : ReleaseMdBlock

    data class Quote(
        val text: String,
    ) : ReleaseMdBlock

    data class Code(
        val text: String,
    ) : ReleaseMdBlock

    data object Rule : ReleaseMdBlock
}

private val HTML_COMMENT_REGEX = Regex("<!--.*?-->")
private val HTML_TAG_REGEX = Regex("</?[a-zA-Z][^>]*>")
private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.*?)\s*#*\s*$""")
private val BULLET_REGEX = Regex("""^(\s*)[-*+]\s+(?:\[[ xX]]\s+)?(.*)$""")
private val NUMBERED_REGEX = Regex("""^(\s*)(\d+[.)])\s+(.*)$""")
private val RULE_REGEX = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")
private val FENCE_REGEX = Regex("""^\s*(```|~~~)""")
private val INLINE_TOKEN_REGEX = Regex("""(`[^`\n]+`|\*\*[^*\n]+\*\*|__[^_\n]+__|\[[^\]\n]+]\([^)\s]+\))""")

@Composable
fun ReleaseNotesContent(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { parseReleaseMarkdown(markdown) }
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    val strongColor = MaterialTheme.colorScheme.onSurface
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is ReleaseMdBlock.Heading -> {
                    val style =
                        when {
                            block.level <= 2 -> MaterialTheme.typography.titleSmall
                            else -> MaterialTheme.typography.labelLarge
                        }
                    Text(
                        text = buildInlineMarkdown(block.text, strongColor, linkColor, codeBg),
                        style = style,
                        fontWeight = FontWeight.Bold,
                        color = strongColor,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                is ReleaseMdBlock.Paragraph -> {
                    Text(
                        text = buildInlineMarkdown(block.text, strongColor, linkColor, codeBg),
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                }

                is ReleaseMdBlock.Bullet -> {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(start = (block.indent * 12).dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = block.marker,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = strongColor,
                        )
                        Text(
                            text = buildInlineMarkdown(block.text, strongColor, linkColor, codeBg),
                            style = MaterialTheme.typography.bodyMedium,
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is ReleaseMdBlock.Quote -> {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(codeBg)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = buildInlineMarkdown(block.text, strongColor, linkColor, codeBg),
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor,
                        )
                    }
                }

                is ReleaseMdBlock.Code -> {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(codeBg)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = block.text,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = strongColor,
                        )
                    }
                }

                ReleaseMdBlock.Rule -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
    }
}

private fun parseReleaseMarkdown(markdown: String): List<ReleaseMdBlock> {
    val blocks = mutableListOf<ReleaseMdBlock>()
    val paragraph = StringBuilder()

    fun flushParagraph() {
        val text = paragraph.toString().trim()
        if (text.isNotEmpty()) blocks += ReleaseMdBlock.Paragraph(text)
        paragraph.clear()
    }

    val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').lines()
    var index = 0
    while (index < lines.size) {
        val raw = lines[index]
        if (FENCE_REGEX.containsMatchIn(raw)) {
            flushParagraph()
            val code = StringBuilder()
            index++
            while (index < lines.size && !FENCE_REGEX.containsMatchIn(lines[index])) {
                if (code.isNotEmpty()) code.append('\n')
                code.append(lines[index])
                index++
            }
            if (code.isNotEmpty()) {
                blocks += ReleaseMdBlock.Code(code.toString())
            }
            index++
            continue
        }

        val cleaned =
            raw
                .replace(HTML_COMMENT_REGEX, "")
                .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), " ")
                .replace(HTML_TAG_REGEX, "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")

        when {
            cleaned.isBlank() -> flushParagraph()
            RULE_REGEX.matches(cleaned) -> {
                flushParagraph()
                blocks += ReleaseMdBlock.Rule
            }
            HEADING_REGEX.matches(cleaned) -> {
                flushParagraph()
                val match = HEADING_REGEX.find(cleaned)!!
                blocks += ReleaseMdBlock.Heading(match.groupValues[1].length, match.groupValues[2].trim())
            }
            BULLET_REGEX.matches(cleaned) -> {
                flushParagraph()
                val match = BULLET_REGEX.find(cleaned)!!
                val indent = (match.groupValues[1].length / 2).coerceAtMost(3)
                blocks += ReleaseMdBlock.Bullet("•", match.groupValues[2].trim(), indent)
            }
            NUMBERED_REGEX.matches(cleaned) -> {
                flushParagraph()
                val match = NUMBERED_REGEX.find(cleaned)!!
                val indent = (match.groupValues[1].length / 2).coerceAtMost(3)
                blocks += ReleaseMdBlock.Bullet(match.groupValues[2], match.groupValues[3].trim(), indent)
            }
            cleaned.trimStart().startsWith(">") -> {
                flushParagraph()
                blocks += ReleaseMdBlock.Quote(cleaned.trimStart().removePrefix(">").trim())
            }
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(cleaned.trim())
            }
        }
        index++
    }
    flushParagraph()
    return blocks
}

private fun buildInlineMarkdown(
    text: String,
    strongColor: Color,
    linkColor: Color,
    codeBg: Color,
): AnnotatedString =
    buildAnnotatedString {
        var cursor = 0
        for (match in INLINE_TOKEN_REGEX.findAll(text)) {
            if (match.range.first > cursor) {
                append(text.substring(cursor, match.range.first))
            }
            val token = match.value
            when {
                token.startsWith("`") && token.endsWith("`") -> {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBg,
                            color = strongColor,
                        ),
                    ) {
                        append(token.substring(1, token.length - 1))
                    }
                }
                (token.startsWith("**") && token.endsWith("**")) ||
                    (token.startsWith("__") && token.endsWith("__")) -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = strongColor)) {
                        append(token.substring(2, token.length - 2))
                    }
                }
                token.startsWith("[") -> {
                    val split = token.indexOf("](")
                    if (split > 0) {
                        val label = token.substring(1, split)
                        val url = token.substring(split + 2, token.length - 1)
                        if (isSafeGithubUrl(url)) {
                            withLink(
                                LinkAnnotation.Url(
                                    url = url,
                                    styles =
                                        TextLinkStyles(
                                            style =
                                                SpanStyle(
                                                    color = linkColor,
                                                    textDecoration = TextDecoration.Underline,
                                                ),
                                        ),
                                ),
                            ) {
                                append(label)
                            }
                        } else {
                            append(label)
                        }
                    } else {
                        append(token)
                    }
                }
                else -> append(token)
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            append(text.substring(cursor))
        }
    }
