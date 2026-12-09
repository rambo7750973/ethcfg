package com.ethcfg.app.net

import com.ethcfg.app.domain.ConfigSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EthernetConfigParserTest {

    @Test
    fun detectsDhcpAssignment() {
        val text = """
            LinkProperties {InterfaceName: eth0
              LinkAddresses: [192.168.1.50/24]
              IpAssignment: DHCP
            }
        """.trimIndent()

        assertEquals(ConfigSource.DHCP, EthernetConfigParser.parseAssignment(text))
    }

    @Test
    fun detectsStaticAssignmentFromDumpsysStyleOutput() {
        val text = """
            Current Ethernet configuration:
              IpAssignment: STATIC
              LinkAddresses: [10.0.0.2/24]
        """.trimIndent()

        assertEquals(ConfigSource.STATIC, EthernetConfigParser.parseAssignment(text))
    }

    @Test
    fun missingOrEmptyInputIsUnknown() {
        assertEquals(ConfigSource.UNKNOWN, EthernetConfigParser.parseAssignment(""))
        assertEquals(ConfigSource.UNKNOWN, EthernetConfigParser.parseAssignment("   "))
        assertEquals(
            ConfigSource.UNKNOWN,
            EthernetConfigParser.parseAssignment("LinkAddresses: [10.0.0.2/24]"),
        )
        assertEquals(
            ConfigSource.UNKNOWN,
            EthernetConfigParser.parseAssignment("IpAssignment: something-else"),
        )
    }

    @Test
    fun tokenExtractionKeepsHelpOrder() {
        val help = "Commands: list, set-ip-configuration, set-dhcp, dump"

        val tokens = EthernetConfigParser.extractTokens(
            help,
            listOf("set-dhcp", "set-ip-configuration", "not-there"),
        )

        assertEquals(listOf("set-dhcp", "set-ip-configuration"), tokens)
    }

    @Test
    fun tokenExtractionOnEmptyHelpReturnsNothing() {
        assertTrue(EthernetConfigParser.extractTokens("", listOf("set-dhcp")).isEmpty())
    }
}
