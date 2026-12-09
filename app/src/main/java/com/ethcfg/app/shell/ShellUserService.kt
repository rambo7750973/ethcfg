package com.ethcfg.app.shell

import android.os.RemoteException
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit

/**
 * 运行在 Shizuku 用户服务进程里的命令执行器（shell / UID 2000）。
 *
 * 为什么用 UserService 而不是 `Shizuku.newProcess`：后者在 Shizuku 13.1.1 起被标记为
 * 待移除，并在 13.1.5 变为 private；官方推荐的替代就是绑定一个用户服务。
 *
 * 这个进程不是普通应用进程，不能使用 registerReceiver / ContentResolver 等能力，
 * 只做「执行命令 + 回传文本」这一件事。
 */
@Keep
class ShellUserService : ICommandService.Stub {

    @Keep
    constructor() : super()

    @Throws(RemoteException::class)
    override fun runCommand(command: String, timeoutMs: Long): String {
        val safeTimeout = timeoutMs.coerceIn(1_000L, 30_000L)
        return try {
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = StringBuilder()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { stream ->
                        val buffer = CharArray(4_096)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read <= 0) break
                            if (output.length < MAX_OUTPUT) {
                                output.append(buffer, 0, read)
                            }
                        }
                    }
                }
            }.apply {
                name = "ethcfg-user-service-reader"
                isDaemon = true
                start()
            }

            val finished = process.waitFor(safeTimeout, TimeUnit.MILLISECONDS)
            if (!finished) {
                runCatching { process.destroyForcibly() }
                reader.join(500)
                return "TIMEOUT\n" + output.take(MAX_OUTPUT)
            }
            reader.join(1_000)
            val code = runCatching { process.exitValue() }.getOrDefault(-1)
            "EXIT:$code\n" + output.take(MAX_OUTPUT)
        } catch (t: Throwable) {
            "EXIT:-1\n" + (t.message ?: t.javaClass.simpleName)
        }
    }

    override fun destroy() {
        kotlin.system.exitProcess(0)
    }

    private companion object {
        const val MAX_OUTPUT = 64_000
    }
}
