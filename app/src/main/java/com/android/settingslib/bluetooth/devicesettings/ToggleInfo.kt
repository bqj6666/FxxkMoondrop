package com.android.settingslib.bluetooth.devicesettings

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

data class ToggleInfo(
    val label: String,
    val icon: Bitmap,
    val extras: Bundle? = null,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(label)
        dest.writeParcelable(icon, flags)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<ToggleInfo> = object : Parcelable.Creator<ToggleInfo> {
            @Suppress("DEPRECATION")
            override fun createFromParcel(parcel: Parcel): ToggleInfo {
                val label = parcel.readString() ?: ""
                val icon = parcel.readParcelable<Bitmap>(Bitmap::class.java.classLoader)
                    ?: throw IllegalStateException("Missing ToggleInfo icon")
                val extras = parcel.readBundle(ToggleInfo::class.java.classLoader)
                return ToggleInfo(label, icon, extras)
            }

            override fun newArray(size: Int): Array<ToggleInfo?> = arrayOfNulls(size)
        }
    }
}
