package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class DeviceSettingsProviderServiceStatus(
    val enabled: Boolean,
    val extras: Bundle? = null,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeBoolean(enabled)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingsProviderServiceStatus> =
            object : Parcelable.Creator<DeviceSettingsProviderServiceStatus> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingsProviderServiceStatus {
                    val enabled = parcel.readBoolean()
                    val extras =
                        parcel.readBundle(DeviceSettingsProviderServiceStatus::class.java.classLoader)
                    return DeviceSettingsProviderServiceStatus(enabled, extras)
                }

                override fun newArray(size: Int): Array<DeviceSettingsProviderServiceStatus?> =
                    arrayOfNulls(size)
            }
    }
}
