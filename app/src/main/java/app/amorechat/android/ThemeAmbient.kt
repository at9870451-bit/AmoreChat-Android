package app.amorechat.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.layout.size
import kotlin.math.cos
import kotlin.math.sin

/**
 * Ambient snow / fireworks for festival themes. Particles are precomputed and
 * the frame loop is throttled to ~30fps, so the layer never blocks chat
 * scrolling. Disabled entirely when the theme does not ask for it.
 */
@Composable
fun ThemeAmbient(modifier: Modifier = Modifier, config: ThemeConfig = renderTheme(),
                 themedEnabled: Boolean = true) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val anim = config.animations
    val style = AmoreStyles.forConfig(config, LocalAmoreDark.current)
    // AI 自定义主题无 AmoreStyle，靠 amore_ai.particle 点名粒子类型。
    val aiKind = if (style == null) config.aiParticle?.let { particleKindForAi(it) } else null
    val themed = themedEnabled && (style != null || aiKind != null) && !anim.snow && !anim.fireworks
    if ((!anim.snow && !anim.fireworks && !themed) ||
        !lifecycle.isAtLeast(Lifecycle.State.RESUMED)) return

    // Deterministic seeds: no per-frame allocation.
    val snow = remember(anim.snowDensity.toInt()) {
        List(anim.snowDensity.toInt().coerceIn(6, 80)) { i ->
            SnowFlake(
                x = ((sin(i * 12.9898) * 0.5 + 0.5)).toFloat(),
                phase = ((i * 0.137) % 1.0).toFloat(),
                radius = 1.6f + (i % 3) * 1.1f,
            )
        }
    }
    val bursts = remember(anim.fireworkDensity.toInt()) {
        List(anim.fireworkDensity.toInt().coerceIn(3, 20)) { i ->
            Firework(
                x = ((sin(i * 7.31) * 0.5 + 0.5)).toFloat(),
                y = ((cos(i * 3.17) * 0.5 + 0.5)).toFloat() * 0.55f,
                offset = (i * 0.73).toFloat(),
                gold = i % 2 == 0,
            )
        }
    }

    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(themed) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (now - last >= if (themed) 50_000_000L else 33_000_000L) { // themed ~20fps, festival ~30fps
                    last = now
                    frame = now
                }
            }
        }
    }

    Canvas(modifier.fillMaxSize().semantics { hideFromAccessibility() }) {
        val t = frame / 1_000_000_000.0
        if (themed && style != null) drawThemedParticles(style, t)
        else if (themed && aiKind != null) drawAiParticles(config, aiKind, t)
        val snowSpeed = anim.snowSpeed.coerceIn(0.2f, 3f)
        if (anim.snow) {
            snow.forEach { flake ->
                val phase = ((t * 0.04 * snowSpeed + flake.phase) % 1.0).toFloat()
                val y = phase * (size.height + 40f) - 20f
                drawCircle(
                    color = Color.White.copy(alpha = 0.45f + 0.35f * sin(t * 0.6 + flake.phase).toFloat().let { kotlin.math.abs(it) }),
                    radius = flake.radius,
                    center = Offset(flake.x * size.width, y),
                )
            }
        }
        if (anim.fireworks) {
            val cycle = 3.2
            bursts.forEach { b ->
                val phase = (((t * anim.fireworkSpeed + b.offset) % cycle) / cycle).toFloat()
                val alpha = ((1f - phase) * 0.55f).coerceAtLeast(0f)
                if (alpha <= 0.02f) return@forEach
                val color = if (b.gold) Color(0xFFE7B75A) else Color(0xFFC8102E)
                val radius = phase * 90f
                val origin = Offset(b.x * size.width, b.y * size.height)
                drawBurst(origin, radius, color.copy(alpha = alpha))
            }
        }
    }
}

private fun DrawScope.drawBurst(origin: Offset, radius: Float, color: Color) {
    for (spoke in 0 until 8) {
        val angle = spoke * (Math.PI / 4)
        val point = Offset(
            origin.x + (cos(angle) * radius).toFloat(),
            origin.y + (sin(angle) * radius).toFloat(),
        )
        drawCircle(color, radius = 1.6f, center = point)
    }
}

private data class SnowFlake(val x: Float, val phase: Float, val radius: Float)
private data class Firework(val x: Float, val y: Float, val offset: Float, val gold: Boolean)

/** Unused-size guard so a future resize does not scale particles unexpectedly. */
private val ThemeAmbientGuard = Size.Zero

