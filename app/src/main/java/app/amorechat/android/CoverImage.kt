package app.amorechat.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build

/**
 * 封面宽容解码：同一张照片 iOS 能传、安卓曾报「无法识别」的根源是旧逻辑
 * 只走 BitmapFactory 且对 bounds 尺寸设了 1..16384 的硬上限——HEIC/HEIF
 * 在不少机型上 BitmapFactory 给不出 bounds（outWidth=-1）、超宽全景图
 * 超过 16384、CMYK/灰度/16-bit PNG/动画 WebP 也常 decodeStream 返回
 * null，于是在真正尝试解码前就被误判损坏。
 *
 * 这里按宽容顺序逐路尝试，任一路解出即用，全部失败才算真损坏：
 * 1. ImageDecoder（API 28+，系统支持时含 HEIC/HEIF、动画图取首帧、
 *    CMYK/灰度/宽色域自动转 sRGB，并已按 EXIF 方向转正）；
 * 2. BitmapFactory 流解码（不设尺寸上限，大图按 2 的幂降采样）；
 * 3. BitmapFactory 文件描述符解码（部分相册 provider 流不稳定时）；
 * 4. 读入字节数组后 decodeByteArray 多档采样重试（含 OOM 时加大采样）。
 * BitmapFactory 路径再补 EXIF 全方向（含镜像翻转）；结果统一转成软件
 * ARGB_8888（硬件位图/ALPHA_8/RGB_565 直接压 JPEG 会失败或丢色）。
 */
internal fun decodeCoverBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
    val target = maxDim.coerceAtLeast(64)
    if (Build.VERSION.SDK_INT >= 28) {
        runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                var sample = 1
                while (maxOf(info.size.width, info.size.height) / (sample * 2) >= target) sample *= 2
                if (sample > 1) decoder.setTargetSampleSize(sample)
            }
        }.getOrNull()?.let { return it.toSoftwareArgb() }
    }
    // BitmapFactory 路径：bounds 只用来算采样，不再作有效性门槛；
    // bounds 读不出（-1）也照样尝试解码。
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
    }
    var sample = 1
    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= target) sample *= 2
    }
    val samples = listOf(sample, 1, 2, 4, 8, 16, 32).distinct()
    for (s in samples) {
        val decoded = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, coverOptions(s))
            }
        }.getOrNull() ?: runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, coverOptions(s))
            }
        }.getOrNull()
        if (decoded != null) return decoded.applyExifOrientation(context, uri).toSoftwareArgb()
    }
    // 最后一路：整文件读入内存再解（上限 64MB，超了说明不是普通照片）。
    val bytes = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > 64 * 1024 * 1024) return@use null
                out.write(buffer, 0, n)
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        }
    }.getOrNull() ?: return null
    for (s in samples) {
        val decoded = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, coverOptions(s))
        }.getOrNull()
        if (decoded != null) return decoded.applyExifOrientation(context, uri).toSoftwareArgb()
    }
    return null
}

private fun coverOptions(sample: Int) = BitmapFactory.Options().apply {
    inSampleSize = sample.coerceAtLeast(1)
    inPreferredConfig = Bitmap.Config.ARGB_8888
    inDither = true
    // 不做密度缩放：provider 给的密度元数据五花八门，缩放只会改尺寸不改内容。
    inScaled = false
}

/** 硬件位图不能 compress、ALPHA_8/RGB_565 压 JPEG 会丢色：一律转软件 ARGB_8888。 */
private fun Bitmap.toSoftwareArgb(): Bitmap {
    if (config == Bitmap.Config.ARGB_8888 && !isRecycled) return this
    val copy = runCatching { copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
    if (copy != null && copy !== this) recycle()
    return copy ?: this
}

/** EXIF 全方向转正（含前置摄像头常见的镜像）；读不到方向按原图。 */
private fun Bitmap.applyExifOrientation(context: Context, uri: Uri): Bitmap {
    val orientation = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull() ?: return this
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        else -> return this
    }
    val rotated = runCatching {
        Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    }.getOrNull() ?: return this
    if (rotated !== this) recycle()
    return rotated
}

/** 透明图压 JPEG 前垫白底，避免透明区变黑。无透明直接返回原图。 */
internal fun Bitmap.flattenOnWhite(): Bitmap {
    if (!hasAlpha()) return this
    val flat = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(flat).apply {
        drawColor(Color.WHITE)
        drawBitmap(this@flattenOnWhite, 0f, 0f, null)
    }
    recycle()
    return flat
}

/** 远程封面字节宽容解码（iOS 上传的 HEIC 原图也要能显示）：同上逐路尝试。 */
internal fun decodeCoverBytes(bytes: ByteArray, maxDim: Int): Bitmap? {
    val target = maxDim.coerceAtLeast(64)
    if (Build.VERSION.SDK_INT >= 28) {
        runCatching {
            val source = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                var sample = 1
                while (maxOf(info.size.width, info.size.height) / (sample * 2) >= target) sample *= 2
                if (sample > 1) decoder.setTargetSampleSize(sample)
            }
        }.getOrNull()?.let { return it.toSoftwareArgb() }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
    var sample = 1
    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= target) sample *= 2
    }
    for (s in listOf(sample, 1, 2, 4, 8, 16).distinct()) {
        runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, coverOptions(s))
        }.getOrNull()?.let { return it.toSoftwareArgb() }
    }
    return null
}
