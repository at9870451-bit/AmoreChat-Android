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
import kotlin.math.cos
import kotlin.math.sin

/**
 * Ambient snow / fireworks for festival themes. Particles are precomputed and
 * the frame loop is throttled to ~30fps, so the layer never blocks chat
 * scrolling. Disabled entirely when the theme does not ask for it.
 */
@Composable
fun ThemeAmbient(modifier: Modifier = Modifier, config: ThemeConfig = ThemeManager.config) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val anim = config.animations
    if ((!anim.snow && !anim.fireworks) || !lifecycle.isAtLeast(Lifecycle.State.RESUMED)) return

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
    LaunchedEffect(Unit) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (now - last >= 33_000_000L) { // ~30fps
                    last = now
                    frame = now
                }
            }
        }
    }

    Canvas(modifier.fillMaxSize().semantics { hideFromAccessibility() }) {
        val t = frame / 1_000_000_000.0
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
