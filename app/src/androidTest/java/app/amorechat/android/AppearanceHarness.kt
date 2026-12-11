package app.amorechat.android

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TestName
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** The activity comes from ui-test-manifest in debug, never MainActivity/network stores. */
abstract class AppearanceHarness {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val testName = TestName()
    protected val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    protected lateinit var vm: AmoreViewModel
    private val store = ViewModelStore()
    private val unexpected = AtomicInteger()
    protected enum class Screen { COMPOSER, STUDIO, APP, PANEL, CROP, ARTWORK, TRANSCRIPT }
    protected var screen by mutableStateOf(Screen.COMPOSER)
    protected var generation by mutableIntStateOf(0)
    protected var panelTab by mutableIntStateOf(0)
    protected var panelDraft by mutableStateOf(ThemeConfig())
    protected var cropRequest by mutableStateOf<OperitCropRequest?>(null)
    protected var cropped: String? = null
    protected var closed = 0
    protected var sampleState: AppState? by mutableStateOf(null)
    protected var primary: Int = 0
    protected var background: Int = 0
    protected var foreground: Int = 0
    protected var fontScale: Float = 0f
    protected var family: Any? = null
    protected val evidenceDir get() = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }

    @Before fun offlineHost() {
        compose.runOnUiThread {
            context.getSharedPreferences("standalone.theme", 0).edit().clear().commit()
            ThemeManager.bind(context)
            ThemeManager.selectTarget("")
            check(ThemeManager.applyTarget("", ThemeConfig()))
            val persona = PersonaProfile(id="emulator-persona", name="模拟器人设")
            val model = ModelProfile(id="fixture-model", name="Fixture model", baseUrl="https://example.invalid/v1", model="fixture")
            val archive = Archive(sessions=listOf(ChatSession(id="fixture-chat", draft="Appearance fixture")),
                models=listOf(model), selectedSessionId="fixture-chat", preferences=Preferences(appearance="light",
                    language="zh-Hans", selectedModelId=model.id, contextJson=ContextLibrary(personas=listOf(persona)).encode()))
            val repo = object : ArchiveRepository {
                private var value = archive
                override suspend fun load() = value
                override suspend fun save(archive: Archive) { value=archive }
                override suspend fun prepareImport(bytes:ByteArray,name:String,existing:List<ChatSession>) = ImportPreview(emptyList())
                override suspend fun export(archive:Archive) = byteArrayOf()
                override suspend fun attachment(uri:Uri):Attachment = forbidden()
                override suspend fun avatar(uri:Uri):String = forbidden()
            }
            val secrets = object : SecretStore {
                override fun loadSession():AuthSession? = null
                override fun saveSession(value:AuthSession?) { if(value!=null) forbidden() }
                override fun modelKey(id:String):String? = null
                override fun saveModelKey(id:String,key:String?) = Unit
                override fun clearCdnCookies() = Unit
            }
            val api = object : AmoreApi {
                override suspend fun publicConfig() = PublicConfig()
                override suspend fun themeGallery() = emptyList<ThemeSummary>()
                override suspend fun login(username:String,password:String):AuthSession = forbidden()
                override suspend fun register(username:String,password:String,inviteCode:String):AuthSession = forbidden()
                override suspend fun me(token:String):Account = forbidden()
                override suspend fun refresh(refreshToken:String):AuthSession = forbidden()
                override suspend fun logout(token:String):Unit = forbidden()
                override suspend fun serverModels(token:String):List<ModelProfile> = forbidden()
                override suspend fun ledger(token:String):LedgerPage = forbidden()
                override suspend fun help():HelpPage = forbidden()
                override suspend fun feedback(token:String,content:String,contact:String,requestId:String):String = forbidden()
                override suspend fun discover(baseUrl:String,apiKey:String):List<String> = forbidden()
            }
            val engine = object : ChatEngine {
                override suspend fun stream(request:ChatRequest,credential:String,onEvent:suspend(ChatEvent)->Unit):Unit = forbidden()
                override fun cancel() = Unit
            }
            vm=AmoreViewModel(compose.activity.application as Application,repo,secrets,api,engine,engine)
            store.put("appearance", vm)
        }
        compose.waitUntil(10_000) { !vm.state.value.loading }
        compose.setContent {
            val state by vm.state.collectAsState()
            key(generation) {
                if(screen==Screen.APP) AmoreApp(vm) else {
                    val config=if(screen==Screen.PANEL)panelDraft else ThemeManager.config
                    CompositionLocalProvider(LocalOperitConfig provides config) {
                        AmoreTheme(state.preferences) {
                            primary=MaterialTheme.colorScheme.primary.toArgb()
                            background=MaterialTheme.colorScheme.background.toArgb()
                            foreground=MaterialTheme.colorScheme.onPrimary.toArgb()
                            fontScale=LocalDensity.current.fontScale
                            family=MaterialTheme.typography.bodyLarge.fontFamily
                            val backdrop=rememberOperitBackdrop()
                            CompositionLocalProvider(LocalOperitBackdrop provides backdrop) {
                                Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
                                    Box(Modifier.fillMaxSize()) {
                                        Box(Modifier.matchParentSize().operitCapture(backdrop)) {
                                            ThemeBackground(config.page("chat"),Modifier.matchParentSize(),Color.White)
                                        }
                                        when(screen) {
                                            Screen.COMPOSER -> Column(Modifier.fillMaxSize()) {
                                                Spacer(Modifier.weight(1f));Composer(vm,state,{})
                                            }
                                            Screen.STUDIO -> ThemeStudioSheet(vm) { closed++ }
                                            Screen.PANEL -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                                                OperitThemePanel(panelTab,panelDraft,{panelDraft=it}) { _,_ -> forbidden() }
                                            }
                                            Screen.CROP -> cropRequest?.let { OperitImageCropper(it,{cropped=it},{closed++}) }
                                            Screen.ARTWORK -> Column(Modifier.fillMaxSize()) {
                                                ThemeImage(config.operit.s("background_image_uri"),Modifier.fillMaxWidth().height(160.dp).testTag("fixture.image"))
                                                OperitVideo(config.operit.s("background_image_uri"),config.operit.b("video_background_muted"),config.operit.b("video_background_loop"),Modifier.fillMaxWidth().height(160.dp))
                                                OperitNineSlice(config.operit.s("bubble_user_image_uri"),nineSliceSpec(config.operit,"user"),Modifier.fillMaxWidth().height(120.dp).testTag("fixture.nine"))
                                            }
                                            Screen.TRANSCRIPT -> Transcript(vm,sampleState ?: state,Modifier.fillMaxSize().testTag("fixture.transcript"))
                                            Screen.APP -> Unit
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun forbidden(): Nothing { unexpected.incrementAndGet(); error("Appearance fixture attempted a non-fixture operation") }
    protected fun apply(config:ThemeConfig) {
        compose.runOnIdle { assertTrue("applyLocal",ThemeManager.applyLocal(config)) }
        compose.waitForIdle()
    }
    protected fun route(next:Screen) { compose.runOnIdle { screen=next;generation++ };compose.waitForIdle() }
    protected fun studio() = route(Screen.STUDIO)
    protected fun tab(tag:String) {
        val node=compose.onNodeWithTag("operit.theme.tab.$tag")
        runCatching { node.assertIsDisplayed() }.onFailure { node.performScrollTo() }
        node.performClick();compose.waitForIdle()
    }
    protected fun clickText(text:String) {
        val node=compose.onNodeWithText(text)
        runCatching { node.assertIsDisplayed() }.onFailure { node.performScrollTo() }
        node.performClick();compose.waitForIdle()
    }
    protected fun save() { compose.onNodeWithTag("operit.theme.save").performScrollTo().performClick();compose.waitForIdle() }
    protected fun evidence(label:String) {
        compose.waitForIdle()
        val name="${testName.methodName}-$label".replace(Regex("[^a-zA-Z0-9_.-]"),"_")
        val bitmap=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        assertNotNull("Emulator screenshot",bitmap)
        File(evidenceDir,"$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        bitmap.recycle()
        val message="ASSERTED ${testName.methodName}: $label"
        Log.i("AppearanceEmulator",message)
        File(evidenceDir,"assertions.log").appendText(message+"\n")
    }
    @After fun retainEvidenceAndClean() {
        try {
            // Includes failed cases. The JUnit result, not the filename, decides pass/fail.
            runCatching { evidence("final-or-failure") }
            runCatching { File(evidenceDir,"${testName.methodName}-semantics.txt").writeText(compose.onRoot(useUnmergedTree=true).printToString()) }
        } finally {
            compose.runOnUiThread { store.clear();ThemeManager.selectTarget("");ThemeManager.applyTarget("",ThemeConfig()) }
        }
        assertEquals("No real authentication/chat/import operation is allowed",0,unexpected.get())
    }
}
