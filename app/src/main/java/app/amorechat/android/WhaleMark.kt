package app.amorechat.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

/** Small vector whale matching the iOS empty-state mark; no emoji/font dependency. */
@Composable
internal fun WhaleMark(modifier: Modifier = Modifier) {
    Canvas(modifier.size(48.dp)) {
        val blue = Color(0xFF3363D6)
        val cx = size.width * .48f
        val cy = size.height * .56f
        drawOval(blue, topLeft = Offset(cx - size.width * .30f, cy - size.height * .16f),
            size = androidx.compose.ui.geometry.Size(size.width * .60f, size.height * .32f))
        val tail = Path().apply {
            moveTo(cx+size.width*.22f, cy-size.height*.12f)
            cubicTo(cx+size.width*.38f, cy-size.height*.33f, cx+size.width*.46f, cy-size.height*.08f, cx+size.width*.37f, cy+size.height*.01f)
            cubicTo(cx+size.width*.51f, cy-size.height*.02f, cx+size.width*.54f, cy-size.height*.20f, cx+size.width*.49f, cy-size.height*.27f)
            cubicTo(cx+size.width*.39f, cy-size.height*.18f, cx+size.width*.31f, cy-size.height*.12f, cx+size.width*.22f, cy-size.height*.12f)
            close()
        }
        drawPath(tail, blue)
        drawCircle(Color.White, radius=size.width*.035f, center=Offset(cx-size.width*.16f,cy-size.height*.04f))
        drawLine(blue, Offset(cx-size.width*.33f,cy-size.height*.02f), Offset(cx-size.width*.42f,cy-size.height*.14f), strokeWidth=size.width*.035f, cap=StrokeCap.Round)
    }
}
