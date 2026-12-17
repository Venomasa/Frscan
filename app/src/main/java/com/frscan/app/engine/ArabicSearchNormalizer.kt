package com.frscan.app.engine

import java.text.Normalizer
import java.util.Locale

/**
 * Pure-Kotlin Arabic & Latin text normalizer for forgiving full-text search (unit-tested).
 * Strips Arabic diacritics/tatweel, unifies alef/teh marbuta/alef maksura forms, converts
 * Arabic-Indic digits to ASCII digits, and builds safe SQLite FTS4 prefix queries.
 */
object ArabicSearchNormalizer {

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val sb = StringBuilder(nfkc.length)
        var lastSpace = true
        for (ch in nfkc) {
            // Skip Arabic diacritics (tashkeel), Quranic marks, and kashida/tatweel
            if (ch in '\u064B'..'\u065F' || ch == '\u0670' || ch in '\u0610'..'\u061A' || ch == '\u0640') {
                continue
            }
            val mapped = when (ch) {
                '\u0622', '\u0623', '\u0625', '\u0671' -> '\u0627' // آ أ إ ٱ -> ا
                '\u0629' -> '\u0647' // ة -> ه
                '\u0649' -> '\u064A' // ى -> ي
                in '\u0660'..'\u0669' -> ('0'.code + (ch.code - 0x0660)).toChar() // Arabic-Indic ٠-٩
                in '\u06F0'..'\u06F9' -> ('0'.code + (ch.code - 0x06F0)).toChar() // Extended Arabic-Indic ۰-۹
                else -> ch
            }
            if (mapped.isWhitespace()) {
                if (!lastSpace) {
                    sb.append(' ')
                    lastSpace = true
                }
            } else {
                sb.append(mapped.lowercaseChar())
                lastSpace = false
            }
        }
        return sb.toString().trim()
    }

    /**
     * Converts a user search string into a safe SQLite FTS4 MATCH prefix expression (e.g.
     * `"فاتورة 2026"` -> `"فاتوره* 2026*"`). Strips FTS syntax operators so arbitrary user
     * punctuation can never trigger a SQLite MATCH syntax error. Returns empty when no searchable
     * tokens exist.
     */
    fun toFtsPrefixQuery(rawQuery: String): String {
        val norm = normalize(rawQuery)
        if (norm.isEmpty()) return ""
        val tokens = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() {
            if (cur.isNotEmpty()) {
                val t = cur.toString()
                // Avoid reserved uppercase boolean operators even though we lowercased
                if (t != "and" && t != "or" && t != "not" && t != "near") {
                    tokens += "$t*"
                }
                cur.setLength(0)
            }
        }
        for (ch in norm) {
            if (ch.isLetterOrDigit()) {
                cur.append(ch)
            } else {
                flush()
            }
        }
        flush()
        return tokens.take(8).joinToString(" ")
    }
}
