package com.ethcfg.app

import android.app.Application

/**
 * 应用入口。这里刻意不做任何初始化：Shizuku 的绑定由 provider 自动完成，
 * 状态检查放到 ViewModel 里，避免启动时因为 Shizuku 未安装而崩溃。
 */
class EthApp : Application()
