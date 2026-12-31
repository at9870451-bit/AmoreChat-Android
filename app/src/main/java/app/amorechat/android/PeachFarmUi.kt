package app.amorechat.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.opengl.GLSurfaceView
import android.util.Log
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 蜜桃农场（PeachFarm）：小手机桌面入口，点开原生全屏 3D 游戏。
 * fix37 起 C++ + Kotlin：游戏逻辑/渲染/几何/动画/碰撞寻路/粒子/
 * 昼夜/存档序列化/AI 角色状态机/气泡投影排队全在共享 C++17 核心
 * （app/src/main/cpp/peachfarm，见 PeachFarmNative 桥），Kotlin 只留
 * 宿主部分。TA 由当前人设 + 当前模型真接管（进农场/玩家消息/走近/
 * 定时决策），决策走 App 内部管线（vm.personaReply：内部线路切换、
 * 当前人设与记忆注入、后端下发模型、账号防掉；朗读走
 * vm.speakRemoteText 人设音色 + 人设语音开关），游戏层不写模型
 * 请求、不写死接口或密钥。say 头顶气泡 + 按人设音色朗读；
 * 存档按人设分开，旧存档只继承金币/天数。
 */

/**
 * 农场全屏状态（fix40）：PeachFarmPage 进入时置 true，Ui.kt 据此隐藏
 * 底部 tab 并去掉根部 safeDrawingPadding，农场真正占满整屏；退出恢复。
 */
internal object PeachFarmFullscreen {
    var active by mutableStateOf(false)
}

internal val PEACH_FARM_ACTIONS = setOf("farm", "feed", "home", "sit", "sleep", "follow", "idle")

/** 模型一轮决策：say 可空（只做动作），action/moveTo 可空（只说话）。 */
internal data class PeachFarmDecision(
    val say: String = "",
    val action: String? = null,
    val moveX: Double? = null,
    val moveZ: Double? = null,
)

/**
 * 解析模型输出的 JSON {say,action}（容忍代码块/前后废话，action 只认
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

/** 农场存档：按人设分开存 SharedPreferences（原生 JSON，见引擎）。 */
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
        "enter" -> "用户刚刚来到蜜桃农场，你迎上去打个招呼，并决定你接下来做什么。"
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
 * 农场会话控制：AI 决策（进农场/玩家消息/走近/定时 45-90 秒）、
 * say 气泡与朗读。决策结果经命令队列投递到 GL 线程改引擎状态；
 * 模型失败这一轮什么都不发，不写假台词/假动作。
 */
