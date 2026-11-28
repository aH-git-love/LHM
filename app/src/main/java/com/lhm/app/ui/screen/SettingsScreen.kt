package com.lhm.app.ui.screen

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.CloudDownload
import androidx.compose.material.icons.twotone.Folder
import androidx.compose.material.icons.twotone.Info
import androidx.compose.material.icons.twotone.Lock
import androidx.compose.material.icons.twotone.Palette
import androidx.compose.material.icons.twotone.Refresh
import androidx.compose.material.icons.twotone.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lhm.app.R
import com.lhm.app.ui.component.GroupCard
import com.lhm.app.ui.component.IconTile
import com.lhm.app.ui.component.MuDivider
import com.lhm.app.ui.component.MuLingCard
import com.lhm.app.ui.component.PageTitle
import com.lhm.app.ui.component.SectionHeader
import com.lhm.app.ui.component.SettingRow
import com.lhm.app.ui.util.copyText
import com.lhm.app.ui.util.openUrl

private const val GITHUB_URL = "https://github.com/aH-git-love/LHM"
private const val RELEASES_URL = "$GITHUB_URL/releases"

@Composable
fun SettingsScreen(
    topPadding: Dp,
    bottomPadding: Dp,
    onOpenTheme: () -> Unit
) {
    val context = LocalContext.current
    val version = rememberVersionName()
    val outputDir = context.getExternalFilesDir(null)?.absolutePath.orEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topPadding + 8.dp,
            bottom = bottomPadding
        )
    ) {
        item {
            PageTitle(
                title = "设置",
                subtitle = "偏好设置与关于"
            ) {
                IconTile(icon = Icons.TwoTone.Storage, size = 46.dp)
            }
        }

        item {
            Spacer(modifier = Modifier.height(16.dp))
            MuLingCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(24.dp))
                    ) {
                        Image(
                            painter = painterResource(id = R.mipmap.ic_launcher),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "LHM",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "版本 $version",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "镜像提取 · 界面来自 MuLing-Tool",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        item { SectionHeader(title = "通用") }
        item {
            GroupCard {
                SettingRow(
                    title = "主题设置",
                    subtitle = "深浅色、主题色、背景与不透明度",
                    icon = Icons.TwoTone.Palette,
                    onClick = onOpenTheme
                )
                MuDivider(startIndent = 70.dp)
                SettingRow(
                    title = "输出目录",
                    subtitle = outputDir.ifBlank { "默认（应用目录）" },
                    icon = Icons.TwoTone.Folder,
                    onClick = {
                        if (outputDir.isNotBlank()) copyText(context, "输出目录", outputDir)
                    }
                )
                MuDivider(startIndent = 70.dp)
                SettingRow(
                    title = "GitHub 项目地址",
                    subtitle = GITHUB_URL,
                    icon = Icons.TwoTone.Info,
                    onClick = { openUrl(context, GITHUB_URL) }
                )
            }
        }

        item { SectionHeader(title = "更新") }
        item {
            GroupCard {
                SettingRow(
                    title = "检查更新",
                    subtitle = "在 GitHub Releases 查看最新版本",
                    icon = Icons.TwoTone.Refresh,
                    onClick = { openUrl(context, RELEASES_URL) }
                )
                MuDivider(startIndent = 70.dp)
                SettingRow(
                    title = "下载最新版本",
                    subtitle = "跳转到 Release 页面下载 APK",
                    icon = Icons.TwoTone.CloudDownload,
                    onClick = { openUrl(context, RELEASES_URL) }
                )
            }
        }

        item { SectionHeader(title = "关于") }
        item {
            MuLingCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row2()
                    Text(
                        text = "LHM 只做本地镜像的解析与提取，不上传任何内容。\n\n" +
                            "镜像提取支持：文件系统 erofs / ext4 / fat32 / ntfs，" +
                            "分区表 GPT / MBR / EBR，容器 VHD / VHDX / sparse / LP super，" +
                            "打包 payload.bin / zip / tar / tar.gz / 7z，" +
                            "压缩流 bzip2 / lzma / lzma2 / xz。\n\n" +
                            "请仅对自己拥有合法访问权的镜像使用本工具。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(16.dp))
            GroupCard {
                SettingRow(
                    title = "界面来源",
                    subtitle = "MuLing-Tool（Jetpack Compose / Material 3）",
                    icon = Icons.TwoTone.Palette,
                    onClick = { openUrl(context, "https://github.com/muling0721/MuLing-Tool") }
                )
                MuDivider(startIndent = 70.dp)
                SettingRow(
                    title = "隐私",
                    subtitle = "无统计、无联网上报，仅解析时访问你提供的镜像地址",
                    icon = Icons.TwoTone.Lock
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun Row2() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconTile(icon = Icons.TwoTone.Info, size = 36.dp)
        Text(
            text = "功能说明",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
    Spacer(modifier = Modifier.height(12.dp))
}

@Composable
private fun rememberVersionName(): String {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "1.0.0" }
    }
}
