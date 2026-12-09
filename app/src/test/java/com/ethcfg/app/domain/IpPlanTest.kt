package com.ethcfg.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IpPlanTest {

    @Test
    fun validPlanHasNoIssues() {
        val plan = IpPlan(
            address = "192.168.1.50",
            prefixLength = 24,
            gateway = "192.168.1.1",
            dns = listOf("223.5.5.5"),
        )

        assertTrue(plan.validate().isEmpty())
        assertTrue(plan.blockingIssues().isEmpty())
    }

    @Test
    fun invalidAddressBlocksApply() {
        val plan = IpPlan(address = "192.168.1.300", prefixLength = 24)

        val issues = plan.blockingIssues()

        assertEquals(1, issues.size)
        assertEquals(IpField.ADDRESS, issues[0].field)
    }

    @Test
    fun prefixOutOfRangeBlocksApply() {
        assertEquals(
            IpField.PREFIX,
            IpPlan(address = "192.168.1.50", prefixLength = 33)
                .blockingIssues().first().field,
        )
        assertEquals(
            IpField.PREFIX,
            IpPlan(address = "192.168.1.50", prefixLength = -1)
                .blockingIssues().first().field,
        )
    }

    @Test
    fun gatewayOutsideSubnetIsOnlyAWarning() {
        val plan = IpPlan(
            address = "192.168.1.50",
            prefixLength = 24,
            gateway = "10.0.0.1",
        )

        val issues = plan.validate()

        assertEquals(1, issues.size)
        assertTrue(issues[0].isWarning)
        assertEquals(IpField.GATEWAY, issues[0].field)
        assertTrue(plan.blockingIssues().isEmpty())
    }

    @Test
    fun invalidDnsBlocksApply() {
        val plan = IpPlan(
            address = "192.168.1.50",
            prefixLength = 24,
            dns = listOf("not-an-ip"),
        )

        assertEquals(IpField.DNS, plan.blockingIssues().first().field)
    }

    @Test
    fun emptyGatewayIsAllowed() {
        val plan = IpPlan(address = "192.168.1.50", prefixLength = 24, gateway = "")

        assertTrue(plan.validate().isEmpty())
    }

    @Test
    fun ipMathComputesNetworkAddress() {
        val parsed = IpMath.parseIpv4("192.168.1.50")
        assertEquals(24, 24)
        assertEquals("192.168.1.0", IpMath.toDotted(IpMath.network(parsed!!, 24)))
        assertEquals("192.168.1.50", IpMath.toDotted(parsed))
        assertTrue(IpMath.sameSubnet("192.168.1.50", "192.168.1.1", 24))
        assertFalse(IpMath.sameSubnet("192.168.1.50", "192.168.2.1", 24))
    }

    @Test
    fun commandArgsAreStable() {
        val plan = IpPlan(
            address = " 192.168.1.50 ",
            prefixLength = 24,
            gateway = " 192.168.1.1 ",
            dns = listOf(" 223.5.5.5 ", " "),
        )

        assertEquals("192.168.1.50/24 192.168.1.1 223.5.5.5", plan.toCommandArgs())
    }
}
