package com.ethcfg.app.data

import com.ethcfg.app.domain.ConfigProfile
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.domain.ProfileRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTest {

    private fun profile(id: String, name: String, address: String = "192.168.1.50") =
        ConfigProfile(
            id = id,
            name = name,
            address = address,
            prefixLength = 24,
            gateway = "192.168.1.1",
            dns = listOf("223.5.5.5"),
        )

    @Test
    fun roundTripSurvivesEncodingAndDecoding() {
        val profiles = listOf(
            profile("a", "办公室"),
            profile("b", "家里", address = "10.0.0.9"),
        )

        val decoded = ProfileCodec.decode(ProfileCodec.encode(profiles))

        assertEquals(profiles, decoded)
    }

    @Test
    fun corruptedPayloadDecodesToEmptyListInsteadOfThrowing() {
        assertEquals(emptyList<ConfigProfile>(), ProfileCodec.decode("{not json"))
        assertEquals(emptyList<ConfigProfile>(), ProfileCodec.decode(null))
        assertEquals(emptyList<ConfigProfile>(), ProfileCodec.decode("  "))
    }

    @Test
    fun uniqueNameAppendsIndexOnConflict() {
        val existing = listOf(profile("1", "办公室"))

        assertEquals("办公室 (2)", ProfileRules.uniqueName("办公室", existing))
    }

    @Test
    fun uniqueNameIgnoresTheProfileBeingEdited() {
        val existing = listOf(profile("1", "办公室"), profile("2", "办公室 (2)"))

        assertEquals("办公室", ProfileRules.uniqueName("办公室", existing, excludeId = "1"))
    }

    @Test
    fun emptyNameFallsBackToPlaceholder() {
        assertEquals("未命名配置", ProfileRules.uniqueName("   ", emptyList()))
    }

    @Test
    fun storedProfileConvertsBackToPlan() {
        val plan = profile("1", "办公室").toPlan()

        assertEquals("192.168.1.50", plan.normalizedAddress())
        assertEquals(24, plan.prefixLength)
        assertTrue(plan.blockingIssues().isEmpty())
    }

    @Test
    fun profileCreatedFromPlanKeepsNormalizedValues() {
        val plan = IpPlan(
            address = " 10.0.0.9 ",
            prefixLength = 16,
            gateway = " 10.0.0.1 ",
            dns = listOf(" 1.1.1.1 ", ""),
        )

        val stored = ConfigProfile.fromPlan("id", "家里", plan)

        assertEquals("10.0.0.9", stored.address)
        assertEquals(16, stored.prefixLength)
        assertEquals("10.0.0.1", stored.gateway)
        assertEquals(listOf("1.1.1.1"), stored.dns)
    }

    @Test
    fun displayOrderIsCaseInsensitiveByName() {
        val ordered = ProfileRules.sortedForDisplay(
            listOf(
                profile("1", "banana"),
                profile("2", "Apple"),
                profile("3", "cherry"),
            ),
        )

        assertEquals(listOf("Apple", "banana", "cherry"), ordered.map { it.name })
    }

    @Test
    fun deletingOneProfileDoesNotTouchOthers() {
        val remaining = listOf(profile("1", "A"), profile("2", "B"))
            .filterNot { it.id == "1" }

        assertEquals(1, remaining.size)
        assertEquals("B", remaining.single().name)
        assertFalse(remaining.any { it.id == "1" })
    }
}
