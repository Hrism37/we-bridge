package com.webridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(state: AppState, actions: Actions) {
    val s = state.settings
    var user by remember(s.steamUser) { mutableStateOf(s.steamUser) }
    var token by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScreenPadding),
    ) {
        Spacer(Modifier.height(22.dp))
        Text("设置", style = MaterialTheme.typography.headlineMedium)

        Spacer(Modifier.height(16.dp))
        SectionTitle("Steam 账号")
        BridgeCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("当前状态", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(3.dp))
                    Text(labelOf(state.steam), style = MaterialTheme.typography.titleMedium, color = toneOf(state.steam))
                }
                if (state.steam !is SteamState.Offline) {
                    TextButton(onClick = { actions.logout() }) { Text("退出") }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                "匿名能下公开作品；遇到需要授权的再登录。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = user,
                onValueChange = { user = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("账号名") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("refresh token") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                ),
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    if (user.isNotBlank() && token.isNotBlank()) actions.login(user, token)
                },
                enabled = !state.busy && user.isNotBlank() && token.isNotBlank(),
                shape = RoundedCornerShape(14.dp),
            ) { Text("登录") }

            Spacer(Modifier.height(8.dp))
            Text(
                "token 只存本机，不进备份，也不会推到仓库。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("下载")
        BridgeCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("并发分块", style = MaterialTheme.typography.bodyMedium)
                Text("${s.concurrency}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = s.concurrency.toFloat(),
                onValueChange = { v ->
                    actions.saveSettings(s.copy(concurrency = v.roundToInt().coerceIn(1, 8)))
                },
                valueRange = 1f..8f,
                steps = 6,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                ),
            )
            Text(
                "手机上 4 左右比较稳，太高反而抢带宽。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("自动化")
        BridgeCard {
            ToggleRow(
                title = "打包完自动导入",
                detail = "调起 Wallpaper Engine 的导入界面",
                checked = s.autoImport,
            ) { actions.saveSettings(s.copy(autoImport = it)) }

            ToggleRow(
                title = "保留原始文件",
                detail = "关闭后下载完就删，只留 MPKG",
                checked = s.keepSource,
            ) { actions.saveSettings(s.copy(keepSource = it)) }
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("存储")
        BridgeCard {
            KeyValue("输出目录", "DSH/WEBridge")
            KeyValue("临时缓存", bytes(state.cacheBytes))
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { actions.clearCache() },
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                ) { Text("清空缓存") }
                Button(
                    onClick = { actions.refresh() },
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) { Text("重新检测") }
            }
        }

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

@Composable
private fun ToggleRow(
    title: String,
    detail: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(2.dp))
            Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.surface,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}
