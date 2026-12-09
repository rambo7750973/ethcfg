# 有线网卡配置（EthCfg）

在**没有 root** 的 Android 手机上，通过 USB-C 有线网卡修改该网卡的 IPv4 配置。

> 先说结论：非 root 手机上「改有线网卡 IP」没有一条 100% 通用的路径。本应用不假装能做到，而是把可用路径按可靠性排序，逐条实际探测，并用**读回的实际地址**判定是否真的生效。

## 功能

- 自动识别有线接口（`eth*` / `usb*` / `rndis*` 等），排除 `wlan`、`lo`、`rmnet` 等
- 展示链路状态、MAC、IPv4/前缀、网关、DNS、配置来源（DHCP / 静态 / 未知）
- 输入并校验静态 IPv4 配置（前缀范围、网关同网段提醒）
- 按优先级依次尝试通道：
  1. 系统以太网设置（仅跳转，无需提权）
  2. `cmd ethernet`（Shizuku）
  3. 隐藏 `EthernetManager`（Shizuku）
  4. `ip` 命令（Shizuku，兜底）
- 三次读回采样（约 300ms / 1.5s / 4s），结论分为：成功 / 未生效 / 被系统覆盖 / 超时
- 失败时按配置前快照回滚；快照不可用时降级为「切回 DHCP」
- 配置档案（DataStore）保存、编辑、一键应用、删除
- 诊断报告（设备、接口、通道探测结果），支持复制与分享

## 不做什么

- 不引入 root、无障碍服务、本地 VPN
- 不修改默认路由（不会切断手机原有上网通道）
- 不做后台常驻重放，不偷偷反复写配置
- 不支持 IPv6，不做默认上网网卡切换

## 获取 APK

本仓库通过 GitHub Actions 构建，不需要在本地安装 Android SDK：

1. 打开仓库的 **Actions** 页面；
2. 选择最近一次成功的 **Android CI** 运行；
3. 在 **Artifacts** 下载 `app-debug-apk`，解压得到 `app-debug.apk`；
4. 传到手机安装（需要允许「安装未知来源应用」）。

首次 push 后工作流会自动跑 `testDebugUnitTest` 与 `assembleDebug`。

## 使用步骤

1. 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku)（不需要 root；按应用内引导用无线调试或电脑 ADB 启动服务）；
2. 在「通道」页授权本应用，确认各通道状态；
3. 插入 USB-C 有线网卡，回到「网卡」页点「重新扫描」；
4. 选择接口，填写 IP / 前缀 / 网关 / DNS；
5. 点「应用配置」，等待三次采样的结论；
6. 如果本机有系统以太网设置页，「通道」页可直接跳转，那条路最稳；
7. 需要还原时点「恢复 DHCP」。

手机网线直接连接电脑时，电脑端也要单独设静态 IPv4，且与手机端地址不同、位于同一子网。例如手机 `192.168.10.2/24`、电脑 `192.168.10.1/24`；只测试本地连接时通常可不填网关和 DNS。本应用只设置手机端 IP。

建议同时阅读 [真机验证清单](docs/real-device-checklist.md)，把本机实际可用的通道记录下来。

## 工程结构

```
app/src/main/java/com/ethcfg/app/
  domain/    纯逻辑模型：快照、IpPlan 校验、失败枚举、档案规则
  net/       接口读取、LinkProperties 补充、来源判定
  shell/     ShellExecutor 抽象与 Shizuku 实现
  channel/   4 条配置通道 + 注册表 + 命令方言探测
  apply/     编排：快照 → 通道 → 三次采样 → 回滚
  data/      DataStore：档案与首选通道
  diag/      诊断报告
  ui/        Compose 界面与 ViewModel
docs/
  channels.md            各通道的持久性 / 副作用 / 适用场景
  profiles.md            档案格式与迁移策略
  real-device-checklist.md  真机验证项与判定标准
openspec/                spec-driven 变更与规格
```

## 构建配置

- JDK 17（CI 使用 Temurin 17）
- AGP 8.7.3 / Gradle 8.9 / Kotlin 2.0.21
- `compileSdk 35`、`minSdk 29`、`targetSdk 34`
- Compose BOM `2024.12.01`、DataStore `1.1.1`、Shizuku `13.1.5`

本地构建（可选）：

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```

## 测试

`app/src/test/` 下的 JVM 单元测试覆盖：

- 接口识别与排除、读取失败只影响该接口
- 来源判定（DHCP / 静态 / 未知，缺失时不猜测）
- `IpPlan` 校验（合法、非法地址、越界前缀、跨网段网关）
- 四种校验结论（成功 / 未生效 / 被覆盖 / 超时）
- 快照回滚与「切回 DHCP」降级
- 跨通道重试顺序与尝试记录
- `ip` 命令序列不含默认路由变更
- `cmd ethernet help` 方言解析
- 每个 `FailureKind` 都有非空建议文案
- 档案编解码往返、重名处理、删除
- 诊断报告必需小节且不含凭据字段

## 已知限制

- `cmd ethernet` 是否可用取决于固件是否保留 `EthernetShellCommand`。
- Shizuku 以 shell（UID 2000）身份运行，没有 `CAP_NET_ADMIN`，`ip addr add` 在多数机型上会被拒绝；即使成功，DHCP 客户端也可能覆盖配置。
- Shizuku 不是 root，不能授予应用 ROM 未提供的网络管理权限；因此无法保证所有 Android 手机都能由应用直接设置静态 IP。被拒绝时请尝试手机自带的以太网设置页。
- Android 10+ 的非 SDK 接口限制通常会拦截隐藏 `EthernetManager` 调用。
- 因此：**系统设置 > `cmd ethernet` > 隐藏接口 > `ip` 命令**，界面会如实显示每条通道的真实状态与配置持久性。

## 规格

需求与设计见 `openspec/changes/usbc-ethernet-static-ip/`：

- `proposal.md`：为什么做、做什么
- `design.md`：D1–D8 技术决策
- `specs/`：`ethernet-interface`、`ip-configuration`、`privilege-provider`
- `tasks.md`：实现与验收清单
