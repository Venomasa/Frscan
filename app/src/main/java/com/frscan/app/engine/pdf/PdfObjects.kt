package com.frscan.app.engine.pdf

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Minimal PDF object model used to copy original (vector) pages from imported PDFs into
 * exported files without rasterizing them. Pure Kotlin, no Android dependencies (unit-tested).
 */
sealed interface PdfObj

data object PdfNull : PdfObj

data class PdfBool(val value: Boolean) : PdfObj

/** Keeps the exact source token so numbers are re-serialized byte-for-byte. */
data class PdfNumber(val raw: String) : PdfObj {
    val asDouble: Double get() = raw.toDoubleOrNull() ?: 0.0
    val asInt: Int get() = raw.toDoubleOrNull()?.toInt() ?: 0
    val asLong: Long get() = raw.toDoubleOrNull()?.toLong() ?: 0L
}

/** Name without the leading slash, kept raw (including any #xx escapes). */
data class PdfName(val raw: String) : PdfObj

class PdfString(val bytes: ByteArray) : PdfObj {
    override fun equals(other: Any?): Boolean = other is PdfString && other.bytes.contentEquals(bytes)
    override fun hashCode(): Int = bytes.contentHashCode()
    override fun toString(): String = "PdfString(${bytes.size} bytes)"
}

data class PdfArray(val items: List<PdfObj>) : PdfObj

data class PdfDict(val map: Map<String, PdfObj>) : PdfObj {
    operator fun get(key: String): PdfObj? = map[key]
    fun name(key: String): String? = (map[key] as? PdfName)?.raw
}

data class PdfRef(val num: Int, val gen: Int) : PdfObj

/** A stream whose (still encoded) data lives in the source at [dataPos], [dataLength] bytes long. */
class PdfStream(
    val dict: PdfDict,
    val source: PdfByteSource,
    val dataPos: Long,
    val dataLength: Long
) : PdfObj {
    fun readRaw(): ByteArray {
        require(dataLength <= Int.MAX_VALUE) { "Stream too large" }
        return source.readBytes(dataPos, dataLength.toInt())
    }
}

class PdfFormatException(message: String) : IOException(message)

/** Random-access byte source so large PDFs never have to be loaded fully into memory. */
interface PdfByteSource : Closeable {
    val size: Long

    /** Returns the unsigned byte at [pos], or -1 past the end. */
    fun byteAt(pos: Long): Int

    fun readBytes(pos: Long, length: Int): ByteArray {
        val out = ByteArray(length)
        for (i in 0 until length) {
            val b = byteAt(pos + i)
            if (b < 0) throw PdfFormatException("Unexpected end of file")
            out[i] = b.toByte()
        }
        return out
    }

    /** Copies [length] bytes starting at [pos] to [out]. */
    fun copyTo(out: OutputStream, pos: Long, length: Long) {
        var p = pos
        var remaining = length
        val chunk = ByteArray(32 * 1024)
        while (remaining > 0) {
            val n = minOf(chunk.size.toLong(), remaining).toInt()
            for (i in 0 until n) {
                val b = byteAt(p + i)
                if (b < 0) throw PdfFormatException("Unexpected end of file")
                chunk[i] = b.toByte()
            }
            out.write(chunk, 0, n)
            p += n
            remaining -= n
        }
    }
}

class ByteArrayPdfSource(private val data: ByteArray) : PdfByteSource {
    override val size: Long get() = data.size.toLong()
    override fun byteAt(pos: Long): Int =
        if (pos < 0 || pos >= data.size) -1 else data[pos.toInt()].toInt() and 0xFF

    override fun readBytes(pos: Long, length: Int): ByteArray {
        if (pos < 0 || pos + length > data.size) throw PdfFormatException("Unexpected end of file")
        return data.copyOfRange(pos.toInt(), pos.toInt() + length)
    }

    override fun copyTo(out: OutputStream, pos: Long, length: Long) {
        if (pos < 0 || pos + length > data.size) throw PdfFormatException("Unexpected end of file")
        out.write(data, pos.toInt(), length.toInt())
    }

    override fun close() = Unit
}

/** File-backed source with a small block cache (keeps memory flat for 100+ MB PDFs). */
class FilePdfSource(file: File) : PdfByteSource {
    private val raf = RandomAccessFile(file, "r")
    override val size: Long = raf.length()

    private val blockSize = 64 * 1024
    private val maxBlocks = 16
    private val cache = object : LinkedHashMap<Long, ByteArray>(maxBlocks, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean =
            size > maxBlocks
    }

    private fun block(index: Long): ByteArray {
        cache[index]?.let { return it }
        val start = index * blockSize
        val len = minOf(blockSize.toLong(), size - start).toInt().coerceAtLeast(0)
        val buf = ByteArray(len)
        raf.seek(start)
        raf.readFully(buf)
        cache[index] = buf
        return buf
    }

    override fun byteAt(pos: Long): Int {
        if (pos < 0 || pos >= size) return -1
        val b = block(pos / blockSize)
        return b[(pos % blockSize).toInt()].toInt() and 0xFF
    }

    override fun readBytes(pos: Long, length: Int): ByteArray {
        if (pos < 0 || pos + length > size) throw PdfFormatException("Unexpected end of file")
        val out = ByteArray(length)
        raf.seek(pos)
        raf.readFully(out)
        return out
    }

    override fun copyTo(out: OutputStream, pos: Long, length: Long) {
        if (pos < 0 || pos + length > size) throw PdfFormatException("Unexpected end of file")
        raf.seek(pos)
        val chunk = ByteArray(64 * 1024)
        var remaining = length
        while (remaining > 0) {
            val n = minOf(chunk.size.toLong(), remaining).toInt()
            raf.readFully(chunk, 0, n)
            out.write(chunk, 0, n)
            remaining -= n
        }
    }

    override fun close() = raf.close()
}
