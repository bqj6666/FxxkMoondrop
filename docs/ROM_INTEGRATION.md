# ROM 原生集成：把水月雨耳机做成系统自带的设备详情页

> 面向 ROM 构建者。目标不是"装一个 App"，而是像截图那样 —— 设备详情页里直接出现
> 三路电量圆环、噪声控制胶囊、音效预设、设备功能开关，全部由系统 Settings 渲染。
>
> 本文基于对本机 **Android 17（SDK 37）Settings.apk** 的符号分析写成，所有类名均取自实际 APK。
> 协议细节见 [`ADAPTATION.md`](ADAPTATION.md)，连接策略见 [`ARCHITECTURE.md`](ARCHITECTURE.md)。

---

## 0. 先说清楚：原生页面是怎么来的

AOSP 的蓝牙设备详情页是 **一组 Controller 拼出来的**，每个块由一个 controller 负责。本机 Settings 里实际存在这些（符号来自 `Settings.apk`）：

```
com.android.settings.bluetooth.BluetoothDeviceDetailsFragment          页面宿主
  ├─ AdvancedBluetoothDetailsHeaderController                          顶部头部 + 电量圆环
  ├─ BluetoothDetailsBannerController                                  状态提示条
  ├─ BluetoothDetailsProfilesController                                通话/媒体音频等 profile 行
  ├─ BluetoothDetailsSpatialAudioController                            空间音频
  ├─ BluetoothDetailsHearingDeviceController                           LE Audio / 助听设备
  ├─ BluetoothDetailsHearingDeviceSettingsController                   HEARING_DEVICE 设置
  ├─ BluetoothDetailsCompanionAppsController                           伴侣应用入口
  ├─ BluetoothDetailsButtonsController                                 断开/忘记
  ├─ BluetoothDetailsConfigurableFragment                              可配置项容器
  └─ BlockingPrefWithSliceController + HEARABLE_CONTROL_SLICE_WITH_WIDTH   ← 关键
```

另外还有 Fast Pair 一侧的扩展点：

```
com.android.settings.connecteddevice.fastpair.FastPairDeviceDashboardFragment
com.android.settings.connecteddevice.fastpair.FastPairFeatureProvider(Impl)
com.android.settings.bluetooth.BluetoothFeatureProvider(Impl)
com.android.settings.bluetooth.BluetoothSliceBuilder
```

**结论**：截图里那种富交互耳机页 = **Hearable Controls Slice** 被 `BlockingPrefWithSliceController` 渲染。
官方机型由 GMS 的 Fast Pair 提供该 slice；ROM 想原生支持第三方耳机，就要**自己提供这个 slice**，
或者替换 `FastPairFeatureProvider` / `BluetoothFeatureProvider` 决定 slice 来源。

这也是为什么我们的 LSPosed 模块一直在 hook `HearableControlHook` —— 那是同一套链路的旁路注入。

---

## 1. 三条落地路线（按"原生程度"排序）

### 路线 1：只提供 Slice（不改 Settings 源码）★最推荐

```
priv-app/MoonEarSlice/
  ├─ SliceProvider（导出，authority: com.moondrop.headset.slice）
  ├─ GAIA/SPP 客户端（直接复用本仓库实现）
  └─ 通过 Fast Pair 元数据 / BluetoothFeatureProvider 让 Settings 发现 slice URI
```

- Settings 侧的 `BlockingPrefWithSliceController` 会自动把 slice 渲染成原生卡片（圆环、chips、开关都支持）
- 样式由系统 Slice 模板决定，**天然与系统一致**，随 Android 版本自动升级
- 需要让 Settings 知道 URI：优先走 `BluetoothFeatureProvider` 的返回（路线 2 的最小改法，见下）

### 路线 2：替换 `BluetoothFeatureProvider` / `FastPairFeatureProvider`（改一处实现类）

ROM 在 Settings 的 overlay 里把 provider 实现换掉：

```xml
<!-- packages/apps/Settings/res/values/config.xml（或 device overlay） -->
<string name="config_bluetoothFeatureProvider">com.android.settings.bluetooth.MoonEarBluetoothFeatureProvider</string>
```

实现里对外声明：该设备的 slice URI、是否算 hearable、设备仪表盘入口。

- 改动量：一个类 + 一处配置，不动页面结构
- 与路线 1 配合即得到"完全原生、无自绘"的效果

### 路线 3：新增 `BluetoothDetailsController`（自绘卡片）

在 `BluetoothDeviceDetailsFragment` 的 controller 列表里插入自己的 controller，用 Preferences 自绘。

- **不推荐**：你会重新实现一遍圆环/chips/开关，且每代 Material 规范变化都要跟
- 仅当需要的控件 slice 模板表达不了时才用（例如需要波形图/EQ 曲线编辑）

> 截图里 OPPO 耳机那页的"均衡器预设 → 子页面"部分，确实超出了标准 slice 能力，
> 通常做法是：主页面用 slice，点进去跳转自家 Activity。

---

## 2. Slice 结构设计（对应截图每个区块）

Settings 的 Slice 模板（`SliceTemplate` 家族）能覆盖这些行：

