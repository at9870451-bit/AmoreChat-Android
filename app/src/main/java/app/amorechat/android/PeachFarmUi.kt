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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.key
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.core.view.ViewCompat
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
 * 存档按人设分开，v2 存档交共享核心迁移 v3。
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
    val say = obj.optString("say").trim().let { if (it == "null") "" else it }.take(2048)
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
        "say 只放一句当面讲的口语，尽量不超过 16 字。禁止旁白、动作、括号、星号、角色名前缀和长段落。" +
        "用户说话时先回答；没话说就留空。优先让手头的活做完，不改变计划可省略 action。" +
        "farm 到田边播种浇水收获（小麦、葡萄搭架、玉米、向日葵、草莓、胡萝卜、番茄、南瓜），" +
        "feed 喂鸡羊牛狗猫并收蛋奶毛。后排依次为谷仓、蜜桃小屋、花房、磨坊。" +
        "home 回小屋，只有小屋有沙发、床、衣柜和电视；累了 sit，夜里 sleep。" +
        "follow 跟着用户，idle 暂停。仅在要去指定坐标时用数字 x、z 代替 action。"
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
        commands.add { PeachFarmNative.nativeTaAction(handle, "listen") }
        if (voiceKey.isNotBlank()) stopVoice()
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
        // 是否切候选线路交给 App。已收到内容不另起第二次请求；纯口语容错，绝不朗读坏 JSON。
        return parsePeachFarmDecision(raw) ?: if (trigger == "player" && raw.isNotBlank() &&
            raw.none { it in "{}[]`" }) PeachFarmDecision(say = raw.take(2048)) else null
    }

    private fun dispatch(decision: PeachFarmDecision) {
        val action = decision.action
        val x = decision.moveX
        val z = decision.moveZ
        // 两个目标不能在同一帧互相覆盖。
        if (action != null && action != "idle") {
            commands.add { PeachFarmNative.nativeTaAction(handle, action) }
        } else if (x != null && z != null) {
            commands.add { PeachFarmNative.nativeTaMoveTo(handle, x, z) }
        } else if (action == "idle") {
            commands.add { PeachFarmNative.nativeTaAction(handle, "idle") }
        }
        // 唯一的气泡/对话记忆/TTS 文本入口；过滤为空时仅保留动作。
        if (decision.say.isBlank()) return
        val say = PeachFarmNative.nativeShortSpeech(decision.say)
        if (say.isBlank()) return
        synchronized(dialogue) { dialogue += taName() to say }
        commands.add { PeachFarmNative.nativeTaSay(handle, decision.say) }
    }

    /** 由 GL 快照通知新一句实际出队；背对 TA 时也可以听到。 */
    fun onBubbleChanged(text: String) {
        if (!closed && text.isNotBlank()) speak(text)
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
        if (voiceKey.isNotBlank() && (!personaVoiceOutputAllowed(persona()) || preferences().muted)) {
            stopVoice()
            return
        }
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
    // 连 AndroidView、协程与命令队列一起按人设隔离，避免换人后复用旧句柄。
    key(persona?.id) { PeachFarmSession(vm, state, persona, style, onBack) }
}

