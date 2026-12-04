package com.app.ralaunch.core.platform.runtime

import android.content.Context
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.extractor.BasicSevenZipExtractor
import com.app.ralaunch.core.extractor.ExtractorCollection
import com.app.ralaunch.core.common.util.TemporaryFileAcquirer
import org.koin.java.KoinJavaComponent
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import com.google.gson.JsonParser

/**
 * 程序集补丁工具
 */
object AssemblyPatcher {
    private const val TAG = "AssemblyPatcher"
    const val MONOMOD_DIR = "monomod"
    private const val ASSETS_MONOMOD_ZIP = "MonoMod.zip"
    private const val BUNDLE_STATE_FILE = "bundle-state.json"

    private const val PE_MIN_FILE_SIZE = 0x200L
    private const val PE_DOS_MAGIC = 0x5A4D // "MZ"
    private const val PE_SIGNATURE = 0x00004550 // "PE\0\0"
    private const val PE_MACHINE_AMD64 = 0x8664
    private const val PE_MACHINE_ARM64 = 0xAA64
    private const val PE_OPTIONAL_MAGIC_PE32_PLUS = 0x20B
    private const val PE32_PLUS_CLR_DIRECTORY_OFFSET = 112 + 14 * 8 // data directory #14 (COM descriptor)
    private const val COMIMAGE_FLAGS_ILONLY = 0x1

    /** Refresh the shared bundle and existing game copies after an APK update. */
    @JvmStatic
    @Synchronized
    fun ensureMonoModForGame(context: Context, gameDirectory: String): Boolean {
        return try {
            val target = getMonoModInstallPath().toFile()
            val digest = MessageDigest.getInstance("SHA-256")
            context.assets.open(ASSETS_MONOMOD_ZIP).use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val bundleHash = digest.digest().joinToString("") { "%02x".format(it) }
            val marker = File(target, BUNDLE_STATE_FILE)
            val installedHash = runCatching {
                JsonParser.parseString(marker.readText()).asJsonObject.get("sha256").asString
            }.getOrNull()
            val complete = listOf("MonoMod.Utils.dll", "MonoMod.Core.dll", "MonoMod.RuntimeDetour.dll")
                .all { File(target, it).let { dll -> dll.isFile && dll.length() > 0 } }
            if (installedHash != bundleHash || !complete) {
                if (!extractMonoMod(context)) return false
                marker.writeText("{\"sha256\":\"$bundleHash\"}\n")
                AppLog.i(TAG, "Updated MonoMod bundle: $bundleHash")
            }
            applyMonoModPatches(context, gameDirectory, verboseLog = false) >= 0
        } catch (exception: Exception) {
            AppLog.e(TAG, "Failed to refresh MonoMod before game launch", exception)
            false
        }
    }

    @JvmStatic
    fun getMonoModInstallPath(): Path {
        val context: Context = KoinJavaComponent.get(Context::class.java)
        val externalFilesDir = context.getExternalFilesDir(null)
        return Paths.get(externalFilesDir?.absolutePath ?: "", MONOMOD_DIR)
    }

    @JvmStatic
    fun extractMonoMod(context: Context): Boolean {
        val targetDir = getMonoModInstallPath()
        AppLog.i(TAG, "正在解压 MonoMod 到 $targetDir")

        return try {
            TemporaryFileAcquirer().use { tfa ->
                Files.createDirectories(targetDir)
                val tempZip = tfa.acquireTempFilePath("monomod.zip")

                context.assets.open(ASSETS_MONOMOD_ZIP).use { input ->
                    Files.copy(input, tempZip, StandardCopyOption.REPLACE_EXISTING)
                }

                BasicSevenZipExtractor(
                    tempZip, Paths.get(""), targetDir,
                    object : ExtractorCollection.ExtractionListener {
                        override fun onProgress(message: String, progress: Float, state: HashMap<String, Any?>?) {
                            AppLog.d(TAG, "解压中: $message (${(progress * 100).toInt()}%)")
                        }
                        override fun onComplete(message: String, state: HashMap<String, Any?>?) {
                            AppLog.i(TAG, "MonoMod 解压完成")
                        }
                        override fun onError(message: String, ex: Exception?, state: HashMap<String, Any?>?) {
                            throw IllegalStateException("MonoMod extraction failed: $message", ex)
                        }
                    }
                ).extract()

                AppLog.i(TAG, "MonoMod 已解压到 $targetDir")
                true
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "解压 MonoMod 失败", e)
            false
        }
    }

