package app.amorechat.android

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/** Only fixed generated fixtures can be requested. Never reads user files or credentials. */
class AppearanceFixtureProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri:Uri):String = when(uri.lastPathSegment) {
        "fixture.ttf" -> "font/ttf";"appearance.mp4" -> "video/mp4";else -> "image/png"
    }
    private fun fixture(uri:Uri):File {
        val name=uri.lastPathSegment
        require(name in setOf("checker.png","bubble.9.png","fixture.ttf","appearance.mp4"))
        val ctx=requireNotNull(context)
        val out=File(ctx.cacheDir,requireNotNull(name))
        if(out.isFile && out.length()>0)return out
        when(name) {
            "fixture.ttf" -> {
                val source=listOf("/system/fonts/Roboto-Regular.ttf","/system/fonts/RobotoStatic-Regular.ttf","/system/fonts/NotoSans-Regular.ttf")
                    .map(::File).firstOrNull { it.isFile }
                    ?: File("/system/fonts").listFiles()!!.first { it.extension=="ttf" }
                source.copyTo(out,overwrite=true)
            }
            "appearance.mp4" -> ctx.assets.open(name).use { input -> out.outputStream().use { input.copyTo(it) } }
            else -> {
                val nine=name.endsWith(".9.png")
                val b=Bitmap.createBitmap(if(nine)34 else 120,if(nine)34 else 80,Bitmap.Config.ARGB_8888)
                val c=Canvas(b);val paint=Paint()
                for(y in 0 until b.height)for(x in 0 until b.width) {
                    paint.color=if((x/8+y/8)%2==0)Color.rgb(24,191,162) else Color.rgb(186,35,84)
                    c.drawPoint(x.toFloat(),y.toFloat(),paint)
                }
                if(nine) {
                    for(x in 0 until 34) { b.setPixel(x,0,Color.TRANSPARENT);b.setPixel(x,33,Color.TRANSPARENT) }
                    for(y in 0 until 34) { b.setPixel(0,y,Color.TRANSPARENT);b.setPixel(33,y,Color.TRANSPARENT) }
                    for(n in 12..21) { b.setPixel(n,0,Color.BLACK);b.setPixel(0,n,Color.BLACK) }
                }
                out.outputStream().use { check(b.compress(Bitmap.CompressFormat.PNG,100,it)) };b.recycle()
            }
        }
        return out
    }
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor {
        val file=fixture(uri)
        val names=projection ?: arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(names).apply { addRow(names.map { if(it==OpenableColumns.DISPLAY_NAME)file.name else file.length() }.toTypedArray()) }
    }
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        require(mode=="r");return ParcelFileDescriptor.open(fixture(uri),ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri? = error("Read-only fixture")
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int = error("Read-only fixture")
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int = error("Read-only fixture")
}
