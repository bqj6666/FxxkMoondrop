package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothDevice
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.database.Cursor
import android.database.MatrixCursor
import android.util.Log
import android.net.Uri
import android.os.ParcelFileDescriptor

/**
 * alpha2.26.5: 跨进程配置读取。
 * GMS（Google 弹窗）进程与模块进程 UID 不同，无法直接读模块私有 SharedPreferences
 * （createPackageContext 可读 assets 但读不了 data 目录，静默失败导致 show_wind 恒为 true）。
 * 改用 exported ContentProvider：GMS 进程通过 content:// 查询模块配置，由系统拉起模块进程读取。
 *
 * alpha2.38.10: 新增 "lang" 分支（显示语言：0=auto 1=zh-CN 2=en 3=zh-TW），供弹窗跨进程读取。
 *
 * 3.0.5: 新增 moondrop_icon —— 用 openFile() 把应用内 filesDir/moondrop_icon.png
 * 提供给 GMS 进程的 Hook 读取，于是「弹窗自定义图标」**不再需要 Root**
 * （旧实现要往 /data/user/0/com.google.android.gms/files/ 写文件，只有 Root 才能做）。
 * 同时暴露 icon_ver，供 Hook 判断图标是否换过。
 *
 * 用法:
 *   content://com.fxxkmoondrop.secret.prefs/show_wind        -> _value=1/0
 *   content://com.fxxkmoondrop.secret.prefs/lang             -> _value=0/1/2/3
 *   content://com.fxxkmoondrop.secret.prefs/icon_ver         -> _value=<int>
 *   content://com.fxxkmoondrop.secret.prefs/moondrop_icon    -> openFile() 读 PNG 字节
 */
class PrefsProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        context?.let {
            AppLog.init(it)
            DeviceMatcher.loadPersisted(it)
        }
        CtrlBus.bind(context)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?
    ): Cursor? {
        HookIpc.enforceCaller(requireNotNull(context), allowSettings = true, allowSystemUi = true)
        val key = uri.lastPathSegment ?: return null
        if (key == "dc_cmd") {
            val token = Binder.clearCallingIdentity()
            try {
                return handleDcCmd(uri)
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
        if (key == "meta_snapshot") {
            val token = Binder.clearCallingIdentity()
            try {
                return handleMetaSnapshot()
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
        val sp = context?.getSharedPreferences("cfg", Context.MODE_PRIVATE) ?: return null
        val value: Int = when {
            key == "lang" -> sp.getInt("lang", 0)
            key == IconStore.KEY_VER -> sp.getInt(IconStore.KEY_VER, 0)
            // 第 3 项：分类功能开关。`feat_*` 一律按布尔读，默认**开**（保持既有行为，
            // 用户显式关掉才停用对应功能），供 hook 侧跨进程判定。
            key == "show_wind" || key.startsWith("feat_") ->
                if (sp.getBoolean(key, true)) 1 else 0
            // 用户在软件内手动把追踪模式设为「关闭追踪」的偏好（默认没关过）：
            // 设备详情页据此不再自动补档，尊重用户的选择。
            key == "track_user_off" -> if (sp.getBoolean(key, false)) 1 else 0
            else -> return null
        }
        val c = MatrixCursor(arrayOf("_key", "_value"))
        c.addRow(arrayOf<Any>(key, value))
        return c
    }

    /**
     * 3.0.5: 图标文件对外只读。GMS / Settings / SystemUI 进程的 Hook 直接 openInputStream 读 PNG 字节，
     * 走的是系统 ContentResolver 通道，与 show_wind / lang 同一条链路。
     */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        HookIpc.enforceCaller(requireNotNull(context), allowSettings = true, allowSystemUi = true)
        if (mode != "r") throw SecurityException("Icon is read-only")
        val key = uri.lastPathSegment
        val slot = IconStore.slotForProviderKey(key) ?: return super.openFile(uri, mode)
        val ctx = context ?: return null
        val f = IconStore.resolveSlotFile(ctx, slot) ?: return null
        if (!f.exists() || f.length() <= 0) return null
        return try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (t: Throwable) {
            Log.w("PrefsProvider", "openFile icon failed: $t")
            null
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = requireNotNull(context)
        if (arg == EnvProbe.ACTION_SYSTEMUI_PONG) {
            HookIpc.enforceCaller(ctx, allowSettings = false, allowSystemUi = true)
        } else {
            HookIpc.enforceCaller(ctx, allowSettings = false)
        }
        require(method == HookIpc.EVENT && arg in HOOK_EVENTS) { "Unknown hook event" }
        val intent = Intent(arg).setPackage(HookIpc.APP)
        if (extras != null) intent.putExtras(extras)
        // Run as the app on its main thread, just like the former broadcast receivers.
        Handler(Looper.getMainLooper()).post {
            when (arg) {
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                "com.fxxkmoondrop.secret.FASTPAIR_MODE_CHANGED",
                "com.fxxkmoondrop.secret.FASTPAIR_MODE_REQUEST",
                "com.fxxkmoondrop.secret.FASTPAIR_SHEET_CLOSED" -> HeadsetReceiver().onReceive(ctx, intent)
                else -> ctx.sendBroadcast(intent)
            }
        }
        return Bundle.EMPTY
    }

    private fun handleMetaSnapshot(): Cursor? {
        val ctx = context ?: return null
        val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val g = GaiaBleClient.getInstance()
        val devAddr = g.deviceAddress
        val secondaryAddr = HeadsetGate.lastKnownMac(ctx)
        val devName = g.getConnectedDeviceName() ?: resolveDeviceName(devAddr ?: secondaryAddr)
        val batt = BatteryStore.resolve(devAddr, secondaryAddr)
        var caseBatt = BatteryStore.getGaiaCase(devAddr)
        if (caseBatt < 0 && secondaryAddr != null) {
            caseBatt = BatteryStore.getGaiaCase(secondaryAddr)
        }
        val isTws = true
        val c = MatrixCursor(arrayOf("_key", "_value"))
        c.addRow(arrayOf<Any>("connected", if (g.isConnected()) 1 else 0))
        c.addRow(arrayOf<Any>("gaia", if (g.isGaiaReady()) 1 else 0))
        c.addRow(arrayOf<Any>("left", batt.left))
        c.addRow(arrayOf<Any>("right", batt.right))
        c.addRow(arrayOf<Any>("case", caseBatt))
        c.addRow(arrayOf<Any>("sys", batt.system))
        c.addRow(arrayOf<Any>("iconVer", sp.getInt(IconStore.KEY_VER, 0)))
        c.addRow(arrayOf<Any>("untetheredHeader", if (sp.getBoolean("feat_detail_untethered_header", true)) 1 else 0))
        c.addRow(arrayOf<Any>("officialPanel", if (sp.getBoolean("feat_official_panel", true)) 1 else 0))
        c.addRow(arrayOf<Any>("selfDraw", if (sp.getBoolean("feat_detail_anc_selfdraw", true)) 1 else 0))
        c.addRow(arrayOf<Any>("deviceName", devName ?: ""))
        c.addRow(arrayOf<Any>("deviceAddress", devAddr ?: secondaryAddr ?: ""))
        c.addRow(arrayOf<Any>("isTws", if (isTws) 1 else 0))
        return c
    }

    private fun resolveDeviceName(address: String?): String? {
        if (address.isNullOrEmpty()) return null
        return try {
            @Suppress("DEPRECATION")
            android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(address)?.name
        } catch (_: Throwable) {
            null
        }
    }

    private fun handleDcCmd(uri: Uri): Cursor? {
        val action = uri.getQueryParameter("action") ?: return null
        val g = GaiaBleClient.getInstance()
        try {
            when (action) {
                "set_anc" -> {
                    val mode = uri.getQueryParameter("mode")?.toIntOrNull() ?: -1
                    AncBridge.setAncMode(mode, "prefs")
                }
                "set_spatial" -> {
                    val enabled = uri.getQueryParameter("enabled")?.toBoolean() ?: false
                    DeviceControlBridge.setSpatialEnabled(enabled)
                }
                "set_tracking" -> {
                    val mode = uri.getQueryParameter("mode")?.toIntOrNull() ?: -1
                    DeviceControlBridge.setTrackingMode(mode)
                }
                "set_gain" -> {
                    val level = uri.getQueryParameter("level")?.toIntOrNull() ?: -1
                    DeviceControlBridge.setGain(level)
                }
                "set_led" -> {
                    val state = uri.getQueryParameter("state")?.toIntOrNull() ?: -1
                    DeviceControlBridge.setLed(state)
                }
                "set_ldac" -> {
                    val enabled = uri.getQueryParameter("enabled")?.toBooleanStrictOrNull()
                    val generation = uri.getQueryParameter("generation")?.toLongOrNull()
                    if (enabled != null && generation != null) {
                        DeviceControlBridge.setLdacEnabled(enabled, generation)
                    }
                }
                "set_codec" -> {
                    val codec = uri.getQueryParameter("codec")?.toIntOrNull()
                    val enabled = uri.getQueryParameter("enabled")?.toBooleanStrictOrNull()
                    val generation = uri.getQueryParameter("generation")?.toLongOrNull()
                    if (codec != null && enabled != null && generation != null) {
                        DeviceControlBridge.setCodecEnabled(codec, enabled, generation)
                    }
                }
            }
        } catch (th: Throwable) { Log.e("PrefsProvider", "dc_cmd err", th) }
        val c = MatrixCursor(arrayOf("_key", "_value"))
        c.addRow(arrayOf<Any>("anc", AncBridge.getCurrentMode()))
        c.addRow(arrayOf<Any>("spatial", if (DeviceControlBridge.isSpatialOn()) 1 else 0))
        c.addRow(arrayOf<Any>("headTracking", DeviceControlBridge.spatialUiMode()))
        c.addRow(arrayOf<Any>("gain", DeviceControlBridge.getGainLevel()))
        c.addRow(arrayOf<Any>("led", DeviceControlBridge.getLedState()))
        c.addRow(arrayOf<Any>("ldac", DeviceControlBridge.getCodecState(CodecState.LDAC)))
        c.addRow(arrayOf<Any>("lhdc", DeviceControlBridge.getCodecState(CodecState.LHDC)))
        c.addRow(arrayOf<Any>("lc3", DeviceControlBridge.getCodecState(CodecState.LC3)))
        c.addRow(arrayOf<Any>("ldacPending", if (DeviceControlBridge.isLdacPending()) 1 else 0))
        c.addRow(arrayOf<Any>("pendingCodec", DeviceControlBridge.getPendingCodec()))
        c.addRow(arrayOf<Any>("generation", g.getConnectionGeneration()))
        c.addRow(arrayOf<Any>("connected", if (g.isConnected()) 1 else 0))
        // 第 2 项：GAIA 就绪（服务发现完成，命令真的发得出去）。面板可交互判据用它。
        c.addRow(arrayOf<Any>("gaia", if (g.isGaiaReady()) 1 else 0))
        // 第 1 项：本设备实际支持的 UI 档位（能力探测驱动，数据驱动多设备适配）。
        // 以逗号分隔；空串 = 能力未知，UI 侧退化为「按型号档案」显示。
        c.addRow(arrayOf<Any>("modes", g.supportedUiModes().joinToString(",")))
        // 抗风档的显示偏好：由模块进程读自己的 cfg，Settings 进程直接读不到那份私有偏好，
        // 所以走这条通道带过去，免得详情页把用户「隐藏抗风」的选择忽略掉。
        val windOn = try {
            context?.getSharedPreferences("cfg", Context.MODE_PRIVATE)?.getBoolean("show_wind", true) ?: true
        } catch (_: Throwable) { true }
        c.addRow(arrayOf<Any>("showWind", if (windOn) 1 else 0))
        return c
    }

    override fun getType(uri: Uri): String {
        HookIpc.enforceCaller(requireNotNull(context), allowSettings = true, allowSystemUi = true)
        if (IconStore.slotForProviderKey(uri.lastPathSegment) != null) return "image/png"
        return "vnd.android.cursor.item/vnd.fxxkmoondrop.pref"
    }

    // The framework clears caller identity for anonymous MIME lookups; disclose no data there.
    override fun getTypeAnonymous(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?
    ): Int = 0

    companion object {
        private val HOOK_EVENTS = setOf(
            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED,
            "com.fxxkmoondrop.secret.FASTPAIR_MODE_CHANGED",
            "com.fxxkmoondrop.secret.FASTPAIR_MODE_REQUEST",
            "com.fxxkmoondrop.secret.FASTPAIR_SHEET_CLOSED",
            "com.fxxkmoondrop.secret.ACTION_LE_ADDR_FOUND",
            "com.fxxkmoondrop.secret.FASTPAIR_CONNECTED",
            "com.fxxkmoondrop.secret.FASTPAIR_PONG",
            EnvProbe.ACTION_SYSTEMUI_PONG,
        )

        /** dc_cmd 跨进程 uri */
        const val DC_CMD_URI = "content://com.fxxkmoondrop.secret.prefs/dc_cmd"
        const val META_SNAPSHOT_URI = "content://com.fxxkmoondrop.secret.prefs/meta_snapshot"
    }
}
