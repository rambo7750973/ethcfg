package com.ethcfg.app.channel

import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.shell.ShellExecutor
import com.ethcfg.app.shell.ShellResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeShell(
    var ready: Boolean = true,
    var reason: String? = null,
    var responder: (String) -> ShellResult = { ShellResult(0, "", "") },
) : ShellExecutor {
    override fun isReady(): Boolean = ready

    override fun unavailableReason(): String? = if (ready) null else (reason ?: "不可用")

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult = responder(command)
}

private open class StubChannel(
    override val id: String,
    override val label: String = id,
    override val canApply: Boolean = true,
    var available: Boolean = true,
    var probeThrows: Boolean = false,
) : ConfigChannel {

    override val persistence: PersistenceLevel = PersistenceLevel.UNTIL_REBOOT

    override suspend fun probe(): ChannelStatus {
        if (probeThrows) throw IllegalStateException("probe boom")
        return ChannelStatus(
            id = id,
            label = label,
            state = if (available) ChannelState.AVAILABLE else ChannelState.UNAVAILABLE,
            reason = "stub",
            canApply = canApply,
            persistence = persistence,
        )
    }

    override suspend fun applyConfiguration(interfaceName: String, plan: IpPlan): ChannelExecution =
        ChannelExecution.success()

    override suspend fun restoreDhcp(interfaceName: String): ChannelExecution =
        ChannelExecution.success()

    override suspend fun restoreSnapshot(
        interfaceName: String,
        snapshot: InterfaceSnapshot,
    ): ChannelExecution = ChannelExecution.success()
}

class ChannelTest {

    private val plan = IpPlan(
        address = "192.168.1.50",
        prefixLength = 24,
        gateway = "192.168.1.1",
        dns = listOf("223.5.5.5"),
    )

    @Test
    fun ipCommandBuilderNeverTouchesDefaultRoute() {
        val commands = IpCommandBuilder.applyCommands("eth0", plan)

        assertTrue(commands.none { it.contains("default") })
        assertTrue(commands.any { it == "ip addr add 192.168.1.50/24 dev eth0" })
        assertTrue(commands.any { it.contains("192.168.1.0/24") })
        assertTrue(commands.all { it.contains("eth0") })
    }

    @Test
    fun ipChannelReportsHonestDhcpLimitation() = runTest {
        val channel = IpCommandChannel(FakeShell())

        val result = channel.restoreDhcp("eth0")

        assertEquals(FailureKind.COMMAND_UNSUPPORTED_SYNTAX, result.failure)
        assertTrue(result.detail!!.contains("无法恢复 DHCP"))
    }

    @Test
    fun ipChannelProbeFailsWhenIpCommandUnavailable() = runTest {
        val shell = FakeShell(responder = {
            ShellResult(127, "", "/system/bin/sh: ip: not found")
        })

        val status = IpCommandChannel(shell).probe()

        assertFalse(status.isAvailable)
        assertTrue(status.reason.contains("not found"))
    }

    @Test
    fun binderChannelNeverThrowsAndReportsPermissionDenied() = runTest {
        val bridge = object : BinderEthernetBridge {
            override fun servicePresent(): Boolean = true
            override fun setStatic(interfaceName: String, plan: IpPlan): String? =
                "隐藏接口受非 SDK 接口限制"

            override fun setDhcp(interfaceName: String): String? = "隐藏接口受非 SDK 接口限制"
        }
        val channel = EthernetBinderChannel(FakeShell(), bridge)

        val result = channel.applyConfiguration("eth0", plan)

        assertEquals(FailureKind.PERMISSION_DENIED, result.failure)
    }

    @Test
    fun binderChannelReportsMissingService() = runTest {
        val bridge = object : BinderEthernetBridge {
            override fun servicePresent(): Boolean = false
            override fun setStatic(interfaceName: String, plan: IpPlan): String? = "no service"
            override fun setDhcp(interfaceName: String): String? = "no service"
        }

        val status = EthernetBinderChannel(FakeShell(), bridge).probe()

        assertFalse(status.isAvailable)
        assertTrue(status.reason.contains("ethernet"))
    }

    @Test
    fun systemSettingsChannelFindsFirstAvailableTarget() = runTest {
        val resolver = object : SettingsTargetResolver {
            override fun availableTarget(): String? = "action:android.settings.ETHERNET_SETTINGS"
            override fun open(target: String): Boolean = true
        }
        val channel = SystemSettingsChannel(resolver)

        val status = channel.probe()

        assertTrue(status.isAvailable)
        assertFalse(status.canApply)
        assertTrue(channel.openSystemSettings())
    }

