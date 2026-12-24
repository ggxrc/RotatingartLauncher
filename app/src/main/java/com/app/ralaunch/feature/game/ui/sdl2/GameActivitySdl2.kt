package com.app.ralaunch.feature.game.ui.sdl2

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import android.view.MotionEvent
import com.app.ralaunch.core.logging.service.TouchInputDiagnostics
import android.view.KeyEvent
import android.widget.Toast
import com.app.ralaunch.R
import com.app.ralaunch.core.common.GameFullscreenManager
import org.koin.android.ext.android.inject
import com.app.ralaunch.core.platform.android.service.RefreshRateService
import com.app.ralaunch.core.common.SettingsAccess
import com.app.ralaunch.core.common.util.DensityAdapter
import com.app.ralaunch.core.common.util.LocaleManager
import com.app.ralaunch.core.error.ErrorHandler
import com.app.ralaunch.core.error.service.GameExitMonitor
import com.app.ralaunch.core.error.ui.CrashReportActivity
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.model.ThemeMode
import com.app.ralaunch.core.platform.runtime.GameLauncher
import com.app.ralaunch.core.platform.runtime.Sdl2Environment
import com.app.ralaunch.feature.steam.data.TmlSteamBridge
import com.app.ralaunch.feature.game.GameVirtualControlsManager
import com.app.ralaunch.feature.game.legacy.GameContract
import com.app.ralaunch.feature.game.legacy.GamePresenter
import androidx.appcompat.app.AppCompatDelegate
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.app.ralaunch.core.theme.RaLaunchTheme
import com.app.ralaunch.core.ui.ComposeViewTreeOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libsdl.app2.SDLActivity
import java.io.File
import java.io.RandomAccessFile

/**
 * SDL2 游戏运行界面（Android 视频后端）
 *
 * 分工：
 *  - 窗口 / Surface / 触摸 / 按键 / 剪贴板 / 手柄等由 SDL 的 Java 胶水层负责，
 *    我们不再自己创建 SurfaceView，窗口和 Surface 由 SDL2 Android 胶水层管理；
 *  - 游戏本体（.NET/Mono 程序集）仍由 [GamePresenter] 启动，跑在独立线程上
 *    （SDL_Init 与 GL 上下文都在该线程上建立，因此不能占用 UI 线程，
 *     否则 Activity 无法完成首帧绘制，系统会一直保留启动窗口导致「有日志没画面」）。
 */
