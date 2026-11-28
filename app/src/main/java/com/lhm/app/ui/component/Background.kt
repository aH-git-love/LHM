package com.lhm.app.ui.component

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.lhm.app.ui.LocalAppState
import com.lhm.app.ui.theme.LocalIsDark

/**
 * 应用背景：主题渐变 + 顶部主色光晕，可选自定义背景图。
 * 与 MuLing-Tool 的背景层一致，只是把 Coil 换成了本地解码。
 */
@Composable
fun LhmBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val state = LocalAppState.current
    val scheme = MaterialTheme.colorScheme
    val dark = LocalIsDark.current

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            scheme.surfaceContainerLow,
                            scheme.surface,
                            scheme.surfaceContainerLowest
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            scheme.primary.copy(alpha = if (dark) 0.22f else 0.14f),
                            Color.Transparent
                        ),
                        radius = 900f
                    )
                )
        )

        if (state.background.isNotBlank()) {
            val bitmap = rememberUriBitmap(state.background)
            if (bitmap != null) {
                val radius = (state.blurStrength / 100f * 40f).dp
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        .then(
                            if (state.blurEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Modifier.blur(radius)
                            } else {
                                Modifier
                            }
                        )
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            scheme.surface.copy(alpha = if (dark) 0.62f else 0.55f)
                        )
                )
            }
        }

        content()
    }
}
