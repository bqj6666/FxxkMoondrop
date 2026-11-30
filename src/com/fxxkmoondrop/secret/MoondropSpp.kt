package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Moondrop 私有协议（经典蓝牙 SPP）。
 *
 * 帧格式（实测，官方 App 抓包）：
 *   FF 04 <len:u16be> | 00 1D <cmd> <sub…>
 * 其中 len = payload.size - 4。
 *
 * 已确证命令：
 *   00 1D 0A 02           查询当前预设
 *   00 1D 0A 03 00/01/02  切换预设（流行/标准/监听）
 *   00 1D 0A 06 + 39B     写入 EQ 曲线（39 字节参数原样）
 */
object MoondropSpp {

    private const val TAG = "MoondropSpp"
    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val GAIA_LEGACY: UUID = UUID.fromString("00001107-D102-11E1-9B23-00025B00A5A5")

    /** Official PreSetType.USER = 63 (0x3F) for custom EQ slot. */
    const val CUSTOM_PRESET_ID = 0x3F
    private const val FLAG_CHECKSUM = 0x01
    private const val FLAG_LENGTH_EXTENSION = 0x02
    private const val MAX_BANDS_PER_WRITE = 7

    private var socket: BluetoothSocket? = null
    private var ins: InputStream? = null
    private var outs: OutputStream? = null

    fun isConnected(): Boolean = try { socket?.isConnected == true } catch (_: Throwable) { false }

