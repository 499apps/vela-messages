package org.velamessages.app.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

const val MESSAGE_LINK_TAG = "VELA_URL"

data class MessageLinkSpan(
    val start: Int,
    val end: Int,
    val displayText: String,
    val normalizedUrl: String
)

private val MESSAGE_URL_REGEX = Regex(
    pattern = """(https?://[^\s<>"]+)|((?<![@\w])www\.[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+(?:/[^\s<>"]*)?)|((?<![@\w/])(?:[a-zA-Z0-9-]+\.)+(?:com|org|net|edu|gov|io|co|app|dev|ai|gg|gl|ly|me|tv|uk|ca|de|fr|jp|in|be|info|biz|xyz)(?:/[^\s<>"]*)?(?![\w@]))""",
    options = setOf(RegexOption.IGNORE_CASE)
)

private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', ':', '!', '?', '\'', '"', ']', '}', '>')

/**
 * Extracts clickable HTTP/HTTPS URLs, `www.` addresses, and bare domain links from [text].
 * Trims trailing sentence punctuation while keeping balanced parentheses (e.g., Wikipedia URLs),
 * and skips email addresses (`support@499apps.com`) and version labels (`v1.2.28`).
 */
fun extractMessageLinks(text: String): List<MessageLinkSpan> {
    if (text.isEmpty()) return emptyList()
    val results = mutableListOf<MessageLinkSpan>()
    var lastEnd = 0
    for (match in MESSAGE_URL_REGEX.findAll(text)) {
        val rawStart = match.range.first
        var rawEnd = match.range.last + 1
        if (rawStart < lastEnd) continue

        // Trim trailing sentence punctuation and unmatched closing parentheses
        while (rawEnd > rawStart) {
            val ch = text[rawEnd - 1]
            if (ch in TRAILING_PUNCTUATION) {
                rawEnd--
            } else if (ch == ')') {
                val slice = text.substring(rawStart, rawEnd)
                val openCount = slice.count { it == '(' }
                val closeCount = slice.count { it == ')' }
                if (closeCount > openCount) rawEnd-- else break
            } else {
                break
            }
        }
        if (rawEnd <= rawStart) continue

        // Guard against matching the domain part of an email address (e.g., user@example.com)
        if (rawStart > 0 && text[rawStart - 1] == '@') continue

        val display = text.substring(rawStart, rawEnd)
        val normalized = if (display.startsWith("http://", ignoreCase = true) ||
            display.startsWith("https://", ignoreCase = true)
        ) {
            display
        } else {
            "https://$display"
        }
        results.add(
            MessageLinkSpan(
                start = rawStart,
                end = rawEnd,
                displayText = display,
                normalizedUrl = normalized
            )
        )
        lastEnd = rawEnd
    }
    return results
}

/**
 * Returns an [AnnotatedString] where every extracted link is underlined, colored with [linkColor],
 * and annotated under [MESSAGE_LINK_TAG].
 */
fun buildLinkifiedMessageText(text: String, linkColor: Color): AnnotatedString {
    val links = extractMessageLinks(text)
    if (links.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        for (link in links) {
            addStyle(
                style = SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                    fontWeight = FontWeight.Medium
                ),
                start = link.start,
                end = link.end
            )
            addStringAnnotation(
                tag = MESSAGE_LINK_TAG,
                annotation = link.normalizedUrl,
                start = link.start,
                end = link.end
            )
        }
    }
}

/**
 * Renders message bubble text with individually clickable, underlined links while preserving
 * parent bubble gestures (tap non-link -> details, double-tap -> text selection, long-press -> reactions).
 */
@Composable
fun ClickableMessageText(
    text: String,
    textColor: Color,
    linkColor: Color,
    style: TextStyle,
    onOpenUrl: (String) -> Unit,
    onNonLinkTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val links = remember(text) { extractMessageLinks(text) }
    val annotated = remember(text, linkColor) { buildLinkifiedMessageText(text, linkColor) }

    if (links.isEmpty()) {
        Text(
            text = text,
            color = textColor,
            style = style,
            modifier = modifier
        )
        return
    }

    var layoutResult by remember(annotated) { mutableStateOf<TextLayoutResult?>(null) }

    Text(
        text = annotated,
        color = textColor,
        style = style,
        onTextLayout = { layoutResult = it },
        modifier = modifier
            .semantics {
                customActions = links.map { span ->
                    CustomAccessibilityAction(label = "Open ${span.displayText}") {
                        onOpenUrl(span.normalizedUrl)
                        true
                    }
                }
            }
            .pointerInput(annotated, onOpenUrl, onNonLinkTap, onDoubleTap, onLongPress) {
                detectTapGestures(
                    onTap = { pos ->
                        val layout = layoutResult
                        val url = if (layout != null && text.isNotEmpty()) {
                            val line = layout.getLineForVerticalPosition(pos.y)
                            if (pos.x in layout.getLineLeft(line)..layout.getLineRight(line)) {
                                val rawOffset = layout.getOffsetForPosition(pos)
                                val hitOffset = rawOffset.coerceIn(0, text.lastIndex)
                                annotated.getStringAnnotations(MESSAGE_LINK_TAG, hitOffset, hitOffset)
                                    .firstOrNull()?.item
                                    ?: if (rawOffset >= text.length) {
                                        annotated.getStringAnnotations(
                                            MESSAGE_LINK_TAG,
                                            (rawOffset - 1).coerceAtLeast(0),
                                            (rawOffset - 1).coerceAtLeast(0)
                                        ).firstOrNull()?.item
                                    } else null
                            } else null
                        } else null

                        if (url != null) {
                            onOpenUrl(url)
                        } else {
                            onNonLinkTap()
                        }
                    },
                    onDoubleTap = { onDoubleTap() },
                    onLongPress = { onLongPress() }
                )
            }
    )
}
