package com.app.ralaunch.core.di.service

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import com.app.ralaunch.core.common.DynamicColorManager
import com.app.ralaunch.core.common.SettingsAccess
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.core.config.ThemeConfig
import com.app.ralaunch.core.di.contract.IThemeManagerServiceV1
import com.app.ralaunch.core.model.BackgroundType
import com.app.ralaunch.core.model.DarkThemeStyle
import com.app.ralaunch.core.model.ThemeMode
import com.app.ralaunch.core.theme.DesignTokens
import com.app.ralaunch.core.theme.resolveThemeVariant

/**
 * 主题管理器 - Android 实现
 * 负责管理主题应用（主题模式、背景设置、动态颜色等）
 * 
 * 实现核心层的 IThemeManagerServiceV1 接口
 */
class ThemeManagerServiceV1(private val activity: AppCompatActivity) : IThemeManagerServiceV1 {

    companion object {
        private const val TAG = "ThemeManagerServiceV1"
    }

    private val settingsManager: SettingsAccess = SettingsAccess
    private val dynamicColorManager: DynamicColorManager = DynamicColorManager.getInstance()

    /**
     * 从设置中应用主题（包括深色/浅色模式和动态颜色）
     */
    fun applyThemeFromSettings() {
        applyNightMode()
        applyDynamicColors()
    }

    /**
     * 应用深色/浅色模式
     */
    private fun applyNightMode() {
        when (settingsManager.themeMode) {
            ThemeMode.FOLLOW_SYSTEM ->
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
            ThemeMode.DARK ->
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
            ThemeMode.LIGHT ->
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        }
    }

