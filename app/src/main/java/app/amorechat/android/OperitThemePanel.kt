/* Operit ThemeSettings{Basic,Background,Chat,Input,Interface}Tab adaptation,
 * a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only. AmoreChat 2026-12-12. */
package app.amorechat.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun OperitThemePanel(tab:Int,draft:ThemeConfig,change:(ThemeConfig)->Unit,media:(String,String)->Unit) {
    val o=draft.operit
    fun set(k:String,v:Any?)=change(draft.operitSet(k,v))
    @Composable fun toggle(k:String,label:String,enabled:Boolean=true) = OperitToggle(label,o.b(k),enabled){set(k,it)}
    @Composable fun choices(k:String,label:String,vararg options:String) = OperitChoices(label,o.s(k),options.map { it to operitChoiceLabel(it) }){set(k,it)}
    @Composable fun slider(k:String,label:String,range:ClosedFloatingPointRange<Float>) = OperitSlider(label,o.f(k),range){set(k,it)}
    @Composable fun color(k:String,label:String) = OperitColor(label,o.i(k)){set(k,it)}
    @Composable fun font(prefix:String="") {
        toggle(prefix+"use_custom_font","自定义字体")
        if(o.b(prefix+"use_custom_font")) {
            choices(prefix+"font_type","字体来源","system","file")
            if(o.s(prefix+"font_type")=="system")choices(prefix+"system_font_name","系统字体","default","serif","sans-serif","monospace","cursive")
            else {
                Text(o.s(prefix+"custom_font_path").substringAfterLast('/').ifBlank { "未选择字体" })
                OutlinedButton(onClick={media(prefix+"custom_font_path","font")}) { Text("选择 TTF / OTF / TTC") }
            }
        }
    }
    when(tab) {
        0 -> {
            Text("基础",style=MaterialTheme.typography.titleLarge)
            toggle("use_system_theme","跟随系统")
            if(!o.b("use_system_theme"))choices("theme_mode","外观","light","dark")
            toggle("use_custom_colors","自定义配色")
            if(o.b("use_custom_colors")) {
                color("custom_primary_color","主色");color("custom_secondary_color","辅色")
                choices("on_color_mode","前景文字","auto","light","dark")
            }
            font();if(o.b("use_custom_font"))slider("font_scale","字号倍率",.8f..1.5f)
        }
        1 -> {
            Text("背景",style=MaterialTheme.typography.titleLarge)
            toggle("use_background_image","启用自定义背景")
            if(o.b("use_background_image")) {
                choices("background_media_type","媒体类型","image","video")
                Box(Modifier.fillMaxWidth().height(170.dp)) {
                    if(o.s("background_media_type")=="video") OperitVideo(o.s("background_image_uri"),o.b("video_background_muted"),o.b("video_background_loop"),Modifier.matchParentSize())
                    else ThemeImage(o.s("background_image_uri"),Modifier.matchParentSize())
                }
                OutlinedButton(onClick={media("background_image_uri",o.s("background_media_type"))}) { Text("选择${if(o.s("background_media_type")=="video")"视频" else "图片"}") }
                if(o.s("background_media_type")=="video") {
                    toggle("video_background_muted","静音");toggle("video_background_loop","循环播放")
                } else {
                    if(o.s("background_image_uri").isNotBlank())OutlinedButton(onClick={media("crop:background_image_uri","image")}) { Text("重新裁剪图片") }
                    toggle("use_background_blur","图片模糊")
                    if(o.b("use_background_blur"))slider("background_blur_radius","模糊半径",1f..30f)
                }
                slider("background_image_opacity","不透明度",.1f..1f)
            }
        }
        2 -> {
            Text("聊天",style=MaterialTheme.typography.titleLarge)
            choices("chat_style","聊天风格","cursor","bubble")
            if(o.s("chat_style")=="bubble") {
                toggle("bubble_show_avatar","显示头像");toggle("bubble_wide_layout_enabled","宽布局")
                choices("bubble_image_render_mode","图片绘制","nine_patch","tiled_nine_slice")
                listOf("user" to "用户","ai" to "AI").forEach { (side,label) ->
                    Text("$label 气泡",style=MaterialTheme.typography.titleMedium)
                    toggle(if(side=="user")"bubble_rounded_corners_enabled" else "bubble_ai_rounded_corners_enabled","圆角")
                    color("bubble_${side}_bubble_color","气泡颜色");color("bubble_${side}_text_color","文字颜色")
                    font("bubble_${side}_")
                    toggle("bubble_${side}_bubble_liquid_glass","液态玻璃（Android 13+）")
                    toggle("bubble_${side}_bubble_water_glass","水玻璃（Android 13+）")
                    OperitBubbleImageEditor(side,draft,change,{k->media(k,"image")})
                }
            } else {
                toggle("cursor_user_bubble_follow_theme","用户气泡跟随主题")
                if(!o.b("cursor_user_bubble_follow_theme"))color("cursor_user_bubble_color","用户气泡颜色")
                toggle("cursor_user_bubble_liquid_glass","用户气泡液态玻璃（Android 13+）")
                toggle("cursor_user_bubble_water_glass","用户气泡水玻璃（Android 13+）")
            }
            OperitAvatarEditor(draft,change,{k->media(k,"image")})
            OperitDisplayOptions(draft,change)
        }
        3 -> {
            Text("输入",style=MaterialTheme.typography.titleLarge)
            OperitChoices("布局",o.explicitString("input_style") ?: "original",
                listOf("original" to "原版布局","classic" to "经典","agent" to "智能体")) { set("input_style",it) }
            toggle("chat_input_transparent","透明输入栏")
            OperitToggle("浮动输入栏",o.explicitBoolean("chat_input_floating") ?: true) { set("chat_input_floating",it) }
            if(o.b("chat_input_transparent")) {
                toggle("chat_input_liquid_glass","输入栏液态玻璃（Android 13+）")
                toggle("chat_input_water_glass","输入栏水玻璃（Android 13+）")
            }
            Text("默认保留原版布局，不因修改背景、颜色或字体自动重排。仅主动选择经典或智能体才改变按钮位置。",style=MaterialTheme.typography.bodySmall)
        }
        4 -> OperitInterfacePanel(draft,change)
    }
}

private fun operitChoiceLabel(value:String):String = when(value) {
    "system"->"系统";"file"->"本机文件";"light"->"浅色";"dark"->"深色";"auto"->"自动"
    "default"->"系统默认";"serif"->"衬线";"sans-serif"->"无衬线";"monospace"->"等宽";"cursive"->"手写"
    "image"->"图片";"video"->"视频";"cursor"->"Cursor";"bubble"->"气泡"
    "nine_patch"->"九切拉伸";"tiled_nine_slice"->"平铺九宫格";"classic"->"经典";"agent"->"智能体"
    else->value
}
