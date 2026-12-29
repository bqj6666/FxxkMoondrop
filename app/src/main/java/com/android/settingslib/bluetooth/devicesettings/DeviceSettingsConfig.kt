package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class DeviceSettingsConfig(
    val mainContentItems: List<DeviceSettingItem>,
    val moreSettingsItems: List<DeviceSettingItem> = emptyList(),
    val moreSettingsHelpItem: DeviceSettingItem? = null,
    val extras: Bundle? = null,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeTypedList(mainContentItems)
        dest.writeTypedList(moreSettingsItems)
        dest.writeParcelable(moreSettingsHelpItem, flags)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingsConfig> =
            object : Parcelable.Creator<DeviceSettingsConfig> {
                @Suppress("DEPRECATION")
                override fun createFromParcel(parcel: Parcel): DeviceSettingsConfig {
                    val main = ArrayList<DeviceSettingItem>()
                    parcel.readTypedList(main, DeviceSettingItem.CREATOR)
                    val more = ArrayList<DeviceSettingItem>()
                    parcel.readTypedList(more, DeviceSettingItem.CREATOR)
                    val help = parcel.readParcelable<DeviceSettingItem>(
                        DeviceSettingItem::class.java.classLoader
                    )
                    val extras = parcel.readBundle(DeviceSettingsConfig::class.java.classLoader)
                    return DeviceSettingsConfig(main, more, help, extras)
                }

                override fun newArray(size: Int): Array<DeviceSettingsConfig?> = arrayOfNulls(size)
            }
    }
}
