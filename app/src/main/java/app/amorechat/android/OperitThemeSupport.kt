/* Adapted from Operit theme preview and interface controls, LGPL-3.0-only.
 * AAswordman/Operit a3613c86176c555dce34e0274c997e3ffdc4ad3e; modified 2026-12-12. */
package app.amorechat.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun OperitDraftPreview(draft:ThemeConfig,state:AppState) {
    CompositionLocalProvider(LocalOperitConfig provides draft) {
        AmoreTheme(state.preferences) {
            Column(Modifier.fillMaxWidth()) {
                if(draft.operit.enabled) {
                    OperitMessageIdentity(true,state,draft)
                }
                ThemeChatPreview(draft,"default")
            }
        }
    }
}

@Composable
internal fun OperitStatusBarPaint(config:ThemeConfig) {
    val o=config.operit
    if(o.enabled&&!o.b("status_bar_hidden")&&!o.b("status_bar_transparent")&&o.b("use_custom_status_bar_color")) {
        o.i("custom_status_bar_color")?.let { argb ->
            Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Color(argb)))
        }
    }
}

@Composable
internal fun OperitSourceNotice() {
    val context=LocalContext.current
    var visible by remember { mutableStateOf(false) }
    val text=remember(context) {
        listOf("NOTICE.txt","COPYING.LESSER-3.0.txt","COPYING.GPL-3.0.txt").joinToString("\n\n") { name ->
            context.assets.open("licenses/operit/$name").bufferedReader().use { it.readText() }
        }
    }
    TextButton(onClick={visible=true}) { Text("Operit 开源许可与来源") }
    if(visible)AlertDialog(
        onDismissRequest={visible=false},
        title={Text("Operit · LGPL-3.0-only")},
        text={SelectionContainer {
            Text(text,modifier=Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),
                style=MaterialTheme.typography.bodySmall)
        }},
        confirmButton={TextButton(onClick={visible=false}){Text("完成")}})
}
