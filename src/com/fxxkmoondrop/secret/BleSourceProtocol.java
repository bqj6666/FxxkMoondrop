package com.fxxkmoondrop.secret;

import java.util.Arrays;

/**
 * Moondrop 私有 BleSourceSwitch 协议（9ECA0000）协议层（对齐官方 App 2.25.0c）。
 * 逆向自官方 App：com.moondroplab.moondrop.moondrop_app.native.ble.source.*
 *
 * 帧格式（LE 小端，4 字节头）：
 *   [0]=0xA5 MAGIC, [1]=0x01 版本, [2]=msgId (命令 ID 或通知 ID),
 *   [3]=payloadLen (0..255), [4..4+payloadLen)=载荷（允许尾随填充字节）
 *
 * 本类只做编解码与模型，不涉及 GATT，可在任何层复用。
 */
public final class BleSourceProtocol {

    private BleSourceProtocol() {}

    // ---------- 帧常量 ----------
    public static final int MAGIC = 0xA5;
    public static final int PROTOCOL_VERSION = 1;
    public static final int HEADER_SIZE = 4;
    public static final int MAX_PAYLOAD = 255;

    // ---------- 命令（BleSourceCommand，2.25.0c） ----------
    public static final int CMD_GET_FW_VERSION = 0;
    public static final int CMD_GET_AUDIO_SOURCE = 1;
    public static final int CMD_SET_AUDIO_SOURCE = 2;
    public static final int CMD_GET_CAPABILITY = 3;
    public static final int CMD_SET_POWER_OFF = 4;
    public static final int CMD_GET_DEVICE_VOLUME = 5;
    public static final int CMD_SET_DEVICE_VOLUME = 6;
    public static final int CMD_GET_PRESET_EQ = 7;
    public static final int CMD_SET_PRESET_EQ = 8;
    public static final int CMD_GET_PEQ_CONFIG = 9;
    public static final int CMD_SET_PEQ_PREGAIN = 10;
    public static final int CMD_GET_PEQ_POINT = 11;
    public static final int CMD_SET_PEQ_POINT = 12;
    public static final int CMD_COMMIT_PEQ = 13;
    public static final int CMD_GET_MIC_GAIN = 14;
    public static final int CMD_SET_MIC_GAIN = 15;
    public static final int CMD_GET_EARBUD_COLOR = 17;
    public static final int CMD_GET_EARBUD_LANGUAGE = 19;
    public static final int CMD_GET_EARBUD_SN_LEFT = 21;
    public static final int CMD_GET_EARBUD_SN_RIGHT = 23;

    // ---------- 通知（BleSourceNotificationId，2.25.0c） ----------
    public static final int NOTIF_PRESET_EQ_CHANGED = 134;  // 0x86
    public static final int NOTIF_PEQ_COMMITTED = 135;      // 0x87
    public static final int NOTIF_MIC_GAIN_CHANGED = 136;   // 0x88

    // ---------- 状态码（BleSourceStatusCode，2.25.0c） ----------
    public static final int ST_OK = 0;
    public static final int ST_FALSE = 1;
    public static final int ST_DENIED_BY_MODE = 2;
    public static final int ST_SAME_SOURCE = 3;
    public static final int ST_REVISION_CONFLICT = 4;
    public static final int ST_READ_ONLY_PRESET = 14;
    public static final int ST_REVISION_CONFLICT_LEGACY = 15;
    public static final int ST_INVALID_OFFSET = 16;
    public static final int ST_STORAGE_ERROR = 17;
    public static final int ST_INFO_UNAVAILABLE = 18;
    public static final int ST_UNKNOWN = 255;

    /** Normalize raw status byte per BleSourceStatusCode.fromId (maps legacy 15 -> 4). */
    public static int normalizeStatus(int raw) {
        if (raw == ST_REVISION_CONFLICT_LEGACY) return ST_REVISION_CONFLICT;
        switch (raw) {
            case ST_OK:
            case ST_FALSE:
            case ST_DENIED_BY_MODE:
            case ST_SAME_SOURCE:
            case ST_REVISION_CONFLICT:
            case ST_READ_ONLY_PRESET:
            case ST_INVALID_OFFSET:
            case ST_STORAGE_ERROR:
            case ST_INFO_UNAVAILABLE:
                return raw;
            default:
                return ST_UNKNOWN;
        }
    }