    @JvmStatic
    fun applyMonoModPatches(context: Context, gameDirectory: String): Int {
        return applyMonoModPatches(context, gameDirectory, true)
    }

    @JvmStatic
    fun applyMonoModPatches(context: Context, gameDirectory: String, verboseLog: Boolean): Int {
        return try {
            val patchAssemblies = loadPatchArchive(context)
            if (patchAssemblies.isEmpty()) {
                if (verboseLog) AppLog.w(TAG, "MonoMod 目录为空或不存在")
                return 0
            }

            val gameDir = File(gameDirectory)
            val gameAssemblies = findGameAssemblies(gameDir)

            var patchedCount = 0
            for (assemblyFile in gameAssemblies) {
                val assemblyName = assemblyFile.name
                patchAssemblies[assemblyName]?.let { data ->
                    if (replaceAssembly(assemblyFile, data)) {
                        if (verboseLog) AppLog.d(TAG, "已替换: $assemblyName")
                        patchedCount++
                    }
                }
            }

            if (verboseLog) AppLog.i(TAG, "已应用 MonoMod 补丁，替换了 $patchedCount 个文件")
            patchedCount
        } catch (e: Exception) {
            AppLog.e(TAG, "应用补丁失败", e)
            -1
        }
    }

    /**
     * Re-labels x64-only managed assemblies in the top level of [gameDirectory] as ARM64.
     *
     * Some games ship pure-IL assemblies compiled with PlatformTarget=x64 (the Steamworks.NET.dll of
     * Celeste/Everest is one). CoreCLR on arm64 refuses to bind them ("The assembly architecture is not
     * compatible with the current process architecture"), which surfaces as a FileNotFoundException the
     * first time a method touching them is JIT-compiled. Because that happens inside the JIT, it aborts
     * the whole process (SIGABRT, "libc++abi: terminating") when MonoMod's JIT hook - installed by the
     * startup patches - sits between the JIT and the runtime.
     *
     * @return the number of files that were modified
     */
    @JvmStatic
    fun ensureArm64CompatibleAssemblies(gameDirectory: String): Int {
        val dlls = File(gameDirectory).listFiles { f -> f.isFile && f.name.endsWith(".dll", ignoreCase = true) }
            ?: return 0
        var patched = 0
        for (dll in dlls) {
            if (patchPeMachineToArm64(dll)) {
                patched++
                AppLog.i(TAG, "Re-labelled x64-only managed assembly as ARM64: ${dll.name}")
            }
        }
        return patched
    }

