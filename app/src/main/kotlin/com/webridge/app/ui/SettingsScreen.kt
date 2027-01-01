package com.webridge.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(state: AppState, actions: Actions) {
    val s = state.settings
    val padding = LocalScreenPadding.current
    val enabled = !state.busy
    var user by remember(s.steamUser) { mutableStateOf(s.steamUser) }
    var token by remember { mutableStateOf("") }
    var proxyInput by remember(s.proxyUrl) { mutableStateOf(s.proxyUrl) }
    var concurrency by remember(s.concurrency) { mutableFloatStateOf(s.concurrency.toFloat().coerceIn(1f, 8f)) }

    Box(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = padding),
        ) {
            Spacer(Modifier.height(20.dp))
            Text(
                "设置",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )

            // ------------------------------------------------------------ Steam 登录
            Spacer(Modifier.height(16.dp))
            SectionTitle("Steam 登录")
            BridgeCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "当前状态",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(toneOf(state.steam)),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(labelOf(state.steam), style = MaterialTheme.typography.titleMedium)
                        }
                        if (state.steam is SteamState.Failed) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "失败原因：${(state.steam as SteamState.Failed).reason}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    if (state.steam !is SteamState.Offline) {
                        TextButton(onClick = { actions.logout() }, enabled = enabled) { Text("退出") }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    "下载工坊作品需要用拥有 Wallpaper Engine 的 Steam 账号登录。推荐用 Steam 手机 App 扫码：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))

                Button(
                    onClick = { actions.startQrLogin() },
                    enabled = enabled && state.qr !is QrLoginState.Starting,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when (state.qr) {
                            is QrLoginState.Starting -> "正在获取二维码…"
                            is QrLoginState.Waiting -> "重新生成二维码"
                            else -> "扫码登录"
                        },
                    )
                }
                when (val qr = state.qr) {
                    is QrLoginState.Starting -> {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "正在向 Steam 申请二维码…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    is QrLoginState.Waiting -> {
                        Spacer(Modifier.height(12.dp))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            QrCode(qr.url, Modifier.size(260.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "用 Steam 手机 App 扫一扫，并在手机上确认登录（二维码约 5 分钟内有效）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { actions.cancelQrLogin() }) { Text("取消扫码") }
                    }
                    is QrLoginState.Failed -> {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "扫码登录失败：${qr.reason}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { actions.startQrLogin() }) { Text("重试") }
                    }
                    else -> Unit
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(10.dp))
                Text(
                    "手动登录（备用）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))

                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    placeholder = { Text("账号名") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    placeholder = { Text("refresh token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        if (user.isNotBlank() && token.isNotBlank()) {
                            actions.login(user.trim(), token.trim())
                        }
                    },
                    enabled = enabled && user.isNotBlank() && token.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(if (state.steam is SteamState.Connecting) "连接中…" else "登录") }

                Spacer(Modifier.height(8.dp))
                Text(
                    "token 只存本机，不进备份，也不会推到仓库。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ------------------------------------------------------------ 下载
            Spacer(Modifier.height(16.dp))
            SectionTitle("下载")
            BridgeCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("并发分块", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${concurrency.roundToInt()}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = concurrency,
                    onValueChange = { concurrency = it.coerceIn(1f, 8f) },
                    onValueChangeFinished = {
                        actions.saveSettings(
                            state.settings.copy(
                                concurrency = concurrency.roundToInt().coerceIn(1, 8),
                            ),
                        )
                    },
                    enabled = enabled,
                    valueRange = 1f..8f,
                    steps = 6,
                    modifier = Modifier.semantics {
                        contentDescription = "并发分块"
                        stateDescription = "${concurrency.roundToInt()}"
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                )
                Text(
                    "手机上 4 左右比较稳，太高反而抢带宽。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ------------------------------------------------------------ 网络加速
            Spacer(Modifier.height(16.dp))
            SectionTitle("网络加速")
            BridgeCard {
                val proxyTrimmed = proxyInput.trim()
                val proxyValid = proxyTrimmed.isEmpty() ||
                    proxyTrimmed.startsWith("http://") ||
                    proxyTrimmed.startsWith("https://") ||
                    proxyTrimmed.startsWith("socks5://") ||
                    proxyTrimmed.startsWith("socks5h://")

                ToggleRow(
                    title = "内置网络加速（本地反代）",
                    detail = "本机反代接管 App 流量：Steam 域名走 DoH 优选 IP 逐个直连，连接失败自动回退",
                    checked = s.accelerate,
                    enabled = enabled,
                ) { actions.saveSettings(state.settings.copy(accelerate = it)) }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 10.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )

                Text("代理地址", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = proxyInput,
                    onValueChange = { proxyInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    placeholder = { Text("例如 http://127.0.0.1:7890 或 socks5://127.0.0.1:1080") },
                    singleLine = true,
                    isError = !proxyValid,
                    supportingText = {
                        Text(
                            if (proxyValid) {
                                "留空=本地反代直连；HTTP 走 CONNECT 隧道，socks5:// 走域名转发（可带 user:pass）"
                            } else {
                                "代理地址需以 http://、https://、socks5:// 或 socks5h:// 开头"
                            },
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (proxyTrimmed == s.proxyUrl) "代理配置已保存" else "有未保存的修改",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            actions.saveSettings(state.settings.copy(proxyUrl = proxyTrimmed))
                        },
                        enabled = enabled && proxyValid && proxyTrimmed != state.settings.proxyUrl,
                        shape = RoundedCornerShape(13.dp),
                    ) { Text("保存代理") }
                }
            }

            // ------------------------------------------------------------ 保活与退出
            Spacer(Modifier.height(16.dp))
            SectionTitle("保活与退出")
            BridgeCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val shizukuTone = when (state.shizuku) {
                        ShizukuState.READY -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Icon(
                        imageVector = if (state.shizuku == ShizukuState.READY) {
                            Icons.Outlined.CheckCircle
                        } else {
                            Icons.Outlined.ErrorOutline
                        },
                        contentDescription = null,
                        tint = shizukuTone,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when (state.shizuku) {
                                ShizukuState.UNAVAILABLE -> "未检测到 Shizuku"
                                ShizukuState.NEED_PERMISSION -> "需要 Shizuku 授权"
                                ShizukuState.READY -> "Shizuku 已就绪"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (state.shizuku != ShizukuState.READY) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "保活与自动退出依赖 Shizuku 授权",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (state.shizuku == ShizukuState.NEED_PERMISSION) {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { actions.requestShizukuPermission() },
                        enabled = enabled,
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    ) { Text("点击授权 Shizuku") }
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(4.dp))

                ToggleRow(
                    title = "后台强制保活",
                    detail = "开启后由 Shizuku 保持后台；所有任务完成后 1 分钟不在前台或小窗时自动退出进程。关闭则不执行 Shizuku 保活，也不自动退出。",
                    checked = s.keepAlive,
                    enabled = enabled,
                ) { actions.saveSettings(state.settings.copy(keepAlive = it)) }
            }

            // ------------------------------------------------------------ 自动化
            Spacer(Modifier.height(16.dp))
            SectionTitle("自动化")
            BridgeCard {
                ToggleRow(
                    title = "打包完自动导入",
                    detail = "调起 Wallpaper Engine 的导入界面",
                    checked = s.autoImport,
                    enabled = enabled,
                ) { actions.saveSettings(state.settings.copy(autoImport = it)) }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                ToggleRow(
                    title = "保留原始文件",
                    detail = "关闭后下载完就删，只留 MPKG",
                    checked = s.keepSource,
                    enabled = enabled,
                ) { actions.saveSettings(state.settings.copy(keepSource = it)) }
            }

            // ------------------------------------------------------------ 存储
            Spacer(Modifier.height(16.dp))
            SectionTitle("存储")
            BridgeCard {
                KeyValue("输出目录", "DSH/WEBridge")
                KeyValue("临时缓存", bytes(state.cacheBytes))
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { actions.clearCache() },
                        enabled = enabled,
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    ) { Text("清空缓存") }
                    Button(
                        onClick = { actions.refresh() },
                        enabled = enabled,
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    ) { Text("重新检测") }
                }
            }

            // ------------------------------------------------------------ 关于
            Spacer(Modifier.height(16.dp))
            SectionTitle("关于")
            BridgeCard {
                KeyValue("版本", "0.1.0")
                KeyValue("WE 客户端", if (state.we == WeState.INSTALLED) "已安装" else "未检测到")
                Spacer(Modifier.height(6.dp))
                Text(
                    "只处理你自己库里的作品，不提供公开下载源。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .padding(vertical = 6.dp)
            .alpha(if (enabled) 1f else 0.5f),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline,
            ),
        )
    }
}


@Composable
private fun QrCode(url: String, modifier: Modifier = Modifier) {
    val bitmap = remember(url) { runCatching { qrBitmap(url) }.getOrNull() }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Steam 登录二维码",
            modifier = modifier.background(Color.White).padding(8.dp),
        )
    } else {
        Text("二维码生成失败，请重试", color = MaterialTheme.colorScheme.error)
    }
}

private fun qrBitmap(text: String, size: Int = 720): Bitmap {
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        val row = y * size
        for (x in 0 until size) {
            pixels[row + x] = if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
