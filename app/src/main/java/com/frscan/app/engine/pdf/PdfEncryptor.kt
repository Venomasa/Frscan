package com.frscan.app.engine.pdf

import android.annotation.SuppressLint
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Locks a finished, unencrypted PDF with a password using the Standard security handler,
 * AES-256 (PDF 2.0 / ISO 32000-2, V 5 R 6), which every current PDF viewer opens. Every object
 * is rewritten with its strings and streams encrypted; stream data is encrypted while it is
 * copied, so memory use stays flat for large pages.
 */
object PdfEncryptor {

    /** All permissions; the password is required to open the file at all. */
    private const val ALL_PERMISSIONS = -4

    /** Values of the /Encrypt dictionary plus the file key they protect. */
    internal class Keys(
        val fileKey: ByteArray,
        val o: ByteArray,
        val u: ByteArray,
        val oe: ByteArray,
        val ue: ByteArray,
        val perms: ByteArray,
        val permissions: Int
    )

    /** Builds AES-256 (R6) keys for [password]; the owner password is the same password. */
    internal fun buildKeys(password: String, random: SecureRandom = SecureRandom()): Keys {
        val pwd = PdfSecurityHandler.prepareR6Password(password)
        val fileKey = ByteArray(32).also { random.nextBytes(it) }
        val zeroIv = ByteArray(16)
        try {
            val userValidationSalt = ByteArray(8).also { random.nextBytes(it) }
            val userKeySalt = ByteArray(8).also { random.nextBytes(it) }
            val u = PdfSecurityHandler.hashR6(6, pwd, userValidationSalt, null) + userValidationSalt + userKeySalt
            val ue = PdfSecurityHandler.aesCbcNoPadding(
                Cipher.ENCRYPT_MODE, PdfSecurityHandler.hashR6(6, pwd, userKeySalt, null), zeroIv, fileKey
            )

            val ownerValidationSalt = ByteArray(8).also { random.nextBytes(it) }
            val ownerKeySalt = ByteArray(8).also { random.nextBytes(it) }
            val o = PdfSecurityHandler.hashR6(6, pwd, ownerValidationSalt, u) + ownerValidationSalt + ownerKeySalt
            val oe = PdfSecurityHandler.aesCbcNoPadding(
                Cipher.ENCRYPT_MODE, PdfSecurityHandler.hashR6(6, pwd, ownerKeySalt, u), zeroIv, fileKey
            )

            val p = ALL_PERMISSIONS
            val permsPlain = ByteArray(16)
            for (i in 0 until 4) permsPlain[i] = (p shr (8 * i)).toByte()
            for (i in 4 until 8) permsPlain[i] = 0xFF.toByte()
            permsPlain[8] = 'T'.code.toByte() // metadata is encrypted
            permsPlain[9] = 'a'.code.toByte()
            permsPlain[10] = 'd'.code.toByte()
            permsPlain[11] = 'b'.code.toByte()
            val tail = ByteArray(4).also { random.nextBytes(it) }
            System.arraycopy(tail, 0, permsPlain, 12, 4)
            // ISO 32000-2 7.6.4.4.8 requires a single AES-ECB block for /Perms (one fixed 16-byte block)
            @SuppressLint("GetInstance")
            val perms = Cipher.getInstance("AES/ECB/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(fileKey, "AES"))
                doFinal(permsPlain)
            }
            return Keys(fileKey, o, u, oe, ue, perms, p)
        } finally {
            pwd.fill(0)
        }
    }

    /** Size of [plainLength] bytes after AES-CBC with a 16-byte IV and PKCS#7 padding. */
    fun encryptedLength(plainLength: Long): Long = 16L + (plainLength / 16L + 1L) * 16L

    /**
     * Writes an encrypted copy of [input] to [output]. Throws if [input] is already encrypted
     * or cannot be read. Returns the number of bytes written.
     */
    fun encrypt(input: File, output: File, password: String, random: SecureRandom = SecureRandom()): Long {
        require(password.isNotEmpty()) { "Empty password" }
        return PdfDocumentReader(FilePdfSource(input)).use { reader ->
            if (reader.isEncrypted) throw PdfFormatException("Already encrypted")
            val keys = buildKeys(password, random)
            try {
                FileOutputStream(output).use { out -> writeEncrypted(reader, keys, out, random) }
            } finally {
                keys.fileKey.fill(0)
            }
        }
    }