    // ---------- 音源（SourceId） ----------
    public static final int SRC_BLUETOOTH = 0;
    public static final int SRC_USB_AUDIO = 1;
    public static final int SRC_WIRELESS_2_4G = 2;
    public static final int SRC_AUX_LINE_IN = 3;
    public static final int SRC_OPTICAL_SPDIF = 4;
    public static final int SRC_COAXIAL = 5;
    public static final int SRC_HDMI_ARC = 6;
    public static final int SRC_LOCAL_PLAYER = 7;
    public static final int SRC_AUTO_SELECT = 127;
    public static final int SRC_NO_SIGNAL = 254;
    public static final int SRC_UNKNOWN_INVALID = 255;

    // ---------- EQ ----------
    public static final int PEQ_POINT_COUNT = 32;
    public static final int USER_PEQ_PRESET = 7;

    // 滤波器（BlePeqFilter）
    public static final int FILTER_PEAKING = 0;
    public static final int FILTER_LOW_SHELF = 1;
    public static final int FILTER_HIGH_SHELF = 2;
    public static final int FILTER_LOW_PASS = 3;
    public static final int FILTER_HIGH_PASS = 4;
    public static final int FILTER_BAND_PASS = 5;
    public static final int FILTER_NOTCH = 6;
    public static final int FILTER_ALL_PASS = 7;
    public static final int FILTER_UNKNOWN = 255;

    // ---------- 字节工具 ----------
    public static int u8(byte b) { return b & 0xFF; }

    public static int u16le(byte[] b, int off) {
        return u8(b[off]) | (u8(b[off + 1]) << 8);
    }

    public static int i16le(byte[] b, int off) {
        return (short) u16le(b, off);
    }

    public static byte[] u16leBytes(int v) {
        if (v < 0 || v > 0xFFFF) throw new IllegalArgumentException("u16 out of range: " + v);
        return new byte[]{(byte) v, (byte) (v >> 8)};
    }

    public static byte[] i16leBytes(int v) {
        if (v < -32768 || v > 32767) throw new IllegalArgumentException("i16 out of range: " + v);
        return new byte[]{(byte) v, (byte) (v >> 8)};
    }

    private static byte[] concat(byte[]... arrs) {
        int len = 0;
        for (byte[] a : arrs) len += a.length;
        byte[] out = new byte[len];
        int p = 0;
        for (byte[] a : arrs) {
            System.arraycopy(a, 0, out, p, a.length);
            p += a.length;
        }
        return out;
    }

    // ---------- 帧构造 ----------
    /** 构造 2.25.0c 协议帧（4 字节头 [0xA5, 0x01, msgId, payloadLen] + payload<=255）。 */
    public static byte[] buildFrame(int msgId, byte[] payload) {
        byte[] p = payload == null ? new byte[0] : payload;
        if (p.length > MAX_PAYLOAD) throw new IllegalArgumentException("payload > 255 bytes");
        byte[] out = new byte[HEADER_SIZE + p.length];
        out[0] = (byte) MAGIC;
        out[1] = (byte) PROTOCOL_VERSION;
        out[2] = (byte) (msgId & 0xFF);
        out[3] = (byte) p.length;
        if (p.length > 0) System.arraycopy(p, 0, out, HEADER_SIZE, p.length);
        return out;
    }

    /** 构造命令帧。 */
    public static byte[] buildCommand(int cmdId, byte[] payload) {
        return buildFrame(cmdId, payload);
    }

    // ---------- 各命令构造（对齐 BleSourceSwitchFrames 2.25.0c） ----------
    public static byte[] cmdGetFirmwareVersion() { return buildCommand(CMD_GET_FW_VERSION, null); }
    public static byte[] cmdGetAudioSource() { return buildCommand(CMD_GET_AUDIO_SOURCE, null); }

    /** sourceId 0..255（1 字节载荷） */
    public static byte[] cmdSetAudioSource(int sourceId) {
        if (sourceId < 0 || sourceId > 255) throw new IllegalArgumentException("sourceId 0..255");
        return buildCommand(CMD_SET_AUDIO_SOURCE, new byte[]{(byte) sourceId});
    }

    public static byte[] cmdGetCapability() { return buildCommand(CMD_GET_CAPABILITY, null); }
    public static byte[] cmdPowerOff() { return buildCommand(CMD_SET_POWER_OFF, null); }
    public static byte[] cmdGetDeviceVolume() { return buildCommand(CMD_GET_DEVICE_VOLUME, null); }

