package app.amorechat.android

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.webkit.WebViewAssetLoader
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

val LocalMiniAppLauncher = compositionLocalOf<(MiniAppLaunch) -> Unit>(defaultFactory = { {} })

private const val MINIAPP_HOST = "appassets.androidplatform.net"
private const val MINIAPP_ORIGIN = "https://appassets.androidplatform.net"
private const val MINIAPP_PATH = "/miniapp/"

/**
 * Entry card shown under an assistant message that delivered a mini-app
 * (an HTML fence plus an optional JSON manifest). Tapping it opens the
 * full-screen host; the JSON chip shows the manifest that came with it.
 */
@Composable
internal fun MiniAppCard(draft: MiniAppDraft, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    var showsJson by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.weight(1f).clickable(onClickLabel = tr("打开小手机：${draft.name}"), onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Apps, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(draft.name, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tr("小手机 · 点按全屏打开"), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (draft.manifestText != null) {
            TextButton(onClick = { showsJson = true }, contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 32.dp)) {
                Text("JSON", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (showsJson) MiniAppJsonDialog(draft.name, draft.manifestText.orEmpty()) { showsJson = false }
}

/** Pretty-prints the JSON block that came with the mini-app. */
@Composable
private fun MiniAppJsonDialog(title: String, text: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val pretty = remember(text) {
        try { JSONObject(text).toString(2) } catch (_: Exception) { text }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$title · JSON", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            SelectionContainer {
                Text(pretty, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("完成")) } },
        dismissButton = { TextButton(onClick = { copyText(context, text) }) { Text(tr("复制")) } },
    )
}

@Composable
@SuppressLint("JavascriptInterface")
internal fun MiniAppWeb(
    draft: MiniAppDraft,
    appId: String,
    vm: AmoreViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onStatus: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { MiniAppStore(context) }
    var prepared by remember(appId) { mutableStateOf<MiniAppStore.Prepared?>(null) }
    var failure by remember(appId) { mutableStateOf<String?>(null) }
    val launch = remember(draft, appId) { MiniAppLaunch(appId, draft) }
    val bridge = remember(appId) {
        MiniAppBridge(scope, store, appId, draft, { history -> vm.miniAppReply(history) }, onClose)
    }
    val metrics = context.resources.displayMetrics
    val cssWidthPx = maxOf(320, (metrics.widthPixels / metrics.density).roundToInt())
    val cssHeightPx = maxOf(480, (metrics.heightPixels / metrics.density).roundToInt())
    LaunchedEffect(appId) {
        try {
            prepared = withContext(Dispatchers.IO) {
                store.prepare(
                    draft, appId,
                    MiniAppBridge.ERROR_SCRIPT + "\n" + MiniAppBridge.SCRIPT,
                    cssWidthPx, cssHeightPx,
                )
            }
        } catch (_: Exception) {
            failure = "无法写入本机小手机文件。"
        }
    }
    val logs = remember(appId) { mutableStateListOf<String>() }
    Box(modifier.background(Color.Black)) {
        val ready = prepared
        if (ready != null) {
            MiniAppWebView(ready, launch, vm, bridge, onClose, Modifier.fillMaxSize(), onStatus = { logs.add(it) })
        } else if (failure != null) {
            Column(Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Apps, null, Modifier.size(30.dp), tint = Color.White.copy(alpha = 0.7f))
                Text(failure ?: "", fontSize = 14.sp, color = Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center)
            }
        }
        if (logs.isNotEmpty()) {
            Column(Modifier.align(Alignment.TopStart).fillMaxWidth()
                .background(Color(0xCC000000)).padding(start = 48.dp, top = 30.dp, end = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                logs.takeLast(6).forEach {
                    Text(it.take(400), fontSize = 10.sp, color = Color.White, maxLines = 4)
                }
            }
        }
    }
}

@Composable
@SuppressLint("JavascriptInterface")
private fun MiniAppWebView(prepared: MiniAppStore.Prepared, launch: MiniAppLaunch, vm: AmoreViewModel,
                           bridge: MiniAppBridge, onClose: () -> Unit, modifier: Modifier = Modifier,
                           onStatus: (String) -> Unit = {}) {
    val context = LocalContext.current
    DisposableEffect(launch.id) { onDispose { bridge.close() } }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val loader = WebViewAssetLoader.Builder()
                .addPathHandler(MINIAPP_PATH, WebViewAssetLoader.InternalStoragePathHandler(ctx, prepared.directory))
                .build()
            val client = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    bridge.debug("start " + (url ?: ""))
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest?, error: android.webkit.WebResourceError) {
                    bridge.debug("err " + error.errorCode + " " + (request?.url?.toString() ?: "") + " " + error.description)
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    bridge.debug("finish " + (url ?: ""))
                    view.evaluateJavascript("(function(){var b=document.body||document.documentElement;var ns=b.querySelectorAll('*'),vis=0,shown=[];for(var i=0;i<ns.length;i++){var e=ns[i],r=e.getBoundingClientRect(),s=getComputedStyle(e);if(r.width>1&&r.height>1&&s.visibility!=='hidden'&&s.display!=='none'&&parseFloat(s.opacity||'1')>0.01){vis++;if(shown.length<4)shown.push(e.tagName+'.'+e.className+'@'+Math.round(r.left)+','+Math.round(r.top)+','+Math.round(r.width)+'x'+Math.round(r.height));}}var c=b.firstElementChild,bs=getComputedStyle(b);var vp=document.querySelector('meta[name=viewport]');return 'bridge='+!!window.PolarisRoom+' len='+b.innerHTML.length+' vis='+vis+' nodes='+shown.join(';')+' text='+((b.innerText||b.textContent||'').trim().slice(0,80).replace(/\\s+/g,'_'))+' vw='+window.innerWidth+' vh='+window.innerHeight+' dpr='+window.devicePixelRatio+' scale='+(window.visualViewport?window.visualViewport.scale:1)+' cw='+document.documentElement.clientWidth+' meta='+(vp?vp.content:'NONE')+' bg='+bs.backgroundColor+' op='+bs.opacity+' disp='+bs.display+' title='+document.title+' errs='+String((window.__amore_errs||[]).join(' | ')).slice(0,220);})()") { result ->
                        bridge.debug("probe " + result.trim('"').replace("\\n", " "))
                    }
                }
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (request.url.host != MINIAPP_HOST) return null
                    val resp = loader.shouldInterceptRequest(request.url)
                    bridge.debug("get " + request.url.path + " -> " + (resp?.statusCode ?: "null"))
                    return resp
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url
                    if (url.host == MINIAPP_HOST) return false
                    val scheme = url.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") {
                        try {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                        }
                    }
                    return true
                }
            }
            val view = WebView(ctx)
            view.setBackgroundColor(AndroidColor.BLACK)
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                setGeolocationEnabled(false)
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                useWideViewPort = true
                loadWithOverviewMode = false
                setSupportZoom(false)
                builtInZoomControls = false
                textZoom = 100
            }
            // Honor the page's <meta name="viewport"> and let Android WebView
            // derive CSS px from display density (as WKWebView does on iOS).
            // Never setInitialScale(100) or enable overview mode: on some
            // WebViews that makes 1 CSS px = 1 physical px, so innerWidth
            // becomes the raw screen width (1290) and the page is scaled off
            // the screen. OpenMinis uses the same WebViewAssetLoader path.
            view.webChromeClient = WebChromeClient()
            view.webViewClient = client
            view.addJavascriptInterface(bridge, MiniAppBridge.HOST_NAME)
            bridge.attach(view)
            bridge.attachDebug { message -> onStatus(message) }
            view.loadUrl(MINIAPP_ORIGIN + MINIAPP_PATH + prepared.htmlFile.name)
            // Android WebView does not always dispatch a resize when its
            // container settles on first frame. Re-assert the CSS viewport
            // once laid out so 100vh / fixed elements resolve correctly.
            view.postDelayed({
                if (view.isAttachedToWindow) {
                    view.evaluateJavascript("window.dispatchEvent(new Event('resize'));", null)
                }
            }, 150L)
            view
        },
        update = {},
        onRelease = { view ->
            bridge.close()
            try {
                view.stopLoading()
                view.removeJavascriptInterface(MiniAppBridge.HOST_NAME)
                view.destroy()
            } catch (_: Exception) {
            }
        },
    )
}

