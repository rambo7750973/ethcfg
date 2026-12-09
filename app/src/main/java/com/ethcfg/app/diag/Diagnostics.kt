package com.ethcfg.app.diag

import com.ethcfg.app.channel.ChannelStatus
import com.ethcfg.app.domain.ApplyOutcome
import com.ethcfg.app.domain.ConfigSource
import com.ethcfg.app.domain.InterfaceSnapshot

data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val sdkInt: Int,
    val appVersion: String,
    val shizukuState: String,
)

/**
 * 诊断报告生成器。
 *
 * 报告的目的：让用户能在没有 ADB、没有日志工具的情况下，把「这台手机上到底哪条路可用」
 * 完整地交给维护者。因此字段齐全比格式漂亮更重要。
 */
object Diagnostics {

    private const val SENSITIVE_NOTE = "本报告不包含账号、密码等敏感信息。"

    fun build(
        device: DeviceInfo,
        snapshots: List<InterfaceSnapshot>,
        statuses: List<ChannelStatus>,
        extraLines: List<String> = emptyList(),
        recentApplyOutcome: ApplyOutcome? = null,
    ): String {
        val builder = StringBuilder()
        builder.appendLine("# 有线网卡诊断报告")
        builder.appendLine()
        builder.appendLine("## 设备")
        builder.appendLine("- 厂商：${device.manufacturer}")
        builder.appendLine("- 型号：${device.model}")
        builder.appendLine("- Android：${device.androidVersion}（API ${device.sdkInt}）")
        builder.appendLine("- App 版本：${device.appVersion}")
        builder.appendLine("- Shizuku：${device.shizukuState}")
        builder.appendLine()

        builder.appendLine("## 有线接口")
        if (snapshots.isEmpty()) {
            builder.appendLine("- 未检测到有线接口")
        } else {
            for (snapshot in snapshots) {
                builder.appendLine("- ${describeSnapshot(snapshot)}")
            }
        }
        builder.appendLine()

        builder.appendLine("## 通道探测")
        if (statuses.isEmpty()) {
            builder.appendLine("- 尚未探测")
        } else {
            for (status in statuses) {
                builder.appendLine(
                    "- [${status.state}] ${status.id}（${status.label}）：${status.reason}",
                )
            }
        }
        builder.appendLine()

        recentApplyOutcome?.let { outcome ->
            builder.appendLine("## 最近一次配置结果")
            builder.appendLine("- 状态：${outcome.status}")
            outcome.failure?.let { builder.appendLine("- 失败类型：$it") }
            outcome.channelLabel?.let { builder.appendLine("- 最终通道：$it") }
            outcome.observed?.let {
                builder.appendLine("- 读回地址：${it.ipv4 ?: "无"}/${it.prefixLength}")
            }
            for (attempt in outcome.attempts) {
                builder.appendLine(
                    "- 尝试 ${attempt.channelId}：${attempt.failure ?: "命令成功"}" +
                        (attempt.detail?.let { "；$it" } ?: ""),
                )
            }
            outcome.rollbackNote?.let { builder.appendLine("- 回滚：$it") }
            builder.appendLine()
        }

        if (extraLines.isNotEmpty()) {
            builder.appendLine("## 附加")
            for (line in extraLines) {
                builder.appendLine("- $line")
            }
            builder.appendLine()
        }

        builder.appendLine("## 说明")
        builder.appendLine(SENSITIVE_NOTE)
        return builder.toString()
    }

    private fun describeSnapshot(snapshot: InterfaceSnapshot): String {
        if (snapshot.readError != null) {
            return "${snapshot.name}：读取失败（${snapshot.readError}）"
        }
        val link = if (snapshot.isUp) "已连通" else "未连通"
        val address = snapshot.ipv4?.let { "$it/${snapshot.prefixLength}" } ?: "无 IPv4"
        val gateway = snapshot.gateway ?: "无网关"
        val dns = if (snapshot.dns.isEmpty()) "无 DNS" else snapshot.dns.joinToString(",")
        val source = when (snapshot.source) {
            ConfigSource.DHCP -> "DHCP"
            ConfigSource.STATIC -> "静态"
            ConfigSource.UNKNOWN -> "未知"
        }
        return "${snapshot.name}：$link，地址 $address，网关 $gateway，DNS $dns，来源 $source，" +
            "MAC ${snapshot.macAddress ?: "未知"}"
    }
}
