package com.android.settingslib.bluetooth.devicesettings;

import com.android.settingslib.bluetooth.devicesettings.DeviceInfo;
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingState;
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingsProviderServiceStatus;
import com.android.settingslib.bluetooth.devicesettings.IDeviceSettingsListener;

interface IDeviceSettingsProviderService {
    DeviceSettingsProviderServiceStatus getServiceStatus();
    oneway void registerDeviceSettingsListener(in DeviceInfo device, in IDeviceSettingsListener callback);
    oneway void unregisterDeviceSettingsListener(in DeviceInfo device, in IDeviceSettingsListener callback);
    oneway void updateDeviceSettings(in DeviceInfo device, in DeviceSettingState params);
}