internal class PeachFarmController(
    private val vm: AmoreViewModel,
    private val scope: CoroutineScope,
    private val handle: Long,
    private val commands: ConcurrentLinkedQueue<() -> Unit>,
    private val nearTa: () -> Boolean,
    private val taState: () -> JSONObject,
    private val persona: () -> PersonaProfile?,
    private val preferences: () -> Preferences,
    private val speech: () -> SpeechController?,
) {
    private var closed = false
    private var inFlight = false
    private var queuedPlayer = ""
    private var lastDecisionAt = 0L
    private val dialogue = mutableListOf<Pair<String, String>>()

    private var voiceKey = ""
    private var voiceSeq = 0
    private var voiceJob: Job? = null

    private fun taName(): String = persona()?.name?.ifBlank { "TA" } ?: "TA"

    fun onEnter() = requestDecision("enter")

    fun onNear() = requestDecision("near")

    fun onPlayerMessage(text: String) {
        val clean = text.trim().take(500)
        if (clean.isBlank() || closed) return
        synchronized(dialogue) { dialogue += "用户" to clean }
        requestDecision("player", clean)
    }

    /** 定时决策：每 45-90 秒一轮。 */
    suspend fun runTimerLoop() {
        while (true) {
            delay(Random.nextLong(45_000L, 90_001L))
            if (closed) return
            requestDecision("timer")
        }
    }

    private fun requestDecision(trigger: String, playerText: String = "") {
        if (closed) return
        // 没选人设就没有 TA 本人：不调模型、不发假台词，游戏本身照常玩。
        if (persona() == null) return
        val now = System.currentTimeMillis()
        // 走近触发带冷却，避免在身边来回进出刷模型；玩家说话不冷却。
        if (trigger == "near" && now - lastDecisionAt < 25_000L) return
        synchronized(this) {
            if (inFlight) {
                // 决策进行中：玩家消息排队，当前轮结束立刻接着真回复，不丢。
                if (trigger == "player" && playerText.isNotBlank())
                    queuedPlayer = listOf(queuedPlayer, playerText)
                        .filter { it.isNotBlank() }.joinToString("\n")
                return
            }
            inFlight = true
        }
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
                val queued: String
                synchronized(this@PeachFarmController) {
                    inFlight = false
                    queued = queuedPlayer
                    queuedPlayer = ""
                }
                if (!closed && queued.isNotBlank()) requestDecision("player", queued)
            }
        }
    }

    private suspend fun fetchDecision(trigger: String): PeachFarmDecision? {
        val persona = persona() ?: return null
        val snapshot = synchronized(dialogue) { dialogue.toList() }
        val messages = peachFarmDecisionMessages(
            trigger = trigger, taName = taName(), near = nearTa(),
            taState = taState(), dialogue = snapshot,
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
        if (decision.moveX != null && decision.moveZ != null) {
            val x = decision.moveX; val z = decision.moveZ
            commands.add { PeachFarmNative.nativeTaMoveTo(handle, x, z) }
        }
        decision.action?.let { action ->
            commands.add { PeachFarmNative.nativeTaAction(handle, action) }
        }
        if (decision.say.isNotBlank()) {
            synchronized(dialogue) { dialogue += taName() to decision.say }
            val say = decision.say
            commands.add { PeachFarmNative.nativeTaSay(handle, say) }
            speak(say)
        }
    }

    /**
     * say 同时朗读：人设语音输出关（proactiveVoice 关）或全局静音时只出
     * 气泡，全局开关不能覆盖人设关语音；开着走现有 TTS 管线（人设音色
     * 远程 TTS 优先，失败改系统离线朗读，同聊天手动朗读）。
     * 同时只播一条，新 say 打断旧的。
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
        commands.add { PeachFarmNative.nativeSetTaSpeaking(handle, false) }
    }

    /** 远程/系统朗读的真实播放状态变化时同步 TA 说话动画。 */
    fun onVoicePlaybackChanged(remoteSpeakingId: String, systemSpeakingId: String?) {
        if (closed) return
        val speaking = voiceKey.isNotBlank() &&
            (remoteSpeakingId == voiceKey || systemSpeakingId == voiceKey)
        commands.add { PeachFarmNative.nativeSetTaSpeaking(handle, speaking) }
    }

    fun close() {
        if (closed) return
        stopVoice()
        closed = true
    }
}

/**
 * EGL 配置选择（fix40 回退链）：ES3+MSAA4 -> ES3 -> ES3 深度24 ->
 * ES2+MSAA4 -> ES2 -> 任意 RGBA8888+深度16。旧版只有 ES3 两档且
 * 第二档失败直接 configs[0]!! 崩；现在逐档试、带 WINDOW_BIT/CONFORMANT，
 * 全失败才抛带原因的异常。C++ 侧按上下文实际版本走 ES3/ES2 双路径。
 */
