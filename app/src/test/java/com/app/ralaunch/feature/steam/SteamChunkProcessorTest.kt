package com.app.ralaunch.feature.steam

import com.app.ralaunch.feature.steam.data.download.SteamChunkProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class SteamChunkProcessorTest {

    private val keyBytes = ByteArray(32) { (it * 7 + 3).toByte() }
    private val keySpec = SecretKeySpec(keyBytes, "AES")
    private val ivBytes = ByteArray(16) { (it + 11).toByte() }

    private fun encryptChunk(payload: ByteArray): ByteArray {
        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
        ecb.init(Cipher.ENCRYPT_MODE, keySpec)
        val encIv = ecb.doFinal(ivBytes)

        val cbc = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cbc.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(ivBytes))
        val encPayload = cbc.doFinal(payload)
        return encIv + encPayload
    }

    private fun buildVZipFrame(raw: ByteArray): ByteArray {
        val opts = LZMA2Options(1)
        val props = byteArrayOf(0x5d.toByte(), 0x00, 0x10, 0x00, 0x00)
        val compressedOut = ByteArrayOutputStream()
        LZMAOutputStream(compressedOut, opts, raw.size.toLong()).use { it.write(raw) }
        val lzmaStream = compressedOut.toByteArray()
        // LZMAOutputStream writes a 13-byte .lzma header (5 props + 8 size); strip it for raw VZip payload.
        val rawProps = lzmaStream.copyOfRange(0, 5)
        val rawBody = lzmaStream.copyOfRange(13, lzmaStream.size)
        val out = ByteBuffer.allocate(7 + rawProps.size + rawBody.size + 10).order(ByteOrder.LITTLE_ENDIAN)
        out.put('V'.code.toByte()).put('Z'.code.toByte()).put('a'.code.toByte())
        out.putInt(0) // crc/timestamp
        out.put(if (rawProps.isEmpty()) props else rawProps)
        out.put(rawBody)
        out.putInt(0) // output crc
        out.putInt(raw.size)
        out.put('z'.code.toByte()).put('v'.code.toByte())
        return out.array()
    }

    private fun buildPkZipFrame(raw: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            zip.putNextEntry(ZipEntry("chunk"))
            zip.write(raw)
            zip.closeEntry()
        }
        return bos.toByteArray()
    }

    private fun buildVZstdFrame(raw: ByteArray): ByteArray {
        val out = ByteBuffer.allocate(8 + raw.size + 15).order(ByteOrder.LITTLE_ENDIAN)
        out.put('V'.code.toByte()).put('S'.code.toByte()).put('Z'.code.toByte()).put('a'.code.toByte())
        out.putInt(0)
        out.put(raw)
        out.putInt(0) // footer crc
        out.putInt(raw.size)
        out.putInt(0) // reserved
        out.put('z'.code.toByte()).put('s'.code.toByte()).put('v'.code.toByte())
        return out.array()
    }

    @Test
    fun `decrypts and verifies VZip LZMA chunk`() {
        val raw = "Terraria SteamPipe VZip chunk payload! ".repeat(40).toByteArray()
        val encrypted = encryptChunk(buildVZipFrame(raw))
        val checksum = SteamChunkProcessor.valveAdler32(raw, 0, raw.size)
        val dst = ByteArray(raw.size)

        SteamChunkProcessor().use { proc ->
            val n = proc.process(raw.size, checksum, encrypted, encrypted.size, ByteArray(encrypted.size), dst, keySpec)
            assertEquals(raw.size, n)
            assertArrayEquals(raw, dst)
        }
    }

    @Test
    fun `decrypts and verifies PKZip chunk`() {
        val raw = "Celeste SteamPipe PKZip chunk payload! ".repeat(25).toByteArray()
        val encrypted = encryptChunk(buildPkZipFrame(raw))
        val checksum = SteamChunkProcessor.valveAdler32(raw, 0, raw.size)
        val dst = ByteArray(raw.size)

        SteamChunkProcessor().use { proc ->
            val n = proc.process(raw.size, checksum, encrypted, encrypted.size, ByteArray(encrypted.size), dst, keySpec)
            assertEquals(raw.size, n)
            assertArrayEquals(raw, dst)
        }
    }

    @Test
    fun `decrypts and verifies VZstd container via injectable decompressor`() {
        val raw = "Modern SteamPipe VZstd container test!".repeat(20).toByteArray()
        val encrypted = encryptChunk(buildVZstdFrame(raw))
        val checksum = SteamChunkProcessor.valveAdler32(raw, 0, raw.size)
        val dst = ByteArray(raw.size)

        val identityZstd: (ByteArray, Int, ByteArray, Int, Int) -> Int = { d, dLen, s, sOff, sLen ->
            assertEquals(dLen, sLen)
            System.arraycopy(s, sOff, d, 0, sLen)
            sLen
        }
        SteamChunkProcessor(zstdDecompress = identityZstd).use { proc ->
            val n = proc.process(raw.size, checksum, encrypted, encrypted.size, ByteArray(encrypted.size), dst, keySpec)
            assertEquals(raw.size, n)
            assertArrayEquals(raw, dst)
        }
    }

    @Test(expected = IOException::class)
    fun `rejects corrupted Adler32 checksum`() {
        val raw = "Checksums must catch corruption!".repeat(10).toByteArray()
        val encrypted = encryptChunk(buildPkZipFrame(raw))
        val badChecksum = SteamChunkProcessor.valveAdler32(raw, 0, raw.size) xor 0x1234
        val dst = ByteArray(raw.size)

        SteamChunkProcessor().use { proc ->
            proc.process(raw.size, badChecksum, encrypted, encrypted.size, ByteArray(encrypted.size), dst, keySpec)
        }
    }

    @Test(expected = IOException::class)
    fun `rejects unexpected uncompressed length`() {
        val raw = "Length mismatch test!".repeat(10).toByteArray()
        val encrypted = encryptChunk(buildPkZipFrame(raw))
        val checksum = SteamChunkProcessor.valveAdler32(raw, 0, raw.size)
        val dst = ByteArray(raw.size + 5)

        SteamChunkProcessor().use { proc ->
            proc.process(raw.size + 5, checksum, encrypted, encrypted.size, ByteArray(encrypted.size), dst, keySpec)
        }
    }
}
