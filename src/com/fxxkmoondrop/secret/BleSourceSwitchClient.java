package com.fxxkmoondrop.secret;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.os.Handler;
import android.util.Log;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * BleSourceSwitch（9ECA0000）事务客户端，复用 GaiaBleClient 的同一 GATT 连接。
 * 参考官方 App：com.moondroplab.moondrop.moondrop_app.native.ble.source.BleSourceSwitchClient
 *  - 命令采用单 pending + 序号匹配（seq 0..255 递增）
 *  - 响应帧校验 commandId + sequence，超时 10s
 *  - 9ECA0004/0005 为可读特征（readCharacteristic 直读，非 notify）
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
        boolean read(BluetoothGattCharacteristic ch, BooleanSupplier start);
    }

    private GattOperations operations;
    private Runnable timeout;
    private Runnable pollRunnable;

    public void setGattOperations(GattOperations operations) {
        synchronized (lock) { this.operations = operations; }
    }

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic cmdChar;
    private BluetoothGattCharacteristic respChar;
    private BluetoothGattCharacteristic notifyChar;
    private BluetoothGattCharacteristic capChar;
    private BluetoothGattCharacteristic infoChar;
    // Share the transport's lock so retirement cannot race the actual ATT submission.
    private final Object lock;
    private final Handler handler;
    private final Listener listener;

    private static final long OP_TIMEOUT_MS = 10000;

    private static final class Pending {
        final int cmdId;
        final int seq;
        final SrcCallback<BleSourceProtocol.SrcResponse> cb;
        Pending(int cmdId, int seq, SrcCallback<BleSourceProtocol.SrcResponse> cb) {
            this.cmdId = cmdId; this.seq = seq; this.cb = cb;
        }
    }

    private Pending pending;
    private SrcCallback<BleSourceProtocol.SrcSourceCapability> pendingCapability;
    private SrcCallback<BleSourceProtocol.SrcFwInfo> pendingInfo;
    private int nextSequence;
    private int sessionGen;

    public BleSourceSwitchClient(Handler handler, Listener listener) {
        this(handler, listener, new Object());
    }

    public BleSourceSwitchClient(Handler handler, Listener listener, Object lock) {
        this.handler = handler;
        this.listener = listener;
        this.lock = lock;
    }

    /** 服务发现完成后绑定特征（同一 GATT 连接）。 */
    public void bind(BluetoothGatt gatt,
                     BluetoothGattCharacteristic cmdChar,
                     BluetoothGattCharacteristic respChar,
                     BluetoothGattCharacteristic notifyChar,
                     BluetoothGattCharacteristic capChar,
                     BluetoothGattCharacteristic infoChar) {
        synchronized (lock) {
            sessionGen++;
            cancelTimeout();
            cancelPoll();
            this.gatt = gatt;
            this.cmdChar = cmdChar;
            this.respChar = respChar;
            this.notifyChar = notifyChar;
            this.capChar = capChar;
            this.infoChar = infoChar;
            this.pending = null;
            this.pendingCapability = null;
            this.pendingInfo = null;
        }
    }

    public void clear() {
        final Pending oldPending;
        final SrcCallback<BleSourceProtocol.SrcSourceCapability> oldCapability;
        final SrcCallback<BleSourceProtocol.SrcFwInfo> oldInfo;
        synchronized (lock) {
            sessionGen++;
            oldPending = pending;
            oldCapability = pendingCapability;
            oldInfo = pendingInfo;
            pending = null;
            pendingCapability = null;
            pendingInfo = null;
            gatt = null;
            cmdChar = respChar = notifyChar = capChar = infoChar = null;
            operations = null;
            cancelTimeout();
            cancelPoll();
        }
        if (oldPending != null) fail(oldPending.cb, "9ECA 连接已关闭");
        if (oldCapability != null) fail(oldCapability, "9ECA 连接已关闭");
        if (oldInfo != null) fail(oldInfo, "9ECA 连接已关闭");
    }

    public boolean isPresent() {
        synchronized (lock) { return gatt != null && cmdChar != null && respChar != null; }
    }

    public boolean hasCapabilityChar() { synchronized (lock) { return capChar != null; } }
    public boolean hasInfoChar() { synchronized (lock) { return infoChar != null; } }

    // ---------- 通用执行 ----------
    public void execute(int cmdId, byte[] payload, SrcCallback<BleSourceProtocol.SrcResponse> cb) {
        String immediateErr = null;
        synchronized (lock) {
            if (gatt == null || cmdChar == null) {
                immediateErr = "9ECA 服务未连接";
            } else if (pending != null || pendingCapability != null || pendingInfo != null) {
                immediateErr = "另一条 9ECA 操作进行中";
            } else {
                int seq = (nextSequence++) & 0xFF;
                byte[] frame = null;
                try {
                    frame = BleSourceProtocol.buildCommand(cmdId, seq, payload);
                } catch (Exception e) {
                    immediateErr = "帧构造失败: " + e.getMessage();
                }
                if (frame != null) {
                    final Pending p = new Pending(cmdId, seq, cb);
                    pending = p;
                    BooleanSupplier start = () -> {
                        if (pending != p) return false;
                        startTimeout(() -> {
                            if (pending == p) {
                                pending = null;
                                return () -> fail(cb, "9ECA 命令超时");
                            }
                            return null;
                        });
                        return true;
                    };
                    try {
                        boolean ok = operations != null && operations.write(cmdChar, frame, start);
                        if (!ok) {
                            if (pending == p) {
                                pending = null;
                                cancelTimeout();
                                immediateErr = "9ECA 写入失败";
                            }
                        } else {
                            Log.d(TAG, "SRC TX cmd=" + cmdId + " seq=" + seq + " " + Arrays.toString(frame));
                            AppLog.d(TAG, "9ECA TX cmd=" + cmdId + " seq=" + seq + " hex=" + AppLog.hex(frame));
                        }
                    } catch (Exception e) {
                        if (pending == p) {
                            pending = null;
                            cancelTimeout();
                            immediateErr = "9ECA 写入异常: " + e;
                        }
                    }
                }
            }
        }
        if (immediateErr != null) fail(cb, immediateErr);
    }

    /** 特征直读：9ECA0004 能力表（整表） */
    public void readSourceCapability(SrcCallback<BleSourceProtocol.SrcSourceCapability> cb) {
        String immediateErr = null;
        synchronized (lock) {
            if (gatt == null || capChar == null) {
                immediateErr = "9ECA 能力特征不可用";
            } else if (pending != null || pendingCapability != null || pendingInfo != null) {
                immediateErr = "另一条 9ECA 操作进行中";
            } else {
                pendingCapability = cb;
                BooleanSupplier start = () -> {
                    if (pendingCapability != cb) return false;
                    startTimeout(() -> {
                        if (pendingCapability == cb) {
                            pendingCapability = null;
                            return () -> fail(cb, "读取 9ECA 能力超时");
                        }
                        return null;
                    });
                    return true;
                };
                if ((operations == null || !operations.read(capChar, start)) && pendingCapability == cb) {
                    pendingCapability = null;
                    cancelTimeout();
                    immediateErr = "9ECA 能力读取失败";
                }
            }
        }
        if (immediateErr != null) fail(cb, immediateErr);
    }

    /** 特征直读：9ECA0005 协议与固件信息 */
    public void readProtocolFirmwareInfo(SrcCallback<BleSourceProtocol.SrcFwInfo> cb) {
        String immediateErr = null;
        synchronized (lock) {
            if (gatt == null || infoChar == null) {
                immediateErr = "9ECA 固件信息特征不可用";
            } else if (pending != null || pendingCapability != null || pendingInfo != null) {
                immediateErr = "另一条 9ECA 操作进行中";
            } else {
                pendingInfo = cb;
                BooleanSupplier start = () -> {
                    if (pendingInfo != cb) return false;
                    startTimeout(() -> {
                        if (pendingInfo == cb) {
                            pendingInfo = null;
                            return () -> fail(cb, "读取 9ECA 固件信息超时");
                        }
                        return null;
                    });
                    return true;
                };
                if ((operations == null || !operations.read(infoChar, start)) && pendingInfo == cb) {
                    pendingInfo = null;
                    cancelTimeout();
                    immediateErr = "9ECA 固件信息读取失败";
                }
            }
        }
        if (immediateErr != null) fail(cb, immediateErr);
    }

    // ---------- GATT 事件入口（由 GaiaBleClient 转发） ----------
    public void onCharacteristicChanged(BluetoothGattCharacteristic ch, byte[] value) {
        Runnable postUnlock = null;
        BleSourceProtocol.SrcNotification notif = null;
        synchronized (lock) {
            if (value == null || value.length < BleSourceProtocol.HEADER_SIZE) return;
            AppLog.d(TAG, "9ECA RX hex=" + AppLog.hex(value));
            if (BleSourceProtocol.isFrame(value, BleSourceProtocol.FRAME_RESPONSE)) {
                postUnlock = onResponseLocked(value);
            } else if (BleSourceProtocol.isFrame(value, BleSourceProtocol.FRAME_NOTIFICATION)) {
                BleSourceProtocol.SrcNotification n = BleSourceProtocol.parseNotification(value);
                if (n != null) {
                    Log.d(TAG, "SRC NOTIF " + n.notifId + " seq=" + n.seq + " " + Arrays.toString(n.payload));
                    if (listener != null) notif = n;
                }
            }
        }
        if (postUnlock != null) postUnlock.run();
        if (notif != null && listener != null) listener.onSrcNotification(notif);
    }

    public void onCharacteristicRead(BluetoothGattCharacteristic ch, int status, byte[] value) {
        Runnable postUnlock = null;
        synchronized (lock) {
            AppLog.d(TAG, "9ECA RD status=" + status + " hex=" + (value == null ? "null" : AppLog.hex(value)));
            if (ch == null) return;
            if (ch.equals(respChar)) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    postUnlock = onResponseLocked(value);
                } else if (pending != null) {
                    final SrcCallback<BleSourceProtocol.SrcResponse> cb = pending.cb;
                    pending = null;
                    cancelTimeout();
                    postUnlock = () -> fail(cb, "9ECA 响应读取失败 status=" + status);
                }
            } else if (ch.equals(capChar)) {
                final SrcCallback<BleSourceProtocol.SrcSourceCapability> cb = pendingCapability;
                if (cb == null) return;
                pendingCapability = null;
                cancelTimeout();
                if (status != BluetoothGatt.GATT_SUCCESS || value == null) {
                    postUnlock = () -> fail(cb, "9ECA 能力读取失败 status=" + status);
                } else {
                    final BleSourceProtocol.SrcSourceCapability cap = BleSourceProtocol.parseSourceCapability(value);
                    postUnlock = cap != null ? () -> cb.onSuccess(cap) : () -> fail(cb, "9ECA 能力数据解析失败");
                }
            } else if (ch.equals(infoChar)) {
                final SrcCallback<BleSourceProtocol.SrcFwInfo> cb = pendingInfo;
                if (cb == null) return;
                pendingInfo = null;
                cancelTimeout();
                if (status != BluetoothGatt.GATT_SUCCESS || value == null) {
                    postUnlock = () -> fail(cb, "9ECA 固件信息读取失败 status=" + status);
                } else {
                    final BleSourceProtocol.SrcFwInfo info = BleSourceProtocol.parseProtocolFirmwareInfo(value);
                    postUnlock = info != null ? () -> cb.onSuccess(info) : () -> fail(cb, "9ECA 固件信息数据解析失败");
                }
            }
        }
        if (postUnlock != null) postUnlock.run();
    }

    private Runnable onResponseLocked(byte[] frame) {
        final BleSourceProtocol.SrcResponse r = BleSourceProtocol.parseResponse(frame);
        if (r == null) return null;
        if (pending == null) {
            Log.w(TAG, "SRC 响应无 pending: cmd=" + r.commandId + " seq=" + r.seq);
            return null;
        }
        if (r.commandId != pending.cmdId || r.seq != pending.seq) {
            Log.w(TAG, "Ignoring unmatched 9ECA response cmd=" + r.commandId + " seq=" + r.seq);
            return null;
        }
        final SrcCallback<BleSourceProtocol.SrcResponse> cb = pending.cb;
        pending = null;
        cancelTimeout();
        Log.d(TAG, "SRC RX cmd=" + r.commandId + " seq=" + r.seq + " kind=" + r.kind);
        return cb != null ? () -> cb.onSuccess(r) : null;
    }

    private void cancelPoll() {
        if (pollRunnable != null) handler.removeCallbacks(pollRunnable);
        pollRunnable = null;
    }

    // ---------- 超时 ----------
    private void cancelTimeout() {
        if (timeout != null) handler.removeCallbacks(timeout);
        timeout = null;
    }

    private void startTimeout(final Supplier<Runnable> onTimeoutLocked) {
        cancelTimeout();
        timeout = new Runnable() {
            @Override public void run() {
                final Runnable postUnlock;
                synchronized (lock) {
                    if (timeout != this) return;
                    timeout = null;
                    postUnlock = onTimeoutLocked.get();
                }
                if (postUnlock != null) postUnlock.run();
            }
        };
        handler.postDelayed(timeout, OP_TIMEOUT_MS);
    }

    private <T> void fail(SrcCallback<T> cb, String msg) {
        Log.w(TAG, "SRC error: " + msg);
        AppLog.e(TAG, "SRC error: " + msg);
        if (cb != null) cb.onError(msg);
    }

    // ---------- 语义化 API ----------
    public void getAudioSource(SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        execute(BleSourceProtocol.CMD_GET_AUDIO_SOURCE, null, wrapStatus(cb));
    }

    /** 切换音源；waitStable=true 时轮询至 STABLE（官方 setAudioSourceAndWait 超时=timeoutSec） */
    public void setAudioSource(int sourceId, int options, int timeoutSec, boolean waitStable,
                               SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        int fade = Math.max(1, timeoutSec);
        if (!waitStable) {
            execute(BleSourceProtocol.CMD_SET_AUDIO_SOURCE,
                    new byte[]{(byte) sourceId, (byte) options, (byte) Math.min(60, fade)},
                    wrapStatus(cb));
            return;
        }
        final int gen;
        synchronized (lock) { gen = sessionGen; }
        final long deadline = System.currentTimeMillis() + fade * 1000L;
        execute(BleSourceProtocol.CMD_SET_AUDIO_SOURCE,
                new byte[]{(byte) sourceId, (byte) options, (byte) Math.min(60, fade)},
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.status == null) {
                            if (cb != null) cb.onError("SET_AUDIO_SOURCE 响应异常");
                            return;
                        }
                        if (r.status.stableSuccess() || (r.status.statusCode != BleSourceProtocol.ST_OK
                                && r.status.statusCode != BleSourceProtocol.ST_BUSY_SWITCHING)) {
                            if (cb != null) cb.onSuccess(r.status);
                            return;
                        }
                        pollStable(gen, sourceId, deadline, cb);
                    }
                    @Override public void onError(String msg) { if (cb != null) cb.onError(msg); }
                });
    }

    private void pollStable(final int gen, final int sourceId, final long deadline,
                            final SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        synchronized (lock) {
            if (gen != sessionGen || gatt == null) return;
        }
        if (System.currentTimeMillis() >= deadline) {
            if (cb != null) cb.onError("音源切换未稳定（超时）");
            return;
        }
        final Runnable task = new Runnable() {
            @Override public void run() {
                synchronized (lock) {
                    if (pollRunnable != this || gen != sessionGen || gatt == null) return;
                    pollRunnable = null;
                }
                getAudioSource(new SrcCallback<BleSourceProtocol.SrcStatus>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcStatus s) {
                        synchronized (lock) {
                            if (gen != sessionGen || gatt == null) return;
                        }
                        boolean done = s.stableSuccess() && s.currentSource == sourceId;
                        boolean cont = s.statusCode == BleSourceProtocol.ST_OK
                                || s.statusCode == BleSourceProtocol.ST_BUSY_SWITCHING;
                        if (done || !cont) {
                            if (cb != null) cb.onSuccess(s);
                            return;
                        }
                        pollStable(gen, sourceId, deadline, cb);
                    }
                    @Override public void onError(String msg) {
                        synchronized (lock) {
                            if (gen != sessionGen || gatt == null) return;
                        }
                        if (cb != null) cb.onError(msg);
                    }
                });
            }
        };
        synchronized (lock) {
            if (gen != sessionGen || gatt == null) return;
            cancelPoll();
            pollRunnable = task;
        }
        handler.postDelayed(task, 200);
    }

    public void getCapabilityPage(int page, SrcCallback<BleSourceProtocol.SrcCapabilityPage> cb) {
        execute(BleSourceProtocol.CMD_GET_CAPABILITY, new byte[]{(byte) Math.max(0, Math.min(15, page))},
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.capability != null) cb.onSuccess(r.capability);
                        else cb.onError("GET_CAPABILITY 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
    }

    public void getFirmwareVersion(SrcCallback<BleSourceProtocol.SrcResponse> cb) {
        execute(BleSourceProtocol.CMD_GET_FW_VERSION, null, cb);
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

    /** volumeMode/volumeValue/optionFlags 0..255（与官方 Flutter 层一致） */
    public void setDeviceVolume(int volumeMode, int volumeValue, int optionFlags,
                                SrcCallback<BleSourceProtocol.SrcDeviceVolume> cb) {
        execute(BleSourceProtocol.CMD_SET_DEVICE_VOLUME,
                new byte[]{(byte) volumeMode, (byte) volumeValue, (byte) optionFlags},
                new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.volume != null) cb.onSuccess(r.volume);
                        else cb.onError("SET_DEVICE_VOLUME 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                });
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
                        if (r.presetChange != null && r.presetChange.statusCode == BleSourceProtocol.ST_OK
                                && r.presetChange.currentPreset <= BleSourceProtocol.USER_PEQ_PRESET
                                && r.presetChange.previousPreset <= BleSourceProtocol.USER_PEQ_PRESET) cb.onSuccess(r.presetChange);
                        else cb.onError("SET_PRESET_EQ 响应异常");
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
        final byte[] payload;
        try {
            payload = BleSourceProtocol.concatPregain(preGain);
        } catch (IllegalArgumentException e) {
            fail(cb, e.getMessage());
            return;
        }
        execute(BleSourceProtocol.CMD_SET_PEQ_PREGAIN, payload,
                wrapWith(new SrcCallback<BleSourceProtocol.SrcResponse>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                        if (r.peqPreGain != null && r.peqPreGain.statusCode == BleSourceProtocol.ST_OK) cb.onSuccess(r.peqPreGain);
                        else cb.onError("SET_PEQ_PREGAIN 响应异常");
                    }
                    @Override public void onError(String msg) { cb.onError(msg); }
                }));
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

    /** 官方 setPoint(index, freqHz, gainRaw, qRaw, filterId) */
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
                if (first.statusCode != BleSourceProtocol.ST_OK) {
                    cb.onError("SN 首块失败: " + BleSourceProtocol.statusName(first.statusCode));
                    return;
                }
                if (first.totalLength <= first.bytes.length) {
                    cb.onSuccess(first.bytes);
                    return;
                }
                getSnChunk(cmdId, 10, new SrcCallback<BleSourceProtocol.SrcEarbudSnChunk>() {
                    @Override public void onSuccess(BleSourceProtocol.SrcEarbudSnChunk second) {
                        if (second.statusCode != BleSourceProtocol.ST_OK) {
                            cb.onError("SN 次块失败: " + BleSourceProtocol.statusName(second.statusCode));
                            return;
                        }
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

    public void ping(SrcCallback<BleSourceProtocol.SrcResponse> cb) {
        execute(BleSourceProtocol.CMD_PING, null, cb);
    }

    // ---------- 内部辅助 ----------
    private SrcCallback<BleSourceProtocol.SrcResponse> wrapStatus(
            final SrcCallback<BleSourceProtocol.SrcStatus> cb) {
        return new SrcCallback<BleSourceProtocol.SrcResponse>() {
            @Override public void onSuccess(BleSourceProtocol.SrcResponse r) {
                if (r.status != null) cb.onSuccess(r.status);
                else cb.onError("音源状态响应异常");
            }
            @Override public void onError(String msg) { cb.onError(msg); }
        };
    }

    private SrcCallback<BleSourceProtocol.SrcResponse> wrapWith(
            SrcCallback<BleSourceProtocol.SrcResponse> inner) {
        return inner;
    }
}