class GameActivitySdl2 : SDLActivity(), GameContract.View, LifecycleOwner, SavedStateRegistryOwner,
    ActivityResultRegistryOwner {

    companion object {
        private const val TAG = "GameActivitySdl2"
        private const val CONTROL_EDITOR_REQUEST_CODE = 2001
        private const val GAME_STACK_SIZE_BYTES = 8L * 1024 * 1024

        const val EXTRA_GAME_STORAGE_ID = "GAME_STORAGE_ID"
        const val EXTRA_GAME_EXE_PATH = "GAME_EXE_PATH"
        const val EXTRA_GAME_ARGS = "GAME_ARGS"
        const val EXTRA_GAME_ID = "GAME_ID"
        const val EXTRA_GAME_RENDERER_OVERRIDE = "GAME_RENDERER_OVERRIDE"
        const val EXTRA_GAME_ENV_VARS = "GAME_ENV_VARS"
        const val EXTRA_EVEREST_GAME_DIR = "EVEREST_GAME_DIR"

        @Volatile
        var instance: GameActivitySdl2? = null
            private set

        @JvmStatic
        fun createLaunchIntent(context: Context, gameStorageId: String): Intent {
            require(gameStorageId.isNotBlank()) { "gameStorageId must not be blank" }
            return Intent(context, GameActivitySdl2::class.java).apply {
                putExtra(EXTRA_GAME_STORAGE_ID, gameStorageId)
            }
        }

        @JvmStatic
        fun createLaunchIntent(
            context: Context,
            gameExePath: String,
            gameArgs: Array<String>,
            gameId: String?,
            gameRendererOverride: String?,
            gameEnvVars: Map<String, String?> = emptyMap()
        ): Intent {
            require(gameExePath.isNotBlank()) { "gameExePath must not be blank" }
            return Intent(context, GameActivitySdl2::class.java).apply {
                putExtra(EXTRA_GAME_EXE_PATH, gameExePath)
                putExtra(EXTRA_GAME_ARGS, gameArgs)
                putExtra(EXTRA_GAME_ID, gameId)
                putExtra(EXTRA_GAME_RENDERER_OVERRIDE, gameRendererOverride)
                putExtra(EXTRA_GAME_ENV_VARS, HashMap(gameEnvVars))
            }
        }

        @JvmStatic
        fun launch(context: Context, gameStorageId: String, everestGameDir: String? = null, gameId: String? = null, workshopSocket: String? = null) {
            val intent = createLaunchIntent(context, gameStorageId).apply {
                workshopSocket?.let { putExtra(TmlSteamBridge.EXTRA, it) }
                gameId?.let { putExtra(EXTRA_GAME_ID, it) }
                everestGameDir?.let { putExtra(EXTRA_EVEREST_GAME_DIR, it) }
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            (context as? Activity)?.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }

        @JvmStatic
        fun launch(
            context: Context,
            gameExePath: String,
            gameArgs: Array<String>,
            gameId: String?,
            gameRendererOverride: String?,
            gameEnvVars: Map<String, String?> = emptyMap()
        ) {
            val intent = createLaunchIntent(
                context, gameExePath, gameArgs, gameId, gameRendererOverride, gameEnvVars
            ).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            (context as? Activity)?.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    // GamePresenter 负责启动游戏程序集
    private val presenter: GamePresenter = GamePresenter()

    // Compose（虚拟按键/悬浮菜单）需要的 ViewTree owners：SDL 胶水层是普通 Activity，不带这些
    private val composeOwner by lazy { ComposeViewTreeOwner(this) }

    override val lifecycle: Lifecycle get() = composeOwner.lifecycle
    override val savedStateRegistry: SavedStateRegistry get() = composeOwner.savedStateRegistry
    override val activityResultRegistry: ActivityResultRegistry get() = composeOwner.activityResultRegistry

    /** 游戏线程是否已启动（SDL Surface 就绪后才拉起） */
    @Volatile
    private var gameThreadStarted = false

    private var gameThread: Thread? = null

    // RAL 悬浮菜单（悬浮球）与虚拟按键
    private val virtualControlsManager = GameVirtualControlsManager()

    // Everest mod-loading overlay (Celeste only, see EXTRA_EVEREST_GAME_DIR)
    private var everestOverlayView: ComposeView? = null
    private var everestOverlayJob: Job? = null
    private var everestLoadingStatus by mutableStateOf<EverestLoadingStatus?>(null)
    private var everestFallbackLine by mutableStateOf<String?>(null)

    private var fullscreenManager: GameFullscreenManager? = null
    private val refreshRateService: RefreshRateService by inject()
    private val touchDiagnostics: TouchInputDiagnostics by inject()
    private val gameExitMonitor: GameExitMonitor by inject()

    // ==================== SDL 胶水层扩展点 ====================

    /**
     * 不启动 SDL 的 native main（SDL_main）线程：
     * RAL 的游戏入口是托管的 .NET/Mono 程序集，由 Java 侧在 Surface 就绪后拉起。
     * 这样窗口/Surface/输入仍由 SDL 胶水层负责，只是不用它跑 C 的 main()。
     */
    override fun shouldStartNativeMain(): Boolean = false

    override fun isNativeMainRunning(): Boolean = gameThread?.isAlive == true

    /**
     * 强制横屏。
     *
     * SDL 会按「创建窗口时的宽高」自行请求方向（h > w 时请求竖屏），从而覆盖 manifest 里的
     * screenOrientation，这里固定传横屏 hint。
     */
    override fun setOrientationBis(w: Int, h: Int, resizable: Boolean, hint: String?) {
        super.setOrientationBis(w, h, resizable, "LandscapeLeft LandscapeRight")
    }

    /**
     * 只加载 SDL2 本体（不加载 "main"）：后者在本工程是 libmain.so（RAL 核心 + 合成器 JNI），
     * 由 [GameLauncher] 按需加载，不需要 SDL 把它当成 app 主库。
     */
    override fun getLibraries(): Array<String> = arrayOf("SDL2")

    // ==================== 生命周期 ====================

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleManager.applyLanguage(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // A native abort kills this whole process, so leave a marker the launcher process can use to
        // notice (and report) a game that never got to exit cleanly. Removed again in onDestroy.
        gameExitMonitor.markSessionStarted(
            intent.getStringExtra(EXTRA_GAME_STORAGE_ID) ?: intent.getStringExtra(EXTRA_GAME_ID)
        )
        composeOwner.onCreate(savedInstanceState)
        DensityAdapter.adapt(this, true)
        applyThemeMode()
        // SDLActivity：创建 SurfaceView、注册输入与生命周期回调、加载 SDL2
        super.onCreate(savedInstanceState)

        instance = this
        presenter.attach(this)

        try {
            ErrorHandler.init(this)
        } catch (e: Exception) {
            AppLog.e(TAG, "设置 ErrorHandler 失败: ${e.message}")
        }

        try {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } catch (_: Exception) {
        }

        // FNA3D 走 OpenGL/ES3，并清掉 Vulkan/SDL_GPU/Mesa/旧合成器残留（见 Sdl2Environment）
        Sdl2Environment.apply()

        // Compose（虚拟按键 / 悬浮菜单）需要 ViewTree owners：SDL 的胶水层是普通 Activity，
        // 不提供这两个 owner。这里照 ComponentActivity 的做法挂到 decorView 上 —— 必须挂在
        // 祖先节点：ComposeView 附加时会从「根视图」（此处为 SDL 的 RelativeLayout）向上查找，
        // 只挂在 ComposeView 自身是找不到的（实测 FATAL: ViewTreeLifecycleOwner not found）。
        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)
        // SDL 的根布局也要挂一份：ComposeView 附加时是从「根视图」（这里是 SDL 的
        // RelativeLayout）开始向上找 owner 的，挂在最早能被查到的那一层最稳妥。
        mLayout?.let { layout ->
            layout.setViewTreeLifecycleOwner(this)
            layout.setViewTreeSavedStateRegistryOwner(this)
        }

        initializeFullscreenManager()
        initializeVirtualControls()
        initializeEverestLoadingOverlay()
        touchDiagnostics.startSession(this, "sdl2")
        requestHighRefreshRate("onCreate")

        AppLog.i(TAG, "=== GameActivitySdl2 (SDL2 · Android) Process Started ===")
        AppLog.i(TAG, "Game process PID: ${Process.myPid()}")
    }

    override fun onStart() {
        super.onStart()
        composeOwner.onStart()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touchDiagnostics.motion("activity-in", event, window.decorView) {
            "focus=${hasWindowFocus()} controls=${virtualControlsManager.controlLayout?.isControlsVisible}"
        }
        val handled = super.dispatchTouchEvent(event)
        touchDiagnostics.motion("activity-out", event, window.decorView) { "handled=$handled" }
        return handled
    }

    override fun onResume() {
        super.onResume()
        composeOwner.onResume()
        requestHighRefreshRate("onResume")
        startGameWhenSurfaceReady()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        fullscreenManager?.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            requestHighRefreshRate("onWindowFocusChanged")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // 先交给 Compose 的 ActivityResultRegistry（悬浮菜单里的图片选择器等）
        val handled = runCatching {
            composeOwner.dispatchResult(requestCode, resultCode, data)
        }.getOrDefault(false)
        if (handled) return
        if (requestCode == CONTROL_EDITOR_REQUEST_CODE && resultCode == RESULT_OK) {
            virtualControlsManager.onActivityResultReload()
        }
    }

    // ==================== RAL 悬浮菜单 / 虚拟按键 ====================

    private fun initializeFullscreenManager() {
        fullscreenManager = GameFullscreenManager(this).apply {
            enableFullscreen()
            configureIME()
        }
    }

    /**
     * 把 RAL 的虚拟按键层挂到 SDL 自己的视图树上。
     * SDLActivity 已把 SDLSurface 放进 mLayout，这里再把 ControlLayout + 悬浮球叠上去。
     */
    private fun initializeVirtualControls() {
        val layout = mLayout
        val surface = mSurface
        if (layout == null || surface == null) {
            AppLog.w(TAG, "SDL 视图树尚未就绪，跳过虚拟按键初始化")
            return
        }
        virtualControlsManager.initialize(
            activity = this,
            sdlLayout = layout,
            sdlSurface = surface,
            onExitGame = { finish() }
        )
        AppLog.i(TAG, "虚拟按键与悬浮菜单已挂载")
    }


    /**
     * Native loading screen over the black SDL surface while Everest loads
     * mods (Celeste only). Exact progress comes from the status file
     * EverestPatch writes in the game directory; without it, the last
     * Everest log line is shown as a fallback. The overlay always removes
     * itself in layers (EverestOverlayPolicy): patch completion signal,
     * log evidence, a short stall after progress stops, a bounded wait
     * when no progress ever arrives, or an absolute cap.
     */
    private fun initializeEverestLoadingOverlay() {
        val gameDirPath = intent.getStringExtra(EXTRA_EVEREST_GAME_DIR) ?: return
        val layout = mLayout ?: return
        val gameDir = File(gameDirPath)
        val statusFile = File(gameDir, EverestLoadingStatus.STATUS_FILE_NAME)
        runCatching { statusFile.delete() }

        val overlay = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@GameActivitySdl2)
            setViewTreeSavedStateRegistryOwner(this@GameActivitySdl2)
            setContent {
                RaLaunchTheme {
                    EverestLoadingOverlay(everestLoadingStatus, everestFallbackLine)
                }
            }
        }
        everestOverlayView = overlay
        layout.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        AppLog.i(TAG, "Everest loading overlay mounted for $gameDirPath")

        everestOverlayJob = CoroutineScope(Dispatchers.Main).launch {
            val startedAt = System.currentTimeMillis()
            var lastChangeAt = startedAt
            var lastSeen: EverestLoadingStatus? = null
            // Only log bytes appended after mount count as evidence; the
            // previous session's log tail must not dismiss the overlay.
            var logOffset = withContext(Dispatchers.IO) {
                runCatching { File(gameDir, "log.txt").length() }.getOrDefault(0L)
            }
            var logLoaded = false
            while (isActive) {
                val (status, fallback, appendedLog) = withContext(Dispatchers.IO) {
                    val parsed = runCatching {
                        if (statusFile.isFile) EverestLoadingStatus.parse(statusFile.readText()) else null
                    }.getOrNull()
                    val appended = readAppendedEverestLog(gameDir, logOffset)
                    Triple(parsed, if (parsed == null) lastEverestLogLine(gameDir) else null, appended)
                }
                logOffset = appendedLog.second
                if (!logLoaded && EverestLoadingStatus.logIndicatesLoaded(appendedLog.first)) {
                    logLoaded = true
                }
                if (status != lastSeen) {
                    lastSeen = status
                    lastChangeAt = System.currentTimeMillis()
                }
                everestLoadingStatus = status
                everestFallbackLine = fallback
                val now = System.currentTimeMillis()
                if (EverestOverlayPolicy.shouldDismiss(
                        status, logLoaded, startedAt, lastChangeAt, now
                    )
                ) {
                    if (status?.done == true || logLoaded) delay(800)
                    break
                }
                delay(250)
            }
            removeEverestLoadingOverlay()
        }
    }

    private fun removeEverestLoadingOverlay() {
        everestOverlayView?.let { view ->
            (view.parent as? android.view.ViewGroup)?.removeView(view)
        }
        everestOverlayView = null
        AppLog.i(TAG, "Everest loading overlay removed")
    }

    /**
     * Log text appended since [offset] plus the new offset. A shrinking
     * file (Everest truncating log.txt on boot) restarts from zero.
     */
    private fun readAppendedEverestLog(gameDir: File, offset: Long): Pair<String, Long> =
        runCatching {
            val log = File(gameDir, "log.txt")
            if (!log.isFile) return "" to 0L
            val length = log.length()
            val start = if (length < offset) 0L else offset
            if (length == start) return "" to length
            val cappedStart = maxOf(start, length - 65_536)
            RandomAccessFile(log, "r").use { raf ->
                raf.seek(cappedStart)
                val bytes = ByteArray((length - cappedStart).toInt())
                raf.readFully(bytes)
                String(bytes, Charsets.UTF_8) to length
            }
        }.getOrDefault("" to offset)

    /** Last meaningful line of Everest's log.txt, used only without patch progress. */
    private fun lastEverestLogLine(gameDir: File): String? = runCatching {
        val log = File(gameDir, "log.txt")
        if (!log.isFile) return null
        RandomAccessFile(log, "r").use { raf ->
            val start = (raf.length() - 16_384).coerceAtLeast(0)
            raf.seek(start)
            val bytes = ByteArray((raf.length() - start).toInt())
            raf.readFully(bytes)
            String(bytes, Charsets.UTF_8).lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .lastOrNull()
                ?.take(160)
        }
    }.getOrNull()

    /** 返回键：切换悬浮球可见性，不退出游戏 */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                virtualControlsManager.toggleFloatingBall()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * SDL 的 Surface 就绪后再拉起游戏。
     *
     * SDL_Init(SDL_INIT_VIDEO) 会向 Java 胶水层索取 Surface（EGL 窗口要用它），
     * 太早启动会拿到空 Surfac；这里等 SDLSurface 报告就绪。
     */
    private fun startGameWhenSurfaceReady() {
        if (gameThreadStarted || isFinishing || isDestroyed || !mIsResumedCalled) return

        val surfaceReady = runCatching {
            mSurface != null && mSurface.mIsSurfaceReady && mCurrentNativeState == NativeState.RESUMED
        }
            .getOrDefault(false)
        if (!surfaceReady) {
            window.decorView.postDelayed({ startGameWhenSurfaceReady() }, 50L)
            return
        }

        gameThreadStarted = true
        AppLog.i(TAG, "SDL Surface 就绪，启动游戏线程")

        // 关键：游戏主循环不能占用 UI 线程，否则本 Activity 无法完成首帧绘制，
        // 系统会一直保留启动窗口（Splash Screen）并把本 Activity 的图层判为 hidden，
        // 现象就是「日志一切正常、屏幕上却没有画面」。
        gameThread = Thread(null, {
            val code = runCatching { presenter.launchGame() }.getOrElse { error ->
                AppLog.e(TAG, "launchGame 异常: ${error.message}", error)
                -1
            }
            AppLog.i(TAG, "launchGame() -> $code")
            if (code != 0) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        getString(R.string.game_launch_failed_detail, GameLauncher.getLastErrorMessage()),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }, "ral-game", GAME_STACK_SIZE_BYTES).apply { start() }
    }

    private fun applyThemeMode() {
        val nightMode = when (SettingsAccess.themeMode) {
            ThemeMode.FOLLOW_SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        }
        AppCompatDelegate.setDefaultNightMode(nightMode)
    }

    @SuppressLint("MissingSuperCall")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 与 GameActivity 一致：返回键交给悬浮菜单，不做默认处理
    }

    override fun onPause() {
        composeOwner.onPause()
        super.onPause()
    }

    override fun onStop() {
        composeOwner.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        AppLog.d(TAG, "GameActivitySdl2.onDestroy()")
        gameExitMonitor.markSessionFinished()
        composeOwner.onDestroy()
        everestOverlayJob?.cancel()
        virtualControlsManager.stop()
        touchDiagnostics.stop()
        instance = null
        presenter.detach()
        super.onDestroy()

        // .NET runtime 不支持多次初始化：本 Activity 运行在独立进程，直接终止以确保干净状态
        Handler(Looper.getMainLooper()).postDelayed({
            AppLog.d(TAG, "Terminating game process to ensure clean .NET runtime state")
            Process.killProcess(Process.myPid())
            System.exit(0)
        }, 100)
    }

    // ==================== GameContract.View ====================

    override fun showToast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    override fun showError(title: String, message: String) {
        runOnUiThread { showToast("$title: $message") }
    }

    override fun showCrashReport(
        stackTrace: String,
        errorDetails: String,
        exceptionClass: String,
        exceptionMessage: String
    ) {
        CrashReportActivity.launch(
            context = this,
            stackTrace = stackTrace,
            errorDetails = errorDetails,
            exceptionClass = exceptionClass,
            exceptionMessage = exceptionMessage
        )
        finish()
    }

    override fun getStringRes(resId: Int): String = getString(resId)

    override fun getStringRes(resId: Int, vararg args: Any): String = getString(resId, *args)

    override fun runOnMainThread(action: () -> Unit) {
        runOnUiThread { action() }
    }

    override fun finishActivity() {
        finish()
    }

    override fun getActivityIntent(): Intent = intent

    private fun requestHighRefreshRate(caller: String) {
        refreshRateService.requestGameRefreshRate(
            this,
            mSurface?.holder?.surface,
            SettingsAccess.unlockRefreshRateLimit,
            caller
        )
    }

    override fun getAppVersionName(): String? {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            null
        }
    }
}
