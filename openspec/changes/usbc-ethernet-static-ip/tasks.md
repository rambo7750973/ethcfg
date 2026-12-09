# Tasks

## 1. 工程骨架与构建管线

- [x] 1.1 创建 Gradle Kotlin DSL 工程（`settings.gradle.kts`、根 `build.gradle.kts`、`app/build.gradle.kts`、Version Catalog），applicationId 设为 `com.ethcfg.app`，`minSdk 29`、`targetSdk 34`；验证：`./gradlew -q projects` 能列出 `:app`。
- [x] 1.2 配置 Compose、Coroutines、DataStore 与 Shizuku 依赖（`dev.rikka.shizuku:api`、`:provider`），并通过 `provider` 声明 Shizuku 权限；验证：`./gradlew :app:dependencies --configuration debugRuntimeClasspath` 中能看到上述依赖且无版本冲突。
- [x] 1.3 在 `AndroidManifest.xml` 中只声明 `INTERNET`、`ACCESS_NETWORK_STATE`、`QUERY_ALL_PACKAGES`，不声明任何危险权限；验证：`./gradlew :app:processDebugManifest` 通过，且合并后的 manifest 中不存在 `WRITE_SETTINGS`/`CHANGE_NETWORK_STATE` 之外的意外权限。
- [x] 1.4 添加 GitHub Actions 工作流，在 push/PR 时执行 `assembleDebug` + `testDebugUnitTest` 并上传 APK 产物；验证：工作流在默认分支的首次运行中产出 `app-debug.apk` 构件。
- [x] 1.5 建立包结构 `ui/ domain/ channel/ shell/ data/ diag/`，每个包放一个占位 `package-info` 或首个空实现文件；验证：`./gradlew :app:assembleDebug` 成功。

## 2. 网卡发现与状态快照（ethernet-interface）

- [x] 2.1 实现 `domain/InterfaceSnapshot` 与 `net/InterfaceReader`（平台侧 `net/AndroidInterfaceSource`）：基于 `NetworkInterface` / `LinkProperties` 枚举非回环、非 Wi-Fi 的以太网接口，填充接口名、链路状态、MAC、IPv4、前缀、网关、DNS；验证：单元测试用固定样本数据覆盖「有地址」「无地址」「链路断开」三种情形。
- [x] 2.2 实现配置来源判定（DHCP / 静态 / 未知）：优先读系统侧信息，读不到时标注「未知」而非猜测；验证：测试断言三种来源的判定结果，以及信息缺失时返回 `Unknown`。
- [x] 2.3 实现接口名去硬编码：以传输类型与链路特征识别，而非匹配 `eth0`/`usb0`；验证：测试用 `eth1`、`usb0`、`rndis0` 三种样本均被识别，`wlan0` 与 `lo` 被排除。
- [x] 2.4 实现实时刷新语义：每次展示都重新读取，读取失败只影响该接口；验证：测试模拟某接口读取抛异常，断言该接口带错误、其他接口仍正常返回。
- [x] 2.5 在网卡页接入列表与空状态文案（含「未检测到有线网卡」）；验证：Compose 预览或 UI 测试覆盖有数据与空列表两种状态。

## 3. Shizuku 会话与通道探测（privilege-provider）

- [x] 3.1 实现 `shell/ShizukuShell`（绑定 Shizuku UserService `shell/ShellUserService`，AIDL `ICommandService`）、检查版本、申请授权、以超时执行命令并捕获退出码与 stderr；验证：单元测试用假执行器覆盖「超时」「非零退出」「stderr 有内容」三条路径，断言错误被正确分类。
- [x] 3.2 实现失败枚举 `FailureKind` 与 `ApplyResult`，并在 UI/诊断间共享；验证：测试断言每个 `FailureKind` 都有对应的用户建议文案，不存在空映射。
- [x] 3.3 实现 `CmdEthernetChannel` 的方言探测：执行 `cmd ethernet help`，从输出中识别可用子命令后再选用调用方式；验证：测试用三份真实 help 输出样本（含缺少子命令的一份）断言识别结果与 `COMMAND_ABSENT` / `COMMAND_UNSUPPORTED_SYNTAX` 分类。
- [x] 3.4 实现 `EthernetBinderChannel`（反射/Binder 调用隐藏接口），失败时不得抛到上层；验证：测试用不可用桩断言返回 `PERMISSION_DENIED` 且不抛异常。
- [x] 3.5 实现 `IpCommandChannel`（`ip addr add` + 同网段路由，禁止改默认路由）；验证：测试断言生成的命令序列不包含 `default` 路由变更。
- [x] 3.6 实现 `SystemSettingsChannel`：通过候选组件列表尝试打开 OEM 以太网设置页，全部失败则报告不可用；验证：测试用假 PackageManager 覆盖「命中首个候选」「全部未命中」两种结果。
- [x] 3.7 实现 `ChannelRegistry`：实际执行探针而非按版本推断，输出每个通道的「可用/不可用/未授权 + 原因」；验证：测试断言探测异常不会中断整轮探测，且结果按设计 D1 的优先级排序。
- [x] 3.8 在设置页展示通道状态与 Shizuku 三种状态的引导（未安装/未运行/未授权），授权成功后自动继续；验证：单元测试覆盖三种状态各自的引导文案，界面按钮按状态切换。

