package com.frscan.app.engine.pdf

import java.io.OutputStream
import java.lang.ref.SoftReference
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * PDF Standard Security Handler (ISO 32000-1 7.6.3 and ISO 32000-2 for revision 6): checks a
 * user or owner password and decrypts strings and streams. Supports RC4 40/128-bit (R2-R4),
 * AES-128 (AESV2) and AES-256 (AESV3, R5/R6). Pure JVM crypto (MD5, SHA-2, AES-CBC without
 * padding); RC4 is implemented here so behaviour never depends on a security provider.
 */
class PdfSecurityHandler private constructor(
    private val revision: Int,
    private val fileKey: ByteArray,
    private val streamMethod: CryptMethod,
    private val stringMethod: CryptMethod,
    private val encryptMetadata: Boolean
) {

    enum class CryptMethod { NONE, RC4, AES128, AES256 }

    companion object {
        private val PASSWORD_PADDING = byteArrayOf(
            0x28, 0xBF.toByte(), 0x4E, 0x5E, 0x4E, 0x75, 0x8A.toByte(), 0x41,
            0x64, 0x00, 0x4E, 0x56, 0xFF.toByte(), 0xFA.toByte(), 0x01, 0x08,
            0x2E, 0x2E, 0x00, 0xB6.toByte(), 0xD0.toByte(), 0x68, 0x3E, 0x80.toByte(),
            0x2F, 0x0C, 0xA9.toByte(), 0xFE.toByte(), 0x64, 0x53, 0x69, 0x7A
        )

        /**
         * Builds a handler for [encrypt] (the resolved /Encrypt dictionary) when [password]
         * opens the file as user or owner. Returns null for a wrong password; throws
         * [PdfFormatException] for security handlers other than /Standard.
         */
        fun open(encrypt: PdfDict, fileId: ByteArray, password: String): PdfSecurityHandler? {
            if (encrypt.name("Filter") != "Standard") throw PdfFormatException("Unsupported security handler")
            val v = (encrypt["V"] as? PdfNumber)?.asInt ?: 0
            val r = (encrypt["R"] as? PdfNumber)?.asInt ?: 2
            val o = (encrypt["O"] as? PdfString)?.bytes ?: throw PdfFormatException("Missing /O")
            val u = (encrypt["U"] as? PdfString)?.bytes ?: throw PdfFormatException("Missing /U")
            val p = (encrypt["P"] as? PdfNumber)?.asLong?.toInt() ?: 0
            val encryptMetadata = (encrypt["EncryptMetadata"] as? PdfBool)?.value ?: true

            val (streamMethod, stringMethod) = cryptMethods(encrypt, v)
            val key = if (r >= 5) {
                val oe = (encrypt["OE"] as? PdfString)?.bytes ?: throw PdfFormatException("Missing /OE")
                val ue = (encrypt["UE"] as? PdfString)?.bytes ?: throw PdfFormatException("Missing /UE")
                fileKeyR6(r, password, o, u, oe, ue)
            } else {
                val lengthBits = if (v >= 2) (encrypt["Length"] as? PdfNumber)?.asInt ?: 40 else 40
                val keyLen = if (r == 2) 5 else (lengthBits / 8).coerceIn(5, 16)
                fileKeyR4(r, keyLen, password, o, u, p, fileId, encryptMetadata)
            } ?: return null
            return PdfSecurityHandler(r, key, streamMethod, stringMethod, encryptMetadata)
        }

        private fun cryptMethods(encrypt: PdfDict, v: Int): Pair<CryptMethod, CryptMethod> {
            if (v < 4) return CryptMethod.RC4 to CryptMethod.RC4
            val filters = encrypt["CF"] as? PdfDict
            fun method(filterName: String?): CryptMethod {
                if (filterName == null || filterName == "Identity") return CryptMethod.NONE
                val cfm = (filters?.get(filterName) as? PdfDict)?.name("CFM")
                return when (cfm) {
                    "V2" -> CryptMethod.RC4
                    "AESV2" -> CryptMethod.AES128
                    "AESV3" -> CryptMethod.AES256
                    "None" -> CryptMethod.NONE
                    else -> if (v >= 5) CryptMethod.AES256 else CryptMethod.RC4
                }
            }
            return method(encrypt.name("StmF") ?: "Identity") to method(encrypt.name("StrF") ?: "Identity")
        }

        // ------------------------------------------------------------ revisions 2 to 4

        private fun padPassword(password: ByteArray): ByteArray {
            val out = ByteArray(32)
            val n = minOf(32, password.size)
            System.arraycopy(password, 0, out, 0, n)
            System.arraycopy(PASSWORD_PADDING, 0, out, n, 32 - n)
            return out
        }

        /** Candidate byte forms: PDFDocEncoding is close to Latin-1; some writers use UTF-8. */
        private fun passwordCandidates(password: String): List<ByteArray> {
            val latin = password.toByteArray(Charsets.ISO_8859_1)
            val utf8 = password.toByteArray(Charsets.UTF_8)
            return if (latin.contentEquals(utf8)) listOf(latin) else listOf(latin, utf8)
        }

        /** Algorithm 2: file key from a (user) password. */
        private fun computeKeyR4(
            r: Int,
            keyLen: Int,
            password: ByteArray,
            o: ByteArray,
            p: Int,
            fileId: ByteArray,
            encryptMetadata: Boolean
        ): ByteArray {
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(padPassword(password))
            md5.update(o, 0, minOf(32, o.size))
            md5.update(byteArrayOf(p.toByte(), (p shr 8).toByte(), (p shr 16).toByte(), (p shr 24).toByte()))
            md5.update(fileId)
            if (r >= 4 && !encryptMetadata) md5.update(byteArrayOf(-1, -1, -1, -1))
            var hash = md5.digest()
            if (r >= 3) {
                repeat(50) { hash = MessageDigest.getInstance("MD5").digest(hash.copyOf(keyLen)) }
            }
            return hash.copyOf(keyLen)
        }

        /** Algorithms 4 and 5: the /U value a key would produce. */
        private fun userCheck(r: Int, key: ByteArray, fileId: ByteArray): ByteArray {
            if (r == 2) return rc4(key, PASSWORD_PADDING)
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(PASSWORD_PADDING)
            md5.update(fileId)
            var x = rc4(key, md5.digest())
            for (i in 1..19) x = rc4(xorKey(key, i), x)
            return x
        }

        private fun xorKey(key: ByteArray, i: Int) = ByteArray(key.size) { (key[it].toInt() xor i).toByte() }

        private fun userKeyMatches(r: Int, key: ByteArray, u: ByteArray, fileId: ByteArray): Boolean {
            val expected = userCheck(r, key, fileId)
            val n = if (r == 2) 32 else 16
            if (u.size < n) return false
            for (i in 0 until n) if (expected[i] != u[i]) return false
            return true
        }

        private fun fileKeyR4(
            r: Int,
            keyLen: Int,
            password: String,
            o: ByteArray,
            u: ByteArray,
            p: Int,
            fileId: ByteArray,
            encryptMetadata: Boolean
        ): ByteArray? {
            for (candidate in passwordCandidates(password)) {
                // As user password
                val key = computeKeyR4(r, keyLen, candidate, o, p, fileId, encryptMetadata)
                if (userKeyMatches(r, key, u, fileId)) return key
                // As owner password (Algorithm 7): recover the user password from /O
                var hash = MessageDigest.getInstance("MD5").digest(padPassword(candidate))
                if (r >= 3) repeat(50) { hash = MessageDigest.getInstance("MD5").digest(hash) }
                val ownerKey = hash.copyOf(keyLen)
                var userPassword = o.copyOf(32)
                if (r == 2) {
                    userPassword = rc4(ownerKey, userPassword)
                } else {
                    for (i in 19 downTo 0) userPassword = rc4(xorKey(ownerKey, i), userPassword)
                }
                val key2 = computeKeyR4(r, keyLen, userPassword, o, p, fileId, encryptMetadata)
                if (userKeyMatches(r, key2, u, fileId)) return key2
            }
            return null
        }

        // ------------------------------------------------------------ revisions 5 and 6

        private fun fileKeyR6(
            r: Int,
            password: String,
            o: ByteArray,
            u: ByteArray,
            oe: ByteArray,
            ue: ByteArray
        ): ByteArray? {
            if (o.size < 48 || u.size < 48) return null
            val pwd = password.toByteArray(Charsets.UTF_8).let { if (it.size > 127) it.copyOf(127) else it }
            val u48 = u.copyOf(48)
            // Owner password first (it opens with full rights), then user password
            if (hashR6(r, pwd, o.copyOfRange(32, 40), u48).contentEquals(o.copyOf(32))) {
                val k = hashR6(r, pwd, o.copyOfRange(40, 48), u48)
                return aesCbcNoPadding(Cipher.DECRYPT_MODE, k, ByteArray(16), oe.copyOf(32))
            }
            if (hashR6(r, pwd, u.copyOfRange(32, 40), null).contentEquals(u.copyOf(32))) {
                val k = hashR6(r, pwd, u.copyOfRange(40, 48), null)
                return aesCbcNoPadding(Cipher.DECRYPT_MODE, k, ByteArray(16), ue.copyOf(32))
            }
            return null
        }

        /** Algorithm 2.B (R6) or plain SHA-256 (R5). */
        internal fun hashR6(r: Int, password: ByteArray, salt: ByteArray, userKey: ByteArray?): ByteArray {
            val extra = userKey ?: ByteArray(0)
            var k = MessageDigest.getInstance("SHA-256").run {
                update(password)
                update(salt)
                update(extra)
                digest()
            }
            if (r < 6) return k
            var round = 0
            while (true) {
                val block = password + k + extra
                val k1 = ByteArray(block.size * 64)
                for (i in 0 until 64) System.arraycopy(block, 0, k1, i * block.size, block.size)
                val e = aesCbcNoPadding(Cipher.ENCRYPT_MODE, k.copyOf(16), k.copyOfRange(16, 32), k1)
                var sum = 0
                for (i in 0 until 16) sum += e[i].toInt() and 0xFF
                val algorithm = when (sum % 3) {
                    0 -> "SHA-256"
                    1 -> "SHA-384"
                    else -> "SHA-512"
                }
                k = MessageDigest.getInstance(algorithm).digest(e)
                round++
                if (round >= 64 && (e[e.size - 1].toInt() and 0xFF) <= round - 32) break
            }
            return k.copyOf(32)
        }

        // ------------------------------------------------------------ primitives

        internal fun rc4(key: ByteArray, data: ByteArray): ByteArray {
            val s = IntArray(256) { it }
            var j = 0
            for (i in 0 until 256) {
                j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
                val t = s[i]; s[i] = s[j]; s[j] = t
            }
            val out = ByteArray(data.size)
            var i = 0
            j = 0
            for (n in data.indices) {
                i = (i + 1) and 0xFF
                j = (j + s[i]) and 0xFF
                val t = s[i]; s[i] = s[j]; s[j] = t
                out[n] = (data[n].toInt() xor s[(s[i] + s[j]) and 0xFF]).toByte()
            }
            return out
        }

        internal fun aesCbcNoPadding(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            return cipher.doFinal(data)
        }
    }

    /** Per-object key (Algorithm 1); AES-256 uses the file key directly. */
    private fun objectKey(method: CryptMethod, num: Int, gen: Int): ByteArray {
        if (method == CryptMethod.AES256) return fileKey
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(fileKey)
        md5.update(byteArrayOf(num.toByte(), (num shr 8).toByte(), (num shr 16).toByte(), gen.toByte(), (gen shr 8).toByte()))
        if (method == CryptMethod.AES128) md5.update(byteArrayOf(0x73, 0x41, 0x6C, 0x54)) // "sAlT"
        return md5.digest().copyOf(minOf(16, fileKey.size + 5))
    }

    private fun decrypt(method: CryptMethod, num: Int, gen: Int, data: ByteArray): ByteArray = when (method) {
        CryptMethod.NONE -> data
        CryptMethod.RC4 -> rc4(objectKey(method, num, gen), data)
        CryptMethod.AES128, CryptMethod.AES256 -> {
            if (data.size < 32 || data.size % 16 != 0) {
                ByteArray(0) // too short for IV + one block: empty string/stream
            } else {
                val plain = aesCbcNoPadding(
                    Cipher.DECRYPT_MODE, objectKey(method, num, gen), data.copyOf(16), data.copyOfRange(16, data.size)
                )
                val pad = plain[plain.size - 1].toInt() and 0xFF
                if (pad in 1..16 && pad <= plain.size) plain.copyOf(plain.size - pad) else plain
            }
        }
    }

    /** Decrypted size of a stream without decrypting it all (only the last AES block). */
    private fun decryptedLength(method: CryptMethod, num: Int, gen: Int, raw: PdfByteSource, pos: Long, len: Long): Long =
        when (method) {
            CryptMethod.NONE, CryptMethod.RC4 -> len
            CryptMethod.AES128, CryptMethod.AES256 -> {
                if (len < 32 || len % 16 != 0L) {
                    0L
                } else {
                    val tail = raw.readBytes(pos + len - 32, 32)
                    val last = aesCbcNoPadding(
                        Cipher.DECRYPT_MODE, objectKey(method, num, gen), tail.copyOf(16), tail.copyOfRange(16, 32)
                    )
                    val pad = last[15].toInt() and 0xFF
                    len - 16 - (if (pad in 1..16) pad else 0)
                }
            }
        }

    /**
     * Returns [obj] (read from indirect object [num] [gen]) with every string decrypted and,
     * for a stream, a source that decrypts its data on demand.
     */
    fun decryptObject(obj: PdfObj, num: Int, gen: Int): PdfObj = when (obj) {
        is PdfString -> PdfString(decrypt(stringMethod, num, gen, obj.bytes))
        is PdfArray -> PdfArray(obj.items.map { decryptObject(it, num, gen) })
        is PdfDict -> PdfDict(obj.map.mapValues { (_, v) -> decryptObject(v, num, gen) })
        is PdfStream -> decryptStream(obj, num, gen)
        else -> obj
    }

    private fun decryptStream(stream: PdfStream, num: Int, gen: Int): PdfStream {
        val dict = decryptObject(stream.dict, num, gen) as PdfDict
        val type = dict.name("Type")
        // Cross-reference streams are never encrypted; metadata only when EncryptMetadata
        val method = when {
            type == "XRef" -> CryptMethod.NONE
            type == "Metadata" && !encryptMetadata && revision >= 4 -> CryptMethod.NONE
            else -> streamMethod
        }
        if (method == CryptMethod.NONE) return PdfStream(dict, stream.source, stream.dataPos, stream.dataLength)
        val plainLength = decryptedLength(method, num, gen, stream.source, stream.dataPos, stream.dataLength)
        val source = DecryptedStreamSource(plainLength) {
            decrypt(method, num, gen, stream.source.readBytes(stream.dataPos, stream.dataLength.toInt()))
        }
        return PdfStream(dict, source, 0L, plainLength)
    }
}

/**
 * Stream data decrypted on demand. Only a soft reference to the plain bytes is kept, so copying
 * a large encrypted PDF holds about one decrypted stream in memory at a time.
 */
private class DecryptedStreamSource(
    override val size: Long,
    private val decryptAll: () -> ByteArray
) : PdfByteSource {
    private var cached: SoftReference<ByteArray>? = null

    private fun plain(): ByteArray {
        cached?.get()?.let { return it }
        val bytes = decryptAll()
        cached = SoftReference(bytes)
        return bytes
    }

    override fun byteAt(pos: Long): Int {
        val data = plain()
        return if (pos < 0 || pos >= data.size) -1 else data[pos.toInt()].toInt() and 0xFF
    }

    override fun readBytes(pos: Long, length: Int): ByteArray {
        val data = plain()
        if (pos < 0 || pos + length > data.size) throw PdfFormatException("Unexpected end of stream")
        return data.copyOfRange(pos.toInt(), pos.toInt() + length)
    }

    override fun copyTo(out: OutputStream, pos: Long, length: Long) {
        val data = plain()
        if (pos < 0 || pos + length > data.size) throw PdfFormatException("Unexpected end of stream")
        out.write(data, pos.toInt(), length.toInt())
    }

    override fun close() = Unit
}
