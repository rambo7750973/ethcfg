@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ethcfg.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ethcfg.app.channel.ChannelState
import com.ethcfg.app.channel.ChannelStatus
import com.ethcfg.app.channel.PersistenceLevel
import com.ethcfg.app.domain.ApplyOutcome
import com.ethcfg.app.domain.ApplyStatus
import com.ethcfg.app.domain.ChannelAttempt
import com.ethcfg.app.domain.ConfigProfile
import com.ethcfg.app.domain.ConfigSource
import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.FieldIssue
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpField
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.shell.ShizukuShell
import com.ethcfg.app.shell.ShizukuState
import com.ethcfg.app.ui.theme.EthCfgTheme

private val TABS = listOf("网卡", "档案", "通道", "诊断")

@Composable
fun AppRoot(viewModel: AppViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    state.message?.let { message ->
        AlertDialog(
            onDismissRequest = { viewModel.clearMessage() },
            confirmButton = {
                TextButton(onClick = { viewModel.clearMessage() }) { Text("知道了") }
            },
            text = { Text(message) },
        )
    }

    if (state.pendingWarning.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissWarning() },
            title = { Text("确认配置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.pendingWarning.forEach { issue ->
                        Text("· ${issue.message}")
                    }
                    Text("仍然继续应用吗？")
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmWarningAndApply() }) { Text("继续应用") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissWarning() }) { Text("取消") }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text("有线网卡配置", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TABS.forEachIndexed { index, label ->
                FilterChip(
                    selected = state.tab == index,
                    onClick = { viewModel.selectTab(index) },
                    label = { Text(label) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Box(modifier = Modifier.fillMaxSize()) {
            when (state.tab) {
                0 -> OverviewTab(state, viewModel)
                1 -> ProfilesTab(state, viewModel)
                2 -> ChannelsTab(state, viewModel)
                else -> DiagnosticsTab(state, viewModel, clipboard, context)
            }
        }
    }
}

// ---------------------------------------------------------------- 网卡页

@Composable
private fun OverviewTab(state: UiState, viewModel: AppViewModel) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("网卡") }
        item {
            InterfaceChips(
                interfaces = state.interfaces,
                selected = state.selectedInterface,
                onSelect = viewModel::selectInterface,
                onRefresh = viewModel::refresh,
            )
        }
        item {
            Text(
                "手机直连电脑时，两端要设为同网段、不同 IP（例如手机 192.168.10.2/24，电脑 192.168.10.1/24）。本应用只配置手机端；本地直连测试通常不需要网关和 DNS。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        state.selectedSnapshot?.let { snapshot ->
            item { SnapshotCard(snapshot) }
        }
        item { SectionTitle("目标配置") }
        item {
            PlanField(
                value = state.plan.address,
                onValueChange = viewModel::updateAddress,
                label = "IP 地址",
                issues = issuesFor(state, IpField.ADDRESS),
            )
        }
        item {
            PlanField(
                value = state.prefixInput,
                onValueChange = viewModel::updatePrefix,
                label = "前缀长度（0-32）",
                issues = issuesFor(state, IpField.PREFIX),
                keyboardType = KeyboardType.Number,
            )
        }
        item {
            PlanField(
                value = state.plan.gateway,
                onValueChange = viewModel::updateGateway,
                label = "网关（可留空）",
                issues = issuesFor(state, IpField.GATEWAY),
            )
        }
        item {
            PlanField(
                value = state.dnsInput,
                onValueChange = viewModel::updateDns,
                label = "DNS（逗号分隔，可留空）",
                issues = issuesFor(state, IpField.DNS),
            )
        }
        if (state.planIssues.isNotEmpty()) {
            item { IssueList(state) }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = viewModel::requestApply,
                    enabled = !state.busy && state.selectedInterface != null,
                ) {
                    Text(if (state.busy) "执行中…" else "应用配置")
                }
                OutlinedButton(
                    onClick = viewModel::restoreDhcp,
                    enabled = !state.busy && state.selectedInterface != null,
                ) {
                    Text("恢复 DHCP")
                }
            }
        }
        state.outcome?.let { outcome ->
            item {
                OutcomeCard(
                    outcome = outcome,
                    statuses = state.channelStatuses,
                    onOpenSystemSettings = { viewModel.openSystemSettings() },
                )
            }
        }
    }
}

@Composable
private fun InterfaceChips(
    interfaces: List<InterfaceSnapshot>,
    selected: String?,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    if (interfaces.isEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("未检测到有线网卡。请插入 USB-C 网卡，并确认手机支持通过 OTG 连接以太网。")
            OutlinedButton(onClick = onRefresh) { Text("重新扫描") }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(interfaces, key = { it.name }) { snapshot ->
                FilterChip(
                    selected = snapshot.name == selected,
                    onClick = { onSelect(snapshot.name) },
                    label = { Text(snapshot.name) },
                )
            }
        }
        OutlinedButton(onClick = onRefresh) { Text("重新扫描") }
    }
}

