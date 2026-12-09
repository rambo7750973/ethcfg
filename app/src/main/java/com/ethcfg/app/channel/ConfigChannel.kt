package com.ethcfg.app.channel

import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan

/** 通道 id 常量。排序也基于这些 id，保证「探测结果顺序」与「执行顺序」一致。 */
object ChannelIds {
    const val SYSTEM_SETTINGS = "system-settings"
    const val CMD_ETHERNET = "cmd-ethernet"
    const val ETHERNET_BINDER = "ethernet-binder"
    const val IP_COMMAND = "ip-command"

    fun priorityOf(id: String): Int = when (id) {
        SYSTEM_SETTINGS -> 0
        CMD_ETHERNET -> 1
        ETHERNET_BINDER -> 2
        IP_COMMAND -> 3
        else -> 99
    }
}

enum class ChannelState { AVAILABLE, UNAVAILABLE, NOT_GRANTED }

/** 配置能维持多久。界面必须展示，避免用户误以为改完就永久生效。 */
enum class PersistenceLevel {
    PERSISTENT,
    UNTIL_SYSTEM_REFRESH,
    UNTIL_REBOOT,
    NONE,
    ;

    val label: String
        get() = when (this) {
            PERSISTENT -> "持久：由系统保存"
            UNTIL_SYSTEM_REFRESH -> "临时：系统刷新后可能被覆盖"
            UNTIL_REBOOT -> "临时：重启后失效"
            NONE -> "无持久性"
        }
}

data class ChannelStatus(
    val id: String,
    val label: String,
    val state: ChannelState,
    val reason: String,
    val canApply: Boolean,
    val persistence: PersistenceLevel,
) {
    val isAvailable: Boolean get() = state == ChannelState.AVAILABLE
}

/** 一次通道执行的结果。failure 为 null 表示命令本身没有报错，但仍不代表配置已生效。 */
data class ChannelExecution(
    val failure: FailureKind?,
    val detail: String?,
) {
    companion object {
        fun success(detail: String? = null) = ChannelExecution(null, detail)
        fun failed(failure: FailureKind, detail: String? = null) = ChannelExecution(failure, detail)
    }
}

/**
 * 一条「把配置写进系统」的路径。
 *
 * 实现方只负责执行，不负责判断成功——是否生效由调用方读回校验。
 */
interface ConfigChannel {
    val id: String
    val label: String
    val persistence: PersistenceLevel

    /** false 表示该通道只能用于引导（例如跳转系统设置），不能由 App 直接下发。 */
    val canApply: Boolean

    suspend fun probe(): ChannelStatus

    suspend fun applyConfiguration(interfaceName: String, plan: IpPlan): ChannelExecution

    suspend fun restoreDhcp(interfaceName: String): ChannelExecution

    suspend fun restoreSnapshot(interfaceName: String, snapshot: InterfaceSnapshot): ChannelExecution
}
