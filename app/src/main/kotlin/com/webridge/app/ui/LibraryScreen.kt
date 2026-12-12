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
import androidx.compose.material.icons.outlined.Download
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
import androidx.compose.ui.unit.dp

@Composable
fun LibraryScreen(state: AppState, actions: Actions) {
    if (state.wallpapers.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding)) {
            Spacer(Modifier.height(60.dp))
            EmptyHint("还没有作品", "回首页粘一条工坊链接")
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = ScreenPadding,
            end = ScreenPadding,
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
                Text("作品库", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "${state.wallpapers.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(items = state.wallpapers, key = { it.id }) { w ->
            WallpaperRow(w, actions)
        }
    }
}

@Composable
private fun WallpaperRow(w: Wallpaper, actions: Actions) {
    val busy = w.stage == Stage.DOWNLOADING || w.stage == Stage.PACKAGING

    BridgeCard(modifier = Modifier.animateContentSize(tween(220))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cover(w.id, w.title, w.kind)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = w.title.ifBlank { "作品 ${w.id}" },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = kindLabel(w.kind),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (w.bytesTotal > 0) {
                        Text(
                            text = " · ${bytes(w.bytesTotal)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (busy || w.stage == Stage.FAILED) {
            Spacer(Modifier.height(12.dp))
            if (w.stage == Stage.FAILED) {
                Text(
                    text = w.error ?: "失败",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                BridgeProgress(
                    fraction = if (w.stage == Stage.PACKAGING) w.progress else w.fraction,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(7.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stageLabel(w),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = buildString {
                            if (w.stage == Stage.DOWNLOADING) {
                                append(speed(w.speed))
                                val e = eta(w.etaSeconds)
                                if (e.isNotBlank()) append(" · ").append(e)
                            } else {
                                append("打包")
                            }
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (w.stage) {
                Stage.IDLE, Stage.QUEUED -> PrimaryAction("下载", Icons.Outlined.Download) {
                    actions.download(w.id)
                }

                Stage.DOWNLOADING, Stage.PACKAGING -> {
                    TextButton(onClick = { actions.cancel(w.id) }) {
                        Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("取消")
                    }
                }

                Stage.READY -> {
                    PrimaryAction(
                        text = if (w.imported) "再次导入" else "导入 WE",
                        icon = Icons.Outlined.PlayArrow,
                    ) { actions.importToWe(w.id) }
                    TextButton(onClick = { actions.export(w.id) }) {
                        Icon(Icons.Outlined.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("导出")
                    }
                }

                Stage.FAILED -> {
                    PrimaryAction("重试", Icons.Outlined.Refresh) { actions.download(w.id) }
                    TextButton(onClick = { actions.repackage(w.id) }) { Text("只重新打包") }
                }
            }

            Spacer(Modifier.weight(1f))

            IconButton(onClick = { actions.delete(w.id) }) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(18.dp),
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
private fun PrimaryAction(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(13.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}
