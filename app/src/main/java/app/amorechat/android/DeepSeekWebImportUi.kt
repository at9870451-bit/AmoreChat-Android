package app.amorechat.android

import android.annotation.SuppressLint
import android.net.Uri
import android.os.SystemClock
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Base64
import java.util.UUID

internal object DeepSeekWebImportPolicy {
    const val ORIGIN = "https://chat.deepseek.com"
    const val MAX_BYTES = 1024 * 1024 * 1024
    const val CHUNK_BYTES = 48 * 1024
    const val DEADLINE_MS = 10 * 60 * 1000L
    private fun host(value: String): String? = runCatching {
        val uri = URI(value)
        require(uri.scheme == "https" && uri.rawUserInfo == null && uri.port in listOf(-1, 443))
        require(uri.host != null && !uri.host.endsWith('.'))
        uri.host.lowercase()
    }.getOrNull()
    fun official(value: String) = host(value) == "chat.deepseek.com"
    fun accepts(page: String, origin: String, mainFrame: Boolean) = mainFrame && official(page) && official(origin)
    fun resource(value: String): Boolean {
        val h = host(value) ?: return false
        return h == "deepseek.com" || h.endsWith(".deepseek.com") || h == "challenges.cloudflare.com" ||
            h == "hcaptcha.com" || h.endsWith(".hcaptcha.com") || h.endsWith(".captcha-sdk.awswaf.com") || h.endsWith(".edge.sdk.awswaf.com")
    }
}

