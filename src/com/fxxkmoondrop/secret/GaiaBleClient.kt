package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.HashSet
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * GAIA V3 over BLE GATT 客户端（自实现，不依赖官方 App）。
 * 协议逆向自官方 App 内置高通 gaiaclient：
 *  - Service: 00001100-d102-11e1-9b23-00025b00a5a5
 *  - Command: 00001101-... (write) / Response: 00001102-... (notify) / Data: 00001103-... (notify)
 *  - 包格式: [vendor 2B BE][commandValue 2B BE][payload]  (官方 BytesUtils.setUINT16 = Big Endian)
 *  - commandValue = (feature << 9) | (type << 7) | command
 *  - vendor=0x1D, BATTERY feature=0x0D, ANC_V2 feature=0x20
 *
 * alpha2.27 架构重构：
 *  - 常量提取到 GaiaConstants.kt
 *  - 能力探测提取到 CapabilityProbe.kt
 *  - 包解析提取到 GaiaPacketHandler.kt
 *  - 本类保留：连接管理 + GATT 回调 + 公开 API 门面
 */
class GaiaBleClient private constructor(
    private val elapsedRealtime: () -> Long = android.os.SystemClock::elapsedRealtime
) {

    interface Callback {
        fun onConnected(address: String)
        fun onDisconnected(address: String)
        fun onBatteryLevel(batteryId: Int, level: Int)
        fun onAncMode(mode: Int)
        fun onError(message: String)
    }

    interface AncControlCallback {
        fun onAncModeResult(mode: Int)
        fun onAncError(message: String)
    }

    /** alpha2.31: 扩展设备控制回调（增益/LED/空间音频/编解码器） */
    interface DeviceControlCallback {
        fun onGainResult(level: Int) {}
        fun onLedResult(state: Int) {}
        fun onSpatialResult(state: Int) {}
        fun onHeadTrackingResult(state: Int) {}
        fun onLdacResult(state: Int) {}
        fun onLdacPending(pending: Boolean) {}
        fun onCodecResult(codec: Int, state: Int) {
            if (codec == CodecState.LDAC) onLdacResult(state)
        }
        fun onCodecPending(codec: Int, pending: Boolean) {
            if (codec == CodecState.LDAC) onLdacPending(pending)
        }
        fun onDualDeviceStateResult(state: Int) {}
        fun onDualDeviceTimeoutResult(timeout: Int) {}
        fun onDualDevicePeerResult(slot: Int, peer: GaiaCommands.ConnectedPeer?) {}
        fun onDualMicEncResult(state: Int) {}
        fun onAnc3AntiWindResult(state: Int) {}
        fun onAnc3SwitchConfResult(conf5: ByteArray) {}
        fun onAncSwitchConfResult(feature: Int, conf5: ByteArray) {}
        fun onTouch2DefaultActionsResult(actions10: IntArray) {}
        fun onTouch2CurrentActionsResult(actions10: IntArray) {}
        fun onTouch3DefaultActionsResult(actions14: IntArray) {}
        fun onTouch3CurrentActionsResult(actions14: IntArray) {}
        fun onTouch4KnockResult(state: Int) {}
        fun onTouch4DefaultActionsResult(actions10: IntArray) {}
        fun onTouch4CurrentActionsResult(actions10: IntArray) {}
        fun onVoiceConfResult(conf: GaiaCommands.VoiceConf) {}
        fun onDeviceControlError(message: String) {}
    }

    private var context: Context? = null
    private var callback: Callback? = null
    private var monitorCallback: Callback? = null
    private var callbackGeneration = 0L
    private val connectionLeases = HashSet<Any>()
    @Volatile private var gatt: BluetoothGatt? = null
    private var cmdChar: BluetoothGattCharacteristic? = null
    private var respChar: BluetoothGattCharacteristic? = null
    private var dataChar: BluetoothGattCharacteristic? = null
    private var srcCmdChar: BluetoothGattCharacteristic? = null
    private var srcRespChar: BluetoothGattCharacteristic? = null
    private var srcNotifyChar: BluetoothGattCharacteristic? = null
    private var srcCapChar: BluetoothGattCharacteristic? = null
    private var srcInfoChar: BluetoothGattCharacteristic? = null
    private var srcClient: BleSourceSwitchClient? = null
    var deviceAddress: String? = null
    @Volatile private var connectedDeviceName: String? = null
        private set
    @Volatile private var connected = false

    /**
     * GAIA 链路真正就绪（服务发现成功、可以收发 GAIA 报文了）。
     *
     * 与 [connected] 的区别：`connected` 只代表蓝牙链路挂上了，此时服务还没发现完，
     * 发 GAIA 命令会失败。UI 的「可交互」判据必须用这个，否则用户会在窗口期内
     * 点到没反应的按钮。
     */
    @Volatile private var gaiaReady = false

    /**
     * 协议指纹是否已被**证伪**：GATT 服务发现成功，但既没有 GAIA 服务也没有 9ECA 服务。
     *
     * 只有它为 true 时才允许把设备写进 [DeviceMatcher] 的拒绝名单 —— 这是「设备确实不支持」
     * 的唯一铁证。以传输层失败（连接超时、status=147、耳机刚出仓未就绪、信号差）作依据
     * 去拉黑设备是错的：未收录型号只能靠指纹探测放行，撞上一次抖动就会被永久剔出。
     */
    @Volatile private var protocolRefuted = false
    // alpha2.38.9: RFCOMM/SPP transport (for Classic BT devices like Pudding)
    @Volatile private var useRfcomm = false
    @Volatile private var rfcommProtocolVerified = false
    private var rfcommTransport: GaiaRfcommTransport? = null
    private val rfcommWriteExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "GaiaRfcomm-Writer").apply { isDaemon = true }
    }
    @Volatile private var connectionGeneration = 0L
    private var ancCallback: AncControlCallback? = null
    private var dcBridge: DeviceControlCallback? = null
    private var pendingCodec: Int? = null
    private var pendingCodecTarget: Int? = null
    private var codecChangeTimeout: Runnable? = null
    private var obtNotificationRegistered = false
    private var obtInitialFetchSent = false

    fun setDcBridge(cb: DeviceControlCallback?) { this.dcBridge = cb }  // alpha2.31
    private val handler = Handler(Looper.getMainLooper())
    private val gattOperations = GattOperationQueue(
        { task, delay -> handler.postAtTime(Runnable { synchronized(this) { task.run() } },
            task, android.os.SystemClock.uptimeMillis() + delay) },
        { task -> handler.removeCallbacksAndMessages(task) },
        { message -> failSession(message) }
    )
    private var pendingDeadline: Runnable? = null

    // alpha2.27: 能力探测委托给独立状态机
    private val probe: CapabilityProbe = CapabilityProbe(
        handler = handler,
        isConnected = { connected },
        isGattReady = { gatt != null || useRfcomm },
        lock = this,
        onNoResponseTimeout = {
            if (useRfcomm && !rfcommProtocolVerified) {
                if (protocolRefuted) {
                    DeviceMatcher.reject(context, connectedDeviceName)
                }
                failSession("RFCOMM device did not respond to GAIA")
            }
        },
        onFeaturesUpdated = {
            handler.post {
                DeviceControlBridge.notifyFeaturesUpdated()
                if (isGaiaReady() && hasDualDeviceSupport()) {
                    if (!obtInitialFetchSent) {
                        obtInitialFetchSent = true
                        fetchDualDeviceAll()
                    } else {
                        registerDualDeviceNotifications()
                    }
                }
                if (isGaiaReady() &&
                    (DeviceFeatures.supports(GaiaCommands.F_VOICE) || hasFeature(GaiaCommands.F_VOICE)) &&
                    !ExtendedFeaturesState.isVoiceKnown()
                ) {
                    fetchVoiceConf()
                }
                if (isGaiaReady() &&
                    (DeviceFeatures.supports(GaiaCommands.F_TOUCHV4) || hasFeature(GaiaCommands.F_TOUCHV4)) &&
                    ExtendedFeaturesState.getTouch4CurrentActions() == null
                ) {
                    fetchTouch4KnockState()
                    fetchTouch4DefaultActions()
                    fetchTouch4CurrentActions()
                }
                if (isGaiaReady() &&
                    (DeviceFeatures.supports(GaiaCommands.F_TOUCHV3) || hasFeature(GaiaCommands.F_TOUCHV3)) &&
                    ExtendedFeaturesState.getTouch3CurrentActions() == null
                ) {
                    fetchTouch3DefaultActions()
                    fetchTouch3CurrentActions()
                }
                if (isGaiaReady() &&
                    (DeviceFeatures.supports(GaiaCommands.F_TOUCHV2) || hasFeature(GaiaCommands.F_TOUCHV2)) &&
                    ExtendedFeaturesState.getTouch2CurrentActions() == null
                ) {
                    fetchTouch2DefaultActions()
                    fetchTouch2CurrentActions()
                }
            }
        },
        writeCommand = { f, c, p -> writeCommand(f, c, p) }
    )

    // alpha2.27: 包解析委托给独立处理器
    private val packetHandler = GaiaPacketHandler(
        handler,
        { callback },
        { ancCallback },
        probe,
        { readAncMap() },
        { readAncGetMap() },
        { left, right -> sendBatteryBroadcast(left, right) },
        { dcBridge },
        { codec, state -> postSessionDelayed({ onCodecResult(codec, state) }, 0) },
        { codec -> postSessionDelayed({ if (isGaiaReady()) fetchCodec(codec) }, 500) },
        { cmd -> postSessionDelayed({ onDualDeviceSetAck(cmd) }, 300) },
        { feature, cmd -> postSessionDelayed({ onExtraFeatureSetAck(feature, cmd) }, 300) }
    )

    // BLE 扫描
    private var leScanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    @Volatile private var scanning = false
    @Volatile private var leAddrVerified = false

    /** alpha2.41.9: 本进程内已被证伪（无 GAIA/9ECA 服务）的地址，不再作为缓存首选 */
    private val invalidLeAddrs = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile private var candidates: Array<String>? = null
    @Volatile private var candidateIdx = 0
    @Volatile private var attemptCount = 0
    @Volatile private var everConnected = false

    /**
     * 缓存 LE 地址连续尝试次数。
     *
     * 用来淘汰「已经不成立」的缓存地址：耳机换过 LE 地址（蓝牙重启、重新配对）后，
     * 旧地址会被一直当作首选候选反复重连，而底层对失效地址的失败常常表现为
     * `status=0`（正常断开码）或不回调 —— 既不走异常断开分支、也不累计 attemptCount，
     * 于是永远换不到有效候选。这里按「尝试次数」独立计数，足够多次就判定该地址失效。
     */
    @Volatile private var cachedLeTries = 0

    /**
     * 3.3.2: 本会话内「服务列表为空」已重试次数。
     *
     * issue #12 现场：GATT connected 后仅 37ms 就返回 `services(0)`，
     * 疑似**连接未真正就绪就抢跑服务发现**（该链路日志反复出现
     * status=147 GATT_CONN_TIMEOUT，佐证链路不稳）。
     * 现在空列表不再拉黑，并允许延迟重发 discoverServices() 自救。
     */
    @Volatile private var emptySvcRetries = 0

    // 空服务列表的重试策略统一取自 GattProtocolVerdict，
    // 避免同一份策略在两处各写一套而漂移（issue #12 的教训）。
    private val EMPTY_SVC_RETRY_DELAY_MS = GattProtocolVerdict.EMPTY_SVC_RETRY_DELAY_MS
    private val scanHits = CopyOnWriteArrayList<ScanResult>()
    @Volatile private var forceDirectConnect = false
    @Volatile private var lastConnectedAddr: String? = null
    @Volatile private var transportAutoTried = false
    @Volatile private var rfcommFallbackTried = false

    // Address discovery outlives individual GATT attempts, but not its controller owners.
    private val scanHandler = Handler(Looper.getMainLooper())
    private var scanTimeout: Runnable? = null

    /** 根因 B 修复用：retryConnect() 的延迟重连任务，单实例、投递前先撤销。 */
    private var retryReconnectRunnable: Runnable? = null

    companion object {
        internal fun submitGattWrite(properties: Int, write: (Int) -> Boolean): Boolean {
            val noResponse = properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
            val first = if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0 && noResponse)
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            // A false return means nothing is in flight, so the other supported mode is safe to try.
            return write(first) || (first == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT && noResponse &&
                write(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE))
        }

        @JvmStatic @Synchronized
        fun getInstance(): GaiaBleClient {
            if (instance == null) instance = GaiaBleClient()
            return instance!!
        }

        @JvmStatic fun setSimConnected(v: Boolean) { simConnected = v }
        @JvmStatic fun isSimConnected(): Boolean = simConnected

        /** alpha1.4: 解析设备 LE 地址 */
        @JvmStatic
        fun resolveLeAddress(adapter: BluetoothAdapter?, device: BluetoothDevice?): String? {
            try {
                if (device == null || adapter == null) return null
                if (device.type == BluetoothDevice.DEVICE_TYPE_LE) return device.address
                val name = device.name
                val lower = (name ?: "").lowercase()
                try {
                    val sb = StringBuilder("resolveLeAddress scan: dev=" + device.address +
                            " type=" + device.type + " name=" + name + " | bonded:")
                    for (d in adapter.bondedDevices) {
                        sb.append(" [").append(d.address).append(" type=").append(d.type)
                                .append(" name=").append(d.name).append("]")
                    }
                    Log.d(GaiaConstants.TAG, sb.toString())
                } catch (_: Exception) { }
                for (d in adapter.bondedDevices) {
                    if (d.type != BluetoothDevice.DEVICE_TYPE_LE) continue
                    val dn = d.name ?: continue
                    if (name != null && name == dn) {
                        Log.d(GaiaConstants.TAG, "resolveLeAddress: " + device.address + " -> " + d.address)
                        return d.address
                    }
                    if (DeviceMatcher.isMoondrop(lower) && DeviceMatcher.isMoondrop(dn)) {
                        Log.d(GaiaConstants.TAG, "resolveLeAddress: " + device.address + " -> " + d.address + " (name match)")
                        return d.address
                    }
                }
            } catch (e: SecurityException) {
                Log.e(GaiaConstants.TAG, "resolveLeAddress permission denied", e)
            } catch (e: Exception) {
                Log.e(GaiaConstants.TAG, "resolveLeAddress failed", e)
            }
            return null
        }

        internal fun shouldAcceptLeAddressCandidate(deviceType: Int): Boolean =
            deviceType != BluetoothDevice.DEVICE_TYPE_CLASSIC

        internal fun shouldUseDirectRfcomm(
            deviceType: Int,
            addr: String,
            cachedLe: String?,
            leVerified: Boolean
        ): Boolean =
            deviceType == BluetoothDevice.DEVICE_TYPE_CLASSIC &&
                !leVerified &&
                (cachedLe == null || cachedLe.equals(addr, ignoreCase = true))

        @JvmField @Volatile var instance: GaiaBleClient? = null
        @JvmField @Volatile var cachedLeAddress: String? = null
        @JvmField @Volatile var cachedLeName: String? = null
        @JvmField @Volatile var simConnected = false
    }

    private fun transportFor(d: BluetoothDevice): Int {
        // alpha2.40.x: dual-mode TWS (BR/EDR+LE) 在服务发现阶段易被 LE 连接挤掉(status=147)。
        // 当纯 LE 持续失败时回退 TRANSPORT_AUTO 让系统自动选择；纯 LE 机型仍优先 LE。
        return if (transportAutoTried) BluetoothDevice.TRANSPORT_AUTO else BluetoothDevice.TRANSPORT_LE
    }

    private fun requestRemoteScan(reason: String) {
        val ctx = context ?: return
        try {
            val i = Intent(GaiaConstants.ACTION_REQ_LE_SCAN)
            i.setPackage(GaiaConstants.PKG_GMS)
            i.putExtra("reason", reason)
            ctx.sendBroadcast(i)
            Log.d(GaiaConstants.TAG, "LE scan requested -> GMS side: " + reason)
            AppLog.i(GaiaConstants.TAG, "LE scan requested -> GMS side: " + reason)
        } catch (t: Throwable) {
            Log.e(GaiaConstants.TAG, "requestRemoteScan failed", t)
        }
    }

    private var leAddrReceiver: BroadcastReceiver? = null
    private fun registerLeAddrReceiver() {
        val ctx = context
        if (ctx == null || leAddrReceiver != null) return
        try {
            leAddrReceiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i == null) return
                    val a0 = i.getStringExtra(GaiaConstants.EXTRA_LE_ADDR) ?: return
                    val a = a0.trim().uppercase()
                    if (!a.matches(Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}"))) {
                        Log.w(GaiaConstants.TAG, "bad LE addr from broadcast: " + a)
                        return
                    }
                    synchronized(this@GaiaBleClient) {
                        if (callback == null && monitorCallback == null && connectionLeases.isEmpty()) return
                        val devType = try {
                            BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(a)?.type
                                ?: BluetoothDevice.DEVICE_TYPE_UNKNOWN
                        } catch (_: Throwable) {
                            BluetoothDevice.DEVICE_TYPE_UNKNOWN
                        }
                        if (shouldAcceptLeAddressCandidate(devType)) {
                            Log.d(GaiaConstants.TAG, "LE addr from FastPairHook: " + a)
                            // alpha2.41.9: 广播来源只作内存候选，等 GAIA/9ECA 服务确认后才持久化
                            cachedLeAddress = a
                            invalidLeAddrs.remove(a)
                            if (!connected) {
                                candidates = arrayOf(a)
                                candidateIdx = 0
                                attemptCount = 0
                                connect(context ?: c.applicationContext, a)
                            } else if (!a.equals(deviceAddress, ignoreCase = true)) {
                                Log.d(GaiaConstants.TAG, "le addr changed while connected: " + a + " (kept current)")
                            }
                        } else {
                            AppLog.i(GaiaConstants.TAG, "classic ACL addr from FastPairHook (not caching as LE): " + a)
                            if (!connected && !isConnecting()) {
                                connect(context ?: c.applicationContext, a)
                            }
                        }
                    }
                }
            }
            val f = IntentFilter(GaiaConstants.ACTION_LE_ADDR_FOUND)
            HookIpc.registerInternal(ctx, leAddrReceiver, f)
            Log.d(GaiaConstants.TAG, "le addr receiver registered")
        } catch (t: Throwable) {
            Log.e(GaiaConstants.TAG, "registerLeAddrReceiver failed", t)
        }
    }

    /**
     * 是否处于「连上」状态。
     *
     * 除了自己的连接标记，还要求**蓝牙适配器是开着的**：适配器被关掉时上层不一定会等到
     * 断连回调（实测 GATT 会被静默丢弃，只留下写命令失败），这会让界面一直停在「已连接」
     * 的旧状态 —— 面板、官方切片、通知都跟着错。这里直接以适配器状态兜底，关掉即视为未连接。
     * 拿不到适配器状态（权限异常等）时不改变原有判断。
     */
    @Synchronized
    fun isConnected(): Boolean = simConnected ||
            (connected && adapterEnabled() && (gatt != null || useRfcomm))

    /** 蓝牙适配器是否开启；无法判断时返回 true（不改变原有判断）。 */
    private fun adapterEnabled(): Boolean = try {
        @Suppress("DEPRECATION")
        val adapter = BluetoothAdapter.getDefaultAdapter()
        adapter == null || adapter.isEnabled
    } catch (_: Throwable) { true }

    /**
     * GAIA 是否已就绪（可收发 GAIA 命令）。
     *
     * UI 侧（蓝牙设备详情页注入面板）用它作「可交互」判据 —— 修复「蓝牙连上但 GAIA
     * 还没发现完，按钮点了没反应」的窗口期问题。模拟连接视为就绪，便于预览。
     */
    fun isGaiaReady(): Boolean = simConnected || (gaiaReady && isConnected())

    fun getConnectionGeneration(): Long = connectionGeneration

    /**
     * 是否「已有活跃 gatt 且尚未连上」= 正在连接 / 等待中。
     * 供轮询侧判断「无需再次发起连接」，避免周期性拆建 BLE 链路（耳机死机根因 C）。
     */
    @Synchronized
    fun isConnecting(): Boolean = !connected && (gatt != null || rfcommTransport != null)

    @Synchronized
    fun setCallback(cb: Callback?): Long {
        callback = cb
        return ++callbackGeneration
    }

    @Synchronized
    fun setMonitorCallback(cb: Callback) {
        val previous = monitorCallback
        monitorCallback = cb
        if (callback == null || callback === previous) {
            callback = cb
            callbackGeneration++
        }
    }

    /** Non-callback users such as EQ retain the shared link while Overview is stopped. */
    @Synchronized
    fun retainConnection(owner: Any) { connectionLeases.add(owner) }

    @Synchronized
    fun releaseConnection(owner: Any) {
        if (connectionLeases.remove(owner) && callback == null && monitorCallback == null &&
                connectionLeases.isEmpty()) disconnect()
    }

    /** UI departure hands control back to the detector; the last owner releases all work. */
    @Synchronized
    fun releaseCallback(cb: Callback) {
        if (monitorCallback === cb) monitorCallback = null
        if (callback === cb) {
            callback = monitorCallback
            callbackGeneration++
        }
        // Controller release is not a physical headset disconnect; retain manual controls.
        if (callback == null && monitorCallback == null && connectionLeases.isEmpty()) disconnect()
    }

    /** Explicit disable wins over all owners and any queued reconnect request. */
    @Synchronized
    fun shutdown() {
        callback = null
        monitorCallback = null
        connectionLeases.clear()
        lastConnectedAddr = null
        callbackGeneration++
        disconnect()
    }

    @Synchronized
    fun connect(ctx: Context, address: String?): Boolean {
        if (address == null) return false
        AppLog.i(GaiaConstants.TAG, "connect() addr=" + address + " cachedLe=" + cachedLeAddress)
        simConnected = false
        if (context == null) context = ctx.applicationContext
        registerLeAddrReceiver()
        if (cachedLeAddress == null && context != null) {
            try {
                val fd = context!!.filesDir
                Log.d(GaiaConstants.TAG, "filesDir=" + fd.absolutePath + " exists=" + fd.exists() +
                        " list=" + fd.list().contentToString())
                val f = File(fd, "gaia_le_addr.txt")
                if (f.exists()) {
                    val b = ByteArray(f.length().toInt())
                    val input = FileInputStream(f)
                    input.read(b)
                    input.close()
                    val v = String(b, Charsets.UTF_8).trim()
                    if (v.length > 0) cachedLeAddress = v
                    Log.d(GaiaConstants.TAG, "load le addr from file: exists=" + f.exists() +
                            " len=" + b.size + " val=" + cachedLeAddress)
                } else {
                    Log.d(GaiaConstants.TAG, "load le addr file absent: " + f.absolutePath)
                }
            } catch (e: Exception) {
                Log.e(GaiaConstants.TAG, "load le addr file failed", e)
            }
            if (cachedLeAddress == null) {
                try {
                    cachedLeAddress = context!!.getSharedPreferences("cfg", 0)
                            .getString("gaia_le_addr", null)
                    if (cachedLeAddress != null) Log.d(GaiaConstants.TAG, "loaded cached LE addr: " + cachedLeAddress)
                } catch (_: Exception) { }
            }
        }
        // alpha2.42: RFCOMM/SPP 已连到同一目标时直接复用，切换设备则重建链路
        if (useRfcomm && connected && address.equals(deviceAddress, ignoreCase = true)) return true
        if (connected && address.equals(deviceAddress, ignoreCase = true)) return true
        if (isConnecting() && (rfcommTransport != null || address.equals(deviceAddress, ignoreCase = true))) return true
        // alpha2.42: 每次新连接尝试重置 RFCOMM 标志（默认兜底；detect 每5s触发一次 connect）
        rfcommFallbackTried = false
        disconnectInternal()
        protocolRefuted = false
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) return false
            var device = adapter.getRemoteDevice(address)
            val resolved = resolveLeAddress(adapter, device)
            var addr = address
            if (resolved != null) {
                candidates = arrayOf(resolved.uppercase())
                candidateIdx = 0
                device = adapter.getRemoteDevice(resolved)
                addr = resolved
                Log.d(GaiaConstants.TAG, "using resolved LE address " + addr)
            } else {
                val targetName = device?.name
                var canUseCachedLe = cachedLeAddress != null &&
                        !invalidLeAddrs.contains(cachedLeAddress!!.uppercase()) &&
                        (cachedLeName == null || cachedLeName.equals(targetName, ignoreCase = true))
                val cand2 = candidates
                if (cand2 == null || cand2.isEmpty()) {
                    buildCandidates(addr)
                    val le = cachedLeAddress?.uppercase()
                    if (canUseCachedLe && le != null && candidates != null && candidates!!.isNotEmpty()) {
                        val first = candidates!![0]
                        if (first != null && first.equals(le, true) && !addr.equals(le, true)) {
                            addr = le
                            device = adapter.getRemoteDevice(le)
                            Log.d(GaiaConstants.TAG, "buildCandidates->le first " + addr)
                        }
                    }
                } else {
                    // 3.2.6: 缓存的 LE 地址反复尝试仍连不上 -> 判为失效并淘汰，不再优先使用。
                    // 必须用独立计数：失效地址的失败常常是 status=0 或不回调，
                    // 既进不了异常断开分支、也不累计 attemptCount（那条路在正常断开时被跳过）。
                    if (canUseCachedLe && !connected) {
                        cachedLeTries++
                        if (cachedLeTries >= GaiaConstants.CACHED_LE_MAX_TRIES) {
                            val bad = cachedLeAddress!!.uppercase()
                            invalidLeAddrs.add(bad)
                            clearCachedLe()
                            canUseCachedLe = false
                            cachedLeTries = 0
                            Log.w(GaiaConstants.TAG, "cached LE addr unusable after "
                                    + GaiaConstants.CACHED_LE_MAX_TRIES + " tries -> dropped: " + bad)
                            AppLog.w(GaiaConstants.TAG,
                                    "protocol: cached LE addr unusable, dropped: " + bad)
                        }
                    }
                    var start = candidateIdx
                    // 3.2.6: 只有「本轮还没尝试过」时才把缓存 LE 地址提到首位。
                    // 否则每次轮询都重排一次、把 start 打回 0 —— 于是候选推进的结果被反复覆盖，
                    // 一旦缓存的 LE 地址失效（耳机换过地址：蓝牙重启 / 重新配对），
                    // 就永远停在它上面打转（日志：反复 connectGatt(同一地址) (cand 0/N)）。
                    val le = cachedLeAddress?.uppercase()
                    if (canUseCachedLe && attemptCount == 0 && le != null) {
                        val reordered = LinkedHashSet<String>()
                        reordered.add(le)
                        for (c in cand2) { if (c != null) reordered.add(c.uppercase()) }
                        candidates = reordered.toTypedArray()
                        start = 0
                    }
                    if (start >= candidates!!.size) start = 0
                    val target = candidates!![start]
                    if (target != null && !target.equals(addr, ignoreCase = true)) {
                        device = adapter.getRemoteDevice(target)
                        addr = target
                        Log.d(GaiaConstants.TAG, "using candidate[" + start + "] " + addr)
                    }
                }
            }
            deviceAddress = addr
            leAddrVerified = false
            if (cachedLeAddress == null && resolved == null && !scanning) {
                Log.d(GaiaConstants.TAG, "no LE addr known, start name scan for " + (device.name ?: address))
                startScanForLe(device)
            }
            // 纯经典蓝牙设备（如 Pudding MD-TWS-056）：GATT 永远连不上。
            // 之前要等 20 秒硬超时 + 30 秒退避才回退到 SPP，用户感知为「根本不会自动连接」。
            // 护栏：只有「没有已知 LE 地址」时才跳过 GATT。若缓存/扫描拿到过 LE 地址，
            // 说明该设备可能双模，仍按原流程先试 BLE，避免误判成纯经典设备。
            if (shouldUseDirectRfcomm(device.type, addr, cachedLeAddress, leAddrVerified)) {
                AppLog.i(GaiaConstants.TAG, "classic-only device, go straight to RFCOMM/SPP")
                tryRfcommFallback(device)
                return rfcommTransport != null
            }
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(context, false, gattCallback, transportFor(device))
            } else {
                @Suppress("DEPRECATION")
                gatt = device.connectGatt(context, true, gattCallback)
            }
            beginGattSession()
            val candIdxForLog = candidates?.indexOfFirst { it != null && it.equals(addr, ignoreCase = true) } ?: -1
            Log.d(GaiaConstants.TAG, "connectGatt(auto) " + addr + " (cand " + candIdxForLog + "/" +
                    (candidates?.size ?: 0) + ")")
            return gatt != null
        } catch (e: SecurityException) {
            Log.e(GaiaConstants.TAG, "no BLUETOOTH_CONNECT permission", e)
            AppLog.e(GaiaConstants.TAG, "connect SecurityException(no BLUETOOTH_CONNECT): " + e)
            callback?.onError("缺少蓝牙权限")
            return false
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "connect failed", e)
            return false
        }
    }

    @Synchronized
    private fun prefixMatchesBonded(address: String?): Boolean {
        return try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || address == null || address.length < 12) return false
            val pre = address.substring(0, 12).uppercase()
            for (d in adapter.bondedDevices) {
                val n = d.name
                if (n == null || !DeviceMatcher.isMoondrop(n)) continue
                val da = d.address
                if (da != null && da.length >= 12 &&
                        da.substring(0, 12).uppercase() == pre) return true
            }
            false
        } catch (_: Exception) { false }
    }

    @Synchronized
    private fun enumKnownDevices(): MutableList<BluetoothDevice> {
        val out = ArrayList<BluetoothDevice>()
        try {
            val mgr = context?.getSystemService(Context.BLUETOOTH_SERVICE)
            if (mgr == null) return out
            val states = intArrayOf(BluetoothProfile.STATE_CONNECTED, BluetoothProfile.STATE_CONNECTING,
                    BluetoothProfile.STATE_DISCONNECTED, BluetoothProfile.STATE_DISCONNECTING)
            val r = (mgr as BluetoothManager)
                    .getDevicesMatchingConnectionStates(BluetoothProfile.GATT, states)
            if (r is List<*>) {
                for (o in r) { if (o is BluetoothDevice) out.add(o) }
            }
            Log.d(GaiaConstants.TAG, "known devices via getDevicesMatchingConnectionStates: " + out.size)
            for (d in out) {
                try { Log.d(GaiaConstants.TAG, "  known: " + d.address + " type=" + d.type + " name=" + d.name) }
                catch (_: Exception) { }
            }
        } catch (t: Throwable) { Log.d(GaiaConstants.TAG, "known devices enum failed: " + t) }
        return out
    }

    @Synchronized
    private fun addKnownMoondropCandidates(set: LinkedHashSet<String>) {
        try {
            for (d in enumKnownDevices()) {
                val n = d.name
                if (n == null || !DeviceMatcher.isMoondrop(n)) continue
                val a = d.address
                if (a != null) set.add(a.uppercase())
            }
        } catch (_: Exception) { }
    }

    /** alpha2.28: unified BLE scan (merged startScanForLe + startGenericScan) */
    @Synchronized
    private fun startLeScan(
            matcher: (String?, String, ScanResult) -> Boolean,
            onHitImmediate: Boolean,
            timeoutMs: Long,
            onScanDone: () -> Unit
    ): Boolean {
        try {
            if (scanning) return true
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) return false
            leScanner = adapter.bluetoothLeScanner
            if (leScanner == null) return false
            val settings = ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanCallback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    synchronized(this@GaiaBleClient) { handleScanResult(result) }
                }
                private fun handleScanResult(result: ScanResult) {
                    if (!scanning || scanCallback !== this || result.device == null) return
                    var n = result.scanRecord?.deviceName
                    if (n == null) n = result.device.name
                    val addr = result.device.address
                    if (matcher(n, addr, result)) {
                        if (onHitImmediate) {
                            stopScan()
                            // alpha2.41.9: 扫描命中只作内存候选，等 GAIA/9ECA 服务确认后才持久化
                            cachedLeAddress = addr
                            invalidLeAddrs.remove(addr.uppercase())
                            Log.d(GaiaConstants.TAG, "LE address candidate: " + addr)
                            doConnectLe(result)
                        } else {
                            scanHits.add(result)
                        }
                    }
                }
                override fun onScanFailed(errorCode: Int) {
                    synchronized(this@GaiaBleClient) {
                        if (!scanning || scanCallback !== this) return
                        Log.w(GaiaConstants.TAG, "scan failed code=" + errorCode)
                        stopScan()
                        retryConnect()
                    }
                }
            }
            scanning = true
            leScanner!!.startScan(null, settings, scanCallback)
            scheduleScanTimeout(timeoutMs, onScanDone)
            return true
        } catch (e: SecurityException) {
            Log.e(GaiaConstants.TAG, "scan permission denied", e)
            scanning = false
            scanCallback = null
            leScanner = null
            return false
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "scan start failed", e)
            scanning = false
            scanCallback = null
            leScanner = null
            if (!onHitImmediate) retryConnect()
            return false
        }
    }

    /** Scan for LE address by target device name/prefix (connect on first hit) */
    @Synchronized
    private fun startScanForLe(target: BluetoothDevice): Boolean {
        val targetName = target.name
        val ta = target.address
        return startLeScan(
                matcher = { n, addr, _ ->
                    var match = false
                    if (n != null && targetName != null) {
                        match = n == targetName ||
                                (DeviceMatcher.isMoondrop(n) &&
                                        DeviceMatcher.isMoondrop(targetName))
                    }
                    if (!match && ta.length == 17 && addr.length == 17 &&
                            ta.substring(0, 12).equals(addr.substring(0, 12), ignoreCase = true)) {
                        match = true
                    }
                    if (match) {
                        Log.d(GaiaConstants.TAG, "scan result: " + addr + " name=" + n)
                        AppLog.d("Scan", "hit " + addr + " name=" + n + " rssi=0")
                    }
                    match
                },
                onHitImmediate = true,
                timeoutMs = 25000,
                onScanDone = { retryConnect() }
        )
    }

    /** Generic Moondrop device scan (collect all hits, pick best on timeout) */
    @Synchronized
    private fun startGenericScan() {
        if (scanning) return
        scanHits.clear()
        val ok = startLeScan(
                matcher = { n, addr, result ->
                    var hit = false
                    if (!n.isNullOrEmpty() && (DeviceMatcher.isMoondrop(n) || AncProfileLib.isMoondrop(n))) {
                        hit = true
                    } else if (n.isNullOrEmpty()) {
                        if (addr.length >= 14 && prefixMatchesBonded(addr)) hit = true
                    }
                    if (hit) {
                        Log.d(GaiaConstants.TAG, "generic scan hit: " + addr + " name=" + n + " rssi=" + result.rssi)
                    }
                    hit
                },
                onHitImmediate = false,
                timeoutMs = GaiaConstants.SCAN_DURATION_MS,
                onScanDone = {
                    Log.d(GaiaConstants.TAG, "generic scan done, hits=" + scanHits.size)
                    connectFromScanHits()
                }
        )
        if (ok) Log.d(GaiaConstants.TAG, "generic moondrop scan started")
        else retryConnect()
    }

    @Synchronized
    private fun connectFromScanHits() {
        if (scanHits.isEmpty()) {
            retryConnect()
            requestRemoteScan("scan-miss")
            return
        }
        val sorted = ArrayList(scanHits)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        sorted.sortWith { a, b -> scoreHit(b, adapter) - scoreHit(a, adapter) }
        candidates = Array(sorted.size) { sorted[it].device.address.uppercase() }
        candidateIdx = 0
        attemptCount = 0
        doConnectLe(sorted[0])
    }

    private fun scoreHit(r: ScanResult, adapter: BluetoothAdapter?): Int {
        return try {
            var sc = 0
            if (!r.scanRecord?.deviceName.isNullOrEmpty()) sc += 50
            if (adapter != null) {
                val addr = r.device.address
                for (d in adapter.bondedDevices) {
                    if (d.address.equals(addr, ignoreCase = true)) { sc += 30; break }
                }
            }
            sc
        } catch (_: Exception) { 0 }
    }

    private fun refreshGattCache(g: BluetoothGatt) {
        try {
            g.javaClass.getMethod("refresh").invoke(g)
        } catch (_: Exception) {
            try {
                val m = g.javaClass.getDeclaredMethod("refresh")
                m.isAccessible = true
                m.invoke(g)
            } catch (_: Exception) { }
        }
    }

    private fun scheduleScanTimeout(timeoutMs: Long, onScanDone: () -> Unit) {
        val owner = scanCallback
        val task = Runnable {
            synchronized(this) {
                if (!scanning || scanCallback !== owner) return@Runnable
                stopScan()
                onScanDone()
            }
        }
        scanTimeout = task
        scanHandler.postDelayed(task, timeoutMs)
    }

    @Synchronized
    private fun stopScan() {
        scanTimeout?.let { scanHandler.removeCallbacks(it) }
        scanTimeout = null
        if (scanning && leScanner != null) {
            try { scanCallback?.let { leScanner!!.stopScan(it) } } catch (_: Exception) { }
        }
        scanning = false
        scanCallback = null
        leScanner = null
    }

    @Synchronized
    private fun doConnectLe(result: ScanResult) {
        try {
            if (result == null || result.device == null) return
            val device = result.device
            val leAddress = device.address
            disconnectInternal()
            leAddrVerified = true
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(context, false, gattCallback, transportFor(device))
            } else {
                @Suppress("DEPRECATION")
                gatt = device.connectGatt(context, true, gattCallback)
            }
            deviceAddress = leAddress
            connected = false
            // alpha2.41.9: 未经验证只驻内存，不再写持久缓存
            cachedLeAddress = leAddress
            cachedLeName = device.name
            beginGattSession()
            Log.d(GaiaConstants.TAG, "connectGatt(scan-result) " + leAddress)
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "doConnectLe(scan) failed", e)
        }
    }

    @Synchronized
    private fun doConnectLe(leAddress: String) {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) return
            val device = adapter.getRemoteDevice(leAddress)
            // 3.2.20 修复：覆盖 gatt 字段前必须先关掉旧的。
            //
            // 这是「耳机死机」根因 A 的最后一处漏网 —— `connect()`（行 451）与
            // `doConnectLe(ScanResult)` 都有 disconnectInternal()，唯独本函数没有。
            // 调用链 connectFromScanHits() -> doConnectLe(sorted[0])：
            // 扫描命中时若已有一个活跃 gatt（并发扫描 / 上一轮连接未断），
            // 直接覆盖字段会让旧 BluetoothGatt **永不 close** ——
            // 它仍挂在协议栈上继续收通知，且与当前连接共用同一个 gattCallback，
            // 于是每条通知被处理两遍、耳机端维持两条多余的 BLE 链路。
            // 实测后果就是固件侧链路剧烈抖动，严重时耳机直接掉电关机。
            //
            // 放在参数校验之后：拿不到 adapter / device 时不无谓地断开现有连接。
            disconnectInternal()
            leAddrVerified = false
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                @Suppress("DEPRECATION")
                gatt = device.connectGatt(context, true, gattCallback)
            }
            deviceAddress = leAddress
            connected = false
            // alpha2.41.9: 未经验证只驻内存，不再写持久缓存
            cachedLeAddress = leAddress
            cachedLeName = device.name
            candidates = arrayOf(leAddress.uppercase())
            candidateIdx = 0
            attemptCount = 0
            beginGattSession()
            Log.d(GaiaConstants.TAG, "connectGatt(LE) " + leAddress)
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "doConnectLe failed", e)
        }
    }

    /**
     * 3.3.2: 目标设备还值得我们重连吗？
     *
     * ## 为什么需要
     *
     * 本方法（及其 15 秒延迟重连任务）**从不检查 DeviceMatcher 的判定结果**。
     * 于是设备早已被证伪拉黑，这里仍每 15~30 秒 `disconnect + connect` 一次。
     * issue #12 日志里那条尾巴就是它：
     *
     * ```
     * 22:22:06 no GAIA/9ECA in GATT -> rejected: ROBIN'S EARPHONES   <- 已拉黑
     * 22:22:36 GATT disconnected status=147 -> connect() 同一个地址   <- 还在重连
     * 22:23:06 GATT disconnected status=147 -> connect()
     * 22:23:37 GATT disconnected status=147
     * ```
     *
     * 对**别的品牌**耳机，这种无休止的重连会持续抢占它那条 BLE 链路 ——
     * 很多 TWS 的头部追踪正跑在上面，表现就是「戴上耳机后头部追踪时断时续」。
     *
     * ## 判据
     *
     * · 水月雨特征名         -> 放行（自己的设备，随便重试）
     * · 已被证伪（rejected） -> 停手
     * · 未收录型号           -> 用 ProbeBudget 约束，预算用尽即停手
     * · 拿不到名字           -> 保持原行为（宁可多试自己的，也不误停真设备）
     */
    private fun shouldKeepRetrying(): Boolean {
        val name = connectedDeviceName ?: cachedLeName ?: deviceAddress?.let { addr ->
            runCatching {
                BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(addr)?.name
            }.getOrNull()
        }
        if (name.isNullOrEmpty()) return true
        if (DeviceMatcher.isMoondrop(name)) return true
        if (!DeviceMatcher.allowProbe(name)) return false
        return ProbeBudget.allow(name)
    }

    /**
     * 档案解析用的设备名。
     *
     * connectedDeviceName 只在部分连接路径上被赋值，很多场景是 null，
     * 于是型号档案永远匹配不上（表现为「改映射没用」）。这里按
     * 已连接名 → 扫描缓存名 → 系统已配对名 的顺序回退。
     */
    private fun profileName(): String? {
        connectedDeviceName?.let { if (it.isNotEmpty()) return it }
        cachedLeName?.let { if (it.isNotEmpty()) return it }
        val addr = deviceAddress ?: return null
        return runCatching {
            BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(addr)?.name
        }.getOrNull()
    }

    @Synchronized
    private fun retryConnect() {
        // 3.3.2: 非本模块支持的设备不再无休止重连（见 shouldKeepRetrying 说明）。
        if (!shouldKeepRetrying()) {
            AppLog.i(GaiaConstants.TAG,
                    "retryConnect skipped: 设备非本模块支持，停止重连 = "
                            + (connectedDeviceName ?: cachedLeName ?: "?"))
            return
        }
        // 「耳机死机」根因 A：本函数此前直接 gatt = connectGatt(...) 覆盖字段，不像
        // connect() 那样先 disconnectInternal()，于是被覆盖的旧 BluetoothGatt 永不 close
        // —— 它仍挂在协议栈上继续收耳机通知，且与当前连接共用同一个 gattCallback，
        // 导致每条通知被处理两遍、耳机端维持两条多余的 BLE 链路。
        // 已有活跃 gatt 时直接返回：正在连接就等它、已连上就无需重连，都不该打断。
        if (gatt != null || rfcommTransport != null) {
            Log.d(GaiaConstants.TAG, "retryConnect skipped: transport already active (connected=" + connected + ")")
            return
        }
        var addr: String? = null
        if (cachedLeAddress != null) {
            val useCached = cachedLeName == null || deviceAddress == null || cachedLeName.equals(
                    deviceAddress.let { runCatching { BluetoothAdapter.getDefaultAdapter()
                            ?.getRemoteDevice(it)?.name }.getOrNull() }, ignoreCase = true)
            if (useCached) addr = cachedLeAddress
        }
        if (addr == null && candidates != null && candidates!!.isNotEmpty()) addr = candidates!![0]
        if (addr == null) addr = deviceAddress
        if (addr == null) return
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) return
            val device = adapter.getRemoteDevice(addr)
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                @Suppress("DEPRECATION")
                gatt = device.connectGatt(context, true, gattCallback)
            }
            beginGattSession()
            Log.d(GaiaConstants.TAG, "connectGatt(fallback-auto) " + addr)
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "retryConnect failed", e)
        }
        // 「耳机死机」根因 B：此前每次调用都新投一个 delayed 任务且从不取消，被连续
        // 调用 N 次就会在 15 秒后并发执行 N 次 disconnect+connect（实测 1 秒内 5 个
        // GATT client 注册即注销），耳机端 BLE 链路剧烈抖动 → 触发固件崩溃关机。
        // 改为单实例 Runnable，投递前先撤销上一次，保证同时只有一个待执行重连。
        retryReconnectRunnable?.let { handler.removeCallbacks(it) }
        val generation = connectionGeneration
        val task = Runnable {
            synchronized(this) {
                if (generation != connectionGeneration) return@Runnable
                val a = deviceAddress
                if (a == null || connected) return@Runnable
                // Delayed reconnect must honor the same device/probe gate as the immediate path.
                if (!shouldKeepRetrying()) return@Runnable
                disconnectInternal()
                connect(context!!, a)
            }
        }
        retryReconnectRunnable = task
        handler.postDelayed(task, 15000)
    }

    @Synchronized
    private fun buildCandidates(bondedAddr: String?) {
        val set = LinkedHashSet<String>()
        if (cachedLeAddress != null) set.add(cachedLeAddress!!.uppercase())
        if (bondedAddr != null) set.add(bondedAddr.uppercase())
        for (r in scanHits) {
            if (r != null && r.device != null) set.add(r.device.address.uppercase())
        }
        addKnownMoondropCandidates(set)
        candidates = set.toTypedArray()
        if (candidateIdx >= candidates!!.size) candidateIdx = 0
        Log.d(GaiaConstants.TAG, "GAIA candidates: " + candidates!!.contentToString())
    }

    @Synchronized
    private fun advanceCandidate() {
        if (candidates == null || candidates!!.isEmpty()) { candidateIdx = 0; return }
        candidateIdx = (candidateIdx + 1) % candidates!!.size
        Log.d(GaiaConstants.TAG, "advance candidate -> " + candidates!![candidateIdx])
    }

    /**
     * alpha2.41.9: 只有被 GAIA / 9ECA 服务确认过的地址才写入持久缓存。
     * 修复"任意蓝牙设备地址被写进 gaia_le_addr，导致 GAIA 永远连错设备"的污染链。
     */
    @Synchronized
    private fun cacheVerifiedLeAddr(addr: String) {
        cachedLeAddress = addr
        invalidLeAddrs.remove(addr.uppercase())
        try {
            context?.getSharedPreferences("cfg", 0)
                    ?.edit()?.putString("gaia_le_addr", addr)?.commit()
            saveLeAddrFile(addr)
            Log.d(GaiaConstants.TAG, "verified LE addr cached: " + addr)
        } catch (_: Exception) { }
    }

    /** alpha2.41.9: 清除被证伪的 LE 地址持久缓存（prefs + 文件）；addr 为 null 时无条件清除 */
    private fun clearLeAddrCache(addr: String?) {
        try {
            val ctx = context ?: return
            val sp = ctx.getSharedPreferences("cfg", 0)
            val cur = sp.getString("gaia_le_addr", null)
            if (addr == null || cur == null || cur.equals(addr, ignoreCase = true)) {
                sp.edit().remove("gaia_le_addr").commit()
                Log.w(GaiaConstants.TAG, "gaia_le_addr removed: " + (cur ?: "-"))
            }
            val f = File(ctx.filesDir, "gaia_le_addr.txt")
            if (f.exists()) {
                val v = try { f.readText().trim() } catch (_: Exception) { null }
                if (addr == null || v == null || v.equals(addr, ignoreCase = true)) {
                    f.delete()
                    Log.w(GaiaConstants.TAG, "gaia_le_addr.txt removed: " + (v ?: "-"))
                }
            }
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "clear le addr cache failed", e)
        }
    }

    private fun saveLeAddrFile(addr: String?) {
        try {
            val ctx = context
            if (ctx == null || addr == null) return
            val f = File(ctx.filesDir, "gaia_le_addr.txt")
            val out = FileOutputStream(f)
            out.write((addr.trim() + "\n").toByteArray(Charsets.UTF_8))
            out.close()
            Log.d(GaiaConstants.TAG, "LE addr file saved: " + addr)
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "save le addr file failed", e)
        }
    }

    private fun removeLeAddrFile() {
        try { if (context == null) return; File(context!!.filesDir, "gaia_le_addr.txt").delete() }
        catch (_: Exception) { }
    }

    @Synchronized
    private fun clearCachedLe() {
        cachedLeAddress = null
        cachedLeName = null
        try {
            context?.getSharedPreferences("cfg", 0)?.edit()?.remove("gaia_le_addr")?.commit()
            removeLeAddrFile()
        } catch (_: Exception) { }
        Log.d(GaiaConstants.TAG, "LE address cache cleared")
    }

    @Synchronized
    fun forceReconnect(ctx: Context, address: String?, owner: Callback, generation: Long) {
        if (callback !== owner || callbackGeneration != generation) return
        stopScan()
        disconnectInternal()
        deviceAddress = null
        connected = false
        connect(ctx, address)
    }

    @Synchronized
    fun disconnect() {
        val addr = deviceAddress
        stopScan()
        leAddrReceiver?.let { receiver ->
            try { context?.unregisterReceiver(receiver) } catch (_: Exception) { }
        }
        leAddrReceiver = null
        disconnectInternal()
        deviceAddress = null
        lastConnectedAddr = null
        callback?.onDisconnected(addr ?: "")
    }

    @Synchronized
    private fun disconnectInternal() {
        connectionGeneration++
        connected = false
        gaiaReady = false
        rfcommProtocolVerified = false
        pendingDeadline = null
        pendingCodec = null
        pendingCodecTarget = null
        codecChangeTimeout = null
        obtNotificationRegistered = false
        obtInitialFetchSent = false
        handler.removeCallbacksAndMessages(null)
        gattOperations.close()
        try { DeviceControlBridge.reset() } catch (_: Exception) { }
        try { DeviceFeatures.clear() } catch (_: Exception) { }
        dcBridge = null
        ancCallback = null
        retryReconnectRunnable = null
        val oldGatt = gatt
        gatt = null
        oldGatt?.let {
            try { it.disconnect() } catch (_: Exception) { }
            try { it.close() } catch (_: Exception) { }
        }
        rfcommTransport?.disconnect()
        rfcommTransport = null
        useRfcomm = false
        cmdChar = null
        respChar = null
        dataChar = null
        srcCmdChar = null
        srcRespChar = null
        srcNotifyChar = null
        srcCapChar = null
        srcInfoChar = null
        val oldSrc = srcClient
        srcClient = null
        oldSrc?.clear()
        probe.reset()
    }

    private fun beginGattSession() {
        val session = gatt ?: return
        protocolRefuted = false
        gattOperations.open(session)
        armPendingDeadline()
    }

    private fun armPendingDeadline() {
        pendingDeadline?.let { handler.removeCallbacks(it) }
        val generation = connectionGeneration
        val deadline = elapsedRealtime() + GaiaConstants.GATT_PENDING_TIMEOUT_MS
        lateinit var task: Runnable
        task = Runnable {
            synchronized(this) {
                if (pendingDeadline === task && generation == connectionGeneration && !connected &&
                    elapsedRealtime() >= deadline) {
                    attemptCount++
                    val exhausted = rfcommTransport == null &&
                        (candidates == null || candidates!!.size <= 1 || attemptCount >= candidates!!.size * 2)
                    if (exhausted) {
                        clearCachedLe()
                        candidates = null
                        candidateIdx = 0
                        attemptCount = 0
                    } else {
                        advanceCandidate()
                    }
                    failSession("Bluetooth connection/setup timeout")
                    if (exhausted && connectionGeneration == generation + 1 && shouldKeepRetrying()) {
                        // BLE 连不上且候选已耗尽：若是经典蓝牙设备，改走 RFCOMM(SPP)。
                        // Pudding(MD-TWS-056) 就属于这类 —— 它的回退实现早就写好，
                        // 但此前从来没有调用点，于是表现成无限「连接超时 + 重新扫描」。
                        val addrNow = deviceAddress
                        val dev: BluetoothDevice? = if (addrNow == null) null else runCatching {
                            android.bluetooth.BluetoothAdapter.getDefaultAdapter()
                                    ?.getRemoteDevice(addrNow)
                        }.getOrNull()
                        val classic = dev != null &&
                                dev.type != android.bluetooth.BluetoothDevice.DEVICE_TYPE_LE
                        postSessionDelayed({
                            if (!shouldKeepRetrying()) return@postSessionDelayed
                            if (classic && dev != null) tryRfcommFallback(dev) else startGenericScan()
                        }, 1000)
                    }
                }
            }
        }
        pendingDeadline = task
        handler.postDelayed(task, GaiaConstants.GATT_PENDING_TIMEOUT_MS)
    }

    private fun cancelPendingDeadline() {
        pendingDeadline?.let { handler.removeCallbacks(it) }
        pendingDeadline = null
    }

    private fun markReady() {
        stopScan()
        cancelPendingDeadline()
        connected = true
        gaiaReady = true
        setDcBridge(DeviceControlBridge)
        try { DeviceControlBridge.applyProfile(AncProfileLib.resolveDc(profileName())) } catch (_: Exception) { }
        // 系统 Battery Service（0x180F）的电量：GAIA 电量只在小部分机型上存在，
        // 先把系统值放进缓存，界面就有东西可显示；GAIA 回包到了会覆盖它。
        runCatching {
            val addr = deviceAddress
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (addr != null && adapter != null) {
                val dev = adapter.getRemoteDevice(addr)
                val direct = readSystemBattery(dev)
                if (direct in 0..100) {
                    BatteryStore.set(addr, direct)
                } else {
                    val pName = profileName()
                    val bonded = adapter.bondedDevices
                    if (bonded != null) {
                        for (b in bonded) {
                            val ba = b.address ?: continue
                            val samePrefix = addr.length >= 12 && ba.length >= 12 &&
                                    addr.substring(0, 12).equals(ba.substring(0, 12), ignoreCase = true)
                            val sameName = !pName.isNullOrEmpty() && pName.equals(b.name, ignoreCase = true)
                            if (samePrefix || sameName) {
                                val siblingLevel = readSystemBattery(b)
                                if (siblingLevel in 0..100) {
                                    BatteryStore.set(addr, siblingLevel)
                                    BatteryStore.set(ba, siblingLevel)
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun readSystemBattery(dev: BluetoothDevice?): Int = dev?.let {
        runCatching { it.javaClass.getMethod("getBatteryLevel").invoke(it) as Int }
                .getOrNull() ?: -1
    } ?: -1

    private fun failSession(message: String) {
        val address = deviceAddress ?: ""
        disconnectInternal()
        callback?.onError(message)
        callback?.onDisconnected(address)
    }

    // alpha2.38.9: RFCOMM/SPP fallback for Classic BT devices (e.g. Pudding MD-TWS-056)
    @Synchronized
    private fun tryRfcommFallback(device: BluetoothDevice) {
        disconnectInternal()
        val generation = connectionGeneration
        val transport = GaiaRfcommTransport(
            handler,
            { packet -> handleRfcommPacket(generation, packet) },
            {
                // Drain callbacks posted by the final packet before clearing session work.
                handler.post { retireRfcomm(generation) }
            },
            { msg -> synchronized(this) {
                if (generation == connectionGeneration) callback?.onError(msg)
            } }
        )
        // Own even the blocking connect: shutdown/deadline must be able to close its socket.
        rfcommTransport = transport
        armPendingDeadline()
        Thread {
            val success = transport.connect(device)
            handler.post {
                synchronized(this) {
                    if (generation != connectionGeneration || rfcommTransport !== transport) {
                        transport.disconnect()
                    } else if (success) {
                        adoptRfcomm(transport, generation, runCatching { device.name }.getOrNull())
                    } else {
                        // Only a completed GATT fingerprint can refute protocol support.
                        if (protocolRefuted) DeviceMatcher.reject(context, runCatching { device.name }.getOrNull())
                        failSession("RFCOMM connection failed")
                    }
                }
            }
        }.apply { name = "GaiaRfcomm-Connect"; isDaemon = true; start() }
    }

    @Synchronized
    internal fun handleRfcommPacket(generation: Long, packet: ByteArray) {
        if (generation != connectionGeneration || !useRfcomm) return
        if (!rfcommProtocolVerified && packet.size >= 4) {
            val vendor = ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF)
            if (vendor == GaiaConstants.GAIA_VENDOR) {
                rfcommProtocolVerified = true
                DeviceMatcher.learn(context, connectedDeviceName)
            }
        }
        packetHandler.handlePacket(packet)
    }

    @Synchronized
    private fun retireRfcomm(generation: Long) {
        if (generation != connectionGeneration) return
        val address = deviceAddress ?: ""
        disconnectInternal()
        callback?.onDisconnected(address)
    }

    @Synchronized
    private fun adoptRfcomm(transport: GaiaRfcommTransport, generation: Long, name: String?) {
        if (generation != connectionGeneration || rfcommTransport !== transport) {
            transport.disconnect()
            return
        }
        if (!transport.isReady()) {
            failSession("RFCOMM disconnected during setup")
            return
        }
        useRfcomm = true
        rfcommProtocolVerified = false
        connectedDeviceName = name ?: connectedDeviceName
        markReady()
        probe.reset()
        probe.startProbes()
        if (generation != connectionGeneration) return
        callback?.onConnected(deviceAddress ?: "")
        if (generation == connectionGeneration) scheduleInitialQueries()
    }

    private fun scheduleInitialQueries() {
        postSessionDelayed({
            if (connected) {
                fetchBatteryLevels()
                try { AncBridge.fetchAncMode(); AncBridge.sendAncStatus(probe.status()) } catch (_: Exception) { }
                try { DeviceControlBridge.fetchAll() } catch (_: Exception) { }
            }
        }, 1200)
        postSessionDelayed({ if (connected) { fetchBatteryLevels(); DeviceControlBridge.fetchAll() } }, 4000)
    }

    private fun postSessionDelayed(action: () -> Unit, delay: Long) {
        val generation = connectionGeneration
        handler.postDelayed({ synchronized(this) {
            if (generation == connectionGeneration) action()
        } }, delay)
    }

    fun fetchBatteryLevels() {
        if (simConnected) return
        // 仅在已拿到完整权威的 GET_SUPPORTED_FEATURES 清单且确定不含 BATTERY 时才跳过；
        // 局部 onFeatureResponseSeen（例如 BLE GATT 下仅收到 ANC/AudioCuration 回包）不能阻止查询电量。
        if (probe.hasAuthoritativeFeatureList() && !probe.hasFeature(GaiaConstants.FEATURE_BATTERY)) return
        val payload = byteArrayOf(GaiaConstants.BATTERY_LEFT.toByte(), GaiaConstants.BATTERY_RIGHT.toByte())
        writeCommand(GaiaConstants.FEATURE_BATTERY, GaiaConstants.CMD_GET_BATTERY_LEVELS, payload)
    }

    // alpha2.31: 扩展设备控制 API
    fun hasGainSupport(): Boolean = probe.hasFeature(GaiaCommands.F_DAC_GAIN)
    fun hasLedSupport(): Boolean = probe.hasFeature(GaiaCommands.F_LED)
    fun hasSpatialSupport(): Boolean = probe.hasFeature(GaiaCommands.F_SPATIAL_AUDIO)
    fun hasCodecSupport(): Boolean = probe.hasFeature(GaiaCommands.F_CODEC_TYPE)

    fun fetchGain() {
        if (simConnected) { dcBridge?.onGainResult(1); return }
        writeCommand(AncProfileLib.gainFeatureFor(connectedDeviceName),
                GaiaConstants.CMD_DAC_GET_GAIN, ByteArray(0))
    }

    fun setGain(level: Int) {
        if (simConnected) { dcBridge?.onGainResult(level); return }
        writeCommand(AncProfileLib.gainFeatureFor(connectedDeviceName),
                GaiaConstants.CMD_DAC_SET_GAIN, byteArrayOf(level.toByte()))
    }

    fun fetchLed() {
        if (simConnected) { dcBridge?.onLedResult(0); return }
        writeCommand(AncProfileLib.ledFeatureFor(connectedDeviceName),
                GaiaConstants.CMD_LED_GET_STATE, ByteArray(0))
    }

    fun setLed(state: Int) {
        if (simConnected) { dcBridge?.onLedResult(state); return }
        writeCommand(AncProfileLib.ledFeatureFor(connectedDeviceName),
                GaiaConstants.CMD_LED_SET_STATE, byteArrayOf(state.toByte()))
    }

    fun fetchSpatial() {
        if (simConnected) { dcBridge?.onSpatialResult(0); return }
        writeCommand(GaiaConstants.FEATURE_SPATIAL_AUDIO, GaiaConstants.CMD_SPATIAL_GET_STATE, ByteArray(0))
    }

    fun setSpatial(state: Int) {
        if (simConnected) { dcBridge?.onSpatialResult(state); return }
        writeCommand(GaiaConstants.FEATURE_SPATIAL_AUDIO, GaiaConstants.CMD_SPATIAL_SET_STATE, byteArrayOf(state.toByte()))
    }

    fun fetchHeadTracking() {
        if (simConnected) { dcBridge?.onHeadTrackingResult(0); return }
        writeCommand(GaiaConstants.FEATURE_SPATIAL_AUDIO, GaiaConstants.CMD_SPATIAL_GET_HEAD_TRACKING, ByteArray(0))
    }

    fun setHeadTracking(state: Int) {
        if (simConnected) { dcBridge?.onHeadTrackingResult(state); return }
        writeCommand(GaiaConstants.FEATURE_SPATIAL_AUDIO, GaiaConstants.CMD_SPATIAL_SET_HEAD_TRACKING, byteArrayOf(state.toByte()))
    }

    // ── Codec（feature 0x10，V3CodecPlugin$COMMANDS：GET=1/2/5, SET=3/4/6）──

    /**
     * 设置某个 codec 开关（[CodecState.LC3] / [CodecState.LDAC] / [CodecState.LHDC]）。
     * 切换 codec 通常会让耳机重启并自动重连，调用方需容忍随后的一次断连。
     */
    @JvmOverloads
    @Synchronized
    fun setCodec(codec: Int, enabled: Boolean, generation: Long? = null) {
        if (generation != null && generation != connectionGeneration) return
        val cmd = GaiaCommands.codecSetCommand(codec)
        val getCmd = GaiaCommands.codecGetCommand(codec)
        if (cmd < 0 || getCmd < 0) {
            AppLog.w(GaiaConstants.TAG, "codec set unknown codec=" + codec)
            return
        }
        val normalizedCodec = cmd
        if (!isGaiaReady() || !CodecState.isKnown(normalizedCodec) || pendingCodec != null) return
        val target = if (enabled) 1 else 0
        if (CodecState.isOn(normalizedCodec) == enabled) return
        if (simConnected) {
            CodecState.onResponse(getCmd, byteArrayOf(target.toByte()))
            dcBridge?.onCodecResult(normalizedCodec, target)
            return
        }
        pendingCodec = normalizedCodec
        pendingCodecTarget = target
        val currentGeneration = connectionGeneration
        lateinit var timeout: Runnable
        timeout = Runnable { synchronized(this) {
            if (currentGeneration == connectionGeneration && codecChangeTimeout === timeout) {
                pendingCodec = null
                pendingCodecTarget = null
                codecChangeTimeout = null
                dcBridge?.onCodecPending(normalizedCodec, false)
                fetchCodec(normalizedCodec)
            }
        } }
        codecChangeTimeout = timeout
        handler.postDelayed(timeout, 10_000)
        dcBridge?.onCodecPending(normalizedCodec, true)
        writeCommand(GaiaConstants.FEATURE_CODEC_TYPE, cmd, byteArrayOf(target.toByte()))
        AppLog.i(GaiaConstants.TAG, "codec set codec=" + normalizedCodec + " cmd=" + cmd + " enabled=" + enabled)
    }

    /** 读某个 codec 当前状态（GET 命令号：1=LC3 / 2=LDAC / 5=LHDC，无载荷）。 */
    @Synchronized
    fun fetchCodec(codec: Int) {
        val normalizedCodec = GaiaCommands.codecSetCommand(codec)
        val cmd = GaiaCommands.codecGetCommand(codec)
        if (cmd < 0 || normalizedCodec < 0) {
            AppLog.w(GaiaConstants.TAG, "codec fetch unknown codec=" + codec)
            return
        }
        if (simConnected) {
            val state = if (CodecState.isOn(normalizedCodec)) 1 else 0
            CodecState.onResponse(cmd, byteArrayOf(state.toByte()))
            dcBridge?.onCodecResult(normalizedCodec, state)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_CODEC_TYPE, cmd, ByteArray(0))
    }

    @Synchronized
    fun fetchLdac() {
        fetchCodec(CodecState.LDAC)
    }

    @JvmOverloads
    @Synchronized
    fun setLdac(enabled: Boolean, generation: Long? = null) {
        setCodec(CodecState.LDAC, enabled, generation)
    }

    @Synchronized
    private fun onCodecResult(codec: Int, state: Int) {
        if (pendingCodec == codec && state == pendingCodecTarget) {
            codecChangeTimeout?.let { handler.removeCallbacks(it) }
            codecChangeTimeout = null
            pendingCodec = null
            pendingCodecTarget = null
            dcBridge?.onCodecPending(codec, false)
        }
        dcBridge?.onCodecResult(codec, state)
    }

    // ── 双设备连接（feature 20 / 0x14，水月雨私有 ONEBRINGTWO）──

    fun hasFeature(feature: Int): Boolean = probe.hasFeature(feature)

    /**
     * 是否允许主动发送该 feature 的只读 GET 探测：
     * - 收到完整权威的 GET_SUPPORTED_FEATURES 列表时严格按表判定（排除不支持项，避免无意义发包）；
     * - 尚未拿到完整能力列表时（如 Space Travel 2 / 部分 GA2 固件不回能力位图），允许只读 GET 探测，
     *   由设备真实回包驱动界面显隐（与电量 / Codec 策略一致）。
     */
    fun shouldQueryFeature(feature: Int): Boolean =
        simConnected || !probe.hasAuthoritativeFeatureList() ||
            probe.hasFeature(feature) || DeviceFeatures.supports(feature)

    fun hasDualDeviceSupport(): Boolean =
        DeviceFeatures.supports(GaiaCommands.F_ONEBRINGTWO) ||
            probe.hasFeature(GaiaCommands.F_ONEBRINGTWO)

    @Synchronized
    fun registerDualDeviceNotifications() {
        if (simConnected || !isGaiaReady() || obtNotificationRegistered) return
        if (!hasDualDeviceSupport()) return
        obtNotificationRegistered = true
        writeCommand(
            GaiaConstants.FEATURE_BASIC,
            GaiaConstants.CMD_REGISTER_NOTIFICATION,
            byteArrayOf(GaiaConstants.FEATURE_ONEBRINGTWO.toByte())
        )
    }

    @Synchronized
    fun fetchDualDeviceState() {
        if (simConnected) {
            val cur = if (DualDeviceState.isStateKnown()) DualDeviceState.getState() else 0
            DualDeviceState.onState(cur)
            dcBridge?.onDualDeviceStateResult(cur)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_ONEBRINGTWO, GaiaConstants.CMD_OBT_GET_STATE, ByteArray(0))
    }

    @Synchronized
    fun setDualDeviceState(enabled: Boolean) {
        val target = if (enabled) 1 else 0
        if (simConnected) {
            DualDeviceState.onState(target)
            dcBridge?.onDualDeviceStateResult(target)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(
            GaiaConstants.FEATURE_ONEBRINGTWO,
            GaiaConstants.CMD_OBT_SET_STATE,
            byteArrayOf(target.toByte())
        )
    }

    @Synchronized
    fun fetchDualDeviceTimeout() {
        if (simConnected) {
            val cur = if (DualDeviceState.isTimeoutKnown()) DualDeviceState.getTimeout() else 0
            DualDeviceState.onTimeout(cur)
            dcBridge?.onDualDeviceTimeoutResult(cur)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_ONEBRINGTWO, GaiaConstants.CMD_OBT_GET_TIMEOUT, ByteArray(0))
    }

    @Synchronized
    fun setDualDeviceTimeout(timeout: Int) {
        if (timeout !in 0..0xFF) return
        if (simConnected) {
            DualDeviceState.onTimeout(timeout)
            dcBridge?.onDualDeviceTimeoutResult(timeout)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(
            GaiaConstants.FEATURE_ONEBRINGTWO,
            GaiaConstants.CMD_OBT_SET_TIMEOUT,
            byteArrayOf(timeout.toByte())
        )
    }

    @Synchronized
    fun fetchDualDevicePeer(slot: Int) {
        if (slot !in 0..1) return
        if (simConnected) {
            dcBridge?.onDualDevicePeerResult(slot, DualDeviceState.getPeer(slot))
            return
        }
        if (!isGaiaReady()) return
        val cmd = if (slot == 0) GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE
                  else GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE_NEXT
        writeCommand(GaiaConstants.FEATURE_ONEBRINGTWO, cmd, ByteArray(0))
    }

    @Synchronized
    fun fetchDualDevicePeers() {
        fetchDualDevicePeer(0)
        fetchDualDevicePeer(1)
    }

    @Synchronized
    fun fetchDualDeviceAll() {
        if (!simConnected && !isGaiaReady()) return
        if (!shouldQueryFeature(GaiaCommands.F_ONEBRINGTWO)) return
        obtInitialFetchSent = true
        if (hasDualDeviceSupport()) {
            registerDualDeviceNotifications()
        }
        fetchDualDeviceState()
        fetchDualDeviceTimeout()
        fetchDualDevicePeers()
    }

    @Synchronized
    fun disconnectDualDevicePeer(btAddr: ByteArray) {
        if (btAddr.size != 6) return
        if (simConnected) {
            for (slot in 0..1) {
                if (DualDeviceState.getPeer(slot)?.address?.contentEquals(btAddr) == true) {
                    DualDeviceState.onPeer(slot, null)
                    dcBridge?.onDualDevicePeerResult(slot, null)
                }
            }
            return
        }
        if (!isGaiaReady()) return
        writeCommand(
            GaiaConstants.FEATURE_ONEBRINGTWO,
            GaiaConstants.CMD_OBT_DISCONNECT_DEVICE,
            btAddr.copyOf()
        )
    }

    @Synchronized
    private fun onDualDeviceSetAck(command: Int) {
        if (!isGaiaReady()) return
        when (command) {
            GaiaConstants.CMD_OBT_SET_STATE -> fetchDualDeviceState()
            GaiaConstants.CMD_OBT_SET_TIMEOUT -> fetchDualDeviceTimeout()
            GaiaConstants.CMD_OBT_DISCONNECT_DEVICE -> fetchDualDevicePeers()
        }
    }

    // ── 双麦降噪（feature 35 / 0x23，官方 Laf5;）──

    @Synchronized
    fun fetchDualMicEnc() {
        if (simConnected) {
            val cur = if (ExtendedFeaturesState.isDualMicEncKnown())
                if (ExtendedFeaturesState.isDualMicEncOn()) 1 else 0 else 0
            ExtendedFeaturesState.onDualMicEncState(cur)
            dcBridge?.onDualMicEncResult(cur)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_DUAL_MIC_ENC, GaiaConstants.CMD_DMIC_GET_STATE, ByteArray(0))
    }

    @Synchronized
    fun setDualMicEnc(enabled: Boolean) {
        val target = if (enabled) 1 else 0
        if (simConnected) {
            ExtendedFeaturesState.onDualMicEncState(target)
            dcBridge?.onDualMicEncResult(target)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_DUAL_MIC_ENC, GaiaConstants.CMD_DMIC_SET_STATE, byteArrayOf(target.toByte()))
    }

    // ── 查找耳机（feature 34 / 0x22，官方 Lff5;，无回包）──

    @Synchronized
    fun findEarbudRing(arg: Int = 1) {
        if (arg !in 0..0xFF || simConnected || !isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_FIND_EARBUD, GaiaConstants.CMD_FIND_RING, byteArrayOf(arg.toByte()))
    }

    @Synchronized
    fun findEarbudStop() {
        if (simConnected || !isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_FIND_EARBUD, GaiaConstants.CMD_FIND_STOP, ByteArray(0))
    }

    // ── ANC V3（feature 33 / 0x21，官方 Loe5;）──

    @Synchronized
    fun fetchAnc3AntiWind() {
        if (simConnected) {
            val cur = if (ExtendedFeaturesState.isAnc3AntiWindKnown())
                if (ExtendedFeaturesState.isAnc3AntiWindOn()) 1 else 0 else 0
            ExtendedFeaturesState.onAnc3AntiWindState(cur)
            dcBridge?.onAnc3AntiWindResult(cur)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_GET_ANTI_WIND, ByteArray(0))
    }

    @Synchronized
    fun setAnc3AntiWind(enabled: Boolean) {
        val target = if (enabled) 1 else 0
        if (simConnected) {
            ExtendedFeaturesState.onAnc3AntiWindState(target)
            dcBridge?.onAnc3AntiWindResult(target)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_SET_ANTI_WIND, byteArrayOf(target.toByte()))
    }

    @Synchronized
    fun fetchAnc3SwitchConf() {
        if (simConnected) return
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_GET_SWITCH_CONF, ByteArray(0))
    }

    @Synchronized
    fun setAnc3SwitchConf(conf5: ByteArray) {
        if (conf5.size != 5) return
        if (simConnected) {
            ExtendedFeaturesState.onAnc3SwitchConf(conf5)
            dcBridge?.onAnc3SwitchConfResult(conf5.copyOf())
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_SET_SWITCH_CONF, conf5.copyOf())
    }

    @Synchronized
    fun resolveAncSwitchConfFeature(): Int {
        val seen = ExtendedFeaturesState.getAncSwitchConfFeature()
        if (seen >= 0 && (hasFeature(seen) || ExtendedFeaturesState.getAncSwitchConf() != null)) return seen
        return when {
            shouldQueryFeature(GaiaCommands.F_ANC_V3) && hasFeature(GaiaCommands.F_ANC_V3) -> GaiaConstants.FEATURE_ANC_V3
            shouldQueryFeature(GaiaCommands.F_ANC_V2) && hasFeature(GaiaCommands.F_ANC_V2) -> GaiaConstants.FEATURE_ANC_V2
            shouldQueryFeature(GaiaCommands.F_AUDIO_CURATION) && hasFeature(GaiaCommands.F_AUDIO_CURATION) -> GaiaConstants.F_AUDIO_CURATION
            else -> -1
        }
    }

    @Synchronized
    fun fetchAncSwitchConf(featureOverride: Int = -1) {
        if (simConnected) {
            val cur = ExtendedFeaturesState.getAncSwitchConf()
                ?: byteArrayOf(1, 1, 1, 1, 0)
            val feat = if (featureOverride >= 0) featureOverride else GaiaConstants.F_AUDIO_CURATION
            ExtendedFeaturesState.onAncSwitchConf(feat, cur)
            dcBridge?.onAncSwitchConfResult(feat, cur.copyOf())
            return
        }
        if (!isGaiaReady()) return
        val feat = if (featureOverride >= 0) featureOverride else resolveAncSwitchConfFeature()
        if (feat < 0) return
        writeCommand(feat, GaiaConstants.CMD_AC_GET_SWITCH_CONF, ByteArray(0))
    }

    @Synchronized
    fun setAncSwitchConf(conf5: ByteArray, featureOverride: Int = -1) {
        val parsed = GaiaCommands.parseAncSwitchConf(conf5) ?: return
        val bytes = parsed.toBytes()
        val feat = if (featureOverride >= 0) featureOverride else resolveAncSwitchConfFeature()
        if (feat < 0) return
        if (simConnected) {
            ExtendedFeaturesState.onAncSwitchConf(feat, bytes)
            dcBridge?.onAncSwitchConfResult(feat, bytes.copyOf())
            return
        }
        if (!isGaiaReady()) return
        AppLog.d(GaiaConstants.TAG, "ancSwitchConfSet feat=$feat hex=${AppLog.hex(bytes)}")
        writeCommand(feat, GaiaConstants.CMD_AC_SET_SWITCH_CONF, bytes)
    }

    // ── 触控 V4（feature 31 / 0x1F，官方 Leg5; + Lr15;）──

    // ── 触控 V2（feature 22 / 0x16，官方 Lag5; + Lr15; + Lxi4;）──

    @Synchronized
    fun fetchTouch2DefaultActions() {
        if (simConnected || !isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_TOUCHV2, GaiaConstants.CMD_TOUCH2_GET_DEFAULT_ACTION, ByteArray(0))
    }

    @Synchronized
    fun fetchTouch2CurrentActions() {
        if (simConnected) {
            val cur = ExtendedFeaturesState.getTouch2CurrentActions()
                ?: intArrayOf(1, 1, 2, 3, 6, 6, 7, 7, 0, 0)
            ExtendedFeaturesState.onTouch2CurrentActions(cur)
            dcBridge?.onTouch2CurrentActionsResult(cur.copyOf())
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_TOUCHV2, GaiaConstants.CMD_TOUCH2_GET_CURRENT_ACTION, ByteArray(0))
    }

    @Synchronized
    fun setTouch2CurrentActions(actions10: IntArray) {
        if (actions10.size != 10 || actions10.any { it !in 0..0x0F }) return
        if (simConnected) {
            ExtendedFeaturesState.onTouch2CurrentActions(actions10)
            dcBridge?.onTouch2CurrentActionsResult(actions10.copyOf())
            return
        }
        if (!isGaiaReady()) return
        val encoded = GaiaCommands.encodeTouchNibbleActions(actions10, 5)
        AppLog.d(GaiaConstants.TAG, "touch2Set=" + AppLog.hex(encoded))
        writeCommand(GaiaConstants.FEATURE_TOUCHV2, GaiaConstants.CMD_TOUCH2_SET_CURRENT_ACTION, encoded)
    }

    // ── 触控 V3（feature 26 / 0x1A，官方 Lcg5; + Ls15; + Lrc2;）──

    @Synchronized
    fun fetchTouch3DefaultActions() {
        if (simConnected || !isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_TOUCHV3, GaiaConstants.CMD_TOUCH3_GET_DEFAULT_ACTION, ByteArray(0))
    }

    @Synchronized
    fun fetchTouch3CurrentActions() {
        if (simConnected) {
            val cur = ExtendedFeaturesState.getTouch3CurrentActions()
                ?: intArrayOf(1, 1, 2, 3, 6, 6, 7, 7, 0, 0, 0, 0, 0, 0)
            ExtendedFeaturesState.onTouch3CurrentActions(cur)
            dcBridge?.onTouch3CurrentActionsResult(cur.copyOf())
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_TOUCHV3, GaiaConstants.CMD_TOUCH3_GET_CURRENT_ACTION, ByteArray(0))
    }

    @Synchronized
    fun setTouch3CurrentActions(actions14: IntArray) {
        if (actions14.size != 14 || actions14.any { it !in 0..0x0F }) return
        if (simConnected) {
            ExtendedFeaturesState.onTouch3CurrentActions(actions14)
            dcBridge?.onTouch3CurrentActionsResult(actions14.copyOf())
            return
        }
        if (!isGaiaReady()) return
        val encoded = GaiaCommands.encodeTouchNibbleActions(actions14, 7)
        AppLog.d(GaiaConstants.TAG, "touch3Set=" + AppLog.hex(encoded))
        writeCommand(GaiaConstants.FEATURE_TOUCHV3, GaiaConstants.CMD_TOUCH3_SET_CURRENT_ACTION, encoded)
    }

    // ── 触控 V4（feature 31 / 0x1F，官方 Leg5; + Lr15;）──

    @Synchronized
    fun fetchTouch4KnockState() {
        if (simConnected) {
            val cur = if (ExtendedFeaturesState.isTouch4KnockKnown())
                if (ExtendedFeaturesState.isTouch4KnockOn()) 1 else 0 else 0
            ExtendedFeaturesState.onTouch4KnockState(cur)
            dcBridge?.onTouch4KnockResult(cur)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_GET_KNOCK_STATE, ByteArray(0))
    }

    @Synchronized
    fun setTouch4KnockState(enabled: Boolean) {
        val target = if (enabled) 1 else 0
        if (simConnected) {
            ExtendedFeaturesState.onTouch4KnockState(target)
            dcBridge?.onTouch4KnockResult(target)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_SET_KNOCK_STATE, byteArrayOf(target.toByte()))
    }

    @Synchronized
    fun fetchTouch4DefaultActions() {
        if (simConnected || !isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_DEFAULT_ACTION, ByteArray(0))
    }

    @Synchronized
    fun fetchTouch4CurrentActions() {
        if (simConnected || !isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_GET_CURRENT_ACTION, ByteArray(0))
    }

    @Synchronized
    fun setTouch4CurrentActions(actions10: IntArray) {
        if (actions10.size != 10 || actions10.any { it !in 0..7 }) return
        if (simConnected) {
            ExtendedFeaturesState.onTouch4CurrentActions(actions10)
            dcBridge?.onTouch4CurrentActionsResult(actions10.copyOf())
            return
        }
        if (!isGaiaReady()) return
        val encoded = GaiaCommands.encodeTouch4Actions(actions10)
        AppLog.d(GaiaConstants.TAG, "touch4Set=" + AppLog.hex(encoded))
        writeCommand(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_SET_CURRENT_ACTION, encoded)
    }

    // ── 提示音（feature 14 / 0x0E，官方 V3VoicePlugin：一次写入完整配置，禁止丢音量/索引）──

    @Synchronized
    fun fetchVoiceConf() {
        if (simConnected) {
            val cur = ExtendedFeaturesState.getVoiceConf()
                ?: GaiaCommands.VoiceConf(enabled = true, volume = 50, index = 1, format = 3)
            ExtendedFeaturesState.onVoiceConf(cur)
            dcBridge?.onVoiceConfResult(cur)
            return
        }
        if (!isGaiaReady()) return
        writeCommand(GaiaConstants.FEATURE_VOICE, GaiaConstants.CMD_VOICE_GET_CONF, ByteArray(0))
    }

    @Synchronized
    fun setVoiceEnabled(enabled: Boolean) {
        val current = ExtendedFeaturesState.getVoiceConf() ?: return
        val next = current.copy(enabled = enabled)
        if (simConnected) {
            ExtendedFeaturesState.onVoiceConf(next)
            dcBridge?.onVoiceConfResult(next)
            return
        }
        if (!isGaiaReady()) return
        val payload = byteArrayOf(if (next.enabled) 1 else 0, next.volume.toByte(), next.index.toByte())
        ExtendedFeaturesState.markVoiceSetPending(next)
        AppLog.d(GaiaConstants.TAG, "voiceSetEnabled en=${next.enabled} vol=${next.volume} idx=${next.index}")
        writeCommand(GaiaConstants.FEATURE_VOICE, GaiaConstants.CMD_VOICE_SET_CONF, payload)
    }

    @Synchronized
    fun setVoiceVolume(volume: Int) {
        val current = ExtendedFeaturesState.getVoiceConf() ?: return
        if (!current.hasVolume) return
        val clamped = volume.coerceIn(0, GaiaCommands.VOICE_VOLUME_MAX)
        val next = current.copy(volume = clamped)
        if (simConnected) {
            ExtendedFeaturesState.onVoiceConf(next)
            dcBridge?.onVoiceConfResult(next)
            return
        }
        if (!isGaiaReady()) return
        val payload = byteArrayOf(if (next.enabled) 1 else 0, next.volume.toByte(), next.index.toByte())
        ExtendedFeaturesState.markVoiceSetPending(next)
        AppLog.d(GaiaConstants.TAG, "voiceSetVolume en=${next.enabled} vol=${next.volume} idx=${next.index}")
        writeCommand(GaiaConstants.FEATURE_VOICE, GaiaConstants.CMD_VOICE_SET_CONF, payload)
    }

    @Synchronized
    private fun onExtraFeatureSetAck(feature: Int, command: Int) {
        if (!isGaiaReady()) return
        when {
            feature == GaiaConstants.FEATURE_VOICE && command == GaiaConstants.CMD_VOICE_SET_CONF -> {
                if (ExtendedFeaturesState.onVoiceSetAck()) {
                    fetchVoiceConf()
                }
            }
            feature == GaiaConstants.FEATURE_DUAL_MIC_ENC && command == GaiaConstants.CMD_DMIC_SET_STATE ->
                fetchDualMicEnc()
            feature == GaiaConstants.FEATURE_ANC_V3 && command == GaiaConstants.CMD_ANC3_SET_ANTI_WIND ->
                fetchAnc3AntiWind()
            feature == GaiaConstants.FEATURE_ANC_V3 && command == GaiaConstants.CMD_ANC3_SET_SWITCH_CONF ->
                fetchAnc3SwitchConf()
            (feature == GaiaConstants.FEATURE_ANC_V2 || feature == GaiaConstants.F_AUDIO_CURATION) &&
                command == GaiaConstants.CMD_AC_SET_SWITCH_CONF ->
                fetchAncSwitchConf(feature)
            feature == GaiaConstants.FEATURE_TOUCHV2 && command == GaiaConstants.CMD_TOUCH2_SET_CURRENT_ACTION ->
                fetchTouch2CurrentActions()
            feature == GaiaConstants.FEATURE_TOUCHV3 && command == GaiaConstants.CMD_TOUCH3_SET_CURRENT_ACTION ->
                fetchTouch3CurrentActions()
            feature == GaiaConstants.FEATURE_TOUCHV4 && command == GaiaConstants.CMD_TOUCH4_SET_KNOCK_STATE ->
                fetchTouch4KnockState()
            feature == GaiaConstants.FEATURE_TOUCHV4 && command == GaiaConstants.CMD_TOUCH4_SET_CURRENT_ACTION ->
                fetchTouch4CurrentActions()
        }
    }

    // ── 支持列表（feature 0x00 / cmd 0x04）：每次连接只请求一次，刷新时强制重取 ──
    private val FEATURE_QUERY_ENABLED = false
    private var featReqDone = false

    /**
     * 请求一次「支持的 feature 列表」。
     *
     * 只读、不改设备状态；与官方 App 连接后的握手同款。
     * 去重规则：同一连接内只发一次（[force] 为真时例外），且 10 秒内不重复发，
     * 避免连断抖动时刷屏。
     */
    fun requestSupportedFeatures(force: Boolean = false) {
        // 保留实现供后续研究：实测该机型对 00 1D 00 xx 不回包，因此默认关闭，
        // 不在连接流程里白发请求。需要实验时把开关改成 true 即可。
        if (!FEATURE_QUERY_ENABLED) return
        // 只保留「每次连接一次」这一个条件：同一连接内不重复发，
        // 刷新按钮用 force 绕过。不叠加时间窗等额外防御 —— 连接路径越简单越不容易出问题。
        if (!force && featReqDone) return
        featReqDone = true
        // 官方连接后的握手顺序：先读基础信息（00 01），再读支持列表（00 04）。
        // 实测单独发 00 04 设备不回应，按官方顺序补上前一条。
        writeCommand(GaiaConstants.FEATURE_BASIC, 0x01, ByteArray(0))
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching {
                writeCommand(GaiaConstants.FEATURE_BASIC,
                        GaiaConstants.CMD_GET_SUPPORTED_FEATURES, ByteArray(0))
            }
        }, 250L)
        val caller = Throwable().stackTrace.take(5)
                .joinToString(" <- ") {
                    it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber
                }
        AppLog.i(GaiaConstants.TAG, "request supported features (force=" + force + ") caller=" + caller)
    }

    /** 链路断开时复位，允许下一次连接重新请求。 */
    fun resetFeatureRequestState() {
        featReqDone = false
    }

    fun fetchAncMode(cb: AncControlCallback?) {
        this.ancCallback = cb
        if (simConnected) {
            val m = AncBridge.getCurrentMode()
            cb?.onAncModeResult(if (m >= 0) m else 1)
            return
        }
        Log.d(GaiaConstants.TAG, "fetchAncMode path=" + probe.ancPath +
                " devName=" + profileName() +
                " profile=" + AncProfileLib.matchedProfileName(connectedDeviceName))
        when (probe.ancPath) {
            GaiaCommands.ANC_PATH_ANC_V3 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_GET_CURRENT_MODE, ByteArray(0))
            GaiaCommands.ANC_PATH_ANC_V2 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V2, GaiaConstants.CMD_GET_CURRENT_MODE, ByteArray(0))
            GaiaCommands.ANC_PATH_ANC_V1 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V1, GaiaConstants.CMD_ANC1_GET_ANC_STATE, ByteArray(0))
            GaiaCommands.ANC_PATH_AUDIO_CURATION ->
                writeCommand(GaiaConstants.F_AUDIO_CURATION, GaiaConstants.CMD_AC_GET_MODE, ByteArray(0))
            else -> cb?.onAncError("ANC 能力未就绪")
        }
    }

    fun ancCapabilityStatus(): Int = probe.status()

    /**
     * 当前设备在 GAIA 协议下**实际可用**的 App UI 档位
     * （0=关闭 1=降噪 2=透传 3=抗风 4=自适应 5=直播）。
     *
     * 数据驱动：完全由能力探测出的 ANC 路径决定，不硬编码任何型号 ——
     * 不同耳机支持到哪一档，这里就报哪一档。
     *
     * 与 [GaiaCommands.ancDevFromUi] 的支持范围必须保持一致：
     * 那里发不出去的模式，这里就不该对外宣称支持。
     */
    fun supportedUiModes(): IntArray = when (probe.ancPath) {
        GaiaCommands.ANC_PATH_ANC_V3 -> intArrayOf(0, 1, 2, 3, 4)
        // 3.0.3: ANC_V2 先问型号档案 —— 布丁支持 [关,降,透,抗,自适应]（不含直播），
        // 这样官方面板 / 通知 / 弹窗都不会长出点了没反应的空档位。
        // 未收录型号只宣告基础 4 档（0..3）：自适应(4) 与直播(5) 属于固件新增能力，
        // 无档案时拿不到证据，宣告出去就是「点了没反应」；宁可少一档也不给死按钮。
        GaiaCommands.ANC_PATH_ANC_V2 -> AncProfileLib.supportedAncV2UiModes(connectedDeviceName)
                ?: AncProfileLib.BASIC_UI_MODES
        // 3.2.20: AudioCuration 也要读型号档案的档位，不能再一律宣告 4 档。
        //
        // 此前这里直接返回 BASIC_UI_MODES，于是只有 2 档的设备（如知更鸟）会多出
        // 「关闭」「抗风噪」两个死按钮 —— issue #12 的「透传按钮是摆设」正是同类问题：
        // 按钮在、发出去的档位设备不认。档案里 setMap 为 -1 的槽位即不支持。
        GaiaCommands.ANC_PATH_AUDIO_CURATION ->
            AncProfileLib.supportedUiModes(connectedDeviceName) ?: AncProfileLib.BASIC_UI_MODES
        GaiaCommands.ANC_PATH_ANC_V1 -> intArrayOf(0, 1)
        else -> IntArray(0)
    }

    private fun readAncMap(): IntArray {
        val sp = context?.getSharedPreferences("cfg", 0)
        // 型号档案映射（忽略用户自定义）—— 它才是「用户没改过的格子」的正确回退基准。
        // 原实现回退的是名义默认映射 DEFAULT_MAP，于是只要用户在设置页改过任意一格，
        // 其余三格就被静默改写成名义顺序；而设备码 3/4 在不同型号上分别对应
        // 「抗风」与「透传」，名义顺序刚好对调 —— 在 GA2 / 太空漫游2 上表现为两按钮互换。
        val profileMap = AncProfileLib.resolve(connectedDeviceName, null)
        healStaleCustomAncMap(sp, profileMap)
        val custom: IntArray? = if ((sp?.getInt("anc_map_custom", 0) ?: 0) == 1) {
            val m = IntArray(4)
            for (i in 0..3) {
                val v = sp?.getInt("anc_map_" + i, profileMap[i]) ?: profileMap[i]
                m[i] = if (v in -1..5) v else profileMap[i]
            }
            m
        } else null
        val map = custom ?: profileMap
        val src = if (custom != null) "custom" else if (AncProfileLib.matchedProfileName(connectedDeviceName) != "默认") "profile" else "default"
        AppLog.d(GaiaConstants.TAG, "ancSetMap src=" + src + " map=" + map.contentToString() +
                " profile=" + AncProfileLib.matchedProfileName(connectedDeviceName))
        return if (map.any { it !in -1..5 }) AncProfileLib.DEFAULT_MAP else map
    }

    /**
     * 一次性修复：旧版本「部分自定义」留下的脏映射。
     *
     * 历史缺陷——设置页只写被编辑的那一格，未编辑的格子落库时回退到名义默认
     * 映射（DEFAULT_MAP）而不是型号档案，于是 GA2 上凭空出现「透传↔抗风互换」
     * （实测残留 anc_map_2=3 / anc_map_3=4，另外两格被隐式写成名义顺序）。
     *
     * 特征签名：重建出的自定义映射恰好 == DEFAULT_MAP，而当前型号档案 != DEFAULT_MAP。
     * 这种组合只可能是该缺陷的产物——在 GA2 上真心想要名义顺序本身就是错的，
     * 故清除后交回型号档案。仅在设备名已知（档案可信）时执行，且只跑一次
     * （标记 anc_map_migrated_v3）。
     */
    private fun healStaleCustomAncMap(sp: android.content.SharedPreferences?, profileMap: IntArray) {
        if (sp == null) return
        if (connectedDeviceName.isNullOrEmpty()) return
        if (sp.getInt("anc_map_migrated_v3", 0) == 1) return
        val ed = sp.edit().putInt("anc_map_migrated_v3", 1)
        if (sp.getInt("anc_map_custom", 0) != 1) { ed.commit(); return }
        val rebuilt = IntArray(4) { sp.getInt("anc_map_" + it, AncProfileLib.DEFAULT_MAP[it]) }
        val artifact = AncProfileLib.isStalePartialCustom(rebuilt, profileMap)
        if (artifact) {
            for (i in 0..3) ed.remove("anc_map_" + i)
            ed.remove("anc_map_custom")
            AppLog.w(GaiaConstants.TAG, "ancMap: 清除旧版部分自定义残留 " + rebuilt.contentToString() +
                    " -> 型号档案 " + profileMap.contentToString() +
                    " (profile=" + AncProfileLib.matchedProfileName(connectedDeviceName) + ")")
        }
        ed.commit()
    }

    private fun readAncGetMap(): IntArray? {
        // 3.0.3: ANC_V2 型号档案的 dev -> UI（布丁 1=自适应 / 4=基础降噪）；未收录型号回退恒等（null）。
        if (probe.ancPath == GaiaCommands.ANC_PATH_ANC_V2) {
            val v2 = AncProfileLib.resolveAncV2Get(connectedDeviceName)
            AppLog.d(GaiaConstants.TAG, "ancGetMap(V2) " + (v2?.contentToString() ?: "identity"))
            return v2
        }
        val sp = context?.getSharedPreferences("cfg", 0)
        val customSet = (sp?.getInt("anc_map_custom", 0) ?: 0) == 1
        Log.d(GaiaConstants.TAG, "readAncGetMap devName=" + profileName() +
                " customSet=" + customSet + " ctx=" + (context != null))
        val m = AncProfileLib.resolveGetMap(connectedDeviceName, customSet)
        AppLog.d(GaiaConstants.TAG, "ancGetMap " + (m?.contentToString() ?: "null(fallback indexOf)") +
                " customSet=" + customSet)
        return m
    }

    fun getEffectiveAncMap(): IntArray = readAncMap()
    fun getConnectedDeviceName(): String? = connectedDeviceName
    fun getContext(): android.content.Context? = context

    fun setAncMode(mode: Int, cb: AncControlCallback?) {
        this.ancCallback = cb
        if (simConnected) { cb?.onAncModeResult(mode); return }
        val path = probe.ancPath
        // 3.0.3: ANC_V2 走型号档案（布丁 UI1 降噪 -> dev 4 基础降噪 / UI4 自适应 -> dev 1），
        // 未收录型号返回 null -> GaiaCommands 回退恒等映射，行为与旧版一致。
        val dev = GaiaCommands.ancDevFromUi(
                path, mode, readAncMap(), AncProfileLib.resolveAncV2Set(connectedDeviceName))
        if (dev < 0) {
            val reason = if (path == GaiaCommands.ANC_PATH_UNKNOWN)
                "ANC 能力尚未就绪或无 ANC 能力" else "该设备不支持此模式"
            Log.w(GaiaConstants.TAG, "setAncMode: mode " + mode + " not allowed on path " + path)
            cb?.onAncError(reason)
            return
        }
        Log.d(GaiaConstants.TAG, "setAncMode ui=" + mode + " path=" + path + " dev=" + dev)
        when (path) {
            GaiaCommands.ANC_PATH_ANC_V3 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_SET_CURRENT_MODE, byteArrayOf(dev.toByte()))
            GaiaCommands.ANC_PATH_ANC_V2 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V2, GaiaConstants.CMD_SET_CURRENT_MODE, byteArrayOf(dev.toByte()))
            GaiaCommands.ANC_PATH_ANC_V1 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V1, GaiaConstants.CMD_ANC1_SET_ANC_STATE, byteArrayOf(dev.toByte()))
            GaiaCommands.ANC_PATH_AUDIO_CURATION ->
                writeCommand(GaiaConstants.F_AUDIO_CURATION, GaiaConstants.CMD_AC_SET_MODE, byteArrayOf(dev.toByte()))
            else -> Log.w(GaiaConstants.TAG, "setAncMode: no write, path=" + path)
        }
    }

    /** alpha2.28: writeCommand delegates to sendGaia (single write path) */
    private fun writeCommand(feature: Int, command: Int, payload: ByteArray) {
        val packet = GaiaCommands.v3Packet(feature, command, payload)
        Log.d(GaiaConstants.TAG, "TX feature=0x" + Integer.toHexString(feature) +
                " cmd=0x" + Integer.toHexString(command) + " " + payload.contentToString())
        sendGaia(packet)
    }

    fun sendGaia(packet: ByteArray) {
        val rfcomm: GaiaRfcommTransport?
        synchronized(this) {
            if (useRfcomm) {
                rfcomm = rfcommTransport
            } else {
                val g = gatt; val ch = cmdChar
                if (g == null || ch == null) { callback?.onError("GAIA 未连接"); return }
                enqueueWrite(g, ch, packet)
                return
            }
        }
        val transport = rfcomm ?: return
        if (android.os.Looper.getMainLooper() != null) {
            rfcommWriteExecutor.execute { transport.send(packet) }
        } else {
            transport.send(packet)
        }
    }

    private fun enqueueWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, packet: ByteArray,
                             start: java.util.function.BooleanSupplier = java.util.function.BooleanSupplier { true }): Boolean {
        val value = packet.copyOf()
        return gattOperations.enqueue(g, GattOperationQueue.Kind.WRITE, ch, isCurrent = { start.asBoolean }) {
            submitGattWrite(ch.properties) { writeType ->
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(ch, value, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    run {
                        ch.value = value
                        ch.writeType = writeType
                        g.writeCharacteristic(ch)
                    }
                }
            }
        }
    }

    fun getSrcClient(): BleSourceSwitchClient? = srcClient
    fun hasSrcService(): Boolean = srcClient != null && srcClient!!.isPresent()

    fun activeProtocol(): String {
        if (useRfcomm) return "RFCOMM"
        val gaia = cmdChar != null
        val src = srcClient != null && srcClient!!.isPresent()
        return when {
            gaia && src -> "GAIA+9ECA"
            src -> "9ECA"
            gaia -> "GAIA"
            else -> "NONE"
        }
    }

    @Synchronized
    fun sendSrc(frame: ByteArray) {
        val g = gatt; val ch = srcCmdChar
        if (g == null || ch == null) { callback?.onError("设备不支持 BleSourceSwitch 服务"); return }
        enqueueWrite(g, ch, frame)
    }

    /** alpha2.27: broadcast battery update to GMS process */
    private fun sendBatteryBroadcast(left: Int, right: Int) {
        val addr = deviceAddress
        val actualLeft = if (left >= 0) left else BatteryStore.getGaiaLeft(addr)
        val actualRight = if (right >= 0) right else BatteryStore.getGaiaRight(addr)
        try {
            val ctx = context ?: return
            val i = android.content.Intent(com.fxxkmoondrop.secret.hook.FastPairHookEntry.ACTION_BATTERY_UPDATE)
            i.putExtra("left", actualLeft)
            i.putExtra("right", actualRight)
            i.setPackage(com.fxxkmoondrop.secret.hook.FastPairHookEntry.PKG_GMS)
            ctx.sendBroadcast(i)
            Log.d(GaiaConstants.TAG, "battery broadcast -> GMS: l=" + actualLeft + " r=" + actualRight)
        } catch (_: Throwable) { }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            synchronized(this@GaiaBleClient) { handleConnectionStateChange(g, status, newState) }
        }

        private fun handleConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS && newState != BluetoothProfile.STATE_DISCONNECTED) {
                failSession("GATT connection failed: $status")
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d(GaiaConstants.TAG, "gatt connected, discovering services")
                connectedDeviceName = g.device?.name
                if (connectedDeviceName.isNullOrEmpty()) {
                    connectedDeviceName = scanHits.firstOrNull {
                        it.device.address.equals(g.device?.address, true)
                    }?.scanRecord?.deviceName
                }
                // alpha2.29: fallback to scan-cached name (direct reconnect may have null g.device.name)
                if (connectedDeviceName.isNullOrEmpty()) {
                    connectedDeviceName = cachedLeName
                }
                Log.d(GaiaConstants.TAG, "connected name=" + connectedDeviceName +
                        " ancProfile=" + AncProfileLib.matchedProfileName(connectedDeviceName) +
                        " leAddrVerified=" + leAddrVerified)
                AppLog.i(GaiaConstants.TAG, "GATT connected " + deviceAddress + " -> discovering services")
                emptySvcRetries = 0   // 3.3.2: 新会话重新开始计数
                if (deviceAddress != null) lastConnectedAddr = deviceAddress
                // alpha2.41.9: GATT 已连接 != 服务已验证，持久化统一交给 onServicesDiscovered
                // 确认 GAIA/9ECA 之后再写（此前这里会把“只有 GATT、没有 GAIA”的地址写进缓存）
                armPendingDeadline()
                val accepted = try { g.discoverServices() } catch (_: Exception) { false }
                if (!accepted) failSession("GAIA 服务发现失败")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.d(GaiaConstants.TAG, "gatt disconnected status=" + status)
                AppLog.w(GaiaConstants.TAG, "GATT disconnected status=" + status + " addr=" + deviceAddress)
                disconnectInternal()
                // 3.2.6: status=0（对端/本地正常断开）在「本次会话还没连上过」时也要走候选推进。
                // 原先只有异常断开才处理，于是当首选候选是一个**已失效的 LE 地址**时：
                // 连不上 -> 断开回调 status=0 -> 原地不处理 -> 下轮轮询又拿同一个地址去连，
                // 永远换不到下一个候选（日志表现为反复 "connectGatt(auto) <同一地址> (cand 0/N)"）。
                // 耳机换过 LE 地址（重连/重配对）后这就是死循环；把这种情况纳入推进即可自愈。
                if ((status != BluetoothGatt.GATT_SUCCESS || !everConnected) && shouldKeepRetrying()) {
                    attemptCount++
                    Log.d(GaiaConstants.TAG, "unexpected disconnect, attemptCount=" + attemptCount +
                            " candidates=" + (candidates?.size ?: 0) + " idx=" + candidateIdx)
                    if (candidates != null && candidateIdx < candidates!!.size - 1) {
                        advanceCandidate()
                        val target = candidates!![candidateIdx]
                        Log.d(GaiaConstants.TAG, "try next candidate: " + target)
                        connect(context!!, target)
                    } else if (attemptCount >= 2 && candidates != null) {
                        Log.w(GaiaConstants.TAG, "all candidates failed, start generic moondrop scan")
                        clearCachedLe()
                        candidates = null
                        candidateIdx = 0
                        attemptCount = 0
                        postSessionDelayed({ startGenericScan() }, 500)
                    } else {
                        // alpha2.40.x: 单候选或无候选时，服务发现阶段断连(如 status=147) 不能静默卡住。
                        // 记录地址并延迟重连同一地址；首次失败后回退 TRANSPORT_AUTO（dual-mode TWS 更稳）。
                        val retryAddr = deviceAddress ?: lastConnectedAddr
                        if (retryAddr != null) {
                            if (!transportAutoTried) {
                                // alpha2.40.x: 首次失败 -> 回退 TRANSPORT_AUTO（dual-mode TWS 更稳）
                                Log.w(GaiaConstants.TAG, "solo/single-candidate disconnect(status=" + status +
                                        "), retry same addr=" + retryAddr + " -> TRANSPORT_AUTO")
                                transportAutoTried = true
                                postSessionDelayed({
                                    if (!connected) connect(context!!, retryAddr)
                                }, 900)
                            } else if (!rfcommFallbackTried) {
                                // alpha2.42: LE + TRANSPORT_AUTO 仍失败 -> 主动尝试 RFCOMM/SPP 兜底（默认，所有设备）
                                rfcommFallbackTried = true
                                Log.w(GaiaConstants.TAG, "LE/AUTO still failing(status=" + status +
                                        "), try RFCOMM/SPP fallback (default) " + retryAddr)
                                AppLog.w(GaiaConstants.TAG, "protocol: LE/TRANSPORT_AUTO failed, trying RFCOMM/SPP fallback (default)")
                                try {
                                    val remote = BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(retryAddr)
                                    if (remote != null) {
                                        tryRfcommFallback(remote)
                                    } else {
                                        postSessionDelayed({ if (!connected) connect(context!!, retryAddr) }, 900)
                                    }
                                } catch (e: Exception) {
                                    Log.e(GaiaConstants.TAG, "RFCOMM fallback fail: " + e)
                                    postSessionDelayed({ if (!connected) connect(context!!, retryAddr) }, 900)
                                }
                            } else {
                                // alpha2.42: RFCOMM 已试过仍失败 -> 本连接会话不再重试，等 detect 下轮 re-scan
                                Log.d(GaiaConstants.TAG, "RFCOMM fallback already tried, wait for next detect scan")
                            }
                        }
                    }
                }
                try { context?.let { HeadsetGate.clearConnectedMac(it) } }
                catch (e: Exception) { Log.d(GaiaConstants.TAG, "clearConnectedMac fail: " + e) }
                callback?.onDisconnected(deviceAddress ?: "")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            synchronized(this@GaiaBleClient) { handleServicesDiscovered(g, status) }
        }

        private fun handleServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(GaiaConstants.TAG, "service discovery failed status=" + status)
                failSession("GAIA 服务发现失败")
                return
            }
            try {
                protocolRefuted = false   // 本轮服务发现重新裁定，避免沿用上一次的结论
                AppLog.i(GaiaConstants.TAG, "GATT services(" + (g.services?.size ?: 0) + "): " +
                        (g.services?.joinToString(" ") { it.uuid.toString() } ?: "?"))
                val service = g.getService(GaiaConstants.UUID_SERVICE)
                val foundCmdChar = service?.getCharacteristic(GaiaConstants.UUID_COMMAND)
                val hasGaia = service != null && foundCmdChar != null
                if (hasGaia) {
                    AppLog.i(GaiaConstants.TAG, "protocol: GAIA service present (QCC 系)")
                    transportAutoTried = false
                    if (deviceAddress != null) lastConnectedAddr = deviceAddress
                    cmdChar = foundCmdChar
                    respChar = service.getCharacteristic(GaiaConstants.UUID_RESPONSE)
                    dataChar = service.getCharacteristic(GaiaConstants.UUID_DATA)
                    enableNotification(respChar)
                    enableNotification(dataChar, required = false)
                } else {
                    if (service != null) {
                        Log.w(GaiaConstants.TAG, "GAIA service 存在但缺 command 特征")
                    } else {
                        Log.d(GaiaConstants.TAG, "GAIA service not present（疑为蓝讯 9ECA 设备）")
                    }
                }
                if (g !== gatt) return
                var hasSrc9 = false
                try {
                    val srcSvc = g.getService(UUID.fromString(GaiaCommands.SRC_SERVICE))
                    if (srcSvc != null) {
                        srcCmdChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_COMMAND))
                        srcRespChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_RESPONSE))
                        srcNotifyChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_NOTIFICATION))
                        srcCapChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_CAPABILITY))
                        srcInfoChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_FW_INFO))
                        srcClient = BleSourceSwitchClient(handler, null, this@GaiaBleClient)
                        srcClient?.bind(g, srcCmdChar, srcRespChar, srcNotifyChar, srcCapChar, srcInfoChar)
                        srcClient?.setGattOperations(object : BleSourceSwitchClient.GattOperations {
                            override fun write(ch: BluetoothGattCharacteristic, value: ByteArray, start: java.util.function.BooleanSupplier): Boolean =
                                synchronized(this@GaiaBleClient) { enqueueWrite(g, ch, value, start) }
                            override fun read(ch: BluetoothGattCharacteristic, start: java.util.function.BooleanSupplier): Boolean =
                                synchronized(this@GaiaBleClient) {
                                    gattOperations.enqueue(g, GattOperationQueue.Kind.READ, ch, isCurrent = { start.asBoolean }) {
                                        g.readCharacteristic(ch)
                                    }
                                }
                        })
                        enableNotification(srcRespChar)
                        enableNotification(srcNotifyChar)
                        hasSrc9 = true
                        transportAutoTried = false
                        if (deviceAddress != null) lastConnectedAddr = deviceAddress
                        Log.d(GaiaConstants.TAG, "BleSourceSwitch(9ECA) service ready, srcClient bound")
                        AppLog.i(GaiaConstants.TAG, "protocol: 9ECA(9ECA0000) service present (蓝讯系) -> srcClient bound")
                    } else {
                        Log.d(GaiaConstants.TAG, "BleSourceSwitch service not present on this device")
                    }
                } catch (e: Exception) { Log.e(GaiaConstants.TAG, "src service lookup failed", e) }
                if (g !== gatt) return
                if (!hasGaia && !hasSrc9) {
                    // 3.3.2 修 issue #12：**空服务列表不得判为证伪**。
                    //
                    // 此前不区分「列表为空」与「有服务但缺协议」，一律拉黑。
                    // 实测 ROBIN'S EARPHONES 反复出现 "GATT services(0):"（空，
                    // 且距连接仅数十毫秒），一次就被永久拉黑，之后连探测都进不来，
                    // 表现为「除电量外全部不可用」。
                    //
                    // 空列表是传输层异常（GATT 未就绪 / Android GATT 缓存为空 /
                    // 连到错误 LE 地址），与本文件既有的
                    // 「传输层失败不能判断设备是否支持协议」一致。
                    val verdict = GattProtocolVerdict.decide(
                            g.services?.size ?: 0, hasGaia, hasSrc9)
                    if (verdict == GattProtocolVerdict.Verdict.INCONCLUSIVE) {
                        // 3.3.2: 先延迟重发一次 discoverServices() 自救 —— 空列表
                        // 多半是「连接未就绪就抢跑」，此刻立即可重试。
                        // 重试用尽后才退回 RFCOMM，避免每次空列表都过早放弃 GATT。
                        if (GattProtocolVerdict.shouldRetryEmptyServices(emptySvcRetries)) {
                            emptySvcRetries++
                            AppLog.w(GaiaConstants.TAG,
                                    "GATT 服务列表为空（传输层异常，非协议证伪）"
                                            + " -> 第 " + emptySvcRetries + " 次延迟重试；设备="
                                            + (g.device?.name ?: "?"))
                            val target = g
                            if (emptySvcRetries == 1) refreshGattCache(g)
                            postSessionDelayed({
                                // ① 这一轮 gatt 已被替换/关闭 -> 重试没有意义。
                                //    对失效的 BluetoothGatt 调 discoverServices() 不会报错，
                                //    只会静默返回 false，白等 400ms 还占掉一次额度。
                                if (gatt !== target) {
                                    AppLog.w(GaiaConstants.TAG,
                                            "retry discoverServices skipped: gatt 已替换")
                                    return@postSessionDelayed
                                }
                                if (connected) return@postSessionDelayed   // 已连上就不打扰
                                // ② 必须检查返回值：false = 调用未生效。
                                //    原先忽略返回值，若两次都返回 false，
                                //    额度耗尽后再无出路 —— 设备会永久卡在「连不上」，
                                //    既不再重试也不退回 RFCOMM。
                                val ok = try {
                                    AppLog.i(GaiaConstants.TAG,
                                            "retry discoverServices() #" + emptySvcRetries)
                                    target.discoverServices()
                                } catch (e: Exception) {
                                    Log.w(GaiaConstants.TAG, "retry discoverServices threw", e)
                                    false
                                }
                                if (!ok) {
                                    if (shouldKeepRetrying()) {
                                        AppLog.w(GaiaConstants.TAG,
                                                "retry discoverServices 返回 false -> 退回 RFCOMM")
                                        tryRfcommFallback(target.device)
                                    } else {
                                        failSession("No GAIA/9ECA service")
                                    }
                                }
                            }, EMPTY_SVC_RETRY_DELAY_MS)
                            return
                        }
                        if (shouldKeepRetrying()) {
                            AppLog.w(GaiaConstants.TAG,
                                    "GATT 服务列表持续为空（已重试 " + emptySvcRetries
                                            + " 次）-> 退回 RFCOMM；设备="
                                            + (g.device?.name ?: "?"))
                            tryRfcommFallback(g.device)
                        } else {
                            failSession("No GAIA/9ECA service")
                        }
                        return
                    }
                    // 服务发现成功、但 GATT 里两个协议服务都没有 -> 协议指纹证伪（唯一可拉黑依据）
                    protocolRefuted = true
                    Log.d(GaiaConstants.TAG, "no GATT services found, trying RFCOMM/SPP fallback")
                    AppLog.i(GaiaConstants.TAG, "protocol: no GATT services, trying RFCOMM/SPP fallback")
                    // alpha2.41.9: 该地址未提供 GAIA/9ECA 服务 -> 判为不可用地址：
                    // 移出候选并清除它的持久缓存，让下次连接重新发现正确地址
                    val badAddr = deviceAddress?.uppercase()
                    if (badAddr != null) {
                        invalidLeAddrs.add(badAddr)
                        if (cachedLeAddress?.uppercase() == badAddr) {
                            cachedLeAddress = null
                            cachedLeName = null
                            candidates = null
                            candidateIdx = 0
                            clearLeAddrCache(badAddr)
                            Log.w(GaiaConstants.TAG, "cached LE addr cleared (no GAIA/9ECA on " + badAddr + ")")
                            AppLog.w(GaiaConstants.TAG, "protocol: LE addr " + badAddr
                                    + " has no GAIA/9ECA service, bad cache cleared")
                        }
                    }
                    if (shouldKeepRetrying()) {
                        tryRfcommFallback(g.device)
                    } else {
                        DeviceMatcher.reject(context,
                                runCatching { g.device?.name }.getOrNull() ?: connectedDeviceName ?: cachedLeName)
                        failSession("No GAIA/9ECA service")
                    }
                    return
                }
                // Descriptor setup is bounded per operation, independently of discovery time.
                cancelPendingDeadline()
                gattOperations.whenIdle(g) {
                    if (g !== gatt) return@whenIdle
                    markReady()
                    probe.reset()
                    // alpha2.52: 服务发现确认 GAIA/9ECA 存在 -> 记住设备名，名字门禁此后直接放行
                    DeviceMatcher.learn(context,
                            runCatching { g.device?.name }.getOrNull() ?: cachedLeName)
                    val okAddr = deviceAddress
                    if (okAddr != null) {
                        everConnected = true
                        cachedLeTries = 0   // 3.2.6: 连上了就说明当前地址有效，重新计数
                        // alpha2.41.9: 服务已确认（GAIA 或 9ECA）-> 此时才允许写持久缓存
                        leAddrVerified = true
                        cacheVerifiedLeAddr(okAddr)
                        cachedLeName = runCatching { g.getDevice()?.name }.getOrNull()
                        candidates = arrayOf(okAddr.uppercase())
                        candidateIdx = 0
                        attemptCount = 0
                        Log.d(GaiaConstants.TAG, "GAIA locked to " + okAddr)
                    }
                    Log.d(GaiaConstants.TAG, "GAIA ready")
                    // alpha2.27: 能力探测委托给 CapabilityProbe
                    probe.startProbes()
                    if (g !== gatt) return@whenIdle
                    callback?.onConnected(okAddr ?: "")
                    if (g === gatt) scheduleInitialQueries()
                }
            } catch (e: Exception) {
                Log.e(GaiaConstants.TAG, "onServicesDiscovered error", e)
                if (g === gatt) failSession("GAIA setup failed: ${e.message}")
            }
        }

        private fun enableNotification(ch: BluetoothGattCharacteristic?, required: Boolean = true) {
            if (ch == null) return
            val g = gatt ?: return
            val d = ch.getDescriptor(GaiaConstants.UUID_CCCD) ?: return
            val onRejected: ((String) -> Unit)? = if (required) null else { message ->
                Log.w(GaiaConstants.TAG, "optional GAIA data notification unavailable: $message")
            }
            gattOperations.enqueue(g, GattOperationQueue.Kind.DESCRIPTOR, d, onRejected) {
                if (!g.setCharacteristicNotification(ch, true)) false else {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        run {
                            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            g.writeDescriptor(d)
                        }
                    }
                }
            }
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            synchronized(this@GaiaBleClient) { handleCharacteristicChanged(g, ch, ch.value) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            synchronized(this@GaiaBleClient) { handleCharacteristicChanged(g, ch, value) }
        }

        private fun handleCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray?) {
            if (g !== gatt) return
            if (value == null || value.size < 2) return
            if (ch === srcRespChar || ch === srcNotifyChar) {
                val sc = srcClient
                if (sc != null) sc.onCharacteristicChanged(ch, value) else packetHandler.handleSrcPacket(value)
            } else if (ch === srcCapChar || ch === srcInfoChar) {
                srcClient?.onCharacteristicRead(ch, BluetoothGatt.GATT_SUCCESS, value)
            } else {
                packetHandler.handlePacket(value)
            }
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            synchronized(this@GaiaBleClient) { handleCharacteristicRead(g, ch, ch.value, status) }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            synchronized(this@GaiaBleClient) { handleCharacteristicRead(g, ch, value, status) }
        }

        private fun handleCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray?, status: Int) {
            if (g !== gatt) return
            if (!gattOperations.complete(g, GattOperationQueue.Kind.READ, ch, status) || g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) return
            if (value == null) return
            if (srcClient != null && (ch === srcCapChar || ch === srcInfoChar || ch === srcRespChar)) {
                srcClient?.onCharacteristicRead(ch, status, value)
                return
            }
            if (value.size >= 4) packetHandler.handlePacket(value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            synchronized(this@GaiaBleClient) {
                gattOperations.complete(g, GattOperationQueue.Kind.WRITE, ch, status)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            synchronized(this@GaiaBleClient) {
                gattOperations.complete(g, GattOperationQueue.Kind.DESCRIPTOR, descriptor, status)
            }
        }
    }
}
