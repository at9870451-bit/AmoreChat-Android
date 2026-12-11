/* Adapted from Operit BubbleImageBackgroundSurface at
 * a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only.
 * Modified AmoreChat 2026-12-12: native Canvas nine-slice drawing. */
package app.amorechat.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

internal data class NineSliceSpec(val left:Float,val top:Float,val right:Float,val bottom:Float,
    val x0:Float,val x1:Float,val y0:Float,val y1:Float,val scale:Float,val tile:Boolean)
internal fun nineSliceSpec(o:OperitValues,side:String):NineSliceSpec {
    val p="bubble_${side}_image_"
    val x0=o.f(p+"repeat_start",.35f).coerceIn(.05f,.9f)
    val x1=o.f(p+"repeat_end",.65f).coerceIn(x0+.01f,.95f)
    val y0=o.f(p+"repeat_y_start",x0).coerceIn(.05f,.9f)
    val y1=o.f(p+"repeat_y_end",x1).coerceIn(y0+.01f,.95f)
    return NineSliceSpec(o.f(p+"crop_left").coerceIn(0f,.45f),o.f(p+"crop_top").coerceIn(0f,.45f),
        o.f(p+"crop_right").coerceIn(0f,.45f),o.f(p+"crop_bottom").coerceIn(0f,.45f),
        x0,x1,y0,y1,o.f(p+"scale",1f).coerceIn(.2f,3f),o.s("bubble_image_render_mode")=="tiled_nine_slice")
}
@Composable
internal fun OperitNineSlice(reference:String,spec:NineSliceSpec,modifier:Modifier) {
    val context=LocalContext.current
    val bitmap by produceState<Bitmap?>(null,reference) {
        value=withContext(Dispatchers.IO) { runCatching {
            val file=OperitAssets.file(context,reference) ?: ThemeManager.localImage(reference)
            file?.let { BitmapFactory.decodeFile(it.path) }
        }.getOrNull() }
    }
    val paint=remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    Canvas(modifier) {
        val b=bitmap ?: return@Canvas
        val l=(b.width*spec.left).toInt();val t=(b.height*spec.top).toInt()
        val w=(b.width*(1-spec.left-spec.right)).toInt().coerceAtLeast(1)
        val h=(b.height*(1-spec.top-spec.bottom)).toInt().coerceAtLeast(1)
        val sx=intArrayOf(l,l+(w*spec.x0).toInt(),l+(w*spec.x1).toInt(),min(b.width,l+w))
        val sy=intArrayOf(t,t+(h*spec.y0).toInt(),t+(h*spec.y1).toInt(),min(b.height,t+h))
        val factor=spec.scale*density
        val capX=min(1f,size.width/((sx[1]-sx[0]+sx[3]-sx[2])*factor).coerceAtLeast(1f))
        val capY=min(1f,size.height/((sy[1]-sy[0]+sy[3]-sy[2])*factor).coerceAtLeast(1f))
        val dx=floatArrayOf(0f,(sx[1]-sx[0])*factor*capX,size.width-(sx[3]-sx[2])*factor*capX,size.width)
        val dy=floatArrayOf(0f,(sy[1]-sy[0])*factor*capY,size.height-(sy[3]-sy[2])*factor*capY,size.height)
        drawIntoCanvas { canvas ->
            for(y in 0..2)for(x in 0..2) {
                val sw=sx[x+1]-sx[x];val sh=sy[y+1]-sy[y]
                if(sw<=0||sh<=0||dx[x+1]<=dx[x]||dy[y+1]<=dy[y])continue
                val c=canvas.nativeCanvas;c.save();c.clipRect(dx[x],dy[y],dx[x+1],dy[y+1])
                val tw=if(spec.tile&&x==1)(sw*factor).coerceAtLeast(1f) else dx[x+1]-dx[x]
                val th=if(spec.tile&&y==1)(sh*factor).coerceAtLeast(1f) else dy[y+1]-dy[y]
                var yy=dy[y];var tiles=0
                while(yy<dy[y+1]&&tiles<16384) { var xx=dx[x]
                    while(xx<dx[x+1]&&tiles++<16384) {
                        c.drawBitmap(b,Rect(sx[x],sy[y],sx[x+1],sy[y+1]),RectF(xx,yy,xx+tw,yy+th),paint);xx+=tw
                    };yy+=th
                };c.restore()
            }
        }
    }
}
