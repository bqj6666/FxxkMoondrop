package com.fxxkmoondrop.secret

import java.util.UUID

/**
 * GAIA V3 协议常量定义（alpha2.27 从 GaiaBleClient companion 提取）。
 * 所有常量原先散落在 GaiaBleClient.companion 内，现集中管理便于维护。
 */
object GaiaConstants {
    const val TAG = "GaiaBleClient"
    const val PKG_GMS = "com.google.android.gms"
    const val GATT_PENDING_TIMEOUT_MS = 12000L

    /**
     * 缓存 LE 地址的最大连续尝试次数。
     *
     * 超过即判定该地址不再成立（耳机换过 LE 地址）并淘汰，改为尝试其它候选或重新发现。
     * 取 3 是因为轮询周期 5 秒 —— 约 15 秒仍连不上就不再值得继续在它上面耗。
     */
    const val CACHED_LE_MAX_TRIES = 3
    const val SCAN_DURATION_MS = 8000L

    // GATT Service / Characteristic UUIDs
    val UUID_SERVICE = UUID.fromString("00001100-d102-11e1-9b23-00025b00a5a5")
    val UUID_COMMAND = UUID.fromString("00001101-d102-11e1-9b23-00025b00a5a5")
    val UUID_RESPONSE = UUID.fromString("00001102-d102-11e1-9b23-00025b00a5a5")
    val UUID_DATA = UUID.fromString("00001103-d102-11e1-9b23-00025b00a5a5")
    val UUID_CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // GAIA vendor & feature IDs
    const val GAIA_VENDOR = 0x1D
    const val FEATURE_BASIC = 0x00
    const val FEATURE_BATTERY = 0x0D
    const val FEATURE_ANC_V2 = 0x20
    const val FEATURE_ANC_V1 = 0x02
    const val F_AUDIO_CURATION = 0x08

    // Command IDs
    const val CMD_AC_GET_MODE = 0x03
    const val CMD_AC_SET_MODE = 0x04
    const val CMD_AC_GET_SWITCH_CONF = 0x29
    const val CMD_AC_SET_SWITCH_CONF = 0x2A
    const val TYPE_COMMAND = 0
    const val TYPE_NOTIFICATION = 1
    const val TYPE_RESPONSE = 2
    const val CMD_GET_BATTERY_LEVELS = 0x01
    const val CMD_GET_CURRENT_MODE = 0x03
    const val CMD_SET_CURRENT_MODE = 0x04
    const val CMD_GET_GAIA_VERSION = 0x00         // alpha2.41.4: BASIC cmd0（Space Travel 2 等设备回此命令）
    const val CMD_GET_SUPPORTED_FEATURES = 0x01
    const val CMD_REGISTER_NOTIFICATION = 0x07
    const val CMD_GET_VARIANT = 0x04
    const val CMD_GET_APP_VERSION = 0x05
    const val CMD_ANC1_GET_ANC_STATE = 0x01
    const val CMD_ANC1_SET_ANC_STATE = 0x02

    // alpha2.31: 扩展功能 feature & command IDs
    const val FEATURE_DAC_GAIN = 0x0F          // 15
    const val FEATURE_CODEC_TYPE = 0x10        // 16 (QTILFeature.CODEC_TYPE)
    const val FEATURE_SPATIAL_AUDIO = 0x12     // 18
    const val FEATURE_LED = 0x13               // 19
    const val CMD_DAC_GET_GAIN = 0x01
    const val CMD_DAC_SET_GAIN = 0x02
    // V3CodecPlugin$COMMANDS: GET=1/2/5, SET=3/4/6
    const val CMD_CODEC_GET_LC3_STATE = 0x01
    const val CMD_CODEC_GET_LDAC_STATE = 0x02
    const val CMD_CODEC_SET_LC3_STATE = 0x03
    const val CMD_CODEC_SET_LDAC_STATE = 0x04
    const val CMD_CODEC_GET_LHDC_STATE = 0x05
    const val CMD_CODEC_SET_LHDC_STATE = 0x06
    const val CMD_SPATIAL_GET_STATE = 0x01
    const val CMD_SPATIAL_SET_STATE = 0x02
    const val CMD_SPATIAL_GET_HEAD_TRACKING = 0x03
    const val CMD_SPATIAL_SET_HEAD_TRACKING = 0x04
    const val CMD_LED_GET_STATE = 0x01
    const val CMD_LED_SET_STATE = 0x02

