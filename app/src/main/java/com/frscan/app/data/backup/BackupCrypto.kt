package com.frscan.app.data.backup

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Thrown when restoring an encrypted backup without a password or with the wrong password. */
class BackupPasswordRequiredException(val wrongPassword: Boolean = false) :
    IOException(if (wrongPassword) "Wrong backup password" else "Backup password required")

/**
 * Streaming AES-256-GCM chunked encryption for Frscan backups (zero third-party libraries).
 *
 * Wire format:
 * - 5 bytes: magic `FRSC` + version `0x01`
 * - 16 bytes: random PBKDF2 salt
 * - 4 bytes: big-endian PBKDF2-HMAC-SHA256 iteration count
 * - 12 bytes: random 96-bit base nonce
 * - Repeated chunks until final chunk (`flags == 1`):
 *   - 1 byte: flags (`0` = intermediate, `1` = final chunk; authenticated in AAD to block truncation)
 *   - 4 bytes: big-endian ciphertext+tag length (`>= 16`)
 *   - N bytes: AES-256-GCM ciphertext + 128-bit auth tag, with per-chunk nonce derived by XORing
 *     the 64-bit chunk index into bytes 4..11 of the base nonce, and AAD = header || chunkIndex || flags.
 */
object BackupCrypto {

    private val MAGIC = byteArrayOf('F'.code.toByte(), 'R'.code.toByte(), 'S'.code.toByte(), 'C'.code.toByte(), 1)
    private const val SALT_LEN = 16
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8
    private const val DEFAULT_ITERATIONS = 120_000
    private const val MAX_ITERATIONS = 1_000_000
    private const val CHUNK_PLAIN_SIZE = 64 * 1024
    private const val MAX_CHUNK_CIPHER_SIZE = CHUNK_PLAIN_SIZE + TAG_BYTES + 1024

    const val HEADER_LEN = 5 + SALT_LEN + 4 + NONCE_LEN

