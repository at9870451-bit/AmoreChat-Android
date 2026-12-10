package app.amorechat.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun IosSettingsGroup(title: String? = null, rows: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!title.isNullOrBlank()) Text(tr(title), Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth(), content = rows)
        }
    }
}

/** Reference row: 54dp, icon + title, trailing value/chevron, separator begins at 52dp. */
@Composable
internal fun IosSettingsRow(icon: ImageVector, title: String, value: String = "", last: Boolean = false,
    disclosure: String = "›", onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick)
            .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface)
            Text(tr(title), Modifier.weight(1f), fontSize = 17.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (value.isNotEmpty()) Text(value, Modifier.widthIn(max = 150.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (disclosure.isNotEmpty()) Icon(Icons.Outlined.KeyboardArrowRight, null,
                Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!last) HorizontalDivider(Modifier.padding(start = 54.dp, end = 16.dp), thickness = 0.55.dp,
            color = MaterialTheme.colorScheme.outlineVariant)
    }
}
