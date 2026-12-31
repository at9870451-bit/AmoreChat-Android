package app.amorechat.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale
import kotlin.random.Random

/**
 * 蜜桃农场（PeachFarm）：小手机桌面入口，点开全屏 WebView 离线加载
 * assets/PeachFarm.html，TA 由当前人设 + 当前模型真接管（定时/事件决策），
 * say 同时按人设音色朗读。只加农场，不改其他页面。
 *
 * 桥协议（与游戏 HTML 严格一致）：
 * JS -> Native：@JavascriptInterface 对象名 AmoreNative，方法
 * postMessage(jsonString)，事件 {type:'ready'}、{type:'playerMessage',text}、
 * {type:'playerNearTA',near}、{type:'taState',state:{x,z,action,coins,day}}、
 * {type:'save',data}、{type:'exit'}。
 * Native -> JS：evaluateJavascript 调 window.AmoreFarm.receive(obj)，命令
 * {type:'init',taName,taColor,save}、{type:'say',text}、{type:'moveTo',x,z}、
 * {type:'action',action:'farm'|'feed'|'home'|'sit'|'sleep'|'follow'|'idle'}、
 * {type:'voiceState',speaking}。
 */

internal val PEACH_FARM_ACTIONS = setOf("farm", "feed", "home", "sit", "sleep", "follow", "idle")

/** 模型一轮决策：say 可空（只做动作），action/moveTo 可空（只说话）。 */
internal data class PeachFarmDecision(
    val say: String = "",
    val action: String? = null,
    val moveX: Double? = null,
    val moveZ: Double? = null,
)

/**
 * 解析模型输出的 JSON {say,action}（容忍代码块/前后废话，action 只认协议
 * 七种，可选 x/z 数字表示想走到的位置）。解析不出或全空返回 null，
 * 调用方不下发任何假台词/假动作。
 */
internal fun parsePeachFarmDecision(raw: String): PeachFarmDecision? {
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
    val say = obj.optString("say").trim().let { if (it == "null") "" else it }.take(160)
    val action = obj.optString("action").trim().lowercase()
        .takeIf { it in PEACH_FARM_ACTIONS }
    fun coord(name: String): Double? =
        if (obj.has(name) && !obj.isNull(name))
            obj.optDouble(name, Double.NaN).takeIf { it.isFinite() }
        else null
    val x = coord("x")
    val z = coord("z")
    val decision = PeachFarmDecision(
        say = say, action = action,
        moveX = if (x != null && z != null) x else null,
        moveZ = if (x != null && z != null) z else null,
    )
    return decision.takeIf { it.say.isNotBlank() || it.action != null || it.moveX != null }
}

internal fun peachFarmColorHex(color: Color): String =
    String.format(Locale.US, "#%06X", color.toArgb() and 0xFFFFFF)

/** Native -> JS 命令构造（协议字段逐个写死，单测核对）。 */
internal fun peachFarmInitCommand(taName: String, taColor: String, saveRaw: String?): JSONObject {
    val save: Any = saveRaw?.takeIf { it.isNotBlank() }?.let { raw ->
        runCatching { JSONTokener(raw).nextValue() }.getOrNull()
    } ?: JSONObject.NULL
    return JSONObject().put("type", "init").put("taName", taName)
        .put("taColor", taColor).put("save", save)
}

internal fun peachFarmSayCommand(text: String): JSONObject =
    JSONObject().put("type", "say").put("text", text)

internal fun peachFarmMoveToCommand(x: Double, z: Double): JSONObject =
    JSONObject().put("type", "moveTo").put("x", x).put("z", z)

internal fun peachFarmActionCommand(action: String): JSONObject =
    JSONObject().put("type", "action").put("action", action)

internal fun peachFarmVoiceStateCommand(speaking: Boolean): JSONObject =
    JSONObject().put("type", "voiceState").put("speaking", speaking)

