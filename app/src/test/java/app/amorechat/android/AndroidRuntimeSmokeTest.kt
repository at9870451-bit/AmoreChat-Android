package app.amorechat.android

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Host Android runtime, no emulator/device. Only localhost/synthetic data; production traffic blocked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
class AndroidRuntimeSmokeTest {
    @Test fun keystoreFreeLocalArchiveRecoversPartialAndKeepsDraftAttachmentPaths()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val repo=LocalArchiveRepository(context)
        val media=File(context.noBackupFilesDir,"amore-local/media").apply{mkdirs()}
        val file=File(media,"00000000-0000-4000-8000-000000000001.txt").apply{writeText("synthetic")}
        val attachment=Attachment(name="fixture.txt",mime="text/plain",localPath=file.path,text="synthetic")
        val archive=Archive(sessions=listOf(ChatSession(id="fixture",draft="draft",draftAttachments=listOf(attachment),messages=listOf(ChatMessage(role="assistant",content="partial",status="streaming")))),selectedSessionId="fixture")
        repo.save(archive)
        val restored=repo.load()
        assertEquals("partial",restored.sessions.single().messages.single().content)
        assertEquals("failed",restored.sessions.single().messages.single().status)
        assertEquals(file.canonicalPath,restored.sessions.single().draftAttachments.single().localPath)
        assertTrue(file.exists())
        assertFalse(archive.sessions.single().messages.single().status=="failed")
    }
    @Test fun kotlinLocalizationAndMarkdownRenderOnAndroidRuntimeWithoutNetwork() {
        val controller=Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity=controller.get()
        try {
            activity.setContent { AmoreTheme(Preferences()) { MarkdownUi("# Synthetic\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n```kotlin\nval x = 1\n```\n\n\\(x^2\\)") } }
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val root=activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            assertTrue(root.childCount>0)
            Localization.applyLanguage("en")
            assertEquals("Settings",tr("设置"))
            Localization.applyLanguage("zh-Hant")
            assertEquals("設定",tr("设置"))
        }finally { Localization.applyLanguage("system");controller.pause().stop().destroy() }
    }
    @Test fun nativeGuestChatRootRendersWithoutLoginGateOrProductionNetwork() {
        val app=RuntimeEnvironment.getApplication()
        val model=ModelProfile(id="runtime",name="Synthetic runtime",baseUrl="https://example.invalid/v1",model="synthetic")
        val initial=Archive(sessions=listOf(ChatSession(id="runtime",messages=listOf(ChatMessage(role="user",content="synthetic question"),ChatMessage(role="assistant",content="synthetic answer")))),models=listOf(model),selectedSessionId="runtime",preferences=Preferences(selectedModelId="runtime"))
        val repository=object:ArchiveRepository {
            override suspend fun load()=initial
            override suspend fun save(archive:Archive)=Unit
            override suspend fun prepareImport(bytes:ByteArray,name:String,existing:List<ChatSession>)=ImportPreview(emptyList())
            override suspend fun export(archive:Archive)=byteArrayOf()
            override suspend fun attachment(uri:android.net.Uri)=error("not used")
            override suspend fun avatar(uri:android.net.Uri)=""
        }
        val secrets=object:SecretStore {
            override fun loadSession():AuthSession?=null
            override fun saveSession(value:AuthSession?)=Unit
            override fun modelKey(id:String):String?=null
            override fun saveModelKey(id:String,key:String?)=Unit
            override fun clearCdnCookies()=Unit
        }
        val api=object:AmoreApi {
            override suspend fun publicConfig()=PublicConfig()
            override suspend fun login(username:String,password:String):AuthSession=error("not called")
            override suspend fun register(username:String,password:String,inviteCode:String):AuthSession=error("not called")
            override suspend fun me(token:String):Account=error("not called")
            override suspend fun refresh(refreshToken:String):AuthSession=error("not called")
            override suspend fun logout(token:String)=Unit
            override suspend fun serverModels(token:String)=emptyList<ModelProfile>()
            override suspend fun ledger(token:String)=LedgerPage(0,emptyList())
            override suspend fun help()=HelpPage()
            override suspend fun feedback(token:String,content:String,contact:String,requestId:String)=""
            override suspend fun discover(baseUrl:String,apiKey:String)=emptyList<String>()
        }
        val engine=object:ChatEngine {
            override suspend fun stream(request:ChatRequest,credential:String,onEvent:suspend(ChatEvent)->Unit)=error("not called")
            override fun cancel()=Unit
        }
        val vm=AmoreViewModel(app,repository,secrets,api,engine)
        val store=ViewModelStore().apply{put("runtime",vm)}
        val controller=Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            controller.get().setContent { AmoreApp(vm) }
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val root=controller.get().findViewById<android.view.ViewGroup>(android.R.id.content)
            assertTrue(root.childCount>0)
            assertNull(vm.state.value.account)
            assertEquals("runtime",vm.state.value.currentSessionId)
        }finally { controller.pause().stop().destroy();store.clear() }
    }
    @Test fun releaseManifestHasNoBackupAndNoExportedSecretProvider() {
        val app=RuntimeEnvironment.getApplication()
        val info=app.packageManager.getApplicationInfo(app.packageName,0)
        assertEquals(0,info.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP)
        val component=android.content.ComponentName(app.packageName,"app.amorechat.android.MainActivity")
        assertTrue(app.packageManager.getActivityInfo(component,0).exported)
        val provider=app.packageManager.resolveContentProvider(app.packageName+".files",0)
        assertNotNull(provider);assertFalse(provider!!.exported);assertTrue(provider.grantUriPermissions)
    }
}
