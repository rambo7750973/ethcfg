package com.ethcfg.app.net

import com.ethcfg.app.domain.ConfigSource
import com.ethcfg.app.domain.InterfaceSnapshot

/** 平台给的原始信息，不含网关/DNS（那些来自连接管理服务）。 */
data class RawInterface(
    val name: String,
    val isUp: Boolean,
    val isLoopback: Boolean,
    val macAddress: String?,
    val ipv4: String?,
    val prefixLength: Int,
)

/** 补充信息：网关、DNS、以及配置来源。 */
data class LinkExtra(
    val gateway: String?,
    val dns: List<String>,
    val source: ConfigSource,
)

interface RawInterfaceSource {
    fun list(): List<String>
    fun read(name: String): RawInterface
}

/**
 * 接口识别规则：不硬编码 eth0，改为按链路特征判断。
 *
 * 手机上的有线网卡在不同 ROM 里可能叫 eth0 / eth1 / usb0 / rndis0，而 Wi-Fi、
 * 蜂窝、隧道接口必须排除。
 */
object InterfaceRules {

    private val excludedPrefixes = listOf(
        "lo", "wlan", "ap", "p2p", "rmnet", "ccmni", "tun", "tap", "ppp",
        "dummy", "sit", "ip6", "v4-", "gre", "ipsec", "swlan", "nan",
    )

    private val ethernetPrefixes = listOf("eth", "usb", "rndis", "en")

    fun isCandidateName(name: String): Boolean {
        val normalized = name.lowercase()
        if (normalized.isEmpty()) return false
        if (normalized == "lo") return false
        if (excludedPrefixes.any { normalized.startsWith(it) }) return false
        return ethernetPrefixes.any { normalized.startsWith(it) }
    }

    fun isCandidate(raw: RawInterface): Boolean =
        !raw.isLoopback && isCandidateName(raw.name)
}

/**
 * 把平台接口读成 [InterfaceSnapshot]。
 *
 * 语义要求：某个接口读失败只影响该接口，其余接口照常返回。
 */
class InterfaceReader(
    private val source: RawInterfaceSource,
    private val enrich: (String) -> LinkExtra = { LinkExtra(null, emptyList(), ConfigSource.UNKNOWN) },
) {

    fun readAll(): List<InterfaceSnapshot> {
        val result = ArrayList<InterfaceSnapshot>()
        val names = try {
            source.list()
        } catch (t: Throwable) {
            return emptyList()
        }
        for (name in names) {
            val raw = try {
                source.read(name)
            } catch (t: Throwable) {
                if (InterfaceRules.isCandidateName(name)) {
                    result += failedSnapshot(name, t)
                }
                continue
            }
            if (!InterfaceRules.isCandidate(raw)) continue
            val extra = try {
                enrich(name)
            } catch (t: Throwable) {
                LinkExtra(null, emptyList(), ConfigSource.UNKNOWN)
            }
            result += InterfaceSnapshot(
                name = raw.name,
                isUp = raw.isUp,
                macAddress = raw.macAddress,
                ipv4 = raw.ipv4,
                prefixLength = raw.prefixLength,
                gateway = extra.gateway,
                dns = extra.dns,
                source = extra.source,
            )
        }
        return result.sortedBy { it.name }
    }

    fun readOne(name: String): InterfaceSnapshot? = try {
        val raw = source.read(name)
        val extra = try {
            enrich(name)
        } catch (t: Throwable) {
            LinkExtra(null, emptyList(), ConfigSource.UNKNOWN)
        }
        InterfaceSnapshot(
            name = raw.name,
            isUp = raw.isUp,
            macAddress = raw.macAddress,
            ipv4 = raw.ipv4,
            prefixLength = raw.prefixLength,
            gateway = extra.gateway,
            dns = extra.dns,
            source = extra.source,
        )
    } catch (t: Throwable) {
        failedSnapshot(name, t)
    }

    private fun failedSnapshot(name: String, t: Throwable): InterfaceSnapshot = InterfaceSnapshot(
        name = name,
        isUp = false,
        macAddress = null,
        ipv4 = null,
        prefixLength = 0,
        gateway = null,
        dns = emptyList(),
        source = ConfigSource.UNKNOWN,
        readError = t.message ?: t.javaClass.simpleName,
    )
}