    /** volume 0..255（1 字节载荷） */
    public static byte[] cmdSetDeviceVolume(int volume) {
        if (volume < 0 || volume > 255) throw new IllegalArgumentException("volume 0..255");
        return buildCommand(CMD_SET_DEVICE_VOLUME, new byte[]{(byte) volume});
    }

    public static byte[] cmdGetPresetEq() { return buildCommand(CMD_GET_PRESET_EQ, null); }

    /** presetIndex 0..7 */
    public static byte[] cmdSetPresetEq(int presetIndex) {
        if (presetIndex < 0 || presetIndex > USER_PEQ_PRESET) {
            throw new IllegalArgumentException("presetIndex 0..7");
        }
        return buildCommand(CMD_SET_PRESET_EQ, new byte[]{(byte) presetIndex});
    }

    public static byte[] cmdGetPeqConfig() { return buildCommand(CMD_GET_PEQ_CONFIG, null); }

    /** preGain 单位 0.01 dB，范围 -12800..12799；预置 USER_PEQ_PRESET=7 */
    public static byte[] cmdSetPeqPregain(int preGain) {
        if (preGain < -12800 || preGain >= 12800) throw new IllegalArgumentException("preGain range -12800..12799");
        return buildCommand(CMD_SET_PEQ_PREGAIN, concatPregain(preGain));
    }

    /** pointIndex 0..31 */
    public static byte[] cmdGetPeqPoint(int pointIndex) {
        if (pointIndex < 0 || pointIndex >= PEQ_POINT_COUNT) throw new IllegalArgumentException("pointIndex 0..31");
        return buildCommand(CMD_GET_PEQ_POINT, new byte[]{(byte) pointIndex});
    }

    /** index(0..31) freqHz(20..20000) gainRaw(i16) qRaw(1..65535) filter(0..7) */
    public static byte[] cmdSetPeqPoint(int index, int freqHz, int gainRaw, int qRaw, int filterId) {
        return buildCommand(CMD_SET_PEQ_POINT, concatPoint(index, freqHz, gainRaw, qRaw, filterId));
    }

    /** action 0..2, revision 0..65535 */
    public static byte[] cmdCommitPeq(int action, int revision) {
        return buildCommand(CMD_COMMIT_PEQ, concatCommit(action, revision));
    }

    public static byte[] cmdGetMicGain() { return buildCommand(CMD_GET_MIC_GAIN, null); }

    /** micGainRaw 单位 0.1 dB，范围 -1280..1280（i16le） */
    public static byte[] cmdSetMicGain(int micGainRaw) {
        return buildCommand(CMD_SET_MIC_GAIN, concatMicGain(micGainRaw));
    }

    public static byte[] cmdGetEarbudColor() { return buildCommand(CMD_GET_EARBUD_COLOR, null); }
    public static byte[] cmdGetEarbudLanguage() { return buildCommand(CMD_GET_EARBUD_LANGUAGE, null); }

    /** SN 分块：offset 0 或 10 */
    public static byte[] cmdGetEarbudSn(int cmdId, int offset) {
        if (offset != 0 && offset != 10) throw new IllegalArgumentException("SN offset must be 0 or 10");
        return buildCommand(cmdId, new byte[]{(byte) offset});
    }

    public static byte[] cmdGetEarbudSnLeft(int offset) { return cmdGetEarbudSn(CMD_GET_EARBUD_SN_LEFT, offset); }
    public static byte[] cmdGetEarbudSnRight(int offset) { return cmdGetEarbudSn(CMD_GET_EARBUD_SN_RIGHT, offset); }

    // ---------- 模型（对齐 2.25.0c 响应结构） ----------
    public static final class SrcStatus {
        public final int statusCode;
        public SrcStatus(int statusCode) { this.statusCode = statusCode; }
        public boolean ok() { return statusCode == ST_OK; }
        @Override public String toString() { return "SrcStatus{st=" + statusCode + "}"; }
    }

    public static final class SrcCurrentSource {
        public final int statusCode, currentSource;
        public SrcCurrentSource(int statusCode, int currentSource) {
            this.statusCode = statusCode;
            this.currentSource = currentSource;
        }
        public boolean ok() { return statusCode == ST_OK; }
        @Override public String toString() {
            return "SrcCurrentSource{st=" + statusCode + ",cur=" + currentSource + "}";
        }
    }

