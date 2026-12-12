<div align="center">

**简体中文** ｜ [English](en/install.md)

[文档首页](README.md) ｜ [返回项目主页](../README.md)

</div>

# 安装指南

## 要求

| 项 | 要求 |
|---|---|
| 系统 | Android 12L（API 32）或更高版本，设备需支持低功耗蓝牙 |
| 框架 | LSPosed 2.1.1 或更高版本（libxposed API 102）。不装 LSPosed 时只能用通知栏和应用主界面控制耳机 |
| Root | 可选，见下文「无 Root 模式与模块激活」 |
| Fast Pair 弹窗 | 完整的 Google Play 服务，见下文「Fast Pair 弹窗适配」 |

## 下载与安装

1. 从 [Releases](https://github.com/bqj6666/FxxkMoondrop/releases/latest) 下载最新的 APK 并安装。正式版的 tag 形如 `402-3.4.2`（`versionCode-versionName`）。
2. 打开 LSPosed 管理器，在模块列表里启用 MoonEar。
3. 勾选下一节列出的作用域，然后重启 Google Play 服务和设置（重启手机最省事）。
4. 打开 MoonEar，按使用引导完成授权。
5. 连接水月雨耳机。

## LSPosed 作用域

作用域只需要两项：

| 作用域 | 用途 | 是否必选 |
|---|---|---|
| `com.google.android.gms` | Fast Pair 弹窗（卡片与连接态）、借 GMS 的 BLE 扫描发现耳机 LE 地址、Google 官方耳机控制面板桥接 | 是 |
| `com.android.settings` | 设置页入口、蓝牙设备详情页里的耳机控制面板 | 否，不勾就没有详情页面板 |

源码里还保留两条不在作用域内的链。LSPosed 不会把模块注入这两个进程，所以这两段代码永远不会执行：

| 预留链 | 目标包 | 状态 |
|---|---|---|
| `hookMoondrop` | `com.moondroplab.moondrop.moondrop_app` | 未启用，不是作用域 |
| `hookBluetooth` | `com.android.bluetooth` | 未启用，不是作用域 |

- 代码完整保留，留给以后多设备适配时启用。
- 模块不 Hook 水月雨官方 App，避免和它自身的逻辑冲突。
- 耳机连接由应用自己的进程识别：`HeadsetReceiver` 收到蓝牙状态变化后发 `BT_EVENT` 广播，不依赖注入 `com.android.bluetooth`。

Fast Pair 弹窗用到的混淆类名（`dtes`、`dthi`、`dtok`）可能在 Google Play 服务重新编译后改名。模块用 DexKit 按 dex 内的特征串反查新类名，只在原类名加载失败时才启用，查不到时仍回退原类名，所以不影响上面任何行为。来历见 [版本历史](version-history.md) 的 2.50 条目。

## 权限与使用引导

首次启动会展示使用引导，横滑分页，共 7 页：关于、权限申请、连接管理、系统集成、耳机控制、适配与诊断、欢迎使用。页内开关与设置页里的是同一个开关，改完立即生效。看完或跳过后不再自动弹出，设置页最底部可以重新打开。

设置页「检查权限」会实时检查 6 项，分两组：

| 分组 | 项目 |
|---|---|
| 必要 | 蓝牙权限、通知权限、GAIA 直连 |
| 可选 | 电池优化白名单、Root、FastPairHook 模块 |

各检查项的点击行为不同：蓝牙和通知权限直接弹出系统运行时授权框，电池优化白名单拉起系统免优化申请弹窗，Root 项在你在 Root 管理器中补授权限后触发重新检测，FastPairHook 模块和 GAIA 直连项仅展示当前状态。结论只看必要项，可选项缺失不算「权限没配好」。

应用清单只申请真正用到的权限：`BLUETOOTH_CONNECT`、`BLUETOOTH_SCAN`、`BLUETOOTH`、`POST_NOTIFICATIONS`、`RECEIVE_BOOT_COMPLETED`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`INTERNET`（用于检查更新和读取 GitHub 发布说明），以及跨进程 Hook 鉴权使用的自定义权限 `com.fxxkmoondrop.secret.permission.HOOK_IPC`。

## 无 Root 模式与模块激活

「有没有 Root」和「LSPosed 模块是否激活」是两个独立条件：

- **模块依赖项（无需 Root）**：Fast Pair 弹窗、系统蓝牙详情页面板、Google 官方耳机控制面板桥接以及经 `PrefsProvider` 提供的弹窗自定义图标由 GMS / Settings 进程里的 Hook 承担。只要 LSPosed 模块已激活，即使 App 没有 Root 权限，这些功能仍照常可用。
- **仅 Root 增强项（可选）**：把自定义图标写入 GMS 私有目录、通过 dumpsys 读取首页当前蓝牙编解码器标签、导出日志时走 Root 复制路径。未授权 Root 时这些增强项静默跳过，不报错、不弹窗。
- **无 Root 且未激活模块**：应用进入无 Root 模式，直连耳机（GAIA BLE / SPP）照常读取电量和切换降噪，可通过通知栏、快捷设置磁贴和应用主界面控制；官方集成开关会因模块未激活而置灰。
- **后台监听不需要 Root**，默认开启。电池优化白名单只由你手动授权，应用不会通过 Root 修改 `deviceidle` 或 `appops`。

更多设计细节见 [架构文档的「无 Root 模式」](architecture.md#无-root-模式)，后台监听的启停时机见 [后台监听](background-monitoring.md)。

## Fast Pair 弹窗适配

Fast Pair 弹窗依赖完整的 Google Play 服务（GMS）。能不能弹出取决于手机系统的 GMS 是否完整，与耳机型号无关。模块本身不需要另外安装 GMS 组件。

| 系统 | Fast Pair 弹窗 | 说明 |
|---|---|---|
| 类原生或原生系统（完整 GMS） | 支持 | 功能完全正常 |
| ColorOS（OPPO、realme、一加） | 需要额外模块 | 搭配 [oplus-cn2global（Magisk 模块）](https://github.com/AndroPlus-org/magisk-module-oplus-cn2global) 和 [Luckytool（Xposed 模块，解除 GMS 限制）](https://github.com/Xposed-Modules-Repo/com.luckyzyx.luckytool) 后可用 |
| 其他系统 | 待实测 | 支持完整 GMS 的系统理论上都能用，尚未逐一验证。可以试试 [unlock-cn-gms](https://github.com/fei-ke/unlock-cn-gms) |

弹窗不出现时，通知栏和应用主界面的控制不受影响。设置 → 功能 → 官方集成里的「连接弹窗」开关可以关掉弹窗。
