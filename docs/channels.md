# 通道说明

本应用不假设任何一条「改 IP」的路径一定可用，而是在每次使用时实际探测，按可靠性从高到低尝试：

| 顺序 | 通道 id | 界面名称 | 持久性 | 副作用 | 适用场景 |
| --- | --- | --- | --- | --- | --- |
| 1 | `system-settings` | 系统以太网设置 | 持久：由系统保存 | 无。只是跳转，不代用户写入 | 手机自带以太网设置页时首选；不需要 Shizuku |
| 2 | `cmd-ethernet` | cmd ethernet（Shizuku） | 持久：由系统保存 | 走 `EthernetManager`，不会破坏默认路由 | 固件保留 `EthernetShellCommand` 且 Shizuku 已授权 |
| 3 | `ethernet-binder` | 隐藏 EthernetManager（Shizuku） | 持久：由系统保存 | Android 10+ 的非 SDK 接口限制可能直接拒绝 | `ethernet` 服务存在且 ROM 未拦截隐藏接口 |
| 4 | `ip-command` | ip 命令（Shizuku） | 临时：系统刷新后可能被覆盖 | 只改接口地址与同网段路由，**不改默认路由**；DHCP 客户端可能覆盖配置；可能只有局域网可达 | 前三者都不可用时的兜底 |

界面上的「持久性」文案与本表一一对应，具体值来自 `PersistenceLevel.label`。

## 为什么按这个顺序

1. 系统设置是唯一没有权限风险、配置由系统持久保存的路径，但它不能被 App 代为下发，因此只能引导用户手动操作（`canApply = false`）。
2. `cmd ethernet` 调用的是系统服务，理论上与系统设置等价；是否可用完全取决于固件是否保留该命令。
3. 隐藏 `EthernetManager` 与第 2 条同源，但反射调用更容易被非 SDK 接口限制拦截，所以排在后面。
4. `ip` 命令由 shell（UID 2000）执行，既没有 `CAP_NET_ADMIN`，也没有 `MANAGE_ETHERNET_NETWORKS`，因此只作为兜底，且明确标注「可能被系统覆盖」。

## 执行身份

第 2–4 条通道都通过 Shizuku 的 **UserService** 执行（`ShellUserService` + AIDL `ICommandService`），进程身份是 shell（UID 2000），不是 root。之所以不使用 `Shizuku.newProcess`：它在 Shizuku 13.1.1 起被标记为待移除，13.1.5 已变为 private。UserService 是官方推荐替代方案，也方便日后把命令替换成 Binder 调用。

用户服务只做「执行一条命令并回传退出码 + 合并输出」这一件事，不做任何配置判断；是否生效仍然由主进程读回校验。

## 失败如何归因

每条通道执行后都会读回实际状态，命令退出码为 0 不算成功。失败统一映射到 `FailureKind`：

| FailureKind | 含义 |
| --- | --- |
| `NOT_INSTALLED` / `SERVICE_NOT_RUNNING` / `NOT_GRANTED` | Shizuku 未安装 / 未运行 / 未授权 |
| `NO_USABLE_CHANNEL` | 所有通道都不可用 |
| `COMMAND_ABSENT` | 固件没有保留需要的命令 |
| `COMMAND_UNSUPPORTED_SYNTAX` | 命令存在但子命令语法不同 |
| `PERMISSION_DENIED` | 系统拒绝本次操作 |
| `INVALID_INPUT` | 用户输入不合法 |
| `NOT_EFFECTIVE` | 命令执行了但地址没变 |
| `OVERRIDDEN_BY_SYSTEM` | 地址先变后又被系统改回 |
| `TIMEOUT` | 校验窗口内读不到状态 |
| `IO_ERROR` / `UNKNOWN` | 其它执行或读取错误 |

## 已知限制

- 不引入 root、无障碍服务或本地 VPN。
- 不修改默认路由，因此不会把手机原有的上网通道切断；代价是 `ip` 通道下外网可能不可达。
- 不做后台常驻重放：配置被系统覆盖时只报告 `OVERRIDDEN_BY_SYSTEM`，不会偷偷反复写入。
- 不支持 IPv6，也不做「默认上网网卡切换」。
