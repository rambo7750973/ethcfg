# Design

## Context

参见 `proposal.md - Why`。设计上需要正视三个现实约束：

1. **没有通用做法**。`EthernetManager.setConfiguration()` 受签名级权限保护；Shizuku 的 `shell` 身份既无 `CAP_NET_ADMIN`，也不持有 `NETWORK_STACK` / `MANAGE_ETHERNET_NETWORKS`。因此能否成功完全取决于设备固件是否保留了可用的系统入口。
2. **能力与机型强相关**。`cmd ethernet` 是否存在、语法如何、shell 是否被放行，都随 ROM 变化。任何写死的命令都可能在下一台手机上失效。
3. **成功难以自证**。`ip addr add` 可能返回 0 却在几百毫秒内被 ConnectivityService 覆盖。只有读回校验才能区分「真的改成了」和「看起来改成了」。

本设计因此把「探测」和「校验」提升为一等公民，把「改 IP」降级为一条可替换的执行路径。

## Goals / Non-Goals

**Goals:**

- 用一套代码适配差异极大的设备：运行时探测能力，而不是编译期假设。
- 任何一次配置动作都以「读回的实际状态」作为唯一成功判据。
- 失败必须可归因，并能在没有日志工具的情况下被用户导出、被远程排查。
- 在没有 Android SDK 的本机环境下也能交付可安装的 APK（走 CI 构建）。

**Non-Goals:**

- 不追求持久性：系统刷新/重启后配置丢失属于预期，交由用户或系统设置解决。
- 不实现把默认上网流量切到网线（策略路由/默认路由抢占），那是一个独立变更。
- 不实现 root/Magisk 路径。
- 不实现 IPv6。
- 不做后台常驻守护去反复重放配置（会与系统 DHCP 打架，且耗电）。

## Decisions

### D1. 采用「能力探测 + 策略执行」而非单一实现

**决定**：定义 `ConfigChannel` 抽象，内置四个实现，运行时按可靠性排序选择：

| 优先级 | 通道 | 依赖 | 可靠性 |
|---|---|---|---|
| 1 | `SystemSettingsChannel` | 无（仅深链跳转） | 最高，但需用户手动操作 |
| 2 | `CmdEthernetChannel` | Shizuku + 固件保留 `cmd ethernet` | 高：走系统服务，配置持久 |
| 3 | `EthernetBinderChannel` | Shizuku + 反射调用系统服务 | 中：受 hide API 限制影响 |
| 4 | `IpCommandChannel` | Shizuku + `CAP_NET_ADMIN` | 低：易被覆盖，可能仅局域网 |

**理由**：单一实现必然在部分机型上完全不可用；分层策略让「能用的那条」自动生效，并让不可用的原因可展示。
**替代方案**：
- *只做 `cmd ethernet`*：在裁剪了 `EthernetShellCommand` 的固件上直接报废。
- *只做 `ip addr`*：参考项目 `newppaer/ethernet-config` 已证明会被 DHCP 覆盖且常只能访问局域网。
- *要求 root*：与用户前提冲突。

### D2. 提权只走 Shizuku，不引入其他手段

**决定**：唯一提权依赖是 Shizuku（ADB 或无线调试启动，shell 身份）。

**理由**：非 root 前提下，只有 shell 身份能同时调用 `cmd` 与系统 Binder；无障碍服务无法执行 shell 命令，本地 VPN 只能改路由不能改网卡地址。
**代价**：用户必须完成一次性设置，且手机重启后通常需要重新启动 Shizuku 服务。产品上必须把这一步做成引导，而不是错误弹窗。

### D3. 状态读取以系统 API 为主，命令为辅

**决定**：接口枚举与地址读取优先用 `NetworkInterface` / `ConnectivityManager` / `LinkProperties`（普通 App 可读，无需提权）；`dumpsys ethernet` 与 `ip addr` 仅用于补充「配置来源」「系统侧以太网配置」等 API 拿不到的信息，并且只在已授权时调用。

**理由**：读状态不应该依赖提权。这样即使 Shizuku 未就绪，用户仍能看到当前网络状况——这本身就是有用的信息。

### D4. 成功判据 = 三次读回采样

**决定**：应用配置后立刻读回，再在约 300ms / 1.5s / 4s 各采样一次，形成 `Applied` / `NotEffective` / `Overridden` / `Timeout` 四种结论。

