# 把水月雨耳机做成 ROM 原生支持：集成参考

> 面向 ROM 构建者 / 系统 App 开发者。目标是把「设备详情页 → 电量三路 → 噪声控制 → 音效预设 → 设备功能开关」做成系统级原生体验（参考 ColorOS / HyperOS 的原生耳机页），而不是装一个第三方 App。
>
> 本文只讲**怎么落地**，协议实现细节见 [`ADAPTATION.md`](ADAPTATION.md)，连接策略见 [`ARCHITECTURE.md`](ARCHITECTURE.md)。
> 涉及的具体命令以实测为准，未验证的项会显式标注。

---

## 0. 先明确一件事：原生页面的数据从哪来

参考截图里那块页面由四类数据拼成，来源完全不同，混在一起会做不出来：

| 页面区块 | 数据来源 | 能否纯 AOSP 接口拿到 |
|---|---|---|
| 设备名、使用中状态、连接/断开 | `BluetoothDevice` + `BluetoothA2dp`/`BluetoothHeadset` | ✅ 可以 |
| 左/右/充电盒三路电量与圆环 | **厂商私有协议**（GAIA BLE / SPP） | ❌ 不行，AOSP 只给单一 `getBatteryLevel()` |
| 噪声控制四档（关/通透/降噪/自适应） | 厂商私有协议 + 型号能力表 | ❌ 不行 |
| 均衡器预设（Thundering bass 等） | 厂商私有协议（SPP `0A` 系列） | ❌ 不行 |
| 设备功能开关（佩戴检测/低延迟/双设备/LHDC/通话/媒体） | 协议命令 + 系统 HFP/A2DP 状态 + codec 配置 | ⚠️ 部分（codec/HFP 走系统，功能开关走协议） |

**结论**：必须是「系统 App 持有私有协议客户端 + Settings 提供入口」，不能指望 framework 自己长出这些能力。

---

## 1. 三条集成路线

### 路线 A：特权系统 App + CompanionDeviceManager（推荐，改动最小）

```
system/priv-app/MoonEar/            预装为特权系统应用
   └─ 既有的 GAIA / SPP 客户端（本仓库实现直接可用）
   └─ 声明 CompanionDeviceManager 关联
Settings（不改代码）自动出现「配对的伴侣应用」入口 → 点进去就是我们的功能页
```

- **优点**：不动 Settings 源码、不动 framework，OTA 升级只换 APK；`BLUETOOTH_PRIVILEGED` 让切换 codec（LDAC/LHDC）这类系统能力变得可行（第三方应用拿不到该权限）
- **代价**：入口是 Companion 行，不是截图里那种「原生设备详情页内嵌」
- 适配点：`companionDeviceManager.associate()` + `ObservingDevicePresenceRequest`

### 路线 B：Settings 端注入（最贴近截图效果）

在 Settings 的 `BluetoothDeviceDetailsFragment` 里，设备信息卡片之后插入一个自定义 preference 组：

```
packages/apps/Settings/.../bluetooth/details/BluetoothDetailsProfilesController.java
  └─ 追加 MoonEarController（读取系统 App 暴露的 ContentProvider）
```

- 系统 App 暴露 `ContentProvider`（`android:protectionLevel="signature|privileged"`），Settings 只做渲染
- 数据走 `Cursor` / `Bundle`，**不要**在 Settings 里直接实现 GAIA（Settings 进程不适合持有长连接）
- **优点**：观感与截图一致（圆环电量、档位胶囊、开关列表都在原页面内）
- **代价**：需要维护 Settings 补丁（每代 Android 都有改动）

### 路线 C：framework 内建蓝牙 profile（最"原生"，成本最高）

新增 `BluetoothMoondropService`，像 `BluetoothA2dp` 那样在 `system_server` 里跑，App 侧通过 `MoondropManager` 访问。

- **优点**：多 App 共享连接、系统级生命周期管理
- **代价**：需要改 AIDL、权限、SELinux、`BluetoothService` 注册，且协议是**逆向来的非官方实现**，放进 system_server 风险不对等
- **建议**：除非你做的是整机厂商 ROM 且愿意长期维护，否则不要走这条

---

## 2. 系统 App 需要的能力与权限

```xml
<!-- AndroidManifest.xml -->
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.BLUETOOTH_SCAN" />
<uses-permission android:name="android.permission.BLUETOOTH_PRIVILEGED" />  <!-- 特权 -->
```

`privapp-permissions` 白名单（否则预装即崩）：

```xml
<!-- system/etc/permissions/privapp-permissions-moonear.xml -->
<permissions>
  <privapp-permissions package="com.fxxkmoondrop.secret">
    <permission name="android.permission.BLUETOOTH_PRIVILEGED" />
  </privapp-permissions>
</permissions>
```

`device.mk`：

```makefile
PRODUCT_PACKAGES += MoonEar
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/prebuilt/privapp-permissions-moonear.xml:$(TARGET_COPY_OUT_SYSTEM)/etc/permissions/privapp-permissions-moonear.xml
```

> 有了 `BLUETOOTH_PRIVILEGED` 才能做两件原生页面必需的事：
> 1. 读取/切换 A2DP 编解码器（LDAC / LHDC）
> 2. 在白名单内主动建立 BLE 连接而不触发「后台应用被限制」

---

## 3. 协议层：本仓库里可直接复用的部分

