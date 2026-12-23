package com.app.ralaunch.feature.steam.data.download

import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdDecompressCtx
import org.tukaani.xz.BasicArrayCache
import org.tukaani.xz.LZMAInputStream
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.security.Provider
import java.security.Security
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Decrypts (AES-256 ECB IV + CBC payload), decompresses (`VSZa` Zstd, `VZa` LZMA,
 * or `PK\x03\x04` Zip), and verifies Valve's Adler-32 checksum for SteamPipe chunks.
 *
 * Uses Android's hardware-accelerated `AndroidOpenSSL` (Conscrypt) provider when
 * available instead of software BouncyCastle, and pools Zstd/LZMA state cleanly.
 */
internal class SteamChunkProcessor(
    private val zstdDecompress: ((dst: ByteArray, dstLen: Int, src: ByteArray, srcOffset: Int, srcLen: Int) -> Int)? = null
) : Closeable {

    private class CipherPair(val ecb: Cipher, val cbc: Cipher, val iv: ByteArray)

    private val aesProvider: Provider? = resolveFastAesProvider()
    private val lzmaArrayCache = BasicArrayCache()
    private val trackedZstdContexts = CopyOnWriteArrayList<ZstdDecompressCtx>()

    private val threadZstdCtx = object : ThreadLocal<ZstdDecompressCtx>() {
        override fun initialValue(): ZstdDecompressCtx =
            ZstdDecompressCtx().also { trackedZstdContexts.add(it) }
    }

    private val threadCiphers = object : ThreadLocal<CipherPair>() {
        override fun initialValue(): CipherPair {
            val ecb = if (aesProvider != null) {
                Cipher.getInstance("AES/ECB/NoPadding", aesProvider)
            } else {
                Cipher.getInstance("AES/ECB/NoPadding")
            }
            val cbc = if (aesProvider != null) {
                Cipher.getInstance("AES/CBC/PKCS5Padding", aesProvider)
            } else {
                Cipher.getInstance("AES/CBC/PKCS5Padding")
            }
            return CipherPair(ecb, cbc, ByteArray(16))
        }
    }

    /**
     * Processes one encrypted Steam depot chunk into [destination].
     * Caller supplies pooled [decryptScratch] (at least `encryptedLength - 16` bytes)
     * and [destination] (at least [expectedUncompressedLength] bytes).
     */
    fun process(
        expectedUncompressedLength: Int,
        expectedChecksum: Int,
        encrypted: ByteArray,
        encryptedLength: Int,
        decryptScratch: ByteArray,
        destination: ByteArray,
        keySpec: SecretKeySpec
    ): Int {
        require(encryptedLength >= 32) { "Encrypted chunk too short: $encryptedLength bytes" }
        require(destination.size >= expectedUncompressedLength) {
            "Destination buffer (${destination.size}) < expected ($expectedUncompressedLength)"
        }
        require(decryptScratch.size >= encryptedLength - 16) {
            "Decrypt scratch buffer (${decryptScratch.size}) < required (${encryptedLength - 16})"
        }

        val ciphers = threadCiphers.get()!!
        ciphers.ecb.init(Cipher.DECRYPT_MODE, keySpec)
        val ivRead = ciphers.ecb.doFinal(encrypted, 0, 16, ciphers.iv, 0)
        if (ivRead != 16) throw IOException("Failed to decrypt chunk IV ($ivRead != 16)")

        ciphers.cbc.init(Cipher.DECRYPT_MODE, keySpec, IvParameterSpec(ciphers.iv))
        val decryptedLen = ciphers.cbc.doFinal(encrypted, 16, encryptedLength - 16, decryptScratch, 0)
        if (decryptedLen < 16) {
            throw IOException("Decrypted chunk too short ($decryptedLen bytes)")
        }

        val written = when {
            decryptScratch[0] == 'V'.code.toByte() &&
                decryptScratch[1] == 'S'.code.toByte() &&
                decryptScratch[2] == 'Z'.code.toByte() &&
                decryptScratch[3] == 'a'.code.toByte() ->
                decompressVZstd(decryptScratch, decryptedLen, destination)

            decryptScratch[0] == 'V'.code.toByte() &&
                decryptScratch[1] == 'Z'.code.toByte() &&
                decryptScratch[2] == 'a'.code.toByte() ->
                decompressVZip(decryptScratch, decryptedLen, destination)

            decryptScratch[0] == 'P'.code.toByte() &&
                decryptScratch[1] == 'K'.code.toByte() &&
                decryptScratch[2] == 0x03.toByte() &&
                decryptScratch[3] == 0x04.toByte() ->
                decompressPkZip(decryptScratch, decryptedLen, destination)

            else -> {
                val magic = bytesToHex(decryptScratch.copyOfRange(0, 4))
                throw IOException("Unexpected depot chunk compression magic: $magic")
            }
        }

        if (written != expectedUncompressedLength) {
            throw IOException("Decompressed length mismatch (got $written, expected $expectedUncompressedLength)")
        }

        val checksum = valveAdler32(destination, 0, written)
        if (checksum != expectedChecksum) {
            throw IOException("Chunk Adler-32 mismatch (got $checksum, expected $expectedChecksum)")
        }
        return written
    }

    private fun decompressVZstd(src: ByteArray, srcLen: Int, dst: ByteArray): Int {
        // Header: 8 bytes ("VSZa" + crc32); Footer: 15 bytes (crc32 + size + pad + "zsv")
        if (srcLen < VZSTD_HEADER_SIZE + VZSTD_FOOTER_SIZE) {
            throw IOException("VZstd chunk too short: $srcLen bytes")
        }
        if (src[srcLen - 3] != 'z'.code.toByte() ||
            src[srcLen - 2] != 's'.code.toByte() ||
            src[srcLen - 1] != 'v'.code.toByte()
        ) {
            throw IOException("Invalid VZstd footer")
        }
        val sizeDecompressed = readIntLE(src, srcLen - VZSTD_FOOTER_SIZE + 4)
        if (sizeDecompressed < 0 || sizeDecompressed > dst.size) {
            throw IOException("Invalid VZstd uncompressed size: $sizeDecompressed (dst=${dst.size})")
        }
        val payloadLen = srcLen - VZSTD_HEADER_SIZE - VZSTD_FOOTER_SIZE
        val custom = zstdDecompress
        val actual = if (custom != null) {
            custom(dst, sizeDecompressed, src, VZSTD_HEADER_SIZE, payloadLen)
        } else {
            val ctx = threadZstdCtx.get()!!
            val res = ctx.decompressByteArray(dst, 0, sizeDecompressed, src, VZSTD_HEADER_SIZE, payloadLen)
            if (Zstd.isError(res.toLong())) {
                throw IOException("Zstd decompression failed: ${Zstd.getErrorName(res.toLong())}")
            }
            res
        }
        if (actual != sizeDecompressed) {
            throw IOException("VZstd decompressed size mismatch (got $actual, expected $sizeDecompressed)")
        }
        return actual
    }

    private fun decompressVZip(src: ByteArray, srcLen: Int, dst: ByteArray): Int {
        // Header: 7 bytes ("VZa" + crc/ts) + 5 bytes LZMA props; Footer: 10 bytes (crc + size + "zv")
        if (srcLen < VZIP_HEADER_SIZE + VZIP_FOOTER_SIZE) {
            throw IOException("VZip chunk too short: $srcLen bytes")
        }
        if (src[srcLen - 2] != 'z'.code.toByte() || src[srcLen - 1] != 'v'.code.toByte()) {
            throw IOException("Invalid VZip footer")
        }
        val propsByte = src[7]
        val dictSize = readIntLE(src, 8)
        val sizeDecompressed = readIntLE(src, srcLen - 6)
        if (sizeDecompressed < 0 || sizeDecompressed > dst.size) {
            throw IOException("Invalid VZip uncompressed size: $sizeDecompressed (dst=${dst.size})")
        }
        val compressedLen = srcLen - VZIP_HEADER_SIZE - VZIP_FOOTER_SIZE
        LZMAInputStream(
            ByteArrayInputStream(src, VZIP_HEADER_SIZE, compressedLen),
            sizeDecompressed.toLong(),
            propsByte,
            dictSize,
            null,
            lzmaArrayCache
        ).use { lzma ->
            var offset = 0
            while (offset < sizeDecompressed) {
                val read = lzma.read(dst, offset, sizeDecompressed - offset)
                if (read <= 0) break
                offset += read
            }
            if (offset != sizeDecompressed) {
                throw IOException("VZip decompressed size mismatch (got $offset, expected $sizeDecompressed)")
            }
            return offset
        }
    }

    private fun decompressPkZip(src: ByteArray, srcLen: Int, dst: ByteArray): Int {
        ZipInputStream(ByteArrayInputStream(src, 0, srcLen), Charsets.UTF_8).use { zip ->
            zip.nextEntry ?: throw IOException("PKZip chunk contains no entry")
            var offset = 0
            while (offset < dst.size) {
                val read = zip.read(dst, offset, dst.size - offset)
                if (read <= 0) break
                offset += read
            }
            if (zip.read() != -1) {
                throw IOException("PKZip entry exceeds destination buffer (${dst.size})")
            }
            return offset
        }
    }

    override fun close() {
        for (ctx in trackedZstdContexts) {
            runCatching { ctx.close() }
        }
        trackedZstdContexts.clear()
    }

    companion object {
        private const val VZSTD_HEADER_SIZE = 8
        private const val VZSTD_FOOTER_SIZE = 15
        private const val VZIP_HEADER_SIZE = 12
        private const val VZIP_FOOTER_SIZE = 10
        private const val ADLER_BASE = 65521
        private const val ADLER_NMAX = 5552
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        internal fun resolveFastAesProvider(): Provider? {
            Security.getProvider("AndroidOpenSSL")?.let { return it }
            return Security.getProviders().firstOrNull {
                it.name != "BC" && it.getService("Cipher", "AES") != null
            }
        }

        private fun readIntLE(buf: ByteArray, offset: Int): Int =
            (buf[offset].toInt() and 0xFF) or
                ((buf[offset + 1].toInt() and 0xFF) shl 8) or
                ((buf[offset + 2].toInt() and 0xFF) shl 16) or
                ((buf[offset + 3].toInt() and 0xFF) shl 24)

        /** Valve's Adler-32 variant seeded with 0 (not 1). Zero-allocation 16x unrolled. */
        fun valveAdler32(buffer: ByteArray, offset: Int, length: Int): Int {
            var s1 = 0L
            var s2 = 0L
            var idx = offset
            val end = offset + length
            while (idx < end) {
                val blockEnd = minOf(idx + ADLER_NMAX, end)
                while (blockEnd - idx >= 16) {
                    s1 += buffer[idx].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 1].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 2].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 3].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 4].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 5].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 6].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 7].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 8].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 9].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 10].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 11].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 12].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 13].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 14].toInt() and 0xFF; s2 += s1
                    s1 += buffer[idx + 15].toInt() and 0xFF; s2 += s1
                    idx += 16
                }
                while (idx < blockEnd) {
                    s1 += buffer[idx].toInt() and 0xFF
                    s2 += s1
                    idx++
                }
                s1 %= ADLER_BASE
                s2 %= ADLER_BASE
            }
            return ((s2 shl 16) or s1).toInt()
        }

        fun bytesToHex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                out[i * 2] = HEX_CHARS[v ushr 4]
                out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(out)
        }
    }
}
