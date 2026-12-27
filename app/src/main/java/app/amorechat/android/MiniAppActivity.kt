package app.amorechat.android

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewAssetLoader

/**
 * Dedicated full-screen Activity for a generated mini-app ("小手机").
 *
 * The previous platform Dialog shared the chat Activity's edge-to-edge window
 * and Compose hierarchy, which on some OEM WebViews made the CSS viewport
 * equal to the raw physical screen size (1290x2796 instead of ~412x915 CSS px).
 * A real Activity with edge-to-edge enabled gives the WebView a normal window
 * and display-density metrics, matching iOS WKWebView and OpenMinis WebAppActivity.
 */
internal class MiniAppActivity : ComponentActivity() {
    private val vm: AmoreViewModel by viewModels()
    private var launch: MiniAppLaunch? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        launch = MiniAppLaunchFactory.fromIntent(intent)
        if (launch == null) {
            finish()
            return
        }
        val initialPreferences = vm.state.value.preferences
        setContent {
            val active = launch
            if (active == null) {
                finish()
            } else {
                val preferences by remember {
                    vm.state.map { it.preferences }.distinctUntilChanged()
                }.collectAsStateWithLifecycle(initialValue = initialPreferences)
                AmoreTheme(preferences) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        MiniAppWeb(
                            draft = active.draft,
                            appId = active.id,
                            vm = vm,
                            onClose = { finish() },
                            modifier = Modifier.fillMaxSize(),
                        )
                        IconButton(
                            onClick = { finish() },
                            modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding()
                                .padding(top = 4.dp, start = 8.dp).size(28.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.86f))
                                .border(0.6.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), CircleShape),
                        ) {
                            Icon(
                                Icons.Outlined.ChevronLeft,
                                contentDescription = tr("返回聊天页面"),
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_APP_ID = "amore_mini_app_id"
        private const val EXTRA_NAME = "amore_mini_app_name"
        private const val EXTRA_ICON = "amore_mini_app_icon"
        private const val EXTRA_HTML = "amore_mini_app_html"
        private const val EXTRA_MANIFEST = "amore_mini_app_manifest"
        private const val EXTRA_SEED = "amore_mini_app_seed"

        fun open(context: Context, launch: MiniAppLaunch) {
            val intent = Intent(context, MiniAppActivity::class.java).apply {
                putExtra(EXTRA_APP_ID, launch.id)
                putExtra(EXTRA_NAME, launch.draft.name)
                putExtra(EXTRA_ICON, launch.draft.iconSymbol)
                putExtra(EXTRA_HTML, launch.draft.html)
                putExtra(EXTRA_MANIFEST, launch.draft.manifestText)
                putExtra(EXTRA_SEED, launch.draft.seedStateText)
            }
            context.startActivity(intent)
        }
    }
}

internal object MiniAppLaunchFactory {
    fun fromIntent(intent: Intent): MiniAppLaunch? {
        val id = intent.getStringExtra("amore_mini_app_id") ?: return null
        val html = intent.getStringExtra("amore_mini_app_html") ?: return null
        return MiniAppLaunch(
            id = id,
            draft = MiniAppDraft(
                name = intent.getStringExtra("amore_mini_app_name").orEmpty().ifBlank { "小手机" },
                iconSymbol = intent.getStringExtra("amore_mini_app_icon"),
                html = html,
                manifestText = intent.getStringExtra("amore_mini_app_manifest"),
                seedStateText = intent.getStringExtra("amore_mini_app_seed"),
            ),
        )
    }
}
