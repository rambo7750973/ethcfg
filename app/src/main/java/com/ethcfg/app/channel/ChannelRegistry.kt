package com.ethcfg.app.channel

/**
 * 探测所有通道并按设计 D1 的优先级排序。
 *
 * 关键点：单个通道探测抛异常不得中断整轮探测，否则一个坏通道会让界面永远显示空白。
 */
class ChannelRegistry(private val channels: List<ConfigChannel>) {

    suspend fun probeAll(): List<ChannelStatus> {
        val statuses = ArrayList<ChannelStatus>(channels.size)
        for (channel in channels) {
            statuses += try {
                channel.probe()
            } catch (t: Throwable) {
                ChannelStatus(
                    id = channel.id,
                    label = channel.label,
                    state = ChannelState.UNAVAILABLE,
                    reason = "探测异常：${t.message ?: t.javaClass.simpleName}",
                    canApply = channel.canApply,
                    persistence = channel.persistence,
                )
            }
        }
        return statuses.sortedBy { ChannelIds.priorityOf(it.id) }
    }

    /**
     * 可用于下发的通道，按优先级排序。preferred 若可用则排到最前，但不会让不可用的通道进入列表。
     */
    suspend fun applyOrder(preferredChannelId: String? = null): List<ConfigChannel> {
        val available = channels.filter { channel ->
            if (!channel.canApply) return@filter false
            val status = try {
                channel.probe()
            } catch (t: Throwable) {
                null
            }
            status?.isAvailable == true
        }.sortedBy { ChannelIds.priorityOf(it.id) }

        if (preferredChannelId == null) return available
        val preferred = available.firstOrNull { it.id == preferredChannelId } ?: return available
        return listOf(preferred) + available.filter { it.id != preferred.id }
    }

    fun find(id: String): ConfigChannel? = channels.firstOrNull { it.id == id }
}