    /**
     * 建 SPP 链路。
     *
     * 实测个别水月雨设备只接受其中一种建链方式（安全 RFCOMM 会被拒、通道 1 才行），
     * 所以按「安全 -> 不安全 -> 反射通道 1」依次试，日志里写明哪条成功，别只报一句失败。
     */
    fun connect(address: String): Boolean {
        disconnect()
        val adapter = try { BluetoothAdapter.getDefaultAdapter() } catch (_: Throwable) { null } ?: return false
        val dev = try { adapter.getRemoteDevice(address) } catch (_: Throwable) { return false }
        // 只试两种正规建链方式：反复用反射强行通道 1 会把耳机当异常连接处理，得不偿失
        val attempts = listOf<Pair<String, () -> BluetoothSocket>>(
                "secure-spp" to { dev.createRfcommSocketToServiceRecord(SPP) },
                "insecure-spp" to { dev.createInsecureRfcommSocketToServiceRecord(SPP) },
                "secure-gaia-legacy" to { dev.createRfcommSocketToServiceRecord(GAIA_LEGACY) },
                "insecure-gaia-legacy" to { dev.createInsecureRfcommSocketToServiceRecord(GAIA_LEGACY) }
        )
        for ((name, make) in attempts) {
            try {
                val s = make()
                s.connect()
                socket = s
                ins = s.inputStream
                outs = s.outputStream
                Log.i(TAG, "spp connected ($name) -> $address")
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "spp connect fail ($name): $t")
            }
        }
        disconnect()
        return false
    }

    fun disconnect() {
        try { ins?.close() } catch (_: Throwable) { }
        try { outs?.close() } catch (_: Throwable) { }
        try { socket?.close() } catch (_: Throwable) { }
        socket = null; ins = null; outs = null
    }

    /**
     * GAIA v4 RFCOMM framing (TransportProtocol.Rfcomm):
     *   FF | 04 | flags | len(1B, or 2B BE when flags & 0x02) | payload(00 1D cmdValue data...)
     * where len = payload.size - 4.
     */
    internal fun frame(payload: ByteArray): ByteArray {
        val n = (payload.size - 4).coerceAtLeast(0)
        val ext = n > 255
        val head = if (ext) {
            byteArrayOf(0xFF.toByte(), 0x04, FLAG_LENGTH_EXTENSION.toByte(),
                    ((n shr 8) and 0xFF).toByte(), (n and 0xFF).toByte())
        } else {
            byteArrayOf(0xFF.toByte(), 0x04, 0x00, (n and 0xFF).toByte())
        }
        return head + payload
    }

    /**
     * 收包缓冲。设备会在同一次 read 里塞进多帧（实测：
     * `ff040001001d0b0301` 后面直接跟着 `ff040001001d0a8101`），
     * 也会把一帧拆成两次到（实测读到 37/39 字节的半包），
     * 所以必须自己按 GAIA v4 RFCOMM 帧头（flags + len + 可选校验和）分帧。
     */
    private val rx = java.io.ByteArrayOutputStream()

    private fun hex(b: ByteArray): String = b.joinToString("") { String.format("%02x", it) }

    /** 从缓冲切出一整帧；不足一帧返回 null（继续等） */
    internal fun nextFrameFrom(buf: java.io.ByteArrayOutputStream): ByteArray? {
        val b = buf.toByteArray()
        var i = 0
        while (i + 4 <= b.size) {
            if ((b[i].toInt() and 0xFF) == 0xFF &&
                    ((b[i + 1].toInt() and 0xFF) == 0x04 || (b[i + 1].toInt() and 0xFF) == 0x03)) {
                val version = b[i + 1].toInt() and 0xFF
                val flags = b[i + 2].toInt() and 0xFF
                val hasLenExt = version >= 4 && (flags and FLAG_LENGTH_EXTENSION) != 0
                val hasChecksum = (flags and FLAG_CHECKSUM) != 0
                val headerLen = if (hasLenExt) 5 else 4
                if (b.size - i < headerLen) return null
                val len = if (hasLenExt) {
                    ((b[i + 3].toInt() and 0xFF) shl 8) or (b[i + 4].toInt() and 0xFF)
                } else {
                    b[i + 3].toInt() and 0xFF
                }
                val total = headerLen + 4 + len + (if (hasChecksum) 1 else 0)
                if (b.size - i >= total) {
                    val f = b.copyOfRange(i, i + total)
                    buf.reset(); buf.write(b, i + total, b.size - (i + total))
                    return f
                }
                return null                    // 头齐了但数据没齐，等下一块
            }
            i++
        }
        if (b.size > 1024) buf.reset()         // 全是垃圾就丢掉，防止无限增长
        return null
    }

    private fun nextFrame(): ByteArray? = nextFrameFrom(rx)

    /** 判断收到的一整帧是否为目标请求的指定响应类型（严格匹配 feature + type + command）。 */
    private fun matchesReplyType(frame: ByteArray, requestPayload: ByteArray, expectedType: Int): Boolean {
        if (requestPayload.size < 4 || frame.size < 8) return false
        val version = frame[1].toInt() and 0xFF
        val flags = frame[2].toInt() and 0xFF
        val headerLen = if (version >= 4 && (flags and FLAG_LENGTH_EXTENSION) != 0) 5 else 4
        if (frame.size < headerLen + 4) return false
        val vendor = ((frame[headerLen].toInt() and 0xFF) shl 8) or (frame[headerLen + 1].toInt() and 0xFF)
        if (vendor != GaiaConstants.GAIA_VENDOR) return false
        val reqCmdVal = ((requestPayload[2].toInt() and 0xFF) shl 8) or (requestPayload[3].toInt() and 0xFF)
        val reqFeature = (reqCmdVal shr 9) and 0x7F
        val reqCmd = reqCmdVal and 0x7F
        val respCmdVal = ((frame[headerLen + 2].toInt() and 0xFF) shl 8) or (frame[headerLen + 3].toInt() and 0xFF)
        val respFeature = (respCmdVal shr 9) and 0x7F
        val respType = (respCmdVal shr 7) and 0x03
        val respCmd = respCmdVal and 0x7F
        return respFeature == reqFeature && respType == expectedType && respCmd == reqCmd
    }

    /** 判断收到的一整帧是否为目标请求的 RESPONSE（严格匹配 feature + TYPE_RESPONSE + command）。 */
    internal fun matchesResponse(frame: ByteArray, requestPayload: ByteArray): Boolean =
        matchesReplyType(frame, requestPayload, GaiaConstants.TYPE_RESPONSE)

    /** 判断收到的一整帧是否为目标请求的 GAIA ERROR（匹配 feature + TYPE_ERROR + command）。 */
    internal fun matchesError(frame: ByteArray, requestPayload: ByteArray): Boolean =
        matchesReplyType(frame, requestPayload, GaiaConstants.TYPE_ERROR)

    /**
     * 发一条命令并等一整帧 RESPONSE 回包（超时或收到对应命令的 GAIA ERROR 返回 null）。
     *
     * 过滤掉设备主动推的 NOTIFICATION（type=1）以及其他命令的回包，
     * 收到对应命令的 ERROR（type=3）立即返回 null 而非等待超时。
     */
    fun request(payload: ByteArray, timeoutMs: Int = 1500): ByteArray? {
        val o = outs ?: return null
        val i = ins ?: return null
        return try {
            synchronized(this) {
                val tx = frame(payload)
                rx.reset()
                Log.i(TAG, "tx " + hex(tx))
                o.write(tx); o.flush()
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(512)
                while (System.currentTimeMillis() < deadline) {
                    while (true) {
                        val f = nextFrame() ?: break
                        if (matchesResponse(f, payload)) {
                            Log.i(TAG, "rx " + hex(f))
                            return f
                        }
                        if (matchesError(f, payload)) {
                            Log.w(TAG, "rx error " + hex(f))
                            return null
                        }
                        Log.i(TAG, "event(ignored) " + hex(f))
                    }
                    if (i.available() > 0) {
                        val n = i.read(buf)
                        if (n > 0) rx.write(buf, 0, n)
                    } else {
                        Thread.sleep(20)
                    }
                }
                Log.w(TAG, "timeout, rx partial=" + hex(rx.toByteArray()))
                null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "request fail: $t")
            null
        }
    }

    /** 读当前预设：00 1D 0A 02 */
    fun readPreset(): ByteArray? = request(byteArrayOf(0x00, 0x1D, 0x0A, 0x02))

    /** 根据设备上报的预设列表计算自定义档位候选，避免覆盖已知真实预设。 */
    internal fun customPresetCandidates(knownPresetIds: IntArray?): IntArray {
        if (knownPresetIds != null && knownPresetIds.isNotEmpty()) {
            if (knownPresetIds.contains(CUSTOM_PRESET_ID)) return intArrayOf(CUSTOM_PRESET_ID)
            val list = ArrayList<Int>(3)
            list.add(CUSTOM_PRESET_ID)
            if (!knownPresetIds.contains(0x03)) list.add(0x03)
            if (!knownPresetIds.contains(0xFF)) list.add(0xFF)
            return list.toIntArray()
        }
        return intArrayOf(CUSTOM_PRESET_ID, 0x03, 0xFF)
    }

    /**
     * 切到「自定义曲线」档位。
     *
     * 官方 PreSetType.USER 为 0x3F (63)。当设备预设列表已声明 0x3F 时仅尝试 0x3F；
     * 仅在未声明 0x3F 且不与已有预设冲突时才尝试旧固件回退槽位（0x03 / 0xFF）。
     */
    fun selectCustomPreset(knownPresetIds: IntArray? = null): Int {
        val ids = knownPresetIds ?: readPresetIds()
        for (candidate in customPresetCandidates(ids)) {
            request(byteArrayOf(0x00, 0x1D, 0x0A, 0x03, candidate.toByte())) ?: continue
            val now = readCurrentPreset()
            AppLog.i(TAG, "custom preset probe: sent " + candidate + ", readback " + now)
            if (now == candidate) return candidate
        }
        return -1
    }

    /** 切预设：0=流行 1=标准 2=监听 63(0x3F)=自定义 */
    fun setPreset(index: Int): ByteArray? =
        request(byteArrayOf(0x00, 0x1D, 0x0A, 0x03, index.toByte()))

    /**
     * 读当前 EQ 曲线（0A 05）。
     * 回包：FF 04 <flags> <len> 00 1D 0B 05 <data...> [checksum]
     */
    fun readCurve(): ByteArray? {
        val r = request(byteArrayOf(0x00, 0x1D, 0x0A, 0x05)) ?: return null
        val d = extractData(r) ?: return null
        lastCurveLen = d.size
        return d
    }

    /**
     * 从 GAIA v3/v4 RFCOMM 帧提取业务数据（兼容 flags 扩展长度与尾随校验和字节）。
     */
    internal fun extractData(raw: ByteArray): ByteArray? {
        if (raw.size < 8) return null
        if ((raw[0].toInt() and 0xFF) == 0xFF) {
            val version = raw[1].toInt() and 0xFF
            val flags = raw[2].toInt() and 0xFF
            val hasLenExt = version >= 4 && (flags and FLAG_LENGTH_EXTENSION) != 0
            val hasChecksum = (flags and FLAG_CHECKSUM) != 0
            val headerLen = if (hasLenExt) 5 else 4
            if (raw.size < headerLen + 4) return null
            val lenField = if (hasLenExt) {
                ((raw[3].toInt() and 0xFF) shl 8) or (raw[4].toInt() and 0xFF)
            } else {
                raw[3].toInt() and 0xFF
            }
            val start = headerLen + 4
            val endLimit = raw.size - (if (hasChecksum) 1 else 0)
            if (start > endLimit) return null
            val n = lenField.coerceAtMost(endLimit - start)
            return if (n > 0) raw.copyOfRange(start, start + n) else ByteArray(0)
        }
        var i = 0
        while (i + 4 <= raw.size && !(raw[i] == 0.toByte() && raw[i + 1] == 0x1D.toByte())) i++
        if (i + 4 > raw.size) return null
        val start = i + 4
        return if (start < raw.size) raw.copyOfRange(start, raw.size) else ByteArray(0)
    }

    /** 解析预设列表载荷：[count, id0, id1, ...]，保留官方自定义档位 0x3F (63)。 */
    internal fun parsePresetIds(d: ByteArray): IntArray? {
        if (d.size < 2) return null
        val count = d[0].toInt() and 0xFF
        if (count == 0) return null
        val avail = minOf(count, d.size - 1)
        val ids = IntArray(avail) { d[1 + it].toInt() and 0xFF }
        return if (ids.isEmpty()) null else ids
    }

    /** 预设列表（0A 01）：`[count, id0, id1, ..., 0x3F]` */
    fun readPresetIds(): IntArray? {
        val r = request(byteArrayOf(0x00, 0x1D, 0x0A, 0x01)) ?: return null
        val d = extractData(r) ?: return null
        return parsePresetIds(d)
    }

    /** 当前预设下标（0A 02），读不到返回 -1 */
    fun readCurrentPreset(): Int {
        val r = request(byteArrayOf(0x00, 0x1D, 0x0A, 0x02)) ?: return -1
        val d = extractData(r) ?: return -1
        return if (d.isEmpty()) -1 else d[0].toInt() and 0xFF
    }

    /** 将超过 7 段的 EQ 载荷按官方 V3MusicProcessingPlugin.sendBluetrumSetGainsChunk 拆分（每包 <= 7 段）。 */
    internal fun splitWriteChunks(params: ByteArray): List<ByteArray> {
        val bands = MoondropEq.bandsFor(params.size)
        if (bands == null || bands <= MAX_BANDS_PER_WRITE ||
                (params[0].toInt() and 0xFF) != 0 || (params[1].toInt() and 0xFF) != bands - 1) {
            return listOf(params)
        }
        val chunks = ArrayList<ByteArray>((bands + MAX_BANDS_PER_WRITE - 1) / MAX_BANDS_PER_WRITE)
        var start = 0
        while (start < bands) {
            val count = minOf(MAX_BANDS_PER_WRITE, bands - start)
            val end = start + count - 1
            val chunk = ByteArray(4 + count * 7)
            chunk[0] = start.toByte()
            chunk[1] = end.toByte()
            chunk[2] = params[2]
            chunk[3] = params[3]
            System.arraycopy(params, 4 + start * 7, chunk, 4, count * 7)
            chunks.add(chunk)
            start += count
        }
        return chunks
    }

    /**
     * 写 EQ 曲线：<=7 段整包下发，>7 段按官方 Bluetrum 协议分块（每块 <=7 段）下发。
     *
     * 设备对 0A 06 不一定回 ACK，要确认效果用 [writeCurveVerified]。
     */
    fun writeCurve(params: ByteArray): Boolean {
        if (params.isEmpty()) return false
        val o = outs ?: return false
        if (params.size != lastCurveLen && lastCurveLen > 0) {
            Log.w(TAG, "curve size ${params.size} != device $lastCurveLen")
            return false
        }
        return try {
            for (chunk in splitWriteChunks(params)) {
                val tx = frame(byteArrayOf(0x00, 0x1D, 0x0A, 0x06) + chunk)
                o.write(tx); o.flush()
                Log.i(TAG, "tx " + hex(tx))
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "writeCurve fail: $t")
            false
        }
    }

    /** 最近一次读到的曲线长度（设备自己告诉我们它是多长，写回时必须一致） */
    @Volatile private var lastCurveLen = 0

    /**
     * 写曲线并回读校验。设备实测原样存储（官方写入字节 = 0A05 读回字节），
     * 且写完要等一会儿才回应答，所以回读带重试。
     */
    fun writeCurveVerified(params: ByteArray): Boolean {
        if (!writeCurve(params)) return false
        repeat(4) { k ->
            Thread.sleep(if (k == 0) 500L else 800L)
            val back = readCurve() ?: return@repeat
            if (back.size == params.size && back.contentEquals(params)) return true
            Log.w(TAG, "readback mismatch: " + hex(back))
        }
        return false
    }

    /** 任意 00 1D 命令（供上层做能力探测，不写死具体型号） */
    fun raw(cmd: Int, vararg data: Int): ByteArray? =
        request(byteArrayOf(0x00, 0x1D, cmd.toByte()) + data.map { it.toByte() }.toByteArray())
}
