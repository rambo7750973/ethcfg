package com.ethcfg.app.net

import com.ethcfg.app.domain.ConfigSource

/**
 * 从系统侧文本（LinkProperties 描述或 `dumpsys ethernet` / `cmd ethernet` 输出）里识别地址来源。
 *
 * 识别不出来就返回 [ConfigSource.UNKNOWN]。不要因为「看起来像」就断言是 DHCP。
 */
object EthernetConfigParser {

    fun parseAssignment(text: String): ConfigSource {
        if (text.isBlank()) return ConfigSource.UNKNOWN
        val lines = text.lowercase().lines()
        for (line in lines) {
            if (!(line.contains("ipassignment") || line.contains("ip assignment") || line.contains("assignment:"))) {
                continue
            }
            val value = line.substringAfter(':').trim()
            return when {
                value.startsWith("dhcp") -> ConfigSource.DHCP
                value.startsWith("static") || value.startsWith("statics") -> ConfigSource.STATIC
                line.contains("dhcp") -> ConfigSource.DHCP
                line.contains("static") -> ConfigSource.STATIC
                else -> ConfigSource.UNKNOWN
            }
        }
        return ConfigSource.UNKNOWN
    }

    /** 从 `cmd ethernet` 帮助文本里提取可用的子命令 token。 */
    fun extractTokens(helpText: String, candidates: List<String>): List<String> =
        candidates.filter { candidate -> helpText.contains(candidate) }
}
