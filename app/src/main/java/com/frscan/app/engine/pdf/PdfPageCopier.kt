package com.frscan.app.engine.pdf

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/** Receives renumbered objects from [PdfPageCopier]; implemented by the streaming PDF writer. */
interface PdfObjectSink {
    fun allocate(): Int
    fun writeObject(num: Int, body: ByteArray)
    fun writeStreamObject(num: Int, dictBytes: ByteArray, stream: PdfStream)
}

/**
 * Copies original pages (their full object graph: contents, fonts, images, forms, patterns,
 * annotation appearances) from a source PDF into a new file, so vector artwork and text stay
 * exactly as authored. Objects shared by several copied pages (fonts, images) are written once
 * per copier instance. References to other pages and to the page tree are dropped (`null`) so a
 * single page never drags the whole source document along.
 */
class PdfPageCopier(private val reader: PdfDocumentReader) {

    companion object {
        /** Keys never copied: page-tree back links and article beads. */
        private val DROPPED_KEYS = setOf("Parent", "B")
        private val DEFAULT_MEDIA_BOX = PdfArray(listOf(PdfNumber("0"), PdfNumber("0"), PdfNumber("612"), PdfNumber("792")))

        fun normalizeRotation(degrees: Int): Int = (((degrees / 90) * 90) % 360 + 360) % 360
    }

    private val mapping = HashMap<Int, Int>()

    val pageCount: Int get() = reader.pages.size

    /** Writes page [pageIndex] (plus everything it needs) and returns the new page object number. */
    fun copyPage(pageIndex: Int, extraRotation: Int, parentNum: Int, sink: PdfObjectSink): Int {
        val info = reader.pages.getOrNull(pageIndex) ?: throw PdfFormatException("No page $pageIndex")
        val newPageNum = sink.allocate()
        val queue = ArrayDeque<Int>()

        fun mapRef(ref: PdfRef): PdfObj {
            if (ref.num == info.ref.num) return PdfRef(newPageNum, 0)
            mapping[ref.num]?.let { return PdfRef(it, 0) }
            val target = reader.getObject(ref.num)
            if (target is PdfNull) return PdfNull
            if (target is PdfDict && isPageTreeNode(target)) return PdfNull
            val n = sink.allocate()
            mapping[ref.num] = n
            queue.addLast(ref.num)
            return PdfRef(n, 0)
        }

        // Page dictionary with inherited attributes made explicit
        val pageMap = LinkedHashMap<String, PdfObj>()
        for ((k, v) in info.dict.map) if (k !in DROPPED_KEYS) pageMap[k] = v
        pageMap["Type"] = PdfName("Page")
        if (pageMap["Resources"] == null) pageMap["Resources"] = info.inheritedResources ?: PdfDict(emptyMap())
        if (pageMap["MediaBox"] == null) pageMap["MediaBox"] = info.inheritedMediaBox ?: DEFAULT_MEDIA_BOX
        if (pageMap["CropBox"] == null && info.inheritedCropBox != null) pageMap["CropBox"] = info.inheritedCropBox
        pageMap["Rotate"] = PdfNumber(normalizeRotation(info.rotate + extraRotation).toString())

        val pageBody = ByteArrayOutputStream()
        pageBody.writeAscii("<< /Parent $parentNum 0 R ")
        for ((k, v) in pageMap) {
            pageBody.writeAscii("/")
            pageBody.writeLatin1(PdfName.escapeForWrite(k))
            pageBody.writeAscii(" ")
            serialize(v, pageBody, ::mapRef)
            pageBody.writeAscii(" ")
        }
        pageBody.writeAscii(">>")
        sink.writeObject(newPageNum, pageBody.toByteArray())

        while (queue.isNotEmpty()) {
            val oldNum = queue.removeFirst()
            val newNum = mapping.getValue(oldNum)
            when (val obj = reader.getObject(oldNum)) {
                is PdfStream -> {
                    val dictOut = ByteArrayOutputStream()
                    dictOut.writeAscii("<< ")
                    for ((k, v) in obj.dict.map) {
                        if (k == "Length") continue
                        dictOut.writeAscii("/")
                        dictOut.writeLatin1(PdfName.escapeForWrite(k))
                        dictOut.writeAscii(" ")
                        serialize(v, dictOut, ::mapRef)
                        dictOut.writeAscii(" ")
                    }
                    dictOut.writeAscii("/Length ${obj.dataLength} >>")
                    sink.writeStreamObject(newNum, dictOut.toByteArray(), obj)
                }
                else -> {
                    val body = ByteArrayOutputStream()
                    serialize(obj, body, ::mapRef)
                    sink.writeObject(newNum, body.toByteArray())
                }
            }
        }
        return newPageNum
    }

    /** True when the source PDF has an interactive AcroForm with /NeedAppearances true (rasterize to preserve values). */
    fun hasFormNeedAppearances(): Boolean {
        val root = reader.resolveDict(reader.trailerDict["Root"]) ?: return false
        val acroForm = reader.resolveDict(root["AcroForm"]) ?: return false
        return (reader.resolve(acroForm["NeedAppearances"]) as? PdfBool)?.value == true
    }

