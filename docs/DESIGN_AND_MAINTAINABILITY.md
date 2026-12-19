# WorkGuard 统一移动治理架构与上游可维护性设计文档

本文档记录 WorkGuard（`app` + `orgpolicy` + `OwnDroid` + `Exclave` + `InstallerX`）在**Device Owner 激活与多用户协同、组织锁定与个人自管共存、配置者原地演示录制（Dry-Run Staging）、密码学签名持久化、以及上游代码（OwnDroid / Exclave / Shizuku）合并可维护性**方面的核心设计与工程约束。

---

## 1. 模块分层与职责边界

```
┌─────────────────────────────────────────────────────────────────────────┐
│                          :app (WorkGuard Host)                          │
│  AdminConsoleScreen (4-Tab) / AdminConsoleTabSections / PolicyScreen    │
│  AdminPolicyManager (ECDSA secp256r1) / ShizukuDoActivator / Downer     │
└───────────────┬───────────────────────────────┬─────────────────────────┘
                │ 仅通过接口/单点状态交互         │ 仅通过桥接与挂钩层交互
┌───────────────▼───────────────┐ ┌─────────────▼─────────────────────────┐
│    :orgpolicy (Zero-Dep Core) │ │  Upstream Submodules (Hook Isolated)  │
│  - OrgGovernancePolicy        │ │  - :owndroid-app (OwnDroidOrgHooks)   │
│  - OrgPolicyLockStore         │ │  - :exclave-app  (ExclaveOrgHooks)    │
│  - OrgStagingSession          │ │  - :installerx-app (Package Guard)    │
│  - PrivilegeBridges           │ └───────────────────────────────────────┘
└───────────────────────────────┘
```

- **`:orgpolicy`**：纯策略状态机与跨模块契约层（不直接依赖 OwnDroid 或 Exclave 内部实现）。维护持久化锁文件 `workguard_org_lock_state.json`（优先使用 `DeviceProtectedStorageContext`），并维护共享的内存级演示录制会话 `OrgStagingSession`。
- **`:app`**：管理员签发台、员工接收与合规看板、EDCSA `secp256r1` 密钥管理、Armored / Serverless `/get/all` 导出及导出独立 Web 管理端 HTML。
- **`:owndroid-app` & `:exclave-app`**：上游开源工程，仅通过薄桥接实现（`OwnDroidBridgeImpl` / `ExclavePolicyBridgeImpl`）与**单一挂钩入口（`OwnDroidOrgHooks` / `ExclaveOrgHooks`）**接入组织锁及录制模式。

---

## 2. 核心治理机制与关键修复

### 2.1 设备所有者激活与多用户 / 工作资料支持
1. **复用 OwnDroid 原生激活链**：通过 `DeviceOwnerControllerBridge` 直接复用 `ActivationService`（支持 Shizuku、Root、Dhizuku 权限移交及 AOSP `< Android 12` 账户暂禁与 `dumpsys device_policy` / `dpm list-owners` 兼容解析）。
2. **多用户 / Managed Profile 支持**：通过 `DeviceOwnerControllerBridge` 提供受管用户枚举、创建与跨用户现有包安装；工作资料内独立生效 `VpnService` 时，组织分流同样按应用包名与 `RuleEntity` 下发至工作资料空间。