    // Dual-device connection (ONEBRINGTWO = 20 / 0x14, BT_ADDRESS = 21 / 0x15, HANDSET_SERVICE = 7)
    const val FEATURE_HANDSET_SERVICE = 0x07   // 7
    const val FEATURE_ONEBRINGTWO = 0x14       // 20
    const val FEATURE_BT_ADDRESS = 0x15        // 21
    const val CMD_OBT_GET_STATE = 0x01
    const val CMD_OBT_SET_STATE = 0x02
    const val CMD_OBT_GET_TIMEOUT = 0x03
    const val CMD_OBT_SET_TIMEOUT = 0x04
    const val CMD_OBT_GET_CURRENT_DEVICE = 0x05
    const val CMD_OBT_GET_CURRENT_DEVICE_NEXT = 0x06
    const val CMD_OBT_DISCONNECT_DEVICE = 0x07

    // VOICE (14 / 0x0E) — official V3VoicePlugin prompt tone config
    const val FEATURE_VOICE = 0x0E             // 14
    const val CMD_VOICE_GET_CONF = 0x01
    const val CMD_VOICE_SET_CONF = 0x02

    // TOUCHV2 (22 / 0x16), TOUCHV3 (26 / 0x1A), TOUCHV4 (31 / 0x1F)
    const val FEATURE_TOUCHV2 = 0x16           // 22
    const val FEATURE_TOUCHV3 = 0x1A           // 26
    const val FEATURE_TOUCHV4 = 0x1F           // 31
    const val FEATURE_ANC_V3 = 0x21            // 33
    const val FEATURE_FIND_EARBUD = 0x22       // 34
    const val FEATURE_DUAL_MIC_ENC = 0x23      // 35

    const val CMD_DMIC_GET_STATE = 0x01
    const val CMD_DMIC_SET_STATE = 0x02

    const val CMD_FIND_RING = 0x01
    const val CMD_FIND_STOP = 0x02
    const val FIND_TARGET_LEFT = 0x00
    const val FIND_TARGET_RIGHT = 0x01
    const val FIND_TARGET_BOTH = 0x02

    const val CMD_ANC3_NOTIFY_ANTI_WIND = 0x01
    const val CMD_ANC3_NOTIFY_SWITCH_CONF = 0x02
    const val CMD_ANC3_GET_CURRENT_MODE = 0x03
    const val CMD_ANC3_SET_CURRENT_MODE = 0x04
    const val CMD_ANC3_GET_ANTI_WIND = 0x05
    const val CMD_ANC3_SET_ANTI_WIND = 0x06
    const val CMD_ANC3_GET_SWITCH_CONF = 0x29
    const val CMD_ANC3_SET_SWITCH_CONF = 0x2A

    const val CMD_TOUCH2_GET_DEFAULT_ACTION = 0x01
    const val CMD_TOUCH2_GET_CURRENT_ACTION = 0x02
    const val CMD_TOUCH2_SET_CURRENT_ACTION = 0x03

    const val CMD_TOUCH3_GET_DEFAULT_ACTION = 0x01
    const val CMD_TOUCH3_GET_CURRENT_ACTION = 0x02
    const val CMD_TOUCH3_SET_CURRENT_ACTION = 0x03

    const val CMD_TOUCH4_GET_KNOCK_STATE = 0x01
    const val CMD_TOUCH4_SET_KNOCK_STATE = 0x02
    const val CMD_TOUCH4_DEFAULT_ACTION = 0x03
    const val CMD_TOUCH4_GET_CURRENT_ACTION = 0x04
    const val CMD_TOUCH4_SET_CURRENT_ACTION = 0x05

    // Battery IDs
    const val BATTERY_LEFT = 1
    const val BATTERY_RIGHT = 2
    const val BATTERY_CASE = 3

    // Broadcast actions
    const val ACTION_LE_ADDR_FOUND = "com.fxxkmoondrop.secret.ACTION_LE_ADDR_FOUND"
    const val ACTION_REQ_LE_SCAN = "com.fxxkmoondrop.secret.ACTION_REQ_LE_SCAN"
    const val EXTRA_LE_ADDR = "addr"
}
