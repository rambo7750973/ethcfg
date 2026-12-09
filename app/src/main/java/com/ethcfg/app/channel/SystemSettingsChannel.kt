package com.ethcfg.app.channel

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan

/**
 * 系统设置入口的解析器。抽成接口，单元测试可以完全脱离 Android 环境。
 */
interface SettingsTargetResolver {
    /** 返回一个可直接打开的 target 标识；没有则返回 null。 */
    fun availableTarget(): String?

    fun open(target: String): Boolean
}

/**
 * 跳转系统自带以太网设置——不需要任何提权，是最可靠的一条路。
 *
 * 但它不能由 App 代为下发，所以 canApply = false，只用于引导。
 */
class SystemSettingsChannel(private val resolver: SettingsTargetResolver) : ConfigChannel {

    override val id: String = ChannelIds.SYSTEM_SETTINGS
    override val label: String = "系统以太网设置"
    override val persistence: PersistenceLevel = PersistenceLevel.PERSISTENT
    override val canApply: Boolean = false

    override suspend fun probe(): ChannelStatus {
        val target = try {
            resolver.availableTarget()
        } catch (t: Throwable) {
            null
        }
        return if (target != null) {
            ChannelStatus(
                id = id,
                label = label,
                state = ChannelState.AVAILABLE,
                reason = "可用入口：$target",
                canApply = false,
                persistence = persistence,
            )
        } else {
            ChannelStatus(
                id = id,
                label = label,
                state = ChannelState.UNAVAILABLE,
                reason = "本机系统未提供以太网设置界面",
                canApply = false,
                persistence = persistence,
            )
        }
    }

    /** 打开系统以太网设置；返回是否成功发起跳转。 */
    fun openSystemSettings(): Boolean {
        val target = try {
            resolver.availableTarget()
        } catch (t: Throwable) {
            null
        } ?: return false
        return try {
            resolver.open(target)
        } catch (t: Throwable) {
            false
        }
    }

    override suspend fun applyConfiguration(
        interfaceName: String,
        plan: IpPlan,
    ): ChannelExecution = ChannelExecution.failed(
        FailureKind.COMMAND_UNSUPPORTED_SYNTAX,
        "系统设置通道不能由 App 直接下发，请使用跳转入口手动配置",
    )

    override suspend fun restoreDhcp(interfaceName: String): ChannelExecution =
        ChannelExecution.failed(
            FailureKind.COMMAND_UNSUPPORTED_SYNTAX,
            "系统设置通道不能由 App 直接下发，请在系统设置中切回 DHCP",
        )

    override suspend fun restoreSnapshot(
        interfaceName: String,
        snapshot: InterfaceSnapshot,
    ): ChannelExecution = ChannelExecution.failed(
        FailureKind.COMMAND_UNSUPPORTED_SYNTAX,
        "系统设置通道不能由 App 直接下发",
    )
}

/** 平台实现：按 action / 组件名依次尝试，取第一个真正可解析的入口。 */
class AndroidSettingsTargetResolver(private val context: Context) : SettingsTargetResolver {

    override fun availableTarget(): String? {
        for (action in ACTION_CANDIDATES) {
            val resolved = try {
                context.packageManager.resolveActivity(Intent(action), 0)
            } catch (t: Throwable) {
                null
            }
            if (resolved != null) return "action:$action"
        }
        for (component in COMPONENT_CANDIDATES) {
            val parsed = ComponentName.unflattenFromString(component) ?: continue
            val resolved = try {
                context.packageManager.resolveActivity(Intent().setComponent(parsed), 0)
            } catch (t: Throwable) {
                null
            }
            if (resolved != null) return "component:$component"
        }
        return null
    }

    override fun open(target: String): Boolean = try {
        val intent = if (target.startsWith("action:")) {
            Intent(target.removePrefix("action:"))
        } else {
            Intent().setComponent(
                ComponentName.unflattenFromString(target.removePrefix("component:")),
            )
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (t: Throwable) {
        false
    }

    companion object {
        /**
         * 系统原生 action 并没有稳定的公开常量，所以直接写字符串；
         * 不同 OEM 的 Settings 组件名也一并列出，取第一个能解析的。
         */
        val ACTION_CANDIDATES = listOf(
            "android.settings.ETHERNET_SETTINGS",
            "android.settings.WIRELESS_SETTINGS",
        )

        val COMPONENT_CANDIDATES = listOf(
            "com.android.settings/.Settings\$EthernetSettingsActivity",
            "com.android.settings/.Settings\$EthernetSettingsDashboardActivity",
            "com.android.settings/.ethernet.EthernetSettings",
            "com.android.settings/.wifi.WifiSettings",
        )
    }
}