### 2.2 组织强制基线与个人自管共存模型
| 控制域 | 组织强制部分（只读锁定） | 员工自管部分（保留可编辑） |
| :--- | :--- | :--- |
| **OwnDroid 限制/系统项** | `enforcedRestrictions` / `enforcedSystemOptions` 在 UI 与 `ApiReceiver` 均只读锁定 | 其余未出现在组织锁定集合的开关保持完全可用 |
| **OwnDroid 分包开关** | 按 `OrgPackagePolicy` 的 6 项三态开关逐项精确锁定（`suspend` / `hide` / `block_uninstall` / `disable_user_control` / `disable_metered_data` / `keep_uninstalled`） | 未被组织锁定的参数以及组织未点名的个人应用不受影响 |
| **Exclave 分组与节点** | 名称含 `[ORG] ` 或匹配订阅 URL 的分组锁定；勾选 `lockSelectedProxyToOrgGroup` 时强制仅允许切换组织节点 | 不勾选节点锁定时，允许员工在个人节点与组织节点间切换；个人分组可自由增删 |
| **Exclave 路由规则** | `[ORG]` 置顶高优规则（黑名单 -> UID 阻断 -> 白名单 -> UID 代理 -> UID 直连）与 `[ORG-FALLBACK]` 兜底规则锁定顺序和内容 | 用户个人规则保留在置顶规则与兜底规则之间的中间区间，可自由增删排序 |
| **Exclave 分应用 VPN（关键修复）** | 任一包使用 `VPN_PROXY` 或 `VPN_BYPASS` 时，自动只读锁定全局 `proxyApps = "true"` 及对应 `bypassMode`（`false`/`true`），防止用户切换全局开关使组织清单语义反转 | 同模式下用户原有个人清单会被保留；若发生**模式翻转**（`previousBypass != effectiveBypass`），`OrgPolicyLockStore.mergeVpnIndividualPackages` 自动清空旧反向个人清单，防止“原本要代理的个人 App 突然变成绕过 VPN” |
| **VPN 模式冲突检测** | `VPN_PROXY` 与 `VPN_BYPASS` 互斥（Android `VpnService` 仅支持单一 allow/disallow 列表）。存在冲突时以 `VPN_PROXY` 优先并在编排 UI 及 Web 门户弹出告警，推荐混排场景改用 `ROUTE_PROXY` / `ROUTE_DIRECT` / `ROUTE_BLOCK`（sing-box UID 规则可混合共存） | 无冲突或采用 UID 置顶路由时完全兼容 |

### 2.3 配置者演示模式（原地录制 / Dry-Run Staging）
管理员无需在本机激活 Device Owner，也不会启动真实 VPN 隧道或污染本机隐私配置：

```
AdminConsoleScreen
  │
  ├─► [OwnDroid 原地录制]
  │     1. OrgStagingSession.startOwnDroidStaging(draft.*)
  │     2. OwnDroidOrgHooks.effectivePrivilege 模拟 DO=true，释放非锁定 UI 供浏览点选
  │     3. 各 ViewModel 拦截真实 DPM API，将变更写入 OrgStagingSession.record*
  │     4. 顶部常驻 OwnDroidStagingBanner，点「完成录制」调用 finishOwnDroidStaging()
  │
  └─► [Exclave 沙盒 Diff]
        1. captureCurrentGlobalPrefs() 记录管理员本机基线快照 baseline
        2. OrgStagingSession.startExclaveStaging(existingPrefs, packagePolicies, baseline)
        3. SagerNet.startService() / MainActivity FAB / SwitchActivity 在 staging 下禁止拉起真实 VPN
        4. MainActivity OnSharedPreferenceChangeListener 调用 ExclaveOrgHooks.recordPreferenceIfStaging(key)
        5. 点「完成录制」触发 exportDiffStagingCapture(baseline, restoreBaselinePrefs = true)：
           - 仅提取相对 baseline 变更的 Global Prefs Diff
           - 提取分应用 VPN 模式/包列表并剔除冗余的 proxyApps / bypassMode 原生键
           - 仅打包 profiles + rules（includeSettings = false），不覆盖员工个人全局偏好
           - 自动还原管理员本机的 baselinePrefs；若直接返回或销毁 Activity（非配置变更），onDestroy 自动还原基线并 cancelStaging()
```

`AdminConsoleScreen` 同时在 `LaunchedEffect(Unit)` 与 `ON_RESUME` 生命周期回调消费 `OrgStagingSession.consumeCompletedResult()`，将录制结果回填进草稿 `AdminConsoleDraftStore`。

### 2.4 管理员签名密钥持久化
- `CryptoEngine` 新增 PKCS#8 私钥导入导出（`exportPrivateKey` / `importPrivateKey`）。
- `AdminPolicyManager.init(context)` 在 `WorkGuardApplication` 与 `AdminConsoleScreen` 启动时自动从 `SharedPreferences("workguard_admin_keys")` 加载持久化的 `ECDSA secp256r1` 密钥对，首次运行生成并落盘；仅当管理员显式点击「重置密钥」调用 `regenerateKeys(context)` 时才轮换密钥。

---

## 3. UI 信息架构与搜索体验优化

1. **控制台 4-Tab 分栏 (`AdminConsoleScreen` + `AdminConsoleTabSections`)**：
   - 顶部保留可折叠的合规审计与实时草稿摘要卡（限制数、系统项数、Exclave 项数、分包数、VPN 冲突告警徽章）。
   - `TabRow` 划分为 `基础与网关`、`参数目录`、`应用分包`、`密钥与签发` 四个职责清晰的标签页。