    public static final class SrcFwVersion {
        public final int statusCode, major, minor, patch;
        public SrcFwVersion(int statusCode, int major, int minor, int patch) {
            this.statusCode = statusCode;
            this.major = major;
            this.minor = minor;
            this.patch = patch;
        }
        @Override public String toString() {
            return "SrcFwVersion{st=" + statusCode + ",fw=" + major + "." + minor + "." + patch + "}";
        }
    }

    public static final class SrcCapability {
        public final int statusCode;
        public final int[] sources;
        public SrcCapability(int statusCode, int[] sources) {
            this.statusCode = statusCode;
            this.sources = sources;
        }
    }

    public static final class SrcDeviceVolume {
        public final int statusCode, currentVolume;
        public SrcDeviceVolume(int statusCode, int currentVolume) {
            this.statusCode = statusCode;
            this.currentVolume = currentVolume;
        }
    }

    public static final class SrcPresetEqInfo {
        public final int statusCode, currentPreset, presetCount, editablePreset;
        public SrcPresetEqInfo(int st, int current, int count, int editable) {
            statusCode = st; currentPreset = current; presetCount = count; editablePreset = editable;
        }
    }

    public static final class SrcPresetEqChange {
        public final int statusCode;
        public SrcPresetEqChange(int st) { statusCode = st; }
        public boolean ok() { return statusCode == ST_OK; }
    }

    public static final class SrcPeqConfig {
        public final int statusCode, preset, pointCount, revision, preGainRaw;
        public final boolean dirty;
        public SrcPeqConfig(int st, int preset, int count, int rev, int preGain, boolean dirty) {
            statusCode = st; this.preset = preset; pointCount = count; revision = rev; preGainRaw = preGain; this.dirty = dirty;
        }
    }

    public static final class SrcPeqPreGain {
        public final int statusCode;
        public SrcPeqPreGain(int st) { statusCode = st; }
        public boolean ok() { return statusCode == ST_OK; }
    }

    public static final class SrcPeqPoint {
        public final int statusCode, pointIndex, frequencyHz, gainRaw, qRaw, filter;
        public SrcPeqPoint(int st, int idx, int freq, int gain, int q, int filter) {
            statusCode = st; pointIndex = idx; frequencyHz = freq; gainRaw = gain; qRaw = q; this.filter = filter;
        }
    }

    public static final class SrcPeqCommitResult {
        public final int statusCode, revision, activePreset;
        public final boolean dirty;
        public SrcPeqCommitResult(int st, int rev, int active, boolean dirty) {
            statusCode = st; revision = rev; activePreset = active; this.dirty = dirty;
        }
    }

    public static final class SrcMicGain {
        public final int statusCode, currentRaw, minRaw, maxRaw, stepRaw;
        public SrcMicGain(int st, int current, int min, int max, int step) {
            statusCode = st; currentRaw = current; minRaw = min; maxRaw = max; stepRaw = step;
        }
    }

    public static final class SrcEarbudInfo {
        public final int statusCode, value;
        public SrcEarbudInfo(int st, int value) { statusCode = st; this.value = value; }
    }

    public static final class SrcEarbudSnChunk {
        public final int statusCode, totalLength, offset;
        public final byte[] bytes;
        public SrcEarbudSnChunk(int st, int total, int offset, byte[] bytes) {
            statusCode = st; totalLength = total; this.offset = offset; this.bytes = bytes;
        }
    }

    // ---------- 统一响应 ----------
    public static final int R_STATUS = 1, R_CURRENT_SOURCE = 2, R_FW = 3, R_CAPABILITY = 4,
            R_VOLUME = 5, R_PRESET_INFO = 6, R_PRESET_CHANGE = 7, R_PEQ_CONFIG = 8,
            R_PEQ_PREGAIN = 9, R_PEQ_POINT = 10, R_PEQ_COMMIT = 11, R_MIC_GAIN = 12,
            R_EARBUD_INFO = 13, R_SN_CHUNK = 14, R_RAW = 15;

