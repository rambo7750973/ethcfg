package com.ethcfg.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FailureKindTest {

    @Test
    fun everyFailureKindHasAdvice() {
        for (kind in FailureKind.entries) {
            assertTrue("缺少建议文案：$kind", kind.advice.isNotBlank())
        }
    }

    @Test
    fun adviceTextsAreNotAllIdentical() {
        val distinct = FailureKind.entries.map { it.advice }.toSet()
        assertEquals(FailureKind.entries.size, distinct.size)
        assertNotEquals(
            FailureKind.PERMISSION_DENIED.advice,
            FailureKind.NO_USABLE_CHANNEL.advice,
        )
    }

    @Test
    fun permissionAdviceExplainsSystemRestrictionAndFallback() {
        assertTrue(FailureKind.PERMISSION_DENIED.advice.contains("Shizuku 不是 root"))
        assertTrue(FailureKind.PERMISSION_DENIED.advice.contains("系统以太网设置"))
        assertTrue(FailureKind.NOT_INSTALLED.advice.contains("Shizuku"))
        assertTrue(FailureKind.SERVICE_NOT_RUNNING.advice.contains("服务"))
        assertTrue(FailureKind.NOT_GRANTED.advice.contains("允许"))
    }

    @Test
    fun failureKindsAreClosedAndStable() {
        val names = FailureKind.entries.map { it.name }
        assertTrue(names.contains("NO_USABLE_CHANNEL"))
        assertTrue(names.contains("OVERRIDDEN_BY_SYSTEM"))
        assertFalse(names.contains(""))
    }
}