/** Monotonic deadline, exact operation, contiguous offsets, strict canonical base64 and ZIP signature. */
internal class DeepSeekArchiveTransfer(val operation: String, private val started: Long) {
    private class Buffer : ByteArrayOutputStream() { fun wipe() { buf.fill(0); reset() } }
    private val buffer = Buffer()
    private var begun = false
    private var sequence = 0
    private var expected: Int? = null
    private var finished = false
    fun checkTime(now: Long) { require(now >= started && now - started <= DeepSeekWebImportPolicy.DEADLINE_MS && !finished) }
    fun begin(size: Int?, now: Long) {
        checkTime(now); require(!begun && (size == null || size in 22..DeepSeekWebImportPolicy.MAX_BYTES))
        expected = size; begun = true
    }
    fun chunk(sequence: Int, offset: Int, base64: String, now: Long) {
        checkTime(now)
        require(begun && sequence == this.sequence && offset == buffer.size())
        require(base64.isNotEmpty() && base64.length <= DeepSeekWebImportPolicy.CHUNK_BYTES / 3 * 4)
        require(base64.matches(Regex("[A-Za-z0-9+/]*={0,2}")) && base64.length % 4 == 0)
        val bytes = Base64.getDecoder().decode(base64)
        require(bytes.isNotEmpty() && bytes.size <= DeepSeekWebImportPolicy.CHUNK_BYTES && Base64.getEncoder().encodeToString(bytes) == base64)
        require(buffer.size() <= DeepSeekWebImportPolicy.MAX_BYTES - bytes.size)
        require(expected == null || buffer.size() + bytes.size <= expected!!)
        buffer.write(bytes); bytes.fill(0); this.sequence++
    }
    fun finish(now: Long): ByteArray {
        checkTime(now); require(begun && buffer.size() >= 22 && (expected == null || expected == buffer.size()))
        val bytes = buffer.toByteArray()
        require(bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte() && bytes[2] == 3.toByte() && bytes[3] == 4.toByte())
        finished = true; buffer.wipe(); return bytes
    }
    fun discard() { finished = true; buffer.wipe() }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun DeepSeekWebImportUi(vm: AmoreViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val supported = remember { runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    }.getOrDefault(false) }
    var consent by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var status by remember { mutableStateOf("等待手动登录") }
    var active by remember { mutableStateOf<DeepSeekArchiveTransfer?>(null) }
    var terminal by remember { mutableStateOf(false) }
    val profileName = remember { "amore-deepseek-" + UUID.randomUUID().toString() }
    val channel = remember { "amore_" + UUID.randomUUID().toString().replace("-", "") }
    fun abort(reason: String) {
        active?.discard(); active = null; status = reason
        browser?.evaluateJavascript("window.__amoreDeepSeekExport?.abort(); undefined;", null)
    }
    BackHandler { abort("网页已变化，已停止获取。"); onClose() }
    DisposableEffect(Unit) {
        onDispose {
            active?.discard()
            browser?.let { view ->
                view.evaluateJavascript("window.__amoreDeepSeekExport?.abort(); undefined;", null)
                runCatching { WebViewCompat.removeWebMessageListener(view, channel) }
                runCatching {
                    val profile = WebViewCompat.getProfile(view)
                    profile.webStorage.deleteAllData()
                    profile.cookieManager.removeAllCookies(null)
                }
                view.stopLoading(); view.loadUrl("about:blank"); view.removeAllViews(); view.destroy()
            }
            // Only this unique temporary profile; never CookieManager.getInstance()/WebStorage.getInstance().
            if (supported) runCatching { ProfileStore.getInstance().deleteProfile(profileName) }
        }
    }
    LaunchedEffect(active) {
        val session = active ?: return@LaunchedEffect
        delay(DeepSeekWebImportPolicy.DEADLINE_MS)
        if (active === session) abort("下载超时，已停止获取。")
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PageHeader(tr("DeepSeek 官网导入"), onBack = { abort("网页已变化，已停止获取。"); onClose() })
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MutedNote(tr("登录需你手动完成。只有点击获取后才请求官方导出，得到 ZIP 后仅生成本机预览，仍需你确认导入。"))
            if (!supported || terminal) {
                MutedNote(tr("此设备的 WebView 不支持安全的独立临时 Profile 或同源消息通道，未打开登录页。请在浏览器自行登录官网导出原始 ZIP，再使用文件选择器导入。"))
                OutlinedButton(onClick = { openHttps(context, DeepSeekWebImportPolicy.ORIGIN) }) { T("打开 DeepSeek 官网") }
            } else if (!consent) {
                MutedNote(tr("独立临时网页登录数据会在关闭时删除；不会读取或清理网络验证页面的 Cookie。"))
                Button(onClick = { consent = true }) { T("我已了解，打开独立登录页面") }
            } else {
                Text(tr(status), style = MaterialTheme.typography.bodySmall)
                Button(onClick = {
                    val view = browser
                    if (view == null || !DeepSeekWebImportPolicy.official(view.url.orEmpty())) { status = "网页已变化，已停止获取。"; return@Button }
                    val operation = UUID.randomUUID().toString()
                    active = DeepSeekArchiveTransfer(operation, SystemClock.elapsedRealtime())
                    status = "正在等待官网导出…"
                    view.evaluateJavascript(deepSeekExportScript(operation, channel), null)
                }, enabled = active == null && browser != null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { T("获取官网导出并预览") }
            }
            MutedNote(tr("未导入任何聊天。官网接口变化、下载重定向或跨域限制都会安全停止，可改用原始 ZIP。"))
        }
        if (supported && consent && !terminal) AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = {
            val view = WebView(context)
            try {
                WebViewCompat.setProfile(view, profileName) // Must precede loading: never fall back to the default profile.
                view.settings.apply {
                    javaScriptEnabled = true; domStorageEnabled = true
                    allowFileAccess = false; allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false
                    mediaPlaybackRequiresUserGesture = true; cacheMode = WebSettings.LOAD_NO_CACHE
                }
                WebViewCompat.getProfile(view).cookieManager.setAcceptThirdPartyCookies(view, false)
                view.webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
                    override fun onShowFileChooser(w: WebView?, callback: android.webkit.ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                        callback?.onReceiveValue(null); return true
                    }
                }
                view.setDownloadListener { _, _, _, _, _ -> abort("获取失败或官网不支持直接下载，请使用原始 ZIP 导入。") }
                view.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean =
                        if (request.isForMainFrame) !DeepSeekWebImportPolicy.official(request.url.toString()) else !DeepSeekWebImportPolicy.resource(request.url.toString())
                    override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? =
                        if (DeepSeekWebImportPolicy.resource(request.url.toString())) null else WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                    override fun onPageStarted(v: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        if (active != null) abort("网页已变化，已停止获取。")
                    }
                    // Default SSL handling cancels errors; no override, auth handler, native bridge, or popup bypass.
                }
                WebViewCompat.addWebMessageListener(view, channel, setOf(DeepSeekWebImportPolicy.ORIGIN)) { web, message, origin, mainFrame, reply ->
                    val session = active
                    if (session == null || !DeepSeekWebImportPolicy.accepts(web.url.orEmpty(), origin.toString(), mainFrame)) return@addWebMessageListener
                    try {
                        session.checkTime(SystemClock.elapsedRealtime())
                        val raw = message.data ?: error("invalid")
                        require(raw.length <= 70_000)
                        val json = JSONObject(raw)
                        require(json.optString("operation") == session.operation)
                        fun keys(vararg names: String) { require(json.keys().asSequence().toSet() == setOf("operation", "kind", *names)) }
                        fun integer(key: String): Int {
                            val v = json.get(key); require(v is Int || v is Long)
                            return (v as Number).toLong().also { require(it in 0..DeepSeekWebImportPolicy.MAX_BYTES.toLong()) }.toInt()
                        }
                        when (json.getString("kind")) {
                            "state" -> { keys("value"); require(json.getString("value") in setOf("starting", "pending", "downloading")) }
                            "begin" -> { keys("size"); session.begin(if (json.isNull("size")) null else integer("size"), SystemClock.elapsedRealtime()); status = "正在接收 ZIP…" }
                            "chunk" -> { keys("sequence", "offset", "data"); session.chunk(integer("sequence"), integer("offset"), json.getString("data"), SystemClock.elapsedRealtime()) }
                            "finish" -> {
                                keys(); val bytes = session.finish(SystemClock.elapsedRealtime()); active = null
                                vm.prepareImportBytes(bytes, "DeepSeek-official-export.zip")
                                reply.postMessage("ok"); onClose(); return@addWebMessageListener
                            }
                            "error" -> {
                                keys("code"); require(json.getString("code") in setOf("notLoggedIn", "authExpired", "rateLimited", "exportFailed", "timeout", "unsupportedResponse", "downloadHost", "downloadUnavailable", "archiveTooLarge", "network"))
                                abort("获取失败或官网不支持直接下载，请使用原始 ZIP 导入。")
                                reply.postMessage("stop"); return@addWebMessageListener
                            }
                            else -> error("invalid")
                        }
                        reply.postMessage("ok")
                    } catch (_: Exception) { abort("安全校验失败，请使用原始 ZIP 导入。"); reply.postMessage("stop") }
                }
                browser = view
                view.loadUrl(DeepSeekWebImportPolicy.ORIGIN + "/")
            } catch (_: Exception) { view.destroy(); terminal = true }
            view
        })
    }
}