    /**
     * Rewrites the COFF machine type of a pure-IL (IL-only, no ReadyToRun code) PE32+ assembly from
     * AMD64 to ARM64. Anything else (native DLLs, ReadyToRun images, AnyCPU/ARM64 assemblies) is left
     * untouched.
     *
     * @return true when the file was modified
     */
    @JvmStatic
    fun patchPeMachineToArm64(file: File): Boolean {
        return try {
            RandomAccessFile(file, "rw").use { raf ->
                val length = raf.length()
                if (length < PE_MIN_FILE_SIZE) return false

                fun readAt(offset: Long, size: Int): ByteBuffer? {
                    if (offset < 0 || size < 0 || offset + size > length) return null
                    val bytes = ByteArray(size)
                    raf.seek(offset)
                    raf.readFully(bytes)
                    return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                }

                if ((readAt(0, 2)?.short?.toInt() ?: return false) != PE_DOS_MAGIC) return false
                val peOffset = (readAt(0x3C, 4)?.int ?: return false).toLong() and 0xFFFFFFFFL
                val coff = readAt(peOffset, 24) ?: return false
                if (coff.getInt(0) != PE_SIGNATURE) return false
                if ((coff.getShort(4).toInt() and 0xFFFF) != PE_MACHINE_AMD64) return false
                val sectionCount = coff.getShort(6).toInt() and 0xFFFF
                val optionalHeaderSize = coff.getShort(20).toInt() and 0xFFFF

                val optionalOffset = peOffset + 24
                val optional = readAt(optionalOffset, optionalHeaderSize) ?: return false
                if ((optional.getShort(0).toInt() and 0xFFFF) != PE_OPTIONAL_MAGIC_PE32_PLUS) return false
                if (optionalHeaderSize < PE32_PLUS_CLR_DIRECTORY_OFFSET + 8) return false

                val clrRva = optional.getInt(PE32_PLUS_CLR_DIRECTORY_OFFSET).toLong() and 0xFFFFFFFFL
                if (clrRva == 0L) return false // native image, not an assembly

                // Map the CLR header RVA to a file offset through the section table.
                val sections = readAt(optionalOffset + optionalHeaderSize, sectionCount * 40) ?: return false
                var clrFileOffset = -1L
                for (i in 0 until sectionCount) {
                    val virtualAddress = sections.getInt(i * 40 + 12).toLong() and 0xFFFFFFFFL
                    val rawSize = sections.getInt(i * 40 + 16).toLong() and 0xFFFFFFFFL
                    val rawPointer = sections.getInt(i * 40 + 20).toLong() and 0xFFFFFFFFL
                    if (clrRva >= virtualAddress && clrRva < virtualAddress + rawSize) {
                        clrFileOffset = rawPointer + (clrRva - virtualAddress)
                        break
                    }
                }
                if (clrFileOffset < 0) return false

                // IMAGE_COR20_HEADER: Flags @ 16, ManagedNativeHeader (ReadyToRun) @ 64.
                val cor = readAt(clrFileOffset, 72) ?: return false
                if (cor.getInt(16) and COMIMAGE_FLAGS_ILONLY == 0) return false
                if (cor.getLong(64) != 0L) return false

                raf.seek(peOffset + 4)
                raf.write(byteArrayOf((PE_MACHINE_ARM64 and 0xFF).toByte(), (PE_MACHINE_ARM64 shr 8).toByte()))
                true
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "Could not inspect/patch PE architecture of ${file.name}: ${e.message}")
            false
        }
    }

    private fun loadPatchArchive(context: Context): Map<String, ByteArray> {
        val assemblies = mutableMapOf<String, ByteArray>()
        try {
            val monoModPath = getMonoModInstallPath()
            val monoModDir = monoModPath.toFile()

            if (!monoModDir.exists() || !monoModDir.isDirectory) {
                AppLog.w(TAG, "MonoMod 目录不存在: $monoModPath")
                return assemblies
            }

            val dllFiles = findDllFiles(monoModDir)
            AppLog.d(TAG, "从 $monoModPath 找到 ${dllFiles.size} 个 DLL 文件")

            for (dllFile in dllFiles) {
                try {
                    val assemblyData = Files.readAllBytes(dllFile.toPath())
                    assemblies[dllFile.name] = assemblyData
                } catch (e: Exception) {
                    AppLog.w(TAG, "读取 DLL 失败: ${dllFile.name}", e)
                }
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "加载 MonoMod 补丁失败", e)
        }
        return assemblies
    }

    private fun findDllFiles(directory: File): List<File> {
        val dllFiles = mutableListOf<File>()
        directory.listFiles()?.forEach { file ->
            if (file.isDirectory) {
                dllFiles.addAll(findDllFiles(file))
            } else if (file.name.endsWith(".dll")) {
                dllFiles.add(file)
            }
        }
        return dllFiles
    }

    private fun findGameAssemblies(directory: File): List<File> {
        if (!directory.exists() || !directory.isDirectory) return emptyList()

        val assemblies = mutableListOf<File>()
        directory.listFiles()?.forEach { file ->
            if (file.isDirectory) {
                assemblies.addAll(findGameAssemblies(file))
            } else if (file.name.endsWith(".dll")) {
                assemblies.add(file)
            }
        }
        return assemblies
    }

    private fun replaceAssembly(targetFile: File, assemblyData: ByteArray): Boolean {
        return try {
            if (targetFile.length() == assemblyData.size.toLong() && targetFile.readBytes().contentEquals(assemblyData)) {
                return true
            }
            FileOutputStream(targetFile).use { it.write(assemblyData) }
            true
        } catch (e: Exception) {
            AppLog.e(TAG, "替换失败: ${targetFile.name}", e)
            false
        }
    }
}