    public static final class SrcResponse {
        public final int commandId, statusCode, kind;
        public final SrcStatus status;
        public final SrcCurrentSource currentSource;
        public final SrcFwVersion fw;
        public final SrcCapability capability;
        public final SrcDeviceVolume volume;
        public final SrcPresetEqInfo presetInfo;
        public final SrcPresetEqChange presetChange;
        public final SrcPeqConfig peqConfig;
        public final SrcPeqPreGain peqPreGain;
        public final SrcPeqPoint peqPoint;
        public final SrcPeqCommitResult peqCommit;
        public final SrcMicGain micGain;
        public final SrcEarbudInfo earbudInfo;
        public final SrcEarbudSnChunk snChunk;
        public final byte[] raw;

        SrcResponse(int cmdId, int statusCode, int kind, SrcStatus status,
                    SrcCurrentSource currentSource, SrcFwVersion fw, SrcCapability capability,
                    SrcDeviceVolume volume, SrcPresetEqInfo presetInfo, SrcPresetEqChange presetChange,
                    SrcPeqConfig peqConfig, SrcPeqPreGain peqPreGain, SrcPeqPoint peqPoint,
                    SrcPeqCommitResult peqCommit, SrcMicGain micGain, SrcEarbudInfo earbudInfo,
                    SrcEarbudSnChunk snChunk, byte[] raw) {
            this.commandId = cmdId; this.statusCode = statusCode; this.kind = kind;
            this.status = status; this.currentSource = currentSource; this.fw = fw;
            this.capability = capability; this.volume = volume; this.presetInfo = presetInfo;
            this.presetChange = presetChange; this.peqConfig = peqConfig; this.peqPreGain = peqPreGain;
            this.peqPoint = peqPoint; this.peqCommit = peqCommit; this.micGain = micGain;
            this.earbudInfo = earbudInfo; this.snChunk = snChunk; this.raw = raw;
        }
    }

    /** 校验 4 字节帧头与长度（允许尾随填充字节，与官方 BleSourceSwitchFrames.parseFrame 一致）。 */
    public static boolean isFrame(byte[] frame) {
        if (frame == null || frame.length < HEADER_SIZE) return false;
        int len = u8(frame[3]);
        return u8(frame[0]) == MAGIC && u8(frame[1]) == PROTOCOL_VERSION
                && frame.length >= HEADER_SIZE + len;
    }

    /** 判断 msgId 是否为 2.25.0c 已知命令 ID。 */
    public static boolean isKnownCommand(int msgId) {
        switch (msgId) {
            case CMD_GET_FW_VERSION:
            case CMD_GET_AUDIO_SOURCE:
            case CMD_SET_AUDIO_SOURCE:
            case CMD_GET_CAPABILITY:
            case CMD_SET_POWER_OFF:
            case CMD_GET_DEVICE_VOLUME:
            case CMD_SET_DEVICE_VOLUME:
            case CMD_GET_PRESET_EQ:
            case CMD_SET_PRESET_EQ:
            case CMD_GET_PEQ_CONFIG:
            case CMD_SET_PEQ_PREGAIN:
            case CMD_GET_PEQ_POINT:
            case CMD_SET_PEQ_POINT:
            case CMD_COMMIT_PEQ:
            case CMD_GET_MIC_GAIN:
            case CMD_SET_MIC_GAIN:
            case CMD_GET_EARBUD_COLOR:
            case CMD_GET_EARBUD_LANGUAGE:
            case CMD_GET_EARBUD_SN_LEFT:
            case CMD_GET_EARBUD_SN_RIGHT:
                return true;
            default:
                return false;
        }
    }

    /** 解析 2.25.0c 响应帧。帧头不合法、缺状态字节、或成功响应缺少必需载荷时返回 null。 */
    public static SrcResponse parseResponse(byte[] frame) {
        if (!isFrame(frame)) return null;
        int cmdId = u8(frame[2]);
        int len = u8(frame[3]);
        if (len < 1) return null; // 响应载荷必须含 1 字节状态码
        byte[] payload = Arrays.copyOfRange(frame, HEADER_SIZE, HEADER_SIZE + len);
        int status = normalizeStatus(u8(payload[0]));
        SrcResponse response = parseResponsePayload(cmdId, status, payload);
        // Error replies may contain only a status byte; successful replies require their full model.
        if (status != ST_OK) return response;
        switch (response.kind) {
            case R_STATUS: return response.status == null ? null : response;
            case R_CURRENT_SOURCE: return response.currentSource == null ? null : response;
            case R_FW: return response.fw == null ? null : response;
            case R_CAPABILITY: return response.capability == null ? null : response;
            case R_VOLUME: return response.volume == null ? null : response;
            case R_PRESET_INFO: return response.presetInfo == null ? null : response;
            case R_PRESET_CHANGE: return response.presetChange == null ? null : response;
            case R_PEQ_CONFIG: return response.peqConfig == null ? null : response;
            case R_PEQ_PREGAIN: return response.peqPreGain == null ? null : response;
            case R_PEQ_POINT: return response.peqPoint == null ? null : response;
            case R_PEQ_COMMIT: return response.peqCommit == null ? null : response;
            case R_MIC_GAIN: return response.micGain == null ? null : response;
            case R_EARBUD_INFO: return response.earbudInfo == null ? null : response;
            case R_SN_CHUNK: return response.snChunk == null ? null : response;
            default: return response;
        }
    }

