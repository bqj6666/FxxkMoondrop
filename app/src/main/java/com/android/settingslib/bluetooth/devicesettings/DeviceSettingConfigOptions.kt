package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class DeviceSettingConfigOptions(
    val options: Bundle? = null,
) : Parcelable {
    @Suppress("DEPRECATION")
    val optionalItems: List<DeviceSettingItem>?
        get() = options?.getParcelableArrayList(EXTRA_OPTIONAL_ITEMS)

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeBundle(options ?: Bundle.EMPTY)
    }

    companion object {
        const val EXTRA_OPTIONAL_ITEMS = "optionalItems"

        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingConfigOptions> =
            object : Parcelable.Creator<DeviceSettingConfigOptions> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingConfigOptions {
                    val bundle = parcel.readBundle(DeviceSettingConfigOptions::class.java.classLoader)
                    return DeviceSettingConfigOptions(bundle)
                }

                override fun newArray(size: Int): Array<DeviceSettingConfigOptions?> =
                    arrayOfNulls(size)
            }
    }
}
