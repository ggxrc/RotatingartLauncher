package com.app.ralaunch.feature.installer.plugins

import com.app.ralaunch.R
import com.app.ralaunch.RaLaunchApp
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.platform.runtime.GameLauncher
import com.app.ralaunch.feature.installer.*
import com.app.ralaunch.feature.patch.data.PatchManager
import org.koin.java.KoinJavaComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

/**
 * Celeste/Everest 安装插件
 */
class CelesteInstallPlugin : BaseInstallPlugin() {

    override val pluginId = "celeste"
    override val displayName: String
        get() = RaLaunchApp.getInstance().getString(R.string.install_plugin_display_name_celeste_everest)
    override val supportedGames = listOf(GameDefinition.CELESTE, GameDefinition.EVEREST)

    override fun detectGame(gameFile: File): GameDetectResult? {
        // Steam 下载得到的是目录（DepotDownloader 输出），直接以 Celeste.exe 判定
        if (gameFile.isDirectory) {
            return if (File(gameFile, GameDefinition.CELESTE.launchTarget).isFile) {
                GameDetectResult(GameDefinition.CELESTE)
            } else null
        }

        val fileName = gameFile.name.lowercase()

        if (fileName.endsWith(".zip") && fileName.contains("celeste")) {
            return GameDetectResult(GameDefinition.CELESTE)
        }

        return null
    }

    override fun detectModLoader(modLoaderFile: File): ModLoaderDetectResult? {
        ZipFile(modLoaderFile).use { zip ->
            val everestLibEntry = zip.getEntry("main/everest-lib")
            if (everestLibEntry != null) {
                return ModLoaderDetectResult(GameDefinition.EVEREST)
            }
        }
        return null
    }

    override fun install(
        gameFile: File,
        modLoaderFile: File?,
        gameStorageRoot: File,
        callback: InstallCallback
    ) {
        install(gameFile, modLoaderFile, gameStorageRoot, callback, everestBuild = null)
    }

