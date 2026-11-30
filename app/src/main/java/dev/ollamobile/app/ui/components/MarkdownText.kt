package dev.ollamobile.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ollamobile.app.ui.theme.AppType
import dev.ollamobile.app.ui.theme.Black
import dev.ollamobile.app.ui.theme.BlueLight
import dev.ollamobile.app.ui.theme.Border
import dev.ollamobile.app.ui.theme.White

private sealed class Block {
    data class Heading(val text: String, val level: Int) : Block()
    data class Paragraph(val text: String) : Block()
    data class ListItem(val text: String) : Block()
    data class CodeBlock(val code: String) : Block()
}

private fun parseToBlocks(md: String): List<Block> {
    val blocks = mutableListOf<Block>()
    val lines = md.split("\n")
    var i = 0
    var inCode = false
    val codeLines = StringBuilder()
    while (i < lines.size) {
        val line = lines[i]
        when {
            line.trimStart().startsWith("```") -> {
                if (inCode) {
                    blocks += Block.CodeBlock(codeLines.toString().trimEnd())
                    codeLines.setLength(0)
                    inCode = false
                } else {
                    inCode = true
                }
            }
            inCode -> codeLines.append(line).append('\n')
            line.trimStart().startsWith("#") -> {
                val hash = line.takeWhile { it == '#' }.length
                blocks += Block.Heading(line.trim().removePrefix("#").trim().removePrefix("#").trim(), hash)
            }
            line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") ->
                blocks += Block.ListItem(line.trim().removePrefix("-").removePrefix("*").trim())
            line.isBlank() -> Unit
            else -> blocks += Block.Paragraph(line.trim())
        }
        i++
    }
    if (inCode && codeLines.isNotEmpty()) {
        blocks += Block.CodeBlock(codeLines.toString().trimEnd())
    }
    return blocks
}

private fun AnnotatedString.Builder.appendInlineSpans(
    text: String,
    uriHandler: (String) -> Unit,
) {
    // inline code `x`, bold **x**, links [t](u)
    val codeRegex = Regex("`([^`]+)`")
    val boldRegex = Regex("\\*\\*([^*]+)\\*\\*")
    val linkRegex = Regex("\\[([^\\]]+)\\]\\(([^)]+)\\)")

    var pos = 0
    val events = mutableListOf<Triple<Int, Int, String>>() // start, end, kind("c","b","l")
    for (m in linkRegex.findAll(text)) events += Triple(m.range.first, m.range.last + 1, "l")
    for (m in codeRegex.findAll(text)) events += Triple(m.range.first, m.range.last + 1, "c")
    for (m in boldRegex.findAll(text)) events += Triple(m.range.first, m.range.last + 1, "b")
    events.sortBy { it.first }

    for (e in events) {
        if (e.first > pos) append(text.substring(pos, e.first))
        val seg = text.substring(e.first, e.second)
        when (e.third) {
            "c" -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = BlueLight)) { append(seg.substring(1, seg.length - 1)) }
            "b" -> withStyle(SpanStyle(color = White)) { append(seg.substring(2, seg.length - 2)) }
            "l" -> {
                val label = seg.substringBeforeLast("](").removePrefix("[")
                val url = seg.substringAfterLast("(").removeSuffix(")")
                appendLink(url, label) { uriHandler(url) }
            }
        }
        pos = e.second
    }
    if (pos < text.length) append(text.substring(pos))
}

/**
 * Minimal Markdown renderer: headings, lists, inline code, bold, links and
 * fenced code blocks (black background, 1 dp Border, mono 12 sp).
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val blocks = androidx.compose.runtime.remember(markdown) { parseToBlocks(markdown) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (block in blocks) {
            when (block) {
                is Block.Heading -> {
                    val style = if (block.level <= 1) AppType.subtitle else AppType.body.copy(color = White)
                    Text(block.text, style = style)
                }
                is Block.ListItem -> {
                    Text(
                        text = "•  ${block.text}",
                        style = AppType.body,
                        color = White,
                    )
                }
                is Block.Paragraph -> {
                    val annotated = buildAnnotatedString {
                        appendInlineSpans(block.text) { url -> uriHandler.openUri(url) }
                    }
                    Text(annotated, style = AppType.body, color = White)
                }
                is Block.CodeBlock -> {
                    Text(
                        text = block.code,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = White,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Black, RoundedCornerShape(10.dp))
                            .border(1.dp, Border, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                    )
                }
            }
        }
    }
}
