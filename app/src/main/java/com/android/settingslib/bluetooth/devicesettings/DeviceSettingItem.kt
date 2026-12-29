package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class DeviceSettingItem(
    val settingId: Int,
    val packageName: String? = null,
    val className: String? = null,
    val intentAction: String? = null,
    val highlighted: Boolean = false,
    val preferenceKey: String? = null,
    val extras: Bundle? = null,
    val groupIndex: Int? = null,
    val isOptional: Boolean = false,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        val processedExtras = if (extras != null) Bundle(extras) else Bundle()
        if (groupIndex != null) {
            processedExtras.putInt(EXTRA_GROUP_INDEX, groupIndex)
        }
        processedExtras.putBoolean(EXTRA_IS_OPTIONAL, isOptional)
        dest.writeInt(settingId)
        dest.writeString(packageName)
        dest.writeString(className)
        dest.writeString(intentAction)
        dest.writeBoolean(highlighted)
        dest.writeString(preferenceKey)
        dest.writeBundle(processedExtras)
    }

    companion object {
        const val EXTRA_GROUP_INDEX = "groupIndex"
        const val EXTRA_IS_OPTIONAL = "isOptional"

        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingItem> =
            object : Parcelable.Creator<DeviceSettingItem> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingItem {
                    val settingId = parcel.readInt()
                    val packageName = parcel.readString()
                    val className = parcel.readString()
                    val intentAction = parcel.readString()
                    val highlighted = parcel.readBoolean()
                    val preferenceKey = parcel.readString()
                    val extras = parcel.readBundle(DeviceSettingItem::class.java.classLoader)
                    val groupIndex = if (extras != null && extras.containsKey(EXTRA_GROUP_INDEX)) {
                        extras.getInt(EXTRA_GROUP_INDEX)
                    } else {
                        null
                    }
                    val isOptional = extras?.getBoolean(EXTRA_IS_OPTIONAL, false) ?: false
                    return DeviceSettingItem(
                        settingId = settingId,
                        packageName = packageName,
                        className = className,
                        intentAction = intentAction,
                        highlighted = highlighted,
                        preferenceKey = preferenceKey,
                        extras = extras,
                        groupIndex = groupIndex,
                        isOptional = isOptional,
                    )
                }

                override fun newArray(size: Int): Array<DeviceSettingItem?> = arrayOfNulls(size)
            }
    }
}