## 4. 配置应用、校验与回滚（ip-configuration）

- [x] 4.1 实现 `domain/IpPlan` 与输入校验（格式、前缀范围、网关同网段告警）；验证：单元测试覆盖合法值、非法地址、越界前缀、跨网段网关四组用例。
- [x] 4.2 实现应用流程：读快照 → 选通道 → 执行 → 三次采样校验（约 300ms / 1.5s / 4s）→ 得出结论；验证：测试用可控时钟与假通道覆盖 `Applied` / `NotEffective` / `Overridden` / `Timeout` 四种结论。
- [x] 4.3 实现基于快照的回滚，以及快照不可用时的「切回 DHCP」降级；验证：测试断言失败路径必定尝试回滚或明确返回「无法恢复」，不存在静默失败。
- [x] 4.4 实现「恢复 DHCP」操作与限时校验，未拿到地址时报告「已切换但未获取地址」；验证：测试覆盖成功获取与超时未获取两种结果。
- [x] 4.5 实现跨通道重试：当前通道报 `NOT_EFFECTIVE` 时按优先级尝试下一通道，并记录每轮结果；验证：测试断言重试顺序符合设计 D1，且最终报告保留全部尝试记录。
- [x] 4.6 文档化各通道的持久性与副作用（写入 `docs/channels.md`），并在界面标注当前配置的持久性等级；验证：文档中每个通道都有「持久性 / 副作用 / 适用场景」三栏，界面文案与该表一致。

## 5. 配置档案与持久化

- [x] 5.1 实现 `ConfigProfile` 的增删改查，使用 DataStore 持久化；验证：单元测试覆盖保存后重启读取、重名处理、删除后不再出现在列表。
- [x] 5.2 实现档案一键应用到任意接口，且不改动其他接口；验证：测试用两个接口的假快照断言仅目标接口被写入。
- [x] 5.3 实现档案页（列表、编辑、删除、应用）与删除时的「不影响当前已生效配置」提示；验证：档案页四处入口齐全；删除只动 DataStore、不触碰接口，`ProfileTest` 覆盖删除语义。
- [x] 5.4 文档化档案文件格式与迁移策略（写入 `docs/profiles.md`）；验证：文档给出的字段示例能被实现中的序列化器往返解析（以测试固化）。

## 6. 诊断与交付验证

- [x] 6.1 实现诊断报告生成：设备与系统标识、接口快照、路由与 DNS、各通道探测结果与失败原因；验证：测试断言报告包含全部必需小节，且不含任何凭据字段。
- [x] 6.2 实现诊断页的复制与分享；验证：复制按钮直接把当前报告写入剪贴板，分享走系统 `ACTION_SEND`；真机手动验收见 `docs/real-device-checklist.md`。
- [x] 6.3 编写 `docs/real-device-checklist.md`：列出在真机上需要记录的探测项（`cmd ethernet help` 输出、`dumpsys ethernet`、`ip addr`、系统设置入口是否存在）与判定标准；验证：清单中每一项都有「记录什么 / 如何判定可用」两列。
- [x] 6.4 用 `openspec validate "usbc-ethernet-static-ip" --strict` 与 CI 的 `testDebugUnitTest` 确认全部规格场景都有对应实现或测试；验证：两条命令均通过。

## Workflow follow-up

- 在目标机型上收集诊断报告，确认实际可用通道后再决定是否发布签名版本。
- 真机结果若推翻设计 D1 的优先级，先更新 design.md 再改代码。
- 完成后归档该变更，把 delta 合并进 `openspec/specs/`。