    /**
     * Keeps the system starting window (cold-start splash) on the app's theme, so a cold start
     * never flashes the other variant (design.md §7.3). The system draws that window before any
     * app code runs, from the theme stored by [android.window.SplashScreen.setSplashScreenTheme];
     * calling it whenever the theme changes keeps the stored one current. API 33+ only; older
     * versions keep the static night-qualified window background.
     */
    fun syncStartingWindowTheme(
        mode: ThemeMode = settingsManager.themeMode,
        darkStyle: DarkThemeStyle = settingsManager.darkThemeStyle
    ) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        val amoled = darkStyle == DarkThemeStyle.AMOLED
        val style = when (mode) {
            ThemeMode.LIGHT -> com.app.ralaunch.R.style.StartingWindow_Light
            ThemeMode.DARK -> if (amoled) com.app.ralaunch.R.style.StartingWindow_Amoled else com.app.ralaunch.R.style.StartingWindow_Dark
            ThemeMode.FOLLOW_SYSTEM -> if (amoled) com.app.ralaunch.R.style.StartingWindow_FollowAmoled else com.app.ralaunch.R.style.StartingWindow_FollowDark
        }
        runCatching { activity.splashScreen.setSplashScreenTheme(style) }
            .onFailure { AppLog.w(TAG, "setSplashScreenTheme failed: ${it.message}") }
    }

    /**
     * 应用动态颜色主题
     */
    fun applyDynamicColors() {
        try {
            dynamicColorManager.applyDynamicColors(activity)
            AppLog.i(TAG, "动态颜色主题已应用")
        } catch (e: Exception) {
            AppLog.e(TAG, "应用动态颜色失败: ${e.message}", e)
        }
    }

    /**
     * 应用自定义主题颜色
     */
    fun applyCustomThemeColor(color: Int) {
        try {
            settingsManager.themeColor = color
            dynamicColorManager.applyCustomThemeColor(activity, color)
            AppLog.i(TAG, "自定义主题颜色已应用: ${String.format("#%06X", 0xFFFFFF and color)}")
        } catch (e: Exception) {
            AppLog.e(TAG, "应用自定义主题颜色失败: ${e.message}", e)
        }
    }

    /**
     * 应用背景设置
     * 
     * 注：背景图片和视频由 Compose 层处理（AppThemeState + BackgroundLayer）
     * 此方法仅设置 window 级别的背景色作为底层
     */
    fun applyBackgroundFromSettings() {
        val type = settingsManager.backgroundType
        AppLog.i(TAG, "applyBackgroundFromSettings - type: $type")

        when (type) {
            BackgroundType.VIDEO -> applyVideoBackground()
            BackgroundType.IMAGE -> applyImageBackground()
            BackgroundType.COLOR -> applyColorBackground()
            BackgroundType.DEFAULT -> applyDefaultBackground()
        }
    }

    private fun applyVideoBackground() {
        AppLog.i(TAG, "背景类型: video，设置透明底层（视频由 Compose 渲染）")
        // 视频背景由 Compose 的 VideoBackground 组件处理
        // 这里设置透明背景，让 Compose 层的视频可见
        activity.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun applyImageBackground() {
        val imagePath = settingsManager.backgroundImagePath
        AppLog.i(TAG, "背景类型: image，路径: $imagePath（图片由 Compose 渲染）")
        // 图片背景由 Compose 的 BackgroundLayer 组件处理
        // 这里设置透明背景，让 Compose 层的图片可见
        activity.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun applyColorBackground() {
        val color = settingsManager.backgroundColor
        activity.window?.setBackgroundDrawable(ColorDrawable(color))
        AppLog.i(TAG, "纯色背景已应用")
    }

    private fun applyDefaultBackground() {
        val nightMode = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val variant = resolveThemeVariant(
            settingsManager.themeMode,
            settingsManager.darkThemeStyle,
            systemDark = nightMode == Configuration.UI_MODE_NIGHT_YES
        )
        val canvas = DesignTokens.palette(variant).bgCanvas.toInt()
        activity.window?.setBackgroundDrawable(ColorDrawable(canvas))
        AppLog.i(TAG, "默认纯色背景已应用")
    }

    /**
     * 检查是否使用视频背景
     */
    val isVideoBackground: Boolean
        get() = settingsManager.backgroundType == BackgroundType.VIDEO

    /**
     * 获取视频背景路径
     */
    val videoBackgroundPath: String?
        get() = settingsManager.backgroundVideoPath

    /**
     * 最近一次已知的 uiMode，用于区分「日夜模式变化」与插拔键盘/鼠标、
     * 连接手柄等无关的配置变化。后者不应触发 Activity 重建。
     */
    private var lastUiMode: Int = activity.resources.configuration.uiMode

    /**
     * 处理配置变化（主题切换）
     */
    fun handleConfigurationChanged(newConfig: Configuration) {
        val previousUiMode = lastUiMode
        lastUiMode = newConfig.uiMode

        val nightModeChanged =
            (previousUiMode and Configuration.UI_MODE_NIGHT_MASK) !=
                (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        if (!nightModeChanged) return
        if (settingsManager.themeMode != ThemeMode.FOLLOW_SYSTEM) return

        // The activity handles uiMode itself: Compose re-reads isSystemInDarkTheme() and
        // recomposes in place, so no recreate (keeps navigation state, avoids a flash).
        if (settingsManager.backgroundType == BackgroundType.DEFAULT) {
            applyDefaultBackground()
        }
    }

    // ==================== IThemeManagerServiceV1 接口实现 ====================

    override fun getThemeConfig(): ThemeConfig {
        return ThemeConfig(
            mode = settingsManager.themeMode,
            primaryColor = settingsManager.themeColor,
            backgroundType = settingsManager.backgroundType,
            backgroundColor = settingsManager.backgroundColor,
            backgroundImagePath = settingsManager.backgroundImagePath,
            backgroundVideoPath = settingsManager.backgroundVideoPath,
            backgroundOpacity = settingsManager.backgroundOpacity
        )
    }

    override fun setThemeMode(mode: ThemeMode) {
        settingsManager.themeMode = mode
        applyNightMode()
    }

    override fun setPrimaryColor(color: Int) {
        applyCustomThemeColor(color)
    }

    override fun setBackgroundType(type: BackgroundType) {
        settingsManager.backgroundType = type
        applyBackgroundFromSettings()
    }

    override fun setBackgroundImagePath(path: String?) {
        settingsManager.backgroundImagePath = path ?: ""
    }

    override fun setBackgroundVideoPath(path: String?) {
        settingsManager.backgroundVideoPath = path ?: ""
    }

    override fun setBackgroundOpacity(opacity: Int) {
        settingsManager.backgroundOpacity = opacity
    }

    override fun applyTheme() {
        applyThemeFromSettings()
    }

    override fun applyBackground() {
        applyBackgroundFromSettings()
    }
}
