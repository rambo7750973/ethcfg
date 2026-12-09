package com.ethcfg.app.net

import com.ethcfg.app.domain.ConfigSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InterfaceReaderTest {

    private class FakeSource(
        private val entries: Map<String, RawInterface>,
        private val failName: String? = null,
    ) : RawInterfaceSource {
        override fun list(): List<String> = entries.keys.toList()

        override fun read(name: String): RawInterface {
            if (name == failName) throw IllegalStateException("读取失败")
            return entries[name] ?: throw IllegalStateException("接口不存在：$name")
        }
    }

    private fun raw(
        name: String,
        up: Boolean = true,
        loopback: Boolean = false,
        ipv4: String? = null,
        prefix: Int = 0,
    ) = RawInterface(
        name = name,
        isUp = up,
        isLoopback = loopback,
        macAddress = "00:11:22:33:44:55",
        ipv4 = ipv4,
        prefixLength = prefix,
    )

    @Test
    fun interfaceWithAddressIsReported() {
        val source = FakeSource(mapOf("eth0" to raw("eth0", ipv4 = "192.168.1.50", prefix = 24)))
        val reader = InterfaceReader(source) {
            LinkExtra("192.168.1.1", listOf("223.5.5.5"), ConfigSource.DHCP)
        }

        val snapshots = reader.readAll()

        assertEquals(1, snapshots.size)
        val snapshot = snapshots[0]
        assertEquals("eth0", snapshot.name)
        assertTrue(snapshot.isUp)
        assertEquals("192.168.1.50", snapshot.ipv4)
        assertEquals(24, snapshot.prefixLength)
        assertEquals("192.168.1.1", snapshot.gateway)
        assertEquals(listOf("223.5.5.5"), snapshot.dns)
        assertEquals(ConfigSource.DHCP, snapshot.source)
        assertNull(snapshot.readError)
    }

    @Test
    fun interfaceWithoutAddressKeepsLinkAndMac() {
        val source = FakeSource(mapOf("eth0" to raw("eth0")))
        val reader = InterfaceReader(source)

        val snapshot = reader.readAll().single()

        assertNull(snapshot.ipv4)
        assertFalse(snapshot.hasIpv4)
        assertTrue(snapshot.isUp)
        assertEquals("00:11:22:33:44:55", snapshot.macAddress)
        assertEquals(ConfigSource.UNKNOWN, snapshot.source)
        assertNull(snapshot.readError)
    }

    @Test
    fun linkDownIsMarkedNotConnected() {
        val source = FakeSource(mapOf("eth0" to raw("eth0", up = false)))
        val reader = InterfaceReader(source)

        val snapshot = reader.readAll().single()

        assertFalse(snapshot.isUp)
        assertNull(snapshot.ipv4)
    }

    @Test
    fun readsAreLiveOnEveryCall() {
        val entries = mutableMapOf("eth0" to raw("eth0", ipv4 = "192.168.1.50", prefix = 24))
        val source = object : RawInterfaceSource {
            override fun list(): List<String> = entries.keys.toList()
            override fun read(name: String): RawInterface = entries.getValue(name)
        }
        val reader = InterfaceReader(source)

        assertEquals("192.168.1.50", reader.readAll().single().ipv4)

        entries["eth0"] = raw("eth0", ipv4 = "192.168.1.99", prefix = 24)

        assertEquals("192.168.1.99", reader.readAll().single().ipv4)
    }

    @Test
    fun readFailureOnlyAffectsThatInterface() {
        val source = FakeSource(
            entries = mapOf(
                "eth0" to raw("eth0", ipv4 = "192.168.1.50", prefix = 24),
                "eth1" to raw("eth1"),
            ),
            failName = "eth1",
        )
        val reader = InterfaceReader(source)

        val snapshots = reader.readAll()

        assertEquals(2, snapshots.size)
        val broken = snapshots.first { it.name == "eth1" }
        val healthy = snapshots.first { it.name == "eth0" }
        assertNotNull(broken.readError)
        assertNull(broken.ipv4)
        assertNull(healthy.readError)
        assertEquals("192.168.1.50", healthy.ipv4)
    }

    @Test
    fun readOneReturnsErrorInsteadOfThrowing() {
        val source = FakeSource(mapOf("eth0" to raw("eth0")), failName = "eth0")
        val reader = InterfaceReader(source)

        val snapshot = reader.readOne("eth0")

        assertNotNull(snapshot)
        assertNotNull(snapshot?.readError)
    }

    @Test
    fun recognisesEthernetLikeNamesAndExcludesOthers() {
        assertTrue(InterfaceRules.isCandidateName("eth0"))
        assertTrue(InterfaceRules.isCandidateName("eth1"))
        assertTrue(InterfaceRules.isCandidateName("usb0"))
        assertTrue(InterfaceRules.isCandidateName("rndis0"))
        assertFalse(InterfaceRules.isCandidateName("wlan0"))
        assertFalse(InterfaceRules.isCandidateName("lo"))
        assertFalse(InterfaceRules.isCandidateName("rmnet_data0"))
        assertFalse(InterfaceRules.isCandidateName("tun0"))
        assertFalse(InterfaceRules.isCandidateName("p2p0"))
    }

    @Test
    fun filtersOutWifiAndLoopbackFromList() {
        val source = FakeSource(
            mapOf(
                "eth1" to raw("eth1", ipv4 = "10.0.0.2", prefix = 24),
                "usb0" to raw("usb0", ipv4 = "10.1.0.2", prefix = 24),
                "rndis0" to raw("rndis0"),
                "wlan0" to raw("wlan0", ipv4 = "192.168.0.5", prefix = 24),
                "lo" to raw("lo", loopback = true, ipv4 = "127.0.0.1", prefix = 8),
            ),
        )
        val reader = InterfaceReader(source)

        val names = reader.readAll().map { it.name }

        assertEquals(listOf("eth1", "rndis0", "usb0"), names)
    }
}
