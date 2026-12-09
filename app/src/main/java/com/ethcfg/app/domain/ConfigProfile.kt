package com.ethcfg.app.domain

import kotlinx.serialization.Serializable

/** 可持久化的一套配置。字段刻意与 [IpPlan] 解耦，方便以后改内部模型而不破坏已存档案。 */
@Serializable
data class ConfigProfile(
    val id: String,
    val name: String,
    val address: String,
    val prefixLength: Int,
    val gateway: String,
    val dns: List<String> = emptyList(),
) {
    fun toPlan(): IpPlan = IpPlan(
        address = address,
        prefixLength = prefixLength,
        gateway = gateway,
        dns = dns,
    )

    companion object {
        fun fromPlan(id: String, name: String, plan: IpPlan): ConfigProfile = ConfigProfile(
            id = id,
            name = name,
            address = plan.normalizedAddress(),
            prefixLength = plan.prefixLength,
            gateway = plan.normalizedGateway(),
            dns = plan.normalizedDns(),
        )
    }
}

/** 档案的纯逻辑规则，便于在没有 Android 环境的单元测试里验证。 */
object ProfileRules {

    /**
     * 重名时追加序号，保证列表里名字可区分。返回的仍是用户可读的短名字。
     */
    fun uniqueName(desired: String, existing: List<ConfigProfile>, excludeId: String? = null): String {
        val base = desired.trim().ifEmpty { "未命名配置" }
        val taken = existing
            .filter { it.id != excludeId }
            .map { it.name }
            .toSet()
        if (base !in taken) return base
        var index = 2
        while (true) {
            val candidate = "$base ($index)"
            if (candidate !in taken) return candidate
            index += 1
        }
    }

    fun sortedForDisplay(profiles: List<ConfigProfile>): List<ConfigProfile> =
        profiles.sortedWith(compareBy({ it.name.lowercase() }, { it.address }))
}