| 截图区块 | Slice 模板 | 数据 | 动作 |
|---|---|---|---|
| 三路电量圆环 | 自定义 `Slice`（`GridRow` + `ProgressBar` 子项） | GAIA 电量 id 1/2/3 | 只读 |
| 噪声控制四档胶囊 | `GridRow` + 4×`Cell`（Toggle） | 型号档案 `supportedUiModes()` | `ACTION TOGGLE` → 写档位 |
| 均衡器预设 | `Header` + `List` 项 | SPP `0A 01/0A 02` | 点击进 Activity 选择 |
| 佩戴检测 / 低延迟 / 双设备 | `Switch` 行 | 私有协议（未全部验证） | `TOGGLE` |
| HD 音频：LHDC / LDAC | `Switch` 行 | **系统 A2DP codec**（见 §4） | 切 codec，会触发耳机重启 |
| 通话 / 媒体音频 | 由 `BluetoothDetailsProfilesController` 原生渲染 | `BluetoothHeadset` / `BluetoothA2dp` | 无需我们做 |

要点：

- **档位必须按能力收敛**：只渲染设备真正支持的档位，否则出现"点了没反应"的死按钮（我们在知更鸟上踩过）
- 电量某一路为 0 且另一路 >0 → 显示"未连接"，不要显示 0%
- codec 切换会让部分耳机**重启**，UI 上要给出说明，不要在连接瞬间自动切

---

## 3. 数据层怎么放

| 方案 | 说明 | 评价 |
|---|---|---|
| SliceProvider 直接持有 GAIA 连接 | 简单，但 slice 进程生命周期短，长期连接容易断 | 适合原型 |
| **priv-app 常驻 Service + SliceProvider 读它** | 连接由 Service 持有，slice 只做渲染 | ✅ 推荐 |
| 塞进 `system_server` | 像 `BluetoothA2dp` 那样 | ❌ 私有协议异常会拖垮系统进程，不建议 |

推荐结构：

```
priv-app/MoonEarSystem/
  ├─ MoonEarService（前台 Service，持 GAIA/SPP 连接、能力表、状态缓存）
  ├─ MoonEarSliceProvider（读 Service 缓存，产出 Slice）
  └─ MoonEarActivity（EQ 编辑、设置页）
```

---

## 4. 系统侧能力：只有 ROM 才做得到的两件事

1. **切换 A2DP 编解码器（LDAC / LHDC）**
   需要 `BLUETOOTH_PRIVILEGED`，第三方应用拿不到。ROM 预装为 priv-app 后即可调用
   `BluetoothCodecStatus` / `BluetoothA2dp.setCodecConfigPreference()`。
   部分耳机切换后会重启并自动重连，需要容忍一次断连。

2. **主动建立 BLE 连接不被后台限制**
   系统应用可豁免后台连接限制，不需要 Fast Pair 的 GMS 扫描推送。

---

## 5. 协议速查（与本文档配套）

```
传输      BLE GATT（GA2 / 太空漫游2）或 经典蓝牙 SPP（布丁等纯经典设备）
帧格式    [vendor 0x001D][feature<<9 | type<<7 | cmd][payload]
写特征    ATT handle 0x0013
电量      feature 0x0D, cmd 1，payload [1,2] = 左右耳；回包 (id, level) 成对
噪声控制  feature 32 (ANC_V2) / 8 (AudioCuration) / 2 (ANC V1)，按能力位图选路径
增益      feature 15（默认）/ 0x1E（布丁），cmd 1 读 / 2 写
指示灯    feature 19（默认）/ 0x26（布丁），cmd 1 读 / 2 写
EQ(SPP)   0A 01 预设表 / 0A 02 当前索引 / 0A 03 切档 / 0A 05 读曲线 / 0A 06 写曲线
```

⚠️ 能力探测注意：部分机型（如 Golden Ages 2）**不回应** `00 1D 00 04`（支持列表查询）。
能力表必须以**本地型号档案**为主、设备自证为辅，否则新机型会全空白。

---

## 6. 权限、SELinux 与打包

```xml
<!-- AndroidManifest.xml -->
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.BLUETOOTH_PRIVILEGED" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE" />
```

```xml
<!-- system/etc/permissions/privapp-permissions-moonear.xml -->
<permissions>
  <privapp-permissions package="com.moondrop.headset">
    <permission name="android.permission.BLUETOOTH_PRIVILEGED" />
  </privapp-permissions>
</permissions>
```

```makefile
PRODUCT_PACKAGES += MoonEarSystem
PRODUCT_COPY_FILES += \
  $(LOCAL_PATH)/prebuilt/privapp-permissions-moonear.xml:$(TARGET_COPY_OUT_SYSTEM)/etc/permissions/privapp-permissions-moonear.xml
```

SELinux：`MoonEarService` 需要 `bluetooth_socket`、`netlink_kobject_uevent`（蓝牙广播）与 `system_app` 域；
若走 Slice，还需 `slice` 相关权限。未加规则时会静默失败（连接建立不起来）。

---

## 7. 落地顺序

1. priv-app 形态跑通 GAIA（验证系统权限下的 codec 切换）
2. 提供 SliceProvider，先让 Settings 能渲染出"电量 + 降噪"两块
3. 替换 `BluetoothFeatureProvider` 让 Settings 发现我们的 slice
4. 补 EQ 子页面（Activity 跳转）
5. 最后处理未验证项：佩戴检测、低延迟 —— 需要抓官方 App 帧确认命令

## 8. 未验证与风险

- **佩戴检测 / 低延迟模式**：命令未确认，规格未知，不要提前在 UI 上放出开关
- 协议为逆向所得，非厂商公开接口；固件更新可能改变行为，需要保留"只读降级"路径
- 本仓库为 **GPL-3.0**：并入 ROM 分发时需履行源码义务
- `HEARABLE_CONTROL_SLICE_WITH_WIDTH` 属于 Settings 内部常量，跨版本可能改名；
  路线 2 的 provider 替换是唯一稳定接口，路径依赖要收在这里
