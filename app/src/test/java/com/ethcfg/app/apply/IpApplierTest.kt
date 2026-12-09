package com.ethcfg.app.apply

import com.ethcfg.app.channel.ChannelExecution
import com.ethcfg.app.channel.ChannelIds
import com.ethcfg.app.channel.ChannelRegistry
import com.ethcfg.app.channel.ChannelState
import com.ethcfg.app.channel.ChannelStatus
import com.ethcfg.app.channel.ConfigChannel
import com.ethcfg.app.channel.PersistenceLevel
import com.ethcfg.app.domain.ApplyStatus
import com.ethcfg.app.domain.Delayer
import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.net.InterfaceReader
import com.ethcfg.app.net.RawInterface
import com.ethcfg.app.net.RawInterfaceSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpApplierTest {

    private val iface = "eth0"
    private val target = IpPlan(
        address = "192.168.1.50",
        prefixLength = 24,
        gateway = "192.168.1.1",
    )

    private fun raw(ipv4: String?, prefix: Int = 24) = RawInterface(
        name = iface,
        isUp = true,
        isLoopback = false,
        macAddress = "00:11:22:33:44:55",
        ipv4 = ipv4,
        prefixLength = prefix,
    )

    private class ScriptedSource : RawInterfaceSource {
        val entries = LinkedHashMap<String, RawInterface>()
        var onRead: ((String, Int) -> RawInterface?)? = null
        private val counts = HashMap<String, Int>()

        override fun list(): List<String> = entries.keys.toList()

        override fun read(name: String): RawInterface {
            val count = (counts[name] ?: 0) + 1
            counts[name] = count
            onRead?.invoke(name, count)?.let { return it }
            return entries[name] ?: throw IllegalStateException("接口不存在：$name")
        }
    }

    private class FakeDelayer : Delayer {
        val sleeps = mutableListOf<Long>()

        override suspend fun sleep(millis: Long) {
            sleeps += millis
        }
    }

    private class RecordingChannel(
        override val id: String,
        var available: Boolean = true,
        private val applyFailure: FailureKind? = null,
        private val behavior: (String, IpPlan) -> Unit = { _, _ -> },
    ) : ConfigChannel {

        override val label: String = id
        override val persistence: PersistenceLevel = PersistenceLevel.UNTIL_REBOOT
        override val canApply: Boolean = true

        val applied = mutableListOf<Pair<String, IpPlan>>()
        var restoreDhcpCalls = 0
        var restoreSnapshotCalls = 0

        override suspend fun probe(): ChannelStatus = ChannelStatus(
            id = id,
            label = label,
            state = if (available) ChannelState.AVAILABLE else ChannelState.UNAVAILABLE,
            reason = "stub",
            canApply = canApply,
            persistence = persistence,
        )

        override suspend fun applyConfiguration(
            interfaceName: String,
            plan: IpPlan,
        ): ChannelExecution {
            applied += interfaceName to plan
            behavior(interfaceName, plan)
            return ChannelExecution(applyFailure, null)
        }

        override suspend fun restoreDhcp(interfaceName: String): ChannelExecution {
            restoreDhcpCalls += 1
            return ChannelExecution.success()
        }

        override suspend fun restoreSnapshot(
            interfaceName: String,
            snapshot: InterfaceSnapshot,
        ): ChannelExecution {
            restoreSnapshotCalls += 1
            return ChannelExecution.success()
        }
    }

    private fun applier(
        source: ScriptedSource,
        delayer: FakeDelayer,
        vararg channels: ConfigChannel,
    ) = IpApplier(InterfaceReader(source), ChannelRegistry(channels.toList()), delayer)

    @Test
    fun reportsAppliedOnlyAfterReadBackMatches() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("cmd-ethernet") { name, plan ->
            source.entries[name] = raw(plan.address, plan.prefixLength)
        }

        val outcome = applier(source, delayer, channel).apply(iface, target)

        assertEquals(ApplyStatus.APPLIED, outcome.status)
        assertEquals(ChannelIds.CMD_ETHERNET, outcome.channelId)
        assertEquals("192.168.1.50", outcome.observed?.ipv4)
        assertEquals(listOf(300L, 1_200L, 2_500L), delayer.sleeps)
    }

    @Test
    fun reportsNotEffectiveWhenAddressNeverChanges() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("ip-command")

        val outcome = applier(source, delayer, channel).apply(iface, target)

        assertEquals(ApplyStatus.NOT_EFFECTIVE, outcome.status)
        assertEquals(FailureKind.NOT_EFFECTIVE, outcome.failure)
        assertEquals("10.0.0.2", outcome.observed?.ipv4)
        assertNotNull(outcome.rollbackNote)
    }

    @Test
    fun reportsOverriddenWhenAddressReverts() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        source.onRead = { name, count ->
            if (name == iface && count >= 3) raw("10.0.0.2") else null
        }
        val channel = RecordingChannel("ip-command") { name, plan ->
            source.entries[name] = raw(plan.address, plan.prefixLength)
        }

        val outcome = applier(source, delayer, channel).apply(iface, target)

        assertEquals(ApplyStatus.OVERRIDDEN, outcome.status)
        assertEquals(FailureKind.OVERRIDDEN_BY_SYSTEM, outcome.failure)
        assertEquals(listOf(300L, 1_200L), delayer.sleeps)
    }

    @Test
    fun reportsTimeoutWhenReadsFail() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        source.onRead = { _, count ->
            if (count >= 2) throw IllegalStateException("read fail") else null
        }
        val channel = RecordingChannel("ip-command")

        val outcome = applier(source, delayer, channel).apply(iface, target)

        assertEquals(ApplyStatus.TIMEOUT, outcome.status)
        assertEquals(FailureKind.TIMEOUT, outcome.failure)
    }

    @Test
    fun retriesNextChannelInPriorityOrder() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        val failing = RecordingChannel(ChannelIds.ETHERNET_BINDER)
        val working = RecordingChannel(ChannelIds.IP_COMMAND) { name, plan ->
            source.entries[name] = raw(plan.address, plan.prefixLength)
        }

        val outcome = applier(source, delayer, failing, working).apply(iface, target)

        assertEquals(ApplyStatus.APPLIED, outcome.status)
        assertEquals(ChannelIds.IP_COMMAND, outcome.channelId)
        assertEquals(2, outcome.attempts.size)
        assertEquals(FailureKind.NOT_EFFECTIVE, outcome.attempts[0].failure)
        assertEquals(ChannelIds.ETHERNET_BINDER, outcome.attempts[0].channelId)
        assertEquals(ChannelIds.IP_COMMAND, outcome.attempts[1].channelId)
    }

    @Test
    fun reportsExecutionFailureAndRollsBack() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("cmd-ethernet", applyFailure = FailureKind.PERMISSION_DENIED)

        val outcome = applier(source, delayer, channel).apply(iface, target)

        assertEquals(ApplyStatus.FAILED, outcome.status)
        assertEquals(FailureKind.PERMISSION_DENIED, outcome.failure)
        assertEquals(1, outcome.attempts.size)
        assertTrue(outcome.rolledBack)
        assertNotNull(outcome.rollbackNote)
    }

    @Test
    fun reportsNoChannelWhenNothingIsUsable() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("ip-command", available = false)

        val outcome = applier(source, delayer, channel).apply(iface, target)

        assertEquals(ApplyStatus.NO_CHANNEL, outcome.status)
        assertEquals(FailureKind.NO_USABLE_CHANNEL, outcome.failure)
        assertTrue(channel.applied.isEmpty())
    }

    @Test
    fun refusesInvalidInputBeforeTouchingAnyChannel() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("ip-command")

        val outcome = applier(source, delayer, channel)
            .apply(iface, IpPlan(address = "999.1.1.1", prefixLength = 24))

        assertEquals(ApplyStatus.FAILED, outcome.status)
        assertEquals(FailureKind.INVALID_INPUT, outcome.failure)
        assertTrue(channel.applied.isEmpty())
    }

    @Test
    fun saysItCannotRecoverWhenNoSnapshotExists() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        source.onRead = { _, _ -> throw IllegalStateException("read fail") }
        val channel = RecordingChannel("ip-command")

        val outcome = applier(source, delayer, channel).apply(iface, target)

        assertNotNull(outcome.rollbackNote)
        assertTrue(outcome.rollbackNote!!.contains("没有可用的配置快照"))
    }

    @Test
    fun onlyTouchesTheSelectedInterface() = runTest {
        val source = ScriptedSource().apply {
            entries["eth0"] = raw("10.0.0.2")
            entries["eth1"] = RawInterface("eth1", true, false, "AA:BB", "10.1.0.2", 24)
        }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("cmd-ethernet") { name, plan ->
            source.entries[name] = RawInterface(name, true, false, "AA:BB", plan.address, plan.prefixLength)
        }

        val outcome = applier(source, delayer, channel).apply("eth0", target)

        assertEquals(ApplyStatus.APPLIED, outcome.status)
        assertEquals(listOf("eth0"), channel.applied.map { it.first })
        assertEquals("10.1.0.2", source.entries["eth1"]?.ipv4)
    }

    @Test
    fun restoreDhcpSucceedsOnlyWhenAnAddressAppears() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("192.168.1.77") }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("cmd-ethernet")

        val outcome = applier(source, delayer, channel).restoreDhcp(iface)

        assertEquals(ApplyStatus.APPLIED, outcome.status)
        assertEquals(1, channel.restoreDhcpCalls)
        assertTrue(outcome.message.contains("DHCP"))
    }

    @Test
    fun restoreDhcpReportsPendingWhenNoAddressArrives() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw(null, 0) }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("cmd-ethernet")

        val outcome = applier(source, delayer, channel).restoreDhcp(iface)

        assertEquals(ApplyStatus.TIMEOUT, outcome.status)
        assertEquals(FailureKind.TIMEOUT, outcome.failure)
        assertTrue(outcome.message.contains("尚未获得地址"))
    }

    @Test
    fun failureAlwaysCarriesARollbackNote() = runTest {
        val source = ScriptedSource().apply { entries[iface] = raw("10.0.0.2") }
        val delayer = FakeDelayer()
        val channel = RecordingChannel("ip-command", applyFailure = FailureKind.IO_ERROR)

        val outcome = applier(source, delayer, channel).apply(iface, target)

        assertFalse(outcome.isSuccess)
        assertNotNull(outcome.rollbackNote)
        assertTrue(outcome.rollbackNote!!.isNotBlank())
    }
}
