[文档首页](README.md) ｜ [English docs](en/README.md) ｜ [返回项目主页](../README.md)

# 让 ROM 原生支持水月雨耳机

这份笔记写给 ROM 构建者和系统 App 开发者。目标是把设备详情页做成系统自带的样子：三路电量、噪声控制、音效预设、设备功能开关都在蓝牙详情页里，而不是再装一个第三方 App。

下面的类名不是凭印象写的，取自本机 Android 17（SDK 37）的 `Settings.apk` 符号表。

---

## 页面如何实现

AOSP 的蓝牙设备详情页没有"整块自绘"这回事，它是一组 controller 拼起来的，每个块由一个 controller 负责：

```
BluetoothDeviceDetailsFragment
  AdvancedBluetoothDetailsHeaderController      顶部标题与电量
  BluetoothDetailsBannerController              状态提示
  BluetoothDetailsProfilesController            通话、媒体音频这些 profile 行
  BluetoothDetailsSpatialAudioController        空间音频
  BluetoothDetailsHearingDeviceController       LE Audio / 助听设备
  BluetoothDetailsCompanionAppsController       伴侣应用入口
  BluetoothDetailsButtonsController             断开、忘记设备
  BlockingPrefWithSliceController               渲染外部 Slice
```

SettingsLib 里另有一套蓝牙基础件，值得单独看一眼：

```
com.android.settingslib.bluetooth.BatteryLevelsInfo        // 左右耳电量载体
        getBatteryLevelsInfo / getMinBatteryLevels
        leftBatteryLevel= ... rightBatteryLevel= ...
com.android.settingslib.bluetooth.CachedBluetoothDevice    // 设备缓存
com.android.settingslib.bluetooth.HearingAidInfo           // 助听/LE Audio 分类
```

Settings 里还有这些和耳机切片相关的符号：

```
HEARABLE_CONTROL_SLICE_WITH_WIDTH
isHearableDevice / isLeHearableDevice
com.android.settings.connecteddevice.fastpair.FastPairFeatureProvider(Impl)
com.android.settings.bluetooth.BluetoothFeatureProvider(Impl)
com.android.settings.bluetooth.BluetoothSliceBuilder
```

串起来看就是：设备详情页里的富交互耳机区域，是 `BlockingPrefWithSliceController` 渲染的一个 Slice。官方机型上这个 slice 由 GMS 的 Fast Pair 提供；AOSP 本身不生产内容，只负责显示。

所以要让第三方耳机也有这个区域，只有两条实质性的路：给系统一个 slice，或者改掉 Settings 决定"去问谁要 slice"的那一步。

---

## 三种做法

### 一、提供 SliceProvider，不动 Settings

我们自己实现一个 `SliceProvider`，返回耳机相关的行。系统侧只要拿到这个 URI，就能按原生样式渲染。

成本最低，样式天然跟系统一致，Android 版本升级时不用跟着改 UI。

难点在于：Settings 并不会主动来问任意 provider。它要么通过 Fast Pair 拿到 URI，要么通过 `BluetoothFeatureProvider` 实现类拿到。第一步得先解决"被发现"。

本仓库的 `HearableSliceProvider` 目前走的是另一条更绕的路：等 GMS 的 `bind_slice` 返回空，再由 Settings 的兜底逻辑读到我们的切片。能用，但依赖宿主先失败。

### 二、替换 `BluetoothFeatureProvider` / `FastPairFeatureProvider`

ROM 里把 provider 实现类换掉，由它告诉 Settings：这个设备的 slice URI 是什么。

```xml
<string name="config_bluetoothFeatureProvider">com.android.settings.bluetooth.MoonEarBluetoothFeatureProvider</string>
```

改动是一个类和一行配置，页面结构完全不动。配合第一种做法就能做到"只提供内容，不重画界面"。

这也是唯一比较稳定的接口，跨版本改动小。

### 三、自己写 `BluetoothDetailsController`

在这条 controller 链里插一个自己的块，用 Preference 自绘。

不太建议。等于把电量圆环、档位胶囊、开关重新实现一遍，Material 规范一变就要返工。只有当 slice 模板表达不了的时候才值得，比如需要 EQ 曲线编辑器。

截图里 OPPO 那个"均衡器预设"点进去的子页面，就超出了标准 slice 的能力，通常是主页面用 slice、点开跳转到自家 Activity。

---

