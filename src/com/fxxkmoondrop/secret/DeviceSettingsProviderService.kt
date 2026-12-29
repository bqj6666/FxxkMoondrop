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
                if (!matchesActiveOrBondedMoondrop(ctx, addr)) {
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
        bindContext(applicationContext ?: this)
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

                val snapshot = try {
                    buildSnapshot(ctx)
                } catch (t: Throwable) {
                    Log.w(TAG, "buildSnapshot failed", t)
                    if (force) {
                        val nowMs = SystemClock.elapsedRealtime()
                        synchronized(guardLock) {
                            updateGuard.onPushAnc(ancMode = null, force = true, nowMs = nowMs)
                        }
                        for (entry in targets) {
                            dispatchSettings(entry, emptyList(), sig = null)
                        }
                    }
                    return@execute
                }

                var anyDispatched = false
                for (entry in targets) {
                    try {
                        val sig = DeviceSettingsCore.renderSignature(
                            isSystemUi = entry.isSystemUi,
                            ancTitle = snapshot.ancTitle,
                            model = snapshot.model,
                            toggleLabels = snapshot.toggleLabels,
                            openAppTitle = snapshot.openAppTitle,
                            openAppSummary = snapshot.openAppSummary,
                        )
                        if (!force && entry.lastSignature == sig) continue

                        val list = if (snapshot.model == null) {
                            emptyList()
                        } else if (entry.isSystemUi) {
                            listOf(snapshot.ancSetting)
                        } else {
                            listOf(snapshot.ancSetting, snapshot.openAppSetting)
                        }
                        if (snapshot.model != null) {
                            Log.d(
                                TAG,
                                "push sysUi=${entry.isSystemUi} anc=${snapshot.ancMode} " +
                                    "stateIdx=${snapshot.model.stateIndex} active=${snapshot.model.isActive} " +
                                    "allowed=${snapshot.model.isAllowedChangingState} count=${list.size}"
                            )
                        }
                        if (dispatchSettings(entry, list, sig)) {
                            anyDispatched = true
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "push build failed for listener", t)
                        if (force && dispatchSettings(entry, emptyList(), sig = null)) {
                            anyDispatched = true
                        }
                    }
                }

                if (anyDispatched || force) {
                    val nowMs = SystemClock.elapsedRealtime()
                    val pushedAncMode = snapshot.model?.let {
                        it.exposedModes.getOrNull(it.stateIndex)
                    }
                    synchronized(guardLock) {
                        updateGuard.onPushAnc(
                            ancMode = pushedAncMode,
                            force = force,
                            nowMs = nowMs,
                        )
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

        private data class PushSnapshot(
            val ancMode: Int,
            val ancTitle: String,
            val model: DeviceSettingsCore.AncToggleModel?,
            val toggleLabels: List<String>,
            val openAppTitle: String,
            val openAppSummary: String,
            val ancSetting: DeviceSetting,
            val openAppSetting: DeviceSetting,
        )

        private fun buildSnapshot(ctx: Context): PushSnapshot {
            val g = GaiaBleClient.getInstance()
            val connected = g.isConnected()
            val ready = g.isGaiaReady()
            val modes = g.supportedUiModes()
            val ancMode = AncBridge.getCurrentMode()
            val devName = g.getConnectedDeviceName()
            val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            val showWind = sp.getBoolean("show_wind", true)

            val model = DeviceSettingsCore.buildAncToggleModel(
                connected = connected,
                ready = ready,
                ancMode = ancMode,
                modes = modes,
                showWind = showWind,
                deviceName = devName,
            )

            val ancTitle = Lang.t(ctx, "降噪控制", "降噪控制", "Noise control")
            val fullNames = AncProfileLib.modeNamesFull(ctx)
            val toggleLabels = model?.exposedModes?.map { m ->
                fullNames.getOrNull(m) ?: "Mode $m"
            } ?: emptyList()

            val toggles = model?.exposedModes?.mapIndexed { idx, m ->
                ToggleInfo(
                    label = toggleLabels[idx],
                    icon = modeIconBitmap(ctx, m),
                )
            } ?: emptyList()

            val ancPref = MultiTogglePreference(
                title = ancTitle,
                toggleInfos = toggles,
                state = model?.stateIndex ?: 0,
                isActive = model?.isActive ?: false,
                isAllowedChangingState = model?.isAllowedChangingState ?: false,
            )
            val ancSetting = DeviceSetting(
                settingId = DeviceSettingId.ANC,
                preference = ancPref,
            )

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
            val openAppPref = ActionSwitchPreference(
                title = openAppTitle,
                summary = openAppSummary,
                icon = null,
                action = DeviceSettingIntentAction(launchIntent),
                hasSwitch = false,
                checked = false,
                isAllowedChangingState = true,
            )
            val openAppSetting = DeviceSetting(
                settingId = DeviceSettingsCore.SETTING_ID_OPEN_APP,
                preference = openAppPref,
            )

            return PushSnapshot(
                ancMode = ancMode,
                ancTitle = ancTitle,
                model = model,
                toggleLabels = toggleLabels,
                openAppTitle = openAppTitle,
                openAppSummary = openAppSummary,
                ancSetting = ancSetting,
                openAppSetting = openAppSetting,
            )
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
            val densityDpi = ctx.resources.displayMetrics.densityDpi
            val key = resId to densityDpi
            iconCache[key]?.let { if (!it.isRecycled) return it }

            val px = (24f * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(24)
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

        private fun matchesActiveOrBondedMoondrop(ctx: Context, addr: String?): Boolean {
            if (addr.isNullOrEmpty()) return true
            val g = GaiaBleClient.getInstance()
            val gaiaAddr = g.deviceAddress
            if (gaiaAddr != null && gaiaAddr.equals(addr, ignoreCase = true)) return true
            val lastKnown = HeadsetGate.lastKnownMac(ctx)
            if (lastKnown != null && lastKnown.equals(addr, ignoreCase = true)) return true
            val name = try {
                @Suppress("DEPRECATION")
                BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(addr)?.name
            } catch (_: Throwable) {
                null
            }
            if (name != null) return DeviceMatcher.isMoondrop(name)
            val bondedMatch = try {
                @Suppress("DEPRECATION")
                BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.firstOrNull {
                    it.address.equals(addr, ignoreCase = true)
                }?.let { DeviceMatcher.isMoondrop(runCatching { it.name }.getOrNull()) }
            } catch (_: Throwable) {
                null
            }
            if (bondedMatch != null) return bondedMatch
            // Dual-mode / LE alias matching prefix of active GAIA device
            val refAddr = gaiaAddr ?: lastKnown
            if (refAddr != null && refAddr.length >= 12 && addr.length >= 12 &&
                refAddr.substring(0, 12).equals(addr.substring(0, 12), ignoreCase = true) &&
                DeviceMatcher.isMoondrop(g.getConnectedDeviceName())
            ) {
                return true
            }
            return g.isConnected() && DeviceMatcher.isMoondrop(g.getConnectedDeviceName())
        }

        private fun logIgnored(settingId: Int, reason: String, extra: String = "") {
            val now = SystemClock.elapsedRealtime()
            if (now - lastIgnoreLogMs < IGNORE_LOG_THROTTLE_MS) return
            lastIgnoreLogMs = now
            val suffix = if (extra.isEmpty()) "" else " $extra"
            Log.d(TAG, "ignored id=$settingId reason=$reason$suffix")
            AppLog.d(TAG, "ignored id=$settingId reason=$reason$suffix")
        }
    }
}
