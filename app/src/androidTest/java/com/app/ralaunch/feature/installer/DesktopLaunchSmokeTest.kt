package com.app.ralaunch.feature.installer

import androidx.test.platform.app.InstrumentationRegistry
import com.app.ralaunch.core.common.GameLaunchManager
import com.app.ralaunch.core.di.service.GameRepositoryServiceV3
import com.app.ralaunch.core.model.GameEngine
import com.app.ralaunch.core.model.GameItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File

class DesktopLaunchSmokeTest {
    @Test
    fun importAndLaunchProvidedGame() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val path = args.getString("gamePath")
        assumeNotNull(path)
        val repo = GameRepositoryServiceV3(File(context.getExternalFilesDir(null), "engine-test").toPath())
        val installed = CompletableDeferred<GameItem>()
        GameInstaller(repo).install(requireNotNull(path), callback = object : InstallCallback {
            override fun onProgress(message: String, progress: Int) = Unit
            override fun onComplete(gameItem: GameItem) { installed.complete(gameItem) }
            override fun onError(error: String) { installed.completeExceptionally(AssertionError(error)) }
            override fun onCancelled() { installed.cancel() }
        })
        val game = withTimeout(120_000) { installed.await() }
        repo.upsert(game)
        assertTrue(GameLaunchManager(context).launchGame(game))
        if (game.launchEngine == GameEngine.GODOT) {
            val check = File(requireNotNull(game.storageRootPathFull), "userdata/check.txt")
            withTimeout(30_000) {
                while (!check.isFile || check.readText() != "ready") delay(100)
            }
        } else {
            delay(3_000)
        }
    }
}
