package com.ethcfg.app.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ethcfg.app.apply.IpApplier
import com.ethcfg.app.apply.RealDelayer
import com.ethcfg.app.channel.AndroidSettingsTargetResolver
import com.ethcfg.app.channel.ChannelIds
import com.ethcfg.app.channel.ChannelRegistry
import com.ethcfg.app.channel.ChannelStatus
import com.ethcfg.app.channel.CmdEthernetChannel
import com.ethcfg.app.channel.EthernetBinderChannel
import com.ethcfg.app.channel.IpCommandChannel
import com.ethcfg.app.channel.SystemSettingsChannel
import com.ethcfg.app.data.ProfileStore
import com.ethcfg.app.data.SettingsStore
import com.ethcfg.app.diag.DeviceInfo
import com.ethcfg.app.diag.Diagnostics
import com.ethcfg.app.domain.ApplyOutcome
import com.ethcfg.app.domain.ConfigProfile
import com.ethcfg.app.domain.FieldIssue
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.domain.ProfileRules
import com.ethcfg.app.net.AndroidInterfaceSource
import com.ethcfg.app.net.AndroidLinkInfo
import com.ethcfg.app.net.InterfaceReader
import com.ethcfg.app.shell.ShizukuShell
import com.ethcfg.app.shell.ShizukuState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class Guidance(
    val title: String,
    val actionLabel: String?,
    val detail: String,
)

/** Shizuku 三种状态的引导文案。抽成纯函数，单元测试无需 Android 环境即可覆盖。 */
object ShizukuGuidance {

    fun forState(state: ShizukuState): Guidance = when (state) {
        ShizukuState.NOT_INSTALLED -> Guidance(
            title = "未安装 Shizuku",
            actionLabel = "去安装",
            detail = "Shizuku 不需要 root。安装后请用无线调试或电脑 ADB 启动一次服务。",
        )
        ShizukuState.SERVICE_NOT_RUNNING -> Guidance(
            title = "Shizuku 服务未运行",
            actionLabel = "打开 Shizuku 启动",
            detail = "打开 Shizuku 应用并启动服务。手机重启后通常需要重新启动一次。",
        )
        ShizukuState.NOT_GRANTED -> Guidance(
            title = "尚未授权本应用",
            actionLabel = "请求授权",
            detail = "在 Shizuku 的授权弹窗中选择允许，授权后会自动继续。",
        )
        ShizukuState.READY -> Guidance(
            title = "Shizuku 已就绪",
            actionLabel = null,
            detail = "可以继续探测 cmd ethernet 与 ip 通道。",
        )
    }
}

