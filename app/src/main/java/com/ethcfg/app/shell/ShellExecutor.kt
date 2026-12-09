package com.ethcfg.app.shell

import com.ethcfg.app.domain.FailureKind

/** 一次 shell 执行的结果。命令不存在、超时、非零退出都通过这里表达，不抛异常。 */
data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
) {
    val ok: Boolean get() = !timedOut && exitCode == 0

    val combined: String get() = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n").trim()
}

interface ShellExecutor {
    /** 当前是否真的可以执行命令（服务存活且已授权）。 */
    fun isReady(): Boolean

    /** 不可执行时的人类可读原因；可用时返回 null。 */
    fun unavailableReason(): String?

    suspend fun exec(command: String, timeoutMs: Long = 15_000L): ShellResult
}

/**
 * 把 stderr / 退出码映射到统一的失败枚举。
 *
 * 这里只做「字符串 -> 类别」的归纳，具体的用户建议在 [FailureKind.advice] 里。
 */
object ShellResultClassifier {

    fun classify(result: ShellResult): FailureKind? {
        if (result.timedOut) return FailureKind.TIMEOUT
        if (result.ok) return null
        val text = result.combined.lowercase()
        return when {
            text.contains("permission denied") ||
                text.contains("operation not permitted") ||
                text.contains("not allowed") ||
                text.contains("securityexception") -> FailureKind.PERMISSION_DENIED

            text.contains("/system/bin/sh:") && text.contains("not found") -> FailureKind.COMMAND_ABSENT
            text.contains("inaccessible") || text.contains("unknown command") -> FailureKind.COMMAND_ABSENT
            text.contains("no such") && text.contains("command") -> FailureKind.COMMAND_ABSENT

            text.contains("usage:") || text.contains("unknown option") -> FailureKind.COMMAND_UNSUPPORTED_SYNTAX

            else -> FailureKind.UNKNOWN
        }
    }

    /** 把结果压成一行可读摘要，用于诊断报告。 */
    fun describe(result: ShellResult): String {
        val code = if (result.timedOut) "timeout" else "exit=${result.exitCode}"
        val body = result.combined.replace("\n", " | ").take(300)
        return if (body.isEmpty()) code else "$code: $body"
    }
}
