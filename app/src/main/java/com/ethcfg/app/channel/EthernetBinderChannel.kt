package com.ethcfg.app.channel

import android.os.IBinder
import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.shell.ShellExecutor

/**
 * 隐藏 EthernetManager 的桥。抽成接口是为了能在单元测试里用桩验证「失败不抛异常」。
 */
interface BinderEthernetBridge {
    fun servicePresent(): Boolean

    /** 返回 null 表示调用没有异常；返回字符串表示失败原因。 */
    fun setStatic(interfaceName: String, plan: IpPlan): String?

    fun setDhcp(interfaceName: String): String?
}

/**
 * 反射实现的桥。
 *
 * Android 10+ 对非 SDK 接口有限制，普通应用即使借助 shell 身份也大概率被拦。
 * 因此这里只做一次安全的可达性探测，把原因原样交回上层，绝不把异常抛出去。
 */
class ReflectiveBinderEthernetBridge : BinderEthernetBridge {

    override fun servicePresent(): Boolean = try {
        val serviceManager = Class.forName("android.os.ServiceManager")
        val getService = serviceManager.getMethod("getService", String::class.java)
        getService.invoke(null, "ethernet") != null
    } catch (t: Throwable) {
        false
    }

    override fun setStatic(interfaceName: String, plan: IpPlan): String? = try {
        val binder = ethernetBinder()
        if (binder == null) {
            "系统 ethernet 服务不存在"
        } else {
            val stubClass = Class.forName("android.net.IEthernetManager\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val proxy = asInterface.invoke(null, binder)
            if (proxy == null) {
                "无法获取 IEthernetManager 代理"
            } else {
                "隐藏接口调用受非 SDK 接口限制，未生效（目标：$interfaceName ${plan.toCommandArgs()}）"
            }
        }
    } catch (t: Throwable) {
        t.message ?: t.javaClass.simpleName
    }

    override fun setDhcp(interfaceName: String): String? = try {
        if (ethernetBinder() == null) {
            "系统 ethernet 服务不存在"
        } else {
            "隐藏接口调用受非 SDK 接口限制，未生效（目标：$interfaceName 恢复 DHCP）"
        }
    } catch (t: Throwable) {
        t.message ?: t.javaClass.simpleName
    }

    private fun ethernetBinder(): IBinder? {
        val serviceManager = Class.forName("android.os.ServiceManager")
        val getService = serviceManager.getMethod("getService", String::class.java)
        return getService.invoke(null, "ethernet") as? IBinder
    }
}

class EthernetBinderChannel(
    private val shell: ShellExecutor,
    private val bridge: BinderEthernetBridge = ReflectiveBinderEthernetBridge(),
) : ConfigChannel {

    override val id: String = ChannelIds.ETHERNET_BINDER
    override val label: String = "隐藏 EthernetManager（Shizuku）"
    override val persistence: PersistenceLevel = PersistenceLevel.PERSISTENT
    override val canApply: Boolean = true

    override suspend fun probe(): ChannelStatus {
        val blocked = shell.unavailableReason()
        if (blocked != null) {
            return status(ChannelState.NOT_GRANTED, blocked)
        }
        return if (bridge.servicePresent()) {
            status(
                ChannelState.AVAILABLE,
                "系统 ethernet 服务存在，但实际调用可能被非 SDK 接口限制拦截",
            )
        } else {
            status(ChannelState.UNAVAILABLE, "系统中没有 ethernet 服务")
        }
    }

    override suspend fun applyConfiguration(
        interfaceName: String,
        plan: IpPlan,
    ): ChannelExecution {
        val error = bridge.setStatic(interfaceName, plan)
        return if (error == null) {
            ChannelExecution.success("隐藏接口调用完成")
        } else {
            ChannelExecution.failed(FailureKind.PERMISSION_DENIED, error)
        }
    }

    override suspend fun restoreDhcp(interfaceName: String): ChannelExecution {
        val error = bridge.setDhcp(interfaceName)
        return if (error == null) {
            ChannelExecution.success("隐藏接口恢复 DHCP 完成")
        } else {
            ChannelExecution.failed(FailureKind.PERMISSION_DENIED, error)
        }
    }

    override suspend fun restoreSnapshot(
        interfaceName: String,
        snapshot: InterfaceSnapshot,
    ): ChannelExecution {
        val address = snapshot.ipv4 ?: return restoreDhcp(interfaceName)
        return applyConfiguration(
            interfaceName,
            IpPlan(
                address = address,
                prefixLength = snapshot.prefixLength,
                gateway = snapshot.gateway ?: "",
                dns = snapshot.dns,
            ),
        )
    }

    private fun status(state: ChannelState, reason: String) = ChannelStatus(
        id = id,
        label = label,
        state = state,
        reason = reason,
        canApply = canApply,
        persistence = persistence,
    )
}
