/* Operit Theme.kt media/font adaptation, a3613c86176c555dce34e0274c997e3ffdc4ad3e.
 * LGPL-3.0-only. Modified for AmoreChat 2026-12-12; Android MediaPlayer consumer. */
package app.amorechat.android

import android.graphics.Typeface
import android.media.MediaPlayer
import android.view.TextureView
import android.view.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
internal fun OperitVideo(reference: String, muted: Boolean, loop: Boolean, modifier: Modifier) {
    val context=LocalContext.current;val owner=LocalLifecycleOwner.current
    val file=remember(reference) { OperitAssets.file(context,reference) } ?: return
    var player by remember(reference) { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember(reference) { mutableStateOf(false) }
    key(reference) {
        AndroidView(modifier=modifier,factory={ ctx -> TextureView(ctx).apply {
            surfaceTextureListener=object: TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture:android.graphics.SurfaceTexture,w:Int,h:Int) {
                    val surface=Surface(texture)
                    val media=MediaPlayer();player=media
                    try {
                        media.setSurface(surface);media.setDataSource(file.path)
                        media.setOnPreparedListener { p ->
                            prepared=true;p.isLooping=loop;p.setVolume(if(muted)0f else 1f,if(muted)0f else 1f)
                            fun crop() {
                                val vw=p.videoWidth.toFloat();val vh=p.videoHeight.toFloat()
                                if(vw>0&&vh>0&&width>0&&height>0) {
                                    val factor=maxOf(width/vw,height/vh)
                                    setTransform(android.graphics.Matrix().apply { setScale(vw*factor/width,vh*factor/height,width/2f,height/2f) })
                                }
                            }
                            crop(); if(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))p.start()
                        }
                        media.setOnErrorListener { _,_,_ -> prepared=false;true };media.prepareAsync()
                    } catch(_:Exception) { prepared=false;media.release();player=null } finally { surface.release() }
                }
                override fun onSurfaceTextureSizeChanged(t:android.graphics.SurfaceTexture,w:Int,h:Int) {
                    val p=player ?: return;val vw=p.videoWidth.toFloat();val vh=p.videoHeight.toFloat()
                    if(vw>0&&vh>0) { val factor=maxOf(w/vw,h/vh);setTransform(android.graphics.Matrix().apply { setScale(vw*factor/w,vh*factor/h,w/2f,h/2f) }) }
                }
                override fun onSurfaceTextureDestroyed(t:android.graphics.SurfaceTexture):Boolean { player?.release();player=null;prepared=false;return true }
                override fun onSurfaceTextureUpdated(t:android.graphics.SurfaceTexture) {}
            }
        } })
    }
    LaunchedEffect(muted,loop,prepared) { if(prepared)runCatching { player?.isLooping=loop;player?.setVolume(if(muted)0f else 1f,if(muted)0f else 1f) } }
    DisposableEffect(owner,reference) {
        val observer=LifecycleEventObserver { _,event -> if(prepared)runCatching {
            if(event==Lifecycle.Event.ON_RESUME)player?.start() else if(event==Lifecycle.Event.ON_PAUSE)player?.pause()
        } }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer);player?.release();player=null;prepared=false }
    }
}

internal fun operitTypeface(context: android.content.Context, values: OperitValues, side: String? = null): Typeface? {
    val prefix=if(side==null)"" else "bubble_${side}_"
    if(!values.enabled || !values.b(prefix+"use_custom_font"))return null
    val type=values.s(prefix+"font_type")
    return runCatching {
        if(type=="file") Typeface.createFromFile(requireNotNull(OperitAssets.file(context,values.s(prefix+"custom_font_path"))))
        else Typeface.create(values.s(prefix+"system_font_name").takeUnless { it=="default" },Typeface.NORMAL)
    }.getOrNull()
}