/** 每主题粒子形态：飘落瓣/叶、上升泡/尘、霓虹线、闪烁星。 */
private enum class ParticleKind { PETAL, LEAF, BUBBLE, DUST, LINE, SPARKLE, CLOUD }

private fun particleKind(category: String): ParticleKind = when (category) {
    "amore-pink" -> ParticleKind.CLOUD
    "amore-yujie", "amore-vampire" -> ParticleKind.PETAL
    "amore-guofeng", "amore-senxi", "amore-gongzi" -> ParticleKind.LEAF
    "amore-cyber", "amore-cyberboy", "amore-esports" -> ParticleKind.LINE
    "amore-bazong", "amore-knight" -> ParticleKind.SPARKLE
    "amore-shaonian", "amore-doctor" -> ParticleKind.BUBBLE
    else -> ParticleKind.DUST // 阳光·学长等：暖尘上升
}

private fun particleKindForAi(name: String): ParticleKind? = when (name) {
    "cloud" -> ParticleKind.CLOUD
    "petal" -> ParticleKind.PETAL
    "leaf" -> ParticleKind.LEAF
    "bubble" -> ParticleKind.BUBBLE
    "dust" -> ParticleKind.DUST
    "line" -> ParticleKind.LINE
    "sparkle" -> ParticleKind.SPARKLE
    else -> null
}

