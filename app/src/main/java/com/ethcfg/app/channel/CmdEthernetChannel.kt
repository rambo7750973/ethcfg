package com.ethcfg.app.channel

import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.shell.ShellExecutor
import com.ethcfg.app.shell.ShellResultClassifier

/** 从 `cmd ethernet help` 输出里识别出来的方言。不同固件的子命令名并不一致。 */
data class CmdEthernetDialect(
    val setIpToken: String?,
    val setDhcpToken: String?,
    val rawHelp: String,
)

object CmdEthernetDialectParser {

    private val setIpCandidates = listOf(
        "set-ip-configuration",
        "set-ip-config",
        "setIpConfiguration",
        "set-configuration",
    )

    private val setDhcpCandidates = listOf(
        "set-dhcp",
        "setDhcp",
        "reset-dhcp",
    )

    fun parse(helpText: String): CmdEthernetDialect {
        // 必须按完整 token 匹配：`reset-dhcp` 里包含子串 `set-dhcp`，用 contains 会误判。
        val tokens = TOKEN_PATTERN.findAll(helpText).map { it.value }.toSet()
        return CmdEthernetDialect(
            setIpToken = setIpCandidates.firstOrNull { it in tokens },
            setDhcpToken = setDhcpCandidates.firstOrNull { it in tokens },
            rawHelp = helpText,
        )
    }

    private val TOKEN_PATTERN = Regex("[A-Za-z][A-Za-z0-9_-]*")
}

/**
 * 通过 `cmd ethernet` 配置——走的是系统服务，理论上配置能持久。
 *
 * 前提：固件保留了 EthernetShellCommand，且 shell 被放行。两者都必须实跑验证。
 */
class CmdEthernetChannel(private val shell: ShellExecutor) : ConfigChannel {

    override val id: String = ChannelIds.CMD_ETHERNET
    override val label: String = "cmd ethernet（Shizuku）"
    override val persistence: PersistenceLevel = PersistenceLevel.PERSISTENT
    override val canApply: Boolean = true

    private var dialect: CmdEthernetDialect? = null
    private var dialectError: String? = null

    override suspend fun probe(): ChannelStatus {
        val blocked = shell.unavailableReason()
        if (blocked != null) {
            return status(ChannelState.NOT_GRANTED, blocked)
        }
        val help = shell.exec("cmd ethernet help", 8_000L)
        val failure = ShellResultClassifier.classify(help)
        if (failure != null) {
            dialectError = ShellResultClassifier.describe(help)
            return status(ChannelState.UNAVAILABLE, "无法执行 cmd ethernet：${dialectError}")
        }
        val parsed = CmdEthernetDialectParser.parse(help.combined)
        dialect = parsed
        dialectError = null
        return if (parsed.setIpToken != null) {
            status(ChannelState.AVAILABLE, "可用子命令：${parsed.setIpToken}")
        } else {
            status(
                ChannelState.UNAVAILABLE,
                "已找到 cmd ethernet，但输出里没有静态配置子命令",
            )
        }
    }

    override suspend fun applyConfiguration(
        interfaceName: String,
        plan: IpPlan,
    ): ChannelExecution {
        val current = ensureDialect()
            ?: return ChannelExecution.failed(FailureKind.COMMAND_ABSENT, dialectError)
        val token = current.setIpToken
            ?: return ChannelExecution.failed(
                FailureKind.COMMAND_UNSUPPORTED_SYNTAX,
                current.rawHelp.take(300),
            )
        val command = buildSetIpCommand(token, interfaceName, plan)
        val result = shell.exec(command)
        val failure = ShellResultClassifier.classify(result)
        return ChannelExecution(
            failure = failure,
            detail = if (failure == null) command else ShellResultClassifier.describe(result),
        )
    }

    override suspend fun restoreDhcp(interfaceName: String): ChannelExecution {
        val current = ensureDialect()
            ?: return ChannelExecution.failed(FailureKind.COMMAND_ABSENT, dialectError)
        val token = current.setDhcpToken
            ?: return ChannelExecution.failed(
                FailureKind.COMMAND_UNSUPPORTED_SYNTAX,
                "当前固件没有提供恢复 DHCP 的子命令",
            )
        val command = "cmd ethernet $token $interfaceName"
        val result = shell.exec(command)
        val failure = ShellResultClassifier.classify(result)
        return ChannelExecution(
            failure = failure,
            detail = if (failure == null) command else ShellResultClassifier.describe(result),
        )
    }

    override suspend fun restoreSnapshot(
        interfaceName: String,
        snapshot: InterfaceSnapshot,
    ): ChannelExecution {
        val address = snapshot.ipv4
            ?: return restoreDhcp(interfaceName)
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

    private suspend fun ensureDialect(): CmdEthernetDialect? {
        dialect?.let { return it }
        probe()
        return dialect
    }

    private fun status(state: ChannelState, reason: String) = ChannelStatus(
        id = id,
        label = label,
        state = state,
        reason = reason,
        canApply = canApply,
        persistence = persistence,
    )

    companion object {
        /**
         * 组成下发命令。注意：不同固件的参数顺序可能不同，所以这里只保证
         * 「接口 + 地址/前缀 + 网关 + DNS」这一最常见顺序，并由读回校验兜底。
         */
        fun buildSetIpCommand(token: String, interfaceName: String, plan: IpPlan): String {
            val parts = mutableListOf(
                "cmd",
                "ethernet",
                token,
                interfaceName,
                "${plan.normalizedAddress()}/${plan.prefixLength}",
            )
            val gateway = plan.normalizedGateway()
            if (gateway.isNotEmpty()) parts += gateway
            parts += plan.normalizedDns()
            return parts.joinToString(" ")
        }
    }
}
