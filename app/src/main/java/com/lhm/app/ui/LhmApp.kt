package com.lhm.app.ui

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Settings
import androidx.compose.material.icons.twotone.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.lhm.app.ui.component.FloatingBottomBar
import com.lhm.app.ui.component.FloatingBottomBarItem
import com.lhm.app.ui.component.MuLingBackground
import com.lhm.app.ui.component.NavItem
import com.lhm.app.ui.screen.ExtractScreen
import com.lhm.app.ui.screen.ExtractState
import com.lhm.app.ui.screen.FsScreen
import com.lhm.app.ui.screen.FsState
import com.lhm.app.ui.screen.SettingsScreen
import com.lhm.app.ui.screen.ThemeScreen
import com.lhm.app.ui.theme.MuLingTheme
import com.lhm.app.ui.util.LocalBlurState
import com.lhm.app.ui.util.toast
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

/** 二级页面（盖在标签页之上） */
private sealed interface SubPage {
    data object Theme : SubPage
    data class Fs(val source: String, val unit: Int) : SubPage
}

/** 页面吸附动画：低阻尼 + 高刚度，松手后干脆地滑到位 */
private val PagerSnapSpec = spring<Float>(
    dampingRatio = 0.85f,
    stiffness = 380f,
    visibilityThreshold = 0.5f
)

private val bottomTabs = listOf(
    NavItem("镜像提取", Icons.TwoTone.Storage),
    NavItem("设置", Icons.TwoTone.Settings)
)

@Composable
fun LhmApp() {
    val context = LocalContext.current
    val appState = remember { AppState(context) }
    val systemDark = isSystemInDarkTheme()
    val dark = when (appState.darkMode) {
        "light" -> false
        "dark" -> true
        else -> systemDark
    }

    val view = LocalView.current
    SideEffect {
        val activity = view.context as? Activity
        val window = activity?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }

    MuLingTheme(
        dark = dark,
        seed = appState.seed,
        dynamicColor = appState.dynamicColor,
        cardAlpha = appState.cardAlpha
    ) {
        CompositionLocalProvider(LocalAppState provides appState) {
            AppContent(appState)
        }
    }
}

@Composable
private fun AppContent(appState: AppState) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val stack = remember { mutableStateListOf<SubPage>() }
    var lastBack by remember { mutableLongStateOf(0L) }

    // 跨页面保留的解析状态
    val extractState = remember { ExtractState(context) }

    val pagerState = rememberPagerState(initialPage = tabIndex) { bottomTabs.size }

    // 切换动画期间禁止手势，避免和自动滑动抢滚动权
    var animating by remember { mutableStateOf(false) }

    suspend fun goToPage(target: Int) {
        if (target !in bottomTabs.indices) return
        if (target == pagerState.currentPage && !pagerState.isScrollInProgress) return
        animating = true
        try {
            // 先把用户手势的滚动权收回来，否则点在滑动中途会被吞掉
            pagerState.scroll(MutatePriority.PreventUserInput) { }
            pagerState.animateScrollToPage(page = target, animationSpec = PagerSnapSpec)
        } finally {
            animating = false
        }
    }

    BackHandler(enabled = true) {
        if (stack.isNotEmpty()) {
            stack.removeAt(stack.lastIndex)
            return@BackHandler
        }
        if (pagerState.currentPage != 0) {
            scope.launch { goToPage(0) }
            return@BackHandler
        }
        val now = System.currentTimeMillis()
        if (now - lastBack < 2000) {
            activity?.finish()
        } else {
            lastBack = now
            toast(context, "再按一次退出")
        }
    }

    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }

    // 只有页面落定后才更新 tabIndex，动画途中不动，避免和底栏自身的动画互相拉扯
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (page != tabIndex) tabIndex = page
        }
    }

    val tabBottomSpace = navInset + 64.dp + 24.dp
    val subBottomSpace = navInset + 24.dp

    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        runCatching { top.yukonga.miuix.kmp.shader.isRenderEffectSupported() }.getOrDefault(false)
    // 设置里可以关掉，关掉就走底栏的纯色分支
    val glassEnabled = canBlur && appState.glassEnabled
    val backdrop = rememberLayerBackdrop()

    CompositionLocalProvider(LocalBlurState provides if (glassEnabled) backdrop else null) {
        // 只把背景层录进 backdrop，滚动内容不进采样层
        MuLingBackground(
            backgroundModifier = if (glassEnabled) Modifier.layerBackdrop(backdrop) else Modifier
        ) {
            HorizontalPager(
                state = pagerState,
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pagerState,
                    snapAnimationSpec = PagerSnapSpec
                ),
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = stack.isEmpty() && !animating,
                beyondViewportPageCount = bottomTabs.size
            ) { page ->
                when (page) {
                    0 -> ExtractScreen(
                        topPadding = statusInset,
                        bottomPadding = tabBottomSpace,
                        state = extractState,
                        onOpenFs = { source, unit -> stack.add(SubPage.Fs(source, unit)) }
                    )

                    else -> SettingsScreen(
                        topPadding = statusInset,
                        bottomPadding = tabBottomSpace,
                        onOpenTheme = { stack.add(SubPage.Theme) }
                    )
                }
            }

            // 子页面覆盖层
            AnimatedContent(
                targetState = stack.lastOrNull(),
                transitionSpec = {
                    (
                        slideInHorizontally(animationSpec = tween(300)) { it / 3 } +
                            fadeIn(animationSpec = tween(180))
                        ).togetherWith(
                        slideOutHorizontally(animationSpec = tween(260)) { it / 5 } +
                            fadeOut(animationSpec = tween(140))
                    )
                },
                label = "subpage"
            ) { page ->
                if (page != null) {
                    MuLingBackground {
                        when (page) {
                            SubPage.Theme -> ThemeScreen(
                                topPadding = statusInset,
                                bottomPadding = subBottomSpace,
                                onBack = { stack.removeAt(stack.lastIndex) }
                            )

                            is SubPage.Fs -> {
                                val fsState = remember(page) {
                                    FsState(context, page.source, page.unit)
                                }
                                FsScreen(
                                    topPadding = statusInset,
                                    bottomPadding = subBottomSpace,
                                    state = fsState,
                                    onBack = { stack.removeAt(stack.lastIndex) }
                                )
                            }
                        }
                    }
                }
            }

            if (stack.isEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = navInset + 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    FloatingBottomBar(
                        isBlurEnabled = glassEnabled,
                        selectedIndex = pagerState.targetPage,
                        onSelected = { index ->
                            stack.clear()
                            scope.launch { goToPage(index) }
                        },
                        tabsCount = bottomTabs.size
                    ) { activateTab ->
                        bottomTabs.forEachIndexed { index, tab ->
                            FloatingBottomBarItem(
                                selected = index == pagerState.targetPage,
                                onClick = { activateTab(index) },
                                modifier = Modifier.defaultMinSize(minWidth = 96.dp)
                            ) {
                                val contentColor = LocalContentColor.current
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = contentColor
                                )
                                Text(
                                    text = tab.label,
                                    color = contentColor,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { extractState.dispose() }
    }
}