internal class PeachFarmEglConfigChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        fun attribs(renderable: Int, msaa: Boolean, depth: Int) = intArrayOf(
            EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, depth,
            EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
            EGL10.EGL_RENDERABLE_TYPE, renderable,
            0x3042, renderable, // EGL_CONFORMANT：Android 的 EGL10 接口未暴露该常量
            *(if (msaa) intArrayOf(EGL10.EGL_SAMPLE_BUFFERS, 1, EGL10.EGL_SAMPLES, 4)
              else intArrayOf()),
            EGL10.EGL_NONE,
        )
        val es3 = 0x40 // EGL_OPENGL_ES3_BIT_KHR
        val es2 = 0x04 // EGL_OPENGL_ES2_BIT
        val attempts = listOf(
            attribs(es3, msaa = true, depth = 16),
            attribs(es3, msaa = false, depth = 16),
            attribs(es3, msaa = false, depth = 24),
            attribs(es2, msaa = true, depth = 16),
            attribs(es2, msaa = false, depth = 16),
            intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                EGL10.EGL_NONE,
            ),
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val counts = IntArray(1)
        for ((index, attempt) in attempts.withIndex()) {
            if (egl.eglChooseConfig(display, attempt, configs, 1, counts) &&
                counts[0] > 0 && configs[0] != null
            ) {
                Log.i("PeachFarmGL", "EGL config attempt=$index ok")
                return configs[0]!!
            }
        }
        throw IllegalStateException("PeachFarm: no usable EGL config")
    }
}

/**
 * EGL 上下文工厂（fix40）：先建 ES3 上下文，失败回退 ES2（C++ 按
 * GL_VERSION 探测走双路径）。旧版 setEGLContextClientVersion(3) 写死，
 * ES3 建上下文失败时 GLSurfaceView 直接抛错/黑屏无回退。
 */
internal class PeachFarmEglContextFactory : GLSurfaceView.EGLContextFactory {
    override fun createContext(
        egl: EGL10, display: EGLDisplay, config: EGLConfig,
    ): javax.microedition.khronos.egl.EGLContext {
        for (version in intArrayOf(3, 2)) {
            val attribs = intArrayOf(
                0x3098, version, // EGL_CONTEXT_CLIENT_VERSION
                EGL10.EGL_NONE,
            )
            val context = egl.eglCreateContext(
                display, config, EGL10.EGL_NO_CONTEXT, attribs)
            if (context != null && context != EGL10.EGL_NO_CONTEXT) {
                Log.i("PeachFarmGL", "EGL context ES$version created")
                return context
            }
            Log.w("PeachFarmGL",
                "EGL context ES$version failed err=${egl.eglGetError()}")
        }
        throw IllegalStateException("PeachFarm: eglCreateContext ES3/ES2 both failed")
    }

    override fun destroyContext(
        egl: EGL10, display: EGLDisplay,
        context: javax.microedition.khronos.egl.EGLContext,
    ) {
        egl.eglDestroyContext(display, context)
    }
}

/**
 * 全屏游戏页（fix40：打开自动横屏 SENSOR_LANDSCAPE + 沉浸全屏隐藏
 * 系统栏与底部 tab，GL 占满整屏；退出恢复原方向/系统栏/tab。
 * MainActivity 已声明 orientation configChanges，旋转不重建页面、
 * GL surface 只改尺寸；退出走原生返回按钮或系统返回键，回小手机桌面。
 */
