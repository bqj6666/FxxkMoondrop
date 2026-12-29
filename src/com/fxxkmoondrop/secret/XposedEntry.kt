package com.fxxkmoondrop.secret

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.fxxkmoondrop.secret.hook.FastPairHookEntry
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

/**
 * libxposed API 102 入口：设置页注入 + 蓝牙设备详情控制面板 + FastPair 弹窗与 Hearable Controls 桥接。
 */
class XposedEntry : XposedModule() {

    companion object {
        const val TAG = "FxxkMoondrop"
        const val KEY_ENTRY = "fxxk_moondrop_entry"
        const val PKG_APP = "com.fxxkmoondrop.secret"
        const val PKG_SETTINGS = "com.android.settings"
        const val PKG_GMS = "com.google.android.gms"

        private const val CLS_CONN_PREFS = "com.android.settings.connecteddevice.AdvancedConnectedDeviceDashboardFragment"
        private const val CLS_BT_DEVICE_DETAILS = "com.android.settings.bluetooth.BluetoothDeviceDetailsFragment"

        /** 官方详情页「耳机控制」切片（SlicePreference）key；本 ROM 没给它设 URI，官方那行是空的。 */
        private const val KEY_SLICE_CONTROL = "bt_extra_control"

        /** 官方详情页的加载占位行（取自官方 bluetooth_device_details_fragment.xml）。 */
        private const val KEY_LOADING = "loading_pref"

        /** 官方「操作按钮」那一行的 key（蓝牙详情页官方控件自己的键，用它当排序锚点）。 */
        private const val KEY_ANCHOR_ROWS = "action_buttons"

        private const val KEY_DEVICE_SETTING_ANC = "DEVICE_SETTING_1001"
        private const val KEY_DEVICE_SETTING_ANC_CHAINED = "DEVICE_SETTING_CHAINED_WRAPPER_1001"
        private const val META_SNAPSHOT_CACHE_TTL_MS = 1_500L

        /** alpha2.39: 设备详情页注入时缓存 Preference 实例 -> 设备名（WeakHashMap，随 Preference GC 自动释放）。 */
        private val deviceNameByPref =
                java.util.Collections.synchronizedMap(java.util.WeakHashMap<Any, String>())

        private val origChildVisibility =
                java.util.Collections.synchronizedMap(java.util.WeakHashMap<android.view.ViewGroup, IntArray>())
    }

    private val fastPairHook = FastPairHookEntry()

