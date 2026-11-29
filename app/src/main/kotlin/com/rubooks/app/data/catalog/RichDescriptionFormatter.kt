package com.rubooks.app.data.catalog

enum class DescriptionSpanStyle {
    NORMAL,
    BOLD,
    BOLD_ACCENT,
    ITALIC,
    BULLET_MARKER,
}

data class RichTextToken(
    val text: String,
    val style: DescriptionSpanStyle,
)

/**
 * Parses pre-formatted (or plain fallback) audiobook descriptions into styled tokens:
 * - `**Header:**` / `**Содержание:**` -> BOLD_ACCENT
 * - `**other bold**` -> BOLD
 * - `*italic note*` -> ITALIC
 * - leading `• ` -> BULLET_MARKER (`• `)
 */
object RichDescriptionParser {
    private val KNOWN_LABELS = setOf(
        "издательство", "исполнитель", "исполнители", "переводчик", "перевод",
        "режиссёр", "режиссер", "в ролях", "содержание", "треклист",
        "список произведений", "примечание", "доп. информация",
    )

    private val CLEAN_LABEL_LINE = Regex(
        """^\*\*?\s*(Метка:\s*)?""",
        RegexOption.IGNORE_CASE,
    )

    fun normalizeForDisplay(raw: String): String {
        val cleaned = raw.replace("\r\n", "\n")
            .replace(Regex("""\*\*\s*Метка:\s*""", RegexOption.IGNORE_CASE), "**")
            .lines()
            .filterNot { line ->
                val t = line.trim().lowercase()
                (t.contains(": не указан") || t.contains("— не указан") || t.contains(": отсутствует")) &&
                    (t.startsWith("**") || t.startsWith("переводчик") || t.startsWith("режисс"))
            }
            .joinToString("\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        return cleaned
    }

    fun tokenize(text: String): List<RichTextToken> {
        val normalized = normalizeForDisplay(text)
        if (normalized.isEmpty()) return emptyList()

        val tokens = mutableListOf<RichTextToken>()
        val lines = normalized.split('\n')
        lines.forEachIndexed { lineIdx, rawLine ->
            if (lineIdx > 0) {
                tokens += RichTextToken("\n", DescriptionSpanStyle.NORMAL)
            }
            val line = rawLine.trimEnd()
            if (line.isEmpty()) return@forEachIndexed

            var rest = line
            if (rest.startsWith("• ") || rest.startsWith("- ")) {
                tokens += RichTextToken("• ", DescriptionSpanStyle.BULLET_MARKER)
                rest = rest.substring(2)
            } else if (Regex("""^(Содержание|Треклист|Список произведений|Доп\.? информация|Примечание)\s*:\s*$""", RegexOption.IGNORE_CASE).matches(rest.trim())) {
                tokens += RichTextToken(rest.trim(), DescriptionSpanStyle.BOLD_ACCENT)
                return@forEachIndexed
            }

            tokenizeInline(rest, tokens)
        }
        return tokens
    }

    private fun tokenizeInline(line: String, out: MutableList<RichTextToken>) {
        var i = 0
        val len = line.length
        val plain = StringBuilder()

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                out += RichTextToken(plain.toString(), DescriptionSpanStyle.NORMAL)
                plain.clear()
            }
        }

        while (i < len) {
            if (line.startsWith("**", i)) {
                val end = line.indexOf("**", i + 2)
                if (end > i + 2) {
                    flushPlain()
                    val inner = line.substring(i + 2, end)
                    val trimmedKey = inner.trim().trimEnd(':').lowercase()
                    val style = if (inner.trimEnd().endsWith(':') || trimmedKey in KNOWN_LABELS) {
                        DescriptionSpanStyle.BOLD_ACCENT
                    } else {
                        DescriptionSpanStyle.BOLD
                    }
                    out += RichTextToken(inner, style)
                    i = end + 2
                    continue
                }
            }

            if (line[i] == '*' && !line.startsWith("**", i)) {
                val end = findSingleClosingAsterisk(line, i + 1)
                if (end > i + 1) {
                    flushPlain()
                    val inner = line.substring(i + 1, end)
                    out += RichTextToken(inner, DescriptionSpanStyle.ITALIC)
                    i = end + 1
                    continue
                }
            }

            plain.append(line[i])
            i++
        }
        flushPlain()
    }

    private fun findSingleClosingAsterisk(text: String, start: Int): Int {
        var idx = start
        while (idx < text.length) {
            if (text[idx] == '*') {
                val nextIsStar = idx + 1 < text.length && text[idx + 1] == '*'
                if (!nextIsStar) return idx
                idx += 2
                continue
            }
            idx++
        }
        return -1
    }
}
