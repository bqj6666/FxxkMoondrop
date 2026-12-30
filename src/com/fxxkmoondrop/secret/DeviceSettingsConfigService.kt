package com.fxxkmoondrop.secret

import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.util.Log
import com.android.settingslib.bluetooth.devicesettings.DeviceInfo
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingConfigOptions
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingsConfig
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingsConfigServiceStatus
import com.android.settingslib.bluetooth.devicesettings.IDeviceSettingsConfigProviderService
import com.android.settingslib.bluetooth.devicesettings.IGetDeviceSettingsConfigCallback

/**
 * AOSP DeviceSettings config provider service for Android 16/17 Settings and SystemUI.
 */
class DeviceSettingsConfigService : Service() {

    private val binder = object : IDeviceSettingsConfigProviderService.Stub() {
        override fun getDeviceSettingsConfig(
            device: DeviceInfo?,
            callback: IGetDeviceSettingsConfigCallback?,
        ) {
            handleGetConfig(device, callback)
        }

        override fun getDeviceSettingsConfigWithOptions(
            device: DeviceInfo?,
            callback: IGetDeviceSettingsConfigCallback?,
            options: DeviceSettingConfigOptions?,
        ) {
            handleGetConfig(device, callback)
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        DeviceMatcher.loadPersisted(this)
        CtrlBus.bind(this)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun handleGetConfig(
        device: DeviceInfo?,
        callback: IGetDeviceSettingsConfigCallback?,
    ) {
        val callerUid = Binder.getCallingUid()
        HookIpc.enforceCaller(this, allowSettings = true, allowSystemUi = true)
        if (callback == null) return

        val token = Binder.clearCallingIdentity()
        try {
            DeviceMatcher.loadPersisted(this)
            val isSettingsCaller = HookIpc.isPackageUid(this, callerUid, HookIpc.SETTINGS)
            val isSystemUi = HookIpc.isPackageUid(this, callerUid, HookIpc.SYSTEM_UI)
            val callerLabel = when {
                isSystemUi -> "systemui"
                isSettingsCaller -> "settings"
                else -> "other($callerUid)"
            }
            val addr = device?.bluetoothAddress?.trim()?.uppercase()
            val sp = getSharedPreferences("cfg", Context.MODE_PRIVATE)
            val officialEnabled = sp.getBoolean("feat_official_panel", true)
            val selfDrawPanel = sp.getBoolean("feat_detail_anc_selfdraw", true)
            if (!DeviceSettingsCore.shouldServeConfig(officialEnabled, selfDrawPanel, isSettingsCaller)) {
                Log.i(TAG, "skip config caller=$callerLabel official=$officialEnabled selfDraw=$selfDrawPanel")
                AppLog.i(TAG, "skip config caller=$callerLabel official=$officialEnabled selfDraw=$selfDrawPanel")
                runCatching { callback.onResult(DeviceSettingsConfigServiceStatus(success = false), null) }
                return
            }
            val isMoondrop = isTargetMoondropDevice(this, addr)
            if (!isMoondrop) {
                Log.i(TAG, "non-Moondrop config caller=$callerLabel addr=$addr")
                AppLog.i(TAG, "non-Moondrop config caller=$callerLabel addr=$addr")
                runCatching { callback.onResult(DeviceSettingsConfigServiceStatus(success = false), null) }
                return
            }
            val config = DeviceSettingsCore.buildConfig(
                appPackage = HookIpc.APP,
                providerClassName = DeviceSettingsProviderService::class.java.name,
                isSystemUi = isSystemUi,
            )
            Log.i(TAG, "serve config caller=$callerLabel addr=$addr sysUi=$isSystemUi")
            AppLog.i(TAG, "serve config caller=$callerLabel addr=$addr sysUi=$isSystemUi")
            runCatching { callback.onResult(DeviceSettingsConfigServiceStatus(success = true), config) }
                .onFailure { Log.w(TAG, "onResult callback failed", it) }
        } catch (t: Throwable) {
            Log.w(TAG, "getConfig failed", t)
            AppLog.w(TAG, "getConfig failed: $t")
            runCatching { callback.onResult(DeviceSettingsConfigServiceStatus(success = false), null) }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    companion object {
        private const val TAG = "DevSetCfg"

        internal fun isTargetMoondropDevice(ctx: Context, addr: String?): Boolean {
            DeviceMatcher.loadPersisted(ctx)
            val g = GaiaBleClient.getInstance()
            val gaiaName = g.getConnectedDeviceName()
            val gaiaAddr = g.deviceAddress
            if (!addr.isNullOrEmpty()) {
                if (gaiaAddr != null && gaiaAddr.equals(addr, ignoreCase = true) &&
                    DeviceMatcher.isMoondrop(gaiaName)
                ) {
                    return true
                }
                val directName = resolveBtName(addr)
                if (directName != null) {
                    return DeviceMatcher.isMoondrop(directName)
                }
                val bonded = findBondedDevice(addr)
                if (bonded != null) {
                    val bondedName = runCatching { bonded.name }.getOrNull()
                    if (bondedName != null) return DeviceMatcher.isMoondrop(bondedName)
                }
                val lastKnown = HeadsetGate.lastKnownMac(ctx)
                if (lastKnown != null && lastKnown.equals(addr, ignoreCase = true) &&
                    DeviceMatcher.isMoondrop(gaiaName ?: resolveBtName(lastKnown))
                ) {
                    return true
                }
                if ((g.isConnected() || g.isGaiaReady()) && DeviceMatcher.isMoondrop(gaiaName)) {
                    val refAddr = gaiaAddr ?: lastKnown
                    if (refAddr != null && refAddr.length >= 12 && addr.length >= 12 &&
                        refAddr.substring(0, 12).equals(addr.substring(0, 12), ignoreCase = true)
                    ) {
                        return true
                    }
                }
                return false
            }
            return (g.isConnected() || g.isGaiaReady()) && DeviceMatcher.isMoondrop(gaiaName)
        }

        private fun resolveBtName(addr: String): String? = try {
            @Suppress("DEPRECATION")
            BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(addr)?.name
        } catch (_: Throwable) {
            null
        }

        private fun findBondedDevice(addr: String) = try {
            @Suppress("DEPRECATION")
            BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.firstOrNull {
                it.address.equals(addr, ignoreCase = true)
            }
        } catch (_: Throwable) {
            null
        }
    }
}
