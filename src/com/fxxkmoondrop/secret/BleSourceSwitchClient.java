package com.fxxkmoondrop.secret;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.os.Handler;
import android.util.Log;

import java.util.Arrays;
import java.util.function.BooleanSupplier;

/**
 * BleSourceSwitch（9ECA0000）事务客户端（对齐官方 App 2.25.0c），复用 GaiaBleClient 的同一 GATT 连接。
 * 参考官方 App：com.moondroplab.moondrop.moondrop_app.native.ble.source.BleSourceSwitchClient
 *  - 绑定 9ECA0001（命令写，WRITE_TYPE_NO_RESPONSE 优先）与 9ECA0003（响应+通知共用 notify 通道）
 *  - 单 pending 事务按 cmdId 匹配响应，超时 3000ms
 */
public class BleSourceSwitchClient {

    private static final String TAG = "BleSourceSwitch";

    public interface SrcCallback<T> {
        void onSuccess(T value);
        void onError(String message);
    }

    /** 通知/状态监听（在 GATT 回调线程，注意切主线程） */
    public interface Listener {
        void onSrcNotification(BleSourceProtocol.SrcNotification n);
    }

    /** The queue calls start under the shared lock immediately before ATT submission; false skips retired work. */
    public interface GattOperations {
        boolean write(BluetoothGattCharacteristic ch, byte[] value, BooleanSupplier start);
    }

    private GattOperations operations;
    private Runnable timeout;

    public void setGattOperations(GattOperations operations) {
        synchronized (lock) { this.operations = operations; }
    }

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic cmdChar;
    private BluetoothGattCharacteristic notifyChar;
    // Share the transport's lock so retirement cannot race the actual ATT submission.
    private final Object lock;
    private final Handler handler;
    private final Listener listener;

    public static final long OP_TIMEOUT_MS = 3000;

    private static final class Pending {
        final int cmdId;
        final SrcCallback<BleSourceProtocol.SrcResponse> cb;
        boolean sent;
        Pending(int cmdId, SrcCallback<BleSourceProtocol.SrcResponse> cb) {
            this.cmdId = cmdId; this.cb = cb;
        }
    }

    private Pending pending;

    public BleSourceSwitchClient(Handler handler, Listener listener) {
        this(handler, listener, new Object());
    }

    public BleSourceSwitchClient(Handler handler, Listener listener, Object lock) {
        this.handler = handler;
        this.listener = listener;
        this.lock = lock;
    }

    /** 服务发现完成后绑定 9ECA0001（命令）与 9ECA0003（响应+通知）。 */
    public void bind(BluetoothGatt gatt,
                     BluetoothGattCharacteristic cmdChar,
                     BluetoothGattCharacteristic notifyChar) {
        synchronized (lock) {
            cancelTimeout();
            this.gatt = gatt;
            this.cmdChar = cmdChar;
            this.notifyChar = notifyChar;
            this.pending = null;
        }
    }

    public void clear() {
        synchronized (lock) {
            Pending oldPending = pending;
            pending = null;
            gatt = null;
            cmdChar = notifyChar = null;
            operations = null;
            cancelTimeout();
            if (oldPending != null) fail(oldPending.cb, "9ECA 连接已关闭");
        }
    }

    public boolean isPresent() {
        synchronized (lock) { return gatt != null && cmdChar != null && notifyChar != null; }
    }

