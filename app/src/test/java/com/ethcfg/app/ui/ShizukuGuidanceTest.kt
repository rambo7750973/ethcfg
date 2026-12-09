package com.ethcfg.app.ui

import com.ethcfg.app.channel.ChannelIds
import com.ethcfg.app.channel.ChannelState
import com.ethcfg.app.channel.ChannelStatus
import com.ethcfg.app.channel.PersistenceLevel
import com.ethcfg.app.shell.ShizukuState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuGuidanceTest {

    @Test
    fun notInstalledOffersInstallAction() {
        val guidance = ShizukuGuidance.forState(ShizukuState.NOT_INSTALLED)

        assertEquals("去安装", guidance.actionLabel)
        assertTrue(guidance.detail.contains("不需要 root"))
    }

    @Test
    fun serviceNotRunningOffersOpenAction() {
        val guidance = ShizukuGuidance.forState(ShizukuState.SERVICE_NOT_RUNNING)

        assertNotNull(guidance.actionLabel)
        assertTrue(guidance.detail.contains("启动"))
    }

    @Test
    fun notGrantedOffersPermissionAction() {
        val guidance = ShizukuGuidance.forState(ShizukuState.NOT_GRANTED)

        assertEquals("请求授权", guidance.actionLabel)
        assertTrue(guidance.detail.contains("允许"))
    }

    @Test
    fun readyHasNoCallToAction() {
        val guidance = ShizukuGuidance.forState(ShizukuState.READY)

        assertNull(guidance.actionLabel)
        assertTrue(guidance.title.contains("就绪"))
    }

    @Test
    fun everyStateHasATitleAndDetail() {
        for (state in ShizukuState.entries) {
            val guidance = ShizukuGuidance.forState(state)
            assertTrue(guidance.title.isNotBlank())
            assertTrue(guidance.detail.isNotBlank())
        }
    }

    @Test
    fun uiStateExposesSelectedSnapshotAndSystemSettingsStatus() {
        val status = ChannelStatus(
            id = ChannelIds.SYSTEM_SETTINGS,
            label = "系统以太网设置",
            state = ChannelState.AVAILABLE,
            reason = "可用",
            canApply = false,
            persistence = PersistenceLevel.PERSISTENT,
        )
        val uiState = UiState(
            selectedInterface = "eth0",
            channelStatuses = listOf(status),
            shizukuState = ShizukuState.READY,
        )

        assertNull(uiState.selectedSnapshot)
        assertEquals(ChannelIds.SYSTEM_SETTINGS, uiState.systemSettingsStatus?.id)
        assertFalse(uiState.systemSettingsStatus!!.canApply)
    }
}