@Composable
private fun SnapshotCard(snapshot: InterfaceSnapshot) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(snapshot.name, style = MaterialTheme.typography.titleMedium)
            if (snapshot.readError != null) {
                Text(
                    "读取失败：${snapshot.readError}",
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Text(if (snapshot.isUp) "链路：已连通" else "链路：未连通")
                Text(
                    if (snapshot.ipv4 != null) {
                        "地址：${snapshot.ipv4}/${snapshot.prefixLength}"
                    } else {
                        "地址：无 IPv4"
                    },
                )
                Text("网关：${snapshot.gateway ?: "未知"}")
                Text("DNS：${if (snapshot.dns.isEmpty()) "未知" else snapshot.dns.joinToString(", ")}")
                Text("来源：${sourceLabel(snapshot.source)}")
                Text("MAC：${snapshot.macAddress ?: "未知"}")
            }
        }
    }
}

@Composable
private fun IssueList(state: UiState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (issue in state.planIssues) {
                val prefix = if (issue.isWarning) "提醒" else "错误"
                Text(
                    "$prefix：${issue.message}",
                    color = if (issue.isWarning) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
        }
    }
}

@Composable
private fun OutcomeCard(
    outcome: ApplyOutcome,
    statuses: List<ChannelStatus>,
    onOpenSystemSettings: () -> Unit,
) {
    val persistence = statuses.firstOrNull { it.id == outcome.channelId }?.persistence
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("结果：${statusLabel(outcome.status)}", style = MaterialTheme.typography.titleMedium)
            if (outcome.message.isNotBlank()) Text(outcome.message)
            outcome.channelLabel?.let { Text("通道：$it") }
            if (persistence != null) Text("持久性：${persistence.label}")
            outcome.observed?.let { observed ->
                Text("读回地址：${observed.ipv4 ?: "无"}/${observed.prefixLength}")
            }
            outcome.failure?.let { failure -> Text("失败原因：${failure.advice}") }
            if (outcome.failure == FailureKind.PERMISSION_DENIED) {
                OutlinedButton(onClick = onOpenSystemSettings) {
                    Text("尝试系统以太网设置")
                }
            }
            outcome.rollbackNote?.let { note -> Text("回滚：$note") }
            if (outcome.attempts.isNotEmpty()) {
                HorizontalDivider()
                for (attempt in outcome.attempts) {
                    Text(
                        "· ${attempt.channelLabel}：${attempt.failure?.name ?: "命令成功"}" +
                            if (attempt.detail.isNullOrBlank()) "" else "（${attempt.detail}）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 档案页

@Composable
private fun ProfilesTab(state: UiState, viewModel: AppViewModel) {
    var showSaveDialog by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf("") }
    var editingProfile by remember { mutableStateOf<ConfigProfile?>(null) }

    editingProfile?.let { profile ->
        EditProfileDialog(
            profile = profile,
            onDismiss = { editingProfile = null },
            onSave = { name, plan ->
                viewModel.updateProfile(profile.id, name, plan)
                editingProfile = null
            },
        )
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("保存当前配置为档案") },
            text = {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("档案名称") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.saveProfile(nameInput)
                    nameInput = ""
                    showSaveDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("取消") }
            },
        )
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Button(onClick = { showSaveDialog = true }) { Text("保存当前配置") }
        }
        if (state.profiles.isEmpty()) {
            item { Text("还没有档案。先在网卡页填好配置，再回来保存。") }
        }
        items(state.profiles, key = { it.id }) { profile ->
            ProfileRow(profile, viewModel, onEdit = { editingProfile = profile })
        }
    }
}

