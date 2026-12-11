/* Operit theme resource import adaptation; a3613c86176c555dce34e0274c997e3ffdc4ad3e.
 * LGPL-3.0-only. AmoreChat 2026-12-12: owned, bounded, atomic assets. */
package app.amorechat.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal object OperitAssets {
    private val valid=Regex("operitasset://[a-f0-9-]{36}\\.(png|mp4|ttf|otf|ttc)")
    fun reference(s: String) = valid.matches(s)
    fun file(context: Context, reference: String): File? {
        if(!OperitAssets.reference(reference))return null
        val dir=File(context.filesDir,"operit-assets").canonicalFile
        return File(dir,reference.removePrefix("operitasset://")).canonicalFile
            .takeIf { it.parentFile==dir && it.isFile && it.length()>0 }
    }
    data class Imported(val uri:String,val ninePatch: Boolean=false,val x0:Float=.35f,val x1:Float=.65f,val y0:Float=.35f,val y1:Float=.65f)
    suspend fun import(context: Context, uri: Uri, kind: String): Imported {
        var completed:Imported?=null
        try { return withContext(Dispatchers.IO) {
        var name=""
        context.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
            if(it.moveToFirst())name=it.getString(0).orEmpty()
        }
        val ext=if(kind=="font") name.substringAfterLast('.').lowercase() else if(kind=="video")"mp4" else "png"
        require(ext in setOf("png","mp4","ttf","otf","ttc")) { "字体支持 TTF / OTF / TTC" }
        val dir=File(context.filesDir,"operit-assets").apply { check(mkdirs()||isDirectory) }
        val temp=File.createTempFile("staged-",".tmp",dir)
        val target=File(dir,"${UUID.randomUUID()}.$ext")
        var result=Imported("operitasset://${target.name}")
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input -> temp.outputStream().use { output ->
                val buffer=ByteArray(65536); var count=0L; val limit=if(kind=="video")30L*1024*1024 else 16L*1024*1024
                while(true) { val n=input.read(buffer);if(n<0)break;count+=n;require(count<=limit) { "主题资源超过大小限制" };output.write(buffer,0,n) }
                require(count>0)
            } }
            when(kind) {
                "font" -> Typeface.createFromFile(temp)
                "video" -> MediaMetadataRetriever().let { retriever -> try {
                    retriever.setDataSource(temp.path)
                    require((retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0)>0) { "无效视频" }
                } finally { retriever.release() } }
                else -> {
                    val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true };BitmapFactory.decodeFile(temp.path,bounds)
                    require(bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192)
                    val marked=name.endsWith(".9.png",true)
                    if(marked)require(bounds.outWidth>=3&&bounds.outHeight>=3)
                    var sample=1
                    if(!marked)while(maxOf(bounds.outWidth,bounds.outHeight)/sample>2048)sample*=2
                    val bitmap=requireNotNull(BitmapFactory.decodeFile(temp.path,BitmapFactory.Options().apply { inSampleSize=sample }))
                    var crop:Bitmap?=null
                    try {
                        val nine=name.endsWith(".9.png",true) && bitmap.width>=3 && bitmap.height>=3
                        if(nine) {
                            fun black(c:Int) = (c ushr 24)>=128 && ((c shr 16)and 255)<32 && ((c shr 8)and 255)<32 && (c and 255)<32
                            val xs=(1 until bitmap.width-1).filter { black(bitmap.getPixel(it,0)) }
                            val ys=(1 until bitmap.height-1).filter { black(bitmap.getPixel(0,it)) }
                            fun start(v:List<Int>,n:Int)=if(v.isEmpty()).35f else (v.first()-1f)/(n-2f)
                            fun end(v:List<Int>,n:Int)=if(v.isEmpty()).65f else v.last().toFloat()/(n-2f)
                            result=result.copy(ninePatch=true,x0=start(xs,bitmap.width),x1=end(xs,bitmap.width),y0=start(ys,bitmap.height),y1=end(ys,bitmap.height))
                            crop=Bitmap.createBitmap(bitmap,1,1,bitmap.width-2,bitmap.height-2)
                        }
                        temp.outputStream().use { require((crop?:bitmap).compress(Bitmap.CompressFormat.PNG,100,it)) }
                    } finally { crop?.recycle();bitmap.recycle() }
                }
            }
            check(temp.renameTo(target))
            completed=result;result
        } catch(e:Exception) { target.delete();throw e } finally { temp.delete() }
        } } catch(e:Exception) { completed?.let { file(context,it.uri)?.delete() };throw e }
    }
    fun discard(context: Context, staged: Set<String>, kept: ThemeConfig?) {
        val protected=ThemeManager.savedThemeDocuments()+listOfNotNull(kept)
        operitUnreferenced(staged,protected).forEach { file(context,it)?.delete() }
    }
}
