package app.amorechat.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.sin

private const val IMAGE_LIMIT = 16 * 1024 * 1024

/** Decoded theme images, ~16 MiB. Keyed by reference; a changed image gets a
 *  new reference (content hash / UUID) in this app, so no stale hits. */
private val themeImageCache = object : android.util.LruCache<String, ImageBitmap>(16 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width.toLong() * value.height * 4 / 1024).toInt().coerceAtLeast(1)
}
private val imageClient by lazy { isolatedClient().newBuilder().callTimeout(20, TimeUnit.SECONDS).build() }

/** Only permit HTTPS image locations from the two configured public API hosts. */
private fun trustedThemeImage(reference: String): Boolean = try {
    val uri = Uri.parse(reference)
    if (uri.scheme != "https" || uri.userInfo != null || uri.fragment != null) false
    else validEndpointOrigin(reference.substringBeforeLast('/')) != null &&
        uri.path.orEmpty().lowercase().let { path -> listOf(".png", ".jpg", ".jpeg", ".webp").any(path::endsWith) }
} catch (_: Exception) { false }

private fun InputStream.raster(target: File) {
    target.outputStream().use { output ->
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val length = read(buffer)
            if (length < 0) break
            total += length
            require(total <= IMAGE_LIMIT) { "主题图片超过 16 MB" }
            output.write(buffer, 0, length)
        }
        require(total > 0)
    }
}

private fun decodeRaster(file: File, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth !in 1..16384 || bounds.outHeight !in 1..16384) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
}

internal suspend fun cacheRemoteThemeImage(context: Context, raw: String): String = withContext(Dispatchers.IO) {
    require(trustedThemeImage(raw)) { "主题图片地址不受信任" }
    val source = File.createTempFile("remote-theme-", ".raster", context.cacheDir)
    val normalized = File.createTempFile("remote-theme-jpeg-", ".jpg", context.cacheDir)
    try {
        val request = Request.Builder().url(raw).header("Accept", "image/png,image/jpeg,image/webp").build()
        useCall(imageClient.newCall(request)) { response ->
            val body = requireNotNull(response.body)
            val type = body.contentType()?.let { "${it.type}/${it.subtype}" }
            require(response.isSuccessful && type in setOf("image/png", "image/jpeg", "image/webp") && body.contentLength() in 0..IMAGE_LIMIT)
            body.byteStream().use { it.raster(source) }
        }
        val bitmap = requireNotNull(decodeRaster(source, 2048)) { "无法读取主题图片" }
        try { normalized.outputStream().use { require(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) } }
        finally { bitmap.recycle() }
        ThemeManager.cacheLocalImage(normalized)
    } finally { source.delete(); normalized.delete() }
}

internal fun prepareThemeUpload(context: Context, uri: Uri, output: File) {
    val temp = File.createTempFile("picked-theme-", ".raster", context.cacheDir)
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)).use { it.raster(temp) }
        val bitmap = requireNotNull(decodeRaster(temp, 2048)) { "无法读取主题图片" }
        try {
            output.outputStream().use { require(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        } finally { bitmap.recycle() }
    } finally { temp.delete() }
}