    fun isEncryptedHeader(peek: ByteArray, length: Int = peek.size): Boolean {
        if (length < MAGIC.size) return false
        for (i in MAGIC.indices) if (peek[i] != MAGIC[i]) return false
        return true
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password, salt, iterations, 256)
        return try {
            val encoded = factory.generateSecret(spec).encoded
            try {
                SecretKeySpec(encoded, "AES")
            } finally {
                encoded.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    private fun chunkNonce(baseNonce: ByteArray, chunkIndex: Long): ByteArray {
        val out = baseNonce.copyOf()
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            out[4 + i] = (out[4 + i].toInt() xor ((chunkIndex ushr shift).toInt() and 0xFF)).toByte()
        }
        return out
    }

    private fun chunkAad(header: ByteArray, chunkIndex: Long, isFinal: Boolean): ByteArray {
        val buf = ByteBuffer.allocate(header.size + 9)
        buf.put(header)
        buf.putLong(chunkIndex)
        buf.put(if (isFinal) 1.toByte() else 0.toByte())
        return buf.array()
    }

    /** Wraps [target] so everything written is encrypted in 64 KB AES-256-GCM chunks. */
    fun encryptingOutputStream(
        target: OutputStream,
        password: String,
        random: SecureRandom = SecureRandom(),
        iterations: Int = DEFAULT_ITERATIONS
    ): OutputStream {
        require(password.isNotEmpty()) { "Backup password must not be empty" }
        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val baseNonce = ByteArray(NONCE_LEN).also { random.nextBytes(it) }
        val headerOut = ByteArrayOutputStream(HEADER_LEN)
        DataOutputStream(headerOut).apply {
            write(MAGIC)
            write(salt)
            writeInt(iterations)
            write(baseNonce)
            flush()
        }
        val header = headerOut.toByteArray()
        val key = deriveKey(password.toCharArray(), salt, iterations)
        target.write(header)

        return object : FilterOutputStream(target) {
            private val buf = ByteArray(CHUNK_PLAIN_SIZE)
            private var pos = 0
            private var chunkIndex = 0L
            private var closed = false
            private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            private val dataOut = DataOutputStream(target)

            override fun write(b: Int) {
                check(!closed) { "Stream closed" }
                if (pos == buf.size) emitChunk(isFinal = false)
                buf[pos++] = b.toByte()
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                check(!closed) { "Stream closed" }
                var offset = off
                var remaining = len
                while (remaining > 0) {
                    if (pos == buf.size) emitChunk(isFinal = false)
                    val take = minOf(buf.size - pos, remaining)
                    System.arraycopy(b, offset, buf, pos, take)
                    pos += take
                    offset += take
                    remaining -= take
                }
            }

            private fun emitChunk(isFinal: Boolean) {
                val nonce = chunkNonce(baseNonce, chunkIndex)
                cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
                cipher.updateAAD(chunkAad(header, chunkIndex, isFinal))
                val encrypted = cipher.doFinal(buf, 0, pos)
                dataOut.writeByte(if (isFinal) 1 else 0)
                dataOut.writeInt(encrypted.size)
                dataOut.write(encrypted)
                pos = 0
                chunkIndex++
            }

            override fun flush() {
                dataOut.flush()
            }

            override fun close() {
                if (closed) return
                closed = true
                try {
                    emitChunk(isFinal = true)
                    dataOut.flush()
                } finally {
                    buf.fill(0)
                    super.close()
                }
            }
        }
    }

    /**
     * Wraps an encrypted [source] stream (positioned at byte 0 of the `FRSC\x01` header) for
     * authenticated chunked decryption. Throws [BackupPasswordRequiredException] with
     * `wrongPassword = true` when the password is wrong or the file was tampered with.
     */
    fun decryptingInputStream(source: InputStream, password: String): InputStream {
        val dataIn = DataInputStream(source)
        val header = ByteArray(HEADER_LEN)
        try {
            dataIn.readFully(header)
        } catch (_: EOFException) {
            throw BackupFormatException("Truncated encrypted backup")
        }
        if (!isEncryptedHeader(header)) throw BackupFormatException("Not an encrypted Frscan backup")
        val salt = header.copyOfRange(5, 5 + SALT_LEN)
        val iterations = ByteBuffer.wrap(header, 5 + SALT_LEN, 4).int
        if (iterations !in 10_000..MAX_ITERATIONS) throw BackupFormatException("Unsupported encryption parameters")
        val baseNonce = header.copyOfRange(5 + SALT_LEN + 4, HEADER_LEN)
        val key = deriveKey(password.toCharArray(), salt, iterations)

        return object : FilterInputStream(source) {
            private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            private var plain = ByteArray(0)
            private var pos = 0
            private var chunkIndex = 0L
            private var finished = false

            private fun fill(): Boolean {
                if (finished) return false
                val flagByte = try {
                    dataIn.readUnsignedByte()
                } catch (_: EOFException) {
                    throw BackupFormatException("Truncated encrypted backup")
                }
                if (flagByte != 0 && flagByte != 1) throw BackupFormatException("Corrupt backup chunk flag")
                val isFinal = flagByte == 1
                val cipherLen = try {
                    dataIn.readInt()
                } catch (_: EOFException) {
                    throw BackupFormatException("Truncated encrypted backup")
                }
                if (cipherLen < TAG_BYTES || cipherLen > MAX_CHUNK_CIPHER_SIZE) {
                    throw BackupFormatException("Invalid encrypted chunk size")
                }
                val cipherBytes = ByteArray(cipherLen)
                try {
                    dataIn.readFully(cipherBytes)
                } catch (_: EOFException) {
                    throw BackupFormatException("Truncated encrypted backup")
                }
                val nonce = chunkNonce(baseNonce, chunkIndex)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
                cipher.updateAAD(chunkAad(header, chunkIndex, isFinal))
                plain = try {
                    cipher.doFinal(cipherBytes)
                } catch (_: AEADBadTagException) {
                    if (chunkIndex == 0L) {
                        throw BackupPasswordRequiredException(wrongPassword = true)
                    } else {
                        throw BackupFormatException("Backup file is damaged or tampered")
                    }
                }
                pos = 0
                chunkIndex++
                if (isFinal) finished = true
                return true
            }

            override fun read(): Int {
                while (pos >= plain.size) {
                    if (!fill()) return -1
                }
                return plain[pos++].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos >= plain.size) {
                    if (!fill()) return -1
                }
                val take = minOf(len, plain.size - pos)
                System.arraycopy(plain, pos, b, off, take)
                pos += take
                return take
            }
        }
    }
}