    private fun writeEncrypted(reader: PdfDocumentReader, keys: Keys, rawOut: OutputStream, random: SecureRandom): Long {
        val out = BufferedOutputStream(rawOut, 64 * 1024)
        var offset = 0L
        val counting = object : OutputStream() {
            override fun write(b: Int) {
                out.write(b)
                offset++
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
                offset += len
            }
        }

        fun ascii(s: String) = counting.write(s.toByteArray(StandardCharsets.US_ASCII))

        counting.write("%PDF-1.7\n%".toByteArray(StandardCharsets.US_ASCII) + byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

        val keySpec = SecretKeySpec(keys.fileKey, "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val iv = ByteArray(16)

        val offsets = HashMap<Int, Long>()
        var maxNum = 0
        for (num in reader.objectNumbers()) {
            val obj = reader.getObject(num)
            if (obj is PdfNull) continue
            if (obj is PdfStream && (obj.dict.name("Type") == "XRef" || obj.dict.name("Type") == "ObjStm")) continue
            maxNum = maxOf(maxNum, num)
            offsets[num] = offset
            ascii("$num 0 obj\n")
            when (obj) {
                is PdfStream -> {
                    val dict = ByteArrayOutputStream()
                    dict.write("<<".toByteArray(StandardCharsets.US_ASCII))
                    for ((k, v) in obj.dict.map) {
                        if (k == "Length") continue
                        dict.write(" /".toByteArray(StandardCharsets.US_ASCII))
                        dict.write(PdfName.escapeForWrite(k).toByteArray(StandardCharsets.ISO_8859_1))
                        dict.write(' '.code)
                        writeEncryptedValue(v, dict, keySpec, cipher, iv, random)
                    }
                    dict.write(" /Length ${encryptedLength(obj.dataLength)} >>".toByteArray(StandardCharsets.US_ASCII))
                    counting.write(dict.toByteArray())
                    ascii("\nstream\n")
                    random.nextBytes(iv)
                    counting.write(iv)
                    cipher.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv))
                    val shield = object : OutputStream() {
                        // CipherOutputStream.close() must flush the padding without closing the file
                        override fun write(b: Int) = counting.write(b)
                        override fun write(b: ByteArray, off: Int, len: Int) = counting.write(b, off, len)
                    }
                    CipherOutputStream(shield, cipher).use { enc ->
                        obj.source.copyTo(enc, obj.dataPos, obj.dataLength)
                    }
                    ascii("\nendstream\nendobj\n")
                }
                else -> {
                    val body = ByteArrayOutputStream()
                    writeEncryptedValue(obj, body, keySpec, cipher, iv, random)
                    counting.write(body.toByteArray())
                    ascii("\nendobj\n")
                }
            }
        }

        val trailer = reader.trailerDict
        val root = trailer["Root"] as? PdfRef ?: throw PdfFormatException("No document catalog")
        val info = trailer["Info"] as? PdfRef

        val encryptNum = maxNum + 1
        offsets[encryptNum] = offset
        ascii(
            "$encryptNum 0 obj\n<< /Filter /Standard /V 5 /R 6 /Length 256 " +
                "/CF << /StdCF << /AuthEvent /DocOpen /CFM /AESV3 /Length 32 >> >> /StmF /StdCF /StrF /StdCF " +
                "/O ${hex(keys.o)} /U ${hex(keys.u)} /OE ${hex(keys.oe)} /UE ${hex(keys.ue)} " +
                "/P ${keys.permissions} /Perms ${hex(keys.perms)} /EncryptMetadata true >>\nendobj\n"
        )

        val size = encryptNum + 1
        val freeNums = (1 until size).filter { it !in offsets }
        val nextFree = HashMap<Int, Int>(freeNums.size + 1)
        if (freeNums.isEmpty()) {
            nextFree[0] = 0
        } else {
            nextFree[0] = freeNums.first()
            for (i in freeNums.indices) {
                nextFree[freeNums[i]] = if (i + 1 < freeNums.size) freeNums[i + 1] else 0
            }
        }
        val xrefStart = offset
        ascii("xref\n0 $size\n")
        ascii(String.format(Locale.US, "%010d 65535 f \n", nextFree[0] ?: 0))
        for (num in 1 until size) {
            val off = offsets[num]
            if (off != null) {
                ascii(String.format(Locale.US, "%010d 00000 n \n", off))
            } else {
                ascii(String.format(Locale.US, "%010d 00001 f \n", nextFree[num] ?: 0))
            }
        }
        val id = hex(ByteArray(16).also { random.nextBytes(it) })
        ascii("trailer\n<< /Size $size /Root ${root.num} 0 R ")
        if (info != null && offsets.containsKey(info.num)) ascii("/Info ${info.num} 0 R ")
        ascii("/Encrypt $encryptNum 0 R /ID [$id $id] >>\nstartxref\n$xrefStart\n%%EOF\n")
        out.flush()
        return offset
    }

    /** Serializes [obj] with every string encrypted (AES-256-CBC, random IV, PKCS#7) and refs normalized to gen 0. */
    private fun writeEncryptedValue(
        obj: PdfObj,
        out: ByteArrayOutputStream,
        keySpec: SecretKeySpec,
        cipher: Cipher,
        iv: ByteArray,
        random: SecureRandom
    ) {
        when (obj) {
            is PdfString -> {
                random.nextBytes(iv)
                cipher.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv))
                out.write(hex(iv + cipher.doFinal(obj.bytes)).toByteArray(StandardCharsets.US_ASCII))
            }
            is PdfArray -> {
                out.write('['.code)
                obj.items.forEachIndexed { i, item ->
                    if (i > 0) out.write(' '.code)
                    writeEncryptedValue(item, out, keySpec, cipher, iv, random)
                }
                out.write(']'.code)
            }
            is PdfDict -> {
                out.write("<<".toByteArray(StandardCharsets.US_ASCII))
                for ((k, v) in obj.map) {
                    out.write(" /".toByteArray(StandardCharsets.US_ASCII))
                    out.write(PdfName.escapeForWrite(k).toByteArray(StandardCharsets.ISO_8859_1))
                    out.write(' '.code)
                    writeEncryptedValue(v, out, keySpec, cipher, iv, random)
                }
                out.write(" >>".toByteArray(StandardCharsets.US_ASCII))
            }
            is PdfRef -> out.write("${obj.num} 0 R".toByteArray(StandardCharsets.US_ASCII))
            // Numbers, names, booleans and null carry no secret text
            else -> serialize(obj, out) { PdfRef(it.num, 0) }
        }
    }

    private fun hex(bytes: ByteArray): String {
        val digits = "0123456789ABCDEF"
        val sb = StringBuilder(bytes.size * 2 + 2)
        sb.append('<')
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(digits[v ushr 4]).append(digits[v and 0x0F])
        }
        sb.append('>')
        return sb.toString()
    }
}