@Composable
internal fun ThemeImage(url: String?, modifier: Modifier, fit: String? = null,
                        scale: Float = 1f, x: Float = 0.5f, y: Float = 0.5f) {
    // Most bubbles/cards have no theme image: do not spin up a produceState
    // coroutine for every one of them just to discover the url is absent.
    if (url.isNullOrBlank()) return
    val context = LocalContext.current.applicationContext
    val image by produceState<ImageBitmap?>(url?.let { themeImageCache.get(it) }, context, url) {
        if (value != null) return@produceState
        val reference = url?.takeIf(::themeImageReference) ?: return@produceState
        value = withContext(Dispatchers.IO) {
            themeImageCache.get(reference)?.let { return@withContext it }
            try {
                if (reference.startsWith("/theme-presets/")) {
                    val bundled = try {
                        // Sampled decode: preset backgrounds are full-size PNGs.
                        val path = reference.removePrefix("/")
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
                        var sample = 1
                        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1536) sample *= 2
                        context.assets.open(path).use {
                            BitmapFactory.decodeStream(it, null,
                                BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                    } catch (_: java.io.FileNotFoundException) { null }
                    if (bundled != null) return@withContext bundled.asImageBitmap()
                }
                if (themeLocalImageReference(reference) || OperitAssets.reference(reference)) {
                    val file = OperitAssets.file(context,reference) ?: ThemeManager.localImage(reference) ?: return@withContext null
                    val local = decodeRaster(file, 1536) ?: return@withContext null
                    return@withContext local.asImageBitmap()
                }
                if (!trustedThemeImage(reference) && !reference.startsWith("/api/v1/public/theme-image/")) return@withContext null
                val cache = File(context.cacheDir, "theme-images").apply { mkdirs() }
                val hash = MessageDigest.getInstance("SHA-256").digest(reference.toByteArray()).joinToString("") { "%02x".format(it) }
                val file = File(cache, "$hash.img")
                val hit = file.takeIf(File::isFile)?.let { decodeRaster(it, 1536) }
                if (hit != null) { file.setLastModified(System.currentTimeMillis()); return@withContext hit.asImageBitmap() }
                val remote = if (reference.startsWith('/')) BackendRoutes.shared.select() + reference else reference
                val request = Request.Builder().url(remote).header("Accept", "image/png,image/jpeg,image/webp").build()
                val temp = File.createTempFile("theme-", ".tmp", cache)
                try {
                    useCall(imageClient.newCall(request)) { response ->
                        val body = requireNotNull(response.body)
                        val type = body.contentType()?.let { "${it.type}/${it.subtype}" }
                        require(response.isSuccessful && type in setOf("image/png", "image/jpeg", "image/webp") && body.contentLength() <= IMAGE_LIMIT)
                        body.byteStream().use { it.raster(temp) }
                    }
                    val decoded = decodeRaster(temp, 1536) ?: return@withContext null
                    temp.renameTo(file)
                    cache.listFiles { f -> f.extension == "img" }?.sortedByDescending(File::lastModified)
                        ?.drop(24)?.forEach(File::delete)
                    decoded.asImageBitmap()
                } finally { temp.delete() }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        }?.also { themeImageCache.put(reference, it) }
    }
    image?.let {
        Image(it, null, modifier.graphicsLayer { scaleX = scale; scaleY = scale },
            alignment = BiasAlignment((x - 0.5f) * 2f, (y - 0.5f) * 2f),
            contentScale = if (fit == "fit") ContentScale.Fit else ContentScale.Crop)
    }
}

@Composable
internal fun ThemeBackground(style: ThemeStyle, modifier: Modifier, fallback: Color, imageFallback: String? = null,
                             config: ThemeConfig = renderTheme()) {
    // 蜜桃云朵: the applied pink gradient+dots are painted full-screen at the
    // app root (edge-to-edge, under the system bars). Repainting it here inside
    // the safe-drawing area would restart the gradient and seam against the
    // status/navigation bar strips, so only studio draft previews paint locally.
    AmoreStyles.forConfig(config, LocalAmoreDark.current)?.let { style ->
        if (config !== ThemeManager.config) AmoreThemedBackground(style, modifier, windowAligned = false)
        return
    }
    val alpha = style.alpha ?: 1f
    val blur = (style.number("blur", 0f..64f) ?: 0f).coerceAtMost(24f)
    val angle = (style.number("angle", 0f..360f) ?: 90f) * Math.PI / 180
    val colors = style.colors()
    val overlay = style.number("overlayAlpha", 0f..1f) ?: 0f
    Box(modifier.clip(RoundedCornerShape(0.dp)).semantics { hideFromAccessibility() }.background(fallback)) {
        // blur(0.dp) still installs a render-effect layer; only pay for it when asked.
        val layer = Modifier.matchParentSize()
            .then(if (blur > 0f) Modifier.blur(blur.dp) else Modifier)
            .graphicsLayer { this.alpha = alpha }
        when (style.text("type")) {
            // Brush is built once per size in drawWithCache, not on every draw.
            "gradient" -> if (colors.size >= 2) Box(layer.drawWithCache {
                val vector = Offset(sin(angle).toFloat() * size.width, -cos(angle).toFloat() * size.height) * 0.5f
                val mid = Offset(size.width / 2f, size.height / 2f)
                val brush = Brush.linearGradient(colors, mid - vector, mid + vector)
                onDrawBehind { drawRect(brush) }
            })
            "video" -> OperitVideo(style.text("imageUrl").orEmpty(),renderTheme().operit.b("video_background_muted"),renderTheme().operit.b("video_background_loop"),layer)
            "image" -> ThemeImage(style.imageUrl ?: imageFallback, layer, style.text("fit"), style.number("scale", 1f..3f) ?: 1f,
                style.number("cropX", 0f..1f) ?: 0.5f, style.number("cropY", 0f..1f) ?: 0.5f)
            else -> Box(layer.background(style.color("color", fallback)))
        }
        if (overlay > 0f) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = overlay)))
    }
}