| 模块 | 文件 | 复用方式 |
|---|---|---|
| 三协议路由（GAIA V3 / V4 / 9ECA） | `GaiaBleClient.kt`、`GaiaRfcommTransport.kt` | 直接搬，或者包一层系统 Service |
| 命令构造与解析 | `GaiaCommands.kt`、`GaiaPacketHandler.kt` | 直接搬 |
| 型号能力表（ANC 档位、增益、指示灯、追踪标签） | `AncProfileLib.kt` | 直接搬；新增机型只加档案 |
| 连接状态机（含 SPP 回退、硬超时、退避） | `HeadsetDetectService.kt` + `GaiaBleClient` | 按 [`ARCHITECTURE.md`](ARCHITECTURE.md) 的连接一节实现 |
| EQ（SPP `0A` 系列） | `MoondropSpp.kt` | 直接搬 |

**关键协议事实（已实测，可直接用）**

```
传输      BLE GATT（GA2 / 太空漫游2）或 经典蓝牙 SPP（布丁等）
帧格式    [vendor 0x001D][feature<<9 | type<<7 | cmd][payload]
运载特征  ATT handle 0x0013（写）
电量      feature 13 (0x0D), cmd 1，payload [1,2] = 左右耳；回包 (id, level) 成对
噪声控制  feature 32 (ANC_V2) / 8 (AudioCuration) / 2 (ANC V1)，按能力位图选路径
增益      feature 15（默认）/ 0x1E（布丁），cmd 1 读 / 2 写
指示灯    feature 19（默认）/ 0x26（布丁），cmd 1 读 / 2 写
EQ        SPP：0A 01 预设表 / 0A 02 当前索引 / 0A 03 切档 / 0A 05 读曲线 / 0A 06 写曲线
```

> ⚠️ 能力探测注意：部分机型（如 Golden Ages 2）**不回应** `00 1D 00 04`（支持列表查询）。
> 能力表必须以**本地型号档案**为主、设备自证为辅，否则新机型会全空白。

---

## 4. 页面各区块的实现映射

### 4.1 三路电量圆环

```
数据：GAIA BATTERY 回包 → id 1=左 2=右 3=盒
渲染：三个 ProgressRing（本仓库 OverviewFragment 里有现成的自绘实现）
规则：某一路为 0 且另一路 >0 → 显示「未连接」而不是 0%
      机型不提供盒电量（如 GA2）→ 该圆环隐藏，不要显示 0%
```

系统侧兜底：`BluetoothDevice.getBatteryLevel()` 只能给「整体电量」，可作为无 GAIA 连接时的降级显示。

### 4.2 噪声控制胶囊

```
档位集合 = 型号档案 supportedUiModes()（不是固定四档）
GA2        : 关 / 降噪 / 通透 / 抗风噪
布丁       : 关 / 降噪 / 通透 / 抗风噪 / 自适应（映射非恒等）
太空漫游2   : AudioCuration 三态
未收录型号   : 基础四档
```

**必须做能力收敛**：只渲染设备真正支持的档位，否则会出现点了没反应的死按钮（我们早期在知更鸟上踩过）。

### 4.3 音效：均衡器预设

```
预设列表 ← SPP 0A 01（预设表）+ 0A 02（当前索引）
应用预设 ← 0A 03 <index>
自定义曲线 ← 0A 06 写入；写入前必须先 0A 03 切到「自定义」档，否则固件忽略
```

### 4.4 设备功能开关

| 开关 | 数据来源 | 状态 |
|---|---|---|
| 佩戴检测 | 型号 feature `9` / `17`（语义未完全确认） | ⚠️ **未验证**，需要抓官方 App 帧确认命令 |
| 低延迟模式 | 厂商私有 feature | ⚠️ **未验证** |
| 双设备连接 | GAIA `1A 01 01 02` = 开；**关闭不下发**，靠耳机端超时 | ✅ 已验证 |
| LHDC / LDAC | **系统 A2DP codec**（`BluetoothCodecConfig`），需 `BLUETOOTH_PRIVILEGED` | ✅ 走系统接口即可 |
| 通话 / 媒体音频 | `BluetoothHeadset` / `BluetoothA2dp` profile 连接状态 | ✅ 纯系统接口 |

> 也就是说：截图里那一排开关实际来自**两套体系** —— 左边几个是耳机私有协议，右边 codec / profile 是系统蓝牙栈。ROM 集成的优势正在于能同时操作两者。

---

## 5. 落地顺序建议

1. **先做系统 App**：把本仓库的应用预装为 priv-app，验证 GAIA 在系统权限下的行为（尤其 codec 切换）
2. **接 Companion 入口**：不动 Settings 就能有原生入口，先跑通数据链路
3. **再做 Settings 注入**（路线 B）：把三路电量、档位胶囊、功能开关搬进设备详情页
4. **最后补未验证项**：佩戴检测 / 低延迟需要抓官方 App 的帧才能定下来

## 6. 风险与合规

- 协议来自对官方 App 的逆向，**并非厂商公开接口**；固件更新可能改变行为，需要按型号留降级路径（能力探测失败 → 只显示系统可得的信息）
- 本仓库为 **GPL-3.0**：把代码并进 ROM 时，ROM 中分发该部分的源码义务要一并履行
- 不要在 `system_server` 里直连耳机（路线 C）：私有协议实现的异常会拖垮系统进程
