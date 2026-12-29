package com.android.settingslib.bluetooth.devicesettings

object DeviceSettingId {
    const val UNKNOWN = 0
    const val HEADER = 1
    const val ADVANCED_HEADER = 2
    const val LE_AUDIO_HEADER = 3
    const val HEARING_AID_PAIR_OTHER_BUTTON = 4
    const val HEARING_AID_SPACE_LAYOUT = 5
    const val ACTION_BUTTONS = 6
    const val DEVICE_STYLUS = 7
    const val BLUETOOTH_EXTRA_CONTROL = 8
    const val BLUETOOTH_DEVICE_SLICE_CATEGORY = 9
    const val DEVICE_COMPANION_APPS = 10
    const val HEARING_DEVICE_GROUP = 11
    const val BLUETOOTH_AUDIO_DEVICE_TYPE_GROUP = 12
    const val SPATIAL_AUDIO_GROUP = 13
    const val BLUETOOTH_PROFILES = 14
    const val BLUETOOTH_EXTRA_OPTIONS = 15
    const val BLUETOOTH_RELATED_TOOLS = 16
    const val DATA_SYNC_GROUP = 17
    const val KEYBOARD_SETTINGS = 18
    const val DEVICE_DETAILS_FOOTER = 19
    const val GENERAL_BLUETOOTH_DEVICE_HEADER = 22
    const val GAME_CONTROLLER_SETTINGS = 24
    const val ANC = 1001
}

object DeviceSettingType {
    const val UNKNOWN = 0
    const val ACTION_SWITCH = 1
    const val MULTI_TOGGLE = 2
}

object DeviceSettingActionType {
    const val UNKNOWN = 0
    const val INTENT = 1
    const val PENDING_INTENT = 2
}
