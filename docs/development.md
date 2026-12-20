<div align="center">

**简体中文** ｜ [English](en/development.md)

[文档首页](README.md) ｜ [返回项目主页](../README.md)

</div>

# 开发指南

> 对应版本：3.4.2（versionCode 402）

## 构建环境

以下版本取自 `build.gradle.kts`、`app/build.gradle.kts` 和 `gradle/wrapper/gradle-wrapper.properties`：

| 项 | 版本 |
|---|---|
| JDK | 21（`compileOptions` 与 Kotlin `jvmTarget` 都是 21，CI 也用 21） |
| Gradle | 9.6.0（wrapper 固定） |
| AGP | 9.4.1（AGP 9 内置 Kotlin 支持，`app` 模块不再声明 `org.jetbrains.kotlin.android`） |
| Kotlin | 2.4.10（Compose 编译器插件版本与之一致） |
| compileSdk / minSdk / targetSdk | 37 / 32 / 37 |
| versionName / versionCode | 3.4.2 / 402 |
| ABI | `arm64-v8a`、`armeabi-v7a`（剔除 DexKit 的 x86 库，APK 小约 0.8MB） |

技术栈：Kotlin（另有两个 Java 文件 `BleSourceProtocol.java`、`BleSourceSwitchClient.java`），Material 3 主题 `Theme.Material3Expressive.DayNight.NoActionBar` 加动态取色，包名 `com.fxxkmoondrop.secret`。

## 构建命令

```bash
# Release 构建（R8 压缩已开启）
./gradlew :app:assembleRelease -PfxxkKeypass=<签名密码>

# Debug 构建
./gradlew :app:assembleDebug

# JVM 单元测试（CI 跑的就是这一条）
./gradlew testDebugUnitTest
```

产物在 `app/build/outputs/apk/release/app-release.apk`。

`scope.list`、`java_init.list`、`module.prop` 位于 `app/src/main/resources/META-INF/xposed/`，由 `packaging.resources.merges += "META-INF/xposed/*"` 在打包时合并进 APK，构建后不需要再做任何后处理。旧的 `postEdf` 任务和 `tools/post_edf.py` 在 3.2.13 删除：这个任务从未被调用过，它注入的 `ascope.list` 也从未存在过。

### 签名配置

`app/build.gradle.kts` 的 `signingConfigs.release` 这样读取签名信息：

- 密码：先读环境变量 `FXXK_KEYPASS`，再读 Gradle 属性 `-PfxxkKeypass=`。
- 别名：Gradle 属性 `-PfxxkKeyAlias=`，默认 `fxxk`。
- 密钥库：项目根目录的 `app2.keystore`，需要自备，不在仓库里。

### 本机构建封装 `g9.sh`

`g9.sh` 只服务作者的 ARM64 PRoot / 容器环境，其他机器直接用 `./gradlew`。那个环境里 JDK 的 `Files.getFileStore()` 对 `/dev` 以外的路径都报 "Mount point not found"，而 Gradle 9 建临时目录时要调用它，所以脚本：

1. 把 `GRADLE_USER_HOME` 指向 `/dev/gh2`（必须是真实目录，符号链接不行），并把磁盘上的 Gradle 缓存 bind mount 进去，不复制到 tmpfs。
2. 把 launcher JVM 的 `-Djava.io.tmpdir` 指向 `/dev/gtmp2`。`JAVA_OPTS`、`GRADLE_OPTS`、`-Dorg.gradle.jvmargs` 都无效，脚本直接启动 `gradle-launcher-9.6.0.jar`。
3. 同步 `~/.gradle/gradle.properties`，保留本机的 AAPT2 覆盖配置。

