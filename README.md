# MoonEar

![Android](https://img.shields.io/badge/Android-12L%2B-3DDC84?style=flat-square&labelColor=555555)
![Xposed](https://img.shields.io/badge/Xposed-API_102-E64A19?style=flat-square&labelColor=555555)
![Target](https://img.shields.io/badge/Target-gms_%7C_settings-007EC6?style=flat-square&labelColor=555555)
![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square&labelColor=555555)

> **语言 / Language**：[English](README.en.md) ｜ [简体中文](README.md)

> 作者：[bqj6666](https://github.com/bqj6666) ｜ 

> [![最新正式版](https://img.shields.io/github/v/release/bqj6666/FxxkMoondrop?style=flat-square&labelColor=555555&color=2ea44f&label=%E6%9C%80%E6%96%B0%E6%AD%A3%E5%BC%8F%E7%89%88)](https://github.com/bqj6666/FxxkMoondrop/releases/latest) ｜ [更新日志](CHANGELOG.md)

**MoonEar**（前身 FxxkMoondrop，仓库名沿用）：Moondrop 蓝牙耳机助手。耳机连接时自动弹出 **Fast Pair 卡片**，并通过 **GAIA BLE 协议直连**耳机读取状态、控制降噪。项目本体是一个 **LSPosed / Xposed 模块**。

> **AI vibe coding声明**：本项目应用代码**部分使用 AI 辅助生成**，代码已经开发者人工审查与实机验证，但仍可能存在逻辑错误、安全缺陷或兼容性问题。**请仔细核对代码后再使用**，使用风险自负。
>
> **逆向声明**：本项目借助利用 Moondrop App（`com.moondroplab.moondrop.moondrop_app`）的私有接口实现耳机控制与状态读取，**仅供学习研究使用**。项目**不包含 Moondrop App 的任何代码、资源或反编译产物**；所有 hook 目标类名仅以字符串形式引用。请勿用于商业用途，使用后果自负。

---

## 功能

- **蓝牙监听 + GAIA 直连**：BLE GATT 直连耳机，读取左右耳电量，控制降噪
- **ANC 型号档案库**：`AncProfileLib` 按设备名自动套用实测设备码映射（如 GA2 实测 1=关/2=降/3=抗风/4=透传），未实测型号回退默认映射；设置页可自定义映射优先生效
- **FastPairHook（LSPosed 模块，注入 Google Play 服务）**：借道 GMS 的 BLE 扫描能力动态发现耳机 LE 地址并推送给应用
- **自愈闭环**：无缓存 → REQ 扫描 → GMS 推送 → 连接成功写回文件 / SP → 下次秒连；地址变化自动重新发现（**地址全动态发现**）
- **弹窗模式**：Google Fast Pair 半屏弹窗（注入 GMS 的 HalfSheetActivity）；弹窗「设置」按钮跳转系统蓝牙设备详情页
- **系统设置蓝牙详情注入（LSPosed）**：Hook `com.android.settings` 的蓝牙设备详情页（`BluetoothDeviceDetailsFragment`），注入降噪与功能控制面板（抗风 / 增益 / 指示灯），靠近设置界面即点即调；未连接时整块收起，连上但耳机未就绪时用官方加载行原位占位
- **Google 官方耳机控制面板桥接（LSPosed，注入 Google Play 服务）**：Hook GMS 的 Hearable Controls 链路（GFPS 消息组 `0x08`）—— 以 DexKit 特征定位官方 ANC 子模块、放开 Fast Pair 缓存门禁，在**意图入口**与**管理器发送出口**两处接住面板上的点击（降噪 / 通透 / 音量条 / 提示音和振动），翻译成 GAIA 请求交给应用真实下发给耳机；并把应用侧真实档位注入官方 DataStore，官方界面高亮与实际状态保持一致。无 Root 模式下该项注入停用
- **官方空间音频 / 头部跟踪两行（LSPosed）**：详情页直接使用系统自带的「空间音频」与「头部跟踪」两个开关，不再自绘控件 —— 官方那两行在本机被系统判定为不可用并自行移除，模块放开该判定后交由官方渲染，勾选态与点击接到耳机端（GAIA）；仅对本模块支持的耳机接管，他牌耳机（含系统原生支持空间音频者）原样交还官方
- **扩展设备控制（DC）**：空间音频 / 头部追踪 / 增益 / 指示灯控制；三档追踪档位由 `AncProfileLib` 统一换算 —— 空间音频开着时不会停在「关闭追踪」，读到 0 档自动补为 30°，用户在软件内明确关过则尊重其选择。设备码映射由 `AncProfileLib.DcProfile` 按型号提供
- **三协议自动识别**：GAIA V3（BLE）/ GAIA V4（RFCOMM/SPP，布丁）/ Moondrop 私有 9ECA0000 自动路由；dual-mode 设备 BLE 失败回退 RFCOMM/SPP；纯经典蓝牙设备（如水月雨布丁）直接走 SPP，不再空等 BLE 超时。
- **9ECA 私有协议客户端**：音源切换 / EQ / MIC / SN（复用同一 GATT 连接，与 GAIA 并存）
- **设备通知**：耳机电量与降噪控制合并为**一条**常驻通知（只显示左右耳，不含充电盒）；档位按钮带大图标、当前档位实心高亮，颜色随系统动态取色；按钮按设备**实际支持的能力**生成
- **快捷设置磁贴**：下拉快捷面板的「降噪」磁贴，一次点击循环切换档位；档位不硬编码，与通知栏 / 主界面 / 官方面板共用同一份能力判据；耳机未连接时置灰，点它打开应用
- **均衡器（3.3.0 重写）**：概览页入口，走经典蓝牙 SPP（`0A 05` 读 / `0A 06` 写）—— 5 段参数均衡可读可写（频点 / 增益 / Q / 预增益），带频响预览、自动预增益、"应用"后自动回读校验；预设从耳机读取并可直接切换；支持把当前曲线存成**本地自定义预设**（可重命名 / 删除 / 一键写入耳机，不占耳机槽位），并提供**「撤销更改」**回到未应用前的曲线；段数由回包长度反推，布局不符时自动转只读，不写坏其他型号
- **弹窗时机**：等耳机就绪或连接后立即弹出、延迟 0 / 1 / 2 / 5 秒、锁屏不弹、横屏不弹（后两项默认关）
- **电量显示**：只取出一侧耳机时，留在舱内的一侧显示「未连接」而不是 0%（真正耗尽才显示 0%）
- **联网检查更新（可选）**：总开关默认关闭，不联网、不常驻；开启后可设通道／自动检查／频率，关闭时其余更新项带动画隐藏；检测到新版本会在设置页多出一行提示
- **调试模式（3.3.0 新增）**：设置 → 诊断里的开关。关闭时隐藏「服务探测（GATT）」「EQ 通道（SPP）」等排查入口；打开后额外出现「调试日志」，可直接查看应用内日志与相关 logcat（含 SPP 收发帧），方便定位问题
- **无 Root 模式**：未检测到 Root 时自动回落为**仅通过通知栏与 App 主界面控制降噪**（GAIA BLE 直连本就不需要 Root）；所有 Root 依赖项静默停用，不报错、不弹窗
- **M3 界面**：主页（英雄卡 + 状态面板 + 降噪三按钮）、设置页（外观 / 功能 / 自定义映射 / 后台 / 诊断，随系统深浅色 + Material You 动态取色）、关于页，全部使用 Material 3 组件
- **权限检测**（整页二级界面）：6 项实时检查，按**必要权限**（蓝牙 / 通知 / GAIA 直连）与**可选权限**（电池白名单 / Root / FastPairHook 模块）分组呈现，缺失一键跳转修复；结论只看必要项，可选项缺失不算「权限没配好」
- **日志抓取**（设备适配）：一键收集系统信息 / 应用与设置 / 蓝牙信息 / 运行环境 / logcat / 运行日志六类日志打包为 ZIP
- **后台监听默认开启且无需 Root**：开机及耳机连接时启动，无耳机 30 秒后停止服务和看门狗；连接期间仅保留非唤醒看门狗。电池优化白名单由用户授权，不再静默修改 `deviceidle` / `appops`。后台恢复仍受系统限制，详见 [后台监听](docs/BACKGROUND_MONITORING.md)。另有后台隐藏可选开关
- **使用引导**：首次启动自动展示，横滑分页、每页一个功能分区 —— 关于 / 权限申请 / 连接管理 / 系统集成 / 耳机控制 / 适配与诊断 / 欢迎使用；页内开关与设置页同源，改完立即生效。看完或跳过后不再自动弹出，设置页最底部可随时重看
- **显示层中英文切换**：语言偏好（跟随系统 / 中文 / English），主界面三 Tab、设置项、降噪面板、日志弹窗、检查权限页文案随语言切换；通过 exported ContentProvider 供 GMS 弹窗跨进程读取

## 软件截图

| 主页概览 | 设置 | 关于 | Fast Pair 弹窗 | 设备通知 | 设备详情 |
|---|---|---|---|---|---|
| ![主页](screenshots/home.png) | ![设置](screenshots/settings.png) | ![关于](screenshots/about.png) | ![Fast Pair](screenshots/fastpair.png) | ![设备通知](screenshots/notif.png) | ![设备详情](screenshots/detail.png) |

## 技术栈

| 项目 | 说明 |
|---|---|
| 语言 | **Kotlin** |
| 构建链 | Gradle 9.6.0（wrapper 固定）+ AGP 9.4.1 + Kotlin 2.4.10 |
| UI | Material 3，`Theme.Material3Expressive.DayNight.NoActionBar`（M3 Expressive）+ 动态取色，三页 Fragment 架构 |
| 最低系统 | **Android 12L**（API 32）；targetSdk 36 |
| 模块 | libxposed API 102（LSPosed ≥ 2.1.1，作用域 `com.google.android.gms;com.android.settings`） |
| 包名 | `com.fxxkmoondrop.secret` |

## 构建

```bash
./gradlew :app:assembleRelease -PfxxkKeypass=<签名密码>
```

- 产物：`app/build/outputs/apk/release/app-release.apk`
- Gradle `packaging.merges` 自动合并 `META-INF/xposed/*`（`java_init.list` / `module.prop` / `scope.list`），构建后自动签名
- 签名密钥自备，构建时通过 `-PfxxkKeypass=` 传入密码

## 安装

1. 安装 APK
2. 在 **LSPosed** 中启用并勾选作用域 `com.google.android.gms`（可选 `com.android.settings`）
3. 首次启动会展示**使用引导**，可在其中直接完成权限授权（设置页「检查权限」亦可一键跳转修复）；已跳过的话可在设置页最底部重新打开
4. **Root 可选**：没有 Root 也能用 —— 未检测到 Root 时自动进入无 Root 模式，照常读电量、切降噪（走 GAIA BLE 直连），仅官方面板注入、弹窗图标自定义等增强项停用。机制详见 [ARCHITECTURE.md](ARCHITECTURE.md) 的「无 Root 模式」

> ## 欢迎更多水月雨型号的实机反馈
>
> 上表「理论上支持」的型号为主控与协议侧的推断，尚未逐一实机逐项验证。欢迎拥有对应型号的用户**连接一次并把结果反馈到 [Issue](https://github.com/bqj6666/FxxkMoondrop/issues)**。

## 支持设备（水月雨全系列）

> 本项目面向**水月雨（Moondrop）全系列蓝牙耳机**。兼容性判定基于**蓝牙传输层与服务指纹**，不依赖型号名：
> - 耳机暴露高通 **GAIA 服务** via BLE GATT → 走 GAIA V3 协议
> - 耳机暴露高通 **GAIA 服务** via Classic BT RFCOMM/SPP → 走 GAIA V4 协议（如布丁 PUDDING）
> - 耳机暴露 Moondrop 私有 **`9ECA0000` 服务** → 走私有协议（音源切换 / EQ / MIC / SN）
>
> 因此**水月雨全系列蓝牙耳机均在支持之列**：只要主控为**高通 QCC** 或**中科蓝讯（Bluetrum）**，
> 连接后模块会自动完成协议指纹探测并接入，无需针对型号做配置。
> 未收录的型号也会在首次连接时自动探测，探测通过即永久放行。

| 状态 | 耳机型号 | 主控 / 协议 | 依据 |
|---|---|---|---|
| 支持 | 梦回2 / Golden Ages 2（GA2） | TWS-01 定制 SoC（GAIA） | 实机验证通过（ANC 设备码 1=关/2=降/3=抗风/4=透传 已入库） |
| 支持 | 梦回1979 / Golden Ages | 与梦回2同平台同款主控（GAIA） | 实机验证通过 |
| 支持 | 太空漫游2 / Space Travel 2 | BT8932F（9ECA） | 实机验证通过（ANC 设备码 1=关/2=降/3=抗风/4=透传；增益 设备码 0=高/1=中/2=低 已入库） |
| 支持 | 太空漫游2 ULTRA | 国产 SoC（型号未公开） | 实机验证通过 |
| 支持 | U.C.T.S（MD-OWS-014，开放式） | 高通 QCC（GAIA） | 实机验证通过（issue #9：识别成功、控制正常、左右耳电量正常、弹窗正常；**硬件本身无降噪**，故降噪能力不可用） |
| 支持 | 布丁 PUDDING（MD-TWS-056） | 国产 SoC（GAIA V4，RFCOMM/SPP） | 借助 [PuddingPods](https://github.com/lingbai-rong/PuddingPods) 项目协议文档完成适配，5 档 ANC + 三路电量 + 增益 + 指示灯 |
| 支持 | 猫咖 MOCA | 疑似蓝讯（蓝牙 5.4 / LC3 特征） | 真机日志 + 用户确认；扩展控制档案已入库（三档增益 + 指示灯） |
| 理论上支持 | 爱丽丝 ALICE | QCC5151（GAIA） | 主控已确认，协议侧可自动识别 |
| 理论上支持 | 火花 SPARKS | QCC3040（GAIA） | 主控已确认，协议侧可自动识别 |
| 理论上支持 | 旅行者 VOYAGER（颈挂） | QCC5144（GAIA） | 主控已确认，协议侧可自动识别 |
| 理论上支持 | 猫饼 NEKOCAKE | BT8922E（9ECA） | 主控已确认，协议侧可自动识别 |
| 理论上支持 | 音乐胶囊 PILL | BT8932F（9ECA） | 主控已确认，协议侧可自动识别 |
| 理论上支持 | 超声波 ULTRASONIC | BT8952F（9ECA） | 主控已确认，协议侧可自动识别 |
| 理论上支持 | 知更鸟 Robin | BT8952F（9ECA） | 主控已确认，协议侧可自动识别 |
| 理论上支持 | 太空漫游 / Space Travel（一代） | 疑似中科蓝讯（型号未确认） | 待实机逐项验证 |
| 理论上支持 | 方糖 BLOCK | 疑似蓝讯 BT8922 系 | 待实机逐项验证 |
| 理论上支持 | 羽翼 EDGE / EDGE2 | 国产 SoC（型号未公开） | 待实机逐项验证 |

- **支持**：开发者已实机验证。
- **理论上支持**：主控与协议侧可自动识别，属水月雨在售/在产型号，尚未逐一实机逐项验证。

> 若你的水月雨耳机连接后功能异常，欢迎把结果反馈到 [Issue](https://github.com/bqj6666/FxxkMoondrop/issues)（设置页「收集日志」可一键导出适配日志）。

---

## Google Fast Pair Service 弹窗适配

> **Fast Pair 弹窗依赖完整的 Google Play 服务（GMS）**，能否弹出与**手机系统的 GMS 完整程度**有关，与耳机型号无关。模块自身无需单独安装 GMS 组件。

| 系统 | Fast Pair 弹窗 | 说明 |
|---|---|---|
| 支持 | 类原生 / 原生系统（需完整 GMS） | 功能完全正常 |
| 需额外模块 | ColorOS（OPPO / realme / 一加） | 需搭配 [oplus-cn2global（Magisk 模块）](https://github.com/AndroPlus-org/magisk-module-oplus-cn2global) + [Luckytool（Xposed，解除 GMS 限制）](https://github.com/Xposed-Modules-Repo/com.luckyzyx.luckytool) 后 Fast Pair 弹窗才可用 |
| 待实测 | 其他系统 | 只要是支持完整 GMS 的系统，理论上均支持（尚未逐一实机验证）可尝试[unlock-cn-gms](https://github.com/fei-ke/unlock-cn-gms) |

### 启用作用域与 Hook 覆盖

模块的 LSPosed **启用作用域只需两项**：`com.android.settings` 与 `com.google.android.gms`。

| Hook 目标 | 所在作用域 | 状态 |
|---|---|---|
| 设置页入口 | `com.android.settings` | 启用 |
| 蓝牙设备详情面板 | `com.android.settings` | 启用 |
| Fast Pair 弹窗（卡片 \/ 连接态） | `com.google.android.gms` | 启用 |

除此之外，源码里还保留两条**不在作用域内、因此永远不会被注入执行**的链：

| 预留链 | 目标包 | 状态 |
|---|---|---|
| `hookMoondrop` | `com.moondroplab.moondrop.moondrop_app` | 未启用（**不是**作用域） |
| `hookBluetooth` | `com.android.bluetooth` | 未启用（**不是**作用域） |

- 这两个包**不是**本模块的 LSPosed 作用域，LSPosed 不会把模块注入这两个进程，其中的代码**不会执行**；
- 代码**完整保留、未被删除**，以备后续多设备适配时启用；
- 模块**不 hook 官方水月雨 App**（避免与其自身逻辑冲突）；
- 耳机连接的识别由应用自身进程完成（`HeadsetReceiver` 收到蓝牙状态变化后发 `BT_EVENT` 广播），**不依赖** `com.android.bluetooth` 注入。

> Fast Pair 弹窗的混淆类名（`dtes` \/ `dthi` \/ `dtok`）随上游重编译可能改名，已由 DexKit 特征定位自动兜底（详见版本历史 2.50）；仅当原类名加载失败时才启用，失败仍回退原类名，**不影响上述任何行为**。

---

## 目录结构

```
FxxkMoondrop-repo/
├── app/                  # Gradle 应用模块（sourceSets 指向 ../src）
│   └── src/main/         # res / AndroidManifest.xml / resources/META-INF/xposed
├── src/                  # 全部 Kotlin 源码（com.fxxkmoondrop.secret）
├── screenshots/          # README 用到的界面截图
├── gradle/               # Gradle wrapper（9.6.0）
├── build.gradle.kts      # AGP 9.4.1 + Kotlin 2.4.10（apply false）
├── settings.gradle.kts   # 模块声明与仓库
├── g9.sh                 # 本机构建封装（Gradle 9 的 /dev 临时目录绕行、aapt2 覆盖、缓存回收）
├── tools/                # 构建辅助脚本（release_notes.py：Release 说明；check_vectors.py：矢量图标几何自检；test_g9.py：g9.sh 单测）
├── docs/                 # 后台监听、M3 对齐审计、模块页说明
├── ADAPTATION.md         # 设备适配说明（协议知识 / 踩坑 / 实测数据）
├── ARCHITECTURE.md       # 系统架构文档（进程模型 / 数据流 / 弹窗布局 / 协议）
├── DEVELOPMENT.md        # 开发文档（构建环境 / 目录 / 版本规范 / 调试 / 发布清单）
├── CHANGELOG.md          # 更新日志（按版本号逐条记录）
```

## 开发文档

项目在仓库根目录维护了多份开发文档，建议按需阅读：

| 文档 | 内容 | 适用场景 |
|---|---|---|
| [ADAPTATION.md](ADAPTATION.md) | 设备适配说明：协议知识、踩坑经验、实测数据、BLE/9ECA 帧格式、ANC 设备码映射、连接策略 | 新增耳机适配、排查连接/协议问题时阅读 |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 系统架构：双进程模型、跨进程通信、核心模块、关键数据流、弹窗布局、协议架构与设计原则 | 理解项目整体设计、做较大改动前阅读 |
| [DEVELOPMENT.md](DEVELOPMENT.md) | 开发指南：构建环境与命令、签名与 EDF 作用域注入、目录结构、版本号规范、LSPosed 元信息、依赖清单、调试技巧、发布检查清单 | 本地编译、二次开发、提 MR 前检查 |
| [docs/BACKGROUND_MONITORING.md](docs/BACKGROUND_MONITORING.md) | 后台监听行为：启动与停止时机、非唤醒看门狗、权限与失败回退、设备验证清单 | 排查后台保活、耗电与恢复问题时阅读 |
| [CHANGELOG.md](CHANGELOG.md) | 更新日志：按版本号逐条记录（3.0 起为正式版号，此前为 `alpha.x.y`）的功能、修复与逆向进度 | 查看版本演进历史 |

> 版本号格式：**3.0 起为正式版** `主版本.次版本`；此前为 `alpha.x.y`（`x` 里程碑、`y` 迭代）。`versionCode` 单调递增。详见 [DEVELOPMENT.md 版本号规范](DEVELOPMENT.md#版本号规范)。

## 致谢

- [JingMatrix](https://github.com/JingMatrix) 及其维护的 [LSPosed](https://github.com/JingMatrix/LSPosed) / [Vector](https://github.com/JingMatrix/Vector) 框架：本项目的**界面与交互风格参考了 LSPosed Manager 的设计**，特此致谢；项目亦受益于 LSPosed 生态的工具链
- [LSPlant](https://github.com/JingMatrix/LSPlant) 与 Xposed / LSPosed 社区
- [lingbai-rong/PuddingPods](https://github.com/lingbai-rong/PuddingPods)：通过该项目的协议逆向文档，FxxkMoondrop 完成了对水月雨布丁 PUDDING（MD-TWS-056）的适配——包括 GAIA v4 over RFCOMM/SPP 连接方式、5 档 ANC 设备码映射、三路电量（含充电盒）读取、增益与指示灯控制协议
- 各AI 协助进行开发

## 版本历史

- **3.3.1**：**安全与稳定性优先** —— hook 与 App 之间的 IPC / `PrefsProvider` / Slice 调用改按**已安装宿主 UID 鉴权**（不再只看包名）；GATT 描述符写、特征读与 GAIA / SPP 写入改为**串行队列 + 回调驱动归属与超时**，修复并发写导致的错乱；均衡器新增**本地自定义预设**（保存 / 重命名 / 删除 / 一键应用）与**撤销更改**；预设菜单、删除确认、命名弹窗统一为 M3 弹窗；修复「更新日志读不到」（缓存里存过只有版本名的残片）与半屏档位按钮第二次选中变圆的问题。
- **3.3.0**：**大版本** —— 应用更名为 **MoonEar**（包名不变），最低系统要求提升到 **Android 12L**；均衡器从只读视图重写为**可读可写的 5 段参数均衡**（频点 / 增益 / Q / 预增益，频响预览、自动预增益、写入后回读校验）；新增**调试模式**（按需显示服务探测、EQ 通道与调试日志）。
- **3.2.20**：**连接链路收敛 + 界面 M3 对齐**。修掉两处会**影响其他品牌耳机**的缺陷：Google 原生配对卡片被误认领（在认领窗口内触发原生配对时，图标与电量被覆盖、「连接」按钮被短路），以及对未收录型号的协议探测无休止重试（反复的 GATT / RFCOMM 连接会拽断其他耳机的头部追踪链路）—— 现在每个设备每会话最多探测 2 次、已证伪设备不再重连。修 issue #12 的**知更鸟 Robin**：空的服务发现结果曾被判「不支持协议」并永久拉黑，现改为先延迟重发服务发现自救；同时把它收录进型号档案（降噪=1、透传=2），并修好「音频管理路径不读型号档案」导致的多余死按钮。界面侧：卡片圆角统一 12dp、每组一张卡 + 组内分隔线、补回描边、底色与卡片拉开层级；文案去除 emoji；小米集成与 Miuix 界面停用（代码完整保留）。
- **3.2.12**：新增**均衡器**（预设可切换、参量均衡只读）、**快捷设置磁贴**（降噪一键循环）、**弹窗时机**（等就绪 / 延迟 / 锁屏不弹 / 横屏不弹）；设置页按功能重新归类，全应用文案统一为系统设置风格；更新日志改为按本机版本定位。
- **3.2.11**：新增**联网检查更新**（默认关闭；关闭时不建立任何网络连接）+ 更新通道（正式 / 预发布）；应用内更新日志改为只从 GitHub 读取；按 Material 3 规范修掉弹窗按钮错位、弹窗标题居中、下拉菜单过窄等界面缺陷；预发布改为手动触发。
- **3.2.10**：把**更新日志内置进应用**（「关于」页 → 项目 → 更新日志，中英双语，含本版变更与旧版本缺陷警示，短内容贴合、长内容滚动）；同步把「3.2.8 及更早版本存在恶性缺陷」的警示**置顶**到更新日志与发布页，并回填了已发布的 3.2.9 发布页（主仓与镜像仓）。本版不含蓝牙 / GAIA 逻辑改动，3.2.9 的连接修复结论全部继续有效。
- **3.2.9**：**修复严重缺陷——偶发把耳机连到死机 / 自动关机 / 断开**。根因是连接管理存在三处重入竞态：`retryConnect()` 覆盖 `gatt` 却不关闭旧连接（旧连接仍挂在协议栈上继续收通知、与新连接共用同一回调，实测**2 条链路并存 11 分钟**、每条通知被处理两遍）；延迟重连任务无去重无取消（被连续调用 N 次就在 15 秒后并发拆建 N 次）；5 秒轮询在链路**正在建立**时也会再拆建一次，且同副耳机以两个地址各占一条目时会在一轮里发起两次连接。蓝牙栈实测曾累积 **8 条 ATT 通道**同时挂在耳机上、**1 秒内 5 次**链路重建 —— 耳机固件因此崩溃。现增加在途守卫、单实例重连任务、`isConnecting()` 判据与单轮询单连接限制；实测并存连接 **2→1**、重建 **5→1**、通知处理 **2 次→1 次**，耳机全程稳定未死机。**新增「连接弹窗」总开关**（设置 → 功能 → 官方集成，默认开；关掉后不弹 Fast Pair 卡片，通知栏与主界面不受影响）。另清理死代码（未再引用的 `xposed-api-stub.jar`、manifest 的 `package` 属性、零引用的 `.PopupActivity` 声明）、`targetSdkVersion` 对齐 36，并修正多处文档（构建链版本、组件表、测试用例数 20→66、支持设备口径改为**水月雨全系列**、作用域澄清）。
- **3.2.8**：**界面全面对齐 Material 3 规范** —— 切到 M3 Expressive 主题（按钮形变、对话框、动效曲线，底部导航 81→65dp）；32 个图标由 Material Icons（24 网格）统一到 Material Symbols（960 网格），终止项目内两代图标混用；自绘控件换成官方组件（三处对话框 → MaterialAlertDialogBuilder，刷新条与圆形加载 → 官方指示器，检查中接入官方 LoadingIndicator）；触控 40→48dp、圆角 20→24dp、21 处字号归位到 M3 typescale、7 处动画归位到 motion token。**修复 3 个真 bug**：两处动态取色写进了 Android 调色板并不存在的 tone（`system_neutral1_90` / `_80`），`getIdentifier` 返回 0 后永远走 fallback，浅色主题下那两格**从未跟随壁纸**；通知按钮的 `onContainer` fallback 误抄了 container 的值，深色下文字与底色同色不可读；选中态前景与描边改用 `onPrimary` 角色（硬编码白色在深色主题的浅色 primary 上对比度严重不足）。**构建链**：AGP 8.6.1、compileSdk 35、material 1.14.0、Kotlin 2.3.21。
- **3.2.7**：主界面降噪区块改为**按设备能力显隐** —— 硬件本身没有降噪的型号（如 U.C.T.S / MD-OWS-014）不再挂着一排点了没反应的降噪按钮；未连接或能力未探明时仍是"显示但置灰"，不闪、不误判。弹窗与通知栏原本就按能力处理，这次把主界面补齐到同一规则。
- **3.2.6**：修掉「首选候选是失效 LE 地址时原地打转」—— 断开码为 0（正常断开）时此前不推进候选，于是耳机换过 LE 地址后（蓝牙重启、重新配对）会一直重连同一个失效地址、永远连不上。现在「本次会话还没连上过」时也会推进候选，可自愈。
- **3.2.5**：**连接提速** —— 耳机连接广播到达时立刻开始连 GAIA，不再干等 5 秒轮询周期（系统广播本来就免费送到进程里，此前只拿它弹窗、不拿它触发连接；GMS 那条唤醒链需要 root，断了就只能白等）。实测 GAIA 就绪约 2.3 秒，连接稳定。
- **3.2.4**：Hearable Controls 链路（含音量面板）对其他耳机「功能零介入 + 日志零输出」——核查确认转发与注入全部以目标地址为门禁，并把两处未过滤的观测日志也收敛到目标设备，顺带修掉「日志会打印其他设备 MAC」的隐私问题。
- **3.2.3**：文档修正 —— 写清「音量面板 / 提示音和振动面板」由本模块经 GMS 的 Hearable Controls 启用并接管点击（与官方 ANC 面板同一条链路，同样只对目标设备生效）。
- **3.2.2**：弹窗「设置」键改为按当前卡片对应的耳机跳转（一台手机配过多副水月雨时，此前会跳到第一副的详情页）。文档新增「非目标设备零介入」门禁总表，逐条列出全部 Hook 与注入点的归属判据。
- **3.2.1**：**弹窗不再误伤其他 Fast Pair 耳机**。Google 给 Pixel Buds / Sony / Nothing 这类真正支持 Fast Pair 的耳机弹的原生卡片，用的是与模块自绘弹窗**同一个** `HalfSheetActivity`，此前只认类名就动手，会在别人的卡片上覆盖图标与电量、塞进降噪按钮，甚至**吞掉人家的「连接」按钮**。现在加了弹窗归属判定（自绘弹窗先登记启动时刻再认领实例，非本模块的卡片一律不介入），并按卡片设备名二次校验。**多设备修复**：GAIA 链路空闲但仍残留上一次的设备地址时，改为连接本次检测到的耳机（此前永远重连旧地址，换耳机时新的连不上）；断开某一副时只断我们正连的那一副（此前一副断开会把另一副一起掐掉）；同时连多副时的处理顺序改为确定序。
- **3.2.0**：**空间音频与头部跟踪改用系统蓝牙详情页里官方自带的那两行开关**（原自绘控件删除）—— 官方 controller 在本机恒判不可用并自行移除那两行，模块放开判定后交还官方渲染，勾选态与点击接到耳机端；仅对本模块支持的耳机接管，他牌耳机原样交还官方（按设备地址判定，不再误伤系统原生支持空间音频的耳机）。修复**打开空间音频后追踪档位停在「关闭」**：确立「空间音频开着时不会是关闭追踪」的不变量，读到 0 档自动补为 30°，用户手动关过则不再补。**降噪按钮顺序在主界面 / 通知栏 / Google 弹窗三处统一**为「降噪 / 关闭 / 通透 / 自适应 / 直播 / 抗风」。新增**使用引导**（7 页横滑，首启自动展示、设置页最底部可重看）。权限检测与引导权限页按**必要 / 可选**分组，结论只看必要项。
- **3.1.0**：蓝牙设备详情页大改 —— 把官方自己的行放出来（HD 音频 / 通话 / 媒体音频等），我们的面板与官方降噪切片各归其位；面板跟着连接状态显隐（未连接整块收起，未就绪时用官方加载行原位占位）。修复「相关工具」下方一大片空白与面板重复渲染（详情页行视图被适配器回收导致残留，改为重排后重新布局而非 `notifyDataSetChanged`）；把我们的行统一摘到屏幕根下并按其 order 定序，位置不再漂移；抗风改为与官方同款开关（仅在降噪 / 抗风档出现）。
- **3.0.5**：**保活改为「无需 Root、默认常开」**，移除设置里的「Root 强力保活」开关（无 root 走开机自启 + 看门狗 + 电池优化白名单，有 root 静默追加增强）；修复「没 root 就被整片禁用」—— 依赖 LSPosed 模块的功能不再看 root；「模块激活」与「有 root」不再混为一谈；root 探测失败不再永久缓存（未授权时 root 会整体隐藏，只能重试、不能当结论），权限检查新增「重新检测 Root」入口；修复弹窗自定义图标「选了没反应」。
- **3.0.4**：Root 检测不再只认 `su`（认 kp / APatch / FolkPatch 系），Root 命令执行去掉硬编码 `su`。
- **3.0.3**：能力响应改按「特征对列表」解析，ANC 路径不再被误判为未知；修正布丁 ANC_V2 档位映射；自适应档位在所有界面统一可用；Hook 返回值类型安全化（防宿主进程崩溃）；界面版本号去掉 "Alpha" 字样。
- **3.0.2**：修复 RFCOMM 发送缺少 GAIA 传输帧封装。
- **3.0.1**：协议指纹证伪之前不拉黑设备。
- **3.0**：新增无 Root 模式 —— 未检测到 Root 时自动回落为仅通过通知栏与 App 主界面控制降噪（GAIA 直连本就不需要 Root），所有 Root 依赖项静默停用且不报错、不弹窗；设备常驻通知合并为一条（电量 + 降噪档位按钮，大图标 + M3 动态取色，按设备能力动态生成档位）；修复官方降噪面板点击无反应（点击走管理器发送出口，原 hook 的两条路径都到不了，且发包被「等上一次 SET 响应」永久挡住）；设置页新增官方集成 / 通知四类功能开关，并按功能域重组为外观 / 功能 / 自定义映射 / 后台 / 诊断；**权限收紧**：移除从未使用的 `SYSTEM_ALERT_WINDOW`（本模块不创建悬浮窗）与 `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_CONNECTED_DEVICE`（该服务从不调用 `startForeground()`，实为普通后台服务），清单只剩真正在用的权限。
- **alpha2.54**：修复反复开关「动态取色 / AMOLED 纯黑」导致崩溃。根因是主题开关在延迟回调里直接 `requireActivity().recreate()`，既无取消机制（连点会排队多个重建），闭包又持有已 detach 的 Fragment 实例，后一个回调必抛 `Fragment not attached to an activity`。现改为统一入口 `scheduleRebuild()`：先取消再投递、连续请求合并为一次重建，并在执行前三重检查 `isAdded / activity / isFinishing`；`onDestroyView` 一并清理挂起回调。实测 12 次连续点击（296ms 内）只重建 1 次、无异常。
- **alpha2.53**：修复断开连接后英雄卡徽章仍停留在旧编解码器（如 LDAC）。根因是编解码器缓存断开时未清空，且徽章刷新未挂到连接状态广播上。**alpha2.52 因该缺陷已撤回，请使用本版**。
- **alpha2.52**：界面按 Material 3 规范统一重构 —— 大标题随滚动收缩（M3 LargeTopAppBar）、切页 fadeIn + scaleIn 动效、英雄卡改强调色、主题与语言改为「行 + 当前值 + 下拉菜单」（菜单出现在手指落点、选中项强调色 + ✓）。修复蓝牙设备详情注入面板退化为单行条目（hook 进程误用宿主 Context 解析模块资源，双方包 ID 同为 `0x7f`，撞上宿主资源抛异常被吞）；空间音频开关改用设置 App 原版控件（`new MaterialSwitch` 在 Settings 进程必崩）。ANC 四态与弹窗降噪按钮改 Material Symbols 矢量；应用图标重构为自适应图标（background / foreground / monochrome）。英雄卡徽章改显示当前编解码器（LDAC / AAC / SBC 等，经 Root 读取 dumpsys，不维护名称表，读不到退回链路类型）。自定义映射改下拉选择、追踪标签改失焦保存。全仓单测 26 例全绿。
- **alpha2.51**：修复 ANC 按钮映射「透传 ↔ 抗风」互换（issue #1）——根因是设置页编辑任一档位时只写被编辑的那一格，其余格在读取时回退到**名义默认映射**而非该型号**档案映射**；设备码 3/4 在 GA2、太空漫游2 上分别对应「抗风」与「透传」，名义顺序恰好与档案相反，于是动过任意一格即两按钮静默互换。现将回退基准改为型号档案，并新增一次性 `healStaleCustomAncMap()` 自愈存量脏配置（档案与名义顺序一致的型号恒不命中，绝不误清用户设置）；设置页改为**四档全量落库**从源头杜绝，提示文案补当前型号档案名。新增 `AncProfileLibTest` 回归用例，全仓单测 26 例全绿。未触碰连接链、协议识别与 GET/SET 语义。
- **2.50**：引入 DexKit 特征定位——GMS Fast Pair 混淆类名（`dtes`/`dthi`/`dtok`）随上游重编译可能改名，硬编码迟早失效；现新增 `DexKitLocator`，用 dex 内稳定特征串反查，仅当原硬编码类名加载失败时才启用（快路径与改造前逐字等价、零开销），定位失败仍回退硬编码名，**只增强不替代**；`dtok` 无特征串，由 `dtes` 字段 `c` 的类型反推。同时 `abiFilters` 收敛 ABI，APK 减约 0.8MB。实机以假类名强制触发兜底路径验证成功，无任何 hook / 协议 / 设备库行为改动。
- **alpha2.41.10**：监听开关合并——主界面「开始/停止后台监听」按钮移除，统一由设置「后台监听」总开关控制（开启即启动监听并双写 `enable`/`auto_service`，启动应用自动恢复、开机自启、后台防杀随之生效；关闭即停止服务并取消保活）；主界面保留英雄卡运行状态展示。
- **alpha2.41.9**：issue #3 三连修——①后台隐藏误退出（`MainActivity.onStop` 无条件 `finishAndRemoveTask` 改为仅 `onUserLeaveHint` 用户主动离开时隐藏，并用全局可见界面计数 + 延迟复核保护应用内跳转与授权流程）；②GAIA 地址缓存污染（FastPairHook 推送地址按 `DeviceMatcher` 设备名过滤；三处「未验证即落盘」改为只驻内存，仅服务确认后持久化；无 GAIA/9ECA 服务时清坏缓存 + 移出候选自愈）；③后台弹窗随之恢复，设置页「后台隐藏」文案同步澄清。
- **alpha2.41.8**：图标避开电量改为布局完成后轮询定位——等电量 subhead 布局完成再计算 top 偏移，避免偏移取 0 仍被遮挡，并加定位日志。
- **alpha2.41.7**：设备卡图标 top 动态避开电量 subhead，防止图标遮挡电量百分比。
- **alpha2.41.6**：首次关闭弹窗后 GAIA 就绪不再二次弹窗——弹窗关闭时 PopupGate.markUserClosed() 登记设备（本连接断开前不再自动重弹），HalfSheet 关闭广播带设备名并刷新弹窗防重时间戳；断开自动清除登记，不影响下次连接与其他型号回归。
- **alpha2.41.5**：Space Travel 2 映射写库 + 弹窗防重。设备库：Space Travel 2 加入 PROFILES（ANC 映射 `[1,2,4,3]`，与 GOLDEN AGES 2 一致），DcProfile 增益 `gainMap` 修正为 `[2,1,0]`（实测 0x00=高/0x01=中/0x02=低 反向）。弹窗防重：postShow 统一防重（弹窗还开着或距上次显示<12s 不弹新窗），弹窗关闭时 cancelPending() 取消排队——连上只弹一次，等 GAIA 就绪后同一弹窗刷新为可控制，或关闭后改在 App 操作。
- **alpha2.41.4**：RFCOMM 帧切分重构 + 能力探测响应驱动降级——新增 GaiaRfcommFramer 流式状态机，SPP 流按官方 TransportProtocol 精确切帧（FF 帧按 Len 切、裸 PDU 按帧边界切、半截帧跨 burst 保留），修复设备响应双发时粘包错切/乱码；CapabilityProbe 新增 onFeatureResponseSeen/onBasicAlive，不回能力位图的设备靠真实回包驱动能力标记，BASIC cmd0（GET_GAIA_VERSION）一并处理；startProbes 8 秒节流防 RFCOMM 重连风暴探测循环叠加，TX 裸 PDU 路径零改动。
- **alpha2.41.3**：运行时权限申请补 BLUETOOTH_SCAN——申请数组扩为 CONNECT+SCAN（与官方 App 一致），PermissionChecker 同时检测两者；修复 Space Travel 2 等 9ECA BLE 控制设备因缺 SCAN 权限抛 SecurityException、BLE 通道挂掉被迫回退 RFCOMM、GAIA 能力不完整导致降噪/增益无法调节的问题。

- **alpha2.41.2**：连接稳定性增强——MOCA 等 dual-mode 设备 RFCOMM/SPP 兜底。GaiaBleClient 单候选分支做 LE → TRANSPORT_AUTO → RFCOMM 三级升级兜底（默认，所有设备）；LE 与 TRANSPORT_AUTO 均失败（status=147）时主动尝试 RFCOMM/SPP，解决 MOCA（猫咖）等 LEE GATT 被 BR/EDR 挤掉无法建立 GAIA 控制通道的问题；新增 rfcommFallbackTried 标志防止 RFCOMM 失败刷屏；connect() 里 useRfcomm 已连时直接复用，避免 detect 轮询断开 RFCOMM。
- **alpha2.41.1**：修复日志导出 EACCES（Permission denied）——部分 ColorOS 系统上 getExternalFilesDir 返回的 /Android/data/.../files/Download/logs/ 路径在写 ZIP 时被存储策略拦截，日志抓取报「保存失败」；LogCollector 打包目录改为应用内部 filesDir（绝对可写），导出链调整为 Root 复制公共根 → MediaStore 写入系统公共下载（Android 10+ 免存储权限）→ 兜底内部目录，确保日志 ZIP 任何 ROM / 有无 Root 都能保存并分享
- **alpha2.41.0**：蓝讯系连接稳定性修复 + 太空漫游2（Space Travel 2，BT8932F）适配——GaiaBleClient 新增 lastConnectedAddr + transportAutoTried，dual-mode TWS 服务发现阶段被 LE 挤掉（status=147）时 transportFor 回退 TRANSPORT_AUTO，单候选断连记录地址延迟重连；AncProfileLib 新增 SPACE TRAVEL 2 DC 档案（无空间音频、三档增益、恒等映射）
- **alpha2.40.1**：Fast Pair 弹窗「设置」按钮改为跳转系统蓝牙设备详情页（不再跳转软件主界面）；新增 resolveMoondropAddress() 从已配对设备动态匹配 Moondrop 耳机地址（不硬编码 MAC），用 :settings:show_fragment + device_address 打开系统蓝牙设备详情页；匹配不到时兜底回退原 MainActivity
- **alpha2.40.0**：控制面板搬进蓝牙设备详情页——在Settings蓝牙设备详情注入降噪控制 + 功能控制面板；未连接时空间音频开关三重禁用（isEnabled+isClickable+isFocusable）；降噪控制标题 topMargin=dp(16) 不再贴卡片顶边；纯注入UI组件（ControlPanel/DeviceDetailsPanel/CtrlBus），不打BLE/Gaia单例、不动主界面链路
- **alpha2.38.9**：借助 [PuddingPods](https://github.com/lingbai-rong/PuddingPods) 协议文档完成布丁 PUDDING（MD-TWS-056）适配——GAIA v4 over RFCOMM/SPP 连接、5 档 ANC（关闭/自适应/通透/抗风/基础降噪）、三路电量含充电盒、增益与指示灯控制；并修复 SettingsFragment 重复 `setContentView` 导致的弹窗自定义图标闪退
- alpha2.38.7：弹窗电量文字恢复写进 GMS 原生 `subhead`（耳机名下方、图标上方），移除自绘 overlay + 硬编码坐标；仅 subhead 缺失时兜底自绘，位置从 `PopupProfile` 屏幕布局库读取
- alpha2.38.5：修复弹窗电量显示丢失 + ANC 按钮无响应（模式条动态定位追踪 central_btn）
- alpha2.38.4：弹窗图标+模式面板整体上抬 140px，给设置按钮腾出空间
- alpha2.38.3：设置按钮完全克隆确定按钮 + 上方对齐
- alpha2.38.2：新增 `PopupProfile` 数据类 + `PROFILE_61`/`PROFILE_63` 两档配置，按屏幕分辨率自动选档
- alpha2.38：移除 PopupOverlay + 全部硬编码 UI 值修复
- alpha2.37：弹窗设置按钮对齐 + DC 自定义设置
- **alpha2.31**：Xposed 模块迁移至 **libxposed API 102**（适配 LSPosed ≥ 2.1.1）——`XposedEntry` 继承 `XposedModule`，全部 hook 改用 `module.hook().intercept{}`，`HookHelper` 纯反射替代 `XposedHelpers`，资源声明迁移至 `META-INF/xposed/{java_init.list,module.prop,scope.list}`，Maven 依赖替代本地 stub jar
- alpha2.26.10：GET/SET 双向映射分离——GA2 固件读回 0-based 直传（0=关/1=降/2=透/3=抗），与 SET 的 1-based 枚举（1/2/4/3）独立档案映射；修复读回 0 时按钮状态卡死
- **alpha2.26.9**：ANC 型号档案库 `AncProfileLib`——GA2 实测 1=关/2=降噪/3=抗风/4=透传，按设备名自动套用；未实测型号回退默认映射；自定义映射优先生效（仅 GAIA 路径，9ECA 蓝讯系不混用）
- **alpha2.26.8**：连接修复——仅扫描确认的 LE 地址才持久化，连接成功先刷新 GATT 缓存（对齐官方 refreshDeviceCache）
- **alpha2.26.7**：回退 UNKNOWN→AudioCuration 违规链——「未知/未就绪」不再误发跨路径命令
- **alpha2.26.2**：ANC 按钮映射可配置化——设置页自定义设备码（0-5），默认 AC 1-based [1,2,3,4]
- **alpha2.26**：降噪控制重构后按钮错乱修复——`fetchAncMode` 真正改用 `cmd=3(GET_MODE)`，官方面板/主界面补齐第 4 模式「抗风」
- **alpha2.25**：能力探测回退 cmd=41→3——`fetchAncMode` 的 AudioCuration 路径改读 `cmd=3(GET_MODE)`（GA2 对 cmd=41 回包不稳），已装机验证
- **alpha2.24**：官方 App 逆向证据落地——GA2 走 ANC_V2(0x20)，按回包 feature 判定 ANC 路径不硬编码型号
- **alpha2.23**：降噪刷新「跳回关闭」修复——ANC 路径恒等映射 + ancPath 显式化 + 降噪读取改用 cmd=41(GET_CURRENT_ANC_SWITCH_CONF)
- **alpha2.22**：取消乐观更新 + 官方高通协议(AudioCuration)落地——能力位图截断检测、能力探测终态、主动只读探测、ANC 三态广播、cachedLe 绑设备名防串扰
- **alpha2.21**：连接锁到已学习 LE 地址，GA2 开盖 1.8s 秒连不再 12s 超时轮换
- **alpha2.20**：已学习 LE 地址优先于 bonded 主地址，避免拿 PUBLIC 地址走 LE 后台等广播
- **alpha2.19**：修复降噪控制“时好时坏”——能力探测标志永不重置导致 `ancPath` 卡死在 -1，现改为断连与每次新 GATT 会话均重置并超时自愈重发
- **alpha2.18**：修复"耳机已断开仍显示已连接"的假连接问题（陈旧缓存作废 / 双地址自我反馈防护）
- **alpha2.17**：修复 GA2（DUAL）连接不上——按名称扫描真实 LE 地址，实现自愈闭环
- **alpha2.16**：接入 9ECA0000 完整协议客户端（音源切换 / EQ / MIC / SN），全链路运行日志
- **alpha2.15**：跨型号适配 + 官方 App 逆向证据补充
- **alpha2.14**：开源发布（GitHub）基础版
- **alpha2.13**：Kotlin 迁移 28/28 完成（纯 Kotlin 源码）；修复设置 / 关于页标题与状态栏重叠；修复切换 AMOLED 触发 recreate 后页面丢失；Gradle + AGP 工程化完成；clean 全量构建验证通过
- **alpha2.12**：M3 三页 Fragment 架构（主页 / 设置 / 关于）
- **alpha2.0 及以前**：单体 Activity + 旧打包链（历史版本不在本仓库）

<a id="support"></a>

## 赞赏 / Support

如果这个项目帮到了你，欢迎扫码打赏 —— 你的支持是我更新的最大动力。

<p align="center">
  <img src="screenshots/reward.png" alt="赞赏码" width="280">
</p>

## 免责声明

本项目仅供学习与研究 Android 逆向与蓝牙协议使用，请勿用于任何商业用途或侵犯他人权益的行为。使用本项目造成的一切后果由使用者自行承担。
