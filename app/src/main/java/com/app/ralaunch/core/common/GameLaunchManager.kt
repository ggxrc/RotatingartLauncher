package com.app.ralaunch.core.common

import android.content.Context
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import com.app.ralaunch.core.model.GameEngine
import com.app.ralaunch.core.platform.android.provider.RaLaunchFileProvider
import com.app.ralaunch.core.model.GameItem
import com.app.ralaunch.feature.game.ui.godot.GodotGameActivity
import com.app.ralaunch.feature.game.ui.sdl2.GameActivitySdl2
import com.app.ralaunch.core.logging.AppLog
import java.io.File

/**
 * 游戏启动管理器
 *
 * 使用新的存储结构: games/{GameDirName}/game_info.json
 * 所有路径都是相对于游戏目录的
 */
class GameLaunchManager(private val context: Context) {

    companion object {
        private const val TAG = "GameLaunchManager"
    }

    fun launchGame(game: GameItem, workshopSocket: String? = null): Boolean {
        AppLog.d(TAG, ">>> launchGame called for: ${game.displayedName}")
        AppLog.i(TAG, "launchGame called for: ${game.displayedName}, path: ${game.gameExePathRelative}")

        if (game.id.isBlank()) {
            AppLog.e(TAG, "Game storage ID is blank, cannot launch")
            return false
        }

        val gamePathFull = game.gameExePathFull
        if (gamePathFull == null) {
            AppLog.e(TAG, "Game storage path is null for game: ${game.displayedName}")
            return false
        }

        val gameFile = File(gamePathFull)

        if (!gameFile.exists() || !gameFile.isFile) {
            AppLog.e(TAG, "Assembly file not found: ${gameFile.absolutePath}")
            return false
        }

        if (game.launchEngine == GameEngine.GODOT) {
            GodotGameActivity.launch(context, gameFile)
            return true
        }

        if (game.launchEngine == GameEngine.LOVE) {
            if (!gameFile.extension.equals("love", ignoreCase = true) ||
                gameFile.canonicalFile.parentFile != File(requireNotNull(game.storageRootPathFull)).canonicalFile
            ) return false
            val uri = FileProvider.getUriForFile(context, RaLaunchFileProvider.AUTHORITY, gameFile)
            val mime = "application/x-love-game"
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).setPackage("org.love2d.android")
            val intent = if (view.resolveActivity(context.packageManager) != null) view else {
                Intent(Intent.ACTION_SEND).setType(mime).setPackage("org.love2d.android")
                    .putExtra(Intent.EXTRA_STREAM, uri)
            }
            intent.clipData = ClipData.newRawUri(gameFile.name, uri)
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            return true
        }

        // Everest (Celeste) gets the native mod-loading overlay; other games do not.
        val storageRoot = game.storageRootPathFull?.let(::File)
        val everestGameDir = storageRoot?.takeIf { root ->
            File(root, "EverestXDGFlag").exists() ||
                File(root, "Celeste.Mod.mm.dll").exists() ||
                (gameFile.name.equals("Celeste.dll", ignoreCase = true) &&
                    File(root, "Mods").isDirectory)
        }?.absolutePath
        GameActivitySdl2.launch(
            context = context,
            gameStorageId = game.id,
            everestGameDir = everestGameDir,
            workshopSocket = workshopSocket,
            gameId = game.gameId.takeIf { gameFile.name.equals("tModLoader.dll", true) }
        )
        return true
    }
}