@Composable
private fun PeachFarmSession(
    vm: AmoreViewModel, state: AppState, persona: PersonaProfile?,
    style: AmoreStyle?, onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { PeachFarmStore(context.applicationContext) }
    val speech = LocalSpeechController.current
    val personaState = rememberUpdatedState(persona)
    val preferencesState = rememberUpdatedState(state.preferences)
    val speechState = rememberUpdatedState(speech)
    val saveOwner = persona?.id
    val handle = remember {
        PeachFarmNative.nativeCreate(System.currentTimeMillis()).also {
            // 原键、原文传入：v2 迁移和 v3 读写都由 C++ 负责。
            PeachFarmNative.nativeLoadSave(it, store.loadSave(saveOwner))
        }
    }
    val commands = remember { ConcurrentLinkedQueue<() -> Unit>() }
    val hud = remember {
        mutableStateOf(FarmHud(0, 1, 8.5f, null, "草莓", null, 0, "", 0.5f, 0.3f,
            false, false, false))
    }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var glViewRef by remember { mutableStateOf<GLSurfaceView?>(null) }
    val controllerHolder = remember { arrayOfNulls<PeachFarmController>(1) }
    val qualityRenderer = remember {
        PeachFarmGlRenderer(
            handle = handle,
            taColorArgb = (style?.accentText ?: Color(0xFFFF5C9A)).toArgb(),
            commands = commands,
            onHud = { next ->
                if (next.bubble != hud.value.bubble && next.bubble.isNotBlank()) {
                    mainHandler.post { controllerHolder[0]?.onBubbleChanged(next.bubble) }
                }
                hud.value = next
            },
            onNearTa = { mainHandler.post { controllerHolder[0]?.onNear() } },
            // 只请求帧率，Surface 永远用布局的物理像素，不缩放拉伸。
            onRateHint = { hz ->
                mainHandler.post {
                    val surface = glViewRef?.holder?.surface
                    if (android.os.Build.VERSION.SDK_INT >= 30 && surface?.isValid == true) {
                        runCatching { surface.setFrameRate(hz, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
                    }
                }
            },
            onSaveSnapshot = { json -> store.save(saveOwner, json) },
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
    val farmView = LocalView.current
    val farmActivity = remember(context) {
        var ctx: Context? = context
        while (ctx is ContextWrapper && ctx !is Activity) ctx = ctx.baseContext
        ctx as? Activity
    }
    val bars = remember(farmActivity, farmView) {
        farmActivity?.let { WindowCompat.getInsetsController(it.window, farmView) }
    }
    DisposableEffect(farmActivity, bars) {
        val previousOrientation = farmActivity?.requestedOrientation
        val previousBehavior = bars?.systemBarsBehavior
        val previousInsets = ViewCompat.getRootWindowInsets(farmView)
        val status = WindowInsetsCompat.Type.statusBars()
        val nav = WindowInsetsCompat.Type.navigationBars()
        val statusShown = previousInsets?.isVisible(status) != false
        val navShown = previousInsets?.isVisible(nav) != false
        PeachFarmFullscreen.active = true
        farmActivity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            PeachFarmFullscreen.active = false
            bars?.hide(WindowInsetsCompat.Type.ime())
            if (previousBehavior != null) bars?.systemBarsBehavior = previousBehavior
            if (statusShown) bars?.show(status) else bars?.hide(status)
            if (navShown) bars?.show(nav) else bars?.hide(nav)
            if (previousOrientation != null) farmActivity?.requestedOrientation = previousOrientation
        }
    }
    // 主题变更可能重置系统栏；HUD 与摇杆的逐帧变化只在子组合读取。
    SideEffect { bars?.hide(WindowInsetsCompat.Type.systemBars()) }
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(imeOpen) { if (!imeOpen) bars?.hide(WindowInsetsCompat.Type.systemBars()) }

    // GLSurfaceView 生命周期转发（fix40）：旧版只在 dispose 时 onPause、
    // 从未 onResume，切后台再回来 surface 可能停在未呈现帧（品红/冻屏）。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    bars?.hide(WindowInsetsCompat.Type.systemBars())
                    glViewRef?.onResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    glViewRef?.onPause()
                    qualityRenderer.snapshotWhilePaused()
                }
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
    LaunchedEffect(state.remoteSpeakingId, speech?.speakingId, state.preferences.muted, persona?.proactiveVoice) {
        controller.onVoicePlaybackChanged(state.remoteSpeakingId, speech?.speakingId)
    }
    DisposableEffect(controller, handle) {
        onDispose {
            controllerHolder[0] = null
            controller.close()
            // onPause 等待 GL 线程停稳，方可在 UI 线程移交句柄并做最终快照。
            glViewRef?.onPause()
            glViewRef = null
            qualityRenderer.snapshotWhilePaused()
            PeachFarmNative.nativeDestroy(handle)
        }
    }

    Box(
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

        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        fun dismiss() { focus.clearFocus(); keyboard?.hide() }
        // 两个触摸面分开捕获 pointerId，不让另一只手接管已松开的手势。
        Box(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.5f).fillMaxHeight()
            .pointerInput(qualityRenderer, imeOpen) {
                followFinger(onDown = { if (imeOpen) dismiss() }) { _, delta ->
                    qualityRenderer.turn(delta.x / density, delta.y / density)
                }
            }.testTag("phone.peachFarm.look"))
        // 不给投影层或 GL 加安全区/IME padding。只让输入栏消费键盘高度。
        FarmOverlay(
            readHud = { hud.value }, renderer = qualityRenderer, imeOpen = imeOpen,
            onBack = { dismiss(); onBack() }, onSend = { controller.onPlayerMessage(it); dismiss() },
            onSeed = { commands.add { PeachFarmNative.nativeCycleSeed(handle) } },
            onAction = { commands.add { PeachFarmNative.nativeInteract(handle) } },
        )
    }
}

private suspend fun PointerInputScope.followFinger(
    onDown: (Offset) -> Unit = {}, onUp: () -> Unit = {},
    move: (position: Offset, delta: Offset) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        try {
            onDown(down.position)
            while (true) {
                val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!finger.pressed || finger.isConsumed) break
                val delta = finger.position - finger.previousPosition
                if (delta != Offset.Zero) { move(finger.position, delta); finger.consume() }
            }
        } finally { onUp() }
    }
}

