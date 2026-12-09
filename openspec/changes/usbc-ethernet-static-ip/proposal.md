# Proposal

## Why

在非 root 的安卓手机上使用 USB-C 有线网卡时，系统通常只提供 DHCP，无法把网卡固定到设备侧的网段（例如 192.168.1.x），导致手机访问工业相机、交换机、PLC、路由器等固定 IP 设备时不可达。

Android 把「修改以太网 IP」放在签名级权限之后：

- `EthernetManager.setConfiguration()` 在 Android 13 需要 `NETWORK_STACK`，Android 14+ 需要 `MANAGE_ETHERNET_NETWORKS`，普通 App 无法申请。
- Shizuku 以 `shell`(UID 2000) 身份运行，持有 `NETWORK_SETTINGS`，但**不持有**上述权限，也不具备 `CAP_NET_ADMIN`。
- 因此 `ip addr add` / `ip route add` 在多数零售机上会失败；即便成功，也会被 ConnectivityService 的 DHCP 结果覆盖。

结论：不存在「一个普通 App 就能改网卡 IP」的通用做法。可行的做法是按设备实际能力**分策略探测并执行**，能改就改，不能改就给出明确、可操作的降级路径。本项目即为该工具。

## What Changes

- 新增一个 Android App（Kotlin + Jetpack Compose，minSdk 29）用于配置 USB-C 有线网卡的 IPv4 参数。
- 新增网卡发现与状态读取：枚举 `eth0`/`eth1`/`usb0` 等接口，展示 MAC、链路状态、当前 IP/前缀/网关/DNS、以及是否由 DHCP 下发。
- 新增**权限策略引擎**：按顺序探测并记录本机可用通道——
  1. 系统自带以太网设置深链（`Settings.ACTION_*` / OEM 组件），最稳；
  2. Shizuku（用户授权后）执行 `cmd ethernet` 系列命令；
  3. Shizuku 下通过反射/Binder 调用隐藏 `EthernetManager`；
  4. Shizuku 下 `ip addr` + 策略路由（尽力而为，标注「可能被覆盖、可能仅局域网」）；
  5. 以上皆不可用时，明确报告「本机系统权限不支持」并给出替代方案。
- 新增静态 IP 应用流程：校验输入 → 执行当前最优策略 → **读回校验**（重新读取接口实际生效的 IP/路由）→ 失败时自动回滚（可回到 DHCP 或上一份快照）。
- 新增配置档案：保存多套命名配置（IP/前缀/网关/DNS），一键切换。
- 新增连通性验证：ping 网关、探测常见管理端口/HTTP，并可内嵌 WebView 打开设备管理页。
- 新增诊断导出：把 `getprop`、`dumpsys ethernet`、`ip addr`、`ip route`、`cmd ethernet` 探测结果整理成可复制的诊断文本，便于远程排障。
- **BREAKING**: 无（全新项目，无既有行为被破坏）。

不在本次范围内：root 方案、IPv6 配置、Wi-Fi/热点配置、VPN/代理、修改路由表以把默认上网流量切到网线（若要做，将作为独立变更）。

## Capabilities

### New Capabilities

- `ethernet-interface`: 有线网卡的发现、识别与状态快照（接口名、链路状态、MAC、地址、路由、DNS、配置来源）。
- `ip-configuration`: IPv4 配置的应用、校验、回滚与档案管理（含 DHCP 恢复语义）。
- `privilege-provider`: 可用提权/调用通道的探测、优先级选择、执行与失败分类（系统设置、Shizuku `cmd ethernet`、Shizuku 隐藏 API、`ip` 命令、无可用通道）。

### Modified Capabilities

无（`openspec/specs/` 当前为空）。

## Impact

- 代码：全新 Android 工程（`app/`、Gradle Kotlin DSL、Compose UI、数据层、策略层）。
- 依赖：Shizuku API（`dev.rikka.shizuku:api` + `provider`）、Kotlin Coroutines、AndroidX（Compose、Lifecycle、DataStore）。
- 权限：`ACCESS_NETWORK_STATE`、`INTERNET`、`QUERY_ALL_PACKAGES`（可选，用于发现 OEM 设置入口）；Shizuku 授权由用户手动授予。
- 运行环境：Android 10+（minSdk 29）；`cmd ethernet` 通道仅在固件保留 `EthernetShellCommand` 且 shell 具备权限时可用，需在目标机型上实测。
- 风险：设备相关性强，同一份代码在不同 ROM 上结论可能相反；因此「探测 + 校验 + 回滚 + 诊断」是核心，而非某一条命令。
- 待确认（不阻塞规划，但影响验收）：目标手机型号与 Android 版本、是否接受 Shizuku、是否只要求局域网可达。
