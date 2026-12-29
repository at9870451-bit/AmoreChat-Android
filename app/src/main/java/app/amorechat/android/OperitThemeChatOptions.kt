/* Operit ThemeSettingsCoreSections / FontAvatarSections adaptation,
 * a3613c86176c555dce34e0274c997e3ffdc4ad3e. LGPL-3.0-only. AmoreChat 2026-12-12. */
package app.amorechat.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun OperitBubbleImageEditor(side:String,draft:ThemeConfig,change:(ThemeConfig)->Unit,pick:(String)->Unit) {
    val o=draft.operit;val p="bubble_${side}_image_"
    fun set(k:String,v:Any)=change(draft.operitSet(k,v))
    OperitToggle("图片气泡",o.b("bubble_${side}_use_image")){set("bubble_${side}_use_image",it)}
    if(!o.b("bubble_${side}_use_image"))return
    OutlinedButton(onClick={pick(p+"uri")}) { Text("选择图片 / .9.png") }
    Box(Modifier.fillMaxWidth().height(120.dp)) { ThemeImage(o.s(p+"uri"),Modifier.matchParentSize()) }
    listOf("left" to "裁切左侧","top" to "裁切顶部","right" to "裁切右侧","bottom" to "裁切底部").forEach { (k,label) ->
        OperitSlider(label,o.f(p+"crop_"+k),0f.. .45f){set(p+"crop_"+k,it)}
    }
    OperitSlider("X重复起点",o.f(p+"repeat_start"),.05f.. .9f) {
        change(draft.operitSet(p+"repeat_start",it).operitSet(p+"repeat_end",maxOf(it+.01f,o.f(p+"repeat_end"))))
    }
    OperitSlider("X重复终点",o.f(p+"repeat_end"),maxOf(.06f,o.f(p+"repeat_start")+.01f).. .95f){set(p+"repeat_end",it)}
    OperitSlider("Y重复起点",o.f(p+"repeat_y_start"),.05f.. .9f) {
        change(draft.operitSet(p+"repeat_y_start",it).operitSet(p+"repeat_y_end",maxOf(it+.01f,o.f(p+"repeat_y_end"))))
    }
    OperitSlider("Y重复终点",o.f(p+"repeat_y_end"),maxOf(.06f,o.f(p+"repeat_y_start")+.01f).. .95f){set(p+"repeat_y_end",it)}
    OperitSlider("图片缩放",o.f(p+"scale"),.2f..3f){set(p+"scale",it)}
    val padding=if(side=="user")"bubble_content_padding_" else "bubble_ai_content_padding_"
    OperitSlider("内容左边距",o.f(padding+"left"),0f..32f){set(padding+"left",it)}
    OperitSlider("内容右边距",o.f(padding+"right"),0f..32f){set(padding+"right",it)}
}
@Composable
internal fun OperitAvatarEditor(draft:ThemeConfig,change:(ThemeConfig)->Unit,pick:(String)->Unit) {
    val o=draft.operit
    Text("头像与名称",style=MaterialTheme.typography.titleMedium)
    listOf("user" to "用户","ai" to "AI").forEach { (side,label) ->
        Row { TextButton(onClick={pick("custom_${side}_avatar_uri")}) { Text("选择$label 头像") }
            TextButton(onClick={change(draft.operitSet("custom_${side}_avatar_uri",null))}) { Text("重置") } }
    }
    OperitChoices("头像形状",o.s("avatar_shape"),listOf("circle" to "圆形","square" to "方形")){change(draft.operitSet("avatar_shape",it))}
    if(o.s("avatar_shape")=="square")OperitSlider("方形圆角",o.f("avatar_corner_radius"),0f..16f){change(draft.operitSet("avatar_corner_radius",it))}
    OutlinedTextField(o.s("custom_chat_title"),{change(draft.operitSet("custom_chat_title",it))},label={Text("聊天标题")},singleLine=true)
}
internal val operitDisplayOptions=listOf("show_thinking_process" to "思考过程","show_web_sources" to "网页来源",
    "show_model_provider" to "模型提供商",
    "show_model_name" to "模型名","show_role_name" to "角色名","show_user_name" to "用户名",
    "show_message_token_stats" to "消息 token 估算","show_message_token_speed" to "本次 token 估算速度",
    "show_message_timing_stats" to "本次消息耗时","show_message_timestamp" to "时间戳","show_status_tags" to "状态标签",
    "show_input_processing_status" to "输入处理状态","show_chat_floating_dots_animation" to "聊天浮点动画")
@Composable
internal fun OperitDisplayOptions(draft:ThemeConfig,change:(ThemeConfig)->Unit) {
    Text("显示选项",style=MaterialTheme.typography.titleMedium)
    operitDisplayOptions.forEach { (k,label) -> OperitToggle(label,draft.operit.b(k)){change(draft.operitSet(k,it))} }
}
@Composable
internal fun OperitInterfacePanel(draft:ThemeConfig,change:(ThemeConfig)->Unit) {
    val o=draft.operit
    @Composable fun toggle(k:String,label:String,enabled:Boolean=true)=OperitToggle(label,o.b(k),enabled){change(draft.operitSet(k,it))}
    @Composable fun color(k:String,label:String)=OperitColor(label,o.i(k)){change(draft.operitSet(k,it))}
    Text("界面",style=MaterialTheme.typography.titleLarge)
    toggle("status_bar_hidden","隐藏状态栏")
    toggle("status_bar_transparent","状态栏透明",!o.b("status_bar_hidden"))
    if(!o.b("status_bar_hidden")&&!o.b("status_bar_transparent")) {
        toggle("use_custom_status_bar_color","自定义状态栏颜色")
        if(o.b("use_custom_status_bar_color"))color("custom_status_bar_color","状态栏颜色")
    }
    toggle("toolbar_transparent","工具栏透明")
    if(!o.b("toolbar_transparent")) {
        toggle("use_custom_app_bar_color","自定义工具栏颜色")
        if(o.b("use_custom_app_bar_color"))color("custom_app_bar_color","工具栏颜色")
    }
    toggle("navigation_drawer_water_glass","侧栏水玻璃（Android 13+）")
    toggle("navigation_drawer_button_liquid_glass","侧栏按钮液态玻璃（Android 13+）")
    toggle("use_custom_navigation_drawer_background_color","自定义侧栏背景")
    if(o.b("use_custom_navigation_drawer_background_color"))color("custom_navigation_drawer_background_color","侧栏背景颜色")
    toggle("use_custom_navigation_drawer_accent_color","自定义侧栏强调色")
    if(o.b("use_custom_navigation_drawer_accent_color"))color("custom_navigation_drawer_accent_color","侧栏强调色")
    toggle("chat_header_transparent","聊天头部透明")
    if(o.b("chat_header_transparent"))toggle("chat_header_overlay_mode","聊天内容覆盖到头部下方")
    toggle("force_app_bar_content_color_enabled","指定顶部文字 / 图标色")
    if(o.b("force_app_bar_content_color_enabled"))OperitChoices("前景",o.s("app_bar_content_color_mode"),listOf("light" to "浅色","dark" to "深色")){change(draft.operitSet("app_bar_content_color_mode",it))}
    color("chat_header_history_icon_color","历史图标颜色")
}