    private static SrcResponse parseResponsePayload(int cmdId, int status, byte[] p) {
        switch (cmdId) {
            case CMD_GET_FW_VERSION:
                return new SrcResponse(cmdId, status, R_FW, null, null, parseFwVersion(status, p),
                        null, null, null, null, null, null, null, null, null, null, null, null);
            case CMD_GET_AUDIO_SOURCE:
                return new SrcResponse(cmdId, status, R_CURRENT_SOURCE, null, parseCurrentSource(status, p),
                        null, null, null, null, null, null, null, null, null, null, null, null, null);
            case CMD_SET_AUDIO_SOURCE:
            case CMD_SET_POWER_OFF:
            case CMD_SET_DEVICE_VOLUME:
                return new SrcResponse(cmdId, status, R_STATUS, new SrcStatus(status),
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null);
            case CMD_GET_CAPABILITY:
                return new SrcResponse(cmdId, status, R_CAPABILITY, null, null, null, parseCapability(status, p),
                        null, null, null, null, null, null, null, null, null, null, null);
            case CMD_GET_DEVICE_VOLUME:
                return new SrcResponse(cmdId, status, R_VOLUME, null, null, null, null, parseVolume(status, p),
                        null, null, null, null, null, null, null, null, null, null);
            case CMD_GET_PRESET_EQ:
                return new SrcResponse(cmdId, status, R_PRESET_INFO, null, null, null, null, null,
                        parsePresetInfo(status, p), null, null, null, null, null, null, null, null, null);
            case CMD_SET_PRESET_EQ:
                return new SrcResponse(cmdId, status, R_PRESET_CHANGE, null, null, null, null, null,
                        null, new SrcPresetEqChange(status), null, null, null, null, null, null, null, null);
            case CMD_GET_PEQ_CONFIG:
                return new SrcResponse(cmdId, status, R_PEQ_CONFIG, null, null, null, null, null,
                        null, null, parsePeqConfig(status, p), null, null, null, null, null, null, null);
            case CMD_SET_PEQ_PREGAIN:
                return new SrcResponse(cmdId, status, R_PEQ_PREGAIN, null, null, null, null, null,
                        null, null, null, new SrcPeqPreGain(status), null, null, null, null, null, null);
            case CMD_GET_PEQ_POINT:
            case CMD_SET_PEQ_POINT:
                return new SrcResponse(cmdId, status, R_PEQ_POINT, null, null, null, null, null,
                        null, null, null, null, parsePeqPoint(status, p), null, null, null, null, null);
            case CMD_COMMIT_PEQ:
                return new SrcResponse(cmdId, status, R_PEQ_COMMIT, null, null, null, null, null,
                        null, null, null, null, null, parsePeqCommit(status, p), null, null, null, null);
            case CMD_GET_MIC_GAIN:
            case CMD_SET_MIC_GAIN:
                return new SrcResponse(cmdId, status, R_MIC_GAIN, null, null, null, null, null,
                        null, null, null, null, null, null, parseMicGain(status, p), null, null, null);
            case CMD_GET_EARBUD_COLOR:
            case CMD_GET_EARBUD_LANGUAGE:
                return new SrcResponse(cmdId, status, R_EARBUD_INFO, null, null, null, null, null,
                        null, null, null, null, null, null, null, parseEarbudInfo(status, p), null, null);
            case CMD_GET_EARBUD_SN_LEFT:
            case CMD_GET_EARBUD_SN_RIGHT:
                return new SrcResponse(cmdId, status, R_SN_CHUNK, null, null, null, null, null,
                        null, null, null, null, null, null, null, null, parseSnChunk(status, p), null);
            default:
                return new SrcResponse(cmdId, status, R_RAW, null, null, null, null, null,
                        null, null, null, null, null, null, null, null, null, p);
        }
    }

