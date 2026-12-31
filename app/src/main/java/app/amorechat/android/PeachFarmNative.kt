package app.amorechat.android

import android.opengl.GLSurfaceView
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * 蜜桃农场 Kotlin 宿主桥（fix37，C++ + Kotlin）：游戏逻辑/渲染/几何/
 * 动画/碰撞寻路/粒子/昼夜/存档序列化/AI 角色状态机/气泡投影排队
 * 全在共享 C++17 核心（app/src/main/cpp/peachfarm，iOS 后续共用），
 * Kotlin 只留必须的宿主部分：GLSurfaceView 容器、触摸转发、HUD/气泡
 * Compose 原生渲染，以及 App 内部服务调用（内部线路切换/当前人设与
 * 记忆/模型管线/TTS/账号，见 PeachFarmController 走 vm.personaReply
 * 与 vm.speakRemoteText，游戏层不写模型请求、不写死接口或密钥）。
 *
 * 线程约定：所有 native 调用只在 GL 线程串行执行，AI/UI 动作经
 * commands 队列投递；HUD 快照在 GL 线程生成交 Compose 渲染。
 */
internal object PeachFarmNative {
    init { System.loadLibrary("peachfarm") }

    external fun nativeCreate(seed: Long): Long
    external fun nativeDestroy(handle: Long)
    external fun nativeLoadSave(handle: Long, json: String?)
    external fun nativeSaveJson(handle: Long): String
    external fun nativeTaStateJson(handle: Long): String
    // 唯一无句柄、可脱离 GL 线程调用的纯函数。
    external fun nativeShortSpeech(input: String): String
    external fun nativeGlFramesDrawn(handle: Long): Int
    external fun nativeGlLastError(handle: Long): String
    external fun nativeIsVista(handle: Long): Boolean
    external fun nativeSaveDirty(handle: Long): Boolean
    external fun nativeClearSaveDirty(handle: Long)
    external fun nativeInteract(handle: Long)
    external fun nativeCycleSeed(handle: Long)
    external fun nativeTaSay(handle: Long, text: String)
    external fun nativeTaMoveTo(handle: Long, x: Double, z: Double)
    external fun nativeTaAction(handle: Long, action: String)
    external fun nativeSetTaSpeaking(handle: Long, speaking: Boolean)
    external fun nativeSurfaceCreated(handle: Long, taColorArgb: Int)
    external fun nativeSurfaceChanged(handle: Long, width: Int, height: Int)
    external fun nativeDrawFrame(
        handle: Long, dt: Float, joyX: Float, joyY: Float,
        camYaw: Float, camPitch: Float, firstPerson: Boolean,
    ): Boolean
    /** out[10]: coins, day, hour, toastSeq, bubbleX, bubbleY, bubbleVisible, nearTa, qualityScale, qualityChanged */
    external fun nativeHudFloats(handle: Long, out: FloatArray)
    /** which: 0 动作标签 1 种子 2 toast 3 气泡 */
    external fun nativeHudText(handle: Long, which: Int): String
}

/** HUD 快照：GL 线程生成、主线程 Compose 渲染，字段全是不可变值。 */
internal data class FarmHud(
    val coins: Int, val day: Int, val hour: Float,
    val actionLabel: String?, val seedLabel: String,
    val toast: String?, val toastSeq: Int,
    val bubble: String, val bubbleX: Float, val bubbleY: Float, val bubbleVisible: Boolean,
    val nearTa: Boolean, val firstPerson: Boolean, val vista: Boolean = !firstPerson,
)

/** C++ HUD 数值+文本解码成 FarmHud（纯函数，可单测）。 */
internal fun farmHudFromNative(
    floats: FloatArray,
    actionLabel: String, seedLabel: String, toast: String, bubble: String,
    firstPerson: Boolean, vista: Boolean = !firstPerson,
): FarmHud = FarmHud(
    coins = floats[0].toInt(), day = floats[1].toInt(), hour = floats[2],
    actionLabel = actionLabel.takeIf { it.isNotBlank() },
    seedLabel = seedLabel,
    toast = toast.takeIf { it.isNotBlank() }, toastSeq = floats[3].toInt(),
    bubble = bubble, bubbleX = floats[4], bubbleY = floats[5],
    bubbleVisible = floats[6] > 0.5f,
    nearTa = floats[7] > 0.5f, firstPerson = firstPerson, vista = vista,
)

/**
 * GLSurfaceView 宿主渲染器：只做触摸状态转发、命令队列排空、帧时计算
 * 与 HUD/存档快照回传，真正的逻辑推进与 OpenGL ES 3.0 渲染在 C++。
 */