    override fun install(
        gameFile: File,
        modLoaderFile: File?,
        gameStorageRoot: File,
        callback: InstallCallback,
        everestBuild: EverestBuild?
    ) {
        isCancelled = false

        installJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                withContext(Dispatchers.Main) {
                    callback.onProgress(
                        RaLaunchApp.getInstance().getString(R.string.install_starting),
                        0
                    )
                }

                if (!gameStorageRoot.exists()) gameStorageRoot.mkdirs()

                // 解压游戏本体（Steam 来源为目录，受管暂存目录直接 move，外部目录复制）
                val extractResult = if (gameFile.isDirectory) {
                    try {
                        if (installSteamDirectory(gameFile, gameStorageRoot)) {
                            GameExtractorUtils.ExtractResult.Success(gameStorageRoot)
                        } else {
                            GameExtractorUtils.ExtractResult.Error("copy failed")
                        }
                    } catch (e: Exception) {
                        GameExtractorUtils.ExtractResult.Error(e.message ?: "copy failed")
                    }
                } else GameExtractorUtils.extractZip(
                    zipFile = gameFile,
                    outputDir = gameStorageRoot,
                    progressCallback = { msg, progress ->
                        if (!isCancelled) {
                            val progressInt = (progress * 45).toInt().coerceIn(0, 45)
                            CoroutineScope(Dispatchers.Main).launch {
                                callback.onProgress(msg, progressInt)
                            }
                        }
                    }
                )
                
                when (extractResult) {
                    is GameExtractorUtils.ExtractResult.Error -> {
                        withContext(Dispatchers.Main) { callback.onError(extractResult.message) }
                        return@launch
                    }
                    is GameExtractorUtils.ExtractResult.Success -> { /* 继续 */ }
                }

                if (isCancelled) {
                    withContext(Dispatchers.Main) { callback.onCancelled() }
                    return@launch
                }

                var definition = GameDefinition.CELESTE

                // 安装 Everest
                if (modLoaderFile != null) {
                    withContext(Dispatchers.Main) {
                        callback.onProgress(
                            RaLaunchApp.getInstance().getString(R.string.install_everest),
                            55
                        )
                    }
                    installEverest(modLoaderFile, gameStorageRoot, callback, everestBuild)
                    definition = GameDefinition.EVEREST
                }

                // 提取图标
                withContext(Dispatchers.Main) {
                    callback.onProgress(
                        RaLaunchApp.getInstance().getString(R.string.install_extract_icon),
                        92
                    )
                }
                val iconPath = extractIcon(gameStorageRoot, definition)

                // 创建游戏信息文件 - outputDir 既是存储根目录也是实际游戏目录
                withContext(Dispatchers.Main) {
                    callback.onProgress(
                        RaLaunchApp.getInstance().getString(R.string.install_finishing),
                        98
                    )
                }
                createGameInfo(gameStorageRoot, definition, iconPath)

                // 创建 GameItem 并回调
                val gameItem = createGameItem(
                    definition = definition,
                    gameDir = gameStorageRoot,
                    iconPath = iconPath
                )

                withContext(Dispatchers.Main) {
                    callback.onProgress(
                        RaLaunchApp.getInstance().getString(R.string.install_complete),
                        100
                    )
                    callback.onComplete(gameItem)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    callback.onError(
                        e.message ?: RaLaunchApp.getInstance().getString(R.string.install_failed)
                    )
                }
            }
        }
    }

    private suspend fun installEverest(
        modLoaderFile: File,
        outputDir: File,
        callback: InstallCallback,
        everestBuild: EverestBuild?
    ) {
        val extractResult = GameExtractorUtils.extractZip(
            zipFile = modLoaderFile,
            outputDir = outputDir,
            sourcePrefix = "main",
            progressCallback = { msg, progress ->
                if (!isCancelled) {
                    val progressInt = 55 + (progress * 25).toInt().coerceIn(0, 25)
                    CoroutineScope(Dispatchers.Main).launch {
                        callback.onProgress(
                            RaLaunchApp.getInstance().getString(
                                R.string.install_everest_with_detail,
                                msg
                            ),
                            progressInt
                        )
                    }
                }
            }
        )

        when (extractResult) {
            is GameExtractorUtils.ExtractResult.Error -> throw Exception(extractResult.message)
            is GameExtractorUtils.ExtractResult.Success -> { /* 继续 */ }
        }

        // 安装 MonoMod 库
        withContext(Dispatchers.Main) {
            callback.onProgress(
                RaLaunchApp.getInstance().getString(R.string.install_monomod),
                85
            )
        }
        installMonoMod(outputDir)

        // 执行 Everest MiniInstaller
        withContext(Dispatchers.Main) {
            callback.onProgress(
                RaLaunchApp.getInstance().getString(R.string.install_everest_miniinstaller),
                90
            )
        }

        val patchManager: PatchManager? = try {
            KoinJavaComponent.getOrNull(PatchManager::class.java)
        } catch (e: Exception) { null }
        val patches = patchManager?.getPatchesByIds(
            listOf("com.app.ralaunch.everest.miniinstaller.fix")
        ) ?: emptyList()

        if (patches.size != 1) {
            throw Exception(
                RaLaunchApp.getInstance().getString(
                    R.string.install_everest_miniinstaller_patch_missing
                )
            )
        }

        val patchResult = GameLauncher.launchDotNetAssembly(
            outputDir.resolve("MiniInstaller.dll").toString(),
            arrayOf(),
            patches
        )

        outputDir.resolve("everest-launch.txt")
            .writeText("# Splash screen disabled by Rotating Art Launcher\n--disable-splash\n")
        outputDir.resolve("EverestXDGFlag")
            .writeText("") // 创建一个空文件作为标记，告诉 Everest 使用 XDG 数据目录（Linux/MacOS）

        if (patchResult != 0) {
            throw Exception(
                RaLaunchApp.getInstance().getString(
                    R.string.install_everest_miniinstaller_failed,
                    patchResult
                )
            )
        }

        // MiniInstaller com exit 0: registra a build instalada para o Olympus
        // enxergar (`ral-olympus.json`, mesmo schema que EverestVersionService
        // lê). Sem build determinável, nada é registrado — nunca se inventa
        // número. Falha aqui não falha a instalação.
        recordEverestVersion(
            outputDir,
            everestBuild ?: EverestVersionRecord.parseFileName(modLoaderFile.name)
        )
    }

    private fun recordEverestVersion(outputDir: File, build: EverestBuild?) {
        if (build == null || isCancelled) return
        try {
            val stateFile = File(outputDir, EverestVersionRecord.STATE_FILE_NAME)
            val existingText = stateFile.takeIf { it.isFile }?.readText()
            val textToWrite = EverestVersionRecord.stateTextToWrite(
                existingText = existingText,
                build = build,
                installedAt = System.currentTimeMillis()
            ) ?: return
            stateFile.writeText(textToWrite)
            AppLog.i(TAG, "Everest build registrada: ${build.version} (${build.branch})")
        } catch (e: Exception) {
            AppLog.w(TAG, "Não foi possível registrar a versão do Everest: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "CelesteInstallPlugin"
    }
}
