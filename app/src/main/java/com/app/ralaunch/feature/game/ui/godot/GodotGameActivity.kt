package com.app.ralaunch.feature.game.ui.godot

import android.content.Context
import android.content.Intent
import org.godotengine.godot.GodotActivity
import java.io.File

class GodotGameActivity : GodotActivity() {
    private val pack by lazy { File(requireNotNull(intent.getStringExtra(EXTRA_PACK))) }

    override fun getCommandLine(): MutableList<String> = mutableListOf(
        "--main-pack", pack.absolutePath,
        "--rendering-method", "gl_compatibility",
        "--rendering-driver", "opengl3"
    )

    // Godot for Android uses the host activity's files directory for user://.
    override fun getFilesDir(): File = File(pack.parentFile, "userdata").also { it.mkdirs() }

    companion object {
        private const val EXTRA_PACK = "godot_pack"

        fun launch(context: Context, pack: File) {
            context.startActivity(
                Intent(context, GodotGameActivity::class.java)
                    .putExtra(EXTRA_PACK, pack.absolutePath)
                    .putExtra("new_launch_requested", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
