package com.frscan.app.engine.pdf

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** One page of the source document with inherited attributes already resolved. */
data class PdfPageInfo(
    val ref: PdfRef,
    val dict: PdfDict,
    /** Inherited from ancestor /Pages nodes when the page itself does not define them. */
    val inheritedResources: PdfObj?,
    val inheritedMediaBox: PdfObj?,
    val inheritedCropBox: PdfObj?,
    val rotate: Int
)

/**
 * Reads the object structure of an existing PDF: classic xref tables, cross-reference streams
 * (PDF 1.5) with PNG predictors, object streams, incremental updates (/Prev) and a full-scan
 * repair fallback for damaged cross-reference data. Encrypted documents (Standard security
 * handler) are decrypted transparently when [password] (or the empty user password) opens them;
 * otherwise [needsPassword] is true and strings/streams stay unreadable.
 */
class PdfDocumentReader(
    private val src: PdfByteSource,
    private val password: String? = null
) : Closeable {

    private sealed interface XrefEntry
    private data class InFile(val offset: Long, val gen: Int) : XrefEntry
    private data class InObjStm(val streamNum: Int, val index: Int) : XrefEntry

    private val entries = HashMap<Int, XrefEntry>()
    private val objectCache = HashMap<Int, PdfObj>()
    private val objStmCache = HashMap<Int, Map<Int, PdfObj>>()
    private var trailer: PdfDict = PdfDict(emptyMap())
    private var repaired = false
    private val resolving = HashSet<Int>()
    private var security: PdfSecurityHandler? = null
    private var encryptObjNum = -1

    val isEncrypted: Boolean get() = trailer["Encrypt"] != null

    /** Encrypted and neither the given password nor the empty user password opened it. */
    val needsPassword: Boolean get() = isEncrypted && security == null

    /** True when the cross-reference data was damaged and rebuilt by scanning the file. */
    val wasRepaired: Boolean get() = repaired

    val pages: List<PdfPageInfo> by lazy { collectPages() }

    /** The document trailer (Root, Info, ID, Encrypt). */
    val trailerDict: PdfDict get() = trailer

    /** Numbers of the objects in use in this file, ascending. */
    fun objectNumbers(): List<Int> = entries.entries
        .filter { (_, e) -> e is InObjStm || (e is InFile && e.offset > 0) }
        .map { it.key }
        .sorted()

    init {
        val loaded = runCatching { loadXrefChain() }.getOrDefault(false)
        if (loaded) setupSecurity()
        if (!loaded || trailer["Root"] == null || resolveDict(trailer["Root"])?.get("Pages") == null) {
            rebuildByScanning()
        }
        if (resolveDict(trailer["Root"]) == null) throw PdfFormatException("No document catalog")
    }

    /** Opens the /Encrypt dictionary of the current trailer (never decrypted itself). */
    private fun setupSecurity() {
        objectCache.clear()
        objStmCache.clear()
        security = null
        val enc = trailer["Encrypt"]
        encryptObjNum = (enc as? PdfRef)?.num ?: -1
        if (enc == null) return
        val dict = runCatching { resolveDict(enc) }.getOrNull() ?: return
        val fileId = ((trailer["ID"] as? PdfArray)?.items?.firstOrNull() as? PdfString)?.bytes ?: ByteArray(0)
        security = runCatching { PdfSecurityHandler.open(dict, fileId, password ?: "") }.getOrNull()
        // Objects read while opening the handler must be read again with decryption
        objectCache.clear()
        objStmCache.clear()
    }

    // ---------------------------------------------------------------- cross-reference loading

    private fun findStartXref(): Long {
        val tail = minOf(src.size, 2048L)
        val keyword = "startxref"
        var p = src.size - keyword.length
        val stop = src.size - tail
        while (p >= stop && p >= 0) {
            var match = true
            for (i in keyword.indices) {
                if (src.byteAt(p + i) != keyword[i].code) {
                    match = false
                    break
                }
            }
            if (match) {
                val parser = PdfParser(src, p + keyword.length)
                parser.skipWhitespaceAndComments()
                return parser.readRegularToken().toLongOrNull() ?: -1L
            }
            p--
        }
        return -1L
    }

    private fun loadXrefChain(): Boolean {
        var offset = findStartXref()
        if (offset < 0) return false
        val visited = HashSet<Long>()
        var first = true
        while (offset >= 0 && visited.add(offset)) {
            val section = readXrefSection(offset) ?: return false
            if (first) {
                trailer = section
                first = false
            }
            // Hybrid files: a classic trailer may point to an additional xref stream
            (section["XRefStm"] as? PdfNumber)?.let { stm ->
                runCatching { readXrefSection(stm.asLong) }
            }
            offset = (section["Prev"] as? PdfNumber)?.asLong ?: -1L
        }
        return true
    }

    /** Reads one xref section (table or stream) and returns its trailer dictionary. */
    private fun readXrefSection(offset: Long): PdfDict? {
        val parser = PdfParser(src, offset)
        parser.skipWhitespaceAndComments()
        val start = parser.pos
        val token = parser.readRegularToken()
        if (token == "xref") return readXrefTable(parser)
        parser.pos = start
        val (_, obj) = parser.parseIndirectObject()
        val stream = obj as? PdfStream ?: return null
        if (stream.dict.name("Type") != "XRef") return null
        readXrefStream(stream)
        return stream.dict
    }

    private fun readXrefTable(parser: PdfParser): PdfDict? {
        while (true) {
            parser.skipWhitespaceAndComments()
            val save = parser.pos
            val tok = parser.readRegularToken()
            if (tok == "trailer") {
                return parser.parseObject() as? PdfDict
            }
            val startNum = tok.toIntOrNull() ?: run {
                parser.pos = save
                return null
            }
            parser.skipWhitespaceAndComments()
            val count = parser.readRegularToken().toIntOrNull() ?: return null
            for (i in 0 until count) {
                parser.skipWhitespaceAndComments()
                val off = parser.readRegularToken().toLongOrNull() ?: return null
                parser.skipWhitespaceAndComments()
                val gen = parser.readRegularToken().toIntOrNull() ?: return null
                parser.skipWhitespaceAndComments()
                val type = parser.readRegularToken()
                val num = startNum + i
                if (type == "n" && num !in entries && off > 0) entries[num] = InFile(off, gen)
                if (type == "f" && num !in entries) entries[num] = InFile(-1, gen)
            }
        }
    }

    private fun readXrefStream(stream: PdfStream) {
        val dict = stream.dict
        val w = (dict["W"] as? PdfArray)?.items?.map { (it as? PdfNumber)?.asInt ?: 0 }
            ?: throw PdfFormatException("XRef stream without /W")
        if (w.size < 3) throw PdfFormatException("Bad /W")
        val size = (dict["Size"] as? PdfNumber)?.asInt ?: 0
        val index = (dict["Index"] as? PdfArray)?.items?.map { (it as? PdfNumber)?.asInt ?: 0 }
            ?: listOf(0, size)
        val data = decodeStreamData(stream.dict, stream.readRaw())
        val rowLen = w[0] + w[1] + w[2]
        if (rowLen <= 0) return
        var p = 0
        var i = 0
        while (i + 1 < index.size) {
            val startNum = index[i]
            val count = index[i + 1]
            for (k in 0 until count) {
                if (p + rowLen > data.size) return
                val type = if (w[0] == 0) 1L else readField(data, p, w[0])
                val f2 = readField(data, p + w[0], w[1])
                val f3 = readField(data, p + w[0] + w[1], w[2])
                p += rowLen
                val num = startNum + k
                if (num in entries) continue
                when (type) {
                    0L -> entries[num] = InFile(-1, f3.toInt())
                    1L -> entries[num] = InFile(f2, f3.toInt())
                    2L -> entries[num] = InObjStm(f2.toInt(), f3.toInt())
                }
            }
            i += 2
        }
    }

    private fun readField(data: ByteArray, at: Int, width: Int): Long {
        var v = 0L
        for (i in 0 until width) v = (v shl 8) or (data[at + i].toLong() and 0xFF)
        return v
    }

    /** Damaged-file repair: rebuild the object map by scanning for `N G obj` headers. */
    private fun rebuildByScanning() {
        repaired = true
        entries.clear()
        objectCache.clear()
        objStmCache.clear()
        var lastTrailer: PdfDict? = null
        var p = 0L
        val n = src.size
        while (p < n) {
            val c = src.byteAt(p)
            if (c == 'o'.code && src.byteAt(p + 1) == 'b'.code && src.byteAt(p + 2) == 'j'.code &&
                !PdfParser.isRegular(src.byteAt(p + 3))
            ) {
                headerStartBefore(p)?.let { (num, gen, start) ->
                    entries[num] = InFile(start, gen)
                }
                p += 3
                continue
            }
            if (c == 't'.code && matchesAt(p, "trailer")) {
                runCatching {
                    val parser = PdfParser(src, p + 7)
                    (parser.parseObject() as? PdfDict)?.let { lastTrailer = it }
                }
            }
            p++
        }
        // An encrypted file needs its key before object streams can be read
        lastTrailer?.let { t ->
            if (t["Encrypt"] != null) {
                trailer = t
                setupSecurity()
            }
        }
        // Object streams found during the scan contribute compressed objects too
        val streamNums = entries.keys.toList()
        for (num in streamNums) {
            val obj = runCatching { getObject(num) }.getOrNull() as? PdfStream ?: continue
            if (obj.dict.name("Type") == "ObjStm") {
                runCatching { loadObjStm(num) }.getOrNull()?.keys?.forEachIndexed { idx, objNum ->
                    if (objNum !in entries) entries[objNum] = InObjStm(num, idx)
                }
            }
        }
        val t = lastTrailer
        if (t != null && resolveDict(t["Root"]) != null) {
            if (trailer !== t) {
                trailer = t
                setupSecurity()
            }
            return
        }
        // No usable trailer: find the catalog directly
        for (num in entries.keys) {
            val obj = runCatching { getObject(num) }.getOrNull() as? PdfDict ?: continue
            if (obj.name("Type") == "Catalog") {
                trailer = PdfDict(mapOf("Root" to PdfRef(num, 0)))
                return
            }
        }
    }

    private fun matchesAt(p: Long, s: String): Boolean {
        for (i in s.indices) if (src.byteAt(p + i) != s[i].code) return false
        return !PdfParser.isRegular(src.byteAt(p + s.length))
    }

    /** Given the position of `obj`, walks back over `N G ` and returns (num, gen, headerStart). */
    private fun headerStartBefore(objPos: Long): Triple<Int, Int, Long>? {
        var p = objPos - 1
        fun skipWs() {
            while (p >= 0 && PdfParser.isWhitespace(src.byteAt(p))) p--
        }

        fun readDigitsBackward(): Pair<Int, Long>? {
            val end = p
            while (p >= 0 && src.byteAt(p) in '0'.code..'9'.code) p--
            if (p == end || end - p > 10) return null
            val sb = StringBuilder()
            for (q in p + 1..end) sb.append(src.byteAt(q).toChar())
            return (sb.toString().toIntOrNull() ?: return null) to (p + 1)
        }
        skipWs()
        val (gen, _) = readDigitsBackward() ?: return null
        skipWs()
        val (num, start) = readDigitsBackward() ?: return null
        if (p >= 0 && PdfParser.isRegular(src.byteAt(p))) return null
        return Triple(num, gen, start)
    }

    // ---------------------------------------------------------------- object access

    fun getObject(num: Int): PdfObj {
        objectCache[num]?.let { return it }
        if (!resolving.add(num)) return PdfNull // reference cycle while resolving a /Length
        try {
            val obj = try {
                readEntry(num)
            } catch (e: PdfFormatException) {
                if (repaired) throw e
                // Offsets are wrong (e.g. junk before the header): rebuild once and retry
                rebuildByScanning()
                readEntry(num)
            }
            objectCache[num] = obj
            return obj
        } finally {
            resolving.remove(num)
        }
    }

    private fun readEntry(num: Int): PdfObj = when (val e = entries[num]) {
        null -> PdfNull
        is InFile -> if (e.offset < 0) PdfNull else parseAt(num, e.offset)
        is InObjStm -> loadObjStm(e.streamNum)[num] ?: PdfNull
    }

    private fun parseAt(num: Int, offset: Long): PdfObj {
        val parser = PdfParser(src, offset, ::resolveLength)
        val (ref, obj) = parser.parseIndirectObject()
        if (ref.num != num) throw PdfFormatException("Object $num not found at $offset")
        val handler = security ?: return obj
        // Objects inside object streams are decrypted with their stream, never one by one
        return if (num == encryptObjNum) obj else handler.decryptObject(obj, num, ref.gen)
    }

    private fun resolveLength(ref: PdfRef): Long? = (getObject(ref.num) as? PdfNumber)?.asLong

    private fun loadObjStm(streamNum: Int): Map<Int, PdfObj> {
        objStmCache[streamNum]?.let { return it }
        val stream = getObject(streamNum) as? PdfStream ?: return emptyMap()
        val n = (stream.dict["N"] as? PdfNumber)?.asInt ?: 0
        val first = (stream.dict["First"] as? PdfNumber)?.asLong ?: 0L
        val data = decodeStreamData(stream.dict, stream.readRaw())
        val dataSrc = ByteArrayPdfSource(data)
        val header = PdfParser(dataSrc, 0L)
        val pairs = ArrayList<Pair<Int, Long>>(n)
        repeat(n) {
            header.skipWhitespaceAndComments()
            val objNum = header.readRegularToken().toIntOrNull() ?: return@repeat
            header.skipWhitespaceAndComments()
            val off = header.readRegularToken().toLongOrNull() ?: return@repeat
            pairs += objNum to off
        }
        val result = LinkedHashMap<Int, PdfObj>()
        for ((objNum, off) in pairs) {
            val obj = runCatching { PdfParser(dataSrc, first + off).parseObject() }.getOrDefault(PdfNull)
            result[objNum] = obj
        }
        objStmCache[streamNum] = result
        return result
    }

    fun resolve(obj: PdfObj?): PdfObj? = if (obj is PdfRef) getObject(obj.num) else obj

    fun resolveDict(obj: PdfObj?): PdfDict? = when (val r = resolve(obj)) {
        is PdfDict -> r
        is PdfStream -> r.dict
        else -> null
    }

    // ---------------------------------------------------------------- page tree

    private fun collectPages(): List<PdfPageInfo> {
        val root = resolveDict(trailer["Root"]) ?: return emptyList()
        val out = ArrayList<PdfPageInfo>()
        val visited = HashSet<Int>()
        fun walk(nodeObj: PdfObj?, res: PdfObj?, media: PdfObj?, crop: PdfObj?, rotate: Int, depth: Int) {
            if (depth > 64) return
            val ref = nodeObj as? PdfRef
            if (ref != null && !visited.add(ref.num)) return
            val node = resolveDict(nodeObj) ?: return
            val nodeRes = node["Resources"] ?: res
            val nodeMedia = node["MediaBox"] ?: media
            val nodeCrop = node["CropBox"] ?: crop
            val nodeRotate = (resolve(node["Rotate"]) as? PdfNumber)?.asInt ?: rotate
            val kids = resolve(node["Kids"]) as? PdfArray
            val type = node.name("Type")
            if (type == "Pages" || (type == null && kids != null)) {
                kids?.items?.forEach { walk(it, nodeRes, nodeMedia, nodeCrop, nodeRotate, depth + 1) }
            } else if (ref != null) {
                out += PdfPageInfo(ref, node, nodeRes, nodeMedia, nodeCrop, nodeRotate)
            }
        }
        walk(root["Pages"], null, null, null, 0, 0)
        return out
    }

    override fun close() = src.close()
}