    private static SrcFwVersion parseFwVersion(int status, byte[] p) {
        if (p == null || p.length < 4) return null;
        return new SrcFwVersion(status, u8(p[1]), u8(p[2]), u8(p[3]));
    }

    private static SrcCurrentSource parseCurrentSource(int status, byte[] p) {
        if (p == null || p.length < 2) return null;
        return new SrcCurrentSource(status, u8(p[1]));
    }

    private static SrcCapability parseCapability(int status, byte[] p) {
        if (p == null || p.length < 1) return null;
        int[] sources = new int[p.length - 1];
        for (int i = 1; i < p.length; i++) sources[i - 1] = u8(p[i]);
        return new SrcCapability(status, sources);
    }

    private static SrcDeviceVolume parseVolume(int status, byte[] p) {
        if (p == null || p.length < 2) return null;
        return new SrcDeviceVolume(status, u8(p[1]));
    }

    private static SrcPresetEqInfo parsePresetInfo(int status, byte[] p) {
        if (p == null || p.length < 4) return null;
        return new SrcPresetEqInfo(status, u8(p[1]), u8(p[2]), u8(p[3]));
    }

    private static SrcPeqConfig parsePeqConfig(int status, byte[] p) {
        if (p == null || p.length < 8) return null;
        return new SrcPeqConfig(status, u8(p[1]), u8(p[2]), u16le(p, 3), i16le(p, 5), u8(p[7]) != 0);
    }

    private static SrcPeqPoint parsePeqPoint(int status, byte[] p) {
        if (p == null || p.length < 9) return null;
        return new SrcPeqPoint(status, u8(p[1]), u16le(p, 2), i16le(p, 4), u16le(p, 6), u8(p[8]));
    }

    private static SrcPeqCommitResult parsePeqCommit(int status, byte[] p) {
        if (p == null || p.length < 5) return null;
        return new SrcPeqCommitResult(status, u16le(p, 1), u8(p[3]), u8(p[4]) != 0);
    }

    private static SrcMicGain parseMicGain(int status, byte[] p) {
        if (p == null || p.length < 9) return null;
        return new SrcMicGain(status, i16le(p, 1), i16le(p, 3), i16le(p, 5), i16le(p, 7));
    }

    private static SrcEarbudInfo parseEarbudInfo(int status, byte[] p) {
        if (p == null || p.length < 2) return null;
        return new SrcEarbudInfo(status, u8(p[1]));
    }

    private static SrcEarbudSnChunk parseSnChunk(int status, byte[] p) {
        if (p == null || p.length < 14) return null;
        int total = u8(p[1]);
        int offset = u8(p[2]);
        int chunkLen = u8(p[3]);
        if (total != 20 || (offset != 0 && offset != 10) || chunkLen != 10) return null;
        return new SrcEarbudSnChunk(status, total, offset, Arrays.copyOfRange(p, 4, 14));
    }

    // ---------- 统一通知（2.25.0c：所有类型化通知前导 1 字节 status） ----------
    public static final class SrcNotification {
        public final int notifId, statusCode, kind;
        public final int presetCurrent, presetPrevious, presetReason; // NOTIF_PRESET_EQ_CHANGED (0x86)
        public final int peqRevision, peqActivePreset;                // NOTIF_PEQ_COMMITTED (0x87)
        public final SrcMicGain micGain;                              // NOTIF_MIC_GAIN_CHANGED (0x88)
        public final byte[] payload;

        SrcNotification(int notifId, int statusCode, int kind,
                        int presetCurrent, int presetPrevious, int presetReason,
                        int peqRevision, int peqActivePreset, SrcMicGain micGain, byte[] payload) {
            this.notifId = notifId; this.statusCode = statusCode; this.kind = kind;
            this.presetCurrent = presetCurrent; this.presetPrevious = presetPrevious; this.presetReason = presetReason;
            this.peqRevision = peqRevision; this.peqActivePreset = peqActivePreset;
            this.micGain = micGain; this.payload = payload;
        }
    }

