package app.amorechat.android

import android.annotation.SuppressLint
import android.net.http.SslError
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream

private const val MANUAL_HEALTH_URL = "https://www.daykai.asia/api/v1/public/health"

/** Created only inside the user's explicitly opened dialog. No auth data or JS bridge. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CdnVerificationDialog(onDismiss: () -> Unit) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var status by remember { mutableStateOf(tr("如出现验证，请亲自完成；页面不会自动提交账号信息。")) }
    DisposableEffect(Unit) {
        onDispose {
            webView?.apply { stopLoading(); clearHistory(); removeAllViews(); destroy() }
            webView = null
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.92f).safeDrawingPadding(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize()) {
                PageHeader(tr("手动网络验证"), onDismiss) {
                    ActionIcon(Icons.Outlined.Close, tr("关闭验证"), onClick = onDismiss)
                }
                Text(tr("仅限 www.daykai.asia · 不输入账号、密码或 API Key"), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                    WebView(context).apply {
                        webView = this
                        settings.apply {
                            javaScriptEnabled = true // CDN's user-facing challenge only, no native bridge.
                            domStorageEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            @Suppress("DEPRECATION")
                            allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            allowUniversalAccessFromFileURLs = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(false)
                            setGeolocationEnabled(false)
                            @Suppress("DEPRECATION")
                            saveFormData = false
                            safeBrowsingEnabled = true
                            cacheMode = WebSettings.LOAD_NO_CACHE
                        }
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
                            override fun onShowFileChooser(view: WebView, callback: android.webkit.ValueCallback<Array<android.net.Uri>>,
                                params: WebChromeClient.FileChooserParams): Boolean { callback.onReceiveValue(null); return true }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                !exactServerOrigin(request.url.toString())
                            @Deprecated("API 26+ uses WebResourceRequest")
                            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = !exactServerOrigin(url)
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                                if (exactServerOrigin(request.url.toString())) null else WebResourceResponse(
                                    "text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                handler.cancel()
                                status = tr("证书验证失败，已停止连接。不会忽略 SSL 错误。")
                            }
                            override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
                                handler.cancel()
                            }
                            override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) { request.cancel() }
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) status = tr("页面加载失败；请关闭验证，检查网络后手动重试。")
                            }
                        }
                        loadUrl(MANUAL_HEALTH_URL)
                    }
                })
                Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                Button(onClick = {
                    val view = webView
                    if (view != null && CdnCookies.captureAfterManualVerification(view)) {
                        status = tr("已保存本次验证的 guard / guarddata。关闭后请手动重试原操作；应用不自动发送请求。")
                    } else status = tr("未发现有效验证 Cookie；可能不需要验证，或验证尚未完成。可关闭后手动重试。")
                }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 48.dp)) { Text(tr("我已完成，保存本次验证")) }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("关闭并返回")) }
            }
        }
    }
}