    @Test
    fun systemSettingsChannelReportsMissingUi() = runTest {
        val resolver = object : SettingsTargetResolver {
            override fun availableTarget(): String? = null
            override fun open(target: String): Boolean = false
        }
        val channel = SystemSettingsChannel(resolver)

        val status = channel.probe()

        assertFalse(status.isAvailable)
        assertFalse(channel.openSystemSettings())
    }

    @Test
    fun registryIsolatesProbeFailureAndSortsByPriority() = runTest {
        val registry = ChannelRegistry(
            listOf(
                StubChannel(ChannelIds.IP_COMMAND),
                StubChannel(ChannelIds.CMD_ETHERNET),
                StubChannel(ChannelIds.SYSTEM_SETTINGS, canApply = false, probeThrows = true),
                StubChannel(ChannelIds.ETHERNET_BINDER, available = false),
            ),
        )

        val statuses = registry.probeAll()

        assertEquals(4, statuses.size)
        assertEquals(
            listOf(
                ChannelIds.SYSTEM_SETTINGS,
                ChannelIds.CMD_ETHERNET,
                ChannelIds.ETHERNET_BINDER,
                ChannelIds.IP_COMMAND,
            ),
            statuses.map { it.id },
        )
        assertEquals(ChannelState.UNAVAILABLE, statuses.first().state)
        assertTrue(statuses.first().reason.contains("探测异常"))
    }

    @Test
    fun applyOrderSkipsGuidanceAndUnavailableChannels() = runTest {
        val registry = ChannelRegistry(
            listOf(
                StubChannel(ChannelIds.IP_COMMAND),
                StubChannel(ChannelIds.SYSTEM_SETTINGS, canApply = false),
                StubChannel(ChannelIds.CMD_ETHERNET),
                StubChannel(ChannelIds.ETHERNET_BINDER, available = false),
            ),
        )

        val order = registry.applyOrder()

        assertEquals(listOf(ChannelIds.CMD_ETHERNET, ChannelIds.IP_COMMAND), order.map { it.id })
    }

    @Test
    fun applyOrderHonoursPreferredChannel() = runTest {
        val registry = ChannelRegistry(
            listOf(
                StubChannel(ChannelIds.CMD_ETHERNET),
                StubChannel(ChannelIds.IP_COMMAND),
            ),
        )

        val order = registry.applyOrder(ChannelIds.IP_COMMAND)

        assertEquals(listOf(ChannelIds.IP_COMMAND, ChannelIds.CMD_ETHERNET), order.map { it.id })
    }

    @Test
    fun cmdDialectIsRecognisedFromHelpText() {
        val full = CmdEthernetDialectParser.parse(
            """
            Ethernet service commands:
              set-ip-configuration <iface> <ip>/<prefix> [gateway] [dns...]
              set-dhcp <iface>
            """.trimIndent(),
        )
        assertEquals("set-ip-configuration", full.setIpToken)
        assertEquals("set-dhcp", full.setDhcpToken)

        val alternate = CmdEthernetDialectParser.parse(
            "Commands: set-ip-config, reset-dhcp",
        )
        assertEquals("set-ip-config", alternate.setIpToken)
        assertEquals("reset-dhcp", alternate.setDhcpToken)

        val missing = CmdEthernetDialectParser.parse("Commands: list, dump")
        assertNull(missing.setIpToken)
    }

    @Test
    fun cmdCommandIsBuiltFromDetectedToken() {
        val command = CmdEthernetChannel.buildSetIpCommand("set-ip-configuration", "eth0", plan)

        assertEquals(
            "cmd ethernet set-ip-configuration eth0 192.168.1.50/24 192.168.1.1 223.5.5.5",
            command,
        )
    }

    @Test
    fun cmdChannelReportsAbsentCommand() = runTest {
        val shell = FakeShell(responder = { ShellResult(127, "", "/system/bin/sh: cmd: not found") })

        val status = CmdEthernetChannel(shell).probe()

        assertFalse(status.isAvailable)
        assertTrue(status.reason.contains("not found"))
    }

    @Test
    fun cmdChannelReportsMissingStaticSyntax() = runTest {
        val shell = FakeShell(responder = { ShellResult(0, "Commands: list, dump", "") })

        val status = CmdEthernetChannel(shell).probe()

        assertFalse(status.isAvailable)
        assertTrue(status.reason.contains("静态配置子命令"))
    }

    @Test
    fun cmdChannelWorksWhenSyntaxIsKnown() = runTest {
        val shell = FakeShell(responder = { command ->
            if (command == "cmd ethernet help") {
                ShellResult(0, "Commands: set-ip-configuration, set-dhcp", "")
            } else {
                ShellResult(0, "", "")
            }
        })
        val channel = CmdEthernetChannel(shell)

        assertEquals(ChannelState.AVAILABLE, channel.probe().state)
        assertNull(channel.applyConfiguration("eth0", plan).failure)
        assertNull(channel.restoreDhcp("eth0").failure)
    }
}