private val Cream = Color(0xFAFFF9EC)
private val Cocoa = Color(0xFF693D49)
private val Blush = Color(0xFFFFDBDA)
private val Berry = Color(0xFFAD405D)
private val Petal = Color(0xFFF1A8B2)
private val Mint = Color(0xFFF0FADE)

private fun Modifier.farmPill(tone: Color = Cream): Modifier =
    clip(CircleShape).background(tone).border(1.dp, Color.White.copy(alpha = .86f), CircleShape)

@Composable
private fun FarmPill(
    label: String, tag: String, modifier: Modifier = Modifier,
    tone: Color = Cream, onTap: (() -> Unit)? = null,
) {
    Box(modifier.farmPill(tone)
        .then(if (onTap == null) Modifier else Modifier.clickable(onClick = onTap))
        .testTag("phone.peachFarm.$tag").padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = Cocoa, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 按实测大小围绕投影居中，始终以上边缘安全区与 TA 头顶之间的空间为限。 */
@Composable
private fun HeadBubble(hud: FarmHud) {
    if (!hud.bubbleVisible || hud.bubble.isBlank() || hud.bubbleX !in 0f..1f || hud.bubbleY !in 0f..1f) return
    val safe = WindowInsets.safeDrawing
    val shape = RoundedCornerShape(15.dp)
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            Text(hud.bubble, color = Cocoa, fontSize = 13.sp, lineHeight = 17.sp,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(shape).background(Cream).border(1.dp, Petal, shape)
                    .padding(horizontal = 10.dp, vertical = 5.dp).testTag("phone.peachFarm.bubble"))
        },
    ) { items, c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val edge = 6.dp.roundToPx()
        val left = safe.getLeft(this, layoutDirection) + edge
        val right = w - safe.getRight(this, layoutDirection) - edge
        val top = safe.getTop(this) + edge
        val limit = minOf(182.dp.roundToPx(), (w * .36f).roundToInt(), (right - left).coerceAtLeast(0))
        val bubble = items.single().measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = limit))
        val x = (hud.bubbleX * w - bubble.width / 2f).roundToInt().coerceIn(left, maxOf(left, right - bubble.width))
        var y = (hud.bubbleY * h).roundToInt() - bubble.height - edge
        val noCover = 18.dp.roundToPx()
        if (x < w / 2 + noCover && x + bubble.width > w / 2 - noCover &&
            y < h / 2 + noCover && y + bubble.height > h / 2 - noCover) {
            y = h / 2 - noCover - bubble.height
        }
        val side = minOf(126.dp.roundToPx(), w / 4)
        val atEdge = x < left + side || x + bubble.width > right - side
        val bottom = h - safe.getBottom(this) - if (atEdge) side else 46.dp.roundToPx()
        layout(w, h) {
            if (y >= top && y + bubble.height <= bottom) bubble.place(x, y)
        }
    }
}

