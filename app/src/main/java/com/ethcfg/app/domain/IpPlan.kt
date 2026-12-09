package com.ethcfg.app.domain

/** IPv4 计算工具。全部用 Long 承载 32 位无符号值，避免 Int 的符号问题。 */
object IpMath {

    fun parseIpv4(text: String): Long? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('.')
        if (parts.size != 4) return null
        var value = 0L
        for (part in parts) {
            if (part.isEmpty() || part.length > 3) return null
            if (part.any { !it.isDigit() }) return null
            val octet = part.toIntOrNull() ?: return null
            if (octet !in 0..255) return null
            value = (value shl 8) or octet.toLong()
        }
        return value and 0xFFFFFFFFL
    }

    fun prefixToMask(prefixLength: Int): Long {
        val safe = prefixLength.coerceIn(0, 32)
        if (safe == 0) return 0L
        return (0xFFFFFFFFL shl (32 - safe)) and 0xFFFFFFFFL
    }

    fun network(address: Long, prefixLength: Int): Long = address and prefixToMask(prefixLength)

    fun sameSubnet(a: String, b: String, prefixLength: Int): Boolean {
        val left = parseIpv4(a) ?: return false
        val right = parseIpv4(b) ?: return false
        return network(left, prefixLength) == network(right, prefixLength)
    }

    fun toDotted(value: Long): String {
        val v = value and 0xFFFFFFFFL
        return listOf(
            (v shr 24) and 0xFF,
            (v shr 16) and 0xFF,
            (v shr 8) and 0xFF,
            v and 0xFF,
        ).joinToString(".")
    }
}

enum class IpField { ADDRESS, PREFIX, GATEWAY, DNS }

data class FieldIssue(
    val field: IpField,
    val message: String,
    val isWarning: Boolean = false,
)

/** 用户想要下发的 IPv4 配置。 */
data class IpPlan(
    val address: String = "",
    val prefixLength: Int = 24,
    val gateway: String = "",
    val dns: List<String> = emptyList(),
) {
    fun normalizedAddress(): String = address.trim()

    fun normalizedGateway(): String = gateway.trim()

    fun normalizedDns(): List<String> = dns.map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * 返回全部问题。[FieldIssue.isWarning] 为 true 的问题不阻止下发，但必须让用户确认。
     */
    fun validate(): List<FieldIssue> {
        val issues = ArrayList<FieldIssue>()

        if (IpMath.parseIpv4(address) == null) {
            issues += FieldIssue(IpField.ADDRESS, "请输入合法的 IPv4 地址，例如 192.168.1.50")
        }
        if (prefixLength !in 0..32) {
            issues += FieldIssue(IpField.PREFIX, "前缀长度必须在 0 到 32 之间")
        }
        val gatewayText = normalizedGateway()
        if (gatewayText.isNotEmpty()) {
            if (IpMath.parseIpv4(gatewayText) == null) {
                issues += FieldIssue(IpField.GATEWAY, "网关不是合法的 IPv4 地址")
            } else if (IpMath.parseIpv4(address) != null && prefixLength in 0..32) {
                if (!IpMath.sameSubnet(address, gatewayText, prefixLength)) {
                    issues += FieldIssue(
                        IpField.GATEWAY,
                        "网关与地址不在同一子网，设备可能无法访问该网关",
                        isWarning = true,
                    )
                }
            }
        }
        for (entry in normalizedDns()) {
            if (IpMath.parseIpv4(entry) == null) {
                issues += FieldIssue(IpField.DNS, "DNS 不是合法的 IPv4 地址：$entry")
            }
        }
        return issues
    }

    fun blockingIssues(): List<FieldIssue> = validate().filter { !it.isWarning }

    /** 下发用的一行参数表示，例如 192.168.1.50/24 192.168.1.1 223.5.5.5 */
    fun toCommandArgs(): String {
        val dnsPart = normalizedDns().joinToString(" ")
        val base = "${normalizedAddress()}/$prefixLength"
        val gatewayPart = normalizedGateway()
        return listOf(base, gatewayPart, dnsPart)
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    }
}