2. **全链路实时检索与输入健壮性**：
   - **OwnDroid 用户限制 (`UserRestrictionScreen`)**：新增跨分类全局实时搜索，可直接从主页定位 `DISALLOW_*` 并查看锁态。
   - **OwnDroid 系统选项 (`SystemOptionsScreen`)**：支持按标题与底层配置键过滤。
   - **包策略编辑器 (`PackagePolicyEditorCard`)**：自动加载已安装应用中文名称，支持「包名 + 应用名」搜索、按分流/受控类型快速筛选 Chips；内置 Android 包名格式校验（阻断空格与非法字符）、卡片折叠展开（超过 6 个策略自动折叠概览，支持「全部展开/收起」）、Work Profile 多用户 VPN 隔离提示，并在存在 `VPN_PROXY` + `VPN_BYPASS` 混用时展示琥珀色冲突横幅。
   - **网关编排与域名清洗 (`AdminConsoleTabSections` + `SecurityPolicy`)**：签发策略及生成独立 Web 管理后台时自动剥离 `http(s)://` 协议、端口、路径及参数（同时保留 `*.` 与 `domain:` / `full:` / `domain_regex:` 等 sing-box 前缀）；「标准办公并重置」新增二次确认弹窗，防止误触清空草稿。
   - **安全退出与免卸载边界 (`DownerCleaner` + `SafeExitScreen`)**：`DownerCleaner.shouldWipeSideloadedOnExit()` 仅在设备已接受组织策略（`activePolicyId` 非空）且策略开启 `exitWipeSideloaded = true` 时才执行侧载清算；**若设备尚未接受任何组织管控或策略允许免清算退出，Downer 将跳过应用卸载步骤并保留全部已安装应用与数据，直接清理残余限制并释放 Device Owner 权限**。
   - **高级参数目录 (`OrgConfigCatalogEditor`)**：按模块筛选、跨语言标题/键/说明检索与分类折叠。
3. **全局响应式权限与生命周期同步（消除切 Tab 才刷新的陈旧状态）**：
   - **单一事实源 (`DeviceControlFacade.privilegeState`)**：暴露 `StateFlow<DevicePrivilegeSnapshot>`，将 Device Owner / Profile Owner / Dhizuku 与 Shizuku 运行/授权状态统一发布，禁止各子页面在 Compose Body 或 `remember { mutableStateOf(...) }` 中做一次性非响应式快照读取。
   - **全链路主动推送与恢复同步**：`OwnDroid Receiver` 在 `onEnabled`/`onDisabled`/`onProfileProvisioningComplete` 触发时刷新 OwnDroid `privilegeState`，`WorkGuardApplication` 收集该流并反向驱动 `DeviceControlFacade.refreshPrivilegeState(..., syncOwnDroid = false)`；`MainActivity` 及所有子页面（`DashboardScreen`、`OwnDroidControlScreen`、`VpnFirewallScreen`、`AppInstallerScreen`、`TelemetryScreen`、`SafeExitScreen`、`AdbGuideDialog`）统一订阅 `privilegeState` 并在 `ON_RESUME` 时同步 `OrgPolicyLockStore.reloadFromDisk()` 与引擎状态。

---

## 4. 上游合并与长期可维护性保障

为保证将来拉取 **OwnDroid** 或 **Exclave** 上游更新时冲突面最小、改动可审计，所有 UI / ViewModel / Activity / Fragment 层改动**严禁直接引用 `OrgPolicyLockStore` 或 `OrgStagingSession`**，必须通过各自模块根包下的唯一 Hook 类中转。

### 4.1 侵入点清单（Inventory）

