package app.amorechat.android
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AmoreApplication : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        // A missing optional renderer or unreadable theme must never kill the first frame.
        runCatching { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(this) }
        runCatching { ThemeManager.bind(this) }
        AppHolder.application = this
        CoroutineScope(Dispatchers.IO + SupervisorJob())
            .launch { runCatching { BackendRoutes.shared.refreshEndpoints() } }
    }
}
