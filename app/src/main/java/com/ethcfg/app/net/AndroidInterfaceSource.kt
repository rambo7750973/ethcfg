package com.ethcfg.app.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

/** 平台实现：枚举接口并读取地址。普通应用权限即可，不需要提权。 */
class AndroidInterfaceSource : RawInterfaceSource {

    override fun list(): List<String> {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        return interfaces.toList().map { it.name }
    }

    override fun read(name: String): RawInterface {
        val networkInterface = NetworkInterface.getByName(name)
            ?: throw IllegalStateException("接口不存在：$name")
        val mac = try {
            networkInterface.hardwareAddress?.joinToString(":") { byte ->
                "%02X".format(byte.toInt() and 0xFF)
            }
        } catch (t: Throwable) {
            null
        }
        val addressV4 = try {
            networkInterface.interfaceAddresses.firstOrNull { it.address is Inet4Address }
        } catch (t: Throwable) {
            null
        }
        return RawInterface(
            name = name,
            isUp = try {
                networkInterface.isUp
            } catch (t: Throwable) {
                false
            },
            isLoopback = try {
                networkInterface.isLoopback
            } catch (t: Throwable) {
                false
            },
            macAddress = mac,
            ipv4 = addressV4?.address?.hostAddress,
            prefixLength = addressV4?.networkPrefixLength?.toInt() ?: 0,
        )
    }
}

/**
 * 从 ConnectivityManager 补充网关与 DNS。
 *
 * 拿不到任何信息时返回 UNKNOWN，绝不猜测地址来源。
 */
class AndroidLinkInfo(context: Context) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    fun enrich(interfaceName: String): LinkExtra {
        val manager = connectivityManager
            ?: return LinkExtra(null, emptyList(), com.ethcfg.app.domain.ConfigSource.UNKNOWN)
        val linkProperties = findLinkProperties(manager, interfaceName)
            ?: return LinkExtra(null, emptyList(), com.ethcfg.app.domain.ConfigSource.UNKNOWN)
        val gateway = linkProperties.routes
            .firstOrNull { route ->
                route.destination.prefixLength == 0 && route.gateway is Inet4Address
            }
            ?.gateway
            ?.hostAddress
        val dns = linkProperties.dnsServers
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
        return LinkExtra(
            gateway = gateway,
            dns = dns,
            source = EthernetConfigParser.parseAssignment(linkProperties.toString()),
        )
    }

    @Suppress("DEPRECATION") // allNetworks 只是被标记为废弃，仍可用于遍历所有网络。
    private fun findLinkProperties(manager: ConnectivityManager, interfaceName: String): LinkProperties? {
        val networks = try {
            manager.allNetworks
        } catch (t: Throwable) {
            return null
        }
        for (network in networks) {
            val capabilities = try {
                manager.getNetworkCapabilities(network)
            } catch (t: Throwable) {
                null
            }
            val isEthernet = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            if (!isEthernet) continue
            val properties = try {
                manager.getLinkProperties(network)
            } catch (t: Throwable) {
                null
            } ?: continue
            if (properties.interfaceName != interfaceName) continue
            return properties
        }
        return null
    }
}
