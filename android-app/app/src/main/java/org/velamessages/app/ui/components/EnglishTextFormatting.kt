package org.velamessages.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType

/**
 * English sentence capitalization & grammar-aware input helper for message composers.
 *
 * Works alongside native IME [KeyboardCapitalization.Sentences] so that:
 * 1. The first letter of a message is capitalized.
 * 2. The first letter after sentence-ending punctuation (`.`, `!`, `?` + whitespace) or a newline is capitalized.
 * 3. Standalone English pronoun `i` (followed by whitespace, apostrophe, or punctuation) becomes `I` (`I `, `I'm`, `I've`, `I'll`, `I'd`).
 * 4. URLs, email addresses, decimals, and common English abbreviations (`Dr.`, `Mr.`, `e.g.`, `i.e.`, `etc.`) are never mangled.
 */
object EnglishTextFormatting {

    val sentenceKeyboardOptions: KeyboardOptions = KeyboardOptions(
        capitalization = KeyboardCapitalization.Sentences,
        autoCorrectEnabled = true,
        keyboardType = KeyboardType.Text
    )

    val wordsKeyboardOptions: KeyboardOptions = KeyboardOptions(
        capitalization = KeyboardCapitalization.Words,
        autoCorrectEnabled = true,
        keyboardType = KeyboardType.Text
    )

    private val COMMON_ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "ave", "blvd",
        "vs", "etc", "e.g", "i.e", "fig", "no", "dept", "est", "inc", "ltd", "co", "approx"
    )

    private const val OPENING_PUNCTUATION = "\"'([{“‘"
    private const val CLOSING_PUNCTUATION = "\"')]}”’"
    private const val PRONOUN_I_FOLLOWERS = "'’.,!?;:)\"]”"

    /**
     * Returns true when a lowercase letter at [index] in [text] sits at the start of an English
     * sentence (start of message, start of a new line, or after `.`/`!`/`?` + whitespace,
     * excluding common abbreviations and non-spaced domains/decimals).
     */
    fun shouldCapitalizeAt(text: CharSequence, index: Int): Boolean {
        if (index !in text.indices) return false
        var i = index - 1
        var hadWhitespace = false

        while (i >= 0) {
            val ch = text[i]
            if (ch == '\n' || ch == '\r') {
                return true
            }
            if (ch == ' ' || ch == '\t') {
                hadWhitespace = true
                i--
                continue
            }
            if (ch in OPENING_PUNCTUATION) {
                i--
                continue
            }
            break
        }

        // Start of message (only leading whitespace or opening quotes/brackets before index)
        if (i < 0) return true

        // Sentence-ending punctuation must be separated from the next word by whitespace
        // (so URLs like example.com, emails, and decimals like 4.50 are never capitalized)
        if (!hadWhitespace) return false

        while (i >= 0 && text[i] in CLOSING_PUNCTUATION) {
            i--
        }
        if (i < 0) return false

        val punct = text[i]
        if (punct == '!' || punct == '?') return true
        if (punct != '.') return false

        // Check if the period closes a common English abbreviation (e.g. "Dr.", "e.g.", "etc.")
        var tokenStart = i - 1
        while (tokenStart >= 0 && (text[tokenStart].isLetterOrDigit() || text[tokenStart] == '.')) {
            tokenStart--
        }
        val token = text.subSequence(tokenStart + 1, i).toString().lowercase()
        if (token in COMMON_ABBREVIATIONS) return false

        return true
    }

    /**
     * Returns true if the token starting at [startIndex] looks like a URL or domain/email
     * (e.g. `example.com`, `www.site.org`, `user@host.com`) that should stay lowercase.
     */
    fun looksLikeDomainOrIdentifier(text: CharSequence, startIndex: Int): Boolean {
        var end = startIndex
        while (end < text.length && !text[end].isWhitespace()) {
            end++
        }
        val token = text.subSequence(startIndex, end).toString()
        if (token.length <= 1) return false
        if (token.contains("://") || token.contains("@")) return true
        val dotIdx = token.indexOf('.')
        // e.g. "example.com" (letter/digit immediately after dot) vs "hello." (sentence period at end)
        return dotIdx > 0 && dotIdx < token.lastIndex && token[dotIdx + 1].isLetterOrDigit()
    }

    /**
     * Pure string-level helper matching [EnglishSentenceInputTransformation] for incremental typing
     * or bulk word commits (used in unit tests and non-Buffer paths).
     */
    fun applyIncrementalEdit(previous: String, appended: String): String {
        if (appended.isEmpty()) return previous
        val sb = StringBuilder(previous)
        val start = sb.length
        sb.append(appended)
        applyToRange(sb, start, sb.length)
        return sb.toString()
    }

    internal fun applyToRange(sb: StringBuilder, rangeStart: Int, rangeEnd: Int) {
        if (rangeStart >= rangeEnd) return
        val inserted = sb.substring(rangeStart, rangeEnd)
        if (inserted.contains("://") || inserted.contains("@")) return

        val safeEnd = rangeEnd.coerceAtMost(sb.length)
        for (idx in rangeStart until safeEnd) {
            val ch = sb[idx]
            // 1. Capitalize standalone English pronoun "i" when followed by whitespace, apostrophe, or punctuation
            if (ch.isWhitespace() || ch in PRONOUN_I_FOLLOWERS) {
                val iPos = idx - 1
                if (iPos >= 0 && sb[iPos] == 'i') {
                    val beforeI = if (iPos > 0) sb[iPos - 1] else null
                    if (beforeI == null || beforeI.isWhitespace() || beforeI in OPENING_PUNCTUATION) {
                        sb.setCharAt(iPos, 'I')
                    }
                }
            }
            // 2. Capitalize lowercase letters at sentence boundaries within the newly inserted range
            if (ch.isLowerCase() &&
                shouldCapitalizeAt(sb, idx) &&
                !looksLikeDomainOrIdentifier(sb, idx)
            ) {
                sb.setCharAt(idx, ch.uppercaseChar())
            }
        }
    }
}

