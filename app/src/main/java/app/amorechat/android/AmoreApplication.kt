package app.amorechat.android
class AmoreApplication : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(this)
    }
}
