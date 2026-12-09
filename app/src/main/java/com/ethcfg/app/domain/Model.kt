package com.ethcfg.app.domain

/** 网卡当前 IPv4 地址的来源。无法从系统读取时必须返回 [UNKNOWN]，不允许猜测。 */
enum class ConfigSource { DHCP, STATIC, UNKNOWN }

/**
 * 某一时刻某块有线网卡的状态快照。
 *
 * [readError] 非空表示本次读取失败，此时其余字段可能为空，界面应显示错误而不是展示过期数据。
 */
data class InterfaceSnapshot(
    val name: String,
    val isUp: Boolean,
    val macAddress: String?,
    val ipv4: String?,
    val prefixLength: Int,
    val gateway: String?,
    val dns: List<String>,
    val source: ConfigSource,
    val readError: String? = null,
) {
    val hasIpv4: Boolean get() = ipv4 != null && readError == null
}

/** 失败归因的封闭集合。UI 文案与诊断报告共用同一份，禁止各写一套。 */
enum class FailureKind {
    NOT_INSTALLED,
    SERVICE_NOT_RUNNING,
    NOT_GRANTED,
    NO_USABLE_CHANNEL,
    COMMAND_ABSENT,
    COMMAND_UNSUPPORTED_SYNTAX,
    PERMISSION_DENIED,
    INVALID_INPUT,
    NOT_EFFECTIVE,
    OVERRIDDEN_BY_SYSTEM,
    TIMEOUT,
    IO_ERROR,
    UNKNOWN,
    ;

    /** 给用户看的下一步建议。每个分支都必须非空，测试会逐项检查。 */
    val advice: String
        get() = when (this) {
            NOT_INSTALLED ->
                "安装 Shizuku（不需要 root）。安装后按通道页的步骤启动服务。"
            SERVICE_NOT_RUNNING ->
                "打开 Shizuku 启动服务。手机重启后通常需要重新启动一次。"
            NOT_GRANTED ->
                "在 Shizuku 中允许本应用访问，然后回到这里重试。"
            NO_USABLE_CHANNEL ->
                "本机没有任何可用于修改以太网 IP 的通道。可改用系统设置、在网线侧加一个路由器，或换用已 root 的设备。"
            COMMAND_ABSENT ->
                "当前固件没有保留需要的系统命令。请改用系统设置，或换一台设备。"
            COMMAND_UNSUPPORTED_SYNTAX ->
                "当前固件的命令语法与预期不同。请导出诊断报告以便适配。"
            PERMISSION_DENIED ->
                "手机系统拒绝了网卡配置。Shizuku 不是 root，不能绕过系统权限；请尝试系统以太网设置。若系统没有静态 IP 选项，本机 ROM 不允许应用直接修改。"
            INVALID_INPUT ->
                "请检查地址、前缀、网关和 DNS 的格式后重新提交。"
            NOT_EFFECTIVE ->
                "命令执行了但地址没有变化。系统可能忽略了它，可尝试其他通道或改用系统设置。"
            OVERRIDDEN_BY_SYSTEM ->
                "配置被系统随后覆盖。这条通道不适合持久静态配置，建议改用系统设置。"
            TIMEOUT ->
                "等待系统响应超时。请刷新后重试，或查看诊断报告。"
            IO_ERROR ->
                "读取或执行时发生错误。请重试并导出诊断报告。"
            UNKNOWN ->
                "出现未识别的错误。请导出诊断报告以便定位。"
        }
}

enum class ApplyStatus { APPLIED, NOT_EFFECTIVE, OVERRIDDEN, TIMEOUT, FAILED, NO_CHANNEL }

data class ChannelAttempt(
    val channelId: String,
    val channelLabel: String,
    val failure: FailureKind?,
    val detail: String?,
)

/** 一次配置动作的完整结果。只有 [ApplyStatus.APPLIED] 会被界面呈现为成功。 */
data class ApplyOutcome(
    val status: ApplyStatus,
    val plan: IpPlan,
    val channelId: String? = null,
    val channelLabel: String? = null,
    val observed: InterfaceSnapshot? = null,
    val failure: FailureKind? = null,
    val attempts: List<ChannelAttempt> = emptyList(),
    val rolledBack: Boolean = false,
    val rollbackNote: String? = null,
    val message: String = "",
) {
    val isSuccess: Boolean get() = status == ApplyStatus.APPLIED
}

/** 测试与校验用的可控延时，避免真的等 4 秒。 */
interface Delayer {
    suspend fun sleep(millis: Long)
}
