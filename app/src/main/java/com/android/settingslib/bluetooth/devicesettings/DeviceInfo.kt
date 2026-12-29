package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class DeviceInfo(
    val bluetoothAddress: String? = null,
    val extras: Bundle? = null,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(bluetoothAddress)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<DeviceInfo> = object : Parcelable.Creator<DeviceInfo> {
            override fun createFromParcel(parcel: Parcel): DeviceInfo {
                val addr = parcel.readString()
                val extras = parcel.readBundle(DeviceInfo::class.java.classLoader)
                return DeviceInfo(addr, extras)
            }

            override fun newArray(size: Int): Array<DeviceInfo?> = arrayOfNulls(size)
        }
    }
}
