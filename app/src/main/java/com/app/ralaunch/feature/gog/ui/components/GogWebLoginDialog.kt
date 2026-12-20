package com.app.ralaunch.feature.gog.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.webkit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import com.app.ralaunch.core.theme.AppTokens
import com.app.ralaunch.core.ui.component.ErrorState
import com.app.ralaunch.R
import com.app.ralaunch.feature.gog.data.GogConstants
import com.app.ralaunch.core.logging.AppLog
import java.net.URLEncoder

/**
 * GOG WebView 内嵌登录界面
 * 直接使用 GOG 官方登录页面
 */
@Composable
fun GogEmbeddedWebLogin(
    onLoginSuccess: (authCode: String) -> Unit,
    onLoginFailed: (error: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var isLoading by remember { mutableStateOf(true) }
    var currentUrl by remember { mutableStateOf("") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    // Main-frame load failure (offline, DNS…): shown as the app's own error state instead of
    // the browser's unstyled error page.
    var loadFailed by remember { mutableStateOf(false) }
    val darkTheme = AppTokens.colors.isDark

    // 构建 OAuth 授权 URL
    val authUrl = remember {
        buildString {
            append("https://auth.gog.com/auth")
            append("?client_id=${GogConstants.CLIENT_ID}")
            append("&redirect_uri=${URLEncoder.encode(GogConstants.REDIRECT_URI, "UTF-8")}")
            append("&response_type=code")
            append("&layout=default")
            append("&brand=gog")
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AppTokens.colors.bgCanvas)
    ) {
        // 加载指示器
        if (isLoading && !loadFailed) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary
            )
        }

        // WebView
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp))
        ) {
            key(darkTheme) {
            GogLoginWebView(
                authUrl = authUrl,
                darkTheme = darkTheme,
                canvasColor = AppTokens.colors.bgCanvas.toArgb(),
                onWebViewCreated = { webView = it },
                onPageStarted = { url ->
                    isLoading = true
                    currentUrl = url
                },
                onPageFinished = { url ->
                    isLoading = false
                    currentUrl = url
                },
                onAuthCodeReceived = { code ->
                    AppLog.i("GogWebLogin", "获取到授权码")
                    onLoginSuccess(code)
                },
                onError = { error ->
                    AppLog.e("GogWebLogin", "登录错误: $error")
                    onLoginFailed(error)
                },
                onLoadFailed = { description ->
                    AppLog.e("GogWebLogin", "页面加载失败: $description")
                    isLoading = false
                    loadFailed = true
                }
            )
            }
            if (loadFailed) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(AppTokens.colors.bgCanvas),
                    contentAlignment = Alignment.Center
                ) {
                    ErrorState(
                        title = stringResource(R.string.gog_login_unavailable_title),
                        message = stringResource(R.string.error_check_connection),
                        actionLabel = stringResource(R.string.retry),
                        onAction = {
                            loadFailed = false
                            webView?.loadUrl(authUrl)
                        }
                    )
                }
            }
        }
    }
}

/**
 * GOG 登录 WebView
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GogLoginWebView(
    authUrl: String,
    darkTheme: Boolean,
    canvasColor: Int,
    onWebViewCreated: (WebView) -> Unit,
    onPageStarted: (String) -> Unit,
    onPageFinished: (String) -> Unit,
    onAuthCodeReceived: (String) -> Unit,
    onError: (String) -> Unit,
    onLoadFailed: (String) -> Unit
) {
    AndroidView(
        factory = { ctx ->
            // A dark context theme lets the WebView darken pages that have no dark style of their
            // own (algorithmic darkening, API 33+; force-dark on API 29–32).
            val webCtx = if (darkTheme) {
                ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault_NoActionBar)
            } else {
                ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
            }
            WebView(webCtx).apply {
                setBackgroundColor(canvasColor)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    setSupportZoom(true)
                    userAgentString = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        isAlgorithmicDarkeningAllowed = darkTheme
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        @Suppress("DEPRECATION")
                        forceDark = if (darkTheme) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
                    }
                }

                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)

                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        url?.let { onPageStarted(it) }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        url?.let { onPageFinished(it) }
                    }

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val url = request?.url?.toString() ?: return false
                        
                        AppLog.d("GogWebLogin", "URL: $url")

                        if (url.startsWith(GogConstants.REDIRECT_URI) || 
                            url.contains("on_login_success") ||
                            url.contains("code=")) {
                            val code = extractAuthCode(url)
                            if (code != null) {
                                onAuthCodeReceived(code)
                                return true
                            }
                        }

                        if (url.contains("error=") || url.contains("login_failed")) {
                            val error = extractError(url)
                            onError(error ?: context.getString(R.string.gog_login_failed))
                            return true
                        }

                        return false
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            val description = error?.description?.toString()
                                ?: context.getString(R.string.common_unknown_error)
                            onLoadFailed(description)
                        }
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                        AppLog.d("GogWebView", consoleMessage?.message() ?: "")
                        return true
                    }
                }

                onWebViewCreated(this)
                loadUrl(authUrl)
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

private fun extractAuthCode(url: String): String? {
    return try {
        val codeStart = url.indexOf("code=")
        if (codeStart == -1) return null
        
        val valueStart = codeStart + 5
        var codeEnd = url.indexOf("&", valueStart)
        if (codeEnd == -1) codeEnd = url.indexOf("#", valueStart)
        if (codeEnd == -1) codeEnd = url.length
        
        url.substring(valueStart, codeEnd).takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }
}

private fun extractError(url: String): String? {
    return try {
        val errorStart = url.indexOf("error=")
        if (errorStart == -1) return null
        
        val valueStart = errorStart + 6
        var errorEnd = url.indexOf("&", valueStart)
        if (errorEnd == -1) errorEnd = url.length
        
        java.net.URLDecoder.decode(url.substring(valueStart, errorEnd), "UTF-8")
    } catch (e: Exception) {
        null
    }
}