    @Volatile private var nativeDeviceSettingsTargeted = false
    @Volatile private var cachedMetaSnapshot: BluetoothMetadataBridge.MetaSnapshot? = null
    @Volatile private var cachedMetaSnapshotAt = 0L
    @Volatile private var lastHeaderRefreshSig: String? = null
    @Volatile private var activeAdvHeaderCtrl: java.lang.ref.WeakReference<Any>? = null
    @Volatile private var activeAdvHeaderAddr: String? = null
    @Volatile private var metaObserver: android.database.ContentObserver? = null
    @Volatile private var metaObserverCtx: Context? = null
    @Volatile private var systemUiPingReceiver: android.content.BroadcastReceiver? = null
    @Volatile private var systemUiPingCtx: Context? = null
    private val persistedMetaByAddrSettings = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val inSetMetaSettings = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    /** 3.2.10: 模块自证日志 —— 同时写 logcat 与 LSPosed 模块日志。
     *
     *  此前全程只用 android.util.Log，用户按 LSPosed 常规方式导出的模块日志里
     *  看不到本模块的任何痕迹，于是「hook 究竟有没有加载」无法判定 —— issue #10
     *  的日志里既没有本模块的加载/注册记录，也没有任何报错，只能靠猜。
     *  走 XposedInterface.log 之后，加载与注入序列会直接进入模块日志。
     */
    private fun xlog(msg: String) {
        Log.d(TAG, msg)
        try {
            log(Log.INFO, TAG, msg)
        } catch (_: Throwable) { }
    }

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        xlog("onModuleLoaded: process=" + param.processName)
    }

    override fun onPackageReady(param: PackageReadyParam) {
        xlog("onPackageReady: " + param.packageName)
        installFor(param.packageName, param.classLoader)
    }

    /**
     * 3.2.10: 声明参与热重载。
     *
     * libxposed 的默认实现是 `return false` —— 框架据此直接拒绝重载，
     * 这正是本模块此前「改了代码必须重启作用域应用」的原因。
     *
     * 注销接收器必须在这里做（不能在 onHotReloaded）：此刻旧模块实例与旧 ClassLoader
     * 仍然有效，能访问到登记表。框架的 hot reload 只恢复被 hook 的方法调用，
     * 不会碰动态注册的 receiver —— 漏掉这一步，重载后重装会变成重复注册。
     */
    override fun onHotReloading(param: HotReloadingParam): Boolean {
        // 注意 HotReloadingParam 不含 processName（只有 HotReloadedParam 继承 ModuleLoadedParam）
        xlog("onHotReloading: cleanup receivers & allow")
        nativeDeviceSettingsTargeted = false
        activeAdvHeaderCtrl = null
        activeAdvHeaderAddr = null
        cachedMetaSnapshot = null
        cachedMetaSnapshotAt = 0L
        lastHeaderRefreshSig = null
        try { SliceControllerBridge.resetForHotReload() } catch (_: Throwable) { }
        try { clearBtWatch() } catch (_: Throwable) { }
        try { clearDetailWatch() } catch (_: Throwable) { }
        try { clearMetadataWatch() } catch (_: Throwable) { }
        try { clearSystemUiWatch() } catch (_: Throwable) { }
        try { fastPairHook.unregisterAllReceivers() } catch (th: Throwable) { xlog("hot reload gms unregister fail: " + th) }
        try { com.fxxkmoondrop.secret.hook.HearableControlHook.shutdownForHotReload() } catch (_: Throwable) { }
        try { DexKitLocator.releaseBridge() } catch (_: Throwable) { }
        return true
    }

    /**
     * 3.2.10: 重载完成 —— 重新安装 hook。
     *
     * 默认实现只是把旧 hookHandle 全部 unhook，并不会重装；不在这里重走一遍安装，
     * 重载后模块就等于没装。进程名可能是带后缀的形式（如 com.google.android.gms.unstable、
     * com.android.settings:background），所以按前缀匹配而非等值比较。
     */
    override fun onHotReloaded(param: HotReloadedParam) {
        val process = param.processName
        xlog("onHotReloaded: process=" + process + ", oldHooks=" + param.oldHookHandles.size)
        // 必须先卸掉上一代 hook：官方默认实现做的就是这件事，而这里把它覆盖掉了 ——
        // 不自己卸，重装就是往旧 hook 上叠加。实测该遗漏会让 oldHooks 逐轮增长
        // （15 -> 28），hook 越积越多、同一个方法被回调多次。
        var unhooked = 0
        for (h in param.oldHookHandles) {
            try { h.unhook(); unhooked++ } catch (_: Throwable) { }
        }
        xlog("onHotReloaded: unhooked " + unhooked + " old hooks")
        val cl = targetClassLoader()
        if (cl == null) {
            xlog("onHotReloaded: classLoader unavailable, hooks NOT reinstalled")
            return
        }
        try {
            installFor(process, cl)
            xlog("onHotReloaded: hooks reinstalled")
        } catch (th: Throwable) {
            xlog("onHotReloaded reinstall failed: " + th)
        }
    }

    /** 按进程/包名分发注入。onPackageReady 与 onHotReloaded 共用同一份逻辑。 */
    private fun installFor(name: String, cl: ClassLoader) {
        if (name.startsWith(PKG_SETTINGS) || name.startsWith(HookIpc.SYSTEM_UI)) {
            runCatching { hookSliceManager() }
        }
        when {
            name.startsWith(PKG_SETTINGS) -> {
                hookSettings(cl)
                hookDeviceDetailsPanel(cl)
                hookDetailProfileVisibility(cl)
                hookDeviceSettingsMetadata(cl, isSystemUi = false)
                hookTakePersistableUriPermission()
                hookAdvancedHeader(cl)
                hookBluetoothBatteryLevel()
            }
            name.startsWith(HookIpc.SYSTEM_UI) -> {
                hookDeviceSettingsMetadata(cl, isSystemUi = true)
                hookTakePersistableUriPermission()
                hookBluetoothBatteryLevel()
                hookSystemUiApplication(cl)
            }
            name.startsWith(PKG_GMS) -> fastPairHook.onGmsLoaded(this, cl)
            else -> xlog("installFor: no target for " + name)
        }
    }

    /** 热重载时拿目标进程的 ClassLoader：模块在目标进程内运行，取当前 Application 的即可。 */
    private fun targetClassLoader(): ClassLoader? = try {
        val app = HookHelper.callStaticMethod(
                Class.forName("android.app.ActivityThread"), "currentApplication")
        (app as? Context)?.classLoader
    } catch (_: Throwable) { null }

    // ==================== Settings injection ====================

    private fun hookSettings(cl: ClassLoader) {
        try {
            val fragCls = Class.forName("com.android.settings.dashboard.DashboardFragment", true, cl)
            val m = fragCls.getDeclaredMethod("onCreatePreferences", Bundle::class.java, String::class.java)
            hook(m).intercept { chain ->
                chain.proceed()
                try {
                    val thisObj = chain.thisObject
                    val connPrefsCls = Class.forName(CLS_CONN_PREFS, true, cl)
                    if (!connPrefsCls.isInstance(thisObj)) return@intercept HookGuard.nullSafe(chain)
                    val prefScreen = HookHelper.callMethod(thisObj, "getPreferenceScreen") ?: return@intercept HookGuard.nullSafe(chain)
                    if (HookHelper.callMethod(prefScreen, "findPreference", KEY_ENTRY) != null) return@intercept HookGuard.nullSafe(chain)
                    val context = HookHelper.callMethod(thisObj, "getContext") as? Context ?: return@intercept HookGuard.nullSafe(chain)
                    val prefCls = Class.forName("androidx.preference.Preference", true, cl)
                    val pref = prefCls.getConstructor(Context::class.java).newInstance(context)
                    HookHelper.callMethod(pref, "setKey", KEY_ENTRY)
                    // alpha2.38.10+: Settings 注入条目按语言偏好显示（跨进程只读 PrefsProvider）
                    val zh = langZh(context)
                    HookHelper.callMethod(pref, "setTitle",
                            if (zh) "Moondrop 耳机控制" else "Moondrop Headset Control")
                    HookHelper.callMethod(pref, "setSummary",
                            if (zh) "FxxkMoondrop：降噪切换 / 耳机功能 / 连接弹窗"
                            else "FxxkMoondrop: ANC switch / headset features / pairing popup")
                    val intent = Intent()
                    intent.setClassName(PKG_APP, "com.fxxkmoondrop.secret.MainActivity")
                    HookHelper.callMethod(pref, "setIntent", intent)
                    HookHelper.callMethod(prefScreen, "addPreference", pref)
                    xlog("entry injected into ConnectionPreferences")
                } catch (th: Throwable) {
                    xlog("settings inject error: " + th)
                }
            }
            xlog("hookSettings: DashboardFragment.onCreatePreferences hooked")
            try {
                val startM = fragCls.getDeclaredMethod("onStart")
                hook(startM).intercept { chain ->
                    chain.proceed()
                    try {
                        val thisObj = chain.thisObject
                        if (AncProfileLib.isMoondrop(detailDeviceName(thisObj))) showOfficialExtras(cl, thisObj)
                    } catch (th: Throwable) { Log.e(TAG, "detail extras onStart error", th) }
                    null
                }
                xlog("hookSettings: DashboardFragment.onStart hooked")
            } catch (th: Throwable) { xlog("onStart hook failed: $th") }
            try {
                val resM = fragCls.getDeclaredMethod("onResume")
                hook(resM).intercept { chain ->
                    chain.proceed()
                    try {
                        val thisObj = chain.thisObject
                        if (AncProfileLib.isMoondrop(detailDeviceName(thisObj))) showOfficialExtras(cl, thisObj)
                    } catch (th: Throwable) { Log.e(TAG, "detail extras onResume error", th) }
                    null
                }
                xlog("hookSettings: DashboardFragment.onResume hooked")
            } catch (th: Throwable) { xlog("onResume hook failed: $th") }
            try {
                // 详情页销毁时摘掉页面级状态观察者，避免观察者挂在已结束的页面上不放。
                // Settings 的 DashboardFragment 自己没覆盖 onDestroy，声明式查找会直接抛；
                // 回退到含父类的方法查找，找不到就退化为"只清页面级观察者"的其它时机。
                val destroyM = try {
                    fragCls.getDeclaredMethod("onDestroy")
                } catch (e: NoSuchMethodException) {
                    fragCls.getMethod("onDestroy")
                }
                hook(destroyM).intercept { chain ->
                    chain.proceed()
                    try {
                        if (chain.thisObject === lastDetailFragment) {
                            lastDetailFragment = null
                            nativeDeviceSettingsTargeted = false
                            SliceControllerBridge.stop()
                            clearDetailWatch()
                            clearMetadataWatch()
                            officialSpatialController = null
                            lastSpatialDevice = null
                            officialTakeoverAddr = null
                            activeAdvHeaderCtrl = null
                            activeAdvHeaderAddr = null
                            settingsCtx = null
                        }
                    } catch (th: Throwable) { Log.d(TAG, "detail watch cleanup failed: $th") }
                    null
                }
                xlog("hookSettings: DashboardFragment.onDestroy hooked")
            } catch (th: Throwable) { xlog("onDestroy hook failed: $th") }
        } catch (th: Throwable) {
            xlog("hookSettings failed: $th")
        }
    }

    /**
     * 让官方详情页自己那两行「空间音频 / 头部追踪」显示出来。
     *
     * 官方 BluetoothDetailsSpatialAudioController 用系统 Spatializer 判定可用性：本机上
     * getImmersiveAudioLevel()==0、isAvailableForDevice 为假，于是它把自己刚建好的行又移除，
     * 界面上就只剩我们自绘的控件。这里只放开「判定」这一步 —— 行仍由官方组件渲染与维护，
     * 不动系统能力、不改其它进程；勾选态与点击随后接到耳机端（GAIA）。
     */
    private fun hookOfficialSpatialRows(cl: ClassLoader) {
        try {
            val cls = Class.forName(
                    "com.android.settings.bluetooth.BluetoothDetailsSpatialAudioController", true, cl)
            val m = cls.getDeclaredMethod("isAvailable")
            hook(m).intercept { chain ->
                val handled = try {
                    val cached = HookHelper.getObjectField(chain.thisObject, "mCachedDevice")
                    if (!AncProfileLib.isMoondrop(HookHelper.callMethod(cached, "getName") as? String)) {
                        // 不是我们的耳机（含系统原生就支持空间音频的他牌耳机）：一切交还官方，
                        // 否则会把人家本来能用的那两个开关一起弄没。
                        officialSpatialController = null
                        officialTakeoverAddr = null
                        false
                    } else {
                        // 是我们的耳机：官方行是否登场由我们说了算（本机系统侧永远判定不可用）。
                        officialSpatialController = chain.thisObject
                        officialTakeoverAddr = HookHelper.callMethod(cached, "getAddress") as? String
                        true
                    }
                } catch (_: Throwable) {
                    false
                }
                if (handled) true else chain.proceed()
            }
            xlog("official spatial rows: isAvailable hooked")
        } catch (th: Throwable) {
            xlog("hook official spatial isAvailable failed: " + th)
        }
        try {
            val sc = Class.forName("android.media.Spatializer", true, cl)
            // AudioDeviceAttributes 是 @SystemApi，编译期不可见，按名字加载
            val devCls = Class.forName("android.media.AudioDeviceAttributes", true, cl)
            // 可用性：官方的两道门禁都放开，官方那两行才会被创建并保留。
            val m1 = sc.getDeclaredMethod("isAvailableForDevice", devCls)
            hook(m1).intercept { chain ->
                val ours = try { oursSpatialDevice(chain.args.getOrNull(0)) } catch (_: Throwable) { false }
                if (!ours) return@intercept chain.proceed()
                try { lastSpatialDevice = chain.args.getOrNull(0) } catch (_: Throwable) { }
                chain.proceed()
                true
            }
            val m2 = sc.getDeclaredMethod("hasHeadTracker", devCls)
            hook(m2).intercept { chain ->
                val ours = try { oursSpatialDevice(chain.args.getOrNull(0)) } catch (_: Throwable) { false }
                if (!ours) return@intercept chain.proceed()
                chain.proceed()
                true
            }
            // 勾选态：官方读的是系统「已兼容设备」列表，本机永远是空的。
            // 直接按耳机端（GAIA）的实际状态回给它 —— 官方那个开关就跟随耳机。
            val m3 = sc.getDeclaredMethod("getCompatibleAudioDevices")
            hook(m3).intercept { chain ->
                // 无参方法只能认最近一次问过的设备；不是我们的耳机就交还官方那本账。
                val out: java.util.ArrayList<Any>? = try {
                    val dev = lastSpatialDevice
                    if (dev != null && oursSpatialDevice(dev)) {
                        java.util.ArrayList<Any>().apply {
                            if (spatialOnForOfficial()) add(dev)
                        }
                    } else {
                        null
                    }
                } catch (_: Throwable) {
                    null
                }
                out ?: chain.proceed()
            }
            // 点击：官方照旧调系统（本机这一步没有实际效果），我们同时把耳机端命令发出去：
            // 空间音频开 = 30°（头部追踪未开），关 = 关闭追踪。
            val m4 = sc.getDeclaredMethod("addCompatibleAudioDevice", devCls)
            hook(m4).intercept { chain ->
                try {
                    val dev = chain.args.getOrNull(0)
                    if (oursSpatialDevice(dev)) {
                        lastSpatialDevice = dev
                        pushSpatialCommand(DeviceDetailsPanel.Command.SetSpatialEnabled(true))
                        // 打开空间音频就补一档（默认 30°）；用户手动关过追踪则不动，免得顶掉他的选择。
                        if (!userClosedTracking(settingsCtx)) {
                            pushSpatialCommand(DeviceDetailsPanel.Command.SetTrackingMode(
                                    AncProfileLib.trackingModeFor(spatialOn = true, headTrackingOn = false)))
                            lastDcState = lastDcState?.copy(spatialOn = true, spatialUiMode = 1)
                        } else {
                            lastDcState = lastDcState?.copy(spatialOn = true)
                        }
                    }
                } catch (_: Throwable) { }
                chain.proceed()
            }
            val m5 = sc.getDeclaredMethod("removeCompatibleAudioDevice", devCls)
            hook(m5).intercept { chain ->
                try {
                    if (oursSpatialDevice(chain.args.getOrNull(0))) {
                        pushSpatialCommand(DeviceDetailsPanel.Command.SetSpatialEnabled(false))
                        pushSpatialCommand(DeviceDetailsPanel.Command.SetTrackingMode(
                                AncProfileLib.trackingModeFor(spatialOn = false, headTrackingOn = false)))
                        lastDcState = lastDcState?.copy(spatialOn = false, spatialUiMode = 0)
                    }
                } catch (_: Throwable) { }
                chain.proceed()
            }
            // 官方头部追踪（开/关）接到我们的三档：开 = 全方位，关 = 30°（空间音频仍开着）。
            val m6 = sc.getDeclaredMethod("isHeadTrackerEnabled", devCls)
            hook(m6).intercept { chain ->
                val enabled: Boolean? = try {
                    if (oursSpatialDevice(chain.args.getOrNull(0))) trackingOnForOfficial() else null
                } catch (_: Throwable) {
                    null
                }
                enabled ?: chain.proceed()
            }
            val m7 = sc.getDeclaredMethod("setHeadTrackerEnabled", java.lang.Boolean.TYPE, devCls)
            hook(m7).intercept { chain ->
                try {
                    if (oursSpatialDevice(chain.args.getOrNull(1))) {
                        val on = chain.args.getOrNull(0) as? Boolean ?: false
                        val spatialOn = spatialOnForOfficial()
                        pushSpatialCommand(DeviceDetailsPanel.Command.SetTrackingMode(
                                AncProfileLib.trackingModeFor(spatialOn, on)))
                        lastDcState = lastDcState?.copy(
                                spatialUiMode = AncProfileLib.trackingModeFor(spatialOn, on))
                    }
                } catch (_: Throwable) { }
                chain.proceed()
            }
            xlog("official spatial rows: Spatializer state/click hooked")
        } catch (th: Throwable) {
            xlog("hook Spatializer availability failed: " + th)
        }
    }


    /**
     * 官方那两行的露面 / 可点与否由耳机端（GAIA）说了算：断开或未就绪时它们不该出现。
     *
     * 官方 controller 自己会按系统能力刷新这两行，所以这里拦在「读」的时候，
     * 官方怎么设都会被我们按耳机端状态覆盖掉，不会出现两边打架的情况。
     */
    private fun hookOfficialRowGating(cl: ClassLoader) {
        try {
            val pCls = Class.forName("androidx.preference.Preference", true, cl)
            val getKeyM = runCatching { pCls.getMethod("getKey") }.getOrNull()
            for (name in arrayOf("isVisible", "isEnabled")) {
                val m = pCls.getDeclaredMethod(name)
                hook(m).intercept { chain ->
                    if (officialTakeoverAddr == null) return@intercept chain.proceed()
                    try {
                        val key = (getKeyM?.invoke(chain.thisObject)
                                ?: HookHelper.callMethod(chain.thisObject, "getKey")) as? String
                        if (officialTakeoverAddr != null &&
                                (key == "spatial_audio" || key == "head_tracking")) {
                            return@intercept officialRowUsable(key)
                        }
                    } catch (_: Throwable) { }
                    // 别台设备（他牌耳机）的两行原样交还官方，我们不插手。
                    chain.proceed()
                }
            }
            xlog("official spatial rows: gating hooked")
        } catch (th: Throwable) {
            xlog("hook official row gating failed: " + th)
        }
    }

    /** 官方那两行认出来的系统音频设备（用于把耳机端状态当成官方勾选态回给官方）。 */
    @Volatile private var lastSpatialDevice: Any? = null

    /**
     * 当前详情页在看的设备地址；非 null 才说明「这台是我们的耳机、这两行归我们管」。
     *
     * 详情页每被问一次 BluetoothDetailsSpatialAudioController.isAvailable 就重设一次，
     * 所以他牌耳机的页面一打开，接管立刻失效、一切按官方原样走。
     */
    @Volatile private var officialTakeoverAddr: String? = null

    /**
     * 这个系统音频设备是不是我们正在接管的那台耳机。
     *
     * 官方是用「设备地址」构造这个对象的（android.media.AudioDeviceAttributes 三参构造只存地址，
     * 名字那栏是空串），所以按地址比对；拿不到地址就当作不是，宁可交还官方也不误伤。
     */
    private fun oursSpatialDevice(dev: Any?): Boolean {
        if (dev == null) return false
        val take = officialTakeoverAddr ?: return false
        return try {
            (HookHelper.callMethod(dev, "getAddress") as? String)
                    ?.equals(take, ignoreCase = true) == true
        } catch (th: Throwable) {
            false
        }
    }

    /** 最近一次读到的耳机端状态（官方行点击后要按它决定档位，所以缓存下来）。 */
    @Volatile private var lastDcState: ControlPanel.State? = null

    /**
     * 用户在软件内手动把追踪模式关过吗（跨进程读 App 那份 cfg，写法同 [langZh]）。
     *
     * 手动关过就不再自动补档，否则官方开关一开空间音频就会把用户选的「关闭追踪」顶掉。
     */
    private fun userClosedTracking(ctx: Context?): Boolean {
        return try {
            val cur = ctx?.contentResolver?.query(android.net.Uri.parse(
                    "content://com.fxxkmoondrop.secret.prefs/track_user_off"),
                    null, null, null, null)
            var v = 0
            if (cur != null) {
                try { if (cur.moveToFirst()) v = cur.getInt(cur.getColumnIndexOrThrow("_value")) }
                finally { cur.close() }
            }
            v == 1
        } catch (t: Throwable) {
            false
        }
    }

    /** Settings 侧最近的 Context（Spatializer 的 hook 里要往 Moondrop App 发命令）。 */
    @Volatile private var settingsCtx: Context? = null

    /** 官方那两行的 controller（refresh 一下就能同步勾选态与追踪行显隐）。 */
    @Volatile private var officialSpatialController: Any? = null

    /** 官方开关该显示的勾选态：系统侧可判定就听官方的，否则按耳机端实际状态。 */
    private fun spatialOnForOfficial(): Boolean {
        val st = lastDcState ?: return false
        return AncProfileLib.spatialChecked(null, st.spatialOn)
    }

    /** 官方头部追踪该显示的勾选态：只有「全方位」档算开启。 */
    private fun trackingOnForOfficial(): Boolean {
        val st = lastDcState ?: return false
        return AncProfileLib.headTrackingOn(st.spatialUiMode)
    }

    /**
     * 官方那两行能不能露面 / 能不能点：耳机端（GAIA）就绪才行。
     *
     * 耳机断开或 GAIA 还没认到我们耳机时，点了也只会发出一条没人接的命令，
     * 所以直接不显示、也不可点；就绪后它们才出现。
     */
    private fun officialRowUsable(key: String?): Boolean {
        val st = lastDcState ?: return false
        if (!st.gaiaReady || !st.connected) return false
        return if (key == "head_tracking") st.spatialOn else true
    }

    /** 让官方 controller 重读一次状态，勾选态与追踪行的显隐就跟着我们喂的状态走。 */
    private fun refreshOfficialRows() {
        val ctrl = officialSpatialController ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { HookHelper.callMethod(ctrl, "refresh") }
            catch (th: Throwable) { Log.d(TAG, "official rows refresh failed: " + th) }
        }
    }

    /** 官方行上的操作转成耳机端命令（复用面板同一条通道）。 */
    private fun pushSpatialCommand(cmd: DeviceDetailsPanel.Command) {
        val ctx = settingsCtx
                ?: (HookHelper.callMethod(lastDetailFragment, "getContext") as? Context)
                ?: return
        try { sendDeviceCommand(ctx, cmd) } catch (th: Throwable) { Log.d(TAG, "push cmd failed: " + th) }
    }


    /** alpha2.38.10+: Settings 进程跨进程只读语言偏好（与 FastPairHookEntry.langZh 同源逻辑）。 */
    private fun langZh(ctx: Context): Boolean {
        return try {
            val cur = ctx.contentResolver.query(
                    android.net.Uri.parse("content://com.fxxkmoondrop.secret.prefs/lang"),
                    null, null, null, null)
            var m = 0
            if (cur != null) {
                try { if (cur.moveToFirst()) m = cur.getInt(cur.getColumnIndexOrThrow("_value")) } finally { cur.close() }
            }
            when (m) { 1 -> true; 2 -> false; else -> java.util.Locale.getDefault().language.startsWith("zh") }
        } catch (t: Throwable) {
            java.util.Locale.getDefault().language.startsWith("zh")
        }
    }


    /**
     * alpha2.39: 蓝牙设备详情页注入（仅 Settings 进程）。向 BluetoothDeviceDetailsFragment 的
     * PreferenceScreen 追加 Preference，并通过 hook onBindViewHolder 把该条目 itemView 渲染成
     * ControlPanel（降噪卡片 + 功能控制卡片）。不动主界面/现有注入/Moondrop App/构建脚本。
     */
    private fun hookDeviceDetailsPanel(cl: ClassLoader) {
        // 第 3 项：分类功能开关。用户可在设置里关掉本面板；默认开。
        if (!featEnabled(cl, "feat_detail_panel")) {
            xlog("hookDeviceDetailsPanel: disabled by setting")
            return
        }
        try {
            val prefCls = Class.forName("androidx.preference.Preference", true, cl)
            val bindM = prefCls.getDeclaredMethod("onBindViewHolder",
                Class.forName("androidx.preference.PreferenceViewHolder", true, cl))
            hook(bindM).intercept { chain ->
                val pref = chain.thisObject
                val key = runCatching { HookHelper.callMethod(pref, "getKey") as? String }.getOrNull()
                val holder0 = chain.args.getOrNull(0)
                val iv0 = runCatching {
                    HookHelper.getObjectField(holder0, "itemView") as? android.view.ViewGroup
                }.getOrNull()
                if (key != DeviceDetailsPanel.KEY) {
                    // 列表重排会把行视图回收给别的条目：在 super.onBindViewHolder 之前
                    // 摘掉残留面板并按原始可见性快照恢复子视图，不破坏原生 icon_frame / widget_frame 状态。
                    if (iv0 != null) {
                        runCatching {
                            iv0.findViewWithTag<android.view.View>("fxxk_device_panel")?.let { panel ->
                                iv0.removeView(panel)
                                val snapVis = origChildVisibility.remove(iv0)
                                for (ci in 0 until iv0.childCount) {
                                    val child = iv0.getChildAt(ci)
                                    child.visibility = if (snapVis != null && ci < snapVis.size) {
                                        snapVis[ci]
                                    } else {
                                        android.view.View.VISIBLE
                                    }
                                }
                            }
                        }.onFailure { th -> Log.d(TAG, "strip stale panel failed: $th") }
                    }
                    return@intercept chain.proceed()
                }
                val res = chain.proceed()
                try {
                    if (iv0 != null) {
                        if (!origChildVisibility.containsKey(iv0)) {
                            val visSnap = IntArray(iv0.childCount) { ci -> iv0.getChildAt(ci).visibility }
                            origChildVisibility[iv0] = visSnap
                        }
                        for (ci in 0 until iv0.childCount) {
                            val child = iv0.getChildAt(ci)
                            if (child.tag != "fxxk_device_panel") child.visibility = android.view.View.GONE
                        }
                        if (iv0.findViewWithTag<android.view.View>("fxxk_device_panel") == null) {
                            val ctx = iv0.context
                            val deviceName = deviceNameByPref[pref]
                            lateinit var panel: android.view.View
                            panel = DeviceDetailsPanel.buildView(ctx, deviceName) { cmd ->
                                sendDeviceCommand(ctx, cmd)
                                val st = fetchDcState(ctx, deviceName)
                                if (st != null) DeviceDetailsPanel.refresh(panel, st)
                            }
                            iv0.addView(panel, android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
                            val st0 = fetchDcState(ctx, deviceName)
                            if (st0 != null) DeviceDetailsPanel.refresh(panel, st0)
                            // alpha2.39: 跨进程自动刷新（推模式）。模块端状态变化 -> notifyChange -> 此处重新拉取并刷新。
                            panel.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                                private var observer: android.database.ContentObserver? = null
                                override fun onViewAttachedToWindow(v: android.view.View) {
                                    try {
                                        DeviceDetailsPanel.refreshFromLatest(v)
                                        val uri = android.net.Uri.parse(PrefsProvider.DC_CMD_URI)
                                        val ob = object : android.database.ContentObserver(
                                            android.os.Handler(android.os.Looper.getMainLooper())
                                        ) {
                                            override fun onChange(selfChange: Boolean) {
                                                try {
                                                    val st = fetchDcState(ctx, deviceName)
                                                    refreshOfficialRows()
                                                    if (st != null) {
                                                        val pageRoot = (HookHelper.callMethod(
                                                                lastDetailFragment, "getView") as? android.view.View)
                                                                ?.rootView ?: iv0.rootView
                                                        DeviceDetailsPanel.refreshAll(pageRoot, st)
                                                    }
                                                    applyControlSliceState(cl, ctx, lastDetailFragment)
                                                } catch (th: Throwable) { Log.e(TAG, "panel observer error", th) }
                                            }
                                        }
                                        observer = ob
                                        ctx.contentResolver.registerContentObserver(uri, false, ob)
                                    } catch (th: Throwable) { Log.e(TAG, "register observer error", th) }
                                }
                                override fun onViewDetachedFromWindow(v: android.view.View) {
                                    try {
                                        val ob = observer ?: return
                                        ctx.contentResolver.unregisterContentObserver(ob)
                                        observer = null
                                    } catch (th: Throwable) { Log.e(TAG, "unregister observer error", th) }
                                }
                            })
                        }
                    }
                } catch (th: Throwable) {
                    Log.e(TAG, "device panel bind error", th)
                }
                res
            }

            val fragCls = Class.forName("com.android.settings.dashboard.DashboardFragment", true, cl)
            val m = fragCls.getDeclaredMethod("onCreatePreferences", Bundle::class.java, String::class.java)
            hook(m).intercept { chain ->
                chain.proceed()
                try {
                    val thisObj = chain.thisObject
                    val devCls = Class.forName(CLS_BT_DEVICE_DETAILS, true, cl)
                    if (!devCls.isInstance(thisObj)) return@intercept HookGuard.nullSafe(chain)
                    val prefScreen = HookHelper.callMethod(thisObj, "getPreferenceScreen") ?: return@intercept HookGuard.nullSafe(chain)
                    if (HookHelper.callMethod(prefScreen, "findPreference", DeviceDetailsPanel.KEY) != null) return@intercept HookGuard.nullSafe(chain)
                    val context = HookHelper.callMethod(thisObj, "getContext") as? Context ?: return@intercept HookGuard.nullSafe(chain)
                    val pref = prefCls.getConstructor(Context::class.java).newInstance(context)
                    HookHelper.callMethod(pref, "setKey", DeviceDetailsPanel.KEY)
                    val deviceName = (HookHelper.callMethod(thisObj, "getDeviceName") as? String)
                        ?: run {
                            val cd = HookHelper.getObjectField(thisObj, "cachedDevice")
                            cd?.let { HookHelper.callMethod(it, "getName") as? String }
                        }
                    // alpha2.39: 只在 Moondrop 设备显示面板，其他蓝牙设备不注入
                    if (!isMoondropDevice(detailDevice(thisObj), deviceName)) return@intercept HookGuard.nullSafe(chain)
                    deviceNameByPref[pref] = deviceName ?: ""
                    val zh = langZh(context)
                    HookHelper.callMethod(pref, "setTitle", if (zh) "Moondrop 耳机控制" else "Moondrop Headset Control")
                    HookHelper.callMethod(pref, "setSummary", if (zh) "降噪 / 空间音频 / 增益 / 指示灯" else "ANC / spatial / gain / LED")
                    // 建视图之前先把「用自绘面板还是官方面板」告诉面板构建器
                    DeviceDetailsPanel.showAncRow = featEnabled(cl, "feat_detail_anc_selfdraw")
                    DeviceDetailsPanel.hideWindRow = false
                    HookHelper.callMethod(prefScreen, "addPreference", pref)
                    xlog("device details panel injected")
                } catch (th: Throwable) {
                    xlog("device details inject error: " + th)
                }
            }
            // 官方蓝牙详情页每次重排后（Android 12-15 updatePreferenceOrder / Android 16-17 constructLayout），
            // 在主线程下一帧应用展示/锚点逻辑。
            try {
                val cfgCls = DexKitLocator.resolveWithFallbackAndRelease(
                    cl,
                    DexKitLocator.BT_CONFIG_FRAG,
                    "com.android.settings.bluetooth.BluetoothDetailsConfigurableFragment",
                )
                for (methodName in listOf("updatePreferenceOrder", "constructLayout")) {
                    val targets = cfgCls.declaredMethods.filter { it.name == methodName }
                    for (layoutM in targets) {
                        hook(layoutM).intercept { chain ->
                            val r = chain.proceed()
                            try {
                                val thisObj = chain.thisObject
                                if (isMoondropDevice(detailDevice(thisObj), detailDeviceName(thisObj)) &&
                                    !isLoadingTransitionState(thisObj)
                                ) {
                                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                                        try { showOfficialExtras(cl, thisObj) }
                                        catch (th: Throwable) { Log.e(TAG, "detail extras error", th) }
                                    }
                                }
                            } catch (th: Throwable) { Log.e(TAG, "detail extras error", th) }
                            r
                        }
                        xlog("hookDeviceDetailsPanel: $methodName hooked")
                    }
                }
            } catch (th: Throwable) {
                xlog("updatePreferenceOrder/constructLayout hook failed: $th")
            }
            // 官方那两行就是我们的开关本体：点完让官方 controller 重读一次状态（它会来问我们
            // 耳机端的实际状态），官方那个开关的勾选态与头部追踪行才会立刻跟上。
            try {
                val spCls = Class.forName(
                        "com.android.settings.bluetooth.BluetoothDetailsSpatialAudioController", false, cl)
                val clickM = spCls.declaredMethods.firstOrNull { it.name == "onPreferenceClick" }
                if (clickM != null) {
                    hook(clickM).intercept { chain ->
                        val usable = try {
                            // 他牌耳机（系统原生就支持空间音频的那些）的点击原样交还官方，
                            // 否则会被我们下面那句当成「没就绪」直接吞掉，开关点了没反应。
                            if (officialTakeoverAddr == null) return@intercept chain.proceed()
                            val key = HookHelper.callMethod(chain.args.getOrNull(0), "getKey") as? String
                            officialRowUsable(key)
                        } catch (_: Throwable) {
                            true
                        }
                        if (!usable) return@intercept false
                        val r = chain.proceed()
                        try {
                            val frag = lastDetailFragment
                            if (frag != null) {
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    try {
                                        // 官方自己那套系统读写在本机没有效果，勾选态由我们喂，
                                        // 所以点完让它重读一次，行的状态立刻对齐耳机端。
                                        officialSpatialController = chain.thisObject
                                        refreshOfficialRows()
                                        val ctx = HookHelper.callMethod(frag, "getContext") as? Context
                                        val st = if (ctx != null) fetchDcState(ctx, detailDeviceName(frag)) else null
                                        if (ctx != null && st != null) {
                                            val pageRoot = (HookHelper.callMethod(frag, "getView")
                                                    as? android.view.View)?.rootView
                                            DeviceDetailsPanel.refreshAll(pageRoot, st)
                                        }
                                    } catch (th: Throwable) { Log.d(TAG, "official spatial refresh failed: $th") }
                                }
                            }
                        } catch (th: Throwable) { Log.d(TAG, "official spatial click sync failed: $th") }
                        r
                    }
                    xlog("hookDeviceDetailsPanel: official spatial audio click hooked")
                }
            } catch (th: Throwable) { xlog("official spatial hook failed: $th") }
            hookOfficialSpatialRows(cl)
            hookOfficialRowGating(cl)
            xlog("hookDeviceDetailsPanel: BluetoothDeviceDetailsFragment hooked")
        } catch (th: Throwable) {
            xlog("hookDeviceDetailsPanel failed: $th")
        }
    }

    private fun hasNativeDeviceSettings(cl: ClassLoader): Boolean = runCatching {
        Class.forName(
            "com.android.settingslib.bluetooth.devicesettings.data.repository.DeviceSettingServiceConnection",
            false,
            cl,
        )
        true
    }.getOrDefault(false)

    private fun isLoadingTransitionState(thisObj: Any?): Boolean = runCatching {
        val screen = HookHelper.callMethod(thisObj, "getPreferenceScreen") ?: return false
        val loading = HookHelper.callMethod(screen, "findPreference", KEY_LOADING) ?: return false
        val parent = HookHelper.callMethod(loading, "getParent")
        val visible = HookHelper.callMethod(loading, "isVisible") as? Boolean == true
        parent === screen && visible
    }.getOrDefault(false)

    private fun isNativeAncMounted(screen: Any?): Boolean {
        if (screen == null) return false
        for (key in arrayOf(KEY_DEVICE_SETTING_ANC, KEY_DEVICE_SETTING_ANC_CHAINED)) {
            val pref = runCatching { HookHelper.callMethod(screen, "findPreference", key) }.getOrNull()
            if (pref != null) {
                val visible = runCatching { HookHelper.callMethod(pref, "isVisible") as? Boolean }.getOrNull()
                if (visible != false) return true
            }
        }
        return false
    }

    private fun showOfficialExtras(cl: ClassLoader, thisObj: Any?) {
        if (isLoadingTransitionState(thisObj)) return
        val cat = HookHelper.callMethod(thisObj, "getInvisiblePrefCategory")
        lastDetailFragment = thisObj
        val ctx = HookHelper.callMethod(thisObj, "getContext") as? Context
        if (ctx != null) {
            settingsCtx = ctx.applicationContext ?: ctx
            ensureMetadataWatch(ctx)
            fetchDcState(ctx, detailDeviceName(thisObj))
            refreshOfficialRows()
        }
        val screenObj = HookHelper.callMethod(thisObj, "getPreferenceScreen")
        val selfDrawPanel = featEnabled(cl, "feat_detail_anc_selfdraw")
        val nativeSupported = hasNativeDeviceSettings(cl)

        when {
            selfDrawPanel -> {
                SliceControllerBridge.stop()
                DeviceDetailsPanel.showAncRow = true
                DeviceDetailsPanel.hideWindRow = false
                Log.i(TAG, "sliceDisabled: user chose self-drawn panel")
            }
            nativeSupported -> {
                SliceControllerBridge.stop()
                DeviceDetailsPanel.showAncRow = false
                val st = lastDcState
                val exposed = if (st != null) {
                    DeviceSettingsCore.resolveExposedAncModes(
                        modes = st.modes,
                        showWind = st.showWind,
                        deviceName = detailDeviceName(thisObj),
                        ready = st.gaiaReady,
                    )
                } else emptyList()
                val mountedNow = isNativeAncMounted(screenObj)
                DeviceDetailsPanel.hideWindRow = mountedNow && (3 in exposed)
                if (!mountedNow && ctx != null) {
                    val ui = android.os.Handler(android.os.Looper.getMainLooper())
                    for (delayMs in longArrayOf(400L, 1200L)) {
                        ui.postDelayed({
                            try {
                                if (lastDetailFragment !== thisObj) return@postDelayed
                                val scr = HookHelper.callMethod(thisObj, "getPreferenceScreen")
                                if (isNativeAncMounted(scr)) {
                                    val curSt = lastDcState
                                    val exp = if (curSt != null) {
                                        DeviceSettingsCore.resolveExposedAncModes(
                                            curSt.modes, curSt.showWind, detailDeviceName(thisObj), curSt.gaiaReady
                                        )
                                    } else emptyList()
                                    DeviceDetailsPanel.hideWindRow = (3 in exp)
                                    applyControlSliceState(cl, ctx, thisObj)
                                    return@postDelayed
                                }
                                val curSt = fetchDcState(ctx, detailDeviceName(thisObj))
                                if (curSt != null && curSt.connected) {
                                    val exp = DeviceSettingsCore.resolveExposedAncModes(
                                        curSt.modes, curSt.showWind, detailDeviceName(thisObj), curSt.gaiaReady
                                    )
                                    if (exp.size >= 2) {
                                        Log.w(TAG, "native 1001 unmounted after ${delayMs}ms -> fallback self-drawn ANC")
                                        DeviceDetailsPanel.showAncRow = true
                                        DeviceDetailsPanel.hideWindRow = false
                                        val pageRoot = (HookHelper.callMethod(thisObj, "getView") as? android.view.View)?.rootView
                                        DeviceDetailsPanel.refreshAll(pageRoot, curSt)
                                        applyControlSliceState(cl, ctx, thisObj)
                                    }
                                }
                            } catch (t: Throwable) {
                                Log.d(TAG, "native fallback check error: $t")
                            }
                        }, delayMs)
                    }
                }
            }
            else -> {
                DeviceDetailsPanel.showAncRow = false
                DeviceDetailsPanel.hideWindRow = false
                val devAddr = addressOf(detailDevice(thisObj))
                val synthGms = if (devAddr != null && ctx != null) android.net.Uri.parse(
                    "content://com.google.android.gms.nearby.fastpair/hearable_control?address=" +
                            devAddr + "&view_width=" + ctx.resources.displayMetrics.widthPixels) else null
                val gmsUri = controlSliceUri(cl, ctx, detailDevice(thisObj)) ?: synthGms
                val useGms = gmsUri != null && ctx != null && sliceHasContent(ctx, gmsUri)
                val devName = detailDeviceName(thisObj)
                val uri = if (useGms) gmsUri else
                    (if (devAddr != null) android.net.Uri.parse(
                            HearableSliceProvider.uriFor(devAddr, devName).toString() +
                                    "&v=" + System.currentTimeMillis()) else null)
                Log.i(TAG, "sliceChoose: gms=" + (gmsUri != null) + " useGms=" + useGms +
                        " own=" + (!useGms) + " uri=" + uri)
                if (uri != null && ctx != null && screenObj != null) {
                    val okSelf = sliceHasContent(ctx, uri)
                    Log.i(TAG, "sliceSelfTest: uri=" + uri + " content=" + okSelf)
                    SliceControllerBridge.installOnChangedGuard(this, cl)
                    val outcome = SliceControllerBridge.attach(cl, ctx, screenObj, cat, KEY_SLICE_CONTROL, uri)
                    sourceSliceAttached = outcome == SliceControllerBridge.BindOutcome.BOUND
                }
            }
        }

        applyControlSliceState(cl, ctx, thisObj)
        watchDetailState(cl, ctx, thisObj)
        if (!nativeSupported && cat != null && hasVisibleChild(cat)) {
            HookHelper.callMethod(cat, "setVisible", true)
            showGroupsWithVisibleChild(cl, cat)
            val hostView = HookHelper.callMethod(thisObj, "getView") as? android.view.View
            repairListOrder(hostView)
            val ui = android.os.Handler(android.os.Looper.getMainLooper())
            ui.postDelayed({ repairListOrder(hostView) }, 400)
            ui.postDelayed({ repairListOrder(hostView) }, 1200)
        }
    }

    /** 最近一次渲染详情页的 fragment（状态推送到达时用它重新判可见性）。 */
    @Volatile private var lastDetailFragment: Any? = null

    /** 详情页那一级的跨进程状态观察者（面板隐藏时也生效），只保留最新一条。 */
    @Volatile private var lastDetailObserver: android.database.ContentObserver? = null
    @Volatile private var lastDetailObserverCtx: Context? = null

    /** 详情页那一级的蓝牙状态广播接收（适配器开关 / 设备链路断开）。 */
    @Volatile private var lastBtReceiver: android.content.BroadcastReceiver? = null
    @Volatile private var lastBtReceiverCtx: Context? = null

    private fun applyControlSliceState(cl: ClassLoader, ctx: Context?, thisObj: Any?) {
        if (ctx == null || thisObj == null) return
        if (isLoadingTransitionState(thisObj)) return
        try {
            val screen = HookHelper.callMethod(thisObj, "getPreferenceScreen") ?: return
            val nativeSupported = hasNativeDeviceSettings(cl)
            val hasSlice = if (nativeSupported) false else controlSliceUri(cl, ctx, detailDevice(thisObj)) != null
            val st = fetchDcState(ctx, detailDeviceName(thisObj))
            val connected = st?.connected == true
            val ready = st?.gaiaReady == true
            val cat = HookHelper.callMethod(thisObj, "getInvisiblePrefCategory")
            val slicePref = if (nativeSupported) null else HookHelper.callMethod(screen, "findPreference", KEY_SLICE_CONTROL)
            val loading = if (nativeSupported) null else HookHelper.callMethod(screen, "findPreference", KEY_LOADING)
            val panelPref = HookHelper.callMethod(screen, "findPreference", DeviceDetailsPanel.KEY)

            val vis = DetailRows.visibility(hasSlice, connected, ready, nativeSupported = nativeSupported)
            val nativeMounted = nativeSupported && isNativeAncMounted(screen)
            if (nativeMounted && !DeviceDetailsPanel.showAncRow && st != null) {
                val exp = DeviceSettingsCore.resolveExposedAncModes(
                    st.modes, st.showWind, detailDeviceName(thisObj), st.gaiaReady
                )
                DeviceDetailsPanel.hideWindRow = (3 in exp)
            } else if (!nativeMounted || DeviceDetailsPanel.showAncRow) {
                DeviceDetailsPanel.hideWindRow = false
            }

            val pageRoot = (HookHelper.callMethod(thisObj, "getView") as? android.view.View)?.rootView
            val panelView = pageRoot?.findViewWithTag<android.view.View>("fxxk_device_panel")
            if (st != null && panelView != null) {
                DeviceDetailsPanel.refresh(panelView, st)
            }
            val panelHasContent = if (nativeMounted && !DeviceDetailsPanel.showAncRow) {
                if (st == null || !connected) false
                else if (panelView != null) DeviceDetailsPanel.hasVisibleContent(panelView)
                else {
                    val prof = AncProfileLib.resolveDc(detailDeviceName(thisObj))
                    prof.hasGain || prof.hasLed || st.ldacState in 0..1 || st.lhdcState in 0..1 || st.lc3State in 0..1
                }
            } else true
            val effectivePanelVis = vis.panel && panelHasContent

            if (!nativeSupported) {
                for ((pref, visible) in listOf(
                        slicePref to vis.slice,
                        loading to vis.loading)) {
                    if (pref == null) continue
                    if (visible && HookHelper.callMethod(pref, "getParent") !== screen) {
                        if (cat != null && HookHelper.callMethod(pref, "getParent") === cat) {
                            HookHelper.callMethod(cat, "removePreference", pref)
                        }
                        HookHelper.callMethod(screen, "addPreference", pref)
                    }
                    HookHelper.callMethod(pref, "setVisible", visible)
                }
                try {
                    val sliceCat = HookHelper.callMethod(screen, "findPreference", "bt_device_slice_category")
                    if (sliceCat != null) {
                        HookHelper.callMethod(sliceCat, "setVisible", hasSlice || sourceSliceAttached)
                    }
                } catch (t: Throwable) { Log.e(TAG, "sliceCategory fail", t) }
            }

            if (panelPref != null) {
                val panelParent = HookHelper.callMethod(panelPref, "getParent")
                val parentKey = runCatching { HookHelper.callMethod(panelParent, "getKey") as? String }.getOrNull()
                if (effectivePanelVis && panelParent !== screen && parentKey?.startsWith("GENERATED_CATEGORY_") != true) {
                    if (cat != null && panelParent === cat) {
                        HookHelper.callMethod(cat, "removePreference", panelPref)
                        HookHelper.callMethod(screen, "addPreference", panelPref)
                    }
                }
                HookHelper.callMethod(panelPref, "setVisible", effectivePanelVis)
            }

            placeOurRows(screen, nativeSupported)
        } catch (th: Throwable) { Log.e(TAG, "applyControlSliceState failed", th) }
    }

    /**
     * 在详情页 fragment 层面盯住模块进程的状态推送。
     *
     * 面板行自己那条观察者只在「面板可见」时才会注册；耳机没连上时面板是隐藏的，
     * 就没人盯着状态了 —— 连上之后页面会一直停在隐藏状态，得重开才恢复。
     * 这里挂一条与页面同级的观察者补上，页面重建时先摘掉上一条，避免重复注册。
     */
    private fun watchDetailState(cl: ClassLoader, ctx: Context?, thisObj: Any?) {
        if (ctx == null || thisObj == null) return
        try {
            clearDetailWatch()
            val ob = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    try { applyControlSliceState(cl, ctx, thisObj) }
                    catch (th: Throwable) { Log.e(TAG, "detail state observer error", th) }
                }
            }
            ctx.contentResolver.registerContentObserver(
                    android.net.Uri.parse(PrefsProvider.DC_CMD_URI), false, ob)
            lastDetailObserver = ob
            lastDetailObserverCtx = ctx.applicationContext

            // 耳机断开时模块进程不一定会推送状态（适配器被关掉时连断连回调都收不到），
            // 所以这里自己听系统的蓝牙广播补一刀：适配器开关、设备链路断开都重算一次可见性。
            clearBtWatch()
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    try { applyControlSliceState(cl, ctx, thisObj) }
                    catch (th: Throwable) { Log.e(TAG, "detail bt broadcast error", th) }
                }
            }
            val filter = android.content.IntentFilter().apply {
                addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            val appCtx = ctx.applicationContext ?: ctx
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appCtx.registerReceiver(receiver, filter)
            }
            lastBtReceiver = receiver
            lastBtReceiverCtx = appCtx
        } catch (th: Throwable) { Log.e(TAG, "watchDetailState failed", th) }
    }

    private fun placeOurRows(screen: Any?, nativeSupported: Boolean = false) {
        if (screen == null) return
        try {
            val anchor = HookHelper.callMethod(screen, "findPreference", KEY_DEVICE_SETTING_ANC_CHAINED)
                ?: HookHelper.callMethod(screen, "findPreference", KEY_DEVICE_SETTING_ANC)
                ?: HookHelper.callMethod(screen, "findPreference", KEY_ANCHOR_ROWS)
                ?: return
            val base = (HookHelper.callMethod(anchor, "getOrder") as? Int) ?: return
            var next = base + 1
            val keys = if (nativeSupported) {
                listOf(DeviceDetailsPanel.KEY)
            } else {
                listOf(KEY_SLICE_CONTROL, KEY_LOADING, DeviceDetailsPanel.KEY)
            }
            for (key in keys) {
                val pref = HookHelper.callMethod(screen, "findPreference", key) ?: continue
                val parent = HookHelper.callMethod(pref, "getParent")
                val parentKey = runCatching { HookHelper.callMethod(parent, "getKey") as? String }.getOrNull()
                if (parentKey?.startsWith("GENERATED_CATEGORY_") == true) {
                    continue
                }
                if (parent !== screen) {
                    if (parent != null) HookHelper.callMethod(parent, "removePreference", pref)
                    HookHelper.callMethod(pref, "setOrder", next)
                    HookHelper.callMethod(screen, "addPreference", pref)
                } else {
                    HookHelper.callMethod(pref, "setOrder", next)
                }
                next++
            }
        } catch (th: Throwable) { Log.d(TAG, "placeOurRows failed: $th") }
    }

    /** 摘掉详情页那一级的蓝牙广播接收。 */
    private fun clearBtWatch() {
        val r = lastBtReceiver ?: return
        try { lastBtReceiverCtx?.unregisterReceiver(r) } catch (_: Throwable) {}
        lastBtReceiver = null
        lastBtReceiverCtx = null
    }

    /** 摘掉详情页那一级的状态观察者与蓝牙广播（页面销毁 / 重新挂之前调用）。 */
    private fun clearDetailWatch() {
        clearBtWatch()
        val ob = lastDetailObserver ?: return
        try { lastDetailObserverCtx?.contentResolver?.unregisterContentObserver(ob) } catch (_: Throwable) {}
        lastDetailObserver = null
        lastDetailObserverCtx = null
    }

    /** 让详情页列表重新布局一次，回收官方重排留下的残留行（不动适配器）。 */
    private fun repairListOrder(view: android.view.View?) {
        try {
            val rv = findRecyclerById(view) ?: return
            rv.requestLayout()
            Log.d(TAG, "list relayout n=" + rv.childCount)
        } catch (th: Throwable) { Log.d(TAG, "repairListOrder failed: " + th) }
    }

    /**
     * 递归把「自己有可见子项、但自己被藏了」的分组显示出来。
     *
     * 官方把子项藏进分组的同时也会把分组自身设为不可见（实时字幕所在的「相关工具」就是这样），
     * 只显示最外层分类的话这些行仍然出不来。判断只看官方自己的可见性，不指定任何具体项。
     */
    private fun showGroupsWithVisibleChild(cl: ClassLoader, group: Any?) {
        val groupCls = try {
            Class.forName("androidx.preference.PreferenceGroup", true, cl)
        } catch (th: Throwable) { return }
        val n = (HookHelper.callMethod(group, "getPreferenceCount") as? Int) ?: return
        for (i in 0 until n) {
            val child = HookHelper.callMethod(group, "getPreference", i) ?: continue
            if (!groupCls.isInstance(child)) continue
            if (!hasVisibleChild(child)) continue
            HookHelper.callMethod(child, "setVisible", true)
            showGroupsWithVisibleChild(cl, child)
        }
    }

    /** 按 id 找详情页那一个 RecyclerView，避免抓到切片内部的列表。 */
    private fun findRecyclerById(root: android.view.View?): android.view.ViewGroup? {
        val v = root ?: return null
        if (v is android.view.ViewGroup) {
            val id = v.id
            if (id != -1) {
                try {
                    if (v.resources.getResourceEntryName(id) == "recycler_view") return v
                } catch (_: Throwable) {}
            }
            for (i in 0 until v.childCount) findRecyclerById(v.getChildAt(i))?.let { return it }
        }
        return null
    }

    /** 这个 PreferenceGroup 是否已有可见子项。 */
    private fun hasVisibleChild(group: Any?): Boolean {
        val n = (HookHelper.callMethod(group, "getPreferenceCount") as? Int) ?: return false
        for (i in 0 until n) {
            val c = HookHelper.callMethod(group, "getPreference", i) ?: continue
            if (HookHelper.callMethod(c, "isVisible") == true) return true
        }
        return false
    }

    /**
     * 设备元数据里的「耳机控制」切片地址。
     *
     * 元数据里的 `view_width` 是空的，GMS 对空宽度直接返回空切片；这里用本机屏幕宽度补齐
     * （实测 view_width=屏幕宽度时才拿到内容），地址本身仍来自设备元数据，不写死。
     */
    private fun controlSliceUri(cl: ClassLoader, ctx: Context?, device: Any?): android.net.Uri? {
        if (ctx == null || device == null) return null
        return try {
            val bt = DexKitLocator.resolveWithFallbackAndRelease(
                cl,
                DexKitLocator.BT_UTILS,
                "com.android.settingslib.bluetooth.BluetoothUtils",
            )
            val raw = HookHelper.callStaticMethod(bt, "getFastPairCustomizedField", device,
                    "HEARABLE_CONTROL_SLICE_WITH_WIDTH") as? String
            if (raw.isNullOrEmpty()) return null
            val w = ctx.resources.displayMetrics.widthPixels
            android.net.Uri.parse(raw.replace("view_width=", "view_width=$w"))
        } catch (th: Throwable) {
            Log.d(TAG, "controlSliceUri failed: $th")
            null
        }
    }

    /** 是否已经挂上过切片（官方的或我们自己的），用于让承载分类显形 */
    @Volatile
    private var sourceSliceAttached = false

    /**
     * 直接 hook Settings / SystemUI 进程里的 SliceManager.bindSlice：
     * GMS 的 provider 不肯为这台设备返回 hearable_control 内容（实测只响应 /scan），
     * 与其绕 provider，不如在「取切片」这一步就地替换成我们构建的 Slice。
     * 只对 GMS 的 hearable_control URI 且设备是水月雨生效，其它 URI 原样返回。
     */
    private fun hookSliceManager() {
        runCatching {
            val smCls = Class.forName("android.app.slice.SliceManager")
            val targets = smCls.declaredMethods.filter { it.name == "bindSlice" }
            if (targets.isEmpty()) { Log.i(TAG, "hookSliceManager: no bindSlice"); return }
            var n = 0
            for (m in targets) runCatching {
                m.isAccessible = true
                hook(m).intercept { chain ->
                    val uri = chain.args.getOrNull(0) as? android.net.Uri
                    val ctx = settingsCtx ?: runCatching {
                        val f = chain.thisObject!!.javaClass.getDeclaredField("mContext")
                        f.isAccessible = true
                        f.get(chain.thisObject) as? Context
                    }.getOrNull() ?: currentAppContext()
                    val eligible = ctx != null && uri != null &&
                        HearableSliceProvider.isHostUri(uri.scheme, uri.authority, uri.path) &&
                        runCatching {
                            HookIpc.enforceCaller(ctx, allowSettings = true, allowSystemUi = true)
                        }.isSuccess
                    val res = chain.proceed()
                    if (!eligible) return@intercept res
                    val hasContent = res != null && runCatching {
                        (res.javaClass.getMethod("getItems").invoke(res) as? List<*>)?.isNotEmpty() == true
                    }.getOrDefault(false)
                    if (hasContent) return@intercept res
                    runCatching { HearableSliceProvider.buildFor(ctx, uri) }.getOrNull() ?: res
                }
                n++
            }.onFailure { Log.d(TAG, "hookSliceManager one fail: " + it) }
            Log.i(TAG, "hookSliceManager: hooked " + n + "/" + targets.size)
        }.onFailure { Log.e(TAG, "hookSliceManager fail", it) }
    }

    /** 探测某个 slice URI 是否能 bind 出内容（系统 SliceManager，反射以绕过隐藏 API）。 */
    private fun sliceHasContent(ctx: Context, uri: android.net.Uri): Boolean = try {
        val smCls = Class.forName("android.app.slice.SliceManager")
        val sm = runCatching { ctx.getSystemService("slice") }.getOrNull()
        val bind = smCls.declaredMethods.firstOrNull {
            it.name == "bindSlice" && it.parameterTypes.size == 2
        }?.apply { isAccessible = true }
        val slice = if (sm != null && bind != null)
            bind.invoke(sm, uri, java.util.Collections.emptySet<Any>()) else null
        val items = slice?.javaClass?.getMethod("getItems")?.invoke(slice) as? List<*>
        (items?.size ?: 0) > 0
    } catch (_: Throwable) { false }

    /** 详情页设备的蓝牙地址 */
    private fun addressOf(device: Any?): String? = try {
        HookHelper.callMethod(device, "getAddress") as? String
    } catch (_: Throwable) { null }

    /**
     * 把「耳机控制」切片挂到 SlicePreference 上，走官方同一套流程：
     * 控制器 setSliceUri -> displayPreference -> onStart。
     */
    private fun attachControlSlice(cl: ClassLoader, ctx: Context?, screen: Any?, uri: android.net.Uri) {
        if (ctx == null || screen == null) return
        try {
            val ctrl = Class.forName("com.android.settings.slices.SlicePreferenceController", true, cl)
                    .getConstructor(Context::class.java, String::class.java)
                    .newInstance(ctx, KEY_SLICE_CONTROL)
            HookHelper.callMethod(ctrl, "setSliceUri", uri)
            HookHelper.callMethod(ctrl, "displayPreference", screen)
            HookHelper.callMethod(ctrl, "onStart")
            sourceSliceAttached = true
            Log.i(TAG, "control slice attached: $uri")
            // 诊断：1.5s 后直接问一次这个 slice，看 GMS 到底有没有返回内容。
            // 「行 visible=true 但界面上是空的」= 切片本身没内容，不是我们藏掉的。
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                try {
                    // Slice URI 不支持普通 content query（必然返回 null），要按官方方式 bindSlice。
                    // 编译期 stub 里没有 SliceManager.getInstance，走反射。
                    val smCls = Class.forName("android.app.slice.SliceManager")
                    // 隐藏 API 会伪装成 NoSuchMethod：getDeclaredMethod + setAccessible 再试一次
                    fun declared(name: String, vararg types: Class<*>): java.lang.reflect.Method? =
                        try { smCls.getDeclaredMethod(name, *types).apply { isAccessible = true } }
                        catch (_: Throwable) { null }
                    val getInstance = declared("getInstance", Context::class.java)
                    // getInstance 在 UWU 上不存在 -> 试 getSystemService("slice") 拿实例
                    val sm = if (getInstance != null) getInstance.invoke(null, ctx)
                             else runCatching { ctx.getSystemService("slice") }.getOrNull()
                    val bind = declared("bindSlice", android.net.Uri::class.java, java.util.Set::class.java)
                    var items = -3
                    if (sm != null && bind != null) {
                        val slice = bind.invoke(sm, uri, java.util.Collections.emptySet<Any>())
                        if (slice != null) {
                            val gi = slice.javaClass.getMethod("getItems")
                            items = (gi.invoke(slice) as? List<*>)?.size ?: -2
                        } else items = -4
                    }
                    Log.i(TAG, "sliceProbe: items=" + items + " getInstance=" + (getInstance != null) +
                            " bindSlice=" + (bind != null) + " uri=" + uri)
                } catch (t: Throwable) {
                    Log.e(TAG, "sliceProbe failed", t)
                }
            }, 1500L)
        } catch (th: Throwable) { Log.e(TAG, "attachControlSlice failed", th) }
    }

    /** 详情页当前的 BluetoothDevice（cachedDevice.getDevice）。 */
    private fun detailDevice(thisObj: Any?): Any? =
            HookHelper.callMethod(HookHelper.getObjectField(thisObj, "cachedDevice"), "getDevice")

    /** 详情页当前的设备名（先用官方 getDeviceName，退回 cachedDevice.getName）。 */
    private fun detailDeviceName(thisObj: Any?): String? {
        val n = HookHelper.callMethod(thisObj, "getDeviceName") as? String
        if (!n.isNullOrEmpty()) return n
        return HookHelper.callMethod(HookHelper.getObjectField(thisObj, "cachedDevice"), "getName") as? String
    }

    /**
     * 别让 ROM 把耳机详情页的官方档位行藏掉（对本机表现为隐藏 通话音频 / 媒体音频 / HD 音频）。
     *
     * 官方隐藏名单有两个来源，都是官方 API，我们只是对 Moondrop 设备不去填：
     * 1) BluetoothFeatureProvider.getInvisibleProfilePreferenceKeys（ROM 侧额外名单，参数里就带设备）；
     * 2) BluetoothDetailsProfilesController.setInvisibleProfiles（来自设备设置配置的 INVISIBLE_PROFILES）。
     * 行的可见性仍由官方自己的判断决定 —— 例如「HD 音频」只在 A2DP 可用且设备报告支持可选编解码器时出现，
     * 也就是连接着才会有，我们不另立规则。
     */
    private fun hookDetailProfileVisibility(cl: ClassLoader) {
        try {
            val implCls = Class.forName("com.android.settings.bluetooth.BluetoothFeatureProviderImpl", true, cl)
            val devCls = Class.forName("android.bluetooth.BluetoothDevice", true, cl)
            val m = implCls.getDeclaredMethod("getInvisibleProfilePreferenceKeys", Context::class.java, devCls)
            hook(m).intercept { chain ->
                try {
                    val dev = chain.args.getOrNull(1)
                    val name = HookHelper.callMethod(dev, "getName") as? String
                    if (AncProfileLib.isMoondrop(name)) {
                        return@intercept HookGuard.safe(chain, java.util.Collections.emptySet<String>())
                    }
                } catch (_: Throwable) { }
                chain.proceed()
            }
            xlog("hookDetailProfileVisibility: provider hooked")
        } catch (th: Throwable) {
            xlog("hookDetailProfileVisibility provider failed: $th")
        }
        try {
            val ctrlCls = Class.forName("com.android.settings.bluetooth.BluetoothDetailsProfilesController", true, cl)
            val m = ctrlCls.getDeclaredMethod("setInvisibleProfiles", List::class.java)
            hook(m).intercept { chain ->
                try {
                    val name = HookHelper.callMethod(
                            HookHelper.getObjectField(chain.thisObject, "mCachedDevice"), "getName") as? String
                    if (AncProfileLib.isMoondrop(name)) {
                        return@intercept HookGuard.safe(chain, null)
                    }
                } catch (_: Throwable) { }
                chain.proceed()
            }
            xlog("hookDetailProfileVisibility: profiles controller hooked")
        } catch (th: Throwable) {
            xlog("hookDetailProfileVisibility controller failed: $th")
        }
    }

    /**
     * alpha2.39: 设备详情页控件命令下发。Settings 进程无法直接调用模块进程的
     * AncBridge/DeviceControlBridge，故通过 PrefsProvider (`dc_cmd`) 桥接到模块进程处理。
     */
    private fun sendDeviceCommand(ctx: Context, cmd: DeviceDetailsPanel.Command) {
        try {
            val b = android.net.Uri.parse("content://com.fxxkmoondrop.secret.prefs/dc_cmd").buildUpon()
            when (cmd) {
                is DeviceDetailsPanel.Command.SetAncMode -> {
                    b.appendQueryParameter("action", "set_anc")
                    b.appendQueryParameter("mode", cmd.mode.toString())
                }
                is DeviceDetailsPanel.Command.SetSpatialEnabled -> {
                    b.appendQueryParameter("action", "set_spatial")
                    b.appendQueryParameter("enabled", cmd.enabled.toString())
                }
                is DeviceDetailsPanel.Command.SetTrackingMode -> {
                    b.appendQueryParameter("action", "set_tracking")
                    b.appendQueryParameter("mode", cmd.mode.toString())
                }
                is DeviceDetailsPanel.Command.SetGain -> {
                    b.appendQueryParameter("action", "set_gain")
                    b.appendQueryParameter("level", cmd.level.toString())
                }
                is DeviceDetailsPanel.Command.SetLed -> {
                    b.appendQueryParameter("action", "set_led")
                    b.appendQueryParameter("state", cmd.state.toString())
                }
                is DeviceDetailsPanel.Command.SetLdacEnabled -> {
                    b.appendQueryParameter("action", "set_ldac")
                    b.appendQueryParameter("enabled", cmd.enabled.toString())
                    b.appendQueryParameter("generation", cmd.generation.toString())
                }
                is DeviceDetailsPanel.Command.SetCodecEnabled -> {
                    b.appendQueryParameter("action", "set_codec")
                    b.appendQueryParameter("codec", cmd.codec.toString())
                    b.appendQueryParameter("enabled", cmd.enabled.toString())
                    b.appendQueryParameter("generation", cmd.generation.toString())
                }
            }
            ctx.contentResolver.query(b.build(), null, null, null, null)?.close()
            Log.d(TAG, "device command sent: ${cmd::class.simpleName}")
        } catch (th: Throwable) {
            Log.e(TAG, "sendDeviceCommand error", th)
        }
    }

    /** 读取模块进程当前 DC/ANC 状态（跨进程，走 PrefsProvider.dc_cmd）。 */
    /**
     * 第 3 项：读取设置页里的 `feat_*` 分类开关（跨进程读 App 的 SP）。
     * 读不到时返回 true（保守：保持既有行为，不因读取失败而静默停用功能）。
     */
    private fun featEnabled(cl: ClassLoader, key: String): Boolean {
        return try {
            val app = HookHelper.callStaticMethod(
                    Class.forName("android.app.ActivityThread", true, cl), "currentApplication")
            val ctx = app as? Context ?: return true
            val cur = ctx.contentResolver.query(
                    android.net.Uri.parse("content://com.fxxkmoondrop.secret.prefs/" + key),
                    null, null, null, null) ?: return true
            cur.use {
                if (it.moveToFirst()) it.getInt(it.getColumnIndexOrThrow("_value")) == 1 else true
            }
        } catch (t: Throwable) {
            true
        }
    }

    private fun fetchDcState(ctx: Context, deviceName: String?): ControlPanel.State? {
        try {
            val b = android.net.Uri.parse("content://com.fxxkmoondrop.secret.prefs/dc_cmd")
                .buildUpon().appendQueryParameter("action", "fetch")
            val cur = ctx.contentResolver.query(b.build(), null, null, null, null) ?: return null
            var anc = 0; var spatial = 0; var headTracking = -1; var gain = 0; var led = 0
            var ldac = -1; var lhdc = -1; var lc3 = -1; var connected = 0
            var gaia = 0; var modes = IntArray(0); var showWind = true
            var ldacPending = false; var pendingCodec = -1; var generation = 0L
            cur.use {
                while (it.moveToNext()) {
                    val k = it.getString(0)
                    if (k == "generation") {
                        generation = it.getLong(1)
                        continue
                    }
                    if (k == "modes") {
                        // 第 1 项：设备实际支持的档位（逗号分隔）；空串 = 能力未知
                        modes = it.getString(1)?.split(',')
                                ?.mapNotNull { x -> x.trim().toIntOrNull() }?.toIntArray() ?: IntArray(0)
                        continue
                    }
                    val v = it.getInt(1)
                    when (k) {
                        "anc" -> anc = v
                        "spatial" -> spatial = v
                        "headTracking" -> headTracking = v
                        "gain" -> gain = v
                        "led" -> led = v
                        "ldac" -> ldac = v
                        "lhdc" -> lhdc = v
                        "lc3" -> lc3 = v
                        "ldacPending" -> ldacPending = v == 1
                        "pendingCodec" -> pendingCodec = v
                        "connected" -> connected = v
                        "gaia" -> gaia = v
                        "showWind" -> showWind = v == 1
                    }
                }
            }
            val resolvedPending = if (pendingCodec >= 0) pendingCodec else if (ldacPending) CodecState.LDAC else -1
            val profile = AncProfileLib.resolveDc(deviceName)
            val st = ControlPanel.State(
                connected = connected == 1,
                gaiaReady = gaia == 1,
                modes = modes,
                showWind = showWind,
                ancMode = anc,
                spatialOn = spatial == 1,
                spatialUiMode = headTracking,
                gainLevel = gain,
                ledOn = led == 1,
                hasSpatial = profile.hasSpatial,
                hasGain = profile.hasGain,
                hasLed = profile.hasLed,
                ldacState = ldac,
                ldacPending = resolvedPending == CodecState.LDAC,
                connectionGeneration = generation,
                lhdcState = lhdc,
                lc3State = lc3,
                pendingCodec = resolvedPending
            )
            lastDcState = st
            return st
        } catch (th: Throwable) {
            Log.e(TAG, "fetchDcState error", th)
            return null
        }
    }

    // ==================== DeviceSettings AIDL Metadata & Header Hooks ====================

    private fun currentAppContext(): Context? = try {
        HookHelper.callStaticMethod(
            Class.forName("android.app.ActivityThread"),
            "currentApplication",
        ) as? Context
    } catch (_: Throwable) {
        null
    }

    private fun isSameOrAliasAddress(addrA: String?, addrB: String?): Boolean {
        if (addrA.isNullOrEmpty() || addrB.isNullOrEmpty()) return false
        if (addrA.equals(addrB, ignoreCase = true)) return true
        return addrA.length >= 12 && addrB.length >= 12 &&
            addrA.substring(0, 12).equals(addrB.substring(0, 12), ignoreCase = true)
    }

    private fun isMoondropDevice(device: Any?, explicitName: String? = null): Boolean {
        if (DeviceMatcher.isMoondrop(explicitName)) return true
        val devName = runCatching { HookHelper.callMethod(device, "getName") as? String }.getOrNull()
        if (DeviceMatcher.isMoondrop(devName)) return true
        val devAddr = runCatching { HookHelper.callMethod(device, "getAddress") as? String }.getOrNull()
        if (!devAddr.isNullOrEmpty()) {
            val snap = cachedMetaSnapshot
            if (snap != null && DeviceMatcher.isMoondrop(snap.deviceName) &&
                isSameOrAliasAddress(devAddr, snap.deviceAddress)
            ) {
                return true
            }
            try {
                @Suppress("DEPRECATION")
                val bonded = android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.bondedDevices.orEmpty()
                for (d in bonded) {
                    val dn = runCatching { d.name }.getOrNull() ?: continue
                    if (!DeviceMatcher.isMoondrop(dn)) continue
                    if (isSameOrAliasAddress(devAddr, d.address)) return true
                }
            } catch (_: Throwable) { }
        }
        return false
    }

    private fun queryMetaSnapshot(ctx: Context): BluetoothMetadataBridge.MetaSnapshot? {
        return try {
            val cur = ctx.contentResolver.query(
                android.net.Uri.parse(PrefsProvider.META_SNAPSHOT_URI),
                null, null, null, null,
            ) ?: return null
            var connected = false
            var gaia = false
            var left = -1
            var right = -1
            var caseBatt = -1
            var sys = -1
            var iconVer = 0
            var untetheredHeader = true
            var officialPanel = true
            var selfDraw = true
            var devName: String? = null
            var devAddr: String? = null
            var isTws = true
            cur.use {
                while (it.moveToNext()) {
                    when (it.getString(0)) {
                        "connected" -> connected = it.getInt(1) == 1
                        "gaia" -> gaia = it.getInt(1) == 1
                        "left" -> left = it.getInt(1)
                        "right" -> right = it.getInt(1)
                        "case" -> caseBatt = it.getInt(1)
                        "sys" -> sys = it.getInt(1)
                        "iconVer" -> iconVer = it.getInt(1)
                        "untetheredHeader" -> untetheredHeader = it.getInt(1) == 1
                        "officialPanel" -> officialPanel = it.getInt(1) == 1
                        "selfDraw" -> selfDraw = it.getInt(1) == 1
                        "deviceName" -> devName = it.getString(1)?.takeIf { s -> s.isNotEmpty() }
                        "deviceAddress" -> devAddr = it.getString(1)?.takeIf { s -> s.isNotEmpty() }
                        "isTws" -> isTws = it.getInt(1) == 1
                    }
                }
            }
            val snap = BluetoothMetadataBridge.MetaSnapshot(
                connected = connected,
                gaiaReady = gaia,
                left = left,
                right = right,
                caseBatt = caseBatt,
                sys = sys,
                iconVer = iconVer,
                untetheredHeader = untetheredHeader,
                officialPanel = officialPanel,
                selfDrawPanel = selfDraw,
                deviceName = devName,
                deviceAddress = devAddr,
                isTws = isTws,
            )
            cachedMetaSnapshot = snap
            cachedMetaSnapshotAt = android.os.SystemClock.elapsedRealtime()
            snap
        } catch (_: Throwable) {
            null
        }
    }

    private fun getOrLoadMetaSnapshot(
        ctx: Context?,
        cl: ClassLoader,
    ): BluetoothMetadataBridge.MetaSnapshot {
        val now = android.os.SystemClock.elapsedRealtime()
        val cached = cachedMetaSnapshot
        if (cached != null && now - cachedMetaSnapshotAt < META_SNAPSHOT_CACHE_TTL_MS) {
            return cached
        }
        val appCtx = ctx ?: settingsCtx ?: currentAppContext()
        if (appCtx != null) {
            queryMetaSnapshot(appCtx)?.let { return it }
        }
        if (cached != null) return cached
        return BluetoothMetadataBridge.MetaSnapshot(
            untetheredHeader = featEnabled(cl, "feat_detail_untethered_header"),
            officialPanel = featEnabled(cl, "feat_official_panel"),
            selfDrawPanel = featEnabled(cl, "feat_detail_anc_selfdraw"),
            isTws = true,
        )
    }

    private fun hookDeviceSettingsMetadata(cl: ClassLoader, isSystemUi: Boolean) {
        try {
            val btUtilsCls = DexKitLocator.resolveWithFallbackAndRelease(
                cl,
                DexKitLocator.BT_UTILS,
                "com.android.settingslib.bluetooth.BluetoothUtils",
            )
            val targets = btUtilsCls.declaredMethods.filter {
                it.name == "getFastPairCustomizedField" && it.parameterTypes.size == 2
            }
            for (m in targets) {
                hook(m).intercept { chain ->
                    val fieldKey = chain.args.getOrNull(1) as? String
                    if (fieldKey != "DEVICE_SETTINGS_CONFIG_PACKAGE_NAME" &&
                        fieldKey != "DEVICE_SETTINGS_CONFIG_CLASS" &&
                        fieldKey != "DEVICE_SETTINGS_CONFIG_ACTION"
                    ) {
                        return@intercept chain.proceed()
                    }
                    val device = chain.args.getOrNull(0)
                    if (!isMoondropDevice(device)) return@intercept chain.proceed()
                    val snap = getOrLoadMetaSnapshot(settingsCtx ?: currentAppContext(), cl)
                    val resolved = DeviceSettingsCore.resolveMetadataField(
                        fieldKey = fieldKey,
                        isMoondrop = true,
                        officialEnabled = snap.officialPanel,
                        selfDrawPanel = snap.selfDrawPanel,
                        isSystemUi = isSystemUi,
                    )
                    if (resolved != null) {
                        if (!isSystemUi) nativeDeviceSettingsTargeted = true
                        xlog("device settings metadata bridged ($fieldKey sysUi=$isSystemUi)")
                        return@intercept HookGuard.safe(chain, resolved)
                    }
                    chain.proceed()
                }
            }
            xlog("hookDeviceSettingsMetadata: BluetoothUtils hooked (${targets.size})")
        } catch (th: Throwable) {
            xlog("hookDeviceSettingsMetadata BluetoothUtils fail: $th")
        }

        try {
            val devCls = android.bluetooth.BluetoothDevice::class.java
            val getMetaM = devCls.getDeclaredMethod("getMetadata", Int::class.javaPrimitiveType)
            hook(getMetaM).intercept { chain ->
                val key = chain.args.getOrNull(0) as? Int ?: return@intercept chain.proceed()
                if (key !in 5..18 && key != BluetoothMetadataBridge.METADATA_FAST_PAIR_CUSTOMIZED_FIELDS) {
                    return@intercept chain.proceed()
                }
                val dev = chain.thisObject ?: return@intercept chain.proceed()
                if (!isMoondropDevice(dev)) return@intercept chain.proceed()

                val origBytes = chain.proceed() as? ByteArray
                val appCtx = settingsCtx ?: currentAppContext()
                val snap = getOrLoadMetaSnapshot(appCtx, cl)

                if (key == BluetoothMetadataBridge.METADATA_FAST_PAIR_CUSTOMIZED_FIELDS) {
                    val exposeOfficial = snap.officialPanel && (isSystemUi || !snap.selfDrawPanel)
                    val persistOfficial = snap.officialPanel
                    val addr = addressOf(dev)
                    val sliceUri = addr?.let {
                        "content://com.google.android.gms.nearby.fastpair/hearable_control?address=$it&view_width="
                    }
                    val exposedBytes = BluetoothMetadataBridge.buildPersistedFastPairBytes(
                        existingBytes = origBytes,
                        appPackage = PKG_APP,
                        configClassName = DeviceSettingsConfigService::class.java.name,
                        configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
                        sliceUri = sliceUri,
                        enableOfficial = exposeOfficial,
                    )
                    if (!isSystemUi && exposeOfficial) {
                        nativeDeviceSettingsTargeted = true
                    }
                    if (!isSystemUi && addr != null &&
                        persistedMetaByAddrSettings[addr.uppercase()] != persistOfficial &&
                        inSetMetaSettings.get() != true
                    ) {
                        val persistedBytes = if (persistOfficial == exposeOfficial) {
                            exposedBytes
                        } else {
                            BluetoothMetadataBridge.buildPersistedFastPairBytes(
                                existingBytes = origBytes,
                                appPackage = PKG_APP,
                                configClassName = DeviceSettingsConfigService::class.java.name,
                                configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
                                sliceUri = sliceUri,
                                enableOfficial = persistOfficial,
                            )
                        }
                        if (persistedBytes != null) {
                            inSetMetaSettings.set(true)
                            try {
                                HookHelper.callMethod(dev, "setMetadata", key, persistedBytes)
                                persistedMetaByAddrSettings[addr.uppercase()] = persistOfficial
                            } catch (_: Throwable) {
                            } finally {
                                inSetMetaSettings.set(false)
                            }
                        } else {
                            persistedMetaByAddrSettings[addr.uppercase()] = persistOfficial
                        }
                    }
                    if (exposedBytes != null) {
                        xlog("device settings metadata bridged (key=25 sysUi=$isSystemUi)")
                    }
                    return@intercept exposedBytes ?: origBytes
                }

                val devAddr = addressOf(dev)
                val sameConnected = snap.connected &&
                    (snap.deviceAddress.isNullOrEmpty() || isSameOrAliasAddress(devAddr, snap.deviceAddress))
                val effectiveSnap = if (sameConnected) snap else snap.copy(
                    connected = false,
                    gaiaReady = false,
                    left = -1,
                    right = -1,
                    caseBatt = -1,
                    sys = -1,
                )
                BluetoothMetadataBridge.resolveHeaderMetadata(key, effectiveSnap, origBytes) ?: origBytes
            }
            xlog("hookDeviceSettingsMetadata: BluetoothDevice.getMetadata hooked (sysUi=$isSystemUi)")
        } catch (th: Throwable) {
            xlog("hookDeviceSettingsMetadata getMetadata fail: $th")
        }
    }

    private fun hookTakePersistableUriPermission() {
        try {
            val crCls = android.content.ContentResolver::class.java
            val targets = crCls.declaredMethods.filter { it.name == "takePersistableUriPermission" }
            for (m in targets) {
                hook(m).intercept { chain ->
                    val uri = chain.args.getOrNull(0) as? android.net.Uri
                    if (uri?.authority == "${PKG_APP}.prefs") {
                        return@intercept HookGuard.safe(chain, null)
                    }
                    chain.proceed()
                }
            }
            xlog("hookTakePersistableUriPermission: hooked (${targets.size})")
        } catch (th: Throwable) {
            xlog("hookTakePersistableUriPermission fail: $th")
        }
    }

    private fun hookBluetoothBatteryLevel() {
        try {
            val devCls = android.bluetooth.BluetoothDevice::class.java
            val m = devCls.getDeclaredMethod("getBatteryLevel")
            hook(m).intercept { chain ->
                val dev = chain.thisObject ?: return@intercept chain.proceed()
                if (!isMoondropDevice(dev)) return@intercept chain.proceed()
                val appCtx = settingsCtx ?: currentAppContext()
                val cl = appCtx?.classLoader ?: XposedEntry::class.java.classLoader
                val snap = getOrLoadMetaSnapshot(appCtx, cl)
                if (snap.connected &&
                    (snap.deviceAddress.isNullOrEmpty() || isSameOrAliasAddress(addressOf(dev), snap.deviceAddress))
                ) {
                    val total = BluetoothMetadataBridge.resolveTotalBattery(snap)
                    if (total in 0..100) return@intercept HookGuard.safe(chain, total)
                }
                chain.proceed()
            }
            xlog("hookBluetoothBatteryLevel: hooked")
        } catch (th: Throwable) {
            xlog("hookBluetoothBatteryLevel fail: $th")
        }
    }

    private fun hookAdvancedHeader(cl: ClassLoader) {
        try {
            val hdrCls = DexKitLocator.resolveWithFallbackAndRelease(
                cl,
                DexKitLocator.BT_ADV_HEADER,
                "com.android.settings.bluetooth.AdvancedBluetoothDetailsHeaderController",
            )
            val targets = hdrCls.declaredMethods.filter { it.name == "refresh" }
            for (m in targets) {
                hook(m).intercept { chain ->
                    val res = chain.proceed()
                    try {
                        val ctrl = chain.thisObject ?: return@intercept res
                        val cachedDev = HookHelper.getObjectField(ctrl, "mCachedDevice")
                        val devName = runCatching {
                            HookHelper.callMethod(cachedDev, "getName") as? String
                        }.getOrNull()
                        val devAddr = runCatching {
                            HookHelper.callMethod(cachedDev, "getAddress") as? String
                        }.getOrNull()
                        val btConn = runCatching {
                            HookHelper.callMethod(cachedDev, "isConnected") as? Boolean == true
                        }.getOrDefault(false)
                        if (btConn && (DeviceMatcher.isMoondrop(devName) || isMoondropDevice(cachedDev, devName))) {
                            activeAdvHeaderCtrl = java.lang.ref.WeakReference(ctrl)
                            activeAdvHeaderAddr = devAddr
                            val ctx = runCatching {
                                HookHelper.getObjectField(ctrl, "mContext") as? Context
                            }.getOrNull() ?: settingsCtx ?: currentAppContext()
                            if (ctx != null) {
                                ensureMetadataWatch(ctx)
                                val snap = getOrLoadMetaSnapshot(ctx, cl)
                                lastHeaderRefreshSig = BluetoothMetadataBridge.headerRefreshSignature(snap)
                                if (!snap.useUntetheredHeader) {
                                    applySingleIconHeaderSummary(ctrl, ctx, snap)
                                }
                            }
                        } else if (activeAdvHeaderCtrl?.get() === ctrl) {
                            activeAdvHeaderCtrl = null
                            activeAdvHeaderAddr = null
                        }
                    } catch (th: Throwable) {
                        Log.d(TAG, "hookAdvancedHeader post error: $th")
                    }
                    res
                }
            }
            xlog("hookAdvancedHeader: hooked (${targets.size})")
        } catch (th: Throwable) {
            xlog("hookAdvancedHeader fail: $th")
        }
    }

    private fun applySingleIconHeaderSummary(
        ctrl: Any,
        ctx: Context,
        snap: BluetoothMetadataBridge.MetaSnapshot,
    ) {
        val layoutPref = runCatching { HookHelper.getObjectField(ctrl, "mLayoutPreference") }.getOrNull() ?: return
        val summaryId = ctx.resources.getIdentifier("entity_header_summary", "id", PKG_SETTINGS)
        if (summaryId == 0) return
        val summaryView = runCatching {
            HookHelper.callMethod(layoutPref, "findViewById", summaryId) as? android.widget.TextView
        }.getOrNull() ?: return
        val zh = langZh(ctx)
        val labels = if (zh) {
            BluetoothMetadataBridge.HeaderSummaryLabels("左 ", "右 ", "盒 ", " · ")
        } else {
            BluetoothMetadataBridge.HeaderSummaryLabels("L ", "R ", "Case ", " · ")
        }
        summaryView.post {
            runCatching {
                val updated = BluetoothMetadataBridge.formatTwsHeaderSummary(
                    baseSummary = summaryView.text?.toString(),
                    left = snap.left,
                    right = snap.right,
                    caseBatt = snap.caseBatt,
                    labels = labels,
                )
                if (!updated.isNullOrEmpty() && updated != summaryView.text?.toString()) {
                    summaryView.text = updated
                    summaryView.visibility = android.view.View.VISIBLE
                }
            }
        }
    }

    private fun ensureMetadataWatch(ctx: Context) {
        if (metaObserver != null) return
        val appCtx = ctx.applicationContext ?: ctx
        val ob = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper())
        ) {
            override fun onChange(selfChange: Boolean) {
                try {
                    val snap = queryMetaSnapshot(appCtx) ?: return
                    val sig = BluetoothMetadataBridge.headerRefreshSignature(snap)
                    if (sig == lastHeaderRefreshSig) return
                    lastHeaderRefreshSig = sig
                    val ctrl = activeAdvHeaderCtrl?.get() ?: return
                    if (lastDetailFragment == null) return
                    HookHelper.callMethod(ctrl, "refresh")
                } catch (th: Throwable) {
                    Log.d(TAG, "metaObserver onChange error: $th")
                }
            }
        }
        try {
            appCtx.contentResolver.registerContentObserver(
                android.net.Uri.parse(PrefsProvider.DC_CMD_URI), false, ob
            )
            metaObserver = ob
            metaObserverCtx = appCtx
        } catch (th: Throwable) {
            Log.d(TAG, "ensureMetadataWatch fail: $th")
        }
    }

    private fun clearMetadataWatch() {
        val ob = metaObserver ?: return
        runCatching { metaObserverCtx?.contentResolver?.unregisterContentObserver(ob) }
        metaObserver = null
        metaObserverCtx = null
    }

    private fun hookSystemUiApplication(cl: ClassLoader) {
        currentAppContext()?.let { registerSystemUiWatchers(it) }
        try {
            val appCls = Class.forName("android.app.Application", true, cl)
            val m = appCls.getDeclaredMethod("onCreate")
            hook(m).intercept { chain ->
                val res = chain.proceed()
                (chain.thisObject as? Context)?.let { registerSystemUiWatchers(it) }
                res
            }
            xlog("hookSystemUiApplication: hooked")
        } catch (th: Throwable) {
            xlog("hookSystemUiApplication fail: $th")
        }
    }

    private fun registerSystemUiWatchers(ctx: Context) {
        val appCtx = ctx.applicationContext ?: ctx
        settingsCtx = appCtx
        if (systemUiPingReceiver == null) {
            val r = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent?) {
                    if (intent?.action != EnvProbe.ACTION_SYSTEMUI_PING) return
                    runCatching {
                        val pong = Intent(EnvProbe.ACTION_SYSTEMUI_PONG).setPackage(PKG_APP)
                        HookIpc.sendToApp(c, pong)
                    }
                }
            }
            val filter = android.content.IntentFilter(EnvProbe.ACTION_SYSTEMUI_PING)
            try {
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(r, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appCtx.registerReceiver(r, filter)
                }
                systemUiPingReceiver = r
                systemUiPingCtx = appCtx
            } catch (th: Throwable) {
                Log.d(TAG, "registerSystemUiWatchers ping fail: $th")
            }
        }
        if (metaObserver == null) {
            val ob = object : android.database.ContentObserver(
                android.os.Handler(android.os.Looper.getMainLooper())
            ) {
                override fun onChange(selfChange: Boolean) {
                    runCatching { queryMetaSnapshot(appCtx) }
                }
            }
            runCatching {
                appCtx.contentResolver.registerContentObserver(
                    android.net.Uri.parse(PrefsProvider.DC_CMD_URI), false, ob
                )
                metaObserver = ob
                metaObserverCtx = appCtx
            }
        }
    }

    private fun clearSystemUiWatch() {
        val r = systemUiPingReceiver ?: return
        runCatching { systemUiPingCtx?.unregisterReceiver(r) }
        systemUiPingReceiver = null
        systemUiPingCtx = null
    }

}
