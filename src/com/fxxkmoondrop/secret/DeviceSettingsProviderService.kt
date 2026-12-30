package com.fxxkmoondrop.secret

import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Binder
import android.os.DeadObjectException
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.android.settingslib.bluetooth.devicesettings.ActionSwitchPreference
import com.android.settingslib.bluetooth.devicesettings.DeviceInfo
import com.android.settingslib.bluetooth.devicesettings.DeviceSetting
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingId
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingIntentAction
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingState
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingsProviderServiceStatus
import com.android.settingslib.bluetooth.devicesettings.IDeviceSettingsListener
import com.android.settingslib.bluetooth.devicesettings.IDeviceSettingsProviderService
import com.android.settingslib.bluetooth.devicesettings.MultiTogglePreference
import com.android.settingslib.bluetooth.devicesettings.MultiTogglePreferenceState
import com.android.settingslib.bluetooth.devicesettings.ToggleInfo
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * AOSP DeviceSettings state provider & update service for Android 16/17 Settings and SystemUI.
 */
class DeviceSettingsProviderService : Service() {

    private val binder = object : IDeviceSettingsProviderService.Stub() {
        override fun getServiceStatus(): DeviceSettingsProviderServiceStatus {
            HookIpc.enforceCaller(
                this@DeviceSettingsProviderService,
                allowSettings = true,
                allowSystemUi = true,
            )
            return DeviceSettingsProviderServiceStatus(enabled = true)
        }

        override fun registerDeviceSettingsListener(
            device: DeviceInfo?,
            callback: IDeviceSettingsListener?,
        ) {
            HookIpc.enforceCaller(
                this@DeviceSettingsProviderService,
                allowSettings = true,
                allowSystemUi = true,
            )
            val callerUid = Binder.getCallingUid()
            val isSystemUi = HookIpc.isPackageUid(
                this@DeviceSettingsProviderService,
                callerUid,
                HookIpc.SYSTEM_UI,
            )
            if (callback == null) return

            val token = Binder.clearCallingIdentity()
            try {
                val ctx = applicationContext ?: this@DeviceSettingsProviderService
                bindContext(ctx)
                AncBridge.bind(ctx)
                val targetBinder = callback.asBinder()
                listeners.removeIf { it.binder === targetBinder }
                val entry = ListenerEntry(
                    binder = targetBinder,
                    callback = callback,
                    isSystemUi = isSystemUi,
                    deviceAddress = device?.bluetoothAddress?.trim()?.uppercase(),
                )
                listeners.add(entry)
                Log.i(TAG, "register listener sysUi=$isSystemUi addr=${entry.deviceAddress} count=${listeners.size}")
                AppLog.i(TAG, "register listener sysUi=$isSystemUi addr=${entry.deviceAddress} count=${listeners.size}")
                enqueuePush(force = true, onlyBinder = targetBinder)
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }

        override fun unregisterDeviceSettingsListener(
            device: DeviceInfo?,
            callback: IDeviceSettingsListener?,
        ) {
            HookIpc.enforceCaller(
                this@DeviceSettingsProviderService,
                allowSettings = true,
                allowSystemUi = true,
            )
            if (callback == null) return
            val targetBinder = callback.asBinder()
            val removed = listeners.removeIf { it.binder === targetBinder }
            Log.i(TAG, "unregister listener removed=$removed count=${listeners.size}")
        }

        override fun updateDeviceSettings(
            device: DeviceInfo?,
            params: DeviceSettingState?,
        ) {
            HookIpc.enforceCaller(
                this@DeviceSettingsProviderService,
                allowSettings = true,
                allowSystemUi = true,
            )
            if (params == null) return
            val token = Binder.clearCallingIdentity()
            try {
                val ctx = applicationContext ?: this@DeviceSettingsProviderService
                bindContext(ctx)
                AncBridge.bind(ctx)

                if (params.settingId != DeviceSettingId.ANC) {
                    logIgnored(params.settingId, "unsupported_setting")
                    return
                }
                val toggleState = params.preferenceState as? MultiTogglePreferenceState
                if (toggleState == null) {
                    logIgnored(params.settingId, "unexpected_state_type")
                    return
                }

                val addr = device?.bluetoothAddress?.trim()?.uppercase()
                if (!matchesConnectedDevice(ctx, addr)) {
                    logIgnored(params.settingId, "device_mismatch")
                    return
                }

                val g = GaiaBleClient.getInstance()
                val ready = g.isGaiaReady()
                val modes = g.supportedUiModes()
                val devName = g.getConnectedDeviceName()
                val showWind = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                    .getBoolean("show_wind", true)
                val exposed = DeviceSettingsCore.resolveExposedAncModes(
                    modes = modes,
                    showWind = showWind,
                    deviceName = devName,
                    ready = ready,
                )
                val uiMode = exposed.getOrNull(toggleState.state)
                if (uiMode == null) {
                    logIgnored(params.settingId, "invalid_index_${toggleState.state}")
                    return
                }

                val liveMode = AncBridge.getCurrentMode()
                val nowMs = SystemClock.elapsedRealtime()
                val result = synchronized(guardLock) {
                    updateGuard.checkAncUpdate(
                        requestedUiMode = uiMode,
                        liveAncUiMode = liveMode,
                        ready = ready,
                        ancSupported = exposed.size >= 2,
                        nowMs = nowMs,
                    )
                }
                if (!result.allowed) {
                    val reason = (result as DeviceSettingsCore.GuardResult.Reject).reason
                    logIgnored(params.settingId, reason, "req=$uiMode live=$liveMode")
                    return
                }

                Log.i(TAG, "accept id=${params.settingId} req=$uiMode live=$liveMode")
                AppLog.i(TAG, "accept id=${params.settingId} req=$uiMode live=$liveMode")
                AncBridge.setAncMode(uiMode, "device-settings")
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        DeviceMatcher.loadPersisted(this)
        val ctx = applicationContext ?: this
        bindContext(ctx)
        AncBridge.bind(ctx)
    }

    override fun onBind(intent: Intent?): IBinder {
        bindContext(applicationContext ?: this)
        return binder
    }

    companion object {
        private const val TAG = "DevSetProv"
        private const val IGNORE_LOG_THROTTLE_MS = 400L

        private data class ListenerEntry(
            val binder: IBinder,
            val callback: IDeviceSettingsListener,
            val isSystemUi: Boolean,
            val deviceAddress: String?,
            @Volatile var lastSignature: String? = null,
        )

        private val listeners = CopyOnWriteArrayList<ListenerEntry>()
        private val pushExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "DevSetProv-Push").apply { isDaemon = true }
        }
        private val guardLock = Any()
        private val updateGuard = DeviceSettingsCore.UpdateGuard()
        private val iconCache = ConcurrentHashMap<Pair<Int, Int>, Bitmap>()

        @Volatile
        private var sCtx: Context? = null

        @Volatile
        private var lastIgnoreLogMs = 0L

        @JvmStatic
        fun bindContext(ctx: Context?) {
            if (ctx != null) sCtx = ctx.applicationContext ?: ctx
        }

        @JvmStatic
        fun notifyStateChanged() {
            if (listeners.isEmpty()) return
            enqueuePush(force = false, onlyBinder = null)
        }

        private fun enqueuePush(force: Boolean, onlyBinder: IBinder?) {
            pushExecutor.execute {
                val ctx = sCtx ?: return@execute
                val targets = if (onlyBinder != null) {
                    listeners.filter { it.binder === onlyBinder }
                } else {
                    listeners.toList()
                }
                if (targets.isEmpty()) return@execute

                val g = GaiaBleClient.getInstance()
                val isConnected = g.isConnected()
                val gaiaReady = g.isGaiaReady()
                val connAddr = g.deviceAddress?.trim()?.uppercase()
                val lastKnown = HeadsetGate.lastKnownMac(ctx)?.trim()?.uppercase()
                val connName = g.getConnectedDeviceName()
                val modes = if (isConnected) g.supportedUiModes() else IntArray(0)
                val liveAncMode = if (isConnected) AncBridge.getCurrentMode() else -1
                val showWind = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                    .getBoolean("show_wind", true)
                val ancTitle = Lang.t(ctx, "降噪控制", "降噪控制", "Noise control")
                val fullNames = AncProfileLib.modeNamesFull(ctx)
                val openAppTitle = Lang.t(ctx, "打开 MoonEar", "打開 MoonEar", "Open MoonEar")
                val openAppSummary = Lang.t(
                    ctx,
                    "EQ、固件功能与弹窗设置",
                    "EQ、韌體功能與彈窗設定",
                    "EQ, device features and popup settings",
                )
                val launchIntent = Intent(ctx, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val openAppSetting = DeviceSetting(
                    settingId = DeviceSettingsCore.SETTING_ID_OPEN_APP,
                    preference = ActionSwitchPreference(
                        title = openAppTitle,
                        summary = openAppSummary,
                        icon = monoIconBitmap(ctx, R.drawable.ic_open_in_new),
                        action = DeviceSettingIntentAction(launchIntent),
                        hasSwitch = false,
                        checked = false,
                        isAllowedChangingState = true,
                    ),
                )

                var anyPushedGuard = false
                for (entry in targets) {
                    try {
                        val reqAddr = entry.deviceAddress
                        val reqName = if (!reqAddr.isNullOrEmpty() && reqAddr != connAddr) {
                            resolveBtName(reqAddr)
                        } else {
                            null
                        }
                        val matches = when {
                            !isConnected -> false
                            reqAddr.isNullOrEmpty() -> true
                            else -> DeviceSettingsCore.matchesDeviceAddress(reqAddr, connAddr, reqName, connName) ||
                                (lastKnown != null && DeviceSettingsCore.matchesDeviceAddress(reqAddr, lastKnown, reqName, connName))
                        }
                        val isTarget = reqAddr.isNullOrEmpty() ||
                            matches ||
                            DeviceSettingsConfigService.isTargetMoondropDevice(ctx, reqAddr)
                        val model = DeviceSettingsCore.buildAncToggleModel(
                            connected = matches,
                            ready = matches && gaiaReady,
                            ancMode = if (matches) liveAncMode else -1,
                            modes = if (matches) modes else IntArray(0),
                            showWind = showWind,
                            deviceName = if (matches) connName else reqName,
                        )
                        val toggleLabels = model?.exposedModes?.map { m ->
                            fullNames.getOrNull(m) ?: "Mode $m"
                        } ?: emptyList()
                        val sig = DeviceSettingsCore.renderSignature(
                            isSystemUi = entry.isSystemUi,
                            ancTitle = ancTitle,
                            model = model,
                            toggleLabels = toggleLabels,
                            openAppTitle = openAppTitle,
                            openAppSummary = openAppSummary,
                            isTarget = isTarget,
                        )
                        if (!force && entry.lastSignature == sig) continue

                        val list = ArrayList<DeviceSetting>(2)
                        if (model != null) {
                            val toggles = model.exposedModes.mapIndexed { idx, m ->
                                ToggleInfo(
                                    label = toggleLabels[idx],
                                    icon = modeIconBitmap(ctx, m),
                                )
                            }
                            list.add(
                                DeviceSetting(
                                    settingId = DeviceSettingId.ANC,
                                    preference = MultiTogglePreference(
                                        title = ancTitle,
                                        toggleInfos = toggles,
                                        state = model.stateIndex,
                                        isActive = model.isActive,
                                        isAllowedChangingState = model.isAllowedChangingState,
                                    ),
                                )
                            )
                        }
                        if (!entry.isSystemUi && isTarget) {
                            list.add(openAppSetting)
                        }

                        // Arm guard before invoking remote listener so synchronous callbacks see the push window.
                        val nowMs = SystemClock.elapsedRealtime()
                        val pushedAncMode = model?.let { it.exposedModes.getOrNull(it.stateIndex) }
                        synchronized(guardLock) {
                            if (!isConnected) {
                                updateGuard.reset()
                                if (force) {
                                    updateGuard.onPushAnc(ancMode = null, force = true, nowMs = nowMs)
                                }
                            } else if (force || (matches && model != null)) {
                                updateGuard.onPushAnc(
                                    ancMode = if (matches) pushedAncMode else null,
                                    force = force,
                                    nowMs = nowMs,
                                )
                            }
                        }
                        anyPushedGuard = true

                        dispatchSettings(entry, list, sig)
                        val callerLabel = if (entry.isSystemUi) "systemui" else "settings"
                        AppLog.i(
                            TAG,
                            "push caller=$callerLabel force=$force matches=$matches ready=${matches && gaiaReady} " +
                                "anc=${if (matches) liveAncMode else -1} ids=${list.map { it.settingId }}",
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "push build failed for listener", t)
                        if (force) {
                            synchronized(guardLock) {
                                updateGuard.onPushAnc(ancMode = null, force = true, nowMs = SystemClock.elapsedRealtime())
                            }
                            dispatchSettings(entry, emptyList(), sig = null)
                        }
                    }
                }
                if (!anyPushedGuard && !isConnected) {
                    synchronized(guardLock) {
                        updateGuard.reset()
                    }
                }
            }
        }

        private fun dispatchSettings(
            entry: ListenerEntry,
            settings: List<DeviceSetting>,
            sig: String?,
        ): Boolean {
            return try {
                entry.callback.onDeviceSettingsChanged(settings)
                if (sig != null) entry.lastSignature = sig
                true
            } catch (_: DeadObjectException) {
                listeners.remove(entry)
                Log.i(TAG, "removed dead listener sysUi=${entry.isSystemUi}")
                false
            } catch (t: Throwable) {
                Log.w(TAG, "onDeviceSettingsChanged failed (listener kept)", t)
                false
            }
        }

        private fun modeIconBitmap(ctx: Context, mode: Int): Bitmap {
            val resId = when (mode) {
                0 -> R.drawable.ic_anc_off
                1 -> R.drawable.ic_anc_on
                2 -> R.drawable.ic_anc_passthrough
                3 -> R.drawable.ic_air
                4 -> R.drawable.ic_sensors
                5 -> R.drawable.ic_air
                else -> R.drawable.ic_anc_on
            }
            return monoIconBitmap(ctx, resId)
        }

        private fun monoIconBitmap(ctx: Context, resId: Int): Bitmap {
            val densityDpi = ctx.resources.displayMetrics.densityDpi
            val key = resId to densityDpi
            iconCache[key]?.let { if (!it.isRecycled) return it }

            val px = (24f * ctx.resources.displayMetrics.density).toInt().coerceIn(48, 72)
            val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val drawable = ContextCompat.getDrawable(ctx, resId)?.mutate()
            if (drawable != null) {
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, px, px)
                drawable.draw(canvas)
            }
            iconCache[key] = bmp
            return bmp
        }

        private fun resolveBtName(addr: String): String? = try {
            @Suppress("DEPRECATION")
            BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(addr)?.name
        } catch (_: Throwable) {
            null
        }

        private fun matchesConnectedDevice(ctx: Context, addr: String?): Boolean {
            val g = GaiaBleClient.getInstance()
            if (!g.isConnected()) return false
            val connAddr = g.deviceAddress?.trim()?.uppercase()
            val lastKnown = HeadsetGate.lastKnownMac(ctx)?.trim()?.uppercase()
            val connName = g.getConnectedDeviceName()
            if (addr.isNullOrEmpty()) return true
            val reqName = if (addr != connAddr) resolveBtName(addr) else null
            return DeviceSettingsCore.matchesDeviceAddress(addr, connAddr, reqName, connName) ||
                (lastKnown != null && DeviceSettingsCore.matchesDeviceAddress(addr, lastKnown, reqName, connName))
        }

        private fun logIgnored(settingId: Int, reason: String, extra: String = "") {
            val now = SystemClock.elapsedRealtime()
            if (now - lastIgnoreLogMs < IGNORE_LOG_THROTTLE_MS) return
            lastIgnoreLogMs = now
            val suffix = if (extra.isEmpty()) "" else " $extra"
            Log.d(TAG, "ignored id=$settingId reason=$reason$suffix")
            AppLog.w(TAG, "ignored id=$settingId reason=$reason$suffix")
        }
    }
}