@Composable
private fun EditProfileDialog(
    profile: ConfigProfile,
    onDismiss: () -> Unit,
    onSave: (String, IpPlan) -> Unit,
) {
    var name by remember(profile.id) { mutableStateOf(profile.name) }
    var address by remember(profile.id) { mutableStateOf(profile.address) }
    var prefixInput by remember(profile.id) { mutableStateOf(profile.prefixLength.toString()) }
    var gateway by remember(profile.id) { mutableStateOf(profile.gateway) }
    var dnsInput by remember(profile.id) { mutableStateOf(profile.dns.joinToString(",")) }

    val plan = IpPlan(
        address = address,
        prefixLength = prefixInput.toIntOrNull() ?: -1,
        gateway = gateway,
        dns = dnsInput.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() },
    )
    val issues = plan.validate()
    val blocking = issues.filter { !it.isWarning }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑档案") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("档案名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                PlanField(
                    value = address,
                    onValueChange = { address = it },
                    label = "IP 地址",
                    issues = issues.filter { it.field == IpField.ADDRESS },
                )
                PlanField(
                    value = prefixInput,
                    onValueChange = { prefixInput = it },
                    label = "前缀长度（0-32）",
                    issues = issues.filter { it.field == IpField.PREFIX },
                    keyboardType = KeyboardType.Number,
                )
                PlanField(
                    value = gateway,
                    onValueChange = { gateway = it },
                    label = "网关（可留空）",
                    issues = issues.filter { it.field == IpField.GATEWAY },
                )
                PlanField(
                    value = dnsInput,
                    onValueChange = { dnsInput = it },
                    label = "DNS（逗号分隔，可留空）",
                    issues = issues.filter { it.field == IpField.DNS },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name, plan) },
                enabled = blocking.isEmpty(),
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun ProfileRow(
    profile: ConfigProfile,
    viewModel: AppViewModel,
    onEdit: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(profile.name, style = MaterialTheme.typography.titleSmall)
            Text("${profile.address}/${profile.prefixLength}  网关 ${profile.gateway.ifEmpty { "无" }}")
            if (profile.dns.isNotEmpty()) {
                Text("DNS ${profile.dns.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { viewModel.applyProfile(profile.id) }) { Text("应用到当前网卡") }
                OutlinedButton(onClick = onEdit) { Text("编辑") }
                OutlinedButton(onClick = { viewModel.deleteProfile(profile.id) }) { Text("删除") }
            }
            Text(
                "删除档案不会改变接口当前已生效的配置。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

// ---------------------------------------------------------------- 通道页

@Composable
private fun ChannelsTab(state: UiState, viewModel: AppViewModel) {
    val context = LocalContext.current
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ShizukuCard(
                state = state,
                onRequestPermission = viewModel::requestShizukuPermission,
                onOpenShizuku = { launchPackage(context, ShizukuShell.SHIZUKU_PACKAGE) },
                onInstallShizuku = { openStore(context, ShizukuShell.SHIZUKU_PACKAGE) },
            )
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("系统以太网设置", style = MaterialTheme.typography.titleMedium)
                    Text("不需要任何提权，是最可靠的一条路。若本机提供该界面，优先用它配置静态 IP。")
                    OutlinedButton(onClick = { viewModel.openSystemSettings() }) {
                        Text("打开系统以太网设置")
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = viewModel::probeChannels) { Text("重新探测通道") }
            }
        }
        items(state.channelStatuses, key = { it.id }) { status ->
            ChannelRow(status, state.preferredChannelId, viewModel)
        }
    }
}

