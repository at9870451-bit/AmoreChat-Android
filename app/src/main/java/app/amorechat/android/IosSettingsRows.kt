package app.amorechat.android

import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun IosSettingsGroup(title: String? = null, rows: @Composable ColumnScope.() -> Unit) {
    val style = amoreStyle()
    val themed = style != null
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!title.isNullOrBlank()) Row(
            Modifier.padding(start = if (themed) 16.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (themed) Icon(Icons.Filled.Favorite, null, Modifier.size(13.dp),
                tint = style?.let { if (it.dark) it.accentText else it.primary } ?: MaterialTheme.colorScheme.primary)
            Text(tr(title),
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = if (themed) 16.sp else 14.sp,
                    fontWeight = if (themed) FontWeight.SemiBold else FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (themed) {
            // 虚线圆角卡：主题卡底 + 主题虚线边。
            Box(Modifier.fillMaxWidth()
                .then(Modifier.amoreThemedCard(style!!))
                .clip(RoundedCornerShape(28.dp))) {
                Column(Modifier.fillMaxWidth(), content = rows)
            }
        } else {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth(), content = rows)
            }
        }
    }
}

/** Reference row: 54dp, icon + title, trailing value/chevron, separator begins at 52dp.
 *  Pink theme: 44dp alternating icon circle, dashed separator from 76dp. */
@Composable
internal fun IosSettingsRow(icon: ImageVector, title: String, value: String = "", last: Boolean = false,
    disclosure: String = "›", index: Int = 0, pinkLabel: String? = null, onClick: () -> Unit) {
    val style = amoreStyle()
    val themed = style != null
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = if (themed) 58.dp else 54.dp).clickable(onClick = onClick)
            .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (themed) 16.dp else 12.dp)) {
            if (style != null && pinkLabel != null) AmoreThemedIconCircleText(style, pinkLabel, index)
            else if (style != null) AmoreThemedIconCircle(style, icon, index)
            else Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface)
            Text(tr(title), Modifier.weight(1f), fontSize = 17.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            if (value.isNotEmpty()) Text(value, Modifier.widthIn(max = 150.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (disclosure.isNotEmpty()) Icon(Icons.Outlined.KeyboardArrowRight, null,
                Modifier.size(21.dp),
                tint = style?.let { if (it.dark) it.accentText else it.primary }
                    ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!last) {
            if (style != null) AmoreThemedDashedLine(style, Modifier.fillMaxWidth().padding(start = 76.dp, end = 16.dp))
            else HorizontalDivider(Modifier.padding(start = 54.dp, end = 16.dp), thickness = 0.55.dp,
                color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}
