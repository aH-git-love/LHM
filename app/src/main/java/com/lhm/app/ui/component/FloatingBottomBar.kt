package com.lhm.app.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 底栏一项 */
data class BottomTab(val label: String, val icon: ImageVector)

private val BarHeight = 64.dp
private val BarPadding = 4.dp

/**
 * 悬浮胶囊底栏：可点击、可左右拖动，指示块用弹簧动画跟随。
 *
 * 与 MuLing-Tool 的液态玻璃底栏保持同样的交互与观感：
 * 半透明容器 + 高光描边 + 拖动时整条轻微缩放；
 * 因为不引入 miuix-blur，背景采样换成了「半透明 + 描边」的纯 Compose 方案。
 */
@Composable
fun FloatingBottomBar(
    tabs: List<BottomTab>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    glassEnabled: Boolean = true
) {
    if (tabs.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val shape = CircleShape

    var totalWidthPx by remember { mutableFloatStateOf(0f) }
    var tabWidthPx by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(-1f) }

    val indicator = remember { Animatable(selectedIndex.toFloat()) }

    LaunchedEffect(selectedIndex) {
        indicator.animateTo(
            targetValue = selectedIndex.toFloat(),
            animationSpec = spring(dampingRatio = 0.85f, stiffness = 380f)
        )
    }

    val paddingPx = with(density) { BarPadding.toPx() }

    fun indexAt(x: Float): Int {
        if (tabWidthPx <= 0f) return selectedIndex
        return (((x - paddingPx) / tabWidthPx).toInt()).coerceIn(0, tabs.lastIndex)
    }

    val containerColor = if (glassEnabled) {
        scheme.surfaceContainer.copy(alpha = 0.62f)
    } else {
        scheme.surfaceContainer
    }
    val borderColor = if (glassEnabled) {
        scheme.onSurface.copy(alpha = 0.10f)
    } else {
        scheme.outlineVariant.copy(alpha = 0.55f)
    }
    val indicatorColor = if (glassEnabled) {
        scheme.onSurface.copy(alpha = 0.10f)
    } else {
        scheme.primary.copy(alpha = 0.15f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(BarHeight)
            .graphicsLayer {
                val s = if (dragging) 0.975f else 1f
                scaleX = s
                scaleY = s
            }
            .onSizeChanged {
                totalWidthPx = it.width.toFloat()
                tabWidthPx = ((totalWidthPx - paddingPx * 2) / tabs.size).coerceAtLeast(0f)
            }
            .pointerInput(tabs.size, tabWidthPx) {
                if (tabWidthPx <= 0f) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragValue = indexAt(offset.x).toFloat()
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        dragValue = indexAt(change.position.x).toFloat()
                    },
                    onDragEnd = {
                        val end = dragValue
                        val target = end.roundToInt().coerceIn(0, tabs.lastIndex)
                        dragging = false
                        dragValue = -1f
                        scope.launch { indicator.snapTo(end.coerceIn(0f, tabs.lastIndex.toFloat())) }
                        if (target != selectedIndex) onSelected(target)
                    },
                    onDragCancel = {
                        dragging = false
                        dragValue = -1f
                    }
                )
            }
            .shadow(
                elevation = if (glassEnabled) 18.dp else 8.dp,
                shape = shape,
                clip = false
            )
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
    ) {
        // 选中指示块
        if (tabWidthPx > 0f) {
            val visual = if (dragValue >= 0f) dragValue else indicator.value
            Box(
                modifier = Modifier
                    .padding(BarPadding)
                    .height(BarHeight - BarPadding * 2)
                    .width(with(density) { tabWidthPx.toDp() })
                    .offset { IntOffset((visual * tabWidthPx).roundToInt(), 0) }
                    .clip(shape)
                    .background(indicatorColor)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(BarPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            tabs.forEachIndexed { index, tab ->
                val selected = index == selectedIndex
                val tint = if (selected) scheme.primary else scheme.onSurfaceVariant
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(shape)
                        .clickable(role = Role.Tab) { onSelected(index) },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = tint,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = tab.label,
                        color = tint,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Visible
                    )
                }
            }
        }
    }
}