    // ---------- 通用执行 ----------
    public void execute(int cmdId, byte[] payload, SrcCallback<BleSourceProtocol.SrcResponse> cb) {
        synchronized (lock) {
            if (gatt == null || cmdChar == null) {
                fail(cb, "9ECA 服务未连接");
                return;
            }
            if (pending != null) {
                fail(cb, "另一条 9ECA 操作进行中");
                return;
            }
            byte[] frame;
            try {
                frame = BleSourceProtocol.buildCommand(cmdId, payload);
            } catch (Exception e) {
                fail(cb, "帧构造失败: " + e.getMessage());
                return;
            }
            final Pending p = new Pending(cmdId, cb);
            pending = p;
            BooleanSupplier start = () -> {
                if (pending != p) return false;
                p.sent = true;
                startTimeout(() -> {
                    if (pending == p) {
                        pending = null;
                        fail(cb, "9ECA 命令超时");
                    }
                });
                return true;
            };
            try {
                boolean ok = operations != null && operations.write(cmdChar, frame, start);
                if (!ok) {
                    if (pending == p) {
                        pending = null;
                        cancelTimeout();
                        fail(cb, "9ECA 写入失败");
                    }
                    return;
                }
                Log.d(TAG, "SRC TX cmd=" + cmdId + " " + Arrays.toString(frame));
                AppLog.d(TAG, "9ECA TX cmd=" + cmdId + " hex=" + AppLog.hex(frame));
            } catch (Exception e) {
                if (pending == p) {
                    pending = null;
                    cancelTimeout();
                    fail(cb, "9ECA 写入异常: " + e);
                }
            }
        }
    }

    // ---------- GATT 事件入口（由 GaiaBleClient 转发，9ECA0003 同时承载响应与通知） ----------
    public void onCharacteristicChanged(BluetoothGattCharacteristic ch, byte[] value) {
        synchronized (lock) {
            if (!BleSourceProtocol.isFrame(value)) return;
            AppLog.d(TAG, "9ECA RX hex=" + AppLog.hex(value));
            int msgId = BleSourceProtocol.u8(value[2]);
            if (pending != null && pending.sent && msgId == pending.cmdId) {
                onResponse(value);
                return;
            }
            // Stale/unmatched responses to known command IDs are ignored rather than treated as notifications.
            if (BleSourceProtocol.isKnownCommand(msgId)) {
                Log.w(TAG, "Ignoring unmatched 9ECA response cmd=" + msgId);
                return;
            }
            BleSourceProtocol.SrcNotification n = BleSourceProtocol.parseNotification(value);
            if (n != null) {
                Log.d(TAG, "SRC NOTIF " + n.notifId + " st=" + n.statusCode + " " + Arrays.toString(n.payload));
                if (listener != null) listener.onSrcNotification(n);
            }
        }
    }

    private void onResponse(byte[] frame) {
        BleSourceProtocol.SrcResponse r = BleSourceProtocol.parseResponse(frame);
        if (r == null) {
            Log.w(TAG, "Ignoring malformed 9ECA response cmd=" + (pending != null ? pending.cmdId : -1));
            return;
        }
        if (pending == null || r.commandId != pending.cmdId) {
            Log.w(TAG, "Ignoring unmatched 9ECA response cmd=" + r.commandId);
            return;
        }
        SrcCallback<BleSourceProtocol.SrcResponse> cb = pending.cb;
        pending = null;
        cancelTimeout();
        Log.d(TAG, "SRC RX cmd=" + r.commandId + " st=" + r.statusCode + " kind=" + r.kind);
        cb.onSuccess(r);
    }

    // ---------- 超时 ----------
    private void cancelTimeout() {
        if (timeout != null) handler.removeCallbacks(timeout);
        timeout = null;
    }

    private void startTimeout(Runnable r) {
        cancelTimeout();
        timeout = new Runnable() {
            @Override public void run() {
                synchronized (lock) {
                    if (timeout != this) return;
                    timeout = null;
                    r.run();
                }
            }
        };
        handler.postDelayed(timeout, OP_TIMEOUT_MS);
    }

    private <T> void fail(SrcCallback<T> cb, String msg) {
        Log.w(TAG, "SRC error: " + msg);
        AppLog.e(TAG, "SRC error: " + msg);
        if (cb != null) cb.onError(msg);
    }

