package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.fxxkmoondrop.secret.hook.FastPairHookEntry
import com.fxxkmoondrop.secret.hook.HearableControlHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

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

        private const val META_SNAPSHOT_CACHE_TTL_MS = 1_500L

        /** alpha2.39: 设备详情页注入时缓存 Preference 实例 -> 设备名（WeakHashMap，随 Preference GC 自动释放）。 */
        private val deviceNameByPref =
            Collections.synchronizedMap(WeakHashMap<Any, String>())

        private val origChildVisByRow =
            Collections.synchronizedMap(WeakHashMap<ViewGroup, List<Pair<View, Int>>>())
    }

    private val fastPairHook = FastPairHookEntry()
    private val inMetaHook = ThreadLocal<Boolean>()
    private val inSetMetaSettings = ThreadLocal<Boolean>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val persistedMetaByAddrSettings = ConcurrentHashMap<String, Boolean>()

    @Volatile private var settingsCtx: Context? = null
    @Volatile private var lastDetailFragment: Any? = null
    @Volatile private var detailWatchedFrag: WeakReference<Any>? = null
    @Volatile private var pendingExtrasRunnable: Runnable? = null
    @Volatile private var pendingFallbackRunnable: Runnable? = null
    @Volatile private var lastDetailObserver: ContentObserver? = null
    @Volatile private var lastDetailObserverCtx: Context? = null
    @Volatile private var lastBtReceiver: BroadcastReceiver? = null
    @Volatile private var lastBtReceiverCtx: Context? = null
    @Volatile private var sourceSliceAttached = false

    @Volatile private var nativeDeviceSettingsTargeted = false
    @Volatile private var loggedNativeMeta = false
    @Volatile private var loggedPersistMetaOk = false
    @Volatile private var loggedPersistMetaFail = false
    @Volatile private var persistableBypassInstalled = false
    @Volatile private var metaHooksInstalled = false
    @Volatile private var btUtilsMetaHooked = false
    @Volatile private var appOnCreateHooked = false
    @Volatile private var sysUiReadyHandled = false

    @Volatile private var cachedMetaSnapshot: BluetoothMetadataBridge.MetaSnapshot? = null
    @Volatile private var cachedMetaSnapshotAt = 0L
    @Volatile private var lastHeaderRefreshSig: String? = null
    @Volatile private var activeAdvHeaderCtrl: WeakReference<Any>? = null
    @Volatile private var activeAdvHeaderAddr: String? = null
    @Volatile private var metaObserver: ContentObserver? = null
    @Volatile private var metaObserverCtx: Context? = null
    @Volatile private var systemUiPingReceiver: BroadcastReceiver? = null
    @Volatile private var systemUiPingCtx: Context? = null

    /** 官方那两行认出来的系统音频设备（用于把耳机端状态当成官方勾选态回给官方）。 */
    @Volatile private var lastSpatialDevice: Any? = null

    /** 当前详情页在看的设备地址；非 null 才说明「这台是我们的耳机、这两行归我们管」。 */
    @Volatile private var officialTakeoverAddr: String? = null

    /** 最近一次读到的耳机端状态（官方行点击后要按它决定档位，所以缓存下来）。 */
    @Volatile private var lastDcState: ControlPanel.State? = null

    /** 官方那两行的 controller（refresh 一下就能同步勾选态与追踪行显隐）。 */
    @Volatile private var officialSpatialController: Any? = null

    /** 3.2.10: 模块自证日志 —— 同时写 logcat 与 LSPosed 模块日志。 */
    private fun xlog(msg: String) {
        Log.d(TAG, msg)
        try {
            log(Log.INFO, TAG, msg)
        } catch (_: Throwable) { }
    }

    private fun cancelPendingDetailRunnables() {
        pendingExtrasRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingExtrasRunnable = null
        pendingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingFallbackRunnable = null
    }

    private fun isFragmentActive(frag: Any?): Boolean =
        frag != null &&
            runCatching { HookHelper.callMethod(frag, "isAdded") == true }.getOrDefault(false) &&
            runCatching { HookHelper.callMethod(frag, "getView") != null }.getOrDefault(false)

    private fun cachedDeviceOf(target: Any?): Any? {
        if (target == null) return null
        return HookHelper.getObjectField(target, "cachedDevice")
            ?: HookHelper.getObjectField(target, "mCachedDevice")
    }

    private fun detailDevice(thisObj: Any?): Any? =
        HookHelper.callMethod(cachedDeviceOf(thisObj), "getDevice")

    private fun detailDeviceName(thisObj: Any?): String? {
        val n = runCatching { HookHelper.callMethod(thisObj, "getDeviceName") as? String }.getOrNull()
        if (!n.isNullOrEmpty()) return n
        return HookHelper.callMethod(cachedDeviceOf(thisObj), "getName") as? String
    }

    private fun detailDeviceAddress(thisObj: Any?): String? =
        HookHelper.callMethod(cachedDeviceOf(thisObj), "getAddress") as? String

    private fun isMoondropDetailsFragment(devDetailsCls: Class<*>?, frag: Any): Boolean {
        val match = devDetailsCls?.isInstance(frag) == true || frag.javaClass.name == CLS_BT_DEVICE_DETAILS
        if (!match) return false
        return isMoondropDevice(detailDevice(frag), detailDeviceName(frag))
    }

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        xlog("onModuleLoaded: process=${param.processName}")
    }

    override fun onPackageReady(param: PackageReadyParam) {
        xlog("onPackageReady: ${param.packageName}")
        installFor(param.packageName, param.classLoader)
    }

    override fun onHotReloading(param: HotReloadingParam): Boolean {
        xlog("onHotReloading: cleanup receivers & allow")
        cancelPendingDetailRunnables()
        nativeDeviceSettingsTargeted = false
        loggedNativeMeta = false
        loggedPersistMetaOk = false
        loggedPersistMetaFail = false
        persistableBypassInstalled = false
        metaHooksInstalled = false
        btUtilsMetaHooked = false
        appOnCreateHooked = false
        sysUiReadyHandled = false
        sourceSliceAttached = false
        origChildVisByRow.clear()
        persistedMetaByAddrSettings.clear()
        activeAdvHeaderCtrl = null
        activeAdvHeaderAddr = null
        cachedMetaSnapshot = null
        cachedMetaSnapshotAt = 0L
        lastHeaderRefreshSig = null
        officialSpatialController = null
        lastSpatialDevice = null
        officialTakeoverAddr = null
        lastDetailFragment = null
        settingsCtx = null
        try { SliceControllerBridge.resetForHotReload() } catch (_: Throwable) { }
        try { clearDetailWatch() } catch (_: Throwable) { }
        try { clearMetadataWatch() } catch (_: Throwable) { }
        try { clearSystemUiWatch() } catch (_: Throwable) { }
        try { fastPairHook.unregisterAllReceivers() } catch (th: Throwable) { xlog("hot reload gms unregister fail: $th") }
        try { HearableControlHook.shutdownForHotReload() } catch (_: Throwable) { }
        try { DexKitLocator.releaseBridge() } catch (_: Throwable) { }
        return true
    }

    override fun onHotReloaded(param: HotReloadedParam) {
        val process = param.processName
        xlog("onHotReloaded: process=$process, oldHooks=${param.oldHookHandles.size}")
        var unhooked = 0
        for (h in param.oldHookHandles) {
            try { h.unhook(); unhooked++ } catch (_: Throwable) { }
        }
        xlog("onHotReloaded: unhooked $unhooked old hooks")
        val cl = targetClassLoader()
        if (cl == null) {
            xlog("onHotReloaded: classLoader unavailable, hooks NOT reinstalled")
            return
        }
        try {
            installFor(process, cl)
            xlog("onHotReloaded: hooks reinstalled")
        } catch (th: Throwable) {
            xlog("onHotReloaded reinstall failed: $th")
        }
    }

    /** 按进程/包名分发注入。onPackageReady 与 onHotReloaded 共用同一份逻辑。 */
    private fun installFor(name: String, cl: ClassLoader) {
        when {
            name.startsWith(PKG_SETTINGS) -> {
                if (name == PKG_SETTINGS) runCatching { hookSliceManager() }
                hookTakePersistableUriPermission()
                hookDeviceSettingsMetadata(cl, isSystemUi = false)
                hookAdvancedHeader(cl)
                SliceControllerBridge.installOnChangedGuard(this, cl)
                hookSettingsDashboard(cl)
                hookDevicePanelBind(cl)
                hookUpdatePreferenceOrder(cl)
                hookOfficialSpatialClick(cl)
                hookOfficialSpatialRows(cl)
                hookOfficialRowGating(cl)
                hookDetailProfileVisibility(cl)
            }
            name.startsWith(HookIpc.SYSTEM_UI) -> {
                if (name == HookIpc.SYSTEM_UI) runCatching { hookSliceManager() }
                hookTakePersistableUriPermission()
                hookDeviceSettingsMetadata(cl, isSystemUi = true)
                hookSystemUiApplication(cl)
            }
            name.startsWith(PKG_GMS) -> fastPairHook.onGmsLoaded(this, cl)
            else -> xlog("installFor: no target for $name")
        }
    }

    private fun targetClassLoader(): ClassLoader? = try {
        currentAppContext()?.classLoader
    } catch (_: Throwable) { null }

    private fun currentAppContext(): Context? = try {
        HookHelper.callStaticMethod(
            Class.forName("android.app.ActivityThread"),
            "currentApplication",
        ) as? Context
    } catch (_: Throwable) {
        null
    }

    // ==================== Unified Settings Dashboard Hook ====================

    private fun hookSettingsDashboard(cl: ClassLoader) {
        try {
            val fragCls = Class.forName("com.android.settings.dashboard.DashboardFragment", true, cl)
            val prefCls = Class.forName("androidx.preference.Preference", true, cl)
            val connPrefsCls = runCatching { Class.forName(CLS_CONN_PREFS, true, cl) }.getOrNull()
            val devDetailsCls = runCatching { Class.forName(CLS_BT_DEVICE_DETAILS, true, cl) }.getOrNull()

            val onCreateM = fragCls.getDeclaredMethod("onCreatePreferences", Bundle::class.java, String::class.java)
            hook(onCreateM).intercept { chain ->
                chain.proceed()
                try {
                    val frag = chain.thisObject ?: return@intercept HookGuard.nullSafe(chain)
                    val ctx = HookHelper.callMethod(frag, "getContext") as? Context ?: return@intercept HookGuard.nullSafe(chain)
                    val screen = HookHelper.callMethod(frag, "getPreferenceScreen") ?: return@intercept HookGuard.nullSafe(chain)

                    if (connPrefsCls?.isInstance(frag) == true || frag.javaClass.name == CLS_CONN_PREFS) {
                        injectConnectedDevicesEntry(prefCls, ctx, screen)
                        return@intercept HookGuard.nullSafe(chain)
                    }

                    if (devDetailsCls?.isInstance(frag) == true || frag.javaClass.name == CLS_BT_DEVICE_DETAILS) {
                        injectDetailsPreference(cl, prefCls, ctx, frag, screen)
                    }
                } catch (th: Throwable) {
                    xlog("DashboardFragment.onCreatePreferences hook error: $th")
                }
                HookGuard.nullSafe(chain)
            }
            xlog("hookSettingsDashboard: onCreatePreferences hooked")

            for (methodName in listOf("onStart", "onResume")) {
                try {
                    val m = fragCls.getDeclaredMethod(methodName)
                    hook(m).intercept { chain ->
                        chain.proceed()
                        try {
                            val frag = chain.thisObject ?: return@intercept HookGuard.nullSafe(chain)
                            if (isMoondropDetailsFragment(devDetailsCls, frag)) {
                                showOfficialExtras(cl, frag)
                            }
                        } catch (th: Throwable) {
                            Log.e(TAG, "detail extras $methodName error", th)
                        }
                        HookGuard.nullSafe(chain)
                    }
                    xlog("hookSettingsDashboard: $methodName hooked")
                } catch (th: Throwable) {
                    xlog("$methodName hook failed: $th")
                }
            }

            try {
                val stopM = try {
                    fragCls.getDeclaredMethod("onStop")
                } catch (_: NoSuchMethodException) {
                    fragCls.getMethod("onStop")
                }
                hook(stopM).intercept { chain ->
                    chain.proceed()
                    try {
                        if (chain.thisObject === lastDetailFragment) {
                            cancelPendingDetailRunnables()
                            clearDetailWatch()
                        }
                    } catch (th: Throwable) {
                        Log.d(TAG, "detail onStop cleanup failed: $th")
                    }
                    HookGuard.nullSafe(chain)
                }
                xlog("hookSettingsDashboard: onStop hooked")
            } catch (th: Throwable) {
                xlog("onStop hook failed: $th")
            }

            try {
                val destroyM = try {
                    fragCls.getDeclaredMethod("onDestroy")
                } catch (_: NoSuchMethodException) {
                    fragCls.getMethod("onDestroy")
                }
                hook(destroyM).intercept { chain ->
                    chain.proceed()
                    try {
                        if (chain.thisObject === lastDetailFragment) {
                            cancelPendingDetailRunnables()
                            SliceControllerBridge.stop()
                            clearDetailWatch()
                            officialSpatialController = null
                            lastSpatialDevice = null
                            officialTakeoverAddr = null
                            activeAdvHeaderCtrl = null
                            activeAdvHeaderAddr = null
                            lastHeaderRefreshSig = null
                            nativeDeviceSettingsTargeted = false
                            loggedNativeMeta = false
                            lastDetailFragment = null
                            settingsCtx = null
                        }
                    } catch (th: Throwable) {
                        Log.d(TAG, "detail watch cleanup failed: $th")
                    }
                    HookGuard.nullSafe(chain)
                }
                xlog("hookSettingsDashboard: onDestroy hooked")
            } catch (th: Throwable) {
                xlog("onDestroy hook failed: $th")
            }
        } catch (th: Throwable) {
            xlog("hookSettingsDashboard failed: $th")
        }
    }

    private fun injectConnectedDevicesEntry(prefCls: Class<*>, ctx: Context, screen: Any) {
        if (HookHelper.callMethod(screen, "findPreference", KEY_ENTRY) != null) return
        val pref = prefCls.getConstructor(Context::class.java).newInstance(ctx)
        HookHelper.callMethod(pref, "setKey", KEY_ENTRY)
        val zh = langZh(ctx)
        HookHelper.callMethod(pref, "setTitle", if (zh) "Moondrop 耳机控制" else "Moondrop Headset Control")
        HookHelper.callMethod(
            pref,
            "setSummary",
            if (zh) "FxxkMoondrop：降噪切换 / 耳机功能 / 连接弹窗"
            else "FxxkMoondrop: ANC switch / headset features / pairing popup",
        )
        val intent = Intent().setClassName(PKG_APP, "com.fxxkmoondrop.secret.MainActivity")
        HookHelper.callMethod(pref, "setIntent", intent)
        HookHelper.callMethod(screen, "addPreference", pref)
        xlog("entry injected into ConnectionPreferences")
    }

    private fun injectDetailsPreference(cl: ClassLoader, prefCls: Class<*>, ctx: Context, frag: Any, screen: Any) {
        if (!featEnabled(ctx, "feat_detail_panel")) return
        val deviceName = detailDeviceName(frag)
        if (!isMoondropDevice(detailDevice(frag), deviceName)) return

        settingsCtx = ctx.applicationContext ?: ctx
        lastDetailFragment = frag
        sourceSliceAttached = false
        if (HookHelper.callMethod(screen, "findPreference", DeviceDetailsPanel.KEY) != null) return

        val pref = prefCls.getConstructor(Context::class.java).newInstance(ctx)
        HookHelper.callMethod(pref, "setKey", DeviceDetailsPanel.KEY)
        deviceNameByPref[pref] = deviceName ?: ""
        HookHelper.callMethod(pref, "setTitle", "")
        HookHelper.callMethod(pref, "setSummary", "")
        HookHelper.callMethod(pref, "setIconSpaceReserved", false)
        HookHelper.callMethod(pref, "setSelectable", false)
        val selfDraw = featEnabled(ctx, "feat_detail_anc_selfdraw")
        DeviceDetailsPanel.showAncRow = selfDraw
        DeviceDetailsPanel.hideWindRow = false
        if (!selfDraw && hasNativeDeviceSettings(cl)) {
            HookHelper.callMethod(pref, "setVisible", false)
        }
        HookHelper.callMethod(screen, "addPreference", pref)
        xlog("device details panel injected")
    }

    // ==================== Device Details Panel Binding ====================

    private fun restoreOriginalChildVisibilities(itemView: ViewGroup) {
        val saved = origChildVisByRow.remove(itemView) ?: return
        for ((child, vis) in saved) {
            if (child.parent === itemView) {
                child.visibility = vis
            }
        }
    }

    private fun hookDevicePanelBind(cl: ClassLoader) {
        try {
            val prefCls = Class.forName("androidx.preference.Preference", true, cl)
            val holderCls = Class.forName("androidx.preference.PreferenceViewHolder", true, cl)
            val bindM = prefCls.getDeclaredMethod("onBindViewHolder", holderCls)
            hook(bindM).intercept { chain ->
                val pref = chain.thisObject
                val key = runCatching { HookHelper.callMethod(pref, "getKey") as? String }.getOrNull()
                val holder0 = chain.args.getOrNull(0)
                val iv0 = runCatching {
                    HookHelper.getObjectField(holder0, "itemView") as? ViewGroup
                }.getOrNull()
                if (key != DeviceDetailsPanel.KEY) {
                    if (iv0 != null) {
                        runCatching {
                            iv0.findViewWithTag<View>("fxxk_device_panel")?.let { panel ->
                                iv0.removeView(panel)
                                restoreOriginalChildVisibilities(iv0)
                            }
                        }.onFailure { th -> Log.d(TAG, "strip stale panel failed: $th") }
                    }
                    return@intercept chain.proceed()
                }
                val res = chain.proceed()
                try {
                    if (iv0 != null) {
                        if (!origChildVisByRow.containsKey(iv0)) {
                            val snapshot = ArrayList<Pair<View, Int>>(iv0.childCount)
                            for (ci in 0 until iv0.childCount) {
                                val child = iv0.getChildAt(ci)
                                if (child.tag != "fxxk_device_panel") {
                                    snapshot.add(child to child.visibility)
                                }
                            }
                            origChildVisByRow[iv0] = snapshot
                        }
                        for (ci in 0 until iv0.childCount) {
                            val child = iv0.getChildAt(ci)
                            if (child.tag != "fxxk_device_panel") child.visibility = View.GONE
                        }
                        val existing = iv0.findViewWithTag<View>("fxxk_device_panel")
                        if (existing == null) {
                            val ctx = iv0.context
                            val deviceName = deviceNameByPref[pref]
                            lateinit var panel: View
                            panel = DeviceDetailsPanel.buildView(ctx, deviceName) { cmd ->
                                sendDeviceCommand(ctx, cmd)
                                val st = fetchDcState(ctx, deviceName)
                                if (st != null) DeviceDetailsPanel.refresh(panel, st)
                            }
                            iv0.addView(
                                panel,
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ),
                            )
                            panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                                override fun onViewAttachedToWindow(v: View) {
                                    DeviceDetailsPanel.refreshFromLatest(v)
                                }
                                override fun onViewDetachedFromWindow(v: View) {}
                            })
                            val st0 = fetchDcState(ctx, deviceName)
                            if (st0 != null) DeviceDetailsPanel.refresh(panel, st0)
                        } else {
                            DeviceDetailsPanel.refreshFromLatest(existing)
                        }
                        iv0.isClickable = false
                        iv0.isFocusable = false
                        iv0.setOnClickListener(null)
                    }
                } catch (th: Throwable) {
                    Log.e(TAG, "device panel bind error", th)
                }
                res
            }
            xlog("hookDevicePanelBind installed")
        } catch (th: Throwable) {
            xlog("hookDevicePanelBind failed: $th")
        }
    }

    private fun hookUpdatePreferenceOrder(cl: ClassLoader) {
        try {
            val cfgCls = DexKitLocator.resolveWithFallbackAndRelease(
                cl,
                DexKitLocator.BT_CONFIG_FRAG,
                "com.android.settings.bluetooth.BluetoothDetailsConfigurableFragment",
            )
            val devDetailsCls = runCatching { Class.forName(CLS_BT_DEVICE_DETAILS, true, cl) }.getOrNull()
            for (methodName in listOf("updatePreferenceOrder", "constructLayout")) {
                val targets = cfgCls.declaredMethods.filter { it.name == methodName }
                for (layoutM in targets) {
                    layoutM.isAccessible = true
                    hook(layoutM).intercept { chain ->
                        val r = chain.proceed()
                        try {
                            val frag = chain.thisObject ?: return@intercept r
                            if (isMoondropDetailsFragment(devDetailsCls, frag)) {
                                pendingExtrasRunnable?.let { mainHandler.removeCallbacks(it) }
                                val task = Runnable {
                                    pendingExtrasRunnable = null
                                    if (!isFragmentActive(frag)) return@Runnable
                                    try {
                                        showOfficialExtras(cl, frag)
                                    } catch (th: Throwable) {
                                        Log.e(TAG, "detail extras error", th)
                                    }
                                }
                                pendingExtrasRunnable = task
                                mainHandler.post(task)
                            }
                        } catch (th: Throwable) {
                            Log.e(TAG, "detail extras error", th)
                        }
                        r
                    }
                    xlog("hookUpdatePreferenceOrder: $methodName hooked")
                }
            }
        } catch (th: Throwable) {
            xlog("updatePreferenceOrder/constructLayout hook failed: $th")
        }
    }

    // ==================== Official Spatial Rows ====================

    private fun hookOfficialSpatialClick(cl: ClassLoader) {
        try {
            val spCls = Class.forName(
                "com.android.settings.bluetooth.BluetoothDetailsSpatialAudioController", false, cl
            )
            val clickM = spCls.declaredMethods.firstOrNull { it.name == "onPreferenceClick" } ?: return
            hook(clickM).intercept { chain ->
                val usable = try {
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
                    if (isFragmentActive(frag)) {
                        mainHandler.post {
                            try {
                                if (!isFragmentActive(frag)) return@post
                                officialSpatialController = chain.thisObject
                                refreshOfficialRows()
                                val ctx = HookHelper.callMethod(frag, "getContext") as? Context
                                val st = if (ctx != null) fetchDcState(ctx, detailDeviceName(frag)) else null
                                if (ctx != null && st != null) {
                                    val pageRoot = (HookHelper.callMethod(frag, "getView") as? View)?.rootView
                                    DeviceDetailsPanel.refreshAll(pageRoot, st)
                                }
                            } catch (th: Throwable) {
                                Log.d(TAG, "official spatial refresh failed: $th")
                            }
                        }
                    }
                } catch (th: Throwable) {
                    Log.d(TAG, "official spatial click sync failed: $th")
                }
                r
            }
            xlog("hookOfficialSpatialClick: hooked")
        } catch (th: Throwable) {
            xlog("official spatial click hook failed: $th")
        }
    }

    private fun hookOfficialSpatialRows(cl: ClassLoader) {
        try {
            val cls = Class.forName(
                "com.android.settings.bluetooth.BluetoothDetailsSpatialAudioController", true, cl
            )
            val m = cls.getDeclaredMethod("isAvailable")
            hook(m).intercept { chain ->
                val handled = try {
                    val cached = cachedDeviceOf(chain.thisObject)
                    val dev = runCatching { HookHelper.callMethod(cached, "getDevice") }.getOrNull()
                    val name = runCatching { HookHelper.callMethod(cached, "getName") as? String }.getOrNull()
                    if (!isMoondropDevice(dev, name)) {
                        officialSpatialController = null
                        officialTakeoverAddr = null
                        false
                    } else {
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
            xlog("hook official spatial isAvailable failed: $th")
        }
        try {
            val sc = Class.forName("android.media.Spatializer", true, cl)
            val devCls = Class.forName("android.media.AudioDeviceAttributes", true, cl)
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
            val m3 = sc.getDeclaredMethod("getCompatibleAudioDevices")
            hook(m3).intercept { chain ->
                val out: ArrayList<Any>? = try {
                    val dev = lastSpatialDevice
                    if (dev != null && oursSpatialDevice(dev)) {
                        ArrayList<Any>().apply {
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
            val m4 = sc.getDeclaredMethod("addCompatibleAudioDevice", devCls)
            hook(m4).intercept { chain ->
                try {
                    val dev = chain.args.getOrNull(0)
                    if (oursSpatialDevice(dev)) {
                        lastSpatialDevice = dev
                        pushSpatialCommand(DeviceDetailsPanel.Command.SetSpatialEnabled(true))
                        if (!userClosedTracking(settingsCtx)) {
                            pushSpatialCommand(
                                DeviceDetailsPanel.Command.SetTrackingMode(
                                    AncProfileLib.trackingModeFor(spatialOn = true, headTrackingOn = false)
                                )
                            )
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
                        pushSpatialCommand(
                            DeviceDetailsPanel.Command.SetTrackingMode(
                                AncProfileLib.trackingModeFor(spatialOn = false, headTrackingOn = false)
                            )
                        )
                        lastDcState = lastDcState?.copy(spatialOn = false, spatialUiMode = 0)
                    }
                } catch (_: Throwable) { }
                chain.proceed()
            }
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
                        pushSpatialCommand(
                            DeviceDetailsPanel.Command.SetTrackingMode(
                                AncProfileLib.trackingModeFor(spatialOn, on)
                            )
                        )
                        lastDcState = lastDcState?.copy(
                            spatialUiMode = AncProfileLib.trackingModeFor(spatialOn, on)
                        )
                    }
                } catch (_: Throwable) { }
                chain.proceed()
            }
            xlog("official spatial rows: Spatializer state/click hooked")
        } catch (th: Throwable) {
            xlog("hook Spatializer availability failed: $th")
        }
    }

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
                            (key == "spatial_audio" || key == "head_tracking")
                        ) {
                            return@intercept officialRowUsable(key)
                        }
                    } catch (_: Throwable) { }
                    chain.proceed()
                }
            }
            xlog("official spatial rows: gating hooked")
        } catch (th: Throwable) {
            xlog("hook official row gating failed: $th")
        }
    }

    private fun oursSpatialDevice(dev: Any?): Boolean {
        if (dev == null) return false
        val take = officialTakeoverAddr ?: return false
        return try {
            (HookHelper.callMethod(dev, "getAddress") as? String)
                ?.equals(take, ignoreCase = true) == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun userClosedTracking(ctx: Context?): Boolean {
        return try {
            val cur = ctx?.contentResolver?.query(
                Uri.parse("content://com.fxxkmoondrop.secret.prefs/track_user_off"),
                null, null, null, null,
            )
            var v = 0
            if (cur != null) {
                try { if (cur.moveToFirst()) v = cur.getInt(cur.getColumnIndexOrThrow("_value")) }
                finally { cur.close() }
            }
            v == 1
        } catch (_: Throwable) {
            false
        }
    }

    private fun spatialOnForOfficial(): Boolean {
        val st = lastDcState ?: return false
        return AncProfileLib.spatialChecked(null, st.spatialOn)
    }

    private fun trackingOnForOfficial(): Boolean {
        val st = lastDcState ?: return false
        return AncProfileLib.headTrackingOn(st.spatialUiMode)
    }

    private fun officialRowUsable(key: String?): Boolean {
        val st = lastDcState ?: return false
        if (!st.gaiaReady || !st.connected) return false
        return if (key == "head_tracking") st.spatialOn else true
    }

    private fun refreshOfficialRows() {
        val ctrl = officialSpatialController ?: return
        mainHandler.post {
            try { HookHelper.callMethod(ctrl, "refresh") }
            catch (th: Throwable) { Log.d(TAG, "official rows refresh failed: $th") }
        }
    }

    private fun pushSpatialCommand(cmd: DeviceDetailsPanel.Command) {
        val ctx = settingsCtx
            ?: (HookHelper.callMethod(lastDetailFragment, "getContext") as? Context)
            ?: return
        try { sendDeviceCommand(ctx, cmd) } catch (th: Throwable) { Log.d(TAG, "push cmd failed: $th") }
    }

    /** alpha2.38.10+: Settings 进程跨进程只读语言偏好（1=zh-CN, 2=en, 3=zh-TW）。 */
    private fun langZh(ctx: Context): Boolean {
        return try {
            val cur = ctx.contentResolver.query(
                Uri.parse("content://com.fxxkmoondrop.secret.prefs/lang"),
                null, null, null, null,
            )
            var m = 0
            if (cur != null) {
                try { if (cur.moveToFirst()) m = cur.getInt(cur.getColumnIndexOrThrow("_value")) }
                finally { cur.close() }
            }
            when (m) {
                1, 3 -> true
                2 -> false
                else -> java.util.Locale.getDefault().language.startsWith("zh")
            }
        } catch (_: Throwable) {
            java.util.Locale.getDefault().language.startsWith("zh")
        }
    }

    // ==================== Native Layout, Fallback & Slice Placement ====================

    private fun hasNativeDeviceSettings(cl: ClassLoader): Boolean = runCatching {
        Class.forName(
            "com.android.settingslib.bluetooth.devicesettings.data.repository.DeviceSettingServiceConnection",
            false,
            cl,
        )
        true
    }.getOrDefault(false)

    private fun findDirectChild(group: Any, key: String): Any? {
        val n = (HookHelper.callMethod(group, "getPreferenceCount") as? Int) ?: return null
        for (i in 0 until n) {
            val child = HookHelper.callMethod(group, "getPreference", i) ?: continue
            if ((HookHelper.callMethod(child, "getKey") as? String) == key) return child
        }
        return null
    }

    private fun findPref(screen: Any, cat: Any?, key: String): Any? =
        HookHelper.callMethod(screen, "findPreference", key)
            ?: cat?.let { HookHelper.callMethod(it, "findPreference", key) }

    private fun isInvisibleParent(parent: Any?, invisibleCat: Any?): Boolean =
        parent != null && (parent === invisibleCat || (HookHelper.callMethod(parent, "getKey") as? String) == "invisible_category")

    private fun findPrefOutsideInvisible(cl: ClassLoader, group: Any, invisibleCat: Any?, key: String): Any? {
        val groupCls = runCatching { Class.forName("androidx.preference.PreferenceGroup", true, cl) }.getOrNull()
        fun search(cur: Any): Any? {
            val n = (HookHelper.callMethod(cur, "getPreferenceCount") as? Int) ?: return null
            for (i in 0 until n) {
                val child = HookHelper.callMethod(cur, "getPreference", i) ?: continue
                if (child === invisibleCat) continue
                val childKey = HookHelper.callMethod(child, "getKey") as? String
                if (childKey == "invisible_category") continue
                if (childKey == key) return child
                if (groupCls?.isInstance(child) == true) {
                    search(child)?.let { return it }
                }
            }
            return null
        }
        return search(group)
    }

    private fun isLoadingLayout(screen: Any): Boolean {
        val lp = findDirectChild(screen, KEY_LOADING) ?: return false
        return HookHelper.callMethod(lp, "isVisible") == true
    }

    private fun setVisibleIfChanged(pref: Any, visible: Boolean) {
        if (HookHelper.callMethod(pref, "isVisible") != visible) {
            HookHelper.callMethod(pref, "setVisible", visible)
        }
    }

    private fun isNativeAncMounted(cl: ClassLoader, screen: Any, cat: Any?): Boolean =
        findPrefOutsideInvisible(cl, screen, cat, DeviceSettingsCore.PREF_KEY_NATIVE_ANC) != null ||
            findPrefOutsideInvisible(cl, screen, cat, DeviceSettingsCore.PREF_KEY_NATIVE_ANC_WRAPPER) != null

    private fun isNativeLayoutMounted(cl: ClassLoader, screen: Any, cat: Any?): Boolean =
        findPrefOutsideInvisible(cl, screen, cat, DeviceSettingsCore.PREF_KEY_CUSTOM_GROUP) != null ||
            findPrefOutsideInvisible(cl, screen, cat, DeviceSettingsCore.PREF_KEY_NATIVE_ANC_WRAPPER) != null ||
            findPrefOutsideInvisible(cl, screen, cat, DeviceSettingsCore.PREF_KEY_NATIVE_ANC) != null ||
            findPrefOutsideInvisible(cl, screen, cat, DeviceSettingsCore.PREF_KEY_NATIVE_OPEN_APP_WRAPPER) != null ||
            findPrefOutsideInvisible(cl, screen, cat, DeviceSettingsCore.PREF_KEY_NATIVE_OPEN_APP) != null

    private fun refreshNativeFallback(cl: ClassLoader, ctx: Context, frag: Any) {
        runCatching {
            pendingFallbackRunnable = null
            if (lastDetailFragment !== frag || !isFragmentActive(frag)) return
            val selfDrawPanel = featEnabled(ctx, "feat_detail_anc_selfdraw")
            if (selfDrawPanel || !hasNativeDeviceSettings(cl)) return
            val screen = HookHelper.callMethod(frag, "getPreferenceScreen") ?: return
            if (isLoadingLayout(screen)) return
            val cat = HookHelper.callMethod(frag, "getInvisiblePrefCategory")
            if (isNativeLayoutMounted(cl, screen, cat) || isNativeAncMounted(cl, screen, cat)) {
                return
            }
            val devName = detailDeviceName(frag)
            val curSt = fetchDcState(ctx, devName)
            if (curSt != null && curSt.connected) {
                val exp = DeviceSettingsCore.resolveExposedAncModes(
                    curSt.modes, curSt.showWind, devName, curSt.gaiaReady,
                )
                if (exp.size >= 2) {
                    Log.w(TAG, "native 1001 unmounted after 1200ms -> fallback self-drawn ANC (targeted=$nativeDeviceSettingsTargeted)")
                    DeviceDetailsPanel.showAncRow = true
                    DeviceDetailsPanel.hideWindRow = false
                    val pageRoot = (HookHelper.callMethod(frag, "getView") as? View)?.rootView
                    DeviceDetailsPanel.refreshAll(pageRoot, curSt)
                    applyControlSliceState(cl, ctx, frag, preFetchedState = curSt)
                }
            }
        }.onFailure {
            Log.d(TAG, "native fallback check error: $it")
        }
    }

    private fun showOfficialExtras(cl: ClassLoader, frag: Any) {
        if (!isFragmentActive(frag)) return
        val cat = HookHelper.callMethod(frag, "getInvisiblePrefCategory")
        lastDetailFragment = frag
        val ctx = HookHelper.callMethod(frag, "getContext") as? Context ?: return
        settingsCtx = ctx.applicationContext ?: ctx
        ensureMetadataWatch(ctx)
        watchDetailState(cl, ctx, frag)

        val screenObj = HookHelper.callMethod(frag, "getPreferenceScreen") ?: return
        if (isLoadingLayout(screenObj)) return

        val devName = detailDeviceName(frag)
        val selfDrawPanel = featEnabled(ctx, "feat_detail_anc_selfdraw")
        val nativeSupported = hasNativeDeviceSettings(cl)
        val st = fetchDcState(ctx, devName)

        when {
            selfDrawPanel -> {
                pendingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                pendingFallbackRunnable = null
                SliceControllerBridge.stop()
                DeviceDetailsPanel.showAncRow = true
                DeviceDetailsPanel.hideWindRow = false
                Log.i(TAG, "sliceDisabled: user chose self-drawn panel")
            }
            nativeSupported -> {
                SliceControllerBridge.stop()
                val mounted = isNativeLayoutMounted(cl, screenObj, cat)
                val ancMounted = isNativeAncMounted(cl, screenObj, cat)
                DeviceDetailsPanel.showAncRow = false
                val exposed = if (st != null) {
                    DeviceSettingsCore.resolveExposedAncModes(
                        modes = st.modes,
                        showWind = st.showWind,
                        deviceName = devName,
                        ready = st.gaiaReady,
                    )
                } else emptyList()
                DeviceDetailsPanel.hideWindRow = ancMounted && (3 in exposed)
                if (mounted) {
                    pendingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                    pendingFallbackRunnable = null
                } else {
                    pendingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                    val fallbackTask = Runnable {
                        refreshNativeFallback(cl, ctx, frag)
                    }
                    pendingFallbackRunnable = fallbackTask
                    mainHandler.postDelayed(fallbackTask, 1200L)
                }
            }
            else -> {
                pendingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                pendingFallbackRunnable = null
                DeviceDetailsPanel.showAncRow = false
                DeviceDetailsPanel.hideWindRow = false
                val dev = detailDevice(frag)
                val devAddr = addressOf(dev)
                val synthGms = if (devAddr != null) {
                    Uri.parse(
                        "content://com.google.android.gms.nearby.fastpair/hearable_control?address=" +
                            devAddr + "&view_width=" + ctx.resources.displayMetrics.widthPixels,
                    )
                } else null
                val gmsUri = controlSliceUri(cl, ctx, dev) ?: synthGms
                val useGms = gmsUri != null && sliceHasContent(ctx, gmsUri)
                val uri = if (useGms) gmsUri else {
                    devAddr?.let {
                        Uri.parse("${HearableSliceProvider.uriFor(it, devName)}&v=${System.currentTimeMillis()}")
                    }
                }
                Log.i(TAG, "sliceChoose: gms=${gmsUri != null} useGms=$useGms own=${!useGms} uri=$uri")
                if (uri != null) {
                    val okSelf = sliceHasContent(ctx, uri)
                    Log.i(TAG, "sliceSelfTest: uri=$uri content=$okSelf")
                    val outcome = SliceControllerBridge.attach(cl, ctx, screenObj, cat, KEY_SLICE_CONTROL, uri)
                    sourceSliceAttached = outcome == SliceControllerBridge.BindOutcome.BOUND
                }
            }
        }

        refreshOfficialRows()
        applyControlSliceState(cl, ctx, frag, preFetchedState = st)

        if (!nativeSupported && !selfDrawPanel && sourceSliceAttached && cat != null && hasVisibleChild(cat)) {
            HookHelper.callMethod(cat, "setVisible", true)
            showGroupsWithVisibleChild(cl, cat)
            val hostView = HookHelper.callMethod(frag, "getView") as? View
            repairListOrder(hostView)
            mainHandler.postDelayed({ repairListOrder(hostView) }, 400L)
            mainHandler.postDelayed({ repairListOrder(hostView) }, 1200L)
        }
        val hostView = HookHelper.callMethod(frag, "getView") as? View
        if (hostView != null && st != null) {
            DeviceDetailsPanel.refreshAll(hostView.rootView, st)
        }
    }

    private fun applyControlSliceState(
        cl: ClassLoader,
        ctx: Context?,
        thisObj: Any?,
        preFetchedState: ControlPanel.State? = null,
    ) {
        if (ctx == null || !isFragmentActive(thisObj)) return
        try {
            val screen = HookHelper.callMethod(thisObj, "getPreferenceScreen") ?: return
            if (isLoadingLayout(screen)) return
            val devName = detailDeviceName(thisObj)
            val nativeSupported = hasNativeDeviceSettings(cl)
            val selfDrawPanel = featEnabled(ctx, "feat_detail_anc_selfdraw")
            val featPanel = featEnabled(ctx, "feat_detail_panel")
            val st = preFetchedState ?: fetchDcState(ctx, devName)
            val connected = st?.connected == true
            val ready = st?.gaiaReady == true
            val cat = HookHelper.callMethod(thisObj, "getInvisiblePrefCategory")
            val panelPref = findPref(screen, cat, DeviceDetailsPanel.KEY)

            val pageRoot = (HookHelper.callMethod(thisObj, "getView") as? View)?.rootView
            val panelView = pageRoot?.findViewWithTag<View>("fxxk_device_panel")
            if (st != null && panelView != null) {
                DeviceDetailsPanel.refresh(panelView, st)
            }

            if (!selfDrawPanel && nativeSupported) {
                val nativeMounted = isNativeLayoutMounted(cl, screen, cat)
                val ancMounted = isNativeAncMounted(cl, screen, cat)
                if (nativeMounted) {
                    DeviceDetailsPanel.showAncRow = false
                    pendingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                    pendingFallbackRunnable = null
                }
                if (ancMounted && !DeviceDetailsPanel.showAncRow && st != null) {
                    val exp = DeviceSettingsCore.resolveExposedAncModes(
                        st.modes, st.showWind, devName, st.gaiaReady,
                    )
                    DeviceDetailsPanel.hideWindRow = (3 in exp)
                } else {
                    DeviceDetailsPanel.hideWindRow = false
                }
                if (st != null && panelView != null) {
                    DeviceDetailsPanel.refresh(panelView, st)
                }

                val vis = DetailRows.visibility(hasSlice = false, connected = connected, ready = ready, nativeSupported = true)
                val panelHasContent = if (nativeMounted && !DeviceDetailsPanel.showAncRow) {
                    if (st == null || !connected) false
                    else if (panelView != null) DeviceDetailsPanel.hasVisibleContent(panelView)
                    else {
                        val prof = AncProfileLib.resolveDc(devName)
                        prof.hasGain || prof.hasLed || st.ldacState in 0..1 || st.lhdcState in 0..1 || st.lc3State in 0..1
                    }
                } else true
                val effectivePanelVis = featPanel && vis.panel && panelHasContent

                if (nativeMounted) {
                    if (panelPref != null) {
                        setVisibleIfChanged(panelPref, effectivePanelVis)
                        if (effectivePanelVis) {
                            val parent = HookHelper.callMethod(panelPref, "getParent")
                            if (parent != null && parent !== screen && !isInvisibleParent(parent, cat)) {
                                setVisibleIfChanged(parent, true)
                            }
                        }
                    }
                } else if (DeviceDetailsPanel.showAncRow) {
                    if (panelPref != null) {
                        if (effectivePanelVis) {
                            val parent = HookHelper.callMethod(panelPref, "getParent")
                            if (isInvisibleParent(parent, cat)) {
                                HookHelper.callMethod(parent, "removePreference", panelPref)
                                HookHelper.callMethod(screen, "addPreference", panelPref)
                            }
                        }
                        setVisibleIfChanged(panelPref, effectivePanelVis)
                    }
                    placeOurRows(screen, cat, nativeSupported = true)
                } else if (panelPref != null) {
                    setVisibleIfChanged(panelPref, false)
                }
                return
            }

            DeviceDetailsPanel.hideWindRow = false
            if (nativeSupported) {
                DeviceDetailsPanel.showAncRow = true
                val vis = DetailRows.visibility(hasSlice = false, connected = connected, ready = ready, nativeSupported = true)
                val effectivePanelVis = featPanel && vis.panel
                if (panelPref != null) {
                    if (effectivePanelVis) {
                        val parent = HookHelper.callMethod(panelPref, "getParent")
                        if (isInvisibleParent(parent, cat)) {
                            HookHelper.callMethod(parent, "removePreference", panelPref)
                            HookHelper.callMethod(screen, "addPreference", panelPref)
                        } else if (parent != null && parent !== screen) {
                            setVisibleIfChanged(parent, true)
                        }
                    }
                    setVisibleIfChanged(panelPref, effectivePanelVis)
                }
                placeOurRows(screen, cat, nativeSupported = true)
                return
            }

            val hasSlice = !selfDrawPanel && controlSliceUri(cl, ctx, detailDevice(thisObj)) != null
            val slicePref = findPref(screen, cat, KEY_SLICE_CONTROL)
            val loading = findPref(screen, cat, KEY_LOADING)
            val vis = DetailRows.visibility(hasSlice, connected, ready, nativeSupported = false)
            val effectivePanelVis = featPanel && vis.panel

            for ((pref, visible) in listOf(
                slicePref to vis.slice,
                loading to vis.loading,
                panelPref to effectivePanelVis,
            )) {
                if (pref == null) continue
                if (visible) {
                    val parent = HookHelper.callMethod(pref, "getParent")
                    if (isInvisibleParent(parent, cat)) {
                        HookHelper.callMethod(parent, "removePreference", pref)
                        HookHelper.callMethod(screen, "addPreference", pref)
                    } else if (parent != null && parent !== screen) {
                        setVisibleIfChanged(parent, true)
                    }
                }
                setVisibleIfChanged(pref, visible)
            }
            try {
                val sliceCat = HookHelper.callMethod(screen, "findPreference", "bt_device_slice_category")
                if (sliceCat != null) {
                    setVisibleIfChanged(sliceCat, hasSlice || sourceSliceAttached)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "sliceCategory fail", t)
            }
            placeOurRows(screen, cat, nativeSupported = false)
        } catch (th: Throwable) {
            Log.e(TAG, "applyControlSliceState failed", th)
        }
    }

    private fun watchDetailState(cl: ClassLoader, ctx: Context, frag: Any) {
        if (lastDetailObserver != null && detailWatchedFrag?.get() === frag) return
        clearDetailWatch()
        val appCtx = ctx.applicationContext ?: ctx
        detailWatchedFrag = WeakReference(frag)
        val ob = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                if (lastDetailFragment !== frag || !isFragmentActive(frag)) return
                try {
                    val st = fetchDcState(appCtx, detailDeviceName(frag))
                    refreshOfficialRows()
                    if (st != null) {
                        val pageRoot = (HookHelper.callMethod(frag, "getView") as? View)?.rootView
                        if (pageRoot != null) DeviceDetailsPanel.refreshAll(pageRoot, st)
                    }
                    applyControlSliceState(cl, appCtx, frag, preFetchedState = st)
                } catch (th: Throwable) {
                    Log.e(TAG, "detail state observer error", th)
                }
            }
        }
        try {
            appCtx.contentResolver.registerContentObserver(Uri.parse(PrefsProvider.DC_CMD_URI), false, ob)
            lastDetailObserver = ob
            lastDetailObserverCtx = appCtx
        } catch (th: Throwable) {
            Log.e(TAG, "watchDetailState observer failed", th)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (lastDetailFragment !== frag || !isFragmentActive(frag)) return
                try {
                    val st = fetchDcState(appCtx, detailDeviceName(frag))
                    refreshOfficialRows()
                    if (st != null) {
                        val pageRoot = (HookHelper.callMethod(frag, "getView") as? View)?.rootView
                        if (pageRoot != null) DeviceDetailsPanel.refreshAll(pageRoot, st)
                    }
                    applyControlSliceState(cl, appCtx, frag, preFetchedState = st)
                } catch (th: Throwable) {
                    Log.e(TAG, "detail bt broadcast error", th)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appCtx.registerReceiver(receiver, filter)
            }
            lastBtReceiver = receiver
            lastBtReceiverCtx = appCtx
        } catch (th: Throwable) {
            Log.e(TAG, "watchDetailState bt receiver failed", th)
        }
    }

    private fun placeOurRows(screen: Any?, invisibleCat: Any? = null, nativeSupported: Boolean = false) {
        if (screen == null) return
        try {
            val panelPref = findPref(screen, invisibleCat, DeviceDetailsPanel.KEY)
            if (panelPref != null) {
                val panelParent = HookHelper.callMethod(panelPref, "getParent")
                // Keep native DeviceSettingGroup (GENERATED_CATEGORY_10000) placement intact.
                if (panelParent != null && panelParent !== screen && !isInvisibleParent(panelParent, invisibleCat)) {
                    return
                }
            }
            val anchor = findDirectChild(screen, DeviceSettingsCore.PREF_KEY_NATIVE_ANC_WRAPPER)
                ?: findDirectChild(screen, DeviceSettingsCore.PREF_KEY_NATIVE_ANC)
                ?: findDirectChild(screen, KEY_ANCHOR_ROWS)
                ?: return
            val base = (HookHelper.callMethod(anchor, "getOrder") as? Int) ?: return
            val targetOrder = base + 1
            val keysToPlace = if (nativeSupported) {
                listOf(DeviceDetailsPanel.KEY)
            } else {
                listOf(KEY_SLICE_CONTROL, KEY_LOADING, DeviceDetailsPanel.KEY)
            }
            val targetPrefs = keysToPlace.mapNotNull { findPref(screen, invisibleCat, it) }
            if (targetPrefs.isEmpty()) return

            val targetSet = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
            targetPrefs.forEach { targetSet.add(it) }
            val desiredOrders = IdentityHashMap<Any, Int>()
            targetPrefs.forEachIndexed { idx, p -> desiredOrders[p] = targetOrder + idx }
            val orderEnd = targetOrder + targetPrefs.size

            val count = (HookHelper.callMethod(screen, "getPreferenceCount") as? Int) ?: return
            var hasOrderCollision = false
            var allPlacedCorrectly = true
            val bumpCandidates = ArrayList<Pair<Any, Int>>()
            for (i in 0 until count) {
                val child = HookHelper.callMethod(screen, "getPreference", i) ?: continue
                if (child === anchor || isInvisibleParent(child, invisibleCat) || child in targetSet) continue
                val childOrder = (HookHelper.callMethod(child, "getOrder") as? Int) ?: continue
                if (childOrder in targetOrder until orderEnd) {
                    hasOrderCollision = true
                }
                if (childOrder >= targetOrder) {
                    bumpCandidates.add(child to childOrder)
                }
            }
            for ((pref, desiredOrder) in desiredOrders) {
                val parent = HookHelper.callMethod(pref, "getParent")
                val curOrder = HookHelper.callMethod(pref, "getOrder") as? Int
                if (parent !== screen || curOrder != desiredOrder) {
                    allPlacedCorrectly = false
                }
            }
            if (allPlacedCorrectly && !hasOrderCollision) return

            if (hasOrderCollision) {
                for ((child, childOrder) in bumpCandidates) {
                    HookHelper.callMethod(child, "setOrder", childOrder + targetPrefs.size)
                }
            }
            for (pref in targetPrefs) {
                val desiredOrder = desiredOrders[pref] ?: continue
                val parent = HookHelper.callMethod(pref, "getParent")
                if (parent !== screen) {
                    if (parent != null) {
                        HookHelper.callMethod(parent, "removePreference", pref)
                    }
                    HookHelper.callMethod(pref, "setOrder", desiredOrder)
                    HookHelper.callMethod(screen, "addPreference", pref)
                } else {
                    HookHelper.callMethod(pref, "setOrder", desiredOrder)
                }
            }
        } catch (th: Throwable) {
            Log.d(TAG, "placeOurRows failed: $th")
        }
    }

    private fun clearBtWatch() {
        val r = lastBtReceiver ?: return
        try { lastBtReceiverCtx?.unregisterReceiver(r) } catch (_: Throwable) {}
        lastBtReceiver = null
        lastBtReceiverCtx = null
    }

    private fun clearDetailWatch() {
        clearBtWatch()
        val ob = lastDetailObserver ?: return
        try { lastDetailObserverCtx?.contentResolver?.unregisterContentObserver(ob) } catch (_: Throwable) {}
        lastDetailObserver = null
        lastDetailObserverCtx = null
        detailWatchedFrag = null
    }

    private fun repairListOrder(view: View?) {
        try {
            val rv = findRecyclerById(view) ?: return
            rv.requestLayout()
            Log.d(TAG, "list relayout n=${rv.childCount}")
        } catch (th: Throwable) {
            Log.d(TAG, "repairListOrder failed: $th")
        }
    }

    private fun showGroupsWithVisibleChild(cl: ClassLoader, group: Any?) {
        val groupCls = try {
            Class.forName("androidx.preference.PreferenceGroup", true, cl)
        } catch (_: Throwable) { return }
        val n = (HookHelper.callMethod(group, "getPreferenceCount") as? Int) ?: return
        for (i in 0 until n) {
            val child = HookHelper.callMethod(group, "getPreference", i) ?: continue
            if (!groupCls.isInstance(child)) continue
            if (!hasVisibleChild(child)) continue
            HookHelper.callMethod(child, "setVisible", true)
            showGroupsWithVisibleChild(cl, child)
        }
    }

    private fun findRecyclerById(root: View?): ViewGroup? {
        val v = root ?: return null
        if (v is ViewGroup) {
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

    private fun hasVisibleChild(group: Any?): Boolean {
        val n = (HookHelper.callMethod(group, "getPreferenceCount") as? Int) ?: return false
        for (i in 0 until n) {
            val c = HookHelper.callMethod(group, "getPreference", i) ?: continue
            if (HookHelper.callMethod(c, "isVisible") == true) return true
        }
        return false
    }

    private fun controlSliceUri(cl: ClassLoader, ctx: Context?, device: Any?): Uri? {
        if (ctx == null || device == null) return null
        return try {
            val bt = DexKitLocator.resolveWithFallbackAndRelease(
                cl,
                DexKitLocator.BT_UTILS,
                "com.android.settingslib.bluetooth.BluetoothUtils",
            )
            val raw = HookHelper.callStaticMethod(
                bt,
                "getFastPairCustomizedField",
                device,
                BluetoothMetadataBridge.KEY_HEARABLE_CONTROL_SLICE,
            ) as? String
            if (raw.isNullOrEmpty()) return null
            val w = ctx.resources.displayMetrics.widthPixels
            Uri.parse(raw.replace("view_width=", "view_width=$w"))
        } catch (th: Throwable) {
            Log.d(TAG, "controlSliceUri failed: $th")
            null
        }
    }

    private fun hookSliceManager() {
        runCatching {
            val smCls = Class.forName("android.app.slice.SliceManager")
            val targets = smCls.declaredMethods.filter { it.name == "bindSlice" }
            if (targets.isEmpty()) { Log.i(TAG, "hookSliceManager: no bindSlice"); return }
            var n = 0
            for (m in targets) runCatching {
                m.isAccessible = true
                hook(m).intercept { chain ->
                    val uri = chain.args.getOrNull(0) as? Uri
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
            }.onFailure { Log.d(TAG, "hookSliceManager one fail: $it") }
            Log.i(TAG, "hookSliceManager: hooked $n/${targets.size}")
        }.onFailure { Log.e(TAG, "hookSliceManager fail", it) }
    }

    private fun sliceHasContent(ctx: Context, uri: Uri): Boolean = try {
        val smCls = Class.forName("android.app.slice.SliceManager")
        val sm = runCatching { ctx.getSystemService("slice") }.getOrNull()
        val bind = smCls.declaredMethods.firstOrNull {
            it.name == "bindSlice" && it.parameterTypes.size == 2
        }?.apply { isAccessible = true }
        val slice = if (sm != null && bind != null)
            bind.invoke(sm, uri, Collections.emptySet<Any>()) else null
        val items = slice?.javaClass?.getMethod("getItems")?.invoke(slice) as? List<*>
        (items?.size ?: 0) > 0
    } catch (_: Throwable) { false }

    private fun addressOf(device: Any?): String? = try {
        HookHelper.callMethod(device, "getAddress") as? String
    } catch (_: Throwable) { null }

    // ==================== Profile Visibility & DC Commands ====================

    private fun hookDetailProfileVisibility(cl: ClassLoader) {
        try {
            val implCls = Class.forName("com.android.settings.bluetooth.BluetoothFeatureProviderImpl", true, cl)
            val devCls = Class.forName("android.bluetooth.BluetoothDevice", true, cl)
            val m = implCls.getDeclaredMethod("getInvisibleProfilePreferenceKeys", Context::class.java, devCls)
            hook(m).intercept { chain ->
                try {
                    val dev = chain.args.getOrNull(1)
                    val name = HookHelper.callMethod(dev, "getName") as? String
                    if (isMoondropDevice(dev, name)) {
                        return@intercept HookGuard.safe(chain, Collections.emptySet<String>())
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
                    val cached = cachedDeviceOf(chain.thisObject)
                    val dev = runCatching { HookHelper.callMethod(cached, "getDevice") }.getOrNull()
                    val name = runCatching { HookHelper.callMethod(cached, "getName") as? String }.getOrNull()
                    if (isMoondropDevice(dev, name)) {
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

    private fun sendDeviceCommand(ctx: Context, cmd: DeviceDetailsPanel.Command) {
        try {
            val b = Uri.parse(PrefsProvider.DC_CMD_URI).buildUpon()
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

    private fun featEnabled(ctx: Context, key: String): Boolean = runCatching {
        val cur = ctx.contentResolver.query(
            Uri.parse("content://$PKG_APP.prefs/$key"),
            null, null, null, null,
        ) ?: return@runCatching true
        cur.use {
            if (it.moveToFirst()) it.getInt(it.getColumnIndexOrThrow("_value")) == 1 else true
        }
    }.getOrDefault(true)

    private fun fetchDcState(ctx: Context, deviceName: String?): ControlPanel.State? {
        try {
            val b = Uri.parse(PrefsProvider.DC_CMD_URI)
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
                pendingCodec = resolvedPending,
            )
            lastDcState = st
            return st
        } catch (th: Throwable) {
            Log.e(TAG, "fetchDcState error", th)
            return null
        }
    }

    // ==================== DeviceSettings AIDL Metadata & Header Hooks ====================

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
                val bonded = BluetoothAdapter.getDefaultAdapter()?.bondedDevices.orEmpty()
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
                Uri.parse(PrefsProvider.META_SNAPSHOT_URI),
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
            cachedMetaSnapshotAt = SystemClock.elapsedRealtime()
            snap
        } catch (_: Throwable) {
            null
        }
    }

    private fun getOrLoadMetaSnapshot(ctx: Context?): BluetoothMetadataBridge.MetaSnapshot {
        val now = SystemClock.elapsedRealtime()
        val cached = cachedMetaSnapshot
        if (cached != null && cachedMetaSnapshotAt > 0L && now >= cachedMetaSnapshotAt &&
            (now - cachedMetaSnapshotAt) < META_SNAPSHOT_CACHE_TTL_MS
        ) {
            return cached
        }
        val appCtx = ctx ?: settingsCtx ?: currentAppContext()
        if (appCtx != null) {
            queryMetaSnapshot(appCtx)?.let { return it }
        }
        if (cached != null) return cached
        return if (appCtx != null) {
            BluetoothMetadataBridge.MetaSnapshot(
                untetheredHeader = featEnabled(appCtx, "feat_detail_untethered_header"),
                officialPanel = featEnabled(appCtx, "feat_official_panel"),
                selfDrawPanel = featEnabled(appCtx, "feat_detail_anc_selfdraw"),
                isTws = true,
            )
        } else {
            BluetoothMetadataBridge.MetaSnapshot()
        }
    }

    private fun hookDeviceSettingsMetadata(cl: ClassLoader, isSystemUi: Boolean) {
        if (!btUtilsMetaHooked) {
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
                        if (!DeviceSettingsCore.isConfigMetadataKey(fieldKey)) {
                            return@intercept chain.proceed()
                        }
                        val device = chain.args.getOrNull(0)
                        if (!isMoondropDevice(device)) return@intercept chain.proceed()
                        val snap = getOrLoadMetaSnapshot(settingsCtx ?: currentAppContext())
                        val resolved = DeviceSettingsCore.resolveMetadataField(
                            fieldKey = fieldKey!!,
                            isMoondrop = true,
                            officialEnabled = snap.officialPanel,
                            selfDrawPanel = snap.selfDrawPanel,
                            isSystemUi = isSystemUi,
                        )
                        if (resolved != null) {
                            if (!isSystemUi) nativeDeviceSettingsTargeted = true
                            if (!loggedNativeMeta) {
                                loggedNativeMeta = true
                                xlog("device settings metadata bridged ($fieldKey sysUi=$isSystemUi)")
                            }
                            return@intercept HookGuard.safe(chain, resolved)
                        }
                        chain.proceed()
                    }
                }
                btUtilsMetaHooked = true
                xlog("hookDeviceSettingsMetadata: BluetoothUtils hooked (${targets.size})")
            } catch (th: Throwable) {
                xlog("hookDeviceSettingsMetadata BluetoothUtils fail: $th")
            }
        }

        if (metaHooksInstalled) return
        try {
            val devCls = BluetoothDevice::class.java
            val getMetaM = devCls.getDeclaredMethod("getMetadata", Int::class.javaPrimitiveType)
            hook(getMetaM).intercept { chain ->
                val key = chain.args.getOrNull(0) as? Int ?: return@intercept chain.proceed()
                if (!BluetoothMetadataBridge.isRelevantMetadataKey(key) || inMetaHook.get() == true) {
                    return@intercept chain.proceed()
                }
                val origBytes = chain.proceed() as? ByteArray
                inMetaHook.set(true)
                try {
                    val dev = chain.thisObject ?: return@intercept origBytes
                    val appCtx = settingsCtx ?: currentAppContext() ?: return@intercept origBytes
                    if (isSystemUi && systemUiPingReceiver == null) registerSystemUiWatchers(appCtx)
                    if (!isMoondropDevice(dev)) return@intercept origBytes

                    val snap = getOrLoadMetaSnapshot(appCtx)
                    if (key == BluetoothMetadataBridge.METADATA_FAST_PAIR_CUSTOMIZED_FIELDS) {
                        val exposeOfficial = snap.officialPanel && (isSystemUi || !snap.selfDrawPanel)
                        val persistOfficial = snap.officialPanel
                        val addr = addressOf(dev)
                        val sliceUri = addr?.let { BluetoothMetadataBridge.buildModuleSliceUri(it) }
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
                                    val ok = HookHelper.callMethod(dev, "setMetadata", key, persistedBytes) as? Boolean
                                    if (ok == true) {
                                        persistedMetaByAddrSettings[addr.uppercase()] = persistOfficial
                                        if (!loggedPersistMetaOk) {
                                            loggedPersistMetaOk = true
                                            xlog("persisted DeviceSettings metadata(25) for $addr (official=$persistOfficial)")
                                        }
                                    }
                                } catch (err: Throwable) {
                                    if (!loggedPersistMetaFail) {
                                        loggedPersistMetaFail = true
                                        xlog("persist metadata(25) failed for $addr: $err")
                                    }
                                } finally {
                                    inSetMetaSettings.set(false)
                                }
                            } else {
                                persistedMetaByAddrSettings[addr.uppercase()] = persistOfficial
                            }
                        }
                        if (exposedBytes != null && !loggedNativeMeta) {
                            loggedNativeMeta = true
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
                } catch (_: Throwable) {
                    origBytes
                } finally {
                    inMetaHook.set(false)
                }
            }

            try {
                val getBattM = devCls.getDeclaredMethod("getBatteryLevel")
                hook(getBattM).intercept { chain ->
                    val origLevel = (chain.proceed() as? Int) ?: return@intercept -1
                    if (inMetaHook.get() == true) return@intercept origLevel
                    inMetaHook.set(true)
                    try {
                        val dev = chain.thisObject ?: return@intercept origLevel
                        val appCtx = settingsCtx ?: currentAppContext() ?: return@intercept origLevel
                        if (!isMoondropDevice(dev)) return@intercept origLevel
                        val snap = getOrLoadMetaSnapshot(appCtx)
                        val sameConnected = snap.connected &&
                            (snap.deviceAddress.isNullOrEmpty() || isSameOrAliasAddress(addressOf(dev), snap.deviceAddress))
                        if (!sameConnected) return@intercept origLevel
                        BluetoothMetadataBridge.resolveBatteryLevel(origLevel, snap) ?: origLevel
                    } catch (_: Throwable) {
                        origLevel
                    } finally {
                        inMetaHook.set(false)
                    }
                }
                xlog("hookBluetoothBatteryLevel: hooked")
            } catch (th: Throwable) {
                xlog("hookBluetoothBatteryLevel fail: $th")
            }

            metaHooksInstalled = true
            xlog("hookDeviceSettingsMetadata: BluetoothDevice.getMetadata hooked (sysUi=$isSystemUi)")
        } catch (th: Throwable) {
            xlog("hookDeviceSettingsMetadata getMetadata fail: $th")
        }
    }

    private fun hookTakePersistableUriPermission() {
        if (persistableBypassInstalled) return
        try {
            val crCls = android.content.ContentResolver::class.java
            val targets = crCls.declaredMethods.filter { it.name == "takePersistableUriPermission" }
            for (m in targets) {
                hook(m).intercept { chain ->
                    val uri = chain.args.getOrNull(0) as? Uri
                    if (uri?.authority == "${PKG_APP}.prefs") {
                        return@intercept HookGuard.safe(chain, null)
                    }
                    chain.proceed()
                }
            }
            persistableBypassInstalled = true
            xlog("hookTakePersistableUriPermission: hooked (${targets.size})")
        } catch (th: Throwable) {
            xlog("hookTakePersistableUriPermission fail: $th")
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
                m.isAccessible = true
                hook(m).intercept { chain ->
                    val res = chain.proceed()
                    try {
                        val ctrl = chain.thisObject ?: return@intercept res
                        val cachedDev = cachedDeviceOf(ctrl)
                        val dev = runCatching { HookHelper.callMethod(cachedDev, "getDevice") }.getOrNull()
                        val devName = runCatching {
                            HookHelper.callMethod(cachedDev, "getName") as? String
                        }.getOrNull()
                        val devAddr = runCatching {
                            HookHelper.callMethod(cachedDev, "getAddress") as? String
                        }.getOrNull()
                        val ctx = runCatching {
                            HookHelper.getObjectField(ctrl, "mContext") as? Context
                        }.getOrNull() ?: settingsCtx ?: currentAppContext()
                        if (ctx != null && isMoondropDevice(dev ?: cachedDev, devName)) {
                            ensureMetadataWatch(ctx)
                            val snap = getOrLoadMetaSnapshot(ctx)
                            val matchesConnected = snap.connected &&
                                (snap.deviceAddress.isNullOrEmpty() || isSameOrAliasAddress(devAddr, snap.deviceAddress))
                            if (matchesConnected) {
                                activeAdvHeaderCtrl = WeakReference(ctrl)
                                activeAdvHeaderAddr = devAddr
                                lastHeaderRefreshSig = BluetoothMetadataBridge.headerRefreshSignature(snap)
                                if (!snap.useUntetheredHeader) {
                                    applySingleIconHeaderSummary(ctrl, ctx, devAddr, snap)
                                }
                            } else if (activeAdvHeaderCtrl?.get() === ctrl) {
                                activeAdvHeaderCtrl = null
                                activeAdvHeaderAddr = null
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
        devAddr: String?,
        initialSnap: BluetoothMetadataBridge.MetaSnapshot,
    ) {
        val layoutPref = runCatching { HookHelper.getObjectField(ctrl, "mLayoutPreference") }.getOrNull() ?: return
        var summaryId = ctx.resources.getIdentifier("entity_header_summary", "id", ctx.packageName)
        if (summaryId == 0) {
            summaryId = ctx.resources.getIdentifier("entity_header_summary", "id", PKG_SETTINGS)
        }
        if (summaryId == 0) return
        val summaryView = runCatching {
            HookHelper.callMethod(layoutPref, "findViewById", summaryId) as? android.widget.TextView
        }.getOrNull() ?: return
        val labels = if (langZh(ctx)) {
            BluetoothMetadataBridge.HeaderSummaryLabels("左 ", "右 ", "盒 ", " · ")
        } else {
            BluetoothMetadataBridge.HeaderSummaryLabels("L ", "R ", "Case ", " · ")
        }
        val patchSummary = Runnable {
            runCatching {
                val latest = getOrLoadMetaSnapshot(ctx)
                val matches = latest.connected &&
                    (latest.deviceAddress.isNullOrEmpty() || isSameOrAliasAddress(devAddr, latest.deviceAddress))
                if (!matches || latest.useUntetheredHeader) return@runCatching
                val updated = BluetoothMetadataBridge.formatTwsHeaderSummary(
                    baseSummary = summaryView.text?.toString(),
                    left = latest.left,
                    right = latest.right,
                    caseBatt = latest.caseBatt,
                    labels = labels,
                )
                if (!updated.isNullOrEmpty() && updated != summaryView.text?.toString()) {
                    summaryView.text = updated
                    summaryView.visibility = View.VISIBLE
                }
            }
        }
        if (!initialSnap.useUntetheredHeader) {
            summaryView.post(patchSummary)
            summaryView.postDelayed(patchSummary, 250L)
        }
    }

    private fun ensureMetadataWatch(ctx: Context) {
        if (metaObserver != null) return
        val appCtx = ctx.applicationContext ?: ctx
        val ob = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                try {
                    cachedMetaSnapshotAt = 0L
                    val ctrl = activeAdvHeaderCtrl?.get() ?: return
                    if (!isFragmentActive(lastDetailFragment)) return
                    val snap = queryMetaSnapshot(appCtx) ?: return
                    val sig = BluetoothMetadataBridge.headerRefreshSignature(snap)
                    if (sig == lastHeaderRefreshSig) return
                    lastHeaderRefreshSig = sig
                    mainHandler.post {
                        runCatching { HookHelper.callMethod(ctrl, "refresh") }
                    }
                } catch (th: Throwable) {
                    Log.d(TAG, "metaObserver onChange error: $th")
                }
            }
        }
        try {
            appCtx.contentResolver.registerContentObserver(Uri.parse(PrefsProvider.DC_CMD_URI), false, ob)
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
        if (appOnCreateHooked) return
        try {
            val appCls = Class.forName("android.app.Application", true, cl)
            val m = appCls.getDeclaredMethod("onCreate")
            hook(m).intercept { chain ->
                val res = chain.proceed()
                (chain.thisObject as? Context)?.let { registerSystemUiWatchers(it) }
                res
            }
            appOnCreateHooked = true
            xlog("hookSystemUiApplication: hooked")
        } catch (th: Throwable) {
            xlog("hookSystemUiApplication fail: $th")
        }
    }

    private fun registerSystemUiWatchers(ctx: Context) {
        val appCtx = ctx.applicationContext ?: ctx
        settingsCtx = appCtx
        if (!sysUiReadyHandled) {
            sysUiReadyHandled = true
            xlog("SystemUI host ready")
        }
        if (systemUiPingReceiver == null) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent?) {
                    if (intent?.action != EnvProbe.ACTION_SYSTEMUI_PING) return
                    runCatching {
                        val pong = Intent(EnvProbe.ACTION_SYSTEMUI_PONG)
                            .setPackage(PKG_APP)
                            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        HookIpc.sendToApp(c, pong)
                    }
                }
            }
            val filter = IntentFilter(EnvProbe.ACTION_SYSTEMUI_PING)
            try {
                if (Build.VERSION.SDK_INT >= 33) {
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
            val ob = object : ContentObserver(mainHandler) {
                override fun onChange(selfChange: Boolean) {
                    cachedMetaSnapshotAt = 0L
                    runCatching { queryMetaSnapshot(appCtx) }
                }
            }
            runCatching {
                appCtx.contentResolver.registerContentObserver(Uri.parse(PrefsProvider.DC_CMD_URI), false, ob)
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
