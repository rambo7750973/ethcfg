package com.ethcfg.app.diag

import com.ethcfg.app.channel.ChannelState
import com.ethcfg.app.channel.ChannelStatus
import com.ethcfg.app.channel.PersistenceLevel
import com.ethcfg.app.domain.ApplyOutcome
import com.ethcfg.app.domain.ApplyStatus
import com.ethcfg.app.domain.ChannelAttempt
import com.ethcfg.app.domain.ConfigSource
import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {

    private val device = DeviceInfo(
        manufacturer = "TestVendor",
        model = "TestModel",
        androidVersion = "14",
        sdkInt = 34,
        appVersion = "0.1.0",
        shizukuState = "READY",
    )

    private val snapshot = InterfaceSnapshot(
        name = "eth0",
        isUp = true,
        macAddress = "00:11:22:33:44:55",
        ipv4 = "192.168.1.50",
        prefixLength = 24,
        gateway = "192.168.1.1",
        dns = listOf("223.5.5.5"),
        source = ConfigSource.DHCP,
    )

    private val status = ChannelStatus(
        id = "ip-command",
        label = "ip 命令（Shizuku）",
        state = ChannelState.AVAILABLE,
        reason = "可执行 ip 命令",
        canApply = true,
        persistence = PersistenceLevel.UNTIL_SYSTEM_REFRESH,
    )

    @Test
    fun reportContainsEveryRequiredSection() {
        val report = Diagnostics.build(device, listOf(snapshot), listOf(status))

        assertTrue(report.contains("## 设备"))
        assertTrue(report.contains("## 有线接口"))
        assertTrue(report.contains("## 通道探测"))
        assertTrue(report.contains("## 说明"))
        assertTrue(report.contains("TestVendor"))
        assertTrue(report.contains("TestModel"))
        assertTrue(report.contains("API 34"))
    }

    @Test
    fun reportDescribesInterfacesAndChannels() {
        val report = Diagnostics.build(device, listOf(snapshot), listOf(status))

        assertTrue(report.contains("eth0"))
        assertTrue(report.contains("192.168.1.50/24"))
        assertTrue(report.contains("192.168.1.1"))
        assertTrue(report.contains("223.5.5.5"))
        assertTrue(report.contains("DHCP"))
        assertTrue(report.contains("ip-command"))
        assertTrue(report.contains("[AVAILABLE]"))
    }

    @Test
    fun reportHandlesEmptyStateWithoutCrashing() {
        val report = Diagnostics.build(device, emptyList(), emptyList())

        assertTrue(report.contains("未检测到有线接口"))
        assertTrue(report.contains("尚未探测"))
    }

    @Test
    fun reportMentionsReadFailuresExplicitly() {
        val broken = snapshot.copy(readError = "读取失败", ipv4 = null)
        val report = Diagnostics.build(device, listOf(broken), emptyList())

        assertTrue(report.contains("读取失败"))
    }

    @Test
    fun reportCarriesNoCredentialFields() {
        val report = Diagnostics.build(device, listOf(snapshot), listOf(status)).lowercase()

        assertFalse(report.contains("password"))
        assertFalse(report.contains("token"))
        assertFalse(report.contains("secret"))
    }

    @Test
    fun extraLinesAreIncludedWhenProvided() {
        val report = Diagnostics.build(
            device,
            listOf(snapshot),
            listOf(status),
            extraLines = listOf("首选通道：auto"),
        )

        assertTrue(report.contains("## 附加"))
        assertTrue(report.contains("首选通道：auto"))
    }

    @Test
    fun reportIncludesTheLatestFailedApplyAndChannelDetails() {
        val outcome = ApplyOutcome(
            status = ApplyStatus.FAILED,
            plan = IpPlan(),
            failure = FailureKind.PERMISSION_DENIED,
            attempts = listOf(
                ChannelAttempt(
                    channelId = "ip-command",
                    channelLabel = "ip 命令（Shizuku）",
                    failure = FailureKind.PERMISSION_DENIED,
                    detail = "ip addr add -> Operation not permitted",
                ),
            ),
        )

        val report = Diagnostics.build(
            device,
            listOf(snapshot),
            listOf(status),
            recentApplyOutcome = outcome,
        )

        assertTrue(report.contains("## 最近一次配置结果"))
        assertTrue(report.contains("PERMISSION_DENIED"))
        assertTrue(report.contains("Operation not permitted"))
    }
}
