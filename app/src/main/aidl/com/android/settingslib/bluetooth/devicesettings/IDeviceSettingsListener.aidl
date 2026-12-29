package com.android.settingslib.bluetooth.devicesettings;

import com.android.settingslib.bluetooth.devicesettings.DeviceSetting;

interface IDeviceSettingsListener {
    oneway void onDeviceSettingsChanged(in List<DeviceSetting> settings) = 0;
}