/** 农场存档：按人设分开存 SharedPreferences，save 事件存、init 下发。 */
internal class PeachFarmStore(context: Context) {
    private val prefs = context.getSharedPreferences("amore_peach_farm", Context.MODE_PRIVATE)

    private fun key(personaId: String?): String =
        "save_${personaId?.takeIf { it.isNotBlank() } ?: "none"}"

    fun loadSave(personaId: String?): String? = prefs.getString(key(personaId), null)

    fun save(personaId: String?, raw: String) {
        prefs.edit().putString(key(personaId), raw).apply()
    }
}

/** 决策提示词：人设注入由 vm.personaReply 负责，这里只给农场情境。 */
internal fun peachFarmDecisionMessages(
    trigger: String,
    taName: String,
    near: Boolean,
    taState: JSONObject?,
    dialogue: List<Pair<String, String>>,
): List<ChatMessage> {
    val system = "你是「$taName」本人，正在蜜桃农场里和用户一起生活、干活。" +
        "完全按你的人设说话和行动，像真人一样自然，不要提自己是 AI，不要提系统提示。\n" +
        "你每轮只能输出一个 JSON 对象，不要输出任何其他文字、解释或代码块：" +
        "{\"say\":\"你说的话，可为空字符串\",\"action\":\"farm|feed|home|sit|sleep|follow|idle\"}\n" +
        "可选地加上 \"x\" 和 \"z\" 两个数字表示你想走到的位置，不想走就不要加。" +
        "say 要短，像当面聊天，一两句即可；没什么想说的就让 say 为空字符串，只选 action。" +
        "action 按当下情境选：farm 干农活、feed 喂动物、home 回屋、sit 坐下休息、" +
        "sleep 睡觉、follow 跟着用户、idle 随便待着。"
    val triggerText = when (trigger) {
        "player" -> "用户刚刚在农场里对你说了一句话（见下面最近对话的最后一句），" +
            "请真回复他，并决定你接下来做什么。"
        "near" -> "用户刚刚走到了你身边。"
        else -> "农场里过了一会儿，你自己决定接下来做什么、要不要说句话。"
    }
    val stateText = taState?.let { state ->
        val parts = mutableListOf<String>()
        val x = state.optDouble("x", Double.NaN)
        val z = state.optDouble("z", Double.NaN)
        if (x.isFinite() && z.isFinite()) parts += "位置 x=$x，z=$z"
        state.optString("action").trim().takeIf { it.isNotBlank() && it != "null" }
            ?.let { parts += "正在做 $it" }
        if (state.has("coins") && !state.isNull("coins"))
            parts += "金币 ${state.optInt("coins")}"
        if (state.has("day") && !state.isNull("day"))
            parts += "今天是第 ${state.optInt("day")} 天"
        parts.takeIf { it.isNotEmpty() }?.joinToString("，", prefix = "你现在的状态：", postfix = "。")
    }.orEmpty()
    val dialogueText = dialogue.takeLast(12).takeIf { it.isNotEmpty() }?.joinToString(
        "\n", prefix = "最近对话：\n",
    ) { (who, text) -> "$who：${text.take(160)}" }.orEmpty()
    val user = listOf(
        triggerText,
        stateText,
        if (near) "用户现在就在你身边。" else "用户现在不在你身边。",
        dialogueText,
        "只输出 JSON。",
    ).filter { it.isNotBlank() }.joinToString("\n")
    return listOf(
        ChatMessage(role = "system", content = system),
        ChatMessage(role = "user", content = user),
    )
}

/**
 * JS 桥：postMessage 在 WebView 的 JS 线程被调，只解析 JSON 后转交
 * controller（controller 在主线程处理）；send 走 evaluateJavascript。
 */
internal class PeachFarmBridge(private val onEvent: (JSONObject) -> Unit) {
    @Volatile private var webView: WebView? = null
    @Volatile private var closed = false

    fun attach(view: WebView) { webView = view }

    fun close() { closed = true; webView = null }