@Composable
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
    // C++ 核心句柄（按人设重建并读该人设存档；序列化在 C++，落盘在宿主）
    val handle = remember(persona?.id) {
        PeachFarmNative.nativeCreate(System.currentTimeMillis()).also {
            PeachFarmNative.nativeLoadSave(it, store.loadSave(persona?.id))
        }
    }
    val commands = remember(persona?.id) {
        ConcurrentLinkedQueue<() -> Unit>()
    }
    var hud by remember(persona?.id) {
        mutableStateOf(FarmHud(0, 1, 8.5f, null, "草莓", null, 0, "", 0.5f, 0.3f,
            false, false, false))
    }
    var firstPerson by remember { mutableStateOf(false) }
    var chatText by remember { mutableStateOf("") }
    var toastVisible by remember { mutableStateOf<String?>(null) }
    var joyOffset by remember { mutableStateOf(Offset.Zero) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // 自适应分辨率：帧率不够时降 surface 固定尺寸（仍全屏拉伸显示）。
    var glViewRef by remember { mutableStateOf<GLSurfaceView?>(null) }
    // controller 在 renderer 之后建（决策要读 renderer 的 TA 状态快照）；
    // onNearTa 先经引用转发，避免循环依赖。
    val controllerHolder = remember { arrayOfNulls<PeachFarmController>(1) }
    val qualityRenderer = remember(persona?.id) {
        PeachFarmGlRenderer(
            handle = handle,
            taColorArgb = (style?.accentText ?: Color(0xFFFF5C9A)).toArgb(),
            commands = commands,
            onHud = { hud = it },
            onNearTa = { mainHandler.post { controllerHolder[0]?.onNear() } },
            onQualityScale = { scale ->
                mainHandler.post {
                    val view = glViewRef ?: return@post
                    val w = (view.width * scale).roundToInt().coerceAtLeast(320)
                    val h = (view.height * scale).roundToInt().coerceAtLeast(320)
                    view.holder.setFixedSize(w, h)
                }
            },
            onSaveSnapshot = { json ->
                mainHandler.post { store.save(personaState.value?.id, json) }
            },
        )
    }
    val controller = remember(persona?.id) {
        PeachFarmController(
            vm = vm, scope = scope, handle = handle, commands = commands,
            nearTa = { qualityRenderer.nearTa },
            taState = { qualityRenderer.taStateJson },
            persona = { personaState.value },
            preferences = { preferencesState.value },
            speech = { speechState.value },
        ).also { controllerHolder[0] = it }
    }

    BackHandler { onBack() }

    // fix40 自动横屏 + 沉浸全屏：进入即 SENSOR_LANDSCAPE 并隐藏系统栏，
    // PeachFarmFullscreen 让 Ui.kt 隐藏底部 tab/去掉根部安全区内边距；
    // 退出（dispose）恢复进入前的方向与系统栏。SideEffect 每帧重组后
    // 重申，防止主题 OperitSystemBars 的 effect 把系统栏重新 show 出来。
    val farmView = LocalView.current
    val farmActivity = remember(context) {
        var ctx: Context? = context
        while (ctx is ContextWrapper && ctx !is Activity) ctx = ctx.baseContext
        ctx as? Activity
    }
    DisposableEffect(farmActivity) {
        val activity = farmActivity
        if (activity == null) {
            PeachFarmFullscreen.active = true
            onDispose { PeachFarmFullscreen.active = false }
        } else {
            val previousOrientation = activity.requestedOrientation
            PeachFarmFullscreen.active = true
            activity.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            val controller = WindowCompat.getInsetsController(
                activity.window, farmView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            onDispose {
                PeachFarmFullscreen.active = false
                activity.requestedOrientation = previousOrientation
                WindowCompat.getInsetsController(activity.window, farmView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    SideEffect {
        val activity = farmActivity ?: return@SideEffect
        if (activity.requestedOrientation !=
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        ) activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        WindowCompat.getInsetsController(activity.window, farmView)
            .hide(WindowInsetsCompat.Type.systemBars())
    }

    // GLSurfaceView 生命周期转发（fix40）：旧版只在 dispose 时 onPause、
    // 从未 onResume，切后台再回来 surface 可能停在未呈现帧（品红/冻屏）。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glViewRef?.onResume()
                Lifecycle.Event.ON_PAUSE -> glViewRef?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(controller) {
        delay(700)
        controller.onEnter()
        controller.runTimerLoop()
    }
    LaunchedEffect(state.remoteSpeakingId, speech?.speakingId) {
        controller.onVoicePlaybackChanged(state.remoteSpeakingId, speech?.speakingId)
    }
    LaunchedEffect(hud.toastSeq) {
        if (hud.toastSeq > 0) {
            toastVisible = hud.toast
            delay(2600)
            toastVisible = null
        }
    }
    // 存档落盘：C++ 脏标记时 GL 线程生成快照经 onSaveSnapshot 落盘；
    // 离开页面用最近快照兜底，再销毁 C++ 句柄。
    DisposableEffect(controller, handle) {
        onDispose {
            controller.close()
            glViewRef?.onPause()
            qualityRenderer.lastSaveJson?.let {
                store.save(personaState.value?.id, it)
            }
            PeachFarmNative.nativeDestroy(handle)
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).testTag("phone.peachFarm"),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                GLSurfaceView(ctx).apply {
                    // fix40：ES3 建上下文失败回退 ES2（见工厂/配置回退链），
                    // 不再 setEGLContextClientVersion(3) 写死无回退。
                    setEGLContextFactory(PeachFarmEglContextFactory())
                    setEGLConfigChooser(PeachFarmEglConfigChooser())
                    // 旋转横屏/切后台尽量保住 EGL 上下文，避免重建丢帧；
                    // 保不住时 C++ surfaceCreated 会完整重建 GL 对象。
                    preserveEGLContextOnPause = true
                    setRenderer(qualityRenderer)
                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    glViewRef = this
                }
            },
            update = { view -> glViewRef = view },
            onRelease = { view -> view.onPause() },
        )

        // 右半屏拖动转视角（斜45转偏航，第一人称转头）
        Box(
            Modifier.fillMaxSize()
                .pointerInput(firstPerson) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        qualityRenderer.camYaw -= drag.x * 0.005f
                        if (firstPerson) {
                            qualityRenderer.camPitch =
                                (qualityRenderer.camPitch - drag.y * 0.004f)
                                    .coerceIn(-1.1f, 1.1f)
                        }
                    }
                },
        )

        // TA 头顶气泡（原生 Compose 渲染，跟随投影坐标）
        if (hud.bubbleVisible && hud.bubble.isNotBlank()) {
            val density = LocalDensity.current
            val bubbleWidthDp = 220.dp
            val xPx = with(density) { (maxWidth * hud.bubbleX - bubbleWidthDp / 2).toPx() }
                .coerceIn(8f, with(density) { (maxWidth - bubbleWidthDp - 8.dp).toPx() }
                    .coerceAtLeast(8f))
            val yPx = (with(density) { (maxHeight * hud.bubbleY).toPx() } -
                with(density) { 86.dp.toPx() }).coerceAtLeast(8f)
            Box(
                Modifier.offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
                    .widthIn(max = bubbleWidthDp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.94f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("phone.peachFarm.bubble"),
            ) {
                Text(hud.bubble, color = Color(0xFF4A2A3A), fontSize = 14.sp)
            }
        }

        // 顶栏：返回 / 金币·天数·时段 / 视角切换
        Row(
            Modifier.align(Alignment.TopStart).safeDrawingPadding()
                .padding(top = 6.dp, start = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(34.dp).clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.88f))
                    .testTag("phone.peachFarm.back"),
            ) {
                Icon(Icons.Outlined.ChevronLeft, contentDescription = tr("返回小手机"),
                    modifier = Modifier.size(18.dp), tint = Color(0xFF4A2A3A))
            }
            val hourInt = hud.hour.toInt()
            val minute = ((hud.hour - hourInt) * 60).toInt()
            val clock = "%02d:%02d".format(hourInt, minute)
            Text(
                "🪙 ${hud.coins} · 第 ${hud.day} 天 · $clock",
                color = Color(0xFF4A2A3A), fontSize = 14.sp,
                modifier = Modifier.padding(start = 8.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.88f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).safeDrawingPadding()
                .padding(top = 6.dp, end = 10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White.copy(alpha = 0.88f))
                .border(0.6.dp, Color(0xFFF2A7C3), RoundedCornerShape(999.dp))
                .clickable {
                    firstPerson = !firstPerson
                    qualityRenderer.firstPerson = firstPerson
                    if (firstPerson) qualityRenderer.camPitch = 0f
                }
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .testTag("phone.peachFarm.camera"),
        ) {
            Text(if (firstPerson) tr("第一人称") else tr("斜45度"),
                color = Color(0xFF4A2A3A), fontSize = 14.sp)
        }

        // Toast
        toastVisible?.let { toast ->
            Box(
                Modifier.align(Alignment.TopCenter).safeDrawingPadding()
                    .padding(top = 54.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF4A2A3A).copy(alpha = 0.82f))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(toast, color = Color.White, fontSize = 14.sp) }
        }

        // 左下虚拟摇杆
        Box(
            Modifier.align(Alignment.BottomStart).safeDrawingPadding()
                .padding(start = 22.dp, bottom = 76.dp).size(124.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.22f))
                .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = {
                            joyOffset = Offset.Zero
                            qualityRenderer.joyX = 0f
                            qualityRenderer.joyY = 0f
                        },
                        onDragCancel = {
                            joyOffset = Offset.Zero
                            qualityRenderer.joyX = 0f
                            qualityRenderer.joyY = 0f
                        },
                    ) { change, drag ->
                        change.consume()
                        val next = joyOffset + drag
                        val max = 44.dp.toPx()
                        val len = hypot(next.x, next.y)
                        joyOffset = if (len > max) next * (max / len) else next
                        qualityRenderer.joyX = (joyOffset.x / max).coerceIn(-1f, 1f)
                        qualityRenderer.joyY = (joyOffset.y / max).coerceIn(-1f, 1f)
                    }
                }
                .testTag("phone.peachFarm.joystick"),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.offset { IntOffset(joyOffset.x.roundToInt(), joyOffset.y.roundToInt()) }
                    .size(54.dp).clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.85f)),
            )
        }

        // 右下：种子切换 + 上下文动作大按钮
        Box(
            Modifier.align(Alignment.BottomEnd).safeDrawingPadding()
                .padding(end = 20.dp, bottom = 76.dp),
        ) {
            Box(
                Modifier.align(Alignment.BottomEnd).offset(y = (-92).dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.88f))
                    .clickable { commands.add { PeachFarmNative.nativeCycleSeed(handle) } }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
                    .testTag("phone.peachFarm.seed"),
            ) {
                Text("🌱 ${hud.seedLabel}", color = Color(0xFF4A2A3A), fontSize = 14.sp)
            }
            hud.actionLabel?.let { label ->
                Box(
                    Modifier.align(Alignment.BottomEnd).size(84.dp).clip(CircleShape)
                        .background(Color(0xFFFF5C9A))
                        .border(2.dp, Color.White.copy(alpha = 0.8f), CircleShape)
                        .clickable { commands.add { PeachFarmNative.nativeInteract(handle) } }
                        .padding(8.dp)
                        .testTag("phone.peachFarm.action"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = Color.White, fontSize = 15.sp)
                }
            }
        }

        // 底部跟 TA 说话输入框
        Row(
            Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White.copy(alpha = 0.94f))
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = chatText,
                onValueChange = { chatText = it },
                singleLine = true,
                textStyle = TextStyle(color = Color(0xFF4A2A3A), fontSize = 15.sp),
                cursorBrush = SolidColor(Color(0xFFFF5C9A)),
                modifier = Modifier.weight(1f, fill = false)
                    .widthIn(min = 180.dp, max = 420.dp)
                    .testTag("phone.peachFarm.input"),
                decorationBox = { inner ->
                    if (chatText.isEmpty())
                        Text(tr("跟 TA 说话…"), color = Color(0xFFB08A9A), fontSize = 15.sp)
                    inner()
                },
            )
            Box(
                Modifier.clip(CircleShape).background(Color(0xFFFF5C9A))
                    .clickable {
                        if (chatText.isNotBlank()) {
                            controller.onPlayerMessage(chatText)
                            chatText = ""
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
                    .testTag("phone.peachFarm.send"),
            ) { Text(tr("发送"), color = Color.White, fontSize = 14.sp) }
        }
    }
}
