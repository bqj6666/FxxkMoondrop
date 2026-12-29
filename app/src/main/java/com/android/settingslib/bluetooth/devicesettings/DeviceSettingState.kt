package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class DeviceSettingState(
    val settingId: Int,
    val extras: Bundle? = null,
    val preferenceState: DeviceSettingPreferenceState,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(settingId)
        dest.writeBundle(extras ?: Bundle.EMPTY)
        preferenceState.writeToParcel(dest, flags)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingState> =
            object : Parcelable.Creator<DeviceSettingState> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingState {
                    val settingId = parcel.readInt()
                    val extras = parcel.readBundle(DeviceSettingState::class.java.classLoader)
                    val preferenceState = DeviceSettingPreferenceState.readFromParcel(parcel)
                    return DeviceSettingState(settingId, extras, preferenceState)
                }

                override fun newArray(size: Int): Array<DeviceSettingState?> = arrayOfNulls(size)
            }
    }
}