/** Flate decoding with PNG (10-15) and TIFF (2) predictors, enough for xref/object streams. */
internal fun decodeStreamData(dict: PdfDict, raw: ByteArray): ByteArray {
    val filters = when (val f = dict["Filter"]) {
        null -> emptyList()
        is PdfName -> listOf(f.raw)
        is PdfArray -> f.items.mapNotNull { (it as? PdfName)?.raw }
        else -> throw PdfFormatException("Unsupported /Filter")
    }
    val parmsList: List<PdfDict?> = when (val p = dict["DecodeParms"]) {
        is PdfDict -> listOf(p)
        is PdfArray -> p.items.map { it as? PdfDict }
        else -> emptyList()
    }
    var data = raw
    filters.forEachIndexed { i, name ->
        if (name != "FlateDecode" && name != "Fl") throw PdfFormatException("Unsupported filter $name")
        data = inflate(data)
        val parms = parmsList.getOrNull(i)
        data = applyPredictor(data, parms)
    }
    return data
}

private fun inflate(input: ByteArray): ByteArray {
    val inflater = Inflater()
    try {
        inflater.setInput(input)
        val out = ByteArrayOutputStream(maxOf(64, input.size * 3))
        val buf = ByteArray(16 * 1024)
        while (!inflater.finished()) {
            val n = try {
                inflater.inflate(buf)
            } catch (e: DataFormatException) {
                if (out.size() > 0) break else throw PdfFormatException("Corrupt Flate data")
            }
            if (n == 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) break
            } else {
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    } finally {
        inflater.end()
    }
}

private fun applyPredictor(data: ByteArray, parms: PdfDict?): ByteArray {
    val predictor = (parms?.get("Predictor") as? PdfNumber)?.asInt ?: 1
    if (predictor <= 1) return data
    val colors = (parms?.get("Colors") as? PdfNumber)?.asInt ?: 1
    val bpc = (parms?.get("BitsPerComponent") as? PdfNumber)?.asInt ?: 8
    val columns = (parms?.get("Columns") as? PdfNumber)?.asInt ?: 1
    val bpp = maxOf(1, colors * bpc / 8)
    val rowLen = (columns * colors * bpc + 7) / 8
    if (predictor == 2) {
        if (bpc != 8) return data
        val out = data.copyOf()
        var r = 0
        while (r + rowLen <= out.size) {
            for (i in bpp until rowLen) {
                out[r + i] = ((out[r + i].toInt() + out[r + i - bpp].toInt()) and 0xFF).toByte()
            }
            r += rowLen
        }
        return out
    }
    // PNG predictors: every row is prefixed with its own filter type byte
    val out = ByteArrayOutputStream(data.size)
    val prev = ByteArray(rowLen)
    val cur = ByteArray(rowLen)
    var p = 0
    while (p + 1 + rowLen <= data.size) {
        val type = data[p].toInt() and 0xFF
        System.arraycopy(data, p + 1, cur, 0, rowLen)
        for (i in 0 until rowLen) {
            val a = if (i >= bpp) cur[i - bpp].toInt() and 0xFF else 0
            val b = prev[i].toInt() and 0xFF
            val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
            val x = cur[i].toInt() and 0xFF
            val v = when (type) {
                0 -> x
                1 -> x + a
                2 -> x + b
                3 -> x + ((a + b) ushr 1)
                4 -> {
                    val pa = kotlin.math.abs(b - c)
                    val pb = kotlin.math.abs(a - c)
                    val pc = kotlin.math.abs(a + b - 2 * c)
                    x + if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                }
                else -> x
            }
            cur[i] = (v and 0xFF).toByte()
        }
        out.write(cur, 0, rowLen)
        System.arraycopy(cur, 0, prev, 0, rowLen)
        p += 1 + rowLen
    }
    return out.toByteArray()
}
