# 真机验证清单

目标：在**不 root** 的 Android 手机上确认「哪条通道真的能改 USB-C 有线网卡的 IP」，并把结论交给维护者。

建议顺序：先装 APK → 插上网卡 → 打开「诊断」页生成报告 → 再逐项核对下表。

| # | 记录什么 | 如何判定可用 |
| --- | --- | --- |
| 1 | 设备信息：厂商、型号、Android 版本、API 级别、App 版本 | 诊断报告「## 设备」小节完整；API ≥ 29（minSdk） |
| 2 | 接口列表：接口名、链路状态、MAC、IPv4/前缀、网关、DNS、来源 | 诊断报告「## 有线接口」出现至少一个非 `wlan`/`lo` 的接口；拔插网线时链路状态与地址随之变化 |
| 3 | Shizuku 状态 | 「通道」页显示「Shizuku 已就绪」；未安装/未运行/未授权时对应引导按钮可用 |
| 4 | `cmd ethernet help` 的完整输出 | 能在 Shizuku 终端或诊断附加信息里拿到原文；输出中出现类似 `set-ip-configuration` / `set-ip-config` 的子命令即视为有希望 |
| 5 | `cmd ethernet` 实际下发 | 应用后读回地址等于目标值，并通过 300ms / 1.5s / 4s 三次采样；界面结论为「成功」 |
| 6 | `dumpsys ethernet` 输出 | 能看到当前 `IpAssignment`（DHCP/STATIC）与接口配置；若命令被拒，记录 stderr 原文 |
| 7 | `ip addr show <iface>` | Shizuku 终端能执行即说明 shell 有此二进制；能 `ip addr add` 成功才说明有写权限（多数机型会 `Operation not permitted`） |
| 8 | 系统以太网设置入口 | 「通道」页点「打开系统以太网设置」能进入可编辑 IP 的界面；若只跳到无线设置则判定为不可用 |
| 9 | 配置持久性 | 成功应用后：a) 等 1 分钟再刷新，地址仍在；b) 开关一次飞行模式；c) 重启手机。任一步被改回即记录为「临时」 |
| 10 | 恢复 DHCP | 点「恢复 DHCP」后读回地址来自 DHCP，或提示「已切换但未获取地址」；记录实际结果 |
| 11 | 失败回滚 | 故意填一个同网段但冲突的地址，确认失败时界面明确显示回滚结果或「无法自动恢复」，没有静默失败 |
| 12 | 诊断页复制/分享 | 点「复制」后粘贴到任意输入框，内容与报告一致；点「分享」能拉起系统分享面板 |
| 13 | 空状态文案 | 未插网卡时「网卡」页显示「未检测到有线网卡」及「重新扫描」按钮 |
| 14 | 权限面检查 | 系统「应用信息 → 权限」中没有请求位置、存储、电话等无关危险权限 |

## 有 ADB 时的辅助命令

```bash
adb shell cmd ethernet help
adb shell dumpsys ethernet
adb shell ip addr show
adb shell ip route show table all
adb shell settings get global ethernet_on
```

没有 ADB 时，可用 Shizuku 授权的终端类应用执行同样的命令，或把诊断报告里的通道原因原文作为替代证据。

## 判定结论怎么写

在 Issue / 诊断报告里按下面格式给出结论，便于直接改代码：

```
机型：<厂商> <型号>（Android <版本> / API <级别>）
可用通道：<system-settings | cmd-ethernet | ethernet-binder | ip-command>
cmd ethernet help 摘要：<关键子命令或「命令不存在」>
持久性：<持久 | 系统刷新后被覆盖 | 重启后失效>
备注：<stderr 原文 / 现象>
```

如果真机结论推翻 `design.md` 里的 D1 优先级（`system-settings` > `cmd-ethernet` > `ethernet-binder` > `ip-command`），先更新设计文档，再改代码与测试。
