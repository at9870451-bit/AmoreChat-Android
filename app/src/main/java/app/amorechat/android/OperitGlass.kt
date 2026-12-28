/* Operit LiquidGlass / WaterGlass visual adaptation (same API33 fallback policy),
 * a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only.
 * Modified AmoreChat 2026-12-12: native Compose layer + RuntimeShader refraction. */
package app.amorechat.android

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

internal class OperitBackdrop(val layer:GraphicsLayer) { var origin by mutableStateOf(Offset.Zero) }
internal val LocalOperitBackdrop=compositionLocalOf<OperitBackdrop?>{null}
@Composable internal fun rememberOperitBackdrop():OperitBackdrop {
    val layer=rememberGraphicsLayer();return remember(layer){OperitBackdrop(layer)}
}
internal fun Modifier.operitCapture(backdrop:OperitBackdrop)=onGloballyPositioned { backdrop.origin=it.positionInRoot() }.drawWithContent {
    backdrop.layer.record { this@drawWithContent.drawContent() };drawLayer(backdrop.layer)
}
@Composable
internal fun OperitGlassLayer(mode:String,modifier:Modifier,radius:Float) {
    val backdrop=LocalOperitBackdrop.current
    var position by remember { mutableStateOf(Offset.Zero) }
    val effect=remember(mode) {
        if(Build.VERSION.SDK_INT>=33)runCatching { GlassApi33.effect(mode) }.getOrNull() else null
    }
    val shape=RoundedCornerShape(radius.dp)
    if(backdrop!=null)Canvas(modifier.onGloballyPositioned { position=it.positionInRoot() }.graphicsLayer {
        renderEffect=effect;clip=true;this.shape=shape
    }) {
        val delta=backdrop.origin-position
        with(drawContext.canvas) { save();translate(delta.x,delta.y);drawLayer(backdrop.layer);restore() }
    }
    Canvas(modifier.border(.7.dp,Color.White.copy(alpha=.3f),shape)) {
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha=.14f),Color.White.copy(alpha=.03f))))
    }
}
@android.annotation.TargetApi(33)
private object GlassApi33 {
    fun effect(mode:String):RenderEffect {
        val water=mode=="water"
        val source="""
            uniform shader image;
            half4 main(float2 p) {
                float2 bend = float2(sin(p.y / 55.0), cos(p.x / 70.0)) * ${if(water)"5.5" else "2.0"};
                half4 c = image.eval(p + bend);
                return half4(c.rgb * 1.04, c.a);
            }
        """
        val shader=android.graphics.RuntimeShader(source)
        val refraction=android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"image")
        val blur=android.graphics.RenderEffect.createBlurEffect(if(water)8f else 14f,if(water)8f else 14f,android.graphics.Shader.TileMode.CLAMP)
        return android.graphics.RenderEffect.createChainEffect(refraction,blur).asComposeRenderEffect()
    }
}

internal fun operitGlassMode(o:OperitValues,side:String?):String? {
    if(!o.enabled)return null
    val prefix=when(side) {
        "user","ai" -> "bubble_${side}_bubble_"
        "cursor" -> "cursor_user_bubble_"
        "input" -> if(o.b("chat_input_transparent"))"chat_input_" else return null
        "drawer" -> "navigation_drawer_"
        "drawer_button" -> "navigation_drawer_button_"
        else -> return null
    }
    return when { o.b(prefix+"water_glass") -> "water";o.b(prefix+"liquid_glass") -> "liquid";else -> null }
}
