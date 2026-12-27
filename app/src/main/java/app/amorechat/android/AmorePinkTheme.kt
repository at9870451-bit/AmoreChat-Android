package app.amorechat.android

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 粉色 Q 版主题「蜜桃云朵 · 粉蓝梦境」（对照 iOS AmorePinkTheme.swift）。
 * 颜色主体走 assets/theme-presets/amore-pink.json 的主题机制；这里只负责
 * JSON 表达不了的波点背景、虚线边框、图标圆与贴纸。仅当当前主题
 * category == "amore-pink" 时各页面套用，切走主题后原样返回。
 */
object AmorePink {
    const val CATEGORY = "amore-pink"
    const val PRESET_ID = -3L

    val text = Color(0xFF5B2333)
    val muted = Color(0xFFA06A7A)
    val primary = Color(0xFFFF5C9A)
    val accentText = Color(0xFFE83E7E)
    val sheetBackground = Color(0xFFFFF3F8)
    val card = Color(0xFFFFF9FB)
    val dash = Color(0xFFFF9EC4)
    val iconPink = Color(0xFFFFB3CD)
    val iconPurple = Color(0xFFC4B5FD)
    val iconBlue = Color(0xFF93C5FD)
    val iconCycle = listOf(iconPink, iconPurple, iconBlue)

    fun isActive(config: ThemeConfig): Boolean = config.themeCategory == CATEGORY

    /** Applied theme (not a studio draft preview). */
    val isActive: Boolean get() = isActive(ThemeManager.config)
}

/** Rendered theme, including a studio draft preview of the pink preset. */
@Composable
internal fun amorePinkActive(): Boolean = AmorePink.isActive(renderTheme())

/**
 * 粉色为主、右下小面积蓝的渐变 + 白色波点（间距 42dp、直径 5/8dp、透明 0.55）。
 * 渐变画刷与波点 Path 在 drawWithCache 里按尺寸构建一次并缓存，滚动/重组时
 * 只重放绘制，不逐帧重算波点位置。
 */
@Composable
internal fun AmorePinkBackground(modifier: Modifier = Modifier) {
    Box(modifier.semantics { hideFromAccessibility() }.drawWithCache {
        val gradient = Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color(0xFFFFDCE9),
                0.58f to Color(0xFFFCE7F3),
                0.84f to Color(0xFFF8E9F6),
                1f to Color(0xFFE3F0FF),
            ),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
        val cornerGlow = Brush.radialGradient(
            colors = listOf(Color(0xFFDCEEFF).copy(alpha = 0.55f), Color.Transparent),
            center = Offset(size.width, size.height),
            radius = maxOf(size.width, size.height) * 0.75f,
        )
        val spacing = 42.dp.toPx()
        val dots = Path()
        var row = 0
        var y = spacing / 2f
        while (y < size.height + spacing) {
            var x = if (row % 2 == 0) spacing / 2f else spacing
            var col = 0
            while (x < size.width + spacing) {
                val diameter = (if ((row + col) % 3 == 0) 8.dp else 5.dp).toPx()
                dots.addOval(Rect(Offset(x - diameter / 2f, y - diameter / 2f), Size(diameter, diameter)))
                x += spacing
                col++
            }
            y += spacing
            row++
        }
        val dotColor = Color.White.copy(alpha = 0.55f)
        onDrawBehind {
            drawRect(gradient)
            drawRect(cornerGlow)
            drawPath(dots, dotColor)
        }
    })
}

/** 粉虚线边框：1.5dp、dash 7/5。Path 与 PathEffect 按尺寸缓存。 */
internal fun Modifier.amorePinkDashed(radius: Dp = 28.dp): Modifier = drawWithCache {
    val stroke = 1.5.dp.toPx()
    val inset = stroke / 2f
    val path = Path().apply {
        addRoundRect(
            RoundRect(
                rect = Rect(inset, inset, size.width - inset, size.height - inset),
                cornerRadius = CornerRadius(radius.toPx()),
            ),
        )
    }
    val effect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
    onDrawWithContent {
        drawContent()
        drawPath(path, AmorePink.dash, style = Stroke(width = stroke, pathEffect = effect))
    }
}

/** 虚线卡片：#FFF9FB 透明 0.96、圆角 28、1.5dp 粉虚线、粉阴影。 */
internal fun Modifier.amorePinkCard(radius: Dp = 28.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return shadow(6.dp, shape, clip = false,
            ambientColor = AmorePink.dash.copy(alpha = 0.25f),
            spotColor = AmorePink.dash.copy(alpha = 0.25f))
        .background(AmorePink.card.copy(alpha = 0.96f), shape)
        .amorePinkDashed(radius)
}

/** 设置行分隔粉虚线（与 iOS AmorePinkDashedLine 一致：1.5dp、dash 7/5）。 */
@Composable
internal fun AmorePinkDashedLine(modifier: Modifier = Modifier) {
    Box(modifier.height(1.5.dp).drawWithCache {
        val effect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
        val y = size.height / 2f
        onDrawBehind {
            drawLine(AmorePink.dash.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y),
                strokeWidth = size.height, pathEffect = effect)
        }
    })
}

/** 设置页图标圆：直径 44dp，粉/紫/蓝交替底色，白图标。 */
@Composable
internal fun AmorePinkIconCircle(icon: ImageVector, index: Int) {
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(AmorePink.iconCycle[kotlin.math.abs(index) % AmorePink.iconCycle.size])
            .semantics { hideFromAccessibility() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = Color.White)
    }
}