    /** 解析 2.25.0c 通知帧。帧头非法或已知通知长度不足时返回 null。 */
    public static SrcNotification parseNotification(byte[] frame) {
        if (!isFrame(frame)) return null;
        int notifId = u8(frame[2]);
        int len = u8(frame[3]);
        byte[] p = Arrays.copyOfRange(frame, HEADER_SIZE, HEADER_SIZE + len);
        int status = p.length > 0 ? normalizeStatus(u8(p[0])) : ST_UNKNOWN;
        switch (notifId) {
            case NOTIF_PRESET_EQ_CHANGED:
                if (p.length < 4) return null;
                return new SrcNotification(notifId, status, R_PRESET_CHANGE,
                        u8(p[1]), u8(p[2]), u8(p[3]), 0, 0, null, p);
            case NOTIF_PEQ_COMMITTED:
                if (p.length < 4) return null;
                return new SrcNotification(notifId, status, R_PEQ_COMMIT,
                        0, 0, 0, u16le(p, 1), u8(p[3]), null, p);
            case NOTIF_MIC_GAIN_CHANGED:
                if (p.length < 9) return null;
                return new SrcNotification(notifId, status, R_MIC_GAIN,
                        0, 0, 0, 0, 0,
                        new SrcMicGain(status, i16le(p, 1), i16le(p, 3), i16le(p, 5), i16le(p, 7)), p);
            default:
                return new SrcNotification(notifId, status, R_RAW,
                        0, 0, 0, 0, 0, null, p);
        }
    }

    public static String statusName(int st) {
        switch (normalizeStatus(st)) {
            case ST_OK: return "OK";
            case ST_FALSE: return "FALSE";
            case ST_DENIED_BY_MODE: return "DENIED_BY_MODE";
            case ST_SAME_SOURCE: return "SAME_SOURCE";
            case ST_REVISION_CONFLICT: return "REVISION_CONFLICT";
            case ST_READ_ONLY_PRESET: return "READ_ONLY_PRESET";
            case ST_INVALID_OFFSET: return "INVALID_OFFSET";
            case ST_STORAGE_ERROR: return "STORAGE_ERROR";
            case ST_INFO_UNAVAILABLE: return "INFO_UNAVAILABLE";
            default: return "UNKNOWN(" + st + ")";
        }
    }

    public static String sourceName(int id) {
        switch (id) {
            case SRC_BLUETOOTH: return "蓝牙";
            case SRC_USB_AUDIO: return "USB";
            case SRC_WIRELESS_2_4G: return "2.4G";
            case SRC_AUX_LINE_IN: return "AUX";
            case SRC_OPTICAL_SPDIF: return "光纤";
            case SRC_COAXIAL: return "同轴";
            case SRC_HDMI_ARC: return "HDMI ARC";
            case SRC_LOCAL_PLAYER: return "本地";
            case SRC_AUTO_SELECT: return "自动";
            case SRC_NO_SIGNAL: return "无信号";
            default: return "未知(" + id + ")";
        }
    }

    // ---------- 载荷编码辅助（供事务层复用） ----------
    public static byte[] concatPregain(int preGain) {
        if (preGain < -12800 || preGain >= 12800) throw new IllegalArgumentException("preGain range -12800..12799");
        return concat(new byte[]{(byte) USER_PEQ_PRESET}, i16leBytes(preGain));
    }

    public static byte[] concatPoint(int index, int freqHz, int gainRaw, int qRaw, int filterId) {
        if (index < 0 || index >= PEQ_POINT_COUNT) throw new IllegalArgumentException("pointIndex 0..31");
        if (freqHz < 20 || freqHz > 20000) throw new IllegalArgumentException("freq 20..20000");
        if (qRaw < 1 || qRaw > 0xFFFF) throw new IllegalArgumentException("q 1..65535");
        if (filterId < 0 || filterId > 7) throw new IllegalArgumentException("filter 0..7");
        return concat(new byte[]{(byte) index}, u16leBytes(freqHz), i16leBytes(gainRaw),
                u16leBytes(qRaw), new byte[]{(byte) filterId});
    }

    public static byte[] concatCommit(int action, int revision) {
        if (action < 0 || action > 2) throw new IllegalArgumentException("action 0..2");
        if (revision < 0 || revision > 0xFFFF) throw new IllegalArgumentException("revision 0..65535");
        return concat(new byte[]{(byte) action}, u16leBytes(revision));
    }

    public static byte[] concatMicGain(int micGainRaw) {
        if (micGainRaw < -1280 || micGainRaw > 1280) throw new IllegalArgumentException("micGain -1280..1280");
        return i16leBytes(micGainRaw);
    }
}
