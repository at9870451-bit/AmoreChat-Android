package app.amorechat.android
class AmoreApplication : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        // A missing optional renderer or unreadable theme must never kill the first frame.
        runCatching { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(this) }
        runCatching { ThemeManager.bind(this) }
    }
}
