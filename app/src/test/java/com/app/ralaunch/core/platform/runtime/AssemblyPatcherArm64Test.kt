package com.app.ralaunch.core.platform.runtime

import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.logging.contract.Logger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AssemblyPatcherArm64Test {

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun silenceLogs() {
        AppLog.install(object : Logger {
            override fun v(tag: String, message: String) = 0
            override fun v(tag: String, message: String, throwable: Throwable?) = 0
            override fun d(tag: String, message: String) = 0
            override fun d(tag: String, message: String, throwable: Throwable?) = 0
            override fun i(tag: String, message: String) = 0
            override fun i(tag: String, message: String, throwable: Throwable?) = 0
            override fun w(tag: String, message: String) = 0
            override fun w(tag: String, message: String, throwable: Throwable?) = 0
            override fun e(tag: String, message: String) = 0
            override fun e(tag: String, message: String, throwable: Throwable?) = 0
        })
    }

    @After
    fun resetLogs() = AppLog.reset()

    /**
     * Smallest PE32+ image the patcher understands: DOS header, PE header, optional header with the
     * COM descriptor directory, one section, and (optionally) an IMAGE_COR20_HEADER.
     */
    private fun buildPe(
        machine: Int = 0x8664,
        optionalMagic: Int = 0x20B,
        hasClrHeader: Boolean = true,
        corFlags: Int = 0x1,
        readyToRun: Boolean = false
    ): ByteArray {
        val bytes = ByteBuffer.allocate(0x800).order(ByteOrder.LITTLE_ENDIAN)
        bytes.putShort(0, 0x5A4D)
        bytes.putInt(0x3C, 0x80)

        val pe = 0x80
        bytes.putInt(pe, 0x00004550)
        bytes.putShort(pe + 4, machine.toShort())
        bytes.putShort(pe + 6, 1) // one section
        bytes.putShort(pe + 20, 240) // size of optional header

        val optional = pe + 24
        bytes.putShort(optional, optionalMagic.toShort())
        if (hasClrHeader) bytes.putInt(optional + 112 + 14 * 8, 0x2000) // COM descriptor RVA
        bytes.putInt(optional + 112 + 14 * 8 + 4, if (hasClrHeader) 72 else 0)

        val section = optional + 240
        bytes.putInt(section + 8, 0x400) // virtual size
        bytes.putInt(section + 12, 0x2000) // virtual address
        bytes.putInt(section + 16, 0x400) // raw size
        bytes.putInt(section + 20, 0x400) // raw pointer

        val cor = 0x400
        bytes.putInt(cor, 72)
        bytes.putInt(cor + 16, corFlags)
        if (readyToRun) bytes.putLong(cor + 64, 0x1234L)
        return bytes.array()
    }

    private fun write(name: String, content: ByteArray): File =
        File(tmp.root, name).also { it.writeBytes(content) }

    private fun machineOf(file: File): Int =
        ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).getShort(0x80 + 4).toInt() and 0xFFFF

    @Test
    fun x64IlOnlyAssemblyIsRelabelledAsArm64() {
        val file = write("Steamworks.NET.dll", buildPe())

        assertTrue(AssemblyPatcher.patchPeMachineToArm64(file))

        assertEquals(0xAA64, machineOf(file))
    }

    @Test
    fun onlyTheMachineFieldChanges() {
        val original = buildPe()
        val file = write("a.dll", original)

        AssemblyPatcher.patchPeMachineToArm64(file)

        val patched = file.readBytes()
        val differing = original.indices.filter { original[it] != patched[it] }
        assertEquals(listOf(0x85), differing) // 0x8664 -> 0xAA64 only changes the high byte
    }

    @Test
    fun alreadyArm64AssemblyIsLeftAlone() {
        val file = write("a.dll", buildPe(machine = 0xAA64))

        assertFalse(AssemblyPatcher.patchPeMachineToArm64(file))
        assertEquals(0xAA64, machineOf(file))
    }

    @Test
    fun anyCpuI386AssemblyIsLeftAlone() {
        val file = write("a.dll", buildPe(machine = 0x14C, optionalMagic = 0x10B))

        assertFalse(AssemblyPatcher.patchPeMachineToArm64(file))
        assertEquals(0x14C, machineOf(file))
    }

    @Test
    fun nativeDllWithoutClrHeaderIsLeftAlone() {
        val file = write("native.dll", buildPe(hasClrHeader = false))

        assertFalse(AssemblyPatcher.patchPeMachineToArm64(file))
        assertEquals(0x8664, machineOf(file))
    }

    @Test
    fun readyToRunImageIsLeftAlone() {
        val file = write("r2r.dll", buildPe(readyToRun = true))

        assertFalse(AssemblyPatcher.patchPeMachineToArm64(file))
        assertEquals(0x8664, machineOf(file))
    }

    @Test
    fun mixedModeAssemblyIsLeftAlone() {
        val file = write("mixed.dll", buildPe(corFlags = 0x0))

        assertFalse(AssemblyPatcher.patchPeMachineToArm64(file))
        assertEquals(0x8664, machineOf(file))
    }

    @Test
    fun garbageAndTinyFilesAreIgnored() {
        assertFalse(AssemblyPatcher.patchPeMachineToArm64(write("tiny.dll", ByteArray(8))))
        assertFalse(AssemblyPatcher.patchPeMachineToArm64(write("junk.dll", ByteArray(0x800) { 0x41 })))
    }

    @Test
    fun directoryScanPatchesOnlyTopLevelDlls() {
        write("Steamworks.NET.dll", buildPe())
        write("AnyCpu.dll", buildPe(machine = 0x14C, optionalMagic = 0x10B))
        write("readme.txt", buildPe())
        File(tmp.root, "Mods").mkdir()
        File(tmp.root, "Mods/nested.dll").writeBytes(buildPe())

        val patched = AssemblyPatcher.ensureArm64CompatibleAssemblies(tmp.root.absolutePath)

        assertEquals(1, patched)
        assertEquals(0xAA64, machineOf(File(tmp.root, "Steamworks.NET.dll")))
        assertEquals(0x8664, machineOf(File(tmp.root, "readme.txt")))
        assertEquals(0x8664, machineOf(File(tmp.root, "Mods/nested.dll")))
    }
}
