package com.ethcfg.app.channel

import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpMath
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.shell.ShellExecutor
import com.ethcfg.app.shell.ShellResultClassifier

/**
 * 直接改接口地址的兜底通道。
 *
 * 不可持久：ConnectivityService 的 DHCP 结果会覆盖它；也可能只有局域网可达。
 * 明确禁止修改默认路由——否则会把手机原本的上网通道搞断。
 */
object IpCommandBuilder {

    fun applyCommands(interfaceName: String, plan: IpPlan): List<String> {
        val address = plan.normalizedAddress()
        val prefix = plan.prefixLength
        val commands = ArrayList<String>()
        commands += "ip link set dev $interfaceName up"
        commands += "ip addr flush dev $interfaceName"
        commands += "ip addr add $address/$prefix dev $interfaceName"
        val parsed = IpMath.parseIpv4(address)
        if (parsed != null) {
            val network = IpMath.toDotted(IpMath.network(parsed, prefix))
            commands += "ip route replace $network/$prefix dev $interfaceName"
        }
        return commands
    }

    fun flushCommands(interfaceName: String): List<String> =
        listOf("ip addr flush dev $interfaceName")
}

class IpCommandChannel(private val shell: ShellExecutor) : ConfigChannel {

    override val id: String = ChannelIds.IP_COMMAND
    override val label: String = "ip 命令（Shizuku）"
    override val persistence: PersistenceLevel = PersistenceLevel.UNTIL_SYSTEM_REFRESH
    override val canApply: Boolean = true

    override suspend fun probe(): ChannelStatus {
        val blocked = shell.unavailableReason()
        if (blocked != null) {
            return status(ChannelState.NOT_GRANTED, blocked)
        }
        val result = shell.exec("ip addr show", 8_000L)
        val failure = ShellResultClassifier.classify(result)
        return if (failure == null) {
            status(
                ChannelState.AVAILABLE,
                "可执行 ip 命令，但配置可能被系统覆盖，且可能只能访问局域网",
            )
        } else {
            status(ChannelState.UNAVAILABLE, ShellResultClassifier.describe(result))
        }
    }

    override suspend fun applyConfiguration(
        interfaceName: String,
        plan: IpPlan,
    ): ChannelExecution {
        val commands = IpCommandBuilder.applyCommands(interfaceName, plan)
        return runCommands(commands)
    }

    override suspend fun restoreDhcp(interfaceName: String): ChannelExecution =
        ChannelExecution.failed(
            FailureKind.COMMAND_UNSUPPORTED_SYNTAX,
            "ip 通道无法恢复 DHCP：它只能改地址，不能把接口交还给系统的 DHCP 客户端",
        )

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

    private suspend fun runCommands(commands: List<String>): ChannelExecution {
        for (command in commands) {
            val result = shell.exec(command)
            val failure = ShellResultClassifier.classify(result)
            if (failure != null) {
                return ChannelExecution(
                    failure = failure,
                    detail = "$command -> ${ShellResultClassifier.describe(result)}",
                )
            }
        }
        return ChannelExecution.success(commands.joinToString(" && "))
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