@Composable
internal fun ThemeSurface(style: ThemeStyle, modifier: Modifier, fallback: Color, radius: Float,
                          border: Color = Color.Transparent, width: Float = 0f, drawBorder: Boolean = true,
                          dashed: Boolean = false, capsule: Boolean = false,
                          content: @Composable BoxScope.() -> Unit) {
    // 角色主题：气泡/卡片形状走主题视觉语言（切角/叶形/盾形/尖拱/斜切…）。
    // capsule=true（输入栏）与主题形状解耦：任何主题都是完整胶囊，
    // 电竞斜切/赛博切角不再把 placeholder 和图标切出框；特色只留边框颜色/虚线。
    val amore = amoreStyle()
    val shape = if (capsule) RoundedCornerShape(24.dp) // 单行近胶囊，展开附件不随高度变椭圆
        else amore?.amoreShape((style.radius ?: radius).dp)
            ?: RoundedCornerShape((style.radius ?: radius).dp)
    val shadow = (style.number("shadow", 0f..64f) ?: 0f).coerceAtMost(10f)
    val shadowColor = style.color("shadowColor", Color.Black)
    val stroke = style.number("borderWidth", 0f..8f) ?: width
    val paint = style.color("bg", fallback)
    // shadow(0.dp)/blur(0.dp) still create layers; skip them when the theme
    // asks for none (the common case for bubbles). Dashed replaces the solid
    // border for the pink theme's cards and composer.
    // 只裁背景层不裁内容：尖拱/盾形/斜切气泡的文字角不会被形状切掉。
    Box(modifier
        .then(if (shadow > 0f) Modifier.shadow(shadow.dp, shape, clip = false, ambientColor = shadowColor, spotColor = shadowColor) else Modifier)
        .then(when {
            // 角色主题边框走视觉语言：蜜桃虚线/御姐双线金边/赛博霓虹/
            // 国风公子无边框留白/医生少年细线…（dashed 参数保留兼容旧调用）。
            amore != null && (dashed || (drawBorder && fallback != Color.Transparent)) ->
                Modifier.amoreThemedDashed(amore, (style.radius ?: radius).dp,
                    if (capsule) AmoreShapeKind.ROUND else amore.visual.shape)
            amore != null || dashed -> Modifier
            drawBorder && stroke > 0f -> Modifier.border(stroke.dp, style.color("borderColor", border), shape)
            else -> Modifier
        })
        // 圆角类形状照常裁剪内容；异形（切角斜切/盾形/尖拱）不裁，免得切到文字。
        .then(if (shape is androidx.compose.foundation.shape.CornerBasedShape) Modifier.clip(shape) else Modifier)) {
        val alpha = (style.alpha ?: 1f) * (style.number("glassAlpha", 0f..1f) ?: 1f)
        val blur = (style.number("blur", 0f..64f) ?: 0f).coerceAtMost(24f)
        val layer = Modifier.matchParentSize().clip(shape)
            .then(if (blur > 0f) Modifier.blur(blur.dp) else Modifier)
            .graphicsLayer { this.alpha = alpha }
        val side=style.text("operitSide")
        val o=renderTheme().operit
        val mode=operitGlassMode(o,side)
        val glass=mode!=null&&android.os.Build.VERSION.SDK_INT>=33&&LocalOperitBackdrop.current!=null
        if(glass)OperitGlassLayer(requireNotNull(mode),Modifier.matchParentSize().clip(shape),style.radius?:radius)
        else {
            Box(layer.background(paint))
            if(side in listOf("user","ai")&&o.b("bubble_${side}_use_image")&&mode==null)
                OperitNineSlice(o.s("bubble_${side}_image_uri"),nineSliceSpec(o,requireNotNull(side)),layer)
            else ThemeImage(style.imageUrl,layer)
        }
        content()
    }
}

internal fun ThemeStyle.weight(fallback: FontWeight = FontWeight.Normal): FontWeight = when (text("fontWeight")) {
    "medium" -> FontWeight.Medium
    "semibold" -> FontWeight.SemiBold
    "bold" -> FontWeight.Bold
    "regular" -> FontWeight.Normal
    else -> fallback
}
