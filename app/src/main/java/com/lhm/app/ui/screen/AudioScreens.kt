package com.lhm.app.ui.screen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.GraphicEq
import androidx.compose.material.icons.twotone.MusicNote
import androidx.compose.material.icons.twotone.Search
import androidx.compose.material.icons.twotone.Transform
import androidx.compose.material.icons.twotone.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lhm.app.ui.component.ChoiceChips
import com.lhm.app.ui.component.EmptyState
import com.lhm.app.ui.component.GroupCard
import com.lhm.app.ui.component.IconTile
import com.lhm.app.ui.component.MuDivider
import com.lhm.app.ui.component.MuLingCard
import com.lhm.app.ui.component.MuLingTextField
import com.lhm.app.ui.component.PageTitle
import com.lhm.app.ui.component.PrimaryButton
import com.lhm.app.ui.component.SecondaryButton
import com.lhm.app.ui.component.SectionHeader
import com.lhm.app.ui.component.SettingRow
import com.lhm.app.ui.component.StatusPill
import com.lhm.app.ui.component.SubPageHeader
import com.lhm.app.ui.util.toast

// ==================== 音频菜单 ====================

@Composable
fun AudioMenuScreen(
    topPadding: Dp,
    bottomPadding: Dp,
    onOpenParse: () -> Unit,
    onOpenConvert: () -> Unit,
    onOpenNetease: () -> Unit
) {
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
                title = "音频处理",
                subtitle = "NCM 解密 · 格式转换 · 在线解析"
            ) {
                IconTile(icon = Icons.TwoTone.GraphicEq, size = 46.dp)
            }
        }

        item { SectionHeader(title = "工具") }
        item {
            GroupCard {
                SettingRow(
                    title = "音频解析",
                    subtitle = "网易云 NCM 格式解密",
                    icon = Icons.TwoTone.MusicNote,
                    onClick = onOpenParse
                )
                MuDivider(startIndent = 70.dp)
                SettingRow(
                    title = "音频转换",
                    subtitle = "任意格式互转，支持码率选择",
                    icon = Icons.TwoTone.Transform,
                    onClick = onOpenConvert
                )
                MuDivider(startIndent = 70.dp)
                SettingRow(
                    title = "网易云歌曲解析",
                    subtitle = "在线搜索 / 试听 / 复制直链 / 下载",
                    icon = Icons.TwoTone.Search,
                    onClick = onOpenNetease
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(16.dp))
            MuLingCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "提示",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "音频相关的解密与转换内核尚未接入，这三页目前是界面预览；" +
                            "镜像提取页已经是完整功能。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

// ==================== NCM 解密 ====================

@Composable
fun AudioParseScreen(topPadding: Dp, bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val files = remember { mutableStateListOf<String>() }

    val pickFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            files.clear()
            files.addAll(uris.map { it.lastPathSegment ?: it.toString() })
        }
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
        item { SubPageHeader("音频解析", onBack, subtitle = "网易云 NCM 解密") }

        item { SectionHeader(title = "文件") }
        item {
            MuLingCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SecondaryButton(
                        text = "选择 NCM 文件",
                        icon = Icons.TwoTone.MusicNote,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { pickFiles.launch(arrayOf("*/*")) }
                    )
                    if (files.isEmpty()) {
                        Text(
                            text = "尚未选择文件",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        files.forEach { name ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatusPill(text = "NCM")
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(12.dp))
            PrimaryButton(
                text = "开始解密",
                enabled = files.isNotEmpty(),
                onClick = { toast(context, "解密内核尚未接入（当前为界面预览）") }
            )
        }
    }
}

// ==================== 音频转换 ====================

@Composable
fun AudioConvertScreen(topPadding: Dp, bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val formats = listOf("MP3", "FLAC", "WAV", "AAC", "M4A", "OGG", "OPUS")
    val bitrates = listOf("128 kbps", "192 kbps", "320 kbps", "无损")
    var formatIndex by remember { mutableIntStateOf(0) }
    var bitrateIndex by remember { mutableIntStateOf(2) }
    var fileName by remember { mutableStateOf<String?>(null) }

    val pickFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) fileName = uri.lastPathSegment ?: uri.toString()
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
        item { SubPageHeader("音频转换", onBack, subtitle = "任意格式互转") }

        item { SectionHeader(title = "源文件") }
        item {
            MuLingCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SecondaryButton(
                        text = "选择音频文件",
                        icon = Icons.TwoTone.Tune,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { pickFile.launch(arrayOf("audio/*")) }
                    )
                    Text(
                        text = fileName ?: "未选择文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item { SectionHeader(title = "输出格式") }
        item {
            MuLingCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    ChoiceChips(
                        options = formats,
                        selectedIndex = formatIndex,
                        onSelect = { formatIndex = it }
                    )
                }
            }
        }

        item { SectionHeader(title = "码率") }
        item {
            MuLingCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    ChoiceChips(
                        options = bitrates,
                        selectedIndex = bitrateIndex,
                        onSelect = { bitrateIndex = it }
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(16.dp))
            PrimaryButton(
                text = "开始转换",
                enabled = fileName != null,
                onClick = {
                    toast(
                        context,
                        "转换内核尚未接入（${formats[formatIndex]} · ${bitrates[bitrateIndex]}）"
                    )
                }
            )
        }
    }
}

// ==================== 网易云歌曲解析 ====================

@Composable
fun NeteaseScreen(topPadding: Dp, bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    var keyword by remember { mutableStateOf("") }
    var searched by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topPadding + 4.dp,
            bottom = bottomPadding
        )
    ) {
        item { SubPageHeader("网易云歌曲解析", onBack, subtitle = "搜索 / 试听 / 直链") }

        item { SectionHeader(title = "搜索") }
        item {
            MuLingCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MuLingTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        placeholder = "搜索歌曲 / 歌手，例如：晴天",
                        leadingIcon = Icons.TwoTone.Search,
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Search,
                        onImeAction = {
                            searched = true
                            toast(context, "搜索接口尚未接入（当前为界面预览）")
                        }
                    )
                    PrimaryButton(
                        text = "搜索",
                        icon = Icons.TwoTone.Search,
                        enabled = keyword.isNotBlank(),
                        onClick = {
                            searched = true
                            toast(context, "搜索接口尚未接入（当前为界面预览）")
                        }
                    )
                }
            }
        }

        item {
            if (searched) {
                EmptyState(
                    icon = Icons.TwoTone.Search,
                    title = "这里还没有搜索结果",
                    subtitle = "接入网易云接口后，结果会以列表形式显示在这里"
                )
            } else {
                Text(
                    text = "输入关键词开始搜索，点击结果试听，长按查看更多",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp)
                )
            }
        }
    }
}