**理由**：单次读回无法区分「没生效」与「生效后被覆盖」，而这两者对用户的建议完全不同（换通道 vs 换方案）。
**权衡**：校验窗口让操作变慢约 4 秒。可接受，因为错误的「成功」代价更高。

### D5. 回滚基于快照，而不是「反推」

**决定**：应用前记录 `InterfaceSnapshot`（地址、前缀、网关、DNS、配置来源、使用的通道），失败时按同一通道回放快照；若通道已不可用，则降级为「切回 DHCP」操作。

**理由**：反推默认值在不同 ROM 上不可靠；快照是唯一已知的、曾经真实生效过的状态。

### D6. 失败归因用封闭枚举

**决定**：所有失败映射到固定枚举，UI 与诊断报告共用同一份：

```
NOT_INSTALLED / SERVICE_NOT_RUNNING / NOT_GRANTED
COMMAND_ABSENT / COMMAND_UNSUPPORTED_SYNTAX / PERMISSION_DENIED
INVALID_INPUT / NOT_EFFECTIVE / OVERRIDDEN_BY_SYSTEM / TIMEOUT / IO_ERROR
```

**理由**：枚举让「给用户的建议」与「给开发者的事实」解耦；也避免把 stderr 原文直接糊到界面上。

### D7. 模块边界

```
app/
  ui/          Compose 界面（网卡页 / 档案页 / 诊断页）
  domain/      IpPlan、InterfaceSnapshot、ApplyResult、ConfigProfile
  channel/     ConfigChannel 四个实现 + ChannelRegistry（探测与排序）
  shell/       Shizuku 会话封装：执行、超时、stderr 捕获、结果解析
  data/        DataStore 持久化（档案、偏好、上次通道）
  diag/        诊断报告生成
```

单向依赖：`ui -> domain <- channel`，`channel -> shell`。`domain` 不依赖 Android 框架，便于单测。

### D8. 构建走 CI

**决定**：本机不安装 Android SDK；用 GitHub Actions 产出 `app-debug.apk` 作为交付物，本机只写代码与文档。

**理由**：当前机器没有 SDK/Gradle/ADB，安装整套工具链对「先验证可行性」这个目标过重。
**代价**：无法在本机跑仪器测试；单元测试可在 CI 上跑。

## Risks / Trade-offs

- **`cmd ethernet` 语法随版本漂移** → 通道内按「方言」探测：先跑 `cmd ethernet help`，从输出里识别可用子命令，再选择对应调用；识别失败即标注 `COMMAND_UNSUPPORTED_SYNTAX`。
- **反射调用隐藏接口在 Android 9+ 受限** → 只把 Binder 通道当作次选，并允许它在失败时静默让位给下一通道。
- **`ip` 通道造成的半坏状态**（有地址但路由错，导致原本能上网的 Wi-Fi 断掉）→ 只添加接口地址与同网段路由，不改默认路由；UI 在使用该通道前强制二次确认。
- **Shizuku 被系统清理** → 每次操作前重新校验服务存活，不缓存「已授权」结论。
- **不同 ROM 的接口命名不统一**（`eth0` / `usb0` / `rndis0`）→ 以「有以太网传输类型且非回环、非 Wi-Fi」为判据枚举，不硬编码接口名。
- **用户误以为配置会持久** → 界面明确标注当前配置的「持久性等级」，并在检测到覆盖时提示。
- **无真机就无法完成验收** → 把「真机探测矩阵」列为交付的一部分：诊断报告即是验收证据。

## Migration Plan

全新项目，无迁移。发布策略：

1. 先出 `debug` APK，在目标机型上跑通「探测 → 诊断报告」，确认哪条通道真正可用。
2. 依据实测结果收敛默认通道与文案，再考虑签名 release。
3. 若实测所有通道均不可用，本变更的交付物仍然成立（诊断 + 引导 + 替代方案），但需要重新评估是否值得继续投入。

## Open Questions

- 目标机型的 `cmd ethernet` 实际子命令集合（需真机 `cmd ethernet help` 输出）。
- 目标机型是否保留了系统「以太网」设置界面及其组件名（影响 `SystemSettingsChannel` 的候选列表）。
- 是否需要为「只能访问局域网」的场景提供额外的路由提示（例如目标设备在 169.254/16 链路本地网段）。
