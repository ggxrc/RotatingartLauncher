package com.app.ralaunch.core.platform.runtime.dotnet

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.ResultReceiver
import androidx.core.content.IntentCompat
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.platform.runtime.GameLauncher
import com.app.ralaunch.feature.patch.data.PatchManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.java.KoinJavaComponent
import kotlin.coroutines.resume

/**
 * Runs a .NET tool assembly (e.g. Everest's MiniInstaller) in the dedicated `:dotnet_tool`
 * process. CoreCLR can be hosted only once per process, so tools that the launcher runs more
 * than once per session (Everest updates from Olympus) cannot use the launcher process itself.
 * The process exits after each run.
 */
class IsolatedDotNetToolService : Service() {

    companion object {
        private const val TAG = "IsolatedDotNetTool"
        private const val EXTRA_ASSEMBLY = "assembly"
        private const val EXTRA_ARGS = "args"
        private const val EXTRA_PATCH_IDS = "patch_ids"
        private const val EXTRA_RECEIVER = "receiver"
        private const val RESULT_EXIT_CODE_KEY = "exit_code"
        private const val RESULT_ERROR_KEY = "error"

        /**
         * Runs [assemblyPath] in the tool process and returns its exit code
         * (-1 when it could not start, -2 when the process died or timed out).
         */
        suspend fun run(
            context: Context,
            assemblyPath: String,
            args: Array<String> = emptyArray(),
            patchIds: List<String> = emptyList(),
            timeoutMs: Long = 15 * 60_000L
        ): Int {
            val appContext = context.applicationContext
            return withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { continuation ->
                    val handler = Handler(Looper.getMainLooper())
                    var finished = false
                    lateinit var connection: ServiceConnection

                    fun finish(code: Int) {
                        if (finished) return
                        finished = true
                        runCatching { appContext.unbindService(connection) }
                        if (continuation.isActive) continuation.resume(code)
                    }

                    val receiver = object : ResultReceiver(handler) {
                        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                            resultData?.getString(RESULT_ERROR_KEY)?.let { AppLog.e(TAG, "Tool error: $it") }
                            finish(resultData?.getInt(RESULT_EXIT_CODE_KEY, resultCode) ?: resultCode)
                        }
                    }
                    connection = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
                        override fun onServiceDisconnected(name: ComponentName?) {
                            // The process exits right after reporting; give the result time to arrive.
                            handler.postDelayed({
                                if (!finished) AppLog.e(TAG, "Tool process died before reporting a result")
                                finish(-2)
                            }, 3_000)
                        }
                    }

                    val intent = Intent(appContext, IsolatedDotNetToolService::class.java)
                        .putExtra(EXTRA_ASSEMBLY, assemblyPath)
                        .putExtra(EXTRA_ARGS, args)
                        .putExtra(EXTRA_PATCH_IDS, patchIds.toTypedArray())
                        .putExtra(EXTRA_RECEIVER, toParcelSafe(receiver))
                    appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                    appContext.startService(intent)
                    continuation.invokeOnCancellation { handler.post { finish(-2) } }
                }
            } ?: -2
        }

        /** Re-wraps an anonymous ResultReceiver subclass so the remote process can unparcel it. */
        private fun toParcelSafe(receiver: ResultReceiver): ResultReceiver {
            val parcel = android.os.Parcel.obtain()
            return try {
                receiver.writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                ResultReceiver.CREATOR.createFromParcel(parcel)
            } finally {
                parcel.recycle()
            }
        }
    }

    private val binder = Binder()

    @Volatile
    private var running = false

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val assembly = intent?.getStringExtra(EXTRA_ASSEMBLY)
        val receiver = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RECEIVER, ResultReceiver::class.java) }
        if (assembly == null || receiver == null || running) {
            receiver?.send(-1, Bundle().apply {
                putInt(RESULT_EXIT_CODE_KEY, -1)
                putString(RESULT_ERROR_KEY, if (running) "A tool is already running" else "Missing assembly")
            })
            return START_NOT_STICKY
        }
        running = true
        val args = intent.getStringArrayExtra(EXTRA_ARGS) ?: emptyArray()
        val patchIds = intent.getStringArrayExtra(EXTRA_PATCH_IDS)?.toList().orEmpty()

        Thread({
            var error: String? = null
            val code = try {
                val patches = if (patchIds.isEmpty()) emptyList() else {
                    KoinJavaComponent.getOrNull<PatchManager>(PatchManager::class.java)
                        ?.getPatchesByIds(patchIds)
                        .orEmpty()
                }
                if (patches.size != patchIds.size) {
                    AppLog.w(TAG, "Only ${patches.size}/${patchIds.size} patches found: $patchIds")
                }
                AppLog.i(TAG, "Running $assembly in pid ${Process.myPid()}")
                GameLauncher.launchDotNetAssembly(assembly, args, patches)
            } catch (t: Throwable) {
                AppLog.e(TAG, "Tool run failed", t)
                error = t.message ?: t.javaClass.name
                -1
            }
            AppLog.i(TAG, "$assembly exited with $code")
            receiver.send(code, Bundle().apply {
                putInt(RESULT_EXIT_CODE_KEY, code)
                error?.let { putString(RESULT_ERROR_KEY, it) }
            })
            // CoreCLR cannot be started again in this process: end it once the result is sent.
            Handler(Looper.getMainLooper()).postDelayed({
                stopSelf()
                Process.killProcess(Process.myPid())
            }, 500)
        }, "dotnet-tool").start()
        return START_NOT_STICKY
    }
}
