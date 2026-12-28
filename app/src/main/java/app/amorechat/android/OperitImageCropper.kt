/* Native crop interaction adapted from Operit appearance resource flow.
 * AAswordman/Operit a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only. */
package app.amorechat.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

internal data class OperitCropRequest(val reference:String,val ticket:OperitAssetTicket,val square:Boolean)

@Composable
internal fun OperitImageCropper(request:OperitCropRequest,onUse:(String)->Unit,onClose:()->Unit) {
    val context=LocalContext.current
    val original=remember(request.reference) {
        OperitAssets.file(context,request.reference)?.let { BitmapFactory.decodeFile(it.path) }
    }
    var left by remember(request) { mutableFloatStateOf(0f) }
    var top by remember(request) { mutableFloatStateOf(0f) }
    var right by remember(request) { mutableFloatStateOf(1f) }
    var bottom by remember(request) { mutableFloatStateOf(1f) }
    var zoom by remember(request) { mutableFloatStateOf(1f) }
    var error by remember { mutableStateOf("") }
    val cropped=remember(original,left,top,right,bottom,zoom) {
        original?.let { bitmap ->
            val w=bitmap.width;val h=bitmap.height
            val cw=if(request.square)(minOf(w,h)/zoom).roundToInt().coerceAtLeast(1) else ((right-left)*w).roundToInt().coerceIn(1,w)
            val ch=if(request.square)cw else ((bottom-top)*h).roundToInt().coerceIn(1,h)
            val x=if(request.square)((w-cw)*left).roundToInt() else (w*left).roundToInt()
            val y=if(request.square)((h-ch)*top).roundToInt() else (h*top).roundToInt()
            Bitmap.createBitmap(bitmap,x.coerceIn(0,w-cw),y.coerceIn(0,h-ch),cw,ch)
        }
    }
    DisposableEffect(cropped) { onDispose { if(cropped!==original)cropped?.recycle() } }
    DisposableEffect(original) { onDispose { original?.recycle() } }
    AlertDialog(onDismissRequest=onClose,title={Text(if(request.square)"裁剪头像 · 1:1" else "裁剪背景")},
        text={Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(cropped!=null)Image(cropped.asImageBitmap(),null,Modifier.fillMaxWidth().heightIn(max=210.dp))
            Text("裁剪结果另存为新资源，原来的图片不会被覆盖。",style=MaterialTheme.typography.bodySmall)
            if(request.square) {
                OperitSlider("横向位置",left,0f..1f){left=it}
                OperitSlider("纵向位置",top,0f..1f){top=it}
                OperitSlider("缩放",zoom,1f..4f){zoom=it}
            } else {
                OperitSlider("左边界",left,0f..(right-.05f).coerceAtLeast(.01f)){left=it}
                OperitSlider("右边界",right,(left+.05f).coerceAtMost(.99f)..1f){right=it}
                OperitSlider("上边界",top,0f..(bottom-.05f).coerceAtLeast(.01f)){top=it}
                OperitSlider("下边界",bottom,(top+.05f).coerceAtMost(.99f)..1f){bottom=it}
            }
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }},confirmButton={TextButton(enabled=cropped!=null,onClick={
            val dir=File(context.filesDir,"operit-assets").apply { mkdirs() }
            val target=File(dir,"${UUID.randomUUID()}.png")
            val temp=File(dir,target.name+".tmp")
            try {
                temp.outputStream().use { check(requireNotNull(cropped).compress(Bitmap.CompressFormat.PNG,100,it)) }
                check(temp.renameTo(target));onUse("operitasset://${target.name}")
            } catch(_:Exception) { temp.delete();target.delete();error="裁剪结果保存失败，原图未改变。" }
        }){Text("使用裁剪结果")}},dismissButton={TextButton(onClick=onClose){Text("取消")}})
}