    // ---------- 语义化 API（对齐官方 BleSourceSwitchClient 2.25.0c） ----------
    public void getFirmwareVersion(SrcCallback<BleSourceProtocol.SrcFwVersion> cb) {
        execute(BleSourceProtocol.CMD_GET_FW_VERSION, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.fw != null) cb.onSuccess(r.fw);
                        else cb.onError("GET_FW_VERSION 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void getAudioSource(SrcCallback<BleSourceProtocol.SrcCurrentSource> cb) {
        execute(BleSourceProtocol.CMD_GET_AUDIO_SOURCE, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.currentSource != null) cb.onSuccess(r.currentSource);
                        else cb.onError("GET_AUDIO_SOURCE 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    /** 切换音源（1 字节 sourceId）；waitStable=true 时轮询至 currentSource == sourceId */
    public void setAudioSource(int sourceId, int timeoutSec, boolean waitStable,
                               SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        if (sourceId < 0 || sourceId > 255) { fail(cb, "sourceId 0..255"); return; }
        byte[] payload = new byte[]{(byte) sourceId};
        if (!waitStable) {
            execute(BleSourceProtocol.CMD_SET_AUDIO_SOURCE, payload, wrapStatus(cb));
            return;
        }
        final long deadline = System.currentTimeMillis() + Math.max(1, timeoutSec) * 1000L;
        execute(BleSourceProtocol.CMD_SET_AUDIO_SOURCE, payload,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.status == null) { cb.onError("SET_AUDIO_SOURCE 响应异常"); return; }
                        if (r.status.statusCode != BleSourceProtocol.ST_OK
                                && r.status.statusCode != BleSourceProtocol.ST_SAME_SOURCE) {
                            cb.onSuccess(r.status);
                            return;
                        }
                        pollStable(sourceId, deadline, cb);
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    private void pollStable(final int sourceId, final long deadline,
                            final SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        if (System.currentTimeMillis() >= deadline) {
            cb.onError("音源切换未稳定（超时）");
            return;
        }
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                getAudioSource(new SrcCallback<BleSourceProtocol.SrcCurrentSource>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcCurrentSource s) {
                        boolean done = s.statusCode == BleSourceProtocol.ST_OK && s.currentSource == sourceId;
                        boolean cont = s.statusCode == BleSourceProtocol.ST_OK
                                || s.statusCode == BleSourceProtocol.ST_SAME_SOURCE;
                        if (done || !cont) { cb.onSuccess(new BleSourceProtocol.SrcStatus(s.statusCode)); return; }
                        pollStable(sourceId, deadline, cb);
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
            }
        }, 200);
    }

    public void getCapability(SrcCallback<BleSourceProtocol.SrcCapability> cb) {
        execute(BleSourceProtocol.CMD_GET_CAPABILITY, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.capability != null) cb.onSuccess(r.capability);
                        else cb.onError("GET_CAPABILITY 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void setPowerOff(SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        execute(BleSourceProtocol.CMD_SET_POWER_OFF, null, wrapStatus(cb));
    }

    public void getDeviceVolume(SrcCallback<BleSourceProtocol.SrcDeviceVolume> cb) {
        execute(BleSourceProtocol.CMD_GET_DEVICE_VOLUME, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.volume != null) cb.onSuccess(r.volume);
                        else cb.onError("GET_DEVICE_VOLUME 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    /** 设置设备音量（1 字节 volume 0..255） */
    public void setDeviceVolume(int volume, SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        if (volume < 0 || volume > 255) { fail(cb, "volume 0..255"); return; }
        execute(BleSourceProtocol.CMD_SET_DEVICE_VOLUME, new byte[]{(byte) volume}, wrapStatus(cb));
    }

    public void getPresetEq(SrcCallback<BleSourceProtocol.SrcPresetEqInfo> cb) {
        execute(BleSourceProtocol.CMD_GET_PRESET_EQ, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.presetInfo != null && r.presetInfo.statusCode == BleSourceProtocol.ST_OK
                                && r.presetInfo.presetCount > 0
                                && r.presetInfo.presetCount <= BleSourceProtocol.USER_PEQ_PRESET + 1
                                && r.presetInfo.currentPreset < r.presetInfo.presetCount) cb.onSuccess(r.presetInfo);
                        else cb.onError("GET_PRESET_EQ 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void setPresetEq(int presetIndex, SrcCallback<BleSourceProtocol.SrcPresetEqChange> cb) {
        if (presetIndex < 0 || presetIndex > BleSourceProtocol.USER_PEQ_PRESET) {
            fail(cb, "presetIndex 0..7"); return;
        }
        execute(BleSourceProtocol.CMD_SET_PRESET_EQ, new byte[]{(byte) presetIndex},
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.presetChange != null && r.presetChange.statusCode == BleSourceProtocol.ST_OK) {
                            cb.onSuccess(r.presetChange);
                        } else {
                            cb.onError("SET_PRESET_EQ 响应异常");
                        }
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void getPeqConfig(SrcCallback<BleSourceProtocol.SrcPeqConfig> cb) {
        execute(BleSourceProtocol.CMD_GET_PEQ_CONFIG, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.peqConfig != null && r.peqConfig.statusCode == BleSourceProtocol.ST_OK
                                && r.peqConfig.preset <= BleSourceProtocol.USER_PEQ_PRESET
                                && r.peqConfig.pointCount <= BleSourceProtocol.PEQ_POINT_COUNT) cb.onSuccess(r.peqConfig);
                        else cb.onError("GET_PEQ_CONFIG 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    /** preGain 单位 0.01 dB（-12800..12799） */
    public void setPeqPreGain(int preGain, SrcCallback<BleSourceProtocol.SrcPeqPreGain> cb) {
        byte[] payload;
        try {
            payload = BleSourceProtocol.concatPregain(preGain);
        } catch (Exception e) {
            fail(cb, e.getMessage());
            return;
        }
        execute(BleSourceProtocol.CMD_SET_PEQ_PREGAIN, payload,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.peqPreGain != null && r.peqPreGain.statusCode == BleSourceProtocol.ST_OK) cb.onSuccess(r.peqPreGain);
                        else cb.onError("SET_PEQ_PREGAIN 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void getPeqPoint(int index, SrcCallback<BleSourceProtocol.SrcPeqPoint> cb) {
        if (index < 0 || index >= BleSourceProtocol.PEQ_POINT_COUNT) {
            fail(cb, "pointIndex 0..31"); return;
        }
        execute(BleSourceProtocol.CMD_GET_PEQ_POINT, new byte[]{(byte) index},
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.peqPoint != null && r.peqPoint.statusCode == BleSourceProtocol.ST_OK
                                && r.peqPoint.pointIndex == index) cb.onSuccess(r.peqPoint);
                        else cb.onError("GET_PEQ_POINT 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    /** setPoint(index, freqHz, gainRaw, qRaw, filterId) */
    public void setPeqPoint(int index, int freqHz, int gainRaw, int qRaw, int filterId,
                            SrcCallback<BleSourceProtocol.SrcPeqPoint> cb) {
        byte[] payload;
        try {
            payload = BleSourceProtocol.concatPoint(index, freqHz, gainRaw, qRaw, filterId);
        } catch (Exception e) {
            fail(cb, e.getMessage());
            return;
        }
        execute(BleSourceProtocol.CMD_SET_PEQ_POINT, payload,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.peqPoint != null && r.peqPoint.statusCode == BleSourceProtocol.ST_OK
                                && r.peqPoint.pointIndex == index) cb.onSuccess(r.peqPoint);
                        else cb.onError("SET_PEQ_POINT 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    /** action 0..2, revision 0..65535 */
    public void commitPeq(int action, int revision, SrcCallback<BleSourceProtocol.SrcPeqCommitResult> cb) {
        byte[] payload;
        try {
            payload = BleSourceProtocol.concatCommit(action, revision);
        } catch (Exception e) {
            fail(cb, e.getMessage());
            return;
        }
        execute(BleSourceProtocol.CMD_COMMIT_PEQ, payload,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.peqCommit != null && r.peqCommit.statusCode == BleSourceProtocol.ST_OK) cb.onSuccess(r.peqCommit);
                        else cb.onError("COMMIT_PEQ 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void getMicGain(SrcCallback<BleSourceProtocol.SrcMicGain> cb) {
        execute(BleSourceProtocol.CMD_GET_MIC_GAIN, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.micGain != null) cb.onSuccess(r.micGain);
                        else cb.onError("GET_MIC_GAIN 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    /** micGainRaw 单位 0.1 dB（-1280..1280） */
    public void setMicGain(int micGainRaw, SrcCallback<BleSourceProtocol.SrcMicGain> cb) {
        byte[] payload;
        try {
            payload = BleSourceProtocol.concatMicGain(micGainRaw);
        } catch (Exception e) {
            fail(cb, e.getMessage());
            return;
        }
        execute(BleSourceProtocol.CMD_SET_MIC_GAIN, payload,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.micGain != null) cb.onSuccess(r.micGain);
                        else cb.onError("SET_MIC_GAIN 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void getEarbudColor(SrcCallback<BleSourceProtocol.SrcEarbudInfo> cb) {
        execute(BleSourceProtocol.CMD_GET_EARBUD_COLOR, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.earbudInfo != null) cb.onSuccess(r.earbudInfo);
                        else cb.onError("GET_EARBUD_COLOR 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void getEarbudLanguage(SrcCallback<BleSourceProtocol.SrcEarbudInfo> cb) {
        execute(BleSourceProtocol.CMD_GET_EARBUD_LANGUAGE, null,
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.earbudInfo != null) cb.onSuccess(r.earbudInfo);
                        else cb.onError("GET_EARBUD_LANGUAGE 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    /** SN 分块聚合（20 字节 = 2×10 字节块），官方 getSn 实现 */
    public void getLeftSn(SrcCallback<byte[]> cb) { getSn(BleSourceProtocol.CMD_GET_EARBUD_SN_LEFT, cb); }
    public void getRightSn(SrcCallback<byte[]> cb) { getSn(BleSourceProtocol.CMD_GET_EARBUD_SN_RIGHT, cb); }

    private void getSn(final int cmdId, final SrcCallback<byte[]> cb) {
        getSnChunk(cmdId, 0, new SrcCallback<BleSourceProtocol.SrcEarbudSnChunk>() {
            @Override public void onSuccess(final BleSourceProtocol.SrcEarbudSnChunk first) {
                if (first.offset != 0) { cb.onError("SN 首块偏移异常 " + first.offset); return; }
                if (first.statusCode != BleSourceProtocol.ST_OK
                        || first.totalLength <= first.bytes.length) {
                    cb.onSuccess(first.bytes);
                    return;
                }
                getSnChunk(cmdId, 10, new SrcCallback<BleSourceProtocol.SrcEarbudSnChunk>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcEarbudSnChunk second) {
                        if (second.offset == 10 && second.totalLength == first.totalLength) {
                            byte[] out = new byte[first.bytes.length + second.bytes.length];
                            System.arraycopy(first.bytes, 0, out, 0, first.bytes.length);
                            System.arraycopy(second.bytes, 0, out, first.bytes.length, second.bytes.length);
                            cb.onSuccess(out);
                        } else {
                            cb.onError("SN 分块不一致");
                        }
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
            }
            @Override public void onError(String msg) { cb.onError(msg); }
        });
    }

    private void getSnChunk(int cmdId, int offset, SrcCallback<BleSourceProtocol.SrcEarbudSnChunk> cb) {
        execute(cmdId, new byte[]{(byte) offset},
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.snChunk != null) cb.onSuccess(r.snChunk);
                        else cb.onError("SN 块响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    // ---------- 内部辅助 ----------
    private SrcCallback<BleSourceProtocol.SrcResponse> wrapStatus(
            final SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        return new SrcCallback<BleSourceProtocol.SrcResponse>() {
            @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                if (r.status != null) cb.onSuccess(r.status);
                else cb.onError("9ECA 状态响应异常");
            }
            @Override public void onError(String msg) { cb.onError(msg); }
        };
    }
}
