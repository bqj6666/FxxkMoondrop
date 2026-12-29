package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class DeviceSettingsConfigServiceStatus(
    val success: Boolean,
    val extras: Bundle? = null,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeBoolean(success)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingsConfigServiceStatus> =
            object : Parcelable.Creator<DeviceSettingsConfigServiceStatus> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingsConfigServiceStatus {
                    val success = parcel.readBoolean()
                    val extras =
                        parcel.readBundle(DeviceSettingsConfigServiceStatus::class.java.classLoader)
                    return DeviceSettingsConfigServiceStatus(success, extras)
                }

                override fun newArray(size: Int): Array<DeviceSettingsConfigServiceStatus?> =
                    arrayOfNulls(size)
            }
    }
}
