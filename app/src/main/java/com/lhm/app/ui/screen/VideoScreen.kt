package com.lhm.app.ui.screen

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
import androidx.compose.material.icons.twotone.ContentCopy
import androidx.compose.material.icons.twotone.Link
import androidx.compose.material.icons.twotone.Movie
import androidx.compose.material.icons.twotone.OpenInBrowser
import androidx.compose.material.icons.twotone.PlayCircle
import androidx.compose.material.icons.twotone.VideoLibrary
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lhm.app.BiliParser
import com.lhm.app.ui.component.EmptyState
import com.lhm.app.ui.component.IconTile
import com.lhm.app.ui.component.MuDivider
import com.lhm.app.ui.component.MuLingCard
import com.lhm.app.ui.component.MuLingTextField
import com.lhm.app.ui.component.PageTitle
import com.lhm.app.ui.component.PrimaryButton
import com.lhm.app.ui.component.RemoteImage
import com.lhm.app.ui.component.SecondaryButton
import com.lhm.app.ui.component.SectionHeader
import com.lhm.app.ui.component.StatusPill
import com.lhm.app.ui.util.copyText
import com.lhm.app.ui.util.openUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VideoState {
    var input by mutableStateOf("")
    var loading by mutableStateOf(false)
    var status by mutableStateOf("输入 BV 号 / AV 号 / 视频链接开始解析")
    var info by mutableStateOf<BiliParser.VideoInfo?>(null)
    var play by mutableStateOf<BiliParser.PlayUrl?>(null)

    fun parse(scope: CoroutineScope) {
        val raw = input.trim()
        if (raw.isEmpty() || loading) return
        loading = true
        status = "解析中…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { BiliParser.getVideoInfo(raw) }.getOrNull()
            }
            loading = false
            if (result == null) {
                status = "解析失败：${BiliParser.lastError.ifBlank { "网络请求失败" }}"
            } else {
                info = result
                play = runCatching {
                    BiliParser.getPlayUrl(result.bvid, result.cid)
                }.getOrNull()
                status = "解析完成 · ${result.bvid}"
            }
        }
    }
}

@Composable
fun VideoScreen(
    topPadding: Dp,
    bottomPadding: Dp,
    state: VideoState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val info = state.info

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
                title = "视频处理",
                subtitle = "哔哩哔哩解析 · 直链获取"
            ) {
                IconTile(icon = Icons.TwoTone.VideoLibrary, size = 46.dp)
            }
        }

        item { SectionHeader(title = "视频解析") }
        item {
            MuLingCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MuLingTextField(
                        value = state.input,
                        onValueChange = { state.input = it },
                        placeholder = "BV 号 / AV 号 / 视频链接",
                        leadingIcon = Icons.TwoTone.Link,
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Go,
                        onImeAction = { state.parse(scope) }
                    )
                    PrimaryButton(
                        text = if (state.loading) "解析中…" else "解析",
                        loading = state.loading,
                        onClick = { state.parse(scope) }
                    )
                }
            }
        }

        item {
            Text(
                text = state.status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 12.dp)
            )
        }

        if (info != null) {
            item {
                MuLingCard {
                    Column(modifier = Modifier.padding(14.dp)) {
                        RemoteImage(
                            url = info.cover,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                            placeholder = Icons.TwoTone.Movie
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = info.title.ifBlank { info.bvid },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(text = info.bvid)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = buildString {
                                if (info.owner.isNotBlank()) append(info.owner).append(" · ")
                                append(BiliParser.formatDuration(info.duration))
                                if (info.pages.size > 1) append(" · ${info.pages.size} P")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (info.desc.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = info.desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        val playUrl = state.play?.videoUrl.orEmpty()
                        PrimaryButton(
                            text = "复制视频流地址",
                            icon = Icons.TwoTone.ContentCopy,
                            enabled = playUrl.isNotBlank(),
                            onClick = { copyText(context, "视频流地址", playUrl) }
                        )
                        if (playUrl.isNotBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            SecondaryButton(
                                text = "浏览器打开",
                                icon = Icons.TwoTone.OpenInBrowser,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { openUrl(context, playUrl) }
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        SecondaryButton(
                            text = "打开 B 站页面",
                            icon = Icons.TwoTone.PlayCircle,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                openUrl(
                                    context,
                                    "https://www.bilibili.com/video/${info.bvid}"
                                )
                            }
                        )
                    }
                }
            }

            if (info.pages.size > 1) {
                item { SectionHeader(title = "分P列表") }
                item {
                    MuLingCard {
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            info.pages.forEachIndexed { index, page ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StatusPill(text = "P${page.page}")
                                    Text(
                                        text = page.part.ifBlank { "第 ${page.page} 集" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                if (index != info.pages.lastIndex) MuDivider(startIndent = 16.dp)
                            }
                        }
                    }
                }
            }
        } else if (!state.loading && state.status.startsWith("解析失败")) {
            item {
                EmptyState(
                    icon = Icons.TwoTone.Movie,
                    title = "没有解析到视频",
                    subtitle = "检查一下 BV 号或链接，再试一次"
                )
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
}