本机 AAPT2 覆盖：ARM64 上要用 qemu 包装过的 AAPT2，版本必须与 AGP 一致（当前 9.4.1）。通过 `g9.sh` 构建时，请用环境变量 `FM_AAPT2=/绝对路径/aapt2 ./g9.sh ...` 覆盖路径；脚本默认会依次探测 `/workspace/tools/aapt2-941/aapt2` 与旧工作区兜底路径，只要找到可执行文件就会在命令行末尾追加 `-Pandroid.aapt2FromMavenOverride=$AAPT2`，由于 Gradle 对重复 `-P` 参数采用后者覆盖前者，直接传给 `g9.sh` 的 `-Pandroid.aapt2FromMavenOverride=...` 会被默认路径覆写。直接调用 `./gradlew`（或在不存在默认路径的机器上）时，可改用 `-Pandroid.aapt2FromMavenOverride=/绝对路径/aapt2` 或写入本机 `~/.gradle/gradle.properties`。这个路径不要写进仓库，升级 AGP 时同步更换 AAPT2 包装器。

```bash
./g9.sh assembleDebug
./g9.sh testDebugUnitTest
./g9.sh :app:assembleRelease -PfxxkKeypass=<签名密码>
```

`tools/test_g9.py` 用假 JVM 在沙箱路径里测试这个脚本，不需要 ARM64 主机：`python3 tools/test_g9.py`。

## 目录结构

```
FxxkMoondrop/
├── app/
│   ├── build.gradle.kts            # AGP 配置、签名、R8、依赖
│   ├── proguard-rules.pro          # LSPosed 入口与 manifest 组件的 keep 规则
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/             # CHANGELOG.md 副本（应用内更新日志兜底）、ga2_icon.png
│       │   ├── res/
│       │   └── resources/META-INF/xposed/
│       │       ├── java_init.list  # 入口类 com.fxxkmoondrop.secret.XposedEntry
│       │       ├── module.prop     # LSPosed 模块元信息
│       │       └── scope.list      # 作用域 gms + settings
│       └── test/                   # JVM 单元测试与 fixtures
├── src/com/fxxkmoondrop/secret/    # 全部源码（唯一权威源）
│   ├── *.kt / *.java               # App 进程代码
│   ├── hook/
│   │   ├── FastPairHookEntry.kt    # GMS 进程：Fast Pair 弹窗与 BLE 扫描
│   │   ├── HalfSheetPanelHook.kt   # GMS 进程：半屏弹窗面板
│   │   └── HearableControlHook.kt  # GMS 进程：Hearable Controls 官方面板桥接
│   └── ui/miuix/                   # HyperOS 观感轨（已停用，代码保留）
├── docs/                           # 文档（本目录），英文版在 docs/en/
│   └── module/README.md            # 同步到 LSPosed 模块仓库的说明页
├── tools/
│   ├── release_notes.py            # 从 CHANGELOG.md 生成 GitHub Release 说明
│   ├── check_vectors.py            # 矢量图标几何自检
│   └── test_g9.py                  # g9.sh 的单元测试
├── screenshots/                    # README 截图与赞赏码
├── gradle/wrapper/                 # Gradle 9.6.0 wrapper
├── build.gradle.kts                # 根项目：只声明插件版本（apply false）
├── settings.gradle.kts
├── g9.sh                           # 本机 Gradle 9 封装
├── CHANGELOG.md                    # 更新日志（release_notes.py 读取）
├── SUMMARY / SCOPE / SOURCE_URL    # LSPosed 模块仓库元数据
└── README.md / README.en.md
```

源码目录 `src/` 在 `app/build.gradle.kts` 里同时注册为 `kotlin.directories` 和 `java.directories`（`../src`），不复制到 `app/src/main/java/`。两者必须同时注册，只写 java 会导致 Kotlin 编译 NO-SOURCE。

## 版本号规范

| 项 | 格式 | 当前值 |
|---|---|---|
| versionName | `{主版本}.{次版本}[.{补丁}]`，如 `3.4.2`。3.0 之前用 `alpha.x.y`（`x` 是里程碑，`y` 是迭代） | `3.4.2` |
| versionCode | 单调递增的整数 | `402` |
| 正式版 tag | `{versionCode}-{versionName}`，如 `402-3.4.2` | |

发版时同步改五处：

