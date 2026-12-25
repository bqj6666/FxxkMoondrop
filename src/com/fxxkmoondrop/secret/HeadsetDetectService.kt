package com.fxxkmoondrop.secret

import android.Manifest
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.HashSet

@Suppress("DEPRECATION")
class HeadsetDetectService : Service() {

    // ── 3.4.2 GAIA 重连节流 ──────────────────────────────────
    // 目的：彻底消除「每 5 秒断开重连一次」的风暴（死机诱因）。
    private var gaiaConnectInitiated = false
    private var gaiaAttemptAddr: String? = null
    private var gaiaAttemptAt = 0L
    private var gaiaBackoffUntil = 0L
    private var gaiaFailAddr: String? = null
    companion object {
        @JvmField
        @Volatile
        var RUNNING = false

        private const val TAG = "MoondropHeadset"
        private const val POLL_MS = 5000L
        const val ACTION_MANUAL_CONTROL = "com.fxxkmoondrop.secret.MANUAL_CONTROL"
        const val ACTION_CONNECTION = "com.fxxkmoondrop.secret.HEADSET_CONNECTED"

        /** alpha1.17: 静态共享（服务进程与主界面同进程），供 HeadsetGate 复用已连接的 proxy
         *  ColorOS 上 BluetoothManager.getConnectedDevices(A2DP/HEADSET) 抛
         *  IllegalArgumentException("Profile not supported")，但 profile proxy 可用。 */
        @JvmField
        var sSharedA2dp: BluetoothProfile? = null
        @JvmField
        var sSharedHeadset: BluetoothProfile? = null

        /** alpha1.17: 用服务已连接的 profile proxy 查找 Moondrop 耳机 MAC（ColorOS 兼容，
         *  resolveLeAddress 同款路径，pollConnected 实测可用）。find 顺序 A2DP->HEADSET。 */
        @JvmStatic
        fun findMoondropMacWithProxy(): String? {
            try {
                sSharedA2dp?.let {
                    val m = scanProxy(it.connectedDevices)
                    if (m != null) return m
                }
                sSharedHeadset?.let {
                    val m = scanProxy(it.connectedDevices)
                    if (m != null) return m
                }
            } catch (e: Exception) {
                Log.w(TAG, "findMoondropMacWithProxy fail: $e")
            }
            return null
        }

        private fun scanProxy(devs: List<BluetoothDevice>?): String? {
            if (devs == null) return null
            for (d in devs) {
                val n = d.name
                if (n != null && DeviceMatcher.isMoondrop(n)) return d.address
            }
            return null
        }

        internal fun isCurrentLinkStillPresent(
            curAddr: String,
            nowKeys: Collection<String>,
            resolveAlias: (String) -> String? = { null }
        ): Boolean = nowKeys.any { key ->
            val idx = key.indexOf('|')
            if (idx <= 0) return@any false
            val addr = key.substring(0, idx)
            addr.equals(curAddr, ignoreCase = true) ||
                resolveAlias(addr)?.equals(curAddr, ignoreCase = true) == true ||
                (addr.length >= 12 && curAddr.length >= 12 &&
                    addr.substring(0, 12).equals(curAddr.substring(0, 12), ignoreCase = true))
        }

        internal fun isSameDeviceKey(keyA: String, keyB: String): Boolean {
            val idxA = keyA.indexOf('|')
            val idxB = keyB.indexOf('|')
            if (idxA <= 0 || idxB <= 0) return false
            val addrA = keyA.substring(0, idxA)
            val addrB = keyB.substring(0, idxB)
            val nameA = keyA.substring(idxA + 1)
            val nameB = keyB.substring(idxB + 1)
            return addrA.equals(addrB, ignoreCase = true) ||
                (addrA.length >= 12 && addrB.length >= 12 &&
                    addrA.substring(0, 12).equals(addrB.substring(0, 12), ignoreCase = true)) ||
                (nameA.isNotEmpty() && nameA.equals(nameB, ignoreCase = true))
        }

        internal fun filterStaleGattKeys(
            audioKeys: Set<String>,
            gattKeys: Set<String>,
            proxiesReady: Boolean,
            prevAudioKeys: Set<String>
        ): LinkedHashSet<String> {
            val out = LinkedHashSet<String>(audioKeys)
            for (gKey in gattKeys) {
                val isStale = proxiesReady &&
                    audioKeys.none { isSameDeviceKey(it, gKey) } &&
                    prevAudioKeys.any { isSameDeviceKey(it, gKey) }
                if (!isStale) {
                    out.add(gKey)
                }
            }
            return out
        }

        internal fun shouldTriggerPollPopup(
            key: String,
            audioKeys: Set<String>,
            prevAudioKeys: Set<String>
        ): Boolean = audioKeys.contains(key) && prevAudioKeys.none { isSameDeviceKey(it, key) }
    }

