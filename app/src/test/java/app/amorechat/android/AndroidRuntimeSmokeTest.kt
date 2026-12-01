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
