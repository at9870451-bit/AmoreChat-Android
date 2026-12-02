package app.amorechat.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Direct Compose port of the iOS original vector mark (100x80 coordinate space). */
@Composable
internal fun WhaleMark(size: Dp = 36.dp) {
    Canvas(Modifier.width(size * 1.3f).height(size)) {
        val x = this.size.width / 100f
        val y = this.size.height / 80f
        fun p(a: Float, b: Float) = Offset(a * x, b * y)
        val blue = Color(0xFF3363D6)
        val canvas = Color.White
        val body = Path().apply {
            moveTo(p(14f, 38f).x, p(14f, 38f).y)
            cubicTo(p(26f, 7f).x, p(26f, 7f).y, p(59f, 16f).x, p(59f, 16f).y, p(68f, 26f).x, p(68f, 26f).y)
            cubicTo(p(75f, 22f).x, p(75f, 22f).y, p(80f, 12f).x, p(80f, 12f).y, p(87f, 15f).x, p(87f, 15f).y)
            quadraticBezierTo(p(82f, 27f).x, p(82f, 27f).y, p(89f, 34f).x, p(89f, 34f).y)
            cubicTo(p(97f, 50f).x, p(97f, 50f).y, p(92f, 62f).x, p(92f, 62f).y, p(72f, 62f).x, p(72f, 62f).y)
            cubicTo(p(48f, 75f).x, p(48f, 75f).y, p(23f, 68f).x, p(23f, 68f).y, p(16f, 63f).x, p(16f, 63f).y)
            quadraticBezierTo(p(5f, 55f).x, p(5f, 55f).y, p(14f, 38f).x, p(14f, 38f).y)
            close()
        }
        drawPath(body, blue)
        val tail = Path().apply {
            moveTo(p(84f, 28f).x, p(84f, 28f).y)
            quadraticBezierTo(p(83f, 10f).x, p(83f, 10f).y, p(94f, 5f).x, p(94f, 5f).y)
            quadraticBezierTo(p(100f, 12f).x, p(100f, 12f).y, p(98f, 19f).x, p(98f, 19f).y)
            quadraticBezierTo(p(98f, 37f).x, p(98f, 37f).y, p(86f, 39f).x, p(86f, 39f).y)
            close()
        }
        drawPath(tail, blue)
        val mouth = Path().apply {
            moveTo(p(16f, 43f).x, p(16f, 43f).y)
            quadraticBezierTo(p(21f, 63f).x, p(21f, 63f).y, p(48f, 64f).x, p(48f, 64f).y)
            quadraticBezierTo(p(22f, 59f).x, p(22f, 59f).y, p(24f, 34f).x, p(24f, 34f).y)
            close()
        }
        drawPath(mouth, canvas)
        drawOval(canvas, topLeft = p(53f, 38f), size = androidx.compose.ui.geometry.Size(5f * x, 5f * y))
        val spout = Path().apply {
            moveTo(p(59f, 22f).x, p(59f, 22f).y)
            quadraticBezierTo(p(50f, 11f).x, p(50f, 11f).y, p(62f, 5f).x, p(62f, 5f).y)
            quadraticBezierTo(p(70f, 9f).x, p(70f, 9f).y, p(66f, 18f).x, p(66f, 18f).y)
            close()
        }
        drawPath(spout, blue)
    }
}
