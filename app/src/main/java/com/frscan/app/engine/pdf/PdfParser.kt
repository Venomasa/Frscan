package com.frscan.app.engine.pdf

import java.io.ByteArrayOutputStream

/**
 * Tokenizer + object parser over a [PdfByteSource] (PDF 32000-1 section 7.2 / 7.3).
 * [lengthResolver] resolves indirect stream /Length values; it may return null when unknown,
 * in which case the parser searches for the `endstream` keyword instead.
 */
class PdfParser(
    private val src: PdfByteSource,
    var pos: Long = 0L,
    private val lengthResolver: (PdfRef) -> Long? = { null }
) {

    companion object {
        fun isWhitespace(c: Int): Boolean = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
        fun isDelimiter(c: Int): Boolean =
            c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code || c == '['.code ||
                c == ']'.code || c == '{'.code || c == '}'.code || c == '/'.code || c == '%'.code

        fun isRegular(c: Int): Boolean = c >= 0 && !isWhitespace(c) && !isDelimiter(c)

        private const val MAX_DEPTH = 256
    }

    private fun peek(offset: Long = 0): Int = src.byteAt(pos + offset)

    fun skipWhitespaceAndComments() {
        while (true) {
            val c = peek()
            if (c < 0) return
            if (isWhitespace(c)) {
                pos++
            } else if (c == '%'.code) {
                while (true) {
                    val d = peek()
                    if (d < 0 || d == 10 || d == 13) break
                    pos++
                }
            } else {
                return
            }
        }
    }

    /** Reads a bare keyword / regular token (e.g. `obj`, `R`, `true`, `123`). */
    fun readRegularToken(): String {
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (!isRegular(c)) break
            sb.append(c.toChar())
            pos++
        }
        return sb.toString()
    }

    fun expectKeyword(keyword: String) {
        skipWhitespaceAndComments()
        val tok = readRegularToken()
        if (tok != keyword) throw PdfFormatException("Expected '$keyword' but found '$tok' at $pos")
    }

    /** Parses an `N G obj ... endobj` indirect object starting at [pos]. */
    fun parseIndirectObject(): Pair<PdfRef, PdfObj> {
        skipWhitespaceAndComments()
        val num = readRegularToken().toIntOrNull() ?: throw PdfFormatException("Bad object number at $pos")
        skipWhitespaceAndComments()
        val gen = readRegularToken().toIntOrNull() ?: throw PdfFormatException("Bad generation at $pos")
        expectKeyword("obj")
        val obj = parseObject()
        // `endobj` is optional in damaged files; ignore its absence
        return PdfRef(num, gen) to obj
    }

    fun parseObject(depth: Int = 0): PdfObj {
        if (depth > MAX_DEPTH) throw PdfFormatException("Nesting too deep")
        skipWhitespaceAndComments()
        val c = peek()
        if (c < 0) throw PdfFormatException("Unexpected end of file")
        return when {
            c == '/'.code -> parseName()
            c == '('.code -> parseLiteralString()
            c == '['.code -> parseArray(depth)
            c == '<'.code && peek(1) == '<'.code -> parseDictOrStream(depth)
            c == '<'.code -> parseHexString()
            c == '+'.code || c == '-'.code || c == '.'.code || (c >= '0'.code && c <= '9'.code) -> parseNumberOrRef()
            else -> {
                val tok = readRegularToken()
                when (tok) {
                    "true" -> PdfBool(true)
                    "false" -> PdfBool(false)
                    "null" -> PdfNull
                    "" -> {
                        pos++ // skip a stray delimiter such as ')' or '}' in damaged files
                        PdfNull
                    }
                    else -> PdfNull // unknown keyword (e.g. stray `endobj`): treat as null
                }
            }
        }
    }

    private fun parseName(): PdfName {
        pos++ // '/'
        return PdfName(readRegularToken())
    }

    private fun parseNumberOrRef(): PdfObj {
        val first = readRegularToken()
        val asInt = first.toIntOrNull()
        if (asInt != null && asInt >= 0) {
            val save = pos
            skipWhitespaceAndComments()
            val c = peek()
            if (c >= '0'.code && c <= '9'.code) {
                val second = readRegularToken()
                val gen = second.toIntOrNull()
                if (gen != null && gen >= 0) {
                    skipWhitespaceAndComments()
                    if (peek() == 'R'.code && !isRegular(peek(1))) {
                        pos++
                        return PdfRef(asInt, gen)
                    }
                }
            }
            pos = save
        }
        return PdfNumber(first)
    }

    private fun parseArray(depth: Int): PdfArray {
        pos++ // '['
        val items = ArrayList<PdfObj>()
        while (true) {
            skipWhitespaceAndComments()
            val c = peek()
            if (c < 0) throw PdfFormatException("Unterminated array")
            if (c == ']'.code) {
                pos++
                return PdfArray(items)
            }
            items += parseObject(depth + 1)
        }
    }

    private fun parseDictOrStream(depth: Int): PdfObj {
        pos += 2 // '<<'
        val map = LinkedHashMap<String, PdfObj>()
        while (true) {
            skipWhitespaceAndComments()
            val c = peek()
            if (c < 0) throw PdfFormatException("Unterminated dictionary")
            if (c == '>'.code && peek(1) == '>'.code) {
                pos += 2
                break
            }
            if (c != '/'.code) {
                // Damaged key: skip the value-like token and continue
                parseObject(depth + 1)
                continue
            }
            val key = parseName().raw
            skipWhitespaceAndComments()
            if (peek() == '>'.code && peek(1) == '>'.code) {
                map[key] = PdfNull
                continue
            }
            map[key] = parseObject(depth + 1)
        }
        val dict = PdfDict(map)

        val save = pos
        skipWhitespaceAndComments()
        if (readRegularToken() == "stream") {
            // Stream data starts after CRLF or LF (a lone CR is tolerated)
            if (peek() == 13) pos++
            if (peek() == 10) pos++
            val dataStart = pos
            val declared = when (val len = dict["Length"]) {
                is PdfNumber -> len.asLong
                is PdfRef -> lengthResolver(len)
                else -> null
            }
            val length = if (declared != null && declared in 0L..(src.size - dataStart) && endstreamFollows(dataStart + declared)) {
                declared
            } else {
                findStreamEnd(dataStart) - dataStart
            }
            pos = dataStart + length
            skipWhitespaceAndComments()
            if (readRegularToken() != "endstream") {
                // Tolerate a missing keyword; position is already past the data
                pos = dataStart + length
            }
            return PdfStream(dict, src, dataStart, length)
        }
        pos = save
        return dict
    }

    private fun endstreamFollows(at: Long): Boolean {
        var p = at
        while (true) {
            val c = src.byteAt(p)
            if (c < 0) return false
            if (isWhitespace(c)) p++ else break
        }
        val keyword = "endstream"
        for (i in keyword.indices) if (src.byteAt(p + i) != keyword[i].code) return false
        return true
    }

    /** Finds the end of stream data by locating `endstream` and trimming one trailing EOL. */
    private fun findStreamEnd(dataStart: Long): Long {
        val keyword = "endstream"
        var p = dataStart
        val limit = src.size - keyword.length
        while (p <= limit) {
            if (src.byteAt(p) == 'e'.code) {
                var match = true
                for (i in 1 until keyword.length) {
                    if (src.byteAt(p + i) != keyword[i].code) {
                        match = false
                        break
                    }
                }
                if (match && !isRegular(src.byteAt(p + keyword.length))) {
                    val prev = if (p > dataStart) src.byteAt(p - 1) else 10
                    if (!isRegular(prev)) {
                        var end = p
                        if (end > dataStart && src.byteAt(end - 1) == 10) end--
                        if (end > dataStart && src.byteAt(end - 1) == 13) end--
                        return end
                    }
                }
            }
            p++
        }
        throw PdfFormatException("Unterminated stream")
    }

    private fun parseLiteralString(): PdfString {
        pos++ // '('
        val out = ByteArrayOutputStream()
        var depth = 1
        while (true) {
            val c = peek()
            if (c < 0) throw PdfFormatException("Unterminated string")
            pos++
            when (c) {
                '('.code -> {
                    depth++
                    out.write(c)
                }
                ')'.code -> {
                    depth--
                    if (depth == 0) return PdfString(out.toByteArray())
                    out.write(c)
                }
                '\\'.code -> {
                    val e = peek()
                    if (e < 0) throw PdfFormatException("Unterminated string")
                    pos++
                    when (e) {
                        'n'.code -> out.write(10)
                        'r'.code -> out.write(13)
                        't'.code -> out.write(9)
                        'b'.code -> out.write(8)
                        'f'.code -> out.write(12)
                        '('.code, ')'.code, '\\'.code -> out.write(e)
                        13 -> if (peek() == 10) pos++ // line continuation
                        10 -> Unit // line continuation
                        in '0'.code..'7'.code -> {
                            var v = e - '0'.code
                            repeat(2) {
                                val d = peek()
                                if (d in '0'.code..'7'.code) {
                                    v = v * 8 + (d - '0'.code)
                                    pos++
                                }
                            }
                            out.write(v and 0xFF)
                        }
                        else -> out.write(e) // unknown escape: keep the character
                    }
                }
                13 -> {
                    // Unescaped EOL inside a string reads as a single LF
                    if (peek() == 10) pos++
                    out.write(10)
                }
                else -> out.write(c)
            }
        }
    }

    private fun parseHexString(): PdfString {
        pos++ // '<'
        val out = ByteArrayOutputStream()
        var high = -1
        while (true) {
            val c = peek()
            if (c < 0) throw PdfFormatException("Unterminated hex string")
            pos++
            if (c == '>'.code) break
            val v = Character.digit(c, 16)
            if (v < 0) continue // whitespace or junk
            if (high < 0) {
                high = v
            } else {
                out.write((high shl 4) or v)
                high = -1
            }
        }
        if (high >= 0) out.write(high shl 4)
        return PdfString(out.toByteArray())
    }
}