    private var receiver: HeadsetReceiver? = null
    private var registered = false
    private val handler = Handler(Looper.getMainLooper())
    private var a2dpProxy: BluetoothA2dp? = null
    private var headsetProxy: BluetoothHeadset? = null
    private var a2dpReady = false
    private var headsetReady = false
    private var lastSeen = HashSet<String>()
    private var lastAudioSeen = HashSet<String>()
    private var idleTimeout = HeadsetIdleTimeout(SystemClock.elapsedRealtime())
    private var lastStartId = 0
    private var stopping = false

    private val immediatePollRunnable = Runnable {
        if (!stopping) pollConnected()
    }

    private fun scheduleImmediatePoll() {
        handler.removeCallbacks(immediatePollRunnable)
        handler.postDelayed(immediatePollRunnable, 50L)
    }

    private val sleepCheck = Runnable { updateIdle(false) }

    private fun updateIdle(connected: Boolean) {
        handler.removeCallbacks(sleepCheck)
        if (stopping) return
        val remaining = idleTimeout.remainingMs(
            SystemClock.elapsedRealtime(), connected, KeepAlive.enabled(this)
        ) ?: return
        if (remaining == 0L) {
            // A connection start already submitted to Android must win over this old idle deadline.
            if (stopSelfResult(lastStartId)) {
                Log.i(TAG, "monitor idle/manual lease expired")
                stopping = true
                RUNNING = false
                if (KeepAlive.enabled(this)) DeviceNotif.cancelAll(this)
                KeepAlive.markIdle(this)
            }
        } else {
            handler.postDelayed(sleepCheck, remaining)
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (stopping) {
                try { BluetoothAdapter.getDefaultAdapter()?.closeProfileProxy(profile, proxy) }
                catch (e: Exception) { Log.w(TAG, "close late profile proxy failed", e) }
                return
            }
            if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = proxy as BluetoothA2dp
                a2dpReady = true
                sSharedA2dp = proxy
                scheduleImmediatePoll()
            } else if (profile == BluetoothProfile.HEADSET) {
                headsetProxy = proxy as BluetoothHeadset
                headsetReady = true
                sSharedHeadset = proxy
                scheduleImmediatePoll()
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (stopping) return
            if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = null
                a2dpReady = false
                sSharedA2dp = null
            } else if (profile == BluetoothProfile.HEADSET) {
                headsetProxy = null
                headsetReady = false
                sSharedHeadset = null
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        RUNNING = true
        Log.i(TAG, "service created (multi-path detect)")
        AppLog.init(this)
        AppLog.i(TAG, "HeadsetDetectService created (multi-path detect)")
        AncBridge.bind(this) // alpha1.20: 绑定广播 Context（模式状态同步通道）
        DeviceMatcher.loadPersisted(this) // alpha2.52: 恢复指纹探测的学习/拒绝名单
        // A non-waking fallback covers process death only until intentional idle shutdown.
        try { KeepAlive.ensure(this) } catch (_: Throwable) { }

        receiver = HeadsetReceiver()
        val f = IntentFilter()
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        f.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        f.addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
        // Custom hook events enter through the UID-checked provider, never this exported receiver.
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(receiver, f)
            }
            registered = true
            Log.i(TAG, "receiver registered")
        } catch (e: Exception) {
            Log.e(TAG, "register failed: $e")
        }

