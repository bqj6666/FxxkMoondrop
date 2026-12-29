package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class DeviceSetting(
    val settingId: Int,
    val extras: Bundle? = null,
    val preference: DeviceSettingPreference,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(settingId)
        dest.writeBundle(extras ?: Bundle.EMPTY)
        preference.writeToParcel(dest, flags)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSetting> =
            object : Parcelable.Creator<DeviceSetting> {
                override fun createFromParcel(parcel: Parcel): DeviceSetting {
                    val settingId = parcel.readInt()
                    val extras = parcel.readBundle(DeviceSetting::class.java.classLoader)
                    val preference = DeviceSettingPreference.readFromParcel(parcel)
                    return DeviceSetting(settingId, extras, preference)
                }

                override fun newArray(size: Int): Array<DeviceSetting?> = arrayOfNulls(size)
            }
    }
}
