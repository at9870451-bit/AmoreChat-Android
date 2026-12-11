/* Operit ThemeSettings controls / ColorPickerDialog adaptation,
 * a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only. AmoreChat 2026-12-12. */
package app.amorechat.android

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun OperitToggle(label:String,checked:Boolean,enabled:Boolean=true,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(enabled=enabled){change(!checked)},verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f));Switch(checked,onCheckedChange=change,enabled=enabled)
    }
}
@Composable
internal fun OperitChoices(label:String,current:String,options:List<Pair<String,String>>,change:(String)->Unit) {
    Column { Text(label,style=MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            options.forEach { (key,name) -> FilterChip(selected=current==key,onClick={change(key)},label={Text(name)}) }
        }
    }
}
@Composable
internal fun OperitSlider(label:String,value:Float,range:ClosedFloatingPointRange<Float>,change:(Float)->Unit) {
    Column { Text("$label · ${"%.2f".format(value)}",style=MaterialTheme.typography.labelLarge)
        Slider(value.coerceIn(range),onValueChange=change,valueRange=range) }
}
@Composable
internal fun OperitColor(label:String,value:Int?,change:(Int)->Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable{open=true},verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f));Box(Modifier.size(28.dp).background(Color(value?:0xFF3363D6.toInt())));Spacer(Modifier.width(8.dp))
        Text(value?.let { "#%08X".format(it) } ?: "自动")
    }
    if(open)OperitColorDialog(value?:0xFF3363D6.toInt(),{change(it);open=false},{open=false})
}
@Composable
private fun OperitColorDialog(initial:Int,save:(Int)->Unit,close:()->Unit) {
    val context=LocalContext.current
    val prefs=remember { context.getSharedPreferences("standalone.theme",0) }
    var raw by remember { mutableStateOf("#%08X".format(initial)) }
    var hsv by remember { mutableStateOf(FloatArray(3).also { android.graphics.Color.colorToHSV(initial,it) }) }
    var alpha by remember { mutableFloatStateOf((initial ushr 24)/255f) }
    var mode by remember { mutableStateOf("HEX") }
    val color=android.graphics.Color.HSVToColor((alpha*255).roundToInt(),hsv)
    fun update(h:FloatArray=hsv,a:Float=alpha) { hsv=h;alpha=a;raw="#%08X".format(android.graphics.Color.HSVToColor((a*255).roundToInt(),h)) }
    fun parse():Int?=runCatching {
        when(mode) {
            "RGB" -> raw.split(',').map { it.trim().toInt().coerceIn(0,255) }.let { require(it.size in 3..4);android.graphics.Color.argb(it.getOrElse(3){255},it[0],it[1],it[2]) }
            "HSV" -> raw.split(',').map { it.trim().toFloat() }.let { require(it.size==3);android.graphics.Color.HSVToColor(it.toFloatArray()) }
            else -> { val x=raw.removePrefix("#");android.graphics.Color.parseColor("#"+if(x.length==3)x.map { "$it$it" }.joinToString("") else x) }
        }
    }.getOrNull()
    AlertDialog(onDismissRequest=close,title={Text("选择颜色 · ARGB")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        val drag=Modifier.fillMaxWidth().height(150.dp)
            .pointerInput(hsv[0]) { detectDragGestures { c,_ -> val pos=c.position;c.consume();update(floatArrayOf(hsv[0],(pos.x/size.width).coerceIn(0f,1f),1f-(pos.y/size.height).coerceIn(0f,1f))) } }
            .pointerInput(hsv[0]) { detectTapGestures { p -> update(floatArrayOf(hsv[0],(p.x/size.width).coerceIn(0f,1f),1f-(p.y/size.height).coerceIn(0f,1f))) } }
        Box(drag.background(Brush.horizontalGradient(listOf(Color.White,Color.hsv(hsv[0],1f,1f))))) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black))))
        }
        OperitSlider("色相",hsv[0],0f..359.9f){update(floatArrayOf(it,hsv[1],hsv[2]))}
        OperitSlider("Alpha",alpha,0f..1f){update(a=it)}
        Box(Modifier.fillMaxWidth().height(30.dp).background(Color(parse()?:color)))
        OperitChoices("手动输入",mode,listOf("HEX" to "HEX","RGB" to "R,G,B,A","HSV" to "H,S,V")) { selected ->
            mode=selected;raw=when(selected){"RGB"->"${(color shr 16)and 255},${(color shr 8)and 255},${color and 255},${color ushr 24}";"HSV"->hsv.joinToString(",");else->"#%08X".format(color)}
        }
        OutlinedTextField(raw,{raw=it},label={Text(mode)},singleLine=true)
        val recent=prefs.getString("operit.recentColors","").orEmpty().split(',').mapNotNull { it.toLongOrNull()?.toInt() }.take(14)
        Row(Modifier.horizontalScroll(rememberScrollState())) { recent.forEach { c ->
            Box(Modifier.padding(3.dp).size(30.dp).background(Color(c)).clickable{mode="HEX";raw="#%08X".format(c)})
        } }
    }},confirmButton={TextButton(enabled=parse()!=null,onClick={parse()?.let { c ->
        val list=(listOf(c.toLong())+prefs.getString("operit.recentColors","").orEmpty().split(',').mapNotNull{it.toLongOrNull()}).distinct().take(14)
        prefs.edit().putString("operit.recentColors",list.joinToString(",")).apply();save(c)
    }}) {Text("确认")}},dismissButton={TextButton(onClick=close){Text("取消")}})
}
