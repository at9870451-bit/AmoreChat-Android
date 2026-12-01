package app.amorechat.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Public configuration only. No tracking SDK or implicit external-image requests. */
@Composable
internal fun AdBanner(config:PublicConfig) {
    if(!config.adEnabled)return
    val context=LocalContext.current
    var show by remember { mutableStateOf(false) }
    Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(config.adTitle.ifBlank { "AmoreChat" },style=MaterialTheme.typography.titleSmall)
            Row {
                if(config.adLink.isNotBlank())TextButton(onClick={openHttps(context,config.adLink)}){Text(tr("打开"))}
                if(allowsPublicHelpImage(config.adImageUrl))TextButton(onClick={show=true}){Text(tr("图片预览"))}
            }
        }
    }
    if(show)PublicHelpImageDialog(config.adImageUrl){show=false}
}
