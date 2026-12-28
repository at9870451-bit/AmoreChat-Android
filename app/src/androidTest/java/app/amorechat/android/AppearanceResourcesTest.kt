package app.amorechat.android

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppearanceResourcesTest : AppearanceHarness() {
    private fun import(name:String,kind:String) = runBlocking {
        OperitAssets.import(context,Uri.parse("content://app.amorechat.android.test.appearance-fixtures/$name"),kind)
    }
    private fun textures(view:View):List<TextureView> = when(view) {
        is TextureView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { textures(view.getChildAt(it)) }
        else -> emptyList()
    }
    @Test fun imageNinePatchFontAndVideoAreOwnedAndActuallyDecoded() {
        val image=import("checker.png","image")
        val nine=import("bubble.9.png","image")
        val font=import("fixture.ttf","font")
        val video=import("appearance.mp4","video")
        listOf(image,nine,font,video).forEach { assertNotNull(OperitAssets.file(context,it.uri)) }
        assertTrue(nine.ninePatch)
        assertEquals(11f/32f,nine.x0,.001f);assertEquals(21f/32f,nine.x1,.001f)
        val b=BitmapFactory.decodeFile(OperitAssets.file(context,nine.uri)!!.path)
        assertEquals(32,b.width);assertEquals(32,b.height);b.recycle()
        var cfg=ThemeConfig().operitSet("use_custom_font",true).operitSet("font_type","file").operitSet("custom_font_path",font.uri)
        for(side in listOf("user","ai"))cfg=cfg.operitSet("bubble_${side}_use_custom_font",true)
            .operitSet("bubble_${side}_font_type","file").operitSet("bubble_${side}_custom_font_path",font.uri)
        assertNotNull(operitTypeface(context,cfg.operit))
        assertNotNull(operitTypeface(context,cfg.operit,"user"));assertNotNull(operitTypeface(context,cfg.operit,"ai"))
        cfg=cfg.operitSet("use_background_image",true).operitSet("background_image_uri",image.uri)
            .operitSet("background_media_type","image").operitSet("background_image_opacity",1f)
            .operitSet("bubble_user_image_uri",nine.uri)
        apply(cfg);route(Screen.ARTWORK)
        // Asynchronous raster decode must produce the synthetic colors, not just a non-crashing node.
        compose.waitUntil(10_000) {
            val pixels=compose.onNodeWithTag("fixture.image").captureToImage().toPixelMap()
            val p=pixels[pixels.width/2,pixels.height/2]
            (p.green>.4f && p.red<.3f) || (p.red>.4f && p.green<.3f)
        }
        compose.runOnIdle { assertNotNull(family) }
        evidence("owned-image-nine-and-file-font")
        cfg=cfg.operitSet("background_media_type","video").operitSet("background_image_uri",video.uri)
        apply(cfg)
        val retriever=MediaMetadataRetriever()
        try {
            retriever.setDataSource(OperitAssets.file(context,video.uri)!!.path)
            assertEquals("96",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
            assertNotNull(retriever.getFrameAtTime(0))
        } finally { retriever.release() }
        route(Screen.ARTWORK)
        compose.waitUntil(15_000) {
            var decoded=false
            compose.runOnUiThread {
                decoded=textures(compose.activity.window.decorView).any { texture ->
                    val frame=texture.bitmap
                    if(frame==null)false else {
                        val c=frame.getPixel(frame.width/2,frame.height/2);frame.recycle()
                        android.graphics.Color.green(c)>40 || android.graphics.Color.red(c)>40
                    }
                }
            }
            decoded
        }
        evidence("video-texture-decoded")
        apply(cfg.operitSet("video_background_muted",false).operitSet("video_background_loop",false))
        evidence("video-unmuted-no-loop-partial")
        // Uncommitted resources are deleted; saved references survive disposal.
        val disposable=import("checker.png","image")
        OperitAssets.discard(context,setOf(disposable.uri),null)
        assertNull(OperitAssets.file(context,disposable.uri))
        OperitAssets.discard(context,setOf(video.uri),null)
        assertNotNull(OperitAssets.file(context,video.uri))
    }
    @Test fun realCropperCreatesNewBackgroundAndSquareAvatarWithoutReplacingOriginal() {
        val source=import("checker.png","image")
        for(square in listOf(false,true)) {
            compose.runOnIdle {
                cropped=null
                cropRequest=OperitCropRequest(source.uri,OperitThemeSession("",ThemeConfig()).ticket("background_image_uri","image"),square)
            }
            route(Screen.CROP)
            if(!square)compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and hasAnySibling(hasText("左边界",substring=true)))
                .performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.25f) }
            compose.onNodeWithText("使用裁剪结果").performClick()
            compose.waitForIdle()
            assertNotEquals(source.uri,cropped)
            val original=BitmapFactory.decodeFile(OperitAssets.file(context,source.uri)!!.path)
            val result=BitmapFactory.decodeFile(OperitAssets.file(context,requireNotNull(cropped))!!.path)
            assertEquals(120,original.width);assertEquals(80,original.height)
            if(square)assertEquals(result.width,result.height) else assertTrue(result.width<original.width)
            original.recycle();result.recycle()
            evidence(if(square)"square-avatar-crop" else "background-crop")
        }
    }
}