        if (hasBtPermission()) {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null) {
                try {
                    adapter.getProfileProxy(this, profileListener, BluetoothProfile.A2DP)
                    adapter.getProfileProxy(this, profileListener, BluetoothProfile.HEADSET)
                } catch (e: Exception) {
                    Log.e(TAG, "proxy failed: $e")
                }
            }
        }

    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand")
        lastStartId = startId
        val manual = intent?.action == ACTION_MANUAL_CONTROL
        if (manual && KeepAlive.enabled(this)) KeepAlive.wake(this)
        val monitoring = KeepAlive.shouldRecover(this)
        if (!monitoring && !manual) {
            AliveReceiver.cancel(this)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        stopping = false
        GaiaBleClient.getInstance().setMonitorCallback(gaiaCallback)
        // Legacy exported BT_EVENT input cannot indefinitely extend the deadline by itself.
        if (intent?.action != BootReceiver.ACTION_BT_EVENT) {
            idleTimeout = HeadsetIdleTimeout(SystemClock.elapsedRealtime())
            updateIdle(false)
        }
        if (intent?.action == ACTION_CONNECTION) pollConnected()
        // v3.17: 处理蓝牙 hook 组件发来的 BT_EVENT（连接/断开事件）
        if (intent != null && BootReceiver.ACTION_BT_EVENT == intent.action) {
            val evt = intent.getStringExtra("evt")
            Log.i(TAG, "BT_EVENT: $evt")
            AppLog.i(TAG, "BT_EVENT: " + evt)
            if (evt == "connected" || evt == "disconnected") {
                // 立即触发一次轮询（连接/断开事件已经由 hook 处理弹窗，轮询增量同步）
                pollConnected()
            }
        }
        if (stopping) return START_NOT_STICKY
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, POLL_MS)
        if (monitoring) {
            AliveReceiver.scheduleNext(this)
        } else {
            AliveReceiver.cancel(this)
        }
        return if (monitoring) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        stopping = true
        RUNNING = false
        if (!KeepAlive.enabled(this)) {
            AliveReceiver.cancel(this)
        }
        handler.removeCallbacksAndMessages(null)
        GaiaBleClient.instance?.releaseCallback(gaiaCallback)
        if (registered) {
            try { unregisterReceiver(receiver) } catch (_: Exception) { }
            registered = false
        }
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null) {
                val ap = a2dpProxy
                if (a2dpReady && ap != null) adapter.closeProfileProxy(BluetoothProfile.A2DP, ap)
                val hp = headsetProxy
                if (headsetReady && hp != null) adapter.closeProfileProxy(BluetoothProfile.HEADSET, hp)
            }
        } catch (_: Exception) { }
        if (sSharedA2dp === a2dpProxy) sSharedA2dp = null
        if (sSharedHeadset === headsetProxy) sSharedHeadset = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun hasBtPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private var lastGaiaFetchMs = 0L

    private val gaiaCallback = object : GaiaBleClient.Callback {
        override fun onConnected(address: String) {
            Log.i(TAG, "GAIA connected: $address")
            AppLog.i(TAG, "GAIA connected: " + address + " protocol=" + GaiaBleClient.getInstance().activeProtocol())
            // 连接后读一次支持列表（只读，官方同款），结果由 DeviceFeatures 缓存。
            // 延后 1.5s：onConnected 时写特征可能还没就绪，立即写会静默失败（实测无回包）。
            handler.postDelayed({
                if (!stopping) runCatching { GaiaBleClient.getInstance().requestSupportedFeatures() }
            }, 1500L)
            lastGaiaFetchMs = 0
            // alpha1.4: 延迟等 notification descriptor 写完后请求电量/降噪模式
            handler.postDelayed({
                GaiaBleClient.getInstance().fetchBatteryLevels()
                AncBridge.fetchAncMode()
                // 第 4/5 项：GAIA 就绪后才发通知（未就绪没有可信数据，不发假通知）
                DeviceNotif.refreshBattery(this@HeadsetDetectService)
                DeviceNotif.refreshAnc(this@HeadsetDetectService)
            }, 800)
        }

        override fun onDisconnected(address: String) {
            Log.i(TAG, "GAIA disconnected: $address")
            AppLog.w(TAG, "GAIA disconnected: " + address)
            DeviceNotif.cancelAll(this@HeadsetDetectService) // 第 4/5 项：断开撤下通知
        }

        override fun onBatteryLevel(batteryId: Int, level: Int) {
            val addr = GaiaBleClient.getInstance().deviceAddress ?: return
            BatteryStore.setGaiaLevel(addr, batteryId, level)
            DeviceNotif.refreshBattery(this@HeadsetDetectService) // 第 4 项：电量通知
            // alpha2.38: battery refresh handled via ACTION_BATTERY_UPDATE broadcast
            // alpha1.12: 左右耳电量就绪 → 弹连接窗（延迟弹窗）
            PopupGate.flushPendingIfReady()
            // alpha1.4: 通知主界面刷新电量显示
            try {
                val bi = Intent("com.fxxkmoondrop.secret.STATE_UPDATED")
                bi.setPackage("com.fxxkmoondrop.secret")
                sendBroadcast(bi)
            } catch (_: Exception) { }
        }

        override fun onAncMode(mode: Int) {
            AncBridge.notifyAncMode(mode)
            DeviceNotif.refreshAnc(this@HeadsetDetectService) // 第 5 项：ANC 通知高亮
            // alpha1.4: 通知主界面刷新降噪高亮
            try {
                val bi = Intent("com.fxxkmoondrop.secret.STATE_UPDATED")
                bi.setPackage("com.fxxkmoondrop.secret")
                sendBroadcast(bi)
            } catch (_: Exception) { }
        }

        override fun onError(message: String) {
            Log.w(TAG, "GAIA error: $message")
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (stopping) return
            pollConnected()
            if (stopping) return
            // alpha1.0: GAIA 已连接时每 30 秒刷新一次电量
            val gaia = GaiaBleClient.getInstance()
            if (gaia.isConnected()) {
                val now = SystemClock.elapsedRealtime()
                if (lastGaiaFetchMs == 0L || now - lastGaiaFetchMs > 30000L) {
                    lastGaiaFetchMs = now
                    gaia.fetchBatteryLevels()
                }
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    private fun pollConnected() {
        try {
            if (!hasBtPermission()) {
                updateIdle(false)
                return
            }
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) {
                updateIdle(false)
                return
            }

            val gattDevices = ArrayList<BluetoothDevice>()
            val audioDevices = ArrayList<BluetoothDevice>()
            // alpha2.52: 只有真正在放音的 A2DP/HFP 设备参与协议指纹探测，
            // 范围天然收敛为当前活跃音频设备，不会扩散到车机/手环/其他耳机。
            val audioAddrs = HashSet<String>()
            val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            if (bm != null) {
                try { gattDevices.addAll(bm.getConnectedDevices(BluetoothProfile.GATT)) } catch (_: Exception) { }
            }
            val ap = a2dpProxy
            if (a2dpReady && ap != null) {
                try {
                    val l = ap.connectedDevices
                    audioDevices.addAll(l)
                    for (d in l) audioAddrs.add(d.address)
                } catch (_: Exception) { }
            }
            val hp = headsetProxy
            if (headsetReady && hp != null) {
                try {
                    val l = hp.connectedDevices
                    audioDevices.addAll(l)
                    for (d in l) audioAddrs.add(d.address)
                } catch (_: Exception) { }
            }

            // 3.2.1: 顺序确定化 —— 原本是 HashSet，同时连多副时「谁先被处理」不可预期，
            // 进而决定 GAIA 连到哪一副。改用有序集合 + 排序遍历，行为可复现。
            val audioKeys = LinkedHashSet<String>()
            for (d in audioDevices) {
                val n = d.name ?: continue
                if (DeviceMatcher.isMoondrop(n)) {
                    audioKeys.add(d.address + "|" + n)
                } else if (audioAddrs.contains(d.address) && DeviceMatcher.allowProbe(n)) {
                    // alpha2.52: 型号名未收录（如「Robin's Earphones」）但确实是当前已连接
                    // 的音频设备 -> 放行协议指纹探测，由服务发现裁定：
                    // 命中 GAIA/9ECA 则 learn 记住并持久化。
                    //
                    // 3.3.2 修复「影响其他品牌耳机头部追踪通讯」：
                    //
                    // 原来这里**不设次数上限**。而探测失败时并不会拉黑
                    // （GaiaBleClient: "RFCOMM failed without refutation -> keep probing"），
                    // 本方法每 5 秒轮询一次 -> 对同一台设备**无限重试**。
                    // issue #12 日志就是这个形态（5~13 秒一轮，持续数分钟）。
                    //
                    // 很多 TWS 的头部追踪跑在同一条 BLE 链路上，且只接受一个 central
                    // 连接；我们反复发起的 GATT / RFCOMM 尝试会把那条链路拽断 ——
                    // 用户感知就是「装上本模块后，别的耳机头部追踪会失效」。
                    //
                    // 现在用 ProbeBudget 给每个设备名一个每会话的尝试预算，
                    // 用满即停。不拉黑（避免误伤真正的水月雨新机型），
                    // 用户点「刷新状态」时预算重置、可再来一轮。
                    if (!ProbeBudget.allow(n)) {
                        AppLog.i(TAG, "probe budget exhausted, skip: " + n
                                + " (uses=" + ProbeBudget.used(n) + ")")
                        continue
                    }
                    ProbeBudget.note(n)
                    AppLog.i(TAG, "probe unnamed model: " + n + " " + d.address
                            + " (attempt " + ProbeBudget.used(n)
                            + "/" + ProbeBudget.MAX_ATTEMPTS + ")")
                    audioKeys.add(d.address + "|" + n)
                }
            }
            val gattKeys = LinkedHashSet<String>()
            for (d in gattDevices) {
                val n = d.name ?: continue
                if (DeviceMatcher.isMoondrop(n)) {
                    gattKeys.add(d.address + "|" + n)
                }
            }
            val now = filterStaleGattKeys(
                audioKeys = audioKeys,
                gattKeys = gattKeys,
                proxiesReady = a2dpReady || headsetReady,
                prevAudioKeys = lastAudioSeen
            )

            // v3.16/v3.17: 检测到 Moondrop 连接时，静默拉起 GAIA 通讯服务
            var hasMoondrop = false
            // 「耳机死机」根因 C 配套：一次轮询只允许发起一次 GAIA 连接。
            // 同一副耳机可能以两个不同地址（BR/EDR 与 LE、或 A2DP/HFP 两条 profile）
            // 各占一个 key，此前会在一轮里先后发起两次 connect —— 第二次必然先
            // disconnect 掉第一次刚建好的链路（实测 37ms 内两次 connectGatt）。
            // 3.4.2: 这个标记原本是**局部变量**，每 5 秒轮询都重置一次，
            // 于是「连接中/刚发起」的防护形同虚设 —— 实测每 5 秒 disconnect + connect 一次，
            // 连续 80+ 轮，耳机侧 BLE 链路被反复拆建，是死机/自动关机的直接诱因。
            // 现在改成字段，并配失败退避：同一地址连续失败 2 次就静默 60 秒。
            for (key in now.sorted()) {
                val idx = key.indexOf('|')
                val addr = key.substring(0, idx)
                val nm = key.substring(idx + 1)
                hasMoondrop = true
                if (shouldTriggerPollPopup(key, audioKeys, lastAudioSeen)) {
                    PopupGate.tryShowConnectedDeferred(this, addr, nm)
                }
                // 退避期内不再发起 GAIA 连接（失败重试风暴会让耳机固件崩溃）。
                // 但如果这次检测到的是**另一副**耳机，立刻解除退避 —— 否则旧地址的
                // 失败会把新设备的自动连接一起挡住。
                if (SystemClock.elapsedRealtime() < gaiaBackoffUntil) {
                    val failedOn = gaiaFailAddr
                    val target = try {
                        GaiaBleClient.resolveLeAddress(adapter, adapter.getRemoteDevice(addr)) ?: addr
                    } catch (_: Exception) { addr }
                    if (failedOn != null && !failedOn.equals(target, ignoreCase = true)) {
                        gaiaBackoffUntil = 0L
                        AppLog.i(TAG, "new target detected, lift GAIA backoff")
                    } else {
                        continue
                    }
                }
                // alpha2.18: 同族设备（前缀12位相同）GAIA 已连时不重复发起（双地址自我反馈防护）
                val gaia = GaiaBleClient.getInstance()
                if (gaia.isConnected()) {
                    val cur = gaia.deviceAddress
                    if (cur != null && cur.length >= 12 && addr.length >= 12 &&
                            cur.substring(0, 12).equals(addr.substring(0, 12), ignoreCase = true)) {
                        AppLog.i(TAG, "gaia already connected to " + cur + ", skip reconnect (" + addr + ")")
                        continue
                    }
                }
                // alpha1.0: 直连 GAIA BLE 读左右耳电量 / ANC（不再依赖官方 App）
                // alpha1.4: 优先解析 LE 地址（GAIA over BLE），避免连 BR/EDR 地址失败
                var gaiaAddr: String? = null
                try { gaiaAddr = GaiaBleClient.resolveLeAddress(adapter, adapter.getRemoteDevice(addr)) } catch (_: Exception) { }
                if (gaiaAddr == null) gaiaAddr = addr
                AppLog.i(TAG, "detect: headset " + nm + " " + addr + " -> gaia conn " + gaiaAddr)
                // alpha1.4: 已连接/等待连接中不重复发起（地址比较在 LE 缓存下会误判）
                if (gaiaConnectInitiated) continue
                if (!gaia.isConnected() && gaia.deviceAddress == null) {
                    // 与下面同一处防护：已有在途连接尝试时不要重复发起
                    if (gaia.isConnecting()) continue
                    gaia.connect(this, gaiaAddr)
                    gaiaConnectInitiated = true
                    gaiaAttemptAddr = gaiaAddr
                    gaiaAttemptAt = SystemClock.elapsedRealtime()
                } else if (!gaia.isConnected()) {
                    // 3.2.1: 链路空闲但仍残留上一次的 deviceAddress —— 此前这里连的是那个
                    // **旧地址**，于是「先连 A 再换 B」时永远在重连 A，B 一辈子连不上。
                    // 现在连本次检测到的目标 gaiaAddr；若与残留地址不同，先清掉残留再连。
                    val stale = gaia.deviceAddress
                    if (stale != null && !stale.equals(gaiaAddr, ignoreCase = true)) {
                        // 目标换了设备：清掉旧地址再连新的（3.2.1 修复的「永远重连旧地址」）
                        AppLog.i(TAG, "gaia idle but stale addr " + stale + ", drop it and re-connect next poll")
                        gaia.disconnect()
                        // 断链是异步的：紧跟着 connect() 会在旧 gatt 还没 close 时注册新 client，
                        // 实测会留下僵死连接、下一轮又判失败 —— 交给下一次轮询再连更稳。
                        gaiaConnectInitiated = false
                        gaiaAttemptAddr = null
                        continue
                    } else if (gaia.isConnecting()) {
                        // 「耳机死机」根因 C：链路正在建立时此前也会再走一次 disconnect + connect。
                        // 一次 pollConnected 里同名设备可能出现多个条目（A2DP + HFP 两条 profile），
                        // 「已连接但等待中」也会在下一个 5 秒轮询里再次发起 —— 实测 1 秒内 5 个
                        // GATT client 注册即注销，耳机端 BLE 链路剧烈抖动，是固件崩溃的直接诱因。
                        // 注意：仅在「确实有活跃 gatt」时跳过；gatt 已关闭的真空闲态仍照常重连，
                        // 否则耳机断开后将永远连不回来。
                        AppLog.i(TAG, "gaia idle but connecting, skip redundant reconnect")
                        continue
                    }
                    gaia.connect(this, gaiaAddr)
                    gaiaConnectInitiated = true
                    gaiaAttemptAddr = gaiaAddr
                    gaiaAttemptAt = SystemClock.elapsedRealtime()
                }
            }

            // ── 连接结果结算：成功清零，失败累计并退避 ──
            run {
                val gaiaNow = GaiaBleClient.getInstance()
                val t = SystemClock.elapsedRealtime()
                if (gaiaNow.isConnected()) {
                    gaiaConnectInitiated = false
                    gaiaBackoffUntil = 0L
                } else if (gaiaConnectInitiated && t - gaiaAttemptAt > 20000L) {
                    // 硬超时：20 秒还没连上（含卡在 isConnecting 的僵死 gatt）——
                    // 必须复位标记并主动断开，否则 gaiaConnectInitiated 永远为 true，
                    // 之后再来耳机也不会再发起连接。
                    gaiaConnectInitiated = false
                    runCatching { gaiaNow.disconnect() }
                    gaiaFailAddr = gaiaAttemptAddr
                    gaiaBackoffUntil = t + 30000L
                    AppLog.w(TAG, "GAIA connect hard timeout, reset and back off 30s")
                }
                // 失败结算只保留上面的 20 秒硬超时这一条：
                // 「连败 2 次再退避」与它是同一件事的第二份实现，删掉以免两套阈值互相干扰。
            }

            // v3.17: 断开时 force-stop Moondrop App
            for (key in lastSeen) {
                if (!now.contains(key)) {
                    val idx = key.indexOf('|')
                    val addr = key.substring(0, idx)
                    val nm = key.substring(idx + 1)
                    PopupGate.tryShowDisconnected(this, addr, nm)
                    AppLog.w(TAG, "headset disconnected: " + nm + " " + addr)
                    // 3.2.1: 只有断开的就是我们正连的那一副时才断 GAIA ——
                    // 原本这里无条件 disconnect()，A 断开会把还连着的 B 一起掐掉。
                    val gaiaNow = GaiaBleClient.getInstance()
                    val cur = gaiaNow.deviceAddress
                    // 判据：当前连接地址本身、通过 resolveLeAddress 解析后的 LE 别名、
                    // 或前 12 位同族地址仍在 now 中，说明这副耳机仍在线，不得因某条 profile/别名退出而误断 GAIA。
                    val curStillThere = cur != null && isCurrentLinkStillPresent(cur, now) { a ->
                        try { GaiaBleClient.resolveLeAddress(adapter, adapter.getRemoteDevice(a)) } catch (_: Exception) { null }
                    }
                    val isOurLink = gaiaNow.isConnected() && cur != null && !curStillThere
                    if (isOurLink) {
                        gaiaNow.disconnect()
                        AppLog.i(TAG, "gaia disconnected (its device left): " + addr)
                        BatteryStore.clearGaia(addr)
                        if (cur != null && !cur.equals(addr, ignoreCase = true)) {
                            BatteryStore.clearGaia(cur)
                        }
                    } else {
                        AppLog.i(TAG, "skip gaia disconnect (link is " + cur + ", left is " + addr + ")")
                        if (!gaiaNow.isConnected() || cur == null || !curStillThere || !addr.equals(cur, ignoreCase = true)) {
                            BatteryStore.clearGaia(addr)
                        }
                    }
                }
            }

            updateIdle(hasMoondrop)
            if (hasMoondrop) {
                // alpha1.14fix1: 真实耳机在位 → 退出 GAIA 模拟态（防模拟连接遗留导致降噪/电量假更新）
                GaiaBleClient.setSimConnected(false)
            }
            lastSeen = now
            lastAudioSeen = HashSet(audioKeys)
        } catch (e: Exception) {
            Log.e(TAG, "poll failed: $e")
        }
    }
}