## Slice 里放什么

| 区块 | 用什么 | 数据来源 | 动作 |
|---|---|---|---|
| 三路电量 | GridRow + ProgressBar | GAIA 电量回包 id 1/2/3 | 只读 |
| 噪声控制 | GridRow + Cell（Toggle） | 型号档案里的档位表 | 写档位 |
| 均衡器预设 | Header + List | SPP `0A 01` / `0A 02` | 点开进 Activity |
| 佩戴检测、低延迟、双设备 | Switch 行 | 私有协议（部分未验证） | 写命令 |
| HD 音频 LHDC / LDAC | Switch 行 | 系统 A2DP codec | 切 codec，部分耳机会重启 |
| 通话、媒体音频 | 不用做 | 系统 profile | 由 `BluetoothDetailsProfilesController` 负责 |

两个坑要提前处理：

一是档位必须按设备能力裁剪。全部摆出来就会出现点了没反应的按钮，我们在知更鸟上遇到过，用户会以为是 bug。

二是电量某一路为 0 而另一路有值时，显示"未连接"比显示 0% 更准确。耳机留在仓里就是这个状态。

---

## 数据层放在何处

SliceProvider 的进程生命周期很短，不适合长期持有 BLE 连接。比较稳的做法是拆成两半：

```
priv-app/MoonEarSystem/
  MoonEarService          前台服务，持有 GAIA / SPP 连接、能力表、状态缓存
  MoonEarSliceProvider    只读 Service 缓存，组装 Slice
  MoonEarActivity         EQ 编辑和设置
```

不建议把私有协议塞进 `system_server`。协议来自逆向，行为随固件变化，一旦抛异常就是整机级别的后果。

---

## 只有 ROM 才做得到的两件事

切换 A2DP 编解码器需要 `BLUETOOTH_PRIVILEGED`，普通应用申请不到。预装成特权应用后就能调 `BluetoothA2dp.setCodecConfigPreference()`。注意部分耳机切完会重启并自动重连，UI 上要说明，不要在连接瞬间自动切。

另一件是主动建立 BLE 连接不受后台限制，不用再依赖 Fast Pair 的扫描推送。

---

## 权限与打包

```xml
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

SELinux 这边需要 `bluetooth_socket`、`netlink_kobject_uevent`，运行在 `system_app` 域；走 Slice 还要补 slice 相关权限。漏了不会报错，只是连接建不起来或者切片不显示，排查起来比较费时间。

---

## 协议速查

```
传输      BLE GATT（GA2、太空漫游2）或经典蓝牙 SPP（布丁这类纯经典设备）
帧格式    [vendor 0x001D][feature<<9 | type<<7 | cmd][payload]
写特征    ATT handle 0x0013
电量      feature 0x0D, cmd 1，payload [1,2] 表示左右耳，回包按 (id, level) 成对
噪声控制  feature 32 (ANC_V2) / 8 (AudioCuration) / 2 (ANC V1)，按能力位图选路径
增益      feature 15，布丁是 0x1E；cmd 1 读，2 写
指示灯    feature 19，布丁是 0x26；cmd 1 读，2 写
EQ(SPP)   0A 01 预设表 / 0A 02 当前索引 / 0A 03 切档 / 0A 05 读曲线 / 0A 06 写曲线
```

有一点要注意：部分机型不回应能力查询。Golden Ages 2 收到 `00 1D 00 04` 就是不给回包。所以能力表要以本地型号档案为主，设备自证只能当补充，否则新机型接上来会是一片空白。

---

## 建议的推进顺序

先把 priv-app 形态跑通，确认在系统权限下 GAIA 能正常连、codec 能切。然后写 SliceProvider，让详情页先显示电量和降噪两块。第三步再换 provider 解决"被发现"的问题。EQ 子页面和未验证的开关放最后。

佩戴检测和低延迟这两个开关，命令还没确认，别急着在 UI 上放出来。

---

## 风险

协议通过官方 App 逆向得到，非厂商公开接口。固件更新可能改变行为，最好保留只读降级路径：连不上就当普通蓝牙耳机用，勿把功能页做成白屏。

本仓库是 GPL-3.0，并进 ROM 分发时要一并履行源码义务。

`HEARABLE_CONTROL_SLICE_WITH_WIDTH` 是 Settings 内部常量，跨版本可能改名。把这个依赖收在 provider 替换那一层，别散落在各处。