// Adapted from the read-only iOS reference. Tokens/device IDs remain only in this same-origin closure.
private fun deepSeekExportScript(operation: String, channel: String): String {
    val config = JSONObject().put("operation", operation).put("channel", channel)
        .put("maxBytes", DeepSeekWebImportPolicy.MAX_BYTES).put("chunkBytes", DeepSeekWebImportPolicy.CHUNK_BYTES)
    return """
        (() => {
          "use strict";
          const config = __CONFIG__;
          if (location.origin !== "https://chat.deepseek.com" || window.top !== window) return "blocked";
          window.__amoreDeepSeekExport?.abort();
          const controller = new AbortController();
          window.__amoreDeepSeekExport = controller;
          const fail = code => { throw {amoreCode: code}; };
          let waiting = null;
          const bridge = window[config.channel];
          if (!bridge || typeof bridge.postMessage !== "function") return "blocked";
          bridge.onmessage = event => {
            if (waiting) { const complete = waiting; waiting = null; complete(event.data); }
          };
          const post = (kind, rest = {}) => new Promise((resolve, reject) => {
            if (waiting || controller.signal.aborted) return reject({amoreCode:"timeout"});
            const timer = setTimeout(() => { waiting = null; reject({amoreCode:"timeout"}); }, 15000);
            waiting = ack => { clearTimeout(timer); if (ack === "ok") resolve(ack); else reject({amoreCode:"downloadUnavailable"}); };
            bridge.postMessage(JSON.stringify({operation: config.operation, kind, ...rest}));
          });
          const pause = ms => new Promise((resolve, reject) => {
            if (controller.signal.aborted) return reject({amoreCode: "timeout"});
            const stop = () => { clearTimeout(timer); reject({amoreCode: "timeout"}); };
            const timer = setTimeout(() => { controller.signal.removeEventListener("abort", stop); resolve(); }, ms);
            controller.signal.addEventListener("abort", stop, {once: true});
          });
          const wholeTimeout = setTimeout(() => controller.abort(), 600000);
          (async () => {
            let token;
            try {
              const stored = JSON.parse(localStorage.getItem("userToken") || "null");
              token = typeof stored === "string" ? stored : stored?.value;
            } catch { fail("notLoggedIn"); }
            if (typeof token !== "string" || !token || token.length > 16384) fail("notLoggedIn");
            const headers = {Accept: "application/json", Authorization: "Bearer " + token};
            // The device ID is also kept in this closure, not sent to the native bridge.
            try {
              const device = localStorage.getItem("deepseek-device-id:chat");
              if (/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(device || "")) {
                headers["x-device-id"] = device;
                headers["x-device-model"] = "";
              }
            } catch { /* Let the official API decide whether its device header is required. */ }
            const api = async path => {
              if (!["/api/v0/download_export_history", "/api/v0/export_all"].includes(path)) fail("unsupportedResponse");
              const timer = setTimeout(() => controller.abort(), 30000);
              let reader;
              try {
                const response = await fetch(path, {method: "GET", headers, mode: "same-origin",
                  credentials: "same-origin", redirect: "error", cache: "no-store", referrerPolicy: "no-referrer",
                  signal: controller.signal});
                if (response.status === 401 || response.status === 403) fail("authExpired");
                if (response.status === 429) fail("rateLimited");
                if (!response.ok || !response.body) fail("network");
                reader = response.body.getReader();
                const decoder = new TextDecoder();
                let length = 0, text = "";
                for (;;) {
                  const part = await reader.read();
                  if (part.done) break;
                  length += part.value.byteLength;
                  if (length > 65536) fail("unsupportedResponse");
                  text += decoder.decode(part.value, {stream: true});
                }
                text += decoder.decode();
                let value;
                try { value = JSON.parse(text); } catch { fail("unsupportedResponse"); }
                if (!value || value.code !== 0 || !value.data || !Number.isInteger(value.data.biz_code)) fail("exportFailed");
                return value.data;
              } finally {
                clearTimeout(timer);
                if (reader) { try { await reader.cancel(); } catch {} }
              }
            };
            const state = async () => {
              const data = await api("/api/v0/download_export_history");
              if (data.biz_code === 1 || data.biz_code === 2) return {status: "EMPTY"};
              if (data.biz_code !== 0 || !data.biz_data) fail("unsupportedResponse");
              const value = data.biz_data;
              if (["INIT", "CREATED", "PENDING"].includes(value.status)) return {status: "PENDING"};
              if (value.status === "FAILED") fail("exportFailed");
              if (value.status !== "FINISHED" || typeof value.history_download_url !== "string"
                  || value.history_download_url.length > 8192) fail("unsupportedResponse");
              return {status: "FINISHED", url: value.history_download_url};
            };
            await post("state", {value: "starting"});
            let current = await state();
            if (current.status === "EMPTY") {
              const created = await api("/api/v0/export_all");
              if (created.biz_code === 1) fail("rateLimited");
              if (created.biz_code !== 0) fail("exportFailed");
              current = {status: "PENDING"};
            }
            for (let polls = 0; current.status !== "FINISHED"; ++polls) {
              if (polls >= 120 || controller.signal.aborted) fail("timeout");
              await post("state", {value: "pending"});
              await pause(5000);
              current = await state();
              // A missing/expired task after creation must not cause repeated export requests.
              if (current.status === "EMPTY") fail("exportFailed");
            }
            token = undefined;
            delete headers.Authorization;
            delete headers["x-device-id"];
            delete headers["x-device-model"];
        
            let url;
            try { url = new URL(current.url, location.origin); } catch { fail("downloadHost"); }
            const host = url.hostname.toLowerCase();
            if (url.protocol !== "https:" || url.username || url.password || (url.port && url.port !== "443")
                || host.endsWith(".") || !(host === "deepseek.com" || host.endsWith(".deepseek.com"))) fail("downloadHost");
            await post("state", {value: "downloading"});
            // Do not copy Authorization, cookies, device IDs, or referrer to a signed download URL.
            // Do not follow redirects; native code never sees the signed URL, either.
            const timer = setTimeout(() => controller.abort(), 120000);
            let reader;
            try {
              let response;
              try {
                response = await fetch(url.href, {method: "GET", mode: "cors", credentials: "omit",
                  redirect: "error", cache: "no-store", referrerPolicy: "no-referrer", signal: controller.signal});
              } catch { fail(controller.signal.aborted ? "timeout" : "downloadUnavailable"); }
              if (!response.ok || !response.body) fail("downloadUnavailable");
              const type = (response.headers.get("Content-Type") || "").split(";")[0].trim().toLowerCase();
              if (type && !["application/zip", "application/x-zip-compressed", "application/octet-stream",
                  "binary/octet-stream"].includes(type)) fail("downloadUnavailable");
              const rawLength = response.headers.get("Content-Length");
              let expected = null;
              if (rawLength !== null) {
                if (!/^\d+$/.test(rawLength)) fail("downloadUnavailable");
                expected = Number(rawLength);
                if (!Number.isSafeInteger(expected) || expected > config.maxBytes) fail("archiveTooLarge");
                if (expected < 22) fail("downloadUnavailable");
              }
              reader = response.body.getReader();
              await post("begin", {size: expected});
              let count = 0, sequence = 0, used = 0;
              const buffer = new Uint8Array(config.chunkBytes);
              const flush = async () => {
                if (!used) return;
                let binary = "";
                for (let at = 0; at < used; at += 8192) {
                  binary += String.fromCharCode(...buffer.subarray(at, Math.min(at + 8192, used)));
                }
                // Reply is awaited before the next chunk; no unbounded postMessage queue.
                const ack = await post("chunk", {sequence: sequence, offset: sequence++ * config.chunkBytes, data: btoa(binary)});
                if (ack !== "ok") fail("downloadUnavailable");
                used = 0;
              };
              for (;;) {
                const part = await reader.read();
                if (part.done) break;
                if (!(part.value instanceof Uint8Array)) fail("downloadUnavailable");
                count += part.value.byteLength;
                if (count > config.maxBytes || (expected !== null && count > expected)) fail("archiveTooLarge");
                for (let at = 0; at < part.value.length;) {
                  const take = Math.min(buffer.length - used, part.value.length - at);
                  buffer.set(part.value.subarray(at, at + take), used);
                  used += take; at += take;
                  if (used === buffer.length) await flush();
                }
              }
              if (count < 22 || (expected !== null && count !== expected)) fail("downloadUnavailable");
              await flush();
              await post("finish");
            } finally {
              clearTimeout(timer);
              if (reader) { try { await reader.cancel(); } catch {} }
            }
    
          })().catch(async error => {
            const codes = ["notLoggedIn", "authExpired", "rateLimited", "exportFailed", "timeout",
              "unsupportedResponse", "downloadHost", "downloadUnavailable", "archiveTooLarge", "network"];
            const code = codes.includes(error?.amoreCode) ? error.amoreCode : controller.signal.aborted ? "timeout" : "network";
            try { await post("error", {code}); } catch {}
          }).finally(() => {
            clearTimeout(wholeTimeout);
            bridge.onmessage = null; waiting = null;
            if (window.__amoreDeepSeekExport === controller) delete window.__amoreDeepSeekExport;
          });
          return "started";
        })();
        """.replace("__CONFIG__", config.toString())
}