#### A. OwnDroid (`:owndroid-app`)
| 文件路径 | 职责边界 | 上游同步冲突风险 |
| :--- | :--- | :--- |
| `OwnDroidOrgHooks.kt` *(WorkGuard 新增)* | **唯一规则与录制中心**：所有锁判断、录制读写、`effectivePrivilege`、`OwnDroidStagingBanner` | **零冲突**（独立文件） |
| `OwnDroidBridgeImpl.kt` *(WorkGuard 新增)* | `DeviceOwnerControllerBridge` 实现与枚举目录、多用户与激活桥 | **零冲突**（独立文件） |
| `ActivationService.kt` *(扩展辅助)* | 补充 AOSP `< 12` 账户暂禁与解析公开静态方法 | **极低**（纯新增工具函数） |
| `Receiver.kt` | `onEnabled`/`onDisabled`/`onProfileProvisioningComplete` 同步刷新 `container.privilegeState` | **极低**（独立辅助方法调用） |
| `MainActivity.kt` & `Home.kt` | 同步解析 `extra_start_destination` 作为初始回退栈起始路由（修复直跳 `app_lock_settings` 等子路由崩溃）、包裹 `OwnDroidStagingBanner`、引用 `OwnDroidOrgHooks.effectivePrivilege` | **极低**（独立起始路由映射 + 单行插入） |
| `ApiReceiver.kt` | 对外广播控制入口校验 `OrgPolicyLockStore` 锁 | **极低**（独立前置校验分支） |
| `feature/*`, `ui/navigation/EntryProvider.kt` | 完整恢复 OwnDroid 原生功能入口（LockTask、Keyguard、ResetPassword/Token、FRP、`displayDangerousFeatures` 等），并对会绕过活跃组织监管的 WipeData / DeleteWorkProfile / TransferOwnership 挂载 `OwnDroidOrgHooks.hasActiveOrgPolicy()` 守卫；所有 `MyViewModelFactory` 管理的子路由显式传入 `factory = container.viewModelFactory` | **低**（按行委托 `OwnDroidOrgHooks`，无业务逻辑内联） |

#### B. Exclave (`:exclave-app`)
| 文件路径 | 职责边界 | 上游同步冲突风险 |
| :--- | :--- | :--- |
| `ExclaveOrgHooks.kt` *(WorkGuard 新增)* | **唯一规则与录制中心**：分组/规则/偏好/VPN 包锁定判断、录制偏好、View 版 `attachStagingBannerIfNeeded` | **零冲突**（独立文件） |
| `ExclavePolicyBridgeImpl.kt` *(WorkGuard 新增)* | `ExclaveControllerBridge` 实现（订阅与置顶/兜底规则维护、JSON 导入导出、Diff 录制） | **零冲突**（独立文件） |
| `SagerNet.kt` & `DataStore.kt` | `startService()` 在 staging 下短路；`bypass`/`individual` 读取组织锁定覆盖 | **极低**（2–5 行守护逻辑） |
| `ui/MainActivity.kt`, `ui/SwitchActivity.kt`, `ui/SettingsPreferenceFragment.kt`, `ui/AppManagerActivity.kt`, `ui/GroupFragment.kt`, `ui/GroupSettingsActivity.kt`, `ui/RouteFragment.kt`, `ui/RouteSettingsActivity.kt`, `ui/ConfigurationFragment.kt` | 仅单行委托 `ExclaveOrgHooks` 实现锁定禁用、按钮屏蔽或录制回调 | **低**（所有复杂判断留在 `ExclaveOrgHooks`） |

#### C. InstallerX (`:installerx-app`)
- 完整 Android 6.0+（API 23+）兼容补丁清单、可维护性隔离原则及上游 Rebase 校验步骤见独立文档 [`INSTALLERX_COMPAT_PATCHES.md`](./INSTALLERX_COMPAT_PATCHES.md)（隔离 `FileChannelCompat.kt`、`PackageManagerUtil.kt`、`SessionParamsExt.kt` 与 NIO Desugaring）。

### 4.2 上游升级与 Rebase 检查清单（Merge Checklist）
1. **核对独立新增文件**：确认 `OwnDroidOrgHooks.kt`、`OwnDroidBridgeImpl.kt`、`ExclaveOrgHooks.kt`、`ExclavePolicyBridgeImpl.kt`、`FileChannelCompat.kt` 与新增布局外联保持完好。
2. **逐一验证 Hook 点位**：按上表检索 `OwnDroidOrgHooks`、`ExclaveOrgHooks` 与 InstallerX 兼容包装方法，确保上游新增设置项/路由画面若涉及危险操作，也挂载对应的 `is*Locked`、`hasActiveOrgPolicy()`、`container.viewModelFactory` 与 staging 短路守卫。
3. **Key 常量兼容性审查**：若 Exclave 上游重命名 `Key.kt` 中的偏好键名（如 `"routeMode"`、`"proxyApps"`、`"bypassMode"`、`"individual"`），需同步更新 `OrgPolicyLockStore.kt` 与 `ExclavePolicyBridgeImpl.kt`。
4. **回归验证**：运行 `gradle :app:testDebugUnitTest --console=plain` 确保全量 Robolectric 测试（包含策略锁、旧版 AOSP 兼容解析、UID 规则优先级、Diff 录制还原、Downer 免卸载边界、响应式权限状态流、OwnDroid `app_lock_settings` 深链直达、以及 InstallerX Android 6 兼容 IO/PM 工具）通过。
