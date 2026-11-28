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
import androidx.compose.material.icons.twotone.Collections
import androidx.compose.material.icons.twotone.ContentCopy
import androidx.compose.material.icons.twotone.Link
import androidx.compose.material.icons.twotone.Movie
import androidx.compose.material.icons.twotone.OpenInBrowser
import androidx.compose.material.icons.twotone.SmartDisplay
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
import com.lhm.app.ShortVideoApi
import com.lhm.app.ui.component.EmptyState
import com.lhm.app.ui.component.IconTile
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

class ShortVideoState {
    var input by mutableStateOf("")
    var loading by mutableStateOf(false)
    var status by mutableStateOf("支持抖音 / 快手分享链接，解析后可复制无水印直链")
    var result by mutableStateOf<ShortVideoApi.Result?>(null)

    fun parse(scope: CoroutineScope) {
        val raw = input.trim()
        if (raw.isEmpty() || loading) return
        loading = true
        status = "解析中…"
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching { ShortVideoApi.parse(raw) }.getOrNull()
            }
            loading = false
            if (parsed == null) {
                result = null
                status = "解析失败：${ShortVideoApi.lastError.ifBlank { "网络请求失败" }}"
            } else {
                result = parsed
                status = "解析完成 · ${parsed.platform.label}"
            }
        }
    }
}

@Composable
fun ShortVideoScreen(
    topPadding: Dp,
    bottomPadding: Dp,
    state: ShortVideoState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val result = state.result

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
                title = "短视频",
                subtitle = "抖音 / 快手 · 无水印直链"
            ) {
                IconTile(icon = Icons.TwoTone.SmartDisplay, size = 46.dp)
            }
        }

        item { SectionHeader(title = "短视频解析") }
        item {
            MuLingCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MuLingTextField(
                        value = state.input,
                        onValueChange = { state.input = it },
                        placeholder = "粘贴分享链接",
                        leadingIcon = Icons.TwoTone.Link,
                        singleLine = false,
                        keyboardType = KeyboardType.Uri,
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

        if (result != null) {
            item {
                MuLingCard {
                    Column(modifier = Modifier.padding(14.dp)) {
                        RemoteImage(
                            url = result.cover,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                            placeholder = Icons.TwoTone.Movie
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = result.title.ifBlank { "无标题" },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(text = result.platform.label)
                        }
                        if (result.author.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = result.author,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        if (result.videoUrl != null) {
                            PrimaryButton(
                                text = "复制无水印直链",
                                icon = Icons.TwoTone.ContentCopy,
                                onClick = {
                                    copyText(context, "无水印直链", result.videoUrl.orEmpty())
                                }
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            SecondaryButton(
                                text = "浏览器打开",
                                icon = Icons.TwoTone.OpenInBrowser,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { openUrl(context, result.videoUrl.orEmpty()) }
                            )
                        } else if (result.images.isNotEmpty()) {
                            PrimaryButton(
                                text = "复制首张图片直链",
                                icon = Icons.TwoTone.ContentCopy,
                                onClick = {
                                    copyText(context, "图片直链", result.images.first())
                                }
                            )
                            Text(
                                text = "这是一个图集，共 ${result.images.size} 张",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 10.dp)
                            )
                        }
                    }
                }
            }
        } else if (!state.loading && state.status.startsWith("解析失败")) {
            item {
                EmptyState(
                    icon = Icons.TwoTone.Collections,
                    title = "没有解析到内容",
                    subtitle = "确认是抖音或快手的分享链接，再试一次"
                )
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
}