data class UiState(
    val tab: Int = 0,
    val interfaces: List<InterfaceSnapshot> = emptyList(),
    val selectedInterface: String? = null,
    val plan: IpPlan = IpPlan(),
    val prefixInput: String = "24",
    val dnsInput: String = "",
    val planIssues: List<FieldIssue> = emptyList(),
    val profiles: List<ConfigProfile> = emptyList(),
    val channelStatuses: List<ChannelStatus> = emptyList(),
    val shizukuState: ShizukuState = ShizukuState.SERVICE_NOT_RUNNING,
    val preferredChannelId: String? = null,
    val busy: Boolean = false,
    val refreshing: Boolean = false,
    val outcome: ApplyOutcome? = null,
    val diagnostics: String = "",
    val message: String? = null,
    val pendingWarning: List<FieldIssue> = emptyList(),
) {
    val selectedSnapshot: InterfaceSnapshot?
        get() = interfaces.firstOrNull { it.name == selectedInterface }

    val guidance: Guidance get() = ShizukuGuidance.forState(shizukuState)

    val systemSettingsStatus: ChannelStatus?
        get() = channelStatuses.firstOrNull { it.id == ChannelIds.SYSTEM_SETTINGS }
}

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val shell = ShizukuShell(application)
    private val linkInfo = AndroidLinkInfo(application)
    private val reader = InterfaceReader(AndroidInterfaceSource()) { name -> linkInfo.enrich(name) }
    private val settingsChannel = SystemSettingsChannel(AndroidSettingsTargetResolver(application))
    private val registry = ChannelRegistry(
        listOf(
            settingsChannel,
            CmdEthernetChannel(shell),
            EthernetBinderChannel(shell),
            IpCommandChannel(shell),
        ),
    )
    private val profileStore = ProfileStore(application)
    private val settingsStore = SettingsStore(application)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var permissionUnregister: (() -> Unit)? = null

    init {
        viewModelScope.launch {
            profileStore.profiles.collect { stored ->
                _state.value = _state.value.copy(
                    profiles = ProfileRules.sortedForDisplay(stored),
                )
            }
        }
        viewModelScope.launch {
            settingsStore.preferredChannelId.collect { channelId ->
                _state.value = _state.value.copy(preferredChannelId = channelId)
            }
        }
        refresh()
        probeChannels()
    }

    override fun onCleared() {
        permissionUnregister?.invoke()
        permissionUnregister = null
        super.onCleared()
    }

    fun selectTab(index: Int) {
        _state.value = _state.value.copy(tab = index)
    }

    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(refreshing = true)
            val snapshots = withContext(Dispatchers.IO) { reader.readAll() }
            val previous = _state.value.selectedInterface
            val selected = previous?.takeIf { name -> snapshots.any { it.name == name } }
                ?: snapshots.firstOrNull()?.name
            _state.value = _state.value.copy(
                interfaces = snapshots,
                selectedInterface = selected,
                refreshing = false,
                shizukuState = shell.state(),
            )
            if (previous != selected) {
                prefillFromSelection(selected)
            }
        }
    }

    fun selectInterface(name: String) {
        _state.value = _state.value.copy(selectedInterface = name)
        prefillFromSelection(name)
    }

    private fun prefillFromSelection(name: String?) {
        val snapshot = _state.value.interfaces.firstOrNull { it.name == name } ?: return
        if (snapshot.ipv4 == null) return
        _state.value = _state.value.copy(
            plan = IpPlan(
                address = snapshot.ipv4,
                prefixLength = snapshot.prefixLength,
                gateway = snapshot.gateway ?: "",
                dns = snapshot.dns,
            ),
            prefixInput = snapshot.prefixLength.toString(),
            dnsInput = snapshot.dns.joinToString(","),
            planIssues = emptyList(),
        )
    }

    fun updateAddress(value: String) {
        updatePlan(_state.value.plan.copy(address = value))
    }

    fun updatePrefix(value: String) {
        _state.value = _state.value.copy(prefixInput = value)
        val parsed = value.toIntOrNull()
        if (parsed != null) {
            updatePlan(_state.value.plan.copy(prefixLength = parsed))
            _state.value = _state.value.copy(prefixInput = value)
        } else {
            recomputeIssues()
        }
    }

    fun updateGateway(value: String) {
        updatePlan(_state.value.plan.copy(gateway = value))
    }

    fun updateDns(value: String) {
        val parts = value.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        _state.value = _state.value.copy(dnsInput = value)
        updatePlan(_state.value.plan.copy(dns = parts))
        _state.value = _state.value.copy(dnsInput = value)
    }

    private fun updatePlan(plan: IpPlan) {
        _state.value = _state.value.copy(plan = plan)
        recomputeIssues()
    }

    private fun recomputeIssues() {
        val effective = effectivePlan()
        _state.value = _state.value.copy(planIssues = effective.validate())
    }

    private fun effectivePlan(): IpPlan {
        val prefix = _state.value.prefixInput.toIntOrNull() ?: -1
        return _state.value.plan.copy(prefixLength = prefix)
    }

    fun requestApply() {
        val current = _state.value
        val interfaceName = current.selectedInterface
        if (interfaceName == null) {
            _state.value = current.copy(message = "请先选择一块有线网卡")
            return
        }
        val plan = effectivePlan()
        val issues = plan.validate()
        _state.value = _state.value.copy(planIssues = issues)
        val blocking = issues.filter { !it.isWarning }
        if (blocking.isNotEmpty()) {
            _state.value = _state.value.copy(
                message = "配置有误：" + blocking.joinToString("；") { it.message },
            )
            return
        }
        val warnings = issues.filter { it.isWarning }
        if (warnings.isNotEmpty()) {
            _state.value = _state.value.copy(pendingWarning = warnings)
            return
        }
        runApply(interfaceName, plan)
    }

    fun confirmWarningAndApply() {
        val current = _state.value
        val interfaceName = current.selectedInterface ?: return
        _state.value = current.copy(pendingWarning = emptyList())
        runApply(interfaceName, effectivePlan())
    }

    fun dismissWarning() {
        _state.value = _state.value.copy(pendingWarning = emptyList())
    }

    private fun runApply(interfaceName: String, plan: IpPlan) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            val applier = IpApplier(reader, registry, RealDelayer, _state.value.preferredChannelId)
            val outcome = applier.apply(interfaceName, plan)
            val snapshots = withContext(Dispatchers.IO) { reader.readAll() }
            _state.value = _state.value.copy(
                busy = false,
                outcome = outcome,
                interfaces = snapshots,
                message = null,
            )
        }
    }

    fun restoreDhcp() {
        val interfaceName = _state.value.selectedInterface
        if (interfaceName == null) {
            _state.value = _state.value.copy(message = "请先选择一块有线网卡")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            val applier = IpApplier(reader, registry, RealDelayer, _state.value.preferredChannelId)
            val outcome = applier.restoreDhcp(interfaceName)
            val snapshots = withContext(Dispatchers.IO) { reader.readAll() }
            _state.value = _state.value.copy(
                busy = false,
                outcome = outcome,
                interfaces = snapshots,
            )
        }
    }

    fun saveProfile(name: String) {
        val plan = effectivePlan()
        val blocking = plan.blockingIssues()
        if (blocking.isNotEmpty()) {
            _state.value = _state.value.copy(
                message = "当前配置有误，无法保存为档案：" + blocking.joinToString("；") { it.message },
            )
            return
        }
        viewModelScope.launch {
            val profile = ConfigProfile.fromPlan(
                id = UUID.randomUUID().toString(),
                name = name.trim().ifEmpty { "配置 " + (_state.value.profiles.size + 1) },
                plan = plan,
            )
            profileStore.save(profile)
            _state.value = _state.value.copy(message = "已保存档案：${profile.name}")
        }
    }

    /** 编辑已有档案。只改档案本身，不改变接口当前已生效的配置。 */
    fun updateProfile(id: String, name: String, plan: IpPlan) {
        val blocking = plan.blockingIssues()
        if (blocking.isNotEmpty()) {
            _state.value = _state.value.copy(
                message = "档案内容有误，未保存：" + blocking.joinToString("；") { it.message },
            )
            return
        }
        val existing = _state.value.profiles.firstOrNull { it.id == id }
        if (existing == null) {
            _state.value = _state.value.copy(message = "该档案已不存在")
            return
        }
        viewModelScope.launch {
            val updated = ConfigProfile.fromPlan(
                id = id,
                name = name.trim().ifEmpty { existing.name },
                plan = plan,
            )
            profileStore.save(updated)
            _state.value = _state.value.copy(
                message = "已更新档案：${updated.name}。接口当前配置未改变。",
            )
        }
    }

    fun applyProfile(id: String) {
        val profile = _state.value.profiles.firstOrNull { it.id == id } ?: return
        val interfaceName = _state.value.selectedInterface
        if (interfaceName == null) {
            _state.value = _state.value.copy(message = "请先选择一块有线网卡")
            return
        }
        val plan = profile.toPlan()
        _state.value = _state.value.copy(
            plan = plan,
            prefixInput = plan.prefixLength.toString(),
            dnsInput = plan.normalizedDns().joinToString(","),
        )
        runApply(interfaceName, plan)
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch {
            profileStore.delete(id)
            _state.value = _state.value.copy(
                message = "已删除档案。当前接口已生效的配置不受影响。",
            )
        }
    }

    fun setPreferredChannel(channelId: String?) {
        viewModelScope.launch {
            settingsStore.setPreferredChannel(channelId)
        }
    }

    fun probeChannels() {
        viewModelScope.launch {
            val statuses = registry.probeAll()
            _state.value = _state.value.copy(
                channelStatuses = statuses,
                shizukuState = shell.state(),
            )
        }
    }

    fun requestShizukuPermission() {
        permissionUnregister?.invoke()
        permissionUnregister = shell.observePermission { granted ->
            refreshShizuku()
            if (granted) {
                probeChannels()
                refresh()
            }
        }
        val requested = shell.requestPermission()
        if (!requested) {
            _state.value = _state.value.copy(
                message = when (shell.state()) {
                    ShizukuState.NOT_INSTALLED -> "未安装 Shizuku，请先安装并启动服务"
                    ShizukuState.SERVICE_NOT_RUNNING -> "Shizuku 服务未运行，请先启动服务"
                    else -> "无法发起授权请求，请直接在 Shizuku 中授权"
                },
            )
        }
        refreshShizuku()
    }

    private fun refreshShizuku() {
        _state.value = _state.value.copy(shizukuState = shell.state())
    }

    fun openSystemSettings(): Boolean {
        val opened = settingsChannel.openSystemSettings()
        if (!opened) {
            _state.value = _state.value.copy(
                message = "本机没有可打开的系统以太网设置界面",
            )
        }
        return opened
    }

    fun buildDiagnostics() {
        viewModelScope.launch {
            val statuses = registry.probeAll()
            val snapshots = withContext(Dispatchers.IO) { reader.readAll() }
            val appVersion = try {
                val info = getApplication<Application>().packageManager
                    .getPackageInfo(getApplication<Application>().packageName, 0)
                info.versionName ?: "未知"
            } catch (t: Throwable) {
                "未知"
            }
            val device = DeviceInfo(
                manufacturer = Build.MANUFACTURER ?: "未知",
                model = Build.MODEL ?: "未知",
                androidVersion = Build.VERSION.RELEASE ?: "未知",
                sdkInt = Build.VERSION.SDK_INT,
                appVersion = appVersion,
                shizukuState = shell.state().name,
            )
            val report = Diagnostics.build(
                device = device,
                snapshots = snapshots,
                statuses = statuses,
                extraLines = listOf(
                    "首选通道：${_state.value.preferredChannelId ?: "自动"}",
                    "已保存档案数：${_state.value.profiles.size}",
                ),
                recentApplyOutcome = _state.value.outcome,
            )
            _state.value = _state.value.copy(
                diagnostics = report,
                channelStatuses = statuses,
                interfaces = snapshots,
            )
        }
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }
}
