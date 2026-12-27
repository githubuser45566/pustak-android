package com.rahul.pustak.reader

object HindiTextNormalizer {
    private val ABBREV_DOT_MAP = listOf(
        "डॉ." to "डॉ\u200B",
        "प्रो." to "प्रो\u200B",
        "पं." to "पं\u200B",
        "श्री." to "श्री\u200B",
        "स्व." to "स्व\u200B",
        "ई." to "ई\u200B",
        "सं." to "सं\u200B",
        "दि." to "दि\u200B",
        "Mr." to "Mr\u200B",
        "Dr." to "Dr\u200B",
        "Prof." to "Prof\u200B"
    )

    fun normalizeForTts(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            // Join hyphenated OCR line breaks
            .replace(Regex("-[ \\t]*\\n[ \\t]*"), "")
            // Unwrap mid-sentence single line breaks from scanned columns/OCR
            .replace(Regex("(?<![।॥.!?:\\n])\\n(?!\\s*\\n)"), " ")
            // Normalize double danda and stray pipe characters
            .replace("॥", "। ")
            .replace("|", "। ")
            .replace(Regex("[\\t ]+"), " ")
            .replace(Regex(" *\\n+ *"), "\n")
            .trim()
    }

    fun splitSentencesForTts(raw: String, maxChars: Int = 380): List<String> {
        var prepared = normalizeForTts(raw)
        if (prepared.isEmpty()) return emptyList()

        for ((abbr, token) in ABBREV_DOT_MAP) {
            prepared = prepared.replace(abbr, token)
        }

        val rawSentences = prepared.split(Regex("(?<=[।.!?\\n])\\s*"))
            .map { sentence ->
                var restored = sentence.trim()
                for ((abbr, token) in ABBREV_DOT_MAP) {
                    restored = restored.replace(token, abbr)
                }
                restored
            }
            .filter { it.isNotEmpty() }

        val result = mutableListOf<String>()
        val current = StringBuilder()

        for (sentence in rawSentences) {
            if (sentence.length > maxChars) {
                if (current.isNotEmpty()) {
                    result.add(current.toString().trim())
                    current.clear()
                }
                var start = 0
                while (start < sentence.length) {
                    val end = (start + maxChars).coerceAtMost(sentence.length)
                    val splitAt = if (end < sentence.length) {
                        val space = sentence.lastIndexOf(' ', end)
                        if (space > start) space else end
                    } else {
                        end
                    }
                    result.add(sentence.substring(start, splitAt).trim())
                    start = splitAt
                    while (start < sentence.length && sentence[start] == ' ') start++
                }
            } else if (current.length + sentence.length + 1 > maxChars) {
                if (current.isNotEmpty()) {
                    result.add(current.toString().trim())
                    current.clear()
                }
                current.append(sentence)
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(sentence)
            }
        }

        if (current.isNotEmpty()) {
            result.add(current.toString().trim())
        }
        return result
    }
}