1. `app/build.gradle.kts`：`versionCode` 和 `versionName`。
2. `CHANGELOG.md`：顶部加一节 `## {versionName} ({versionCode})`。`tools/release_notes.py` 按这个标题切段生成 Release 说明。
3. `app/src/main/assets/CHANGELOG.md`：复制一份 `CHANGELOG.md`。应用内「更新日志」从 GitHub 读不到时用它兜底。
4. `app/src/main/resources/META-INF/xposed/module.prop`：`version`，LSPosed 管理器显示用，必须与 `versionName` 一致。
5. `app/src/main/AndroidManifest.xml`：文本 manifest 里的 `android:versionCode` / `android:versionName`。AGP 合并时会用 `build.gradle.kts` 的值覆盖，但仓库里不该留旧版本号。

README 不再维护版本历史。README 顶部的版本号由 release 徽章自动显示，3.3.1 及更早的说明存档在 [版本历史](version-history.md)。

提交信息遵循 Conventional Commits，如 `fix(ui): ...`、`build: ...`、`chore(release): 3.4.2 (402)`。

## LSPosed 模块元信息

入口声明 `META-INF/xposed/java_init.list`：

```
com.fxxkmoondrop.secret.XposedEntry
```

模块属性 `META-INF/xposed/module.prop`（节选）：

```
minApiVersion=101
targetApiVersion=102
staticScope=true
autoHotReload=true
```

作用域 `META-INF/xposed/scope.list`：

```
com.google.android.gms
com.android.settings
```

`XposedEntry.onPackageReady` 里的路由：

| 包名 | 用途 | 在 `scope.list` 里 |
|---|---|---|
| `com.google.android.gms` | Fast Pair 弹窗、BLE 扫描、Hearable Controls 桥接 | 是 |
| `com.android.settings` | 设置页入口、蓝牙详情页面板与 Slice | 是 |
| `com.android.bluetooth` | A2DP 连接状态监听（`hookBluetooth`） | 否，预留，不执行 |
| `com.moondroplab.moondrop.moondrop_app` | 逆向参考官方 GATT 路径（`hookMoondrop`） | 否，预留，不执行 |

不在 `scope.list` 里的包不会被 LSPosed 注入，对应的 Hook 代码不会执行。

## 依赖

| 依赖 | 版本 | 用途 |
|---|---|---|
| `io.github.libxposed:api` | 102.0.0 | Xposed API，compileOnly，运行时由 LSPosed 提供 |
| `com.google.android.material:material` | 1.14.0 | Material 3（含 M3 Expressive）组件 |
| `com.materialkolor:material-color-utilities` | 5.0.1 | 「M3 标准」调色板用到的 HCT 色彩计算 |
| `org.luckypray:dexkit` | 2.3.0 | 运行时按特征反查 GMS 的混淆类名 |
| `androidx.slice:slice-core` / `slice-builders` | 1.0.0 | 蓝牙详情页「耳机控制」Slice（`HearableSliceProvider`） |
| `androidx.appcompat:appcompat` | 1.7.0 | AppCompat |
| `androidx.fragment:fragment` | 1.7.1 | Fragment |
| `androidx.core:core` | 1.16.0 | AndroidX 核心 |
| `androidx.recyclerview:recyclerview` | 1.3.2 | 列表 |
| `androidx.lifecycle:*` | 2.7.0 | 生命周期 |
| `org.jetbrains.kotlin:kotlin-stdlib` | 2.4.10 | Kotlin 标准库 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.7.3 | 协程 |
| `junit:junit` | 4.13.2 | 单元测试 |
| `org.json:json` | 20260719 | 单元测试用的真实 JSON 实现（android.jar 里的是桩） |

完整列表见 `app/build.gradle.kts`。

HyperOS 观感轨（`UiStyle.MIUIX`）还在依赖里：Compose BOM 2026.05.01、`miuix-ui-android` / `miuix-preference-android` 0.9.4、`androidx.navigation:navigation-runtime` 2.10.0 和 `navigationevent` 1.1.1。这条轨从 3.2.20 起停用，代码完整保留，所以 Compose 编译器插件和 compileSdk 37 仍然需要（Miuix 的 aar 要求 `minCompileSdk=37`）。

## Android 组件

以 `app/src/main/AndroidManifest.xml` 为准。

### Activity（10 个）