    /**
     * True when [pageIndex] declares at least one font (directly or inside a Form XObject),
     * distinguishing true text PDFs from scanned image-only PDFs that need OCR when searchable.
     */
    fun pageHasFonts(pageIndex: Int): Boolean {
        val info = reader.pages.getOrNull(pageIndex) ?: return false
        val visited = HashSet<Int>()
        fun resourcesHaveFont(resObj: PdfObj?, depth: Int): Boolean {
            if (depth > 8 || resObj == null) return false
            if (resObj is PdfRef && !visited.add(resObj.num)) return false
            val res = reader.resolveDict(resObj) ?: return false
            val fonts = reader.resolveDict(res["Font"])
            if (fonts != null && fonts.map.isNotEmpty()) return true
            val xobjs = reader.resolveDict(res["XObject"]) ?: return false
            for ((_, ref) in xobjs.map) {
                val stream = reader.resolve(ref) as? PdfStream ?: continue
                if (stream.dict.name("Subtype") == "Form" && resourcesHaveFont(stream.dict["Resources"], depth + 1)) {
                    return true
                }
            }
            return false
        }
        return resourcesHaveFont(info.dict["Resources"] ?: info.inheritedResources, 0)
    }

    /** Upper-bound size in bytes of everything [copyPage] would write for this page. */
    fun estimatePageBytes(pageIndex: Int): Long = estimateIncrementalPageBytes(pageIndex, HashSet())

    /**
     * Incremental size in bytes added by [pageIndex] given object numbers already counted for
     * earlier pages in the same export, so shared fonts are not double-counted on every page.
     */
    fun estimateIncrementalPageBytes(pageIndex: Int, counted: MutableSet<Int>): Long {
        val info = reader.pages.getOrNull(pageIndex) ?: return Long.MAX_VALUE
        val stack = ArrayDeque<PdfObj>()
        var total = 512L
        for ((k, v) in info.dict.map) if (k !in DROPPED_KEYS) stack.addLast(v)
        info.inheritedResources?.let { stack.addLast(it) }
        while (stack.isNotEmpty()) {
            when (val o = stack.removeLast()) {
                is PdfRef -> {
                    if (o.num == info.ref.num || !counted.add(o.num)) continue
                    val target = reader.getObject(o.num)
                    if (target is PdfDict && isPageTreeNode(target)) continue
                    total += 48
                    stack.addLast(target)
                }
                is PdfStream -> {
                    total += o.dataLength + 96
                    for ((k, v) in o.dict.map) if (k != "Length") stack.addLast(v)
                }
                is PdfDict -> for ((_, v) in o.map) {
                    total += 16
                    stack.addLast(v)
                }
                is PdfArray -> {
                    total += 4L * o.items.size
                    o.items.forEach { stack.addLast(it) }
                }
                is PdfString -> total += 2L * o.bytes.size + 2
                else -> total += 8
            }
        }
        return total
    }

    /** Effective page size in points after /Rotate, from CropBox (or MediaBox). */
    fun pageSizePoints(pageIndex: Int, extraRotation: Int = 0): Pair<Float, Float>? {
        val info = reader.pages.getOrNull(pageIndex) ?: return null
        val box = reader.resolve(info.dict["CropBox"] ?: info.inheritedCropBox ?: info.dict["MediaBox"] ?: info.inheritedMediaBox)
            as? PdfArray ?: return null
        val n = box.items.map { (reader.resolve(it) as? PdfNumber)?.asDouble ?: 0.0 }
        if (n.size < 4) return null
        val w = kotlin.math.abs(n[2] - n[0]).toFloat()
        val h = kotlin.math.abs(n[3] - n[1]).toFloat()
        val rot = normalizeRotation(info.rotate + extraRotation)
        return if (rot == 90 || rot == 270) h to w else w to h
    }

    private fun isPageTreeNode(dict: PdfDict): Boolean {
        val type = dict.name("Type")
        return type == "Page" || type == "Pages"
    }
}

private fun ByteArrayOutputStream.writeAscii(s: String) {
    write(s.toByteArray(StandardCharsets.US_ASCII))
}

private fun ByteArrayOutputStream.writeLatin1(s: String) {
    write(s.toByteArray(StandardCharsets.ISO_8859_1))
}

private const val HEX = "0123456789ABCDEF"

/** Serializes [obj] in canonical PDF syntax, remapping indirect references through [mapRef]. */
internal fun serialize(obj: PdfObj, out: ByteArrayOutputStream, mapRef: (PdfRef) -> PdfObj) {
    when (obj) {
        is PdfNull -> out.writeAscii("null")
        is PdfBool -> out.writeAscii(if (obj.value) "true" else "false")
        is PdfNumber -> out.writeAscii(obj.raw)
        is PdfName -> {
            out.writeAscii("/")
            out.writeLatin1(PdfName.escapeForWrite(obj.raw))
        }
        is PdfString -> {
            out.write('<'.code)
            for (b in obj.bytes) {
                val v = b.toInt() and 0xFF
                out.write(HEX[v ushr 4].code)
                out.write(HEX[v and 0x0F].code)
            }
            out.write('>'.code)
        }
        is PdfArray -> {
            out.writeAscii("[")
            obj.items.forEachIndexed { i, item ->
                if (i > 0) out.writeAscii(" ")
                serialize(item, out, mapRef)
            }
            out.writeAscii("]")
        }
        is PdfDict -> {
            out.writeAscii("<<")
            for ((k, v) in obj.map) {
                out.writeAscii(" /")
                out.writeLatin1(PdfName.escapeForWrite(k))
                out.writeAscii(" ")
                serialize(v, out, mapRef)
            }
            out.writeAscii(" >>")
        }
        is PdfRef -> when (val mapped = mapRef(obj)) {
            is PdfRef -> out.writeAscii("${mapped.num} ${mapped.gen} R")
            else -> serialize(mapped, out, mapRef)
        }
        // A stream can only be an indirect object; reaching one directly means a damaged file
        is PdfStream -> out.writeAscii("null")
    }
}