/** 设置页文字图标圆（对照 iOS 字体大小行「格式」字）：44dp 粉底白字。 */
@Composable
internal fun AmorePinkIconCircleText(label: String, index: Int) {
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(AmorePink.iconCycle[kotlin.math.abs(index) % AmorePink.iconCycle.size])
            .semantics { hideFromAccessibility() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 15.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}

/** Sticker aspect ratios (w/h) so the placeholder box never shifts layout. */
private val stickerAspect = mapOf(
    R.drawable.amore_bow_big to 636f / 540f,
    R.drawable.amore_bow_blue to 246f / 216f,
    R.drawable.amore_bow_input to 657f / 498f,
    R.drawable.amore_bow_pink to 342f / 258f,
    R.drawable.amore_butterfly_pink to 315f / 276f,
    R.drawable.amore_cat_face to 444f / 414f,
    R.drawable.amore_cat_input to 444f / 414f,
    R.drawable.amore_cat_left to 345f / 435f,
    R.drawable.amore_cloud_pink to 387f / 288f,
    R.drawable.amore_girl_cloud to 1920f / 1260f,
    R.drawable.amore_girl_settings to 1008f / 795f,
    R.drawable.amore_heart_blue to 219f / 192f,
    R.drawable.amore_paw to 336f / 288f,
    R.drawable.amore_paw_chat to 336f / 288f,
    R.drawable.amore_strawberry to 372f / 420f,
    R.drawable.amore_strawberry_input to 273f / 306f,
    R.drawable.yujie_woman to 907f / 1100f,
    R.drawable.yujie_rose to 428f / 648f,
    R.drawable.yujie_crown to 511f / 409f,
    R.drawable.yujie_cat to 424f / 676f,
    R.drawable.yujie_lipstick to 504f / 661f,
    R.drawable.yujie_pearl to 442f / 605f,
    R.drawable.yujie_bow to 502f / 500f,
)

/**
 * Decoded stickers are sampled down to roughly the display size and kept in a
 * small LRU cache: the xxxhdpi originals (girl_cloud is 1920px) are never
 * decoded at full size for a 56–232dp slot, and re-entering a page does not
 * re-decode. Decode runs on IO; the fixed-aspect box reserves the space.
 */
private val stickerCache = LruCache<String, ImageBitmap>(24)

@Composable
internal fun AmoreSticker(@DrawableRes res: Int, width: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val targetPx = with(LocalDensity.current) { width.toPx() }.roundToInt().coerceAtLeast(1)
    // Bucket by sample step so near-identical sizes share one bitmap.
    val bucket = Integer.highestOneBit(targetPx).coerceAtLeast(32)
    val key = "$res:$bucket"
    val image by produceState<ImageBitmap?>(stickerCache.get(key), key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
                    BitmapFactory.decodeResource(context.resources, res, bounds)
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= targetPx) sample *= 2
                    val decoded = BitmapFactory.decodeResource(
                        context.resources, res,
                        BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false },
                    )?.asImageBitmap()
                    decoded?.also { stickerCache.put(key, it) }
                }.getOrNull()
            }
        }
    }
    Box(
        modifier.width(width).aspectRatio(stickerAspect[res] ?: 1f)
            .semantics { hideFromAccessibility() },
    ) {
        image?.let {
            Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
        }
    }
}

/**
 * 下拉菜单粉色化：#FFF9FB 卡、圆角 20、粉虚线边。非粉主题原样透传
 * Material3 DropdownMenu，不改变其它主题的菜单外观。
 */
@Composable
internal fun AmoreDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val yujie = amoreYujieActive()
    if (yujie || amorePinkActive()) {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = modifier.widthIn(min = 216.dp)
                .then(if (yujie) Modifier.amoreYujieDashed(20.dp) else Modifier.amorePinkDashed(20.dp)),
            shape = RoundedCornerShape(20.dp),
            containerColor = if (yujie) AmoreYujie.card else AmorePink.card,
            tonalElevation = 0.dp,
            shadowElevation = 10.dp,
            content = content,
        )
    } else {
        DropdownMenu(expanded, onDismissRequest, modifier, content = content)
    }
}

/** 粉菜单行：小图标圆（粉/紫/蓝交替）+ 深粉字，行高收紧到约 44dp。 */
@Composable
internal fun AmorePinkMenuItem(
    text: String,
    icon: ImageVector,
    index: Int,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val yujie = amoreYujieActive()
    if (yujie || amorePinkActive()) {
        val cycle = if (yujie) AmoreYujie.iconCycle else AmorePink.iconCycle
        DropdownMenuItem(
            text = {
                Text(
                    text, fontSize = 15.sp,
                    color = when {
                        !enabled -> (if (yujie) AmoreYujie.muted else AmorePink.muted).copy(alpha = 0.55f)
                        danger -> MaterialTheme.colorScheme.error
                        else -> if (yujie) AmoreYujie.text else AmorePink.text
                    },
                )
            },
            onClick = onClick,
            enabled = enabled,
            leadingIcon = {
                Box(
                    Modifier.size(30.dp).clip(CircleShape)
                        .background(cycle[kotlin.math.abs(index) % cycle.size])
                        .semantics { hideFromAccessibility() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, null, Modifier.size(16.dp),
                        tint = if (yujie && kotlin.math.abs(index) % cycle.size == 1) Color(0xFF2A1408) else Color.White)
                }
            },
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 5.dp),
        )
    } else {
        DropdownMenuItem(
            text = { Text(text, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified) },
            onClick = onClick,
            enabled = enabled,
        )
    }
}

/** 粉菜单行间分隔虚线；非粉主题不画（保持原菜单无分隔）。 */
@Composable
internal fun AmorePinkMenuDivider() = AmoreThemedMenuDivider()
