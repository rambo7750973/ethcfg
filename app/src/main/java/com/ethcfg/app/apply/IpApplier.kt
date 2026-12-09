package com.ethcfg.app.apply

import com.ethcfg.app.channel.ChannelExecution
import com.ethcfg.app.channel.ChannelRegistry
import com.ethcfg.app.channel.ConfigChannel
import com.ethcfg.app.domain.ApplyOutcome
import com.ethcfg.app.domain.ApplyStatus
import com.ethcfg.app.domain.ChannelAttempt
import com.ethcfg.app.domain.Delayer
import com.ethcfg.app.domain.FailureKind
import com.ethcfg.app.domain.InterfaceSnapshot
import com.ethcfg.app.domain.IpPlan
import com.ethcfg.app.net.InterfaceReader
import kotlinx.coroutines.delay

object RealDelayer : Delayer {
    override suspend fun sleep(millis: Long) {
        delay(millis)
    }
}

private data class VerifyOutcome(
    val status: ApplyStatus,
    val observed: InterfaceSnapshot?,
)

/**
 * 配置动作的编排者。
 *
 * 唯一的成功判据是「读回的实际状态」：命令退出码为 0 不算成功，只有三次采样里
 * 地址真的等于目标值才算。
 */
class IpApplier(
    private val reader: InterfaceReader,
    private val registry: ChannelRegistry,
    private val delayer: Delayer,
    private val preferredChannelId: String? = null,
) {

    suspend fun apply(interfaceName: String, plan: IpPlan): ApplyOutcome {
        val blocking = plan.blockingIssues()
        if (blocking.isNotEmpty()) {
            return ApplyOutcome(
                status = ApplyStatus.FAILED,
                plan = plan,
                failure = FailureKind.INVALID_INPUT,
                message = blocking.joinToString("；") { it.message },
            )
        }

        val before = readSnapshot(interfaceName)
        val channels = try {
            registry.applyOrder(preferredChannelId)
        } catch (t: Throwable) {
            emptyList()
        }
        if (channels.isEmpty()) {
            return ApplyOutcome(
                status = ApplyStatus.NO_CHANNEL,
                plan = plan,
                failure = FailureKind.NO_USABLE_CHANNEL,
                message = FailureKind.NO_USABLE_CHANNEL.advice,
            )
        }

        val attempts = ArrayList<ChannelAttempt>()
        var observed: InterfaceSnapshot? = before
        var lastStatus = ApplyStatus.FAILED
        var lastFailure: FailureKind? = null

        for (channel in channels) {
            val execution = executeSafely { channel.applyConfiguration(interfaceName, plan) }
            if (execution.failure != null) {
                attempts += ChannelAttempt(channel.id, channel.label, execution.failure, execution.detail)
                lastStatus = ApplyStatus.FAILED
                lastFailure = execution.failure
                continue
            }

            val verified = verify(interfaceName, plan)
            observed = verified.observed ?: observed
            val failure = when (verified.status) {
                ApplyStatus.NOT_EFFECTIVE -> FailureKind.NOT_EFFECTIVE
                ApplyStatus.OVERRIDDEN -> FailureKind.OVERRIDDEN_BY_SYSTEM
                ApplyStatus.TIMEOUT -> FailureKind.TIMEOUT
                else -> null
            }
            attempts += ChannelAttempt(channel.id, channel.label, failure, execution.detail)
            lastStatus = verified.status
            lastFailure = failure

            if (verified.status == ApplyStatus.APPLIED) {
                return ApplyOutcome(
                    status = ApplyStatus.APPLIED,
                    plan = plan,
                    channelId = channel.id,
                    channelLabel = channel.label,
                    observed = verified.observed,
                    attempts = attempts,
                    message = "已生效：${channel.label}（${channel.persistence.label}）",
                )
            }
        }

        val recovery = recover(interfaceName, before, channels)
        val failure = lastFailure ?: FailureKind.UNKNOWN
        return ApplyOutcome(
            status = lastStatus,
            plan = plan,
            observed = observed,
            failure = failure,
            attempts = attempts,
            rolledBack = recovery.first,
            rollbackNote = recovery.second,
            message = failure.advice,
        )
    }

    suspend fun restoreDhcp(interfaceName: String): ApplyOutcome {
        val channels = try {
            registry.applyOrder(preferredChannelId)
        } catch (t: Throwable) {
            emptyList()
        }
        if (channels.isEmpty()) {
            return ApplyOutcome(
                status = ApplyStatus.NO_CHANNEL,
                plan = IpPlan(),
                failure = FailureKind.NO_USABLE_CHANNEL,
                message = FailureKind.NO_USABLE_CHANNEL.advice,
            )
        }

        val attempts = ArrayList<ChannelAttempt>()
        for (channel in channels) {
            val execution = executeSafely { channel.restoreDhcp(interfaceName) }
            if (execution.failure != null) {
                attempts += ChannelAttempt(channel.id, channel.label, execution.failure, execution.detail)
                continue
            }
            val configured = waitForDhcp(interfaceName)
            attempts += ChannelAttempt(channel.id, channel.label, null, execution.detail)
            if (configured != null) {
                return ApplyOutcome(
                    status = ApplyStatus.APPLIED,
                    plan = IpPlan(),
                    channelId = channel.id,
                    channelLabel = channel.label,
                    observed = configured,
                    attempts = attempts,
                    message = "已切回 DHCP 并获得地址 ${configured.ipv4}",
                )
            }
            return ApplyOutcome(
                status = ApplyStatus.TIMEOUT,
                plan = IpPlan(),
                channelId = channel.id,
                channelLabel = channel.label,
                observed = readSnapshot(interfaceName),
                failure = FailureKind.TIMEOUT,
                attempts = attempts,
                message = "已切换到 DHCP，但在校验窗口内尚未获得地址。可稍后刷新查看。",
            )
        }

        return ApplyOutcome(
            status = ApplyStatus.FAILED,
            plan = IpPlan(),
            failure = attempts.lastOrNull()?.failure ?: FailureKind.UNKNOWN,
            attempts = attempts,
            message = "无法通过当前通道恢复 DHCP，请在系统设置中手动切换。",
        )
    }

    /**
     * 三次采样：约 300ms / 1500ms / 4000ms。
     *
     * - 第一次就匹配，后面被改回：被系统覆盖
     * - 全程不匹配：未生效
     * - 读取全都失败：超时
     */
    private suspend fun verify(interfaceName: String, plan: IpPlan): VerifyOutcome {
        val offsets = listOf(300L, 1_500L, 4_000L)
        var firstMatch: Boolean? = null
        var lastObserved: InterfaceSnapshot? = null
        var previous = 0L
        for (offset in offsets) {
            val wait = offset - previous
            previous = offset
            if (wait > 0) delayer.sleep(wait)
            val snapshot = usableSnapshot(interfaceName) ?: continue
            lastObserved = snapshot
            val match = matches(snapshot, plan)
            val known = firstMatch
            if (known == null) {
                firstMatch = match
            } else if (known && !match) {
                return VerifyOutcome(ApplyStatus.OVERRIDDEN, lastObserved)
            }
        }
        val status = when (firstMatch) {
            null -> ApplyStatus.TIMEOUT
            true -> ApplyStatus.APPLIED
            false -> ApplyStatus.NOT_EFFECTIVE
        }
        return VerifyOutcome(status, lastObserved)
    }

    private suspend fun waitForDhcp(interfaceName: String): InterfaceSnapshot? {
        val offsets = listOf(300L, 1_500L, 4_000L)
        var previous = 0L
        for (offset in offsets) {
            val wait = offset - previous
            previous = offset
            if (wait > 0) delayer.sleep(wait)
            val snapshot = usableSnapshot(interfaceName) ?: continue
            if (snapshot.ipv4 != null) return snapshot
        }
        return null
    }

    private suspend fun recover(
        interfaceName: String,
        before: InterfaceSnapshot?,
        channels: List<ConfigChannel>,
    ): Pair<Boolean, String> {
        if (before == null || before.ipv4 == null) {
            val dhcp = tryRestoreDhcp(interfaceName, channels)
            return if (dhcp) {
                true to "没有可用的配置快照，已切回 DHCP"
            } else {
                false to "没有可用的配置快照，无法自动恢复；请手动切回 DHCP"
            }
        }
        for (channel in channels) {
            val execution = try {
                channel.restoreSnapshot(interfaceName, before)
            } catch (t: Throwable) {
                null
            } ?: continue
            if (execution.failure != null) continue
            val snapshot = usableSnapshot(interfaceName)
            if (snapshot != null && snapshot.ipv4 == before.ipv4) {
                return true to "已恢复到配置前的状态"
            }
        }
        val dhcp = tryRestoreDhcp(interfaceName, channels)
        return if (dhcp) {
            true to "无法恢复原来的静态配置，已切回 DHCP"
        } else {
            false to "无法自动恢复；请手动切回 DHCP"
        }
    }

    private suspend fun tryRestoreDhcp(
        interfaceName: String,
        channels: List<ConfigChannel>,
    ): Boolean {
        for (channel in channels) {
            val execution = try {
                channel.restoreDhcp(interfaceName)
            } catch (t: Throwable) {
                null
            } ?: continue
            if (execution.failure == null) return true
        }
        return false
    }

    private fun matches(snapshot: InterfaceSnapshot, plan: IpPlan): Boolean =
        snapshot.ipv4 == plan.normalizedAddress() && snapshot.prefixLength == plan.prefixLength

    private fun usableSnapshot(interfaceName: String): InterfaceSnapshot? {
        val snapshot = readSnapshot(interfaceName) ?: return null
        return if (snapshot.readError == null) snapshot else null
    }

    private fun readSnapshot(interfaceName: String): InterfaceSnapshot? =
        try {
            reader.readOne(interfaceName)
        } catch (t: Throwable) {
            null
        }

    private suspend fun executeSafely(block: suspend () -> ChannelExecution): ChannelExecution =
        try {
            block()
        } catch (t: Throwable) {
            ChannelExecution.failed(FailureKind.IO_ERROR, t.message ?: t.javaClass.simpleName)
        }
}
