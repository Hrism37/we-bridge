package com.webridge.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun LibraryScreen(state: AppState, actions: Actions) {
    val padding = LocalScreenPadding.current
    if (state.wallpapers.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = padding)) {
            Spacer(Modifier.height(20.dp))
            EmptyHint("还没有作品", "回首页粘一条工坊链接")
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            start = padding,
            end = padding,
            top = 18.dp,
            bottom = 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "作品库",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    "${state.wallpapers.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(items = state.wallpapers, key = { it.id }) { w ->
            WallpaperRow(w, actions, enabled = !state.busy)
        }
    }
}

@Composable
private fun WallpaperRow(w: Wallpaper, actions: Actions, enabled: Boolean) {
    val busy = w.stage == Stage.DOWNLOADING || w.stage == Stage.PACKAGING

    BridgeCard(modifier = Modifier.animateContentSize(tween(220))) {
        Row(verticalAlignment = Alignment.Top) {
            Cover(w.id, w.title, w.kind)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = w.title.ifBlank { "作品 ${w.id}" },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = buildString {
                        append(kindLabel(w.kind))
                        if (w.bytesTotal > 0) append(" · ").append(bytes(w.bytesTotal))
                        if (w.stage == Stage.READY) append(" · ").append(stageLabel(w))
                        if (w.stage == Stage.READY && w.kind == Kind.SCENE) append(" · 暂不支持在 App 内渲染")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        when {
            w.stage == Stage.FAILED -> {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "失败：${w.error ?: "未知错误"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            busy -> {
                Spacer(Modifier.height(12.dp))
                BridgeProgress(
                    fraction = if (w.stage == Stage.PACKAGING) w.progress else w.fraction,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(7.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stageLabel(w),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (w.stage == Stage.DOWNLOADING) {
                            buildString {
                                append(speed(w.speed))
                                val e = eta(w.etaSeconds)
                                if (e.isNotBlank()) append(" · ").append(e)
                            }
                        } else {
                            "打包中"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (w.stage) {
                Stage.IDLE, Stage.QUEUED -> PrimaryAction("下载", Icons.Outlined.Download, enabled = enabled) {
                    actions.download(w.id)
                }

                Stage.DOWNLOADING, Stage.PACKAGING -> {
                    TextButton(onClick = { actions.cancel(w.id) }, enabled = enabled) {
                        Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("取消")
                    }
                }

                Stage.READY -> {
                    if (w.kind == Kind.VIDEO || w.kind == Kind.WEB) {
                        PrimaryAction(
                            text = "播放",
                            icon = Icons.Outlined.PlayArrow,
                            enabled = enabled,
                        ) { actions.play(w.id) }
                    }
                    TextButton(onClick = { actions.export(w.id) }, enabled = enabled) {
                        Icon(Icons.Outlined.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("导出")
                    }
                }

                Stage.FAILED -> {
                    PrimaryAction("重试", Icons.Outlined.Refresh, enabled = enabled) {
                        actions.download(w.id)
                    }
                    TextButton(onClick = { actions.repackage(w.id) }, enabled = enabled) { Text("只重新打包") }
                }
            }

            Spacer(Modifier.weight(1f))

            IconButton(onClick = { actions.delete(w.id) }, enabled = enabled) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = "删除",
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = w.stage == Stage.READY && w.mpkg != null,
            enter = fadeIn(tween(240)) + expandVertically(tween(240)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(120)),
        ) {
            Column(Modifier.padding(top = 8.dp)) {
                KeyValue("文件", w.mpkg?.name ?: "")
                KeyValue("大小", bytes(w.mpkg?.length() ?: 0L))
            }
        }
    }
}

@Composable
private fun PrimaryAction(
    text: String,
    icon: ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(13.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}
