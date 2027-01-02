package app.amorechat.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** AmoreChat 融合 logo：蓝鲸 + 蜜桃爱心（透明底，灰黑主题下无缝）。size 为高度。 */
@Composable
internal fun WhaleMark(size: Dp = 36.dp) {
    Image(
        painter = painterResource(R.drawable.amore_whale_fusion),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier.width(size * 1.18f).height(size),
    )
}