/** AI 主题粒子：颜色取主题主色/强调色，形态与内置主题共用绘制逻辑的简化版。 */
private fun DrawScope.drawAiParticles(config: ThemeConfig, kind: ParticleKind, t: Double) {
    val base = parseThemeColor(config.accent) ?: Color(0xFFFF8FBC)
    val rising = kind == ParticleKind.BUBBLE || kind == ParticleKind.DUST ||
        kind == ParticleKind.CLOUD
    for (i in 0 until 18) {
        val seedX = (sin(i * 12.9898) * 0.5 + 0.5).toFloat()
        val phase0 = ((i * 0.137) % 1.0).toFloat()
        val speed = if (kind == ParticleKind.LINE) 0.05 else 0.022 + (i % 3) * 0.006
        var phase = ((t * speed + phase0) % 1.0).toFloat()
        if (rising) phase = 1f - phase
        val x = seedX * size.width + (sin(t * 0.7 + i * 1.7) * 14f).toFloat()
        val y = phase * (size.height + 48f) - 24f
        val color = base.copy(alpha = 0.20f + (i % 3) * 0.07f)
        val r = 3.5f + (i % 4) * 1.6f
        when (kind) {
            ParticleKind.CLOUD -> {
                drawCircle(color, r * 1.7f, Offset(x, y))
                drawCircle(color, r * 1.2f, Offset(x + r * 1.5f, y + r * 0.4f))
            }
            ParticleKind.PETAL, ParticleKind.LEAF -> rotate(
                degrees = (sin(t * 0.9 + i) * 40).toFloat(), pivot = Offset(x, y)) {
                drawOval(color, topLeft = Offset(x - r * 0.55f, y - r),
                    size = Size(r * 1.1f, r * 2f))
            }
            ParticleKind.BUBBLE -> drawCircle(color.copy(alpha = color.alpha * 0.8f),
                r, Offset(x, y), style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f))
            ParticleKind.DUST -> drawCircle(color, r * 0.55f, Offset(x, y))
            ParticleKind.LINE -> drawLine(base.copy(alpha = 0.28f), Offset(x, y),
                Offset(x + 26f, y - 10f), strokeWidth = 2f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
            ParticleKind.SPARKLE -> {
                val a = (0.15f + 0.3f * kotlin.math.abs(sin(t * 1.6 + i * 2.1)).toFloat())
                val c = base.copy(alpha = a)
                drawLine(c, Offset(x - r, y), Offset(x + r, y), 1.6f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(c, Offset(x, y - r), Offset(x, y + r), 1.6f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
    }
}

/**
 * 轻量主题动态背景：单个 Canvas、18 个确定性粒子、~20fps（见上方节流），
 * 只在前台 RESUMED 时组合；颜色取主题 iconCycle/accent，低透明度不抢字。
 */
private fun DrawScope.drawThemedParticles(style: AmoreStyle, t: Double) {
    val kind = particleKind(style.category)
    val rising = kind == ParticleKind.BUBBLE || kind == ParticleKind.DUST ||
        kind == ParticleKind.CLOUD
    for (i in 0 until 18) {
        val seedX = (sin(i * 12.9898) * 0.5 + 0.5).toFloat()
        val phase0 = ((i * 0.137) % 1.0).toFloat()
        val speed = if (kind == ParticleKind.LINE) 0.05 else 0.022 + (i % 3) * 0.006
        var phase = ((t * speed + phase0) % 1.0).toFloat()
        if (rising) phase = 1f - phase
        val sway = sin(t * 0.7 + i * 1.7).toFloat() * 14f
        val x = seedX * size.width + sway
        val y = phase * (size.height + 48f) - 24f
        val color = style.iconBackground(i).copy(alpha = 0.20f + (i % 3) * 0.07f)
        val r = 3.5f + (i % 4) * 1.6f
        when (kind) {
            ParticleKind.CLOUD -> {
                drawCircle(color, r * 1.7f, Offset(x, y))
                drawCircle(color, r * 1.2f, Offset(x + r * 1.5f, y + r * 0.4f))
            }
            ParticleKind.PETAL, ParticleKind.LEAF -> rotate(
                degrees = (sin(t * 0.9 + i) * 40).toFloat(), pivot = Offset(x, y)) {
                drawOval(color, topLeft = Offset(x - r * 0.55f, y - r),
                    size = Size(r * 1.1f, r * 2f))
            }
            ParticleKind.BUBBLE -> drawCircle(color.copy(alpha = color.alpha * 0.8f),
                r, Offset(x, y), style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f))
            ParticleKind.DUST -> drawCircle(color, r * 0.55f, Offset(x, y))
            ParticleKind.LINE -> drawLine(
                style.accentText.copy(alpha = 0.28f), Offset(x, y),
                Offset(x + 26f, y - 10f), strokeWidth = 2f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
            ParticleKind.SPARKLE -> {
                val a = (0.15f + 0.3f * kotlin.math.abs(sin(t * 1.6 + i * 2.1)).toFloat())
                val c = style.accentText.copy(alpha = a)
                drawLine(c, Offset(x - r, y), Offset(x + r, y), 1.6f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(c, Offset(x, y - r), Offset(x, y + r), 1.6f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
    }
}

/**
 * 气泡角/输入栏小挂件：每主题独立形态（云/瓣/血滴/霓虹线/闪电/叶/竹叶/
 * 金闪/盾/十字/泡/太阳），纯绘制不占素材、不拦截触摸，放在角外不挡文字。
 */
@Composable
internal fun AmoreThemeOrnament(style: AmoreStyle, modifier: Modifier = Modifier) {
    Canvas(modifier.size(12.dp).semantics { hideFromAccessibility() }) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension / 2f
        val color = style.primary.copy(alpha = 0.85f)
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.6f)
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        when (style.category) {
            "amore-pink" -> { // 蜜桃云朵：双圆云
                drawCircle(color, r * 0.62f, Offset(c.x - r * 0.3f, c.y + r * 0.15f))
                drawCircle(color, r * 0.45f, Offset(c.x + r * 0.45f, c.y + r * 0.3f))
            }
            "amore-yujie" -> rotate(35f, c) { // 玫瑰瓣
                drawOval(color, topLeft = Offset(c.x - r * 0.45f, c.y - r * 0.9f),
                    size = Size(r * 0.9f, r * 1.8f))
            }
            "amore-vampire" -> { // 血滴
                drawCircle(color, r * 0.55f, Offset(c.x, c.y + r * 0.35f))
                drawLine(color, Offset(c.x, c.y - r), Offset(c.x - r * 0.45f, c.y + r * 0.3f), 1.8f, cap = cap)
                drawLine(color, Offset(c.x, c.y - r), Offset(c.x + r * 0.45f, c.y + r * 0.3f), 1.8f, cap = cap)
            }
            "amore-cyber" -> drawLine(style.accentText, Offset(1f, size.height - 2f),
                Offset(size.width - 1f, 2f), 2.2f, cap = cap) // 霓虹斜线
            "amore-cyberboy" -> { // 双霓虹线
                drawLine(style.accentText, Offset(1f, size.height - 4f),
                    Offset(size.width - 3f, 1f), 1.8f, cap = cap)
                drawLine(color, Offset(3f, size.height - 1f),
                    Offset(size.width - 1f, 4f), 1.8f, cap = cap)
            }
            "amore-esports" -> { // 闪电折线
                drawLine(style.accentText, Offset(c.x + r * 0.4f, c.y - r),
                    Offset(c.x - r * 0.4f, c.y + r * 0.1f), 2f, cap = cap)
                drawLine(style.accentText, Offset(c.x - r * 0.4f, c.y + r * 0.1f),
                    Offset(c.x + r * 0.3f, c.y + r * 0.1f), 2f, cap = cap)
                drawLine(style.accentText, Offset(c.x + r * 0.3f, c.y + r * 0.1f),
                    Offset(c.x - r * 0.3f, c.y + r), 2f, cap = cap)
            }
            "amore-senxi" -> rotate(-35f, c) { // 森系叶
                drawOval(color, topLeft = Offset(c.x - r * 0.45f, c.y - r * 0.9f),
                    size = Size(r * 0.9f, r * 1.8f))
            }
            "amore-guofeng", "amore-gongzi" -> { // 竹叶：竖叶+叶脉
                drawOval(color, topLeft = Offset(c.x - r * 0.4f, c.y - r * 0.95f),
                    size = Size(r * 0.8f, r * 1.9f))
                drawLine(style.accentText, Offset(c.x, c.y - r * 0.8f),
                    Offset(c.x, c.y + r * 0.8f), 1.2f, cap = cap)
            }
            "amore-bazong" -> { // 金闪四芒
                drawLine(color, Offset(c.x - r, c.y), Offset(c.x + r, c.y), 1.8f, cap = cap)
                drawLine(color, Offset(c.x, c.y - r), Offset(c.x, c.y + r), 1.8f, cap = cap)
                drawCircle(color, r * 0.22f, c)
            }
            "amore-knight" -> { // 盾形轮廓
                drawLine(color, Offset(c.x - r * 0.7f, c.y - r * 0.8f),
                    Offset(c.x + r * 0.7f, c.y - r * 0.8f), 1.6f, cap = cap)
                drawLine(color, Offset(c.x - r * 0.7f, c.y - r * 0.8f),
                    Offset(c.x, c.y + r), 1.6f, cap = cap)
                drawLine(color, Offset(c.x + r * 0.7f, c.y - r * 0.8f),
                    Offset(c.x, c.y + r), 1.6f, cap = cap)
            }
            "amore-doctor" -> { // 十字
                drawLine(color, Offset(c.x - r * 0.7f, c.y), Offset(c.x + r * 0.7f, c.y), 2.4f, cap = cap)
                drawLine(color, Offset(c.x, c.y - r * 0.7f), Offset(c.x, c.y + r * 0.7f), 2.4f, cap = cap)
            }
            "amore-yangguang" -> { // 太阳：圆+短芒
                drawCircle(color, r * 0.45f, c)
                for (angle in listOf(0f, 90f, 180f, 270f)) {
                    val rad = Math.toRadians(angle.toDouble())
                    drawLine(color,
                        Offset(c.x + (kotlin.math.cos(rad) * r * 0.65f).toFloat(),
                            c.y + (kotlin.math.sin(rad) * r * 0.65f).toFloat()),
                        Offset(c.x + (kotlin.math.cos(rad) * r).toFloat(),
                            c.y + (kotlin.math.sin(rad) * r).toFloat()), 1.6f, cap = cap)
                }
            }
            else -> drawCircle(color, r * 0.8f, c, style = stroke) // 少年：清风泡
        }
    }
}

@Composable
internal fun FestivalSplash(config: ThemeConfig, modifier: Modifier) {
    val splash = config.animations.splash
    val festival = splash.text("festival") ?: config.themeCategory
    if (splash.enabled() != true || festival !in setOf("christmas", "spring")) return
    val owner = LocalLifecycleOwner.current
    val lifecycle by owner.lifecycle.currentStateAsState()
    var visible by remember(festival, config.themeVersion) { androidx.compose.runtime.mutableStateOf(true) }
    LaunchedEffect(festival, config.themeVersion, lifecycle) {
        if (lifecycle.isAtLeast(Lifecycle.State.RESUMED)) { delay(1900); visible = false }
    }
    if (!visible || !lifecycle.isAtLeast(Lifecycle.State.RESUMED)) return
    Box(modifier.semantics { hideFromAccessibility() }, contentAlignment = Alignment.TopCenter) {
        ThemeImage(splash.imageUrl ?: config.assets.text("splash"), Modifier.matchParentSize().padding(top = 72.dp, bottom = 180.dp), "fit")
        val bg = config.cards.color("bg", MaterialTheme.colorScheme.surface)
        Text(if (festival == "christmas") "🎄  圣诞快乐  ❄" else "🧧  新春大吉  🏮",
            Modifier.padding(top = 68.dp).background(bg.copy(alpha = 0.94f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 7.dp),
            color = config.cards.color("fg", MaterialTheme.colorScheme.onSurface), fontSize = 14.sp)
    }
}