internal class PeachFarmGlRenderer(
    private val handle: Long,
    private val taColorArgb: Int,
    private val commands: ConcurrentLinkedQueue<() -> Unit>,
    private val onHud: (FarmHud) -> Unit,
    private val onNearTa: () -> Unit,
    private val onRateHint: (Float) -> Unit,
    private val onSaveSnapshot: (String) -> Unit,
) : GLSurfaceView.Renderer {

    @Volatile var joyX = 0f
    @Volatile var joyY = 0f
    @Volatile private var camYaw = 0f
    @Volatile private var camPitch = 0f
    @Volatile private var firstPerson = false

    // 手指增量已经换算为 dp。以正前方为零；右转为正、抬头为正。
    fun turn(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite()) return
        camYaw = (camYaw + dx * .0042f) % (2f * kotlin.math.PI.toFloat())
        camPitch = limitPitch(camPitch - dy * .0038f)
    }

    private fun limitPitch(value: Float): Float = if (firstPerson)
        value.coerceIn(-1.1f, 1.1f) else value.coerceIn(-.42f, .42f)

    fun togglePerson() {
        firstPerson = !firstPerson
        camPitch = limitPitch(camPitch)
    }

    fun toggleVista() {
        firstPerson = false
        camPitch = limitPitch(camPitch)
        commands.add { PeachFarmNative.nativeTaAction(handle, "vista") }
    }

    /** 只能在 GLSurfaceView.onPause() 等待 GL 线程停稳后调用。 */
    fun snapshotWhilePaused() {
        joyX = 0f
        joyY = 0f
        lastNs = 0L
        val json = PeachFarmNative.nativeSaveJson(handle)
        if (json.isNotBlank() && json != lastSaveJson) {
            lastSaveJson = json
            onSaveSnapshot(json)
        }
    }

    /** 供 AI 决策读取的 TA 状态快照（GL 线程定期刷新）。 */
    @Volatile var taStateJson: JSONObject = JSONObject()
    @Volatile var nearTa: Boolean = false
    /** 最近一次存档快照（离开页面兜底落盘）。 */
    @Volatile var lastSaveJson: String? = null

    private var lastNs = 0L
    private var frameCount = 0
    private val hudFloats = FloatArray(10)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        PeachFarmNative.nativeSurfaceCreated(handle, taColorArgb)
        lastNs = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        PeachFarmNative.nativeSurfaceChanged(handle, width, height)
        onRateHint(120f)
        rate = 120f
        lastNs = 0L
    }

    // 只给系统提示目标帧率；不再根据 qualityScale 缩小 Surface。
    private var rate = 120f
    private var sampleStart = 0L
    private var sampleFrames = 0
    private var renderNs = 0L

    private fun sampleRate(start: Long) {
        renderNs += System.nanoTime() - start
        sampleFrames++
        val elapsed = start - sampleStart
        if (elapsed < (if (rate == 120f) 2_000_000_000L else 5_000_000_000L)) return
        val costMs = renderNs / (sampleFrames * 1_000_000.0)
        val fps = sampleFrames * 1_000_000_000.0 / elapsed
        val next = when {
            rate == 120f && (costMs > 10.5 || fps < 54) -> 60f
            rate == 60f && costMs < 6.5 && fps >= 57 -> 120f
            else -> rate
        }
        if (next != rate) {
            rate = next
            onRateHint(next)
        }
        sampleStart = start
        sampleFrames = 0
        renderNs = 0L
    }

    override fun onDrawFrame(gl: GL10?) {
        val nowNs = System.nanoTime()
        if (lastNs == 0L) {
            sampleStart = nowNs
            sampleFrames = 0
            renderNs = 0L
        }
        val dt = if (lastNs == 0L) 0.016f
            else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastNs = nowNs

        while (true) {
            val cmd = commands.poll() ?: break
            cmd()
        }

        val person = firstPerson
        val enteredNear = PeachFarmNative.nativeDrawFrame(
            handle, dt, joyX, joyY, camYaw, camPitch, person)
        if (enteredNear) onNearTa()
        sampleRate(nowNs)

        PeachFarmNative.nativeHudFloats(handle, hudFloats)
        nearTa = hudFloats[7] > 0.5f
        onHud(farmHudFromNative(
            floats = hudFloats,
            actionLabel = PeachFarmNative.nativeHudText(handle, 0),
            seedLabel = PeachFarmNative.nativeHudText(handle, 1),
            toast = PeachFarmNative.nativeHudText(handle, 2),
            bubble = PeachFarmNative.nativeHudText(handle, 3),
            firstPerson = person,
            vista = PeachFarmNative.nativeIsVista(handle),
        ))

        // 存档快照在 GL 线程生成（序列化在 C++），宿主只负责落盘。
        if (PeachFarmNative.nativeSaveDirty(handle)) {
            val snapshot = PeachFarmNative.nativeSaveJson(handle)
            PeachFarmNative.nativeClearSaveDirty(handle)
            lastSaveJson = snapshot
            onSaveSnapshot(snapshot)
        }
        if (++frameCount % 30 == 0) {
            taStateJson = runCatching {
                JSONObject(PeachFarmNative.nativeTaStateJson(handle))
            }.getOrDefault(JSONObject())
        }
    }
}
