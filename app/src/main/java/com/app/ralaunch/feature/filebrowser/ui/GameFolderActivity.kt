package com.app.ralaunch.feature.filebrowser.ui

import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.FileProvider
import com.app.ralaunch.core.platform.android.provider.RaLaunchFileProvider
import com.app.ralaunch.core.platform.runtime.GameLauncher
import com.app.ralaunch.core.theme.RaLaunchTheme
import java.io.File

class GameFolderActivity : ComponentActivity() {
    private fun allowed(file: File): Boolean {
        val saves = Environment.getExternalStorageDirectory().resolve(GameLauncher.DEFAULT_DATA_DIR_NAME)
        val games = getExternalFilesDir(null)?.resolve("games")
        return listOfNotNull(saves, games).any { file.startsWith(it.canonicalFile) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val folder = runCatching { File(requireNotNull(intent.getStringExtra("folder"))).canonicalFile }.getOrNull()
        if (folder == null || !allowed(folder) || !folder.isDirectory) {
            Toast.makeText(this, "Pasta do jogo indisponível", Toast.LENGTH_LONG).show()
            return finish()
        }
        setContent {
            RaLaunchTheme {
                Surface(Modifier.safeDrawingPadding()) {
                    FileBrowserScreenWrapper(
                        initialPath = folder.path,
                        title = folder.name,
                        onBack = { finish() },
                        onFileSelected = { path, _ ->
                            runCatching {
                                val file = File(path).canonicalFile
                                require(allowed(file) && file.isFile)
                                val uri = FileProvider.getUriForFile(this, RaLaunchFileProvider.AUTHORITY, file)
                                startActivity(Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(uri, contentResolver.getType(uri) ?: "application/octet-stream")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                            }.onFailure {
                                Toast.makeText(this, "Não foi possível abrir o arquivo", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                }
            }
        }
    }
}
