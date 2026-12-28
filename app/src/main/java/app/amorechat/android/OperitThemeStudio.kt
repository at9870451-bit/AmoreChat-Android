/* Operit ThemeSettingsContentEditor / ThemeEditorSession adaptation,
 * a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only. */
package app.amorechat.android

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal val LocalThemeExit = compositionLocalOf<(() -> Boolean)?> { null }

@Composable
fun ThemeStudioSheet(vm: AmoreViewModel, onClose: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val library=remember(state.preferences.contextJson) { ContextLibrary.decode(state.preferences.contextJson) }
    var target by rememberSaveable { mutableStateOf(library.selectedPersonaId) }
    val session=remember(target) { OperitThemeSession(target,ThemeManager.targetConfig(target)) }
    var revision by remember { mutableIntStateOf(0) }
    val draft=remember(session,revision) { session.draft }
    val dirty=session.dirty
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var gallery by rememberSaveable { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var notice by remember { mutableStateOf("") }
    var ticket by remember { mutableStateOf<OperitAssetTicket?>(null) }
    var crop by remember(session) { mutableStateOf<OperitCropRequest?>(null) }
    val latestSession by rememberUpdatedState(session)
    fun cleanup(s:OperitThemeSession,keep:ThemeConfig=s.baseline) {
        OperitAssets.discard(context,s.staged.toSet(),keep);s.staged.clear()
    }
    fun discard() { cleanup(session);session.discard();revision++ }
    fun save():Boolean {
        if(!ThemeManager.applyTarget(session.target,session.draft)) { notice=ThemeManager.lastError.orEmpty();return false }
        session.saved();cleanup(session,session.draft);revision++;notice="已保存";return true
    }
    fun leave(action:()->Unit) { if(session.dirty)pending=action else action() }
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val capture=ticket;ticket=null
        if(uri!=null&&capture!=null)scope.launch {
            val owner=latestSession
            if(!owner.accepts(capture))return@launch
            var imported:OperitAssets.Imported?=null
            try {
                val result=OperitAssets.import(context,uri,capture.kind);imported=result
                if(!latestSession.accepts(capture)) {
                    OperitAssets.discard(context,setOf(result.uri),null);return@launch
                }
                owner.staged.add(result.uri)
                if(capture.kind=="image"&&(capture.key=="background_image_uri"||capture.key.contains("avatar"))) {
                    crop=OperitCropRequest(result.uri,capture,capture.key.contains("avatar"));return@launch
                }
                var next=owner.draft.operitSet(capture.key,result.uri)
                if(capture.key=="background_image_uri")next=next.operitSet("use_background_image",true).operitSet("background_media_type",capture.kind)
                if(capture.kind=="font")next=next.operitSet(capture.key.replace("custom_font_path","font_type"),"file")
                if(result.ninePatch) {
                    val p=capture.key.removeSuffix("uri")
                    next=next.operitSet("bubble_image_render_mode","nine_patch").operitSet(p+"repeat_start",result.x0)
                        .operitSet(p+"repeat_end",result.x1).operitSet(p+"repeat_y_start",result.y0).operitSet(p+"repeat_y_end",result.y1).operitSet(p+"scale",1f)
                }
                owner.edit(next);revision++
            } catch(e:kotlinx.coroutines.CancellationException) {
                imported?.let { OperitAssets.discard(context,setOf(it.uri),owner.baseline) };throw e
            } catch(_:Exception) { notice="资源导入失败：图片/字体限16 MiB，视频限30 MiB。" }
        }
    }
    val exitAction:()->Boolean={ leave(onClose);true }
    DisposableEffect(exitAction) { ThemeExitBridge.handler=exitAction;onDispose { if(ThemeExitBridge.handler===exitAction)ThemeExitBridge.handler=null } }
    DisposableEffect(session) { onDispose { session.close();cleanup(session) } }
    LaunchedEffect(library.selectedPersonaId) {
        val external=library.selectedPersonaId
        if(external!=target)leave { target=external;notice="" }
    }
    fun closeGallery() {
        gallery=false;session.edit(ThemeManager.targetConfig(target));session.saved();revision++
    }
    BackHandler { if(gallery)closeGallery() else leave(onClose) }
    if(gallery) { LegacyThemeGallery(vm, ::closeGallery);return }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp)) {
            Box(Modifier.weight(1f)) {
                TextButton(onClick={choosing=true}) { Text("${library.personas.firstOrNull { it.id==target }?.name ?: "全局本机主题"} ▾") }
                AmoreDropdownMenu(choosing,{choosing=false}) {
                    (listOf("" to "全局本机主题")+library.personas.map { it.id to it.name }).forEach { (id,name) ->
                        DropdownMenuItem(text={Text(name)},onClick={choosing=false;leave {
                            target=id;notice="";vm.updateContextLibrary(library.copy(selectedPersonaId=id));ThemeManager.selectTarget(id)
                        }})
                    }
                }
            }
            TextButton(onClick={leave { gallery=true }}) { Text("云主题 / JSON DIY") }
            TextButton(onClick={leave(onClose)}) { Text("关闭") }
        }
        ScrollableTabRow(selectedTabIndex=tab,edgePadding=8.dp) {
            val tags=listOf("basic","background","chat","input","interface")
            listOf("基础","背景","聊天","输入","界面").forEachIndexed { index,title ->
                Tab(selected=tab==index,onClick={tab=index},text={Text(title)},modifier=Modifier.testTag("operit.theme.tab.${tags[index]}"))
            }
        }
        key(tab) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                OperitThemePanel(tab,draft,{session.edit(it);revision++}) { k,kind ->
                    val key=k.removePrefix("crop:")
                    val capture=session.ticket(key,kind);ticket=capture
                    val current=draft.operit.s(key)
                    if(k.startsWith("crop:")&&OperitAssets.file(context,current)!=null) {
                        crop=OperitCropRequest(current,capture,key.contains("avatar"))
                    } else launcher.launch(arrayOf(when(kind){"image"->"image/*";"video"->"video/*";else->"*/*"}))
                }
                SectionCard("实时预览 · 草稿未保存") { OperitDraftPreview(draft,state) }
                if(notice.isNotBlank())Text(notice,Modifier.testTag("operit.theme.notice"))
                Button(onClick={save()},modifier=Modifier.fillMaxWidth().testTag("operit.theme.save")) { Text(if(dirty)"保存主题 *" else "保存主题") }
                OutlinedButton(onClick={session.reset();revision++},modifier=Modifier.fillMaxWidth().testTag("operit.theme.reset")) { Text("恢复上游默认（保存后应用）") }
                if(dirty)TextButton(onClick={discard()},modifier=Modifier.testTag("operit.theme.discard")) { Text("放弃草稿") }
                Text("媒体、字体仅保存在本机。未保存修改只影响此预览。",style=MaterialTheme.typography.bodySmall)
                OperitSourceNotice()
            }
        }
    }
    crop?.let { request ->
        OperitImageCropper(request,onUse={ reference ->
            val owner=latestSession
            if(owner.accepts(request.ticket)) {
                owner.staged.add(reference)
                var next=owner.draft.operitSet(request.ticket.key,reference)
                if(request.ticket.key=="background_image_uri")next=next.operitSet("use_background_image",true).operitSet("background_media_type","image")
                owner.edit(next);revision++
            } else OperitAssets.discard(context,setOf(reference),null)
            crop=null
        },onClose={crop=null})
    }
    pending?.let { action ->
        AlertDialog(onDismissRequest={pending=null},title={Text("有未保存的主题修改")},text={Text("保存并继续、放弃并继续，或取消离开。")},
            confirmButton={TextButton(onClick={if(save()){pending=null;action()}},modifier=Modifier.testTag("operit.theme.leave.save")){Text("保存并继续")}},
            dismissButton={Row {
                TextButton(onClick={discard();pending=null;action()},modifier=Modifier.testTag("operit.theme.leave.discard")) { Text("放弃并继续") }
                TextButton(onClick={pending=null},modifier=Modifier.testTag("operit.theme.leave.cancel")) { Text("取消") }
            }})
    }
}
internal object ThemeExitBridge { var handler:(()->Boolean)?=null }