@Composable
private fun FarmOverlay(
    readHud: () -> FarmHud, renderer: PeachFarmGlRenderer, imeOpen: Boolean,
    onBack: () -> Unit, onSend: (String) -> Unit, onSeed: () -> Unit, onAction: () -> Unit,
) {
    val hud = readHud()
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hud.toastSeq) {
        if (hud.toastSeq > 0) {
            toast = hud.toast
            delay(1950)
            toast = null
        }
    }
    if (!imeOpen) HeadBubble(hud)
    // 顶部、摇杆、动作区避开系统栏/刘海但不被键盘整体顶到画面中央。
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .union(WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom))
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(safe).padding(horizontal = 10.dp, vertical = 7.dp)) {
        val compact = maxWidth < 560.dp || maxHeight < 310.dp
        val topHeight = if (compact) 34.dp else 38.dp
        val zone = minOf(maxWidth * .226f, if (compact) 94.dp else 112.dp, (maxHeight - topHeight - 10.dp).coerceAtLeast(0.dp))
        val inputWidth = minOf(252.dp, maxWidth * .45f, (maxWidth - (zone + 8.dp) * 2f).coerceAtLeast(0.dp))
        Row(Modifier.align(Alignment.TopEnd).widthIn(max = maxWidth * .44f),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            FarmPill(if (hud.vista) "近景" else "全景", "vista", Modifier.height(topHeight),
                if (hud.vista) Blush else Cream, renderer::toggleVista)
            FarmPill(if (hud.firstPerson) "斜 45°" else "第一人称", "camera", Modifier.height(topHeight),
                if (hud.firstPerson) Blush else Cream, renderer::togglePerson)
        }
        Row(Modifier.align(Alignment.TopStart).widthIn(max = maxWidth * .54f),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(topHeight).farmPill()
                .testTag("phone.peachFarm.back")) {
                Icon(Icons.Outlined.ChevronLeft, contentDescription = tr("返回小手机"),
                    tint = Cocoa, modifier = Modifier.size(22.dp))
            }
            val minutes = (hud.hour * 60f).toInt().coerceAtLeast(0) % 1440
            val clock = remember(minutes) {
                "%02d:%02d".format(java.util.Locale.ROOT, minutes / 60, minutes % 60)
            }
            FarmPill("🪙 ${hud.coins} · 第 ${hud.day} 天 · $clock", "clock", Modifier.height(topHeight))
        }
        if (!imeOpen) {
            toast?.let { text ->
                Box(Modifier.align(Alignment.TopCenter).padding(top = topHeight + 5.dp)
                    .widthIn(max = maxWidth * .55f).clip(CircleShape)
                    .background(Cocoa.copy(alpha = .88f)).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(text, color = Color.White, fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
            FarmJoystick(renderer, zone, Modifier.align(Alignment.BottomStart))
            Column(Modifier.align(Alignment.BottomEnd).width(zone),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FarmPill("🌱 ${hud.seedLabel}", "seed", Modifier.fillMaxWidth().height(topHeight), Mint, onSeed)
                hud.actionLabel?.let { action ->
                    Box(Modifier.fillMaxWidth().height(if (compact) 46.dp else 54.dp)
                        .farmPill(Berry).clickable(onClick = onAction).testTag("phone.peachFarm.action")
                        .padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                        Text(action, color = Color.White, fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        // safe 已消费导航栏；imePadding 只补差值，不能给 GL 或整个 HUD 加 IME 高度。
        FarmChat(Modifier.align(Alignment.BottomCenter).imePadding().width(inputWidth), onSend)
    }
}

@Composable
private fun FarmJoystick(renderer: PeachFarmGlRenderer, diameter: Dp, modifier: Modifier) {
    var stick by remember(renderer) { mutableStateOf(Offset.Zero) }
    Box(modifier.size(diameter).clip(CircleShape).background(Cream.copy(alpha = .34f))
        .border(1.5.dp, Cream.copy(alpha = .85f), CircleShape)
        .testTag("phone.peachFarm.joystick")
        .pointerInput(renderer, diameter) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = (minOf(size.width, size.height) * .31f).coerceAtLeast(1f)
            fun steer(position: Offset) {
                val delta = position - center
                val length = hypot(delta.x, delta.y)
                val offset = if (length > radius) delta * (radius / length) else delta
                stick = offset
                renderer.joyX = (offset.x / radius).coerceIn(-1f, 1f)
                renderer.joyY = (offset.y / radius).coerceIn(-1f, 1f)
            }
            followFinger(onDown = ::steer, onUp = {
                stick = Offset.Zero
                renderer.joyX = 0f
                renderer.joyY = 0f
            }) { position, _ -> steer(position) }
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.offset { IntOffset(stick.x.roundToInt(), stick.y.roundToInt()) }
            .size(diameter * .38f).clip(CircleShape).background(Blush).border(2.dp, Cream, CircleShape))
    }
}

@Composable
private fun FarmChat(modifier: Modifier, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    fun send() {
        val message = text.trim()
        if (message.isEmpty()) return
        text = ""
        onSend(message)
    }
    Row(modifier.height(40.dp).farmPill().padding(start = 12.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = text, onValueChange = { text = it.take(500) }, singleLine = true,
            textStyle = TextStyle(color = Cocoa, fontSize = 14.sp), cursorBrush = SolidColor(Berry),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            modifier = Modifier.weight(1f).testTag("phone.peachFarm.input"),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().height(38.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(tr("跟 TA 说话…"), fontSize = 13.sp,
                        color = Cocoa.copy(alpha = .66f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        Box(Modifier.height(34.dp).clip(CircleShape).background(Berry)
            .clickable(enabled = text.isNotBlank(), onClick = ::send).testTag("phone.peachFarm.send")
            .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            Text(tr("发送"), color = Color.White, fontSize = 13.sp, maxLines = 1)
        }
    }
}
