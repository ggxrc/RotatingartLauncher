package com.app.ralaunch.feature.installer.plugins

import com.app.ralaunch.R
import com.app.ralaunch.RaLaunchApp
import com.app.ralaunch.core.common.util.FileUtils
import com.app.ralaunch.core.model.GameEngine
import com.app.ralaunch.feature.installer.BaseInstallPlugin
import com.app.ralaunch.feature.installer.GameDefinition
import com.app.ralaunch.feature.installer.GameDetectResult
import com.app.ralaunch.feature.installer.InstallCallback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

class DesktopGameInstallPlugin : BaseInstallPlugin() {
    private val love = GameDefinition("LÖVE", "", emptyList(), gameId = "LOVE")
    private val godot = GameDefinition("Godot", "", emptyList(), gameId = "Godot")
    override val pluginId = "desktop-game-packages"
    override val displayName = "LÖVE / Godot"
    override val supportedGames = listOf(love, godot)

    override fun detectGame(gameFile: File): GameDetectResult? = when {
        !gameFile.isFile -> null
        gameFile.extension.equals("love", ignoreCase = true) ->
            GameDetectResult(love.copy(displayName = gameFile.nameWithoutExtension, launchTarget = gameFile.name))
        gameFile.extension.equals("pck", ignoreCase = true) ->
            GameDetectResult(godot.copy(displayName = gameFile.nameWithoutExtension, launchTarget = gameFile.name))
        else -> null
    }

    override fun detectModLoader(modLoaderFile: File) = null

    override fun install(gameFile: File, modLoaderFile: File?, gameStorageRoot: File, callback: InstallCallback) {
        val app = RaLaunchApp.getInstance()
        installJob = CoroutineScope(Dispatchers.IO).launch {
            var complete = false
            try {
                val definition = requireNotNull(detectGame(gameFile)).definition
                val target = gameStorageRoot.resolve(gameFile.name)
                gameFile.inputStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                val engine = if (definition.gameId == godot.gameId) {
                    require(supportsGodotPack(target)) { app.getString(R.string.import_godot_invalid) }
                    GameEngine.GODOT
                } else {
                    require(ZipFile(target).use { it.getEntry("main.lua")?.isDirectory == false }) {
                        app.getString(R.string.import_love_invalid)
                    }
                    GameEngine.LOVE
                }
                val game = createGameItem(definition, gameStorageRoot, null).copy(launchEngine = engine)
                callback.onComplete(game)
                complete = true
            } catch (e: CancellationException) {
                callback.onCancelled()
                throw e
            } catch (e: Exception) {
                callback.onError(e.localizedMessage ?: app.getString(R.string.import_error_game_import_failed))
            } finally {
                if (!complete) FileUtils.deleteDirectoryRecursivelyWithinRoot(gameStorageRoot, gameStorageRoot.parentFile)
            }
        }
    }

    private fun supportsGodotPack(file: File): Boolean {
        if (file.length() < 100) return false
        val header = ByteArray(24)
        RandomAccessFile(file, "r").use { it.readFully(header) }
        val fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val magic = fields.int
        val format = fields.int
        val major = fields.int
        val minor = fields.int
        fields.int // patch version
        val flags = fields.int
        return magic == 0x43504447 && format == 2 && major == 4 && minor in 0..4 && flags and 1 == 0
    }
}
