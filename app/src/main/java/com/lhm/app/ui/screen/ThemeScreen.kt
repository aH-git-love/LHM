package com.lhm.app.ui.screen

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.BlurOn
import androidx.compose.material.icons.twotone.Check
import androidx.compose.material.icons.twotone.Palette
import androidx.compose.material.icons.twotone.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lhm.app.ui.LocalAppState
import com.lhm.app.ui.component.ChoiceChips
import com.lhm.app.ui.component.LabeledSlider
import com.lhm.app.ui.component.MuDivider
import com.lhm.app.ui.component.MuLingCard
import com.lhm.app.ui.component.PrimaryButton
import com.lhm.app.ui.component.SecondaryButton
import com.lhm.app.ui.component.SectionHeader
import com.lhm.app.ui.component.SubPageHeader
import com.lhm.app.ui.component.SwitchRow
import com.lhm.app.ui.theme.SeedColor
import com.lhm.app.ui.util.toast

@Composable
fun ThemeScreen(
    topPadding: Dp,
    bottomPadding: Dp,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val appState = LocalAppState.current
    val darkModeIndex = when (appState.darkMode) {
        "light" -> 1
        "dark" -> 2
        else -> 0
    }

    val pickBackground = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        appState.updateBackground(uri.toString())
        toast(context, "背景已设置")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topPadding + 4.dp,
            bottom = bottomPadding
        )
    ) {
        item { SubPageHeader("主题与外观", onBack, subtitle = "深浅色、主题色与背景") }

        item { SectionHeader(title = "深浅模式") }
        item {
            MuLingCard {
                Column(modifier = Modifier.padding(14.dp)) {
                    ChoiceChips(
                        options = listOf("跟随系统", "浅色", "深色"),
                        selectedIndex = darkModeIndex,
                        onSelect = { index ->
                            appState.updateDarkMode(
                                when (index) {
                                    1 -> "light"
                                    2 -> "dark"
                                    else -> "system"
                                }
                            )
                        }
                    )
                }
            }
        }

        item { SectionHeader(title = "底栏") }
        item {
            MuLingCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    SwitchRow(
                        title = "半透明玻璃底栏",
                        subtitle = "关闭后底栏使用纯色，滑动更省电",
                        checked = appState.glassEnabled,
                        onCheckedChange = { appState.updateGlassEnabled(it) }
                    )
                }
            }
        }

        item { SectionHeader(title = "主题色") }
        item {
            MuLingCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    SwitchRow(
                        title = "动态取色",
                        subtitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            "使用壁纸提取的颜色（Android 12+）"
                        } else {
                            "需要 Android 12 及以上系统"
                        },
                        icon = Icons.TwoTone.Palette,
                        checked = appState.dynamicColor,
                        onCheckedChange = { appState.updateDynamicColor(it) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    MuDivider()
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "预设颜色",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        SeedColor.entries.forEach { seed ->
                            val selected = !appState.dynamicColor && appState.seed == seed
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(seed.color)
                                        .border(
                                            width = if (selected) 3.dp else 0.dp,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                Color.Transparent
                                            },
                                            shape = CircleShape
                                        )
                                        .clickable { appState.updateSeed(seed) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.TwoTone.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = seed.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        item { SectionHeader(title = "背景") }
        item {
            MuLingCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (appState.background.isBlank()) "未设置自定义背景" else "已设置自定义背景",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton(
                            text = "选择图片",
                            icon = Icons.TwoTone.Wallpaper,
                            modifier = Modifier.weight(1f),
                            onClick = { runCatching { pickBackground.launch(arrayOf("image/*")) } }
                        )
                        SecondaryButton(
                            text = "清除",
                            enabled = appState.background.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            onClick = { appState.updateBackground(null) }
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    MuDivider()
                    Spacer(modifier = Modifier.height(12.dp))
                    SwitchRow(
                        title = "背景模糊",
                        subtitle = "仅 Android 12+ 生效",
                        icon = Icons.TwoTone.BlurOn,
                        checked = appState.blurEnabled,
                        onCheckedChange = { appState.updateBlurEnabled(it) }
                    )
                    LabeledSlider(
                        label = "模糊强度",
                        value = appState.blurStrength.toFloat(),
                        valueText = "${appState.blurStrength}%",
                        onValueChange = { appState.updateBlurStrength(it.toInt()) },
                        valueRange = 0f..100f,
                        enabled = appState.blurEnabled
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    MuDivider()
                    Spacer(modifier = Modifier.height(12.dp))
                    LabeledSlider(
                        label = "卡片不透明度",
                        value = appState.cardAlpha,
                        valueText = "${(appState.cardAlpha * 100).toInt()}%",
                        onValueChange = { appState.updateCardAlpha(it) },
                        valueRange = 0.3f..1f
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(16.dp))
            PrimaryButton(
                text = "完成",
                icon = Icons.TwoTone.Check,
                onClick = onBack
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