/**
 * Native side of the `window.PolarisRoom` bridge. `@JavascriptInterface`
 * methods are synchronous; `chat` is the only asynchronous call and answers
 * later through `window.__amoreMiniAppDispatch`, injected by [SCRIPT].
 */
internal class MiniAppBridge(
    private val scope: CoroutineScope,
    private val store: MiniAppStore,
    private val appId: String,
    private val draft: MiniAppDraft,
    private val reply: suspend (List<ChatMessage>) -> String,
    private val onClose: () -> Unit,
) {
    companion object {
        const val HOST_NAME = "AmoreMiniApp"
        val ERROR_SCRIPT: String = """
(function () {
  if (!window.__amore_errs) window.__amore_errs = [];
  function show(msg) {
    window.__amore_errs.push(String(msg));
    if (document.getElementById('__amore_err')) return;
    var d = document.createElement('div');
    d.id = '__amore_err';
    d.style.cssText = 'position:fixed;left:0;top:0;right:0;z-index:2147483647;padding:10px 12px;background:#b3261e;color:#fff;font:12px/1.5 monospace;white-space:pre-wrap;';
    d.textContent = '小手机加载异常：' + msg;
    (document.body || document.documentElement).appendChild(d);
  }
  window.addEventListener('error', function (e) { show((e.message || 'script error') + ' @ ' + (e.filename || '') + ':' + (e.lineno || 0)); });
  window.addEventListener('unhandledrejection', function (e) { show('Promise: ' + (e.reason && e.reason.message ? e.reason.message : e.reason)); });
  setTimeout(function () {
    if (!window.PolarisRoom) show('PolarisRoom 未注入');
    else if (!document.body || document.body.innerHTML.trim().length < 10) show('页面无内容');
  }, 800);
})();
""".trimIndent()
        val SCRIPT: String = """
(function () {
  var host = window.AmoreMiniApp;
  if (!host) { return; }
  var state = {};
  var readyPromise = null;
  var pending = {};
  var seq = 0;
  function dispatch(id, ok, payload) {
    var entry = pending[id];
    if (!entry) { return; }
    delete pending[id];
    if (ok) { entry.resolve(payload); } else { entry.reject(new Error(payload || '请求失败')); }
  }
  window.__amoreMiniAppDispatch = dispatch;
  function call(type, payload) {
    var message = payload || {};
    message.type = type;
    return JSON.parse(host.request(JSON.stringify(message)) || '{}');
  }
  window.PolarisRoom = {
    whenReady: function () {
      if (!readyPromise) {
        readyPromise = Promise.resolve().then(function () {
          var reply = call('ready', {});
          state = (reply && reply.state && typeof reply.state === 'object') ? reply.state : {};
          return state;
        }).catch(function () { state = {}; return state; });
      }
      return readyPromise;
    },
    getState: function () { return state; },
    patchState: function (patch) {
      if (patch && typeof patch === 'object') {
        for (var key in patch) {
          if (Object.prototype.hasOwnProperty.call(patch, key)) { state[key] = patch[key]; }
        }
      }
      return state;
    },
    save: function () {
      return Promise.resolve().then(function () {
        var reply = call('save', { state: state });
        return (reply && reply.state) || state;
      });
    },
    chat: function (options) {
      var message = (options && options.message) || '';
      return new Promise(function (resolve, reject) {
        var id = 'chat-' + (++seq);
        pending[id] = { resolve: resolve, reject: reject };
        var reply;
        try { reply = call('chat', { message: String(message), id: id }); }
        catch (error) { delete pending[id]; reject(error); return; }
        if (reply && reply.error) { delete pending[id]; reject(new Error(reply.error)); }
      });
    },
    saveFile: function (blob, name) {
      return new Promise(function (resolve, reject) {
        var reader = new FileReader();
        reader.onerror = function () { reject(new Error('读取文件失败')); };
        reader.onload = function () {
          var bytes = new Uint8Array(reader.result);
          var binary = '';
          for (var i = 0; i < bytes.length; i += 0x8000) {
            binary += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
          }
          var reply;
          try { reply = call('saveFile', { name: String(name || 'file'), data: btoa(binary) }); }
          catch (error) { reject(error); return; }
          if (reply && reply.saved) { resolve(reply); } else { reject(new Error((reply && reply.error) || '保存失败')); }
        };
        reader.readAsArrayBuffer(blob);
      });
    },
    close: function () { try { call('close', {}); } catch (error) {} return Promise.resolve(); }
  };
})();
""".trimIndent()
        val INJECT_SCRIPT: String = ERROR_SCRIPT + "\n" + SCRIPT
    }

    @Volatile private var webView: WebView? = null
    @Volatile private var closed = false
    private val history = mutableListOf<ChatMessage>()
    @Volatile private var debugSink: ((String) -> Unit)? = null
    fun clearDebug() { debugSink = null }
    fun debug(message: String) {
        debugSink?.invoke(message)
        try { android.util.Log.d("AmoreMiniApp", message) } catch (_: Exception) {}
    }
    fun attachDebug(sink: (String) -> Unit) { debugSink = sink }

    fun attach(view: WebView) { webView = view }

    fun close() { closed = true; webView = null }

    /** Entry point for `window.AmoreMiniApp.request(json)`. */
    @JavascriptInterface
    fun request(raw: String): String {
        if (closed) return error("已关闭")
        val body = try { JSONObject(raw) } catch (_: Exception) { return error("无效的请求") }
        return try {
            when (body.optString("type")) {
                "ready" -> ready()
                "save" -> save(body)
                "chat" -> chat(body)
                "saveFile" -> saveFile(body)
                "close" -> {
                    Handler(Looper.getMainLooper()).post { onClose() }
                    JSONObject().put("ok", true).toString()
                }
                else -> error("未知请求")
            }
        } catch (_: Exception) {
            error("请求失败")
        }
    }

    private fun ready(): String {
        val state = try {
            JSONObject(store.loadState(appId) ?: draft.seedStateText ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        return JSONObject().put("state", state).toString()
    }

    private fun save(body: JSONObject): String {
        val state = body.optJSONObject("state") ?: JSONObject()
        store.saveState(appId, state.toString())
        return JSONObject().put("state", state).toString()
    }

    private fun saveFile(body: JSONObject): String {
        val saved = store.saveExport(body.optString("name", "小手机文件"), body.optString("data"))
            ?: return error("保存失败")
        return JSONObject().put("saved", true).put("name", saved).toString()
    }

    private fun chat(body: JSONObject): String {
        val id = body.optString("id")
        if (id.isEmpty()) return error("无效的请求")
        val prompt = body.optString("message").trim()
        if (prompt.isEmpty()) return JSONObject().put("text", "").toString()
        synchronized(history) { history.add(ChatMessage(role = "user", content = prompt)) }
        val outgoing = synchronized(history) { history.toList() }
        scope.launch {
            try {
                val answer = reply(outgoing).trim()
                if (closed) return@launch
                synchronized(history) { history.add(ChatMessage(role = "assistant", content = answer)) }
                deliver(id, JSONObject().put("text", answer))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                synchronized(history) {
                    if (history.lastOrNull()?.role == "user") history.removeAt(history.lastIndex)
                }
                if (!closed) deliverError(id, failure.message ?: "请求失败")
            }
        }
        return "{}"
    }

    private fun deliver(id: String, payload: JSONObject) {
        evaluate("window.__amoreMiniAppDispatch && window.__amoreMiniAppDispatch(" +
            JSONObject.quote(id) + ", true, " + payload + ")")
    }

    private fun deliverError(id: String, message: String) {
        evaluate("window.__amoreMiniAppDispatch && window.__amoreMiniAppDispatch(" +
            JSONObject.quote(id) + ", false, " + JSONObject.quote(message) + ")")
    }

    private fun evaluate(script: String) {
        val view = webView ?: return
        view.post { if (!closed) view.evaluateJavascript(script, null) }
    }

    private fun error(message: String): String = JSONObject().put("error", message).toString()
}