| 类 | exported | 说明 |
|---|---|---|
| `MainActivity` | true | 主界面，三页 Fragment（概览 / 设置 / 关于）加底部导航 |
| `PermissionActivity` | false | 权限检测页 |
| `OnboardingActivity` | false | 首启使用引导（7 页横滑） |
| `ThemeSettingsActivity` | false | 主题设置 |
| `EqEditorActivity` | false | 均衡器编辑 |
| `EqSppActivity` | false | EQ 通道（SPP）调试页 |
| `ServiceProbeActivity` | false | 服务探测（GATT）调试页 |
| `ConnectLogActivity` | false | 连接日志 |
| `DebugLogActivity` | false | 调试日志 |
| `ManualConnectActivity` | false | 手动连接 |

### Service（2 个）

| 类 | exported | 说明 |
|---|---|---|
| `HeadsetDetectService` | false | 连接期间运行的普通后台 Service，不是前台服务，manifest 没有 `foregroundServiceType`，也不申请 `FOREGROUND_SERVICE*`。负责蓝牙连接监听、GAIA 直连和 ANC 轮询，无耳机 30 秒后停止 |
| `AncTileService` | true | 快捷设置「降噪」磁贴，权限限定为 `BIND_QUICK_SETTINGS_TILE`，只有系统能绑定 |

### ContentProvider（2 个）

| 类 | authority | 说明 |
|---|---|---|
| `PrefsProvider` | `com.fxxkmoondrop.secret.prefs` | 跨进程读写设置，3.3.1 起按已安装宿主的 UID 鉴权 |
| `HearableSliceProvider` | `com.fxxkmoondrop.secret.slices` | 蓝牙详情页「耳机控制」Slice，交给系统 SliceView 渲染 |

### Receiver（3 个）

| 类 | exported | 说明 |
|---|---|---|
| `BootReceiver` | true | 开机、应用更新、ACL / A2DP / HEADSET 连接广播，以及 `BT_EVENT` |
| `AliveReceiver` | false | 非唤醒看门狗 |
| `NotifActionReceiver` | false | 通知栏降噪档位按钮 |

## 开发注意事项

### 弹窗布局

弹窗的坐标参数由 `FastPairHookEntry.PopupProfile` 数据类承载（`PopupProfile` 本身没有 companion object）。基准档位 `PROFILE_61`（1216×2640）和占位档 `PROFILE_63` 定义在 `FastPairHookEntry` 的 companion object 中。

当前 `FastPairHookEntry.resolveScreenProfile(act)` 以 `PROFILE_61` 为基准，按当前屏幕相对 `1216×2640` 的宽/高比例动态缩放绝对像素字段（`iconSizePx`、`iconTopPx`、`batteryTopPx`、`modeBarTopPx`），而以 dp 语义使用的字段（`modeItem*Px`、`settingsOffsetFromBtnPx`、`iconTitleGapPx`、`modeBarGapPx`）保持原值。如果某个机型动态缩放后仍有偏移、需要单独的实测例外值，在 `FastPairHookEntry` 的 companion object 中新增常量并在 `resolveScreenProfile()` 中优先匹配，真机验证后标注为实测值。

电量文字优先写进 GMS 原生的 `subhead`（耳机名副标题），只有 `subhead` 缺失时才自绘，位置从 `PopupProfile` 读取。

### ANC 映射

`AncProfileLib` 管理 GET 和 SET 两个方向的映射。新型号实测后：

1. 在 `AncProfileLib.PROFILES` 里按设备名关键字加条目。
2. SET 方向（界面档位到设备码）和 GET 方向（设备码到界面档位）分开填写。
3. 用户自定义映射优先级最高，会覆盖档案库。
4. 布丁 PUDDING 有 5 档 ANC（多一档「自适应降噪」），SET 映射 `[0, 4, 2, 3, 1]`。

协议字节与实测数据见 [适配说明](adaptation.md)。

### 蓝牙设备详情页注入

