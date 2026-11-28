package com.lhm.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.GraphicEq
import androidx.compose.material.icons.twotone.Settings
import androidx.compose.material.icons.twotone.SmartDisplay
import androidx.compose.material.icons.twotone.Storage
import androidx.compose.material.icons.twotone.VideoLibrary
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
import androidx.core.view.WindowCompat
import com.lhm.app.ui.component.BottomTab
import com.lhm.app.ui.component.FloatingBottomBar
import com.lhm.app.ui.component.LhmBackground
import com.lhm.app.ui.screen.AudioConvertScreen
import com.lhm.app.ui.screen.AudioMenuScreen
import com.lhm.app.ui.screen.AudioParseScreen
import com.lhm.app.ui.screen.ExtractScreen
import com.lhm.app.ui.screen.ExtractState
import com.lhm.app.ui.screen.FsScreen
import com.lhm.app.ui.screen.FsState
import com.lhm.app.ui.screen.NeteaseScreen
import com.lhm.app.ui.screen.SettingsScreen
import com.lhm.app.ui.screen.ShortVideoScreen
import com.lhm.app.ui.screen.ShortVideoState
import com.lhm.app.ui.screen.ThemeScreen
import com.lhm.app.ui.screen.VideoScreen
import com.lhm.app.ui.screen.VideoState
import com.lhm.app.ui.theme.LhmTheme
import com.lhm.app.ui.util.toast
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** 二级页面（盖在标签页之上） */
private sealed interface LhmPage {
    data object Theme : LhmPage
    data object AudioParse : LhmPage
    data object AudioConvert : LhmPage
    data object Netease : LhmPage
    data class Fs(val source: String, val unit: Int) : LhmPage
}

private val bottomTabs = listOf(
    BottomTab("音频", Icons.TwoTone.GraphicEq),
    BottomTab("视频", Icons.TwoTone.VideoLibrary),
    BottomTab("短视频", Icons.TwoTone.SmartDisplay),
    BottomTab("镜像提取", Icons.TwoTone.Storage),
    BottomTab("设置", Icons.TwoTone.Settings)
)

@Composable
fun LhmApp() {
    val context = LocalContext.current
    val appState = remember { LhmAppState(context) }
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

    LhmTheme(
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppContent(appState: LhmAppState) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val stack = remember { mutableStateListOf<LhmPage>() }
    var lastBack by remember { mutableLongStateOf(0L) }

    // 跨页面保留的状态（页面被 pager 回收也不会丢）
    val extractState = remember { ExtractState(context) }
    val videoState = remember { VideoState() }
    val shortVideoState = remember { ShortVideoState() }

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
            pagerState.animateScrollToPage(
                page = target,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 380f)
            )
        } finally {
            animating = false
        }
    }

    BackHandler {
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

    val tabBottomSpace = navInset + 64.dp + 12.dp + 14.dp
    val subBottomSpace = navInset + 20.dp

    LhmBackground {
        HorizontalPager(
            state = pagerState,
            flingBehavior = PagerDefaults.flingBehavior(state = pagerState),
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = stack.isEmpty() && !animating
        ) { page ->
            when (page) {
                0 -> AudioMenuScreen(
                    topPadding = statusInset,
                    bottomPadding = tabBottomSpace,
                    onOpenParse = { stack.add(LhmPage.AudioParse) },
                    onOpenConvert = { stack.add(LhmPage.AudioConvert) },
                    onOpenNetease = { stack.add(LhmPage.Netease) }
                )

                1 -> VideoScreen(
                    topPadding = statusInset,
                    bottomPadding = tabBottomSpace,
                    state = videoState
                )

                2 -> ShortVideoScreen(
                    topPadding = statusInset,
                    bottomPadding = tabBottomSpace,
                    state = shortVideoState
                )

                3 -> ExtractScreen(
                    topPadding = statusInset,
                    bottomPadding = tabBottomSpace,
                    state = extractState,
                    onOpenFs = { source, unit -> stack.add(LhmPage.Fs(source, unit)) }
                )

                else -> SettingsScreen(
                    topPadding = statusInset,
                    bottomPadding = tabBottomSpace,
                    onOpenTheme = { stack.add(LhmPage.Theme) }
                )
            }
        }

        AnimatedContent(
            targetState = stack.lastOrNull(),
            modifier = Modifier.fillMaxSize(),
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
                LhmBackground {
                    when (page) {
                        LhmPage.Theme -> ThemeScreen(
                            topPadding = statusInset,
                            bottomPadding = subBottomSpace,
                            onBack = { stack.removeAt(stack.lastIndex) }
                        )

                        LhmPage.AudioParse -> AudioParseScreen(
                            topPadding = statusInset,
                            bottomPadding = subBottomSpace,
                            onBack = { stack.removeAt(stack.lastIndex) }
                        )

                        LhmPage.AudioConvert -> AudioConvertScreen(
                            topPadding = statusInset,
                            bottomPadding = subBottomSpace,
                            onBack = { stack.removeAt(stack.lastIndex) }
                        )

                        LhmPage.Netease -> NeteaseScreen(
                            topPadding = statusInset,
                            bottomPadding = subBottomSpace,
                            onBack = { stack.removeAt(stack.lastIndex) }
                        )

                        is LhmPage.Fs -> {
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
            FloatingBottomBar(
                tabs = bottomTabs,
                selectedIndex = pagerState.targetPage,
                glassEnabled = appState.glassEnabled,
                onSelected = { index ->
                    stack.clear()
                    scope.launch { goToPage(index) }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = navInset + 12.dp)
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose { extractState.dispose() }
    }
}