/**
 * Jetpack Compose [InputTransformation] applying English sentence capitalization rules
 * and standalone pronoun `I` capitalization while preserving cursor position and respecting
 * URLs, emails, abbreviations, and user deletions.
 */
object EnglishSentenceInputTransformation : InputTransformation {

    override val keyboardOptions: KeyboardOptions = EnglishTextFormatting.sentenceKeyboardOptions

    @OptIn(ExperimentalFoundationApi::class)
    override fun TextFieldBuffer.transformInput() {
        if (changes.changeCount != 1) return
        val range = changes.getRange(0)
        if (range.length <= 0) return

        val savedSelection = selection
        val currentText = asCharSequence()
        val inserted = currentText.subSequence(range.start, range.end).toString()
        if (inserted.contains("://") || inserted.contains("@")) return

        var modified = false
        val safeEnd = range.end.coerceAtMost(currentText.length)
        for (idx in range.start until safeEnd) {
            val text = asCharSequence()
            if (idx >= text.length) break
            val ch = text[idx]

            // 1. Standalone English pronoun "i" -> "I" when followed by whitespace, apostrophe, or punctuation
            if (ch.isWhitespace() || ch in "'’.,!?;:)\"]”") {
                val iPos = idx - 1
                if (iPos >= 0 && text[iPos] == 'i') {
                    val beforeI = if (iPos > 0) text[iPos - 1] else null
                    if (beforeI == null || beforeI.isWhitespace() || beforeI in "\"'([{“‘") {
                        replace(iPos, iPos + 1, "I")
                        modified = true
                    }
                }
            }

            // 2. Capitalize lowercase letter at start of message, after [.!?] + space, or after newline
            val afterPronoun = asCharSequence()
            if (idx < afterPronoun.length) {
                val curr = afterPronoun[idx]
                if (curr.isLowerCase() &&
                    EnglishTextFormatting.shouldCapitalizeAt(afterPronoun, idx) &&
                    !EnglishTextFormatting.looksLikeDomainOrIdentifier(afterPronoun, idx)
                ) {
                    replace(idx, idx + 1, curr.uppercase())
                    modified = true
                }
            }
        }

        if (modified) {
            selection = savedSelection
        }
    }
}
