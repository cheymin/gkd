package li.songe.gkd.priv.dhizuku

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import li.songe.gkd.permission.PermissionStates
import li.songe.gkd.service.A11yService
import li.songe.gkd.ui.component.SettingItem
import li.songe.gkd.ui.style.titleItemPadding
import li.songe.gkd.util.toast

@Composable
fun DhizukuSection() {
    val scope = rememberCoroutineScope()
    val status by DhizukuApi.statusFlow.collectAsState()
    val writeSecureSettings by PermissionStates.writeSecureSettings.stateFlow.collectAsState()
    var authorizing by remember { mutableStateOf(false) }

    Text(
        text = "Dhizuku（设备所有者）",
        modifier = Modifier.titleItemPadding(),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )

    SettingItem(
        title = "Dhizuku 状态",
        subtitle = when (status) {
            DhizukuStatus.NotInstalled -> "未安装 Dhizuku"
            DhizukuStatus.NotActivated -> "Dhizuku 未激活为设备所有者"
            DhizukuStatus.NotAuthorized -> "已安装，待授权"
            DhizukuStatus.Authorized -> "已授权"
        },
        onClick = null,
        imageVector = null,
    )

    SettingItem(
        title = "写入安全设置权限",
        subtitle = if (writeSecureSettings) "已授予" else "未授予",
        onClick = null,
        imageVector = null,
    )

    val a11yRunning by A11yService.isRunning.collectAsState()
    SettingItem(
        title = "无障碍服务",
        subtitle = if (a11yRunning) "运行中" else "未运行",
        onClick = null,
        imageVector = null,
    )

    Spacer(modifier = Modifier.height(8.dp))

    Column(modifier = Modifier.titleItemPadding(showTop = false)) {
        if (status == DhizukuStatus.Authorized) {
            Button(
                onClick = {
                    if (authorizing) return@Button
                    authorizing = true
                    scope.launch {
                        val error = DhizukuApi.authorize()
                        authorizing = false
                        if (error == null) {
                            toast("Dhizuku 授权完成")
                        } else {
                            toast(error)
                        }
                    }
                },
                enabled = !authorizing,
            ) {
                Text(text = if (authorizing) "正在授权..." else "授予权限并启用无障碍")
            }
        } else {
            OutlinedButton(
                onClick = {
                    if (authorizing) return@OutlinedButton
                    authorizing = true
                    scope.launch {
                        val error = DhizukuApi.authorize()
                        authorizing = false
                        if (error == null) {
                            toast("Dhizuku 授权完成")
                        } else {
                            toast(error)
                        }
                    }
                },
                enabled = !authorizing,
            ) {
                Text(text = if (authorizing) "正在授权..." else "通过 Dhizuku 授权")
            }
        }
    }

    Spacer(modifier = Modifier.height(8.dp))

    SettingItem(
        title = "说明",
        subtitle = "Dhizuku 通过共享 DeviceOwner 权限，授权后可自动授予所需权限并启用无障碍服务，授权一次后持久生效。与 Shizuku/Root 的特权服务独立，不提供 shell 级保活。",
        onClick = null,
        imageVector = null,
    )
}