Settings 进程的注入集中在 `XposedEntry.hookDeviceDetailsPanel`，渲染由 `ControlPanel`、`DeviceDetailsPanel`、`CtrlBus` 负责。这几个类只做界面和回调，不直接调用 BLE 或 GAIA 单例。面板通过 `ContentObserver` 监听 `content://com.fxxkmoondrop.secret.prefs/dc_cmd` 刷新，卸载时注销。完整流程见 [架构文档](architecture.md#4-蓝牙设备详情页控制面板注入)。

### 跨进程广播

- Action 名以 `com.fxxkmoondrop.secret.` 开头。
- 常量在 `GaiaConstants` 或 `FastPairHookEntry` 里声明。
- App 侧在 `AncBridge` 或 `PopupGate` 里收发。
- GMS 进程里 `registerReceiver` 要用 `Context.RECEIVER_EXPORTED`。

### LE 地址发现

不要硬编码 MAC 地址。地址发现走自愈闭环：

1. `GaiaBleClient.requestRemoteScan()` 广播 `ACTION_REQ_LE_SCAN`。
2. GMS 进程扫描后广播 `ACTION_LE_ADDR_FOUND`。
3. App 收到后，只有服务确认过的地址才持久化到文件和 SharedPreferences。
4. 地址变化时自动重新发现。

### CapabilityProbe

- 断连和每次新的 GATT 会话都要 `reset()` 探测状态。
- 探测超时 3500ms，超时后自动重发。
- `ancPath` 锁定后不再重复探测，直到断连。

## 调试

### 日志 Tag

| Tag | 进程 | 内容 |
|---|---|---|
| `MoondropHeadset` | App | 蓝牙连接、后台服务、弹窗触发 |
| `GaiaBleClient` | App | GAIA BLE 连接 |
| `MoondropSpp` | App | SPP 通道（EQ） |
| `CapabilityProbe` | App | ANC 路径探测 |
| `AncBridge` | App | ANC 模式桥接 |
| `FastPairHook` | GMS | 弹窗 Hook 与广播 |
| `FxxkMoondrop` | GMS / Settings | 模块入口路由与 Hook 工具 |

设置 → 诊断里的「调试模式」打开后，「调试日志」页可以直接看应用内日志和相关 logcat。

### 日志抓取

设置页「收集日志」把六类日志打包成 ZIP：`01_系统信息`、`02_应用与设置`、`03_蓝牙信息`、`04_运行环境`、`05_logcat`、`06_运行日志`。英文界面下文件名为英文。

### 测试

```bash
./gradlew testDebugUnitTest      # JVM 单元测试
python3 tools/test_g9.py         # g9.sh 测试
python3 tools/check_vectors.py   # 矢量图标几何自检
```

JVM 单元测试在 `app/src/test/java/com/fxxkmoondrop/secret/`，覆盖 GAIA / 9ECA 帧构造与收包校验、RFCOMM 切帧、GATT 串行队列、ANC 映射与型号档案、Hook 返回值安全与 IPC 鉴权、后台监听、更新检查、EQ 预设和 M3 规范检查。用例数随版本变化，以 `./gradlew testDebugUnitTest` 的输出为准。

被测的核心类（如 `GaiaCommands`、`AncProfileLib`）是纯字节逻辑，不需要 Robolectric。`testOptions.unitTests.isReturnDefaultValues = true` 给缺失的框架桩返回默认值；需要真实 JSON 解析的测试用 `org.json:json`。

## 发布检查清单

- [ ] `app/build.gradle.kts` 的 `versionCode` 和 `versionName` 已更新
- [ ] `app/src/main/resources/META-INF/xposed/module.prop` 的 `version` 已同步
- [ ] `app/src/main/AndroidManifest.xml` 的 `android:versionCode` 和 `android:versionName` 已同步
- [ ] `CHANGELOG.md` 顶部已加新条目，并复制到 `app/src/main/assets/CHANGELOG.md`
- [ ] `./gradlew testDebugUnitTest` 通过
- [ ] `assembleRelease` 构建通过
- [ ] 真机验证：弹窗显示、ANC 控制、电量读取
- [ ] 推送 `{versionCode}-{versionName}` tag，CI 用 `tools/release_notes.py` 生成 Release 说明
