package com.ethcfg.app.shell

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

enum class ShizukuState { NOT_INSTALLED, SERVICE_NOT_RUNNING, NOT_GRANTED, READY }

/**
 * Shizuku 通道。以 shell(UID 2000) 身份执行命令。
 *
 * 实现方式：绑定 Shizuku UserService（见 [ShellUserService]），而不是使用已在 13.1.5
 * 变为 private 的 `Shizuku.newProcess`。
 *
 * 注意：shell 身份没有 CAP_NET_ADMIN，也没有 MANAGE_ETHERNET_NETWORKS，
 * 因此这里能做什么完全取决于固件。调用方必须用读回结果判断是否真的生效。
 */
class ShizukuShell(private val context: Context) : ShellExecutor {

    private val bindLock = Mutex()

    @Volatile
    private var remote: ICommandService? = null

    @Volatile
    private var pendingConnect: CompletableDeferred<ICommandService>? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service ?: return
            val proxy = ICommandService.Stub.asInterface(binder)
            remote = proxy
            pendingConnect?.complete(proxy)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
        }
    }

    private val serviceArgs = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ShellUserService::class.java.name),
    )
        .tag("ethcfg-shell")
        .version(1)
        .processNameSuffix("shell")
        .daemon(false)

    override fun isReady(): Boolean = state() == ShizukuState.READY

    override fun unavailableReason(): String? = when (state()) {
        ShizukuState.READY -> null
        ShizukuState.NOT_INSTALLED -> "未安装 Shizuku"
        ShizukuState.SERVICE_NOT_RUNNING -> "Shizuku 服务未运行"
        ShizukuState.NOT_GRANTED -> "尚未授权本应用使用 Shizuku"
    }

    fun state(): ShizukuState {
        if (!isInstalled()) return ShizukuState.NOT_INSTALLED
        return try {
            when {
                !Shizuku.pingBinder() -> ShizukuState.SERVICE_NOT_RUNNING
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                    ShizukuState.NOT_GRANTED
                else -> ShizukuState.READY
            }
        } catch (t: Throwable) {
            ShizukuState.SERVICE_NOT_RUNNING
        }
    }

    fun requestPermission(): Boolean = try {
        if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
            Shizuku.requestPermission(REQUEST_CODE)
            true
        } else {
            false
        }
    } catch (t: Throwable) {
        false
    }

    /** 注册授权结果回调，返回反注册函数。 */
    fun observePermission(onResult: (Boolean) -> Unit): () -> Unit {
        val listener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            onResult(grantResult == PackageManager.PERMISSION_GRANTED)
        }
        val added = runCatching {
            Shizuku.addRequestPermissionResultListener(listener)
        }.isSuccess
        return {
            if (added) {
                runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
            }
            Unit
        }
    }

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult =
        withContext(Dispatchers.IO) {
            val blocked = unavailableReason()
            if (blocked != null) {
                return@withContext ShellResult(-1, "", blocked, timedOut = false)
            }
            val service = ensureService()
                ?: return@withContext ShellResult(-1, "", "无法连接 Shizuku 用户服务", timedOut = false)
            try {
                parse(service.runCommand(command, timeoutMs))
            } catch (t: Throwable) {
                // 用户服务进程可能被系统回收，下次调用重新绑定。
                remote = null
                ShellResult(-1, "", t.message ?: t.javaClass.simpleName)
            }
        }

    private suspend fun ensureService(): ICommandService? {
        remote?.let { existing ->
            val alive = runCatching { existing.asBinder().pingBinder() }.getOrDefault(false)
            if (alive) return existing
            remote = null
        }
        return bindLock.withLock {
            remote?.let { return@withLock it }
            val deferred = CompletableDeferred<ICommandService>()
            pendingConnect = deferred
            val bound = runCatching {
                Shizuku.bindUserService(serviceArgs, connection)
            }.isSuccess
            if (!bound) {
                pendingConnect = null
                return@withLock null
            }
            val result = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { deferred.await() }
            pendingConnect = null
            result
        }
    }

    private fun parse(raw: String): ShellResult {
        val breakIndex = raw.indexOf('\n')
        val header = if (breakIndex >= 0) raw.substring(0, breakIndex) else raw
        val body = if (breakIndex >= 0) raw.substring(breakIndex + 1) else ""
        return when {
            header == "TIMEOUT" -> ShellResult(-1, body, "", timedOut = true)
            header.startsWith("EXIT:") -> {
                val code = header.removePrefix("EXIT:").toIntOrNull() ?: -1
                ShellResult(code, body, "")
            }
            else -> ShellResult(-1, raw, "")
        }
    }

    private fun isInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (t: Throwable) {
        false
    }

    companion object {
        const val REQUEST_CODE = 4001
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val CONNECT_TIMEOUT_MS = 8_000L
    }
}