    @JavascriptInterface
    fun postMessage(jsonString: String) {
        if (closed) return
        val obj = runCatching { JSONObject(jsonString) }.getOrNull() ?: return
        onEvent(obj)
    }

    fun send(command: JSONObject) {
        val view = webView ?: return
        if (closed) return
        val script = "window.AmoreFarm&&window.AmoreFarm.receive($command);"
        view.post { if (!closed) view.evaluateJavascript(script, null) }
    }

    fun dispatchResize() {
        val view = webView ?: return
        if (closed) return
        view.post {
            if (!closed) view.evaluateJavascript(
                "window.dispatchEvent(new Event('resize'));", null)
        }
    }
}

/**
 * 农场会话控制：桥事件、AI 决策（定时 45-90 秒 + playerMessage /
 * playerNearTA 进入触发）、say 朗读与 voiceState。全部在主线程跑
 * （桥事件经 scope 切回主线程），决策进行中来的玩家消息排队不丢。
 */
internal class PeachFarmController(
    private val vm: AmoreViewModel,
    private val store: PeachFarmStore,
    private val scope: CoroutineScope,
    private val persona: () -> PersonaProfile?,
    private val preferences: () -> Preferences,
    private val speech: () -> SpeechController?,
    private val taColor: () -> String,
    private val onExit: () -> Unit,
) {
    val bridge = PeachFarmBridge { obj -> scope.launch { handle(obj) } }

    private var closed = false
    private var ready = false
    private var near = false
    private var taState: JSONObject? = null
    private var inFlight = false
    private var queuedPlayer = ""
    private var lastDecisionAt = 0L
    private val dialogue = mutableListOf<Pair<String, String>>()

    private var voiceKey = ""
    private var voiceSeq = 0
    private var voiceJob: Job? = null
    private var sentSpeaking = false

    private fun taName(): String = persona()?.name?.ifBlank { "TA" } ?: "TA"

    private fun sendInit() {
        bridge.send(peachFarmInitCommand(
            taName = taName(),
            taColor = taColor(),
            saveRaw = store.loadSave(persona()?.id),
        ))
    }

    private fun handle(obj: JSONObject) {
        if (closed) return
        when (obj.optString("type")) {
            "ready" -> { ready = true; sendInit() }
            "playerMessage" -> {
                val text = obj.optString("text").trim().take(500)
                if (text.isBlank()) return
                // 页面活着但还没发 ready 就先说话：先补 init 再真回复。
                if (!ready) { ready = true; sendInit() }
                dialogue += "用户" to text
                requestDecision("player", text)
            }
            "playerNearTA" -> {
                val nowNear = obj.optBoolean("near")
                val entered = nowNear && !near
                near = nowNear
                if (entered && ready) requestDecision("near")
            }
            "taState" -> taState = obj.optJSONObject("state")
            "save" -> {
                if (obj.has("data") && !obj.isNull("data")) {
                    val data = obj.get("data")
                    val raw = if (data is String) JSONObject.quote(data) else data.toString()
                    store.save(persona()?.id, raw)
                }
            }
            "exit" -> onExit()
            else -> Unit // 未知事件忽略，不崩游戏
        }
    }

    /** 定时决策：每 45-90 秒一轮；页面没 ready（占位页/未加载）不调模型。 */
    suspend fun runTimerLoop() {
        while (true) {
            delay(Random.nextLong(45_000L, 90_001L))
            if (closed) return
            if (ready) requestDecision("timer")
        }
    }

    private fun requestDecision(trigger: String, playerText: String = "") {
        if (closed) return
        // 没选人设就没有 TA 本人：不调模型、不发假台词，游戏本身照常玩。
        if (persona() == null) return
        val now = System.currentTimeMillis()
        // 走近触发带冷却，避免在身边来回进出刷模型；玩家说话不冷却。
        if (trigger == "near" && now - lastDecisionAt < 25_000L) return
        if (inFlight) {
            // 决策进行中：玩家消息排队，当前轮结束立刻接着真回复，不丢。
            if (trigger == "player" && playerText.isNotBlank())
                queuedPlayer = listOf(queuedPlayer, playerText)
                    .filter { it.isNotBlank() }.joinToString("\n")
            return
        }
        inFlight = true
        lastDecisionAt = now
        scope.launch {
            try {
                val decision = fetchDecision(trigger)
                if (decision != null && !closed) dispatch(decision)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // 模型失败：这一轮什么都不发，不写假台词/假动作。
            } finally {
                inFlight = false
                if (!closed && queuedPlayer.isNotBlank()) {
                    val queued = queuedPlayer
                    queuedPlayer = ""
                    requestDecision("player", queued)
                }
            }
        }
    }

    private suspend fun fetchDecision(trigger: String): PeachFarmDecision? {
        val persona = persona() ?: return null
        val messages = peachFarmDecisionMessages(
            trigger = trigger, taName = taName(), near = near,
            taState = taState, dialogue = dialogue.toList(),
        )
        // 现有管线：当前模型/线路 + 指定人设注入（人设引擎/世界书同主聊天）。
        val raw = vm.personaReply(persona, messages)
        parsePeachFarmDecision(raw)?.let { return it }
        // 玩家真说话这一轮格式不对就让模型按格式重发一次，其余触发不重试。
        if (trigger != "player") return null
        val retry = vm.personaReply(persona, messages + listOf(
            ChatMessage(role = "assistant", content = raw.take(500)),
            ChatMessage(role = "user", content =
                "格式不对。只输出一个 JSON 对象：" +
                    "{\"say\":\"你回复用户的话\",\"action\":\"idle\"}，不要其他文字。"),
        ))
        return parsePeachFarmDecision(retry)
    }

    private fun dispatch(decision: PeachFarmDecision) {
        if (decision.moveX != null && decision.moveZ != null)
            bridge.send(peachFarmMoveToCommand(decision.moveX, decision.moveZ))
        decision.action?.let { bridge.send(peachFarmActionCommand(it)) }
        if (decision.say.isNotBlank()) {
            dialogue += taName() to decision.say
            bridge.send(peachFarmSayCommand(decision.say))
            speak(decision.say)
        }
    }

    /**
     * say 同时朗读：人设语音输出关（proactiveVoice 关）或全局静音时只出
     * 气泡；开着走现有 TTS 管线（人设音色远程 TTS 优先，失败改系统离线
     * 朗读，同聊天手动朗读）。同时只播一条，新 say 打断旧的。
     */
    private fun speak(text: String) {
        stopVoice()
        if (!personaVoiceOutputAllowed(persona()) || preferences().muted) return
        val key = "peachfarm:${++voiceSeq}"
        voiceKey = key
        val voiceId = persona()?.voiceId?.takeIf { it.isNotBlank() }
            ?: preferences().remoteVoiceId
        voiceJob = scope.launch {
            try {
                val remoteOk = voiceId.isNotBlank() && vm.speakRemoteText(key, text, voiceId)
                if (!remoteOk && !closed && voiceKey == key) {
                    speech()?.let { controller ->
                        controller.configure(false, preferences().voiceName)
                        controller.speak(key, text)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // 朗读失败只剩气泡，不弹错、不崩游戏。
            }
        }
    }

    private fun stopVoice() {
        voiceJob?.cancel()
        voiceJob = null
        voiceKey = ""
        vm.stopRemoteSpeech()
        speech()?.stop()
        if (sentSpeaking) {
            sentSpeaking = false
            bridge.send(peachFarmVoiceStateCommand(false))
        }
    }

    /** 远程/系统朗读的真实播放状态变化时回 voiceState（合成中不算在说）。 */
    fun onVoicePlaybackChanged(remoteSpeakingId: String, systemSpeakingId: String?) {
        if (closed) return
        val speaking = voiceKey.isNotBlank() &&
            (remoteSpeakingId == voiceKey || systemSpeakingId == voiceKey)
        if (speaking != sentSpeaking) {
            sentSpeaking = speaking
            if (ready) bridge.send(peachFarmVoiceStateCommand(speaking))
        }
    }

    fun close() {
        if (closed) return
        stopVoice()
        closed = true
        bridge.close()
    }
}

/**
 * 全屏游戏页（小手机子页结构：无顶部切换栏、无边距，WebView 占满）。
 * 横竖屏都支持：MainActivity 已声明 orientation configChanges，旋转不
 * 重建页面，这里补发 resize 让游戏重排；退出走游戏 exit 事件、原生
 * 返回按钮或系统返回键，都回小手机桌面。
 */
@Composable
@SuppressLint("JavascriptInterface")
internal fun PeachFarmPage(
    vm: AmoreViewModel,
    state: AppState,
    persona: PersonaProfile?,
    style: AmoreStyle?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { PeachFarmStore(context.applicationContext) }
    val speech = LocalSpeechController.current
    val personaState = rememberUpdatedState(persona)
    val preferencesState = rememberUpdatedState(state.preferences)
    val speechState = rememberUpdatedState(speech)
    val styleState = rememberUpdatedState(style)
    val onBackState = rememberUpdatedState(onBack)
    val controller = remember(persona?.id) {
        PeachFarmController(
            vm = vm, store = store, scope = scope,
            persona = { personaState.value },
            preferences = { preferencesState.value },
            speech = { speechState.value },
            taColor = {
                peachFarmColorHex(styleState.value?.accentText ?: Color(0xFFFF5C9A))
            },
            onExit = { onBackState.value() },
        )
    }
    BackHandler { onBack() }
    LaunchedEffect(controller) { controller.runTimerLoop() }
    LaunchedEffect(state.remoteSpeakingId, speech?.speakingId) {
        controller.onVoicePlaybackChanged(state.remoteSpeakingId, speech?.speakingId)
    }
    val orientation = LocalConfiguration.current.orientation
    LaunchedEffect(orientation) {
        delay(150)
        controller.bridge.dispatchResize()
    }
    DisposableEffect(controller) { onDispose { controller.close() } }

    Box(Modifier.fillMaxSize().background(Color.Black).testTag("phone.peachFarm")) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val loader = WebViewAssetLoader.Builder()
                    .addPathHandler(
                        "/assets/",
                        WebViewAssetLoader.AssetsPathHandler(ctx),
                    )
                    .build()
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
                    displayZoomControls = false
                    textZoom = 100
                }
                view.webChromeClient = WebChromeClient()
                view.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse? {
                        if (request.url.host != "appassets.androidplatform.net") return null
                        return loader.shouldInterceptRequest(request.url)
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean =
                        // 游戏页不许导航离开 assets（外链/跳转一律拦下）。
                        request.url.host != "appassets.androidplatform.net"
                }
                view.addJavascriptInterface(controller.bridge, "AmoreNative")
                controller.bridge.attach(view)
                view.loadUrl("https://appassets.androidplatform.net/assets/PeachFarm.html")
                // 首帧布局后补发 resize，CSS viewport 与真实窗口对齐（同小应用页）。
                view.postDelayed({
                    if (view.isAttachedToWindow) controller.bridge.dispatchResize()
                }, 150L)
                view
            },
            update = {},
            onRelease = { view ->
                controller.close()
                runCatching {
                    view.stopLoading()
                    view.removeJavascriptInterface("AmoreNative")
                    view.destroy()
                }
            },
        )
        // 原生返回按钮兜底：游戏内 exit 之外也能回小手机（同小应用页样式）。
        IconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding()
                .padding(top = 4.dp, start = 8.dp).size(28.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.86f))
                .border(0.6.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), CircleShape)
                .testTag("phone.peachFarm.back"),
        ) {
            Icon(
                Icons.Outlined.ChevronLeft,
                contentDescription = tr("返回小手机"),
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