@Composable
private fun ShizukuCard(
    state: UiState,
    onRequestPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onInstallShizuku: () -> Unit,
) {
    val guidance = state.guidance
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Shizuku：${guidance.title}", style = MaterialTheme.typography.titleMedium)
            Text(guidance.detail)
            when (state.shizukuState) {
                ShizukuState.NOT_INSTALLED -> OutlinedButton(onClick = onInstallShizuku) {
                    Text("去安装")
                }
                ShizukuState.SERVICE_NOT_RUNNING -> OutlinedButton(onClick = onOpenShizuku) {
                    Text("打开 Shizuku")
                }
                ShizukuState.NOT_GRANTED -> Button(onClick = onRequestPermission) {
                    Text("请求授权")
                }
                ShizukuState.READY -> Text(
                    "已就绪。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ChannelRow(
    status: ChannelStatus,
    preferred: String?,
    viewModel: AppViewModel,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "${channelStateLabel(status.state)} · ${status.label}",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(status.reason, style = MaterialTheme.typography.bodySmall)
            Text("持久性：${status.persistence.label}", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status.canApply && status.isAvailable) {
                    OutlinedButton(onClick = {
                        viewModel.setPreferredChannel(if (preferred == status.id) null else status.id)
                    }) {
                        Text(if (preferred == status.id) "取消首选" else "设为首选")
                    }
                }
                if (!status.canApply && status.isAvailable) {
                    OutlinedButton(onClick = { viewModel.openSystemSettings() }) {
                        Text("打开")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 诊断页

@Composable
private fun DiagnosticsTab(
    state: UiState,
    viewModel: AppViewModel,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    context: Context,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = viewModel::buildDiagnostics) { Text("生成 / 刷新") }
            OutlinedButton(onClick = {
                clipboard.setText(AnnotatedString(state.diagnostics))
            }) { Text("复制") }
            OutlinedButton(onClick = { shareText(context, state.diagnostics) }) { Text("分享") }
        }
        HorizontalDivider()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                state.diagnostics.ifEmpty { "点「生成 / 刷新」收集设备、接口与通道探测信息。" },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

// ---------------------------------------------------------------- 工具

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

/** 带字段级校验提示的输入框。错误与提醒都在字段下方就地显示。 */
@Composable
private fun PlanField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    issues: List<FieldIssue>,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val hasError = issues.any { !it.isWarning }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = hasError,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        supportingText = if (issues.isEmpty()) {
            null
        } else {
            {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (issue in issues) {
                        Text(
                            issue.message,
                            color = if (issue.isWarning) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                    }
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun issuesFor(state: UiState, field: IpField): List<FieldIssue> =
    state.planIssues.filter { it.field == field }

private fun sourceLabel(source: ConfigSource): String = when (source) {
    ConfigSource.DHCP -> "DHCP"
    ConfigSource.STATIC -> "静态"
    ConfigSource.UNKNOWN -> "未知"
}

private fun statusLabel(status: ApplyStatus): String = when (status) {
    ApplyStatus.APPLIED -> "成功"
    ApplyStatus.NOT_EFFECTIVE -> "未生效"
    ApplyStatus.OVERRIDDEN -> "被系统覆盖"
    ApplyStatus.TIMEOUT -> "超时"
    ApplyStatus.FAILED -> "失败"
    ApplyStatus.NO_CHANNEL -> "没有可用通道"
}

private fun channelStateLabel(state: ChannelState): String = when (state) {
    ChannelState.AVAILABLE -> "[可用]"
    ChannelState.UNAVAILABLE -> "[不可用]"
    ChannelState.NOT_GRANTED -> "[未授权]"
}

private fun openStore(context: Context, packageName: String) {
    val market = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("market://details?id=$packageName"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(market)
    } catch (t: Throwable) {
        val web = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://github.com/RikkaApps/Shizuku"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(web)
        } catch (ignored: Throwable) {
            // 没有浏览器也没有应用商店时保持静默，用户可以从文档里找到地址。
        }
    }
}

private fun launchPackage(context: Context, packageName: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (ignored: Throwable) {
        // 忽略：无法启动时用户可手动打开。
    }
}

private fun shareText(context: Context, text: String) {
    if (text.isBlank()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "分享诊断报告"))
    } catch (ignored: Throwable) {
        // 忽略：没有可分享的应用。
    }
}

// ---------------------------------------------------------------- 预览

@Preview(showBackground = true)
@Composable
private fun PreviewInterfaceChipsWithData() {
    EthCfgTheme {
        InterfaceChips(
            interfaces = listOf(
                InterfaceSnapshot(
                    name = "eth0",
                    isUp = true,
                    macAddress = "00:1A:2B:3C:4D:5E",
                    ipv4 = "192.168.1.50",
                    prefixLength = 24,
                    gateway = "192.168.1.1",
                    dns = listOf("223.5.5.5"),
                    source = ConfigSource.DHCP,
                ),
            ),
            selected = "eth0",
            onSelect = {},
            onRefresh = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreviewInterfaceChipsEmpty() {
    EthCfgTheme {
        InterfaceChips(
            interfaces = emptyList(),
            selected = null,
            onSelect = {},
            onRefresh = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreviewSnapshotCard() {
    EthCfgTheme {
        SnapshotCard(
            InterfaceSnapshot(
                name = "eth0",
                isUp = true,
                macAddress = "00:1A:2B:3C:4D:5E",
                ipv4 = "192.168.1.50",
                prefixLength = 24,
                gateway = "192.168.1.1",
                dns = listOf("223.5.5.5", "1.1.1.1"),
                source = ConfigSource.STATIC,
            ),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreviewOutcomeCard() {
    EthCfgTheme {
        OutcomeCard(
            outcome = ApplyOutcome(
                status = ApplyStatus.OVERRIDDEN,
                plan = com.ethcfg.app.domain.IpPlan(address = "192.168.1.50"),
                channelId = "ip-command",
                channelLabel = "ip 命令（Shizuku）",
                failure = FailureKind.OVERRIDDEN_BY_SYSTEM,
                attempts = listOf(
                    ChannelAttempt("ip-command", "ip 命令（Shizuku）", FailureKind.OVERRIDDEN_BY_SYSTEM, null),
                ),
                rolledBack = false,
                rollbackNote = "没有可用的配置快照，无法自动恢复；请手动切回 DHCP",
                message = FailureKind.OVERRIDDEN_BY_SYSTEM.advice,
            ),
            statuses = listOf(
                ChannelStatus(
                    id = "ip-command",
                    label = "ip 命令（Shizuku）",
                    state = ChannelState.AVAILABLE,
                    reason = "可执行 ip 命令",
                    canApply = true,
                    persistence = PersistenceLevel.UNTIL_SYSTEM_REFRESH,
                ),
            ),
            onOpenSystemSettings = {},
        )
    }
}
