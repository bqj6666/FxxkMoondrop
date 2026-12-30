package com.android.settingslib.bluetooth.devicesettings

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

open class DeviceSettingPreference(
    val settingType: Int,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(settingType)
    }

    companion object {
        fun readFromParcel(parcel: Parcel): DeviceSettingPreference = when (parcel.readInt()) {
            DeviceSettingType.ACTION_SWITCH -> ActionSwitchPreference.readBody(parcel)
            DeviceSettingType.MULTI_TOGGLE -> MultiTogglePreference.readBody(parcel)
            else -> DeviceSettingPreference(DeviceSettingType.UNKNOWN)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingPreference> =
            object : Parcelable.Creator<DeviceSettingPreference> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingPreference =
                    readFromParcel(parcel)

                override fun newArray(size: Int): Array<DeviceSettingPreference?> =
                    arrayOfNulls(size)
            }
    }
}

class ActionSwitchPreference(
    val title: String,
    val summary: String? = null,
    val icon: Bitmap? = null,
    val action: DeviceSettingAction = DeviceSettingAction.EMPTY_ACTION,
    val hasSwitch: Boolean = false,
    val checked: Boolean = false,
    val isAllowedChangingState: Boolean = true,
    val extras: Bundle? = null,
) : DeviceSettingPreference(DeviceSettingType.ACTION_SWITCH) {
    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeString(title)
        dest.writeString(summary)
        dest.writeParcelable(icon, flags)
        action.writeToParcel(dest, flags)
        dest.writeBoolean(hasSwitch)
        dest.writeBoolean(checked)
        dest.writeBoolean(isAllowedChangingState)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        @Suppress("DEPRECATION")
        internal fun readBody(parcel: Parcel): ActionSwitchPreference {
            val title = parcel.readString() ?: ""
            val summary = parcel.readString()
            val icon = parcel.readParcelable<Bitmap>(Bitmap::class.java.classLoader)
            val action = DeviceSettingAction.readFromParcel(parcel)
            val hasSwitch = parcel.readBoolean()
            val checked = parcel.readBoolean()
            val allowed = parcel.readBoolean()
            val extras = parcel.readBundle(ActionSwitchPreference::class.java.classLoader)
            return ActionSwitchPreference(title, summary, icon, action, hasSwitch, checked, allowed, extras)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<ActionSwitchPreference> =
            object : Parcelable.Creator<ActionSwitchPreference> {
                override fun createFromParcel(parcel: Parcel): ActionSwitchPreference {
                    parcel.readInt()
                    return readBody(parcel)
                }

                override fun newArray(size: Int): Array<ActionSwitchPreference?> =
                    arrayOfNulls(size)
            }
    }
}

class MultiTogglePreference(
    val title: String,
    val toggleInfos: List<ToggleInfo>,
    val state: Int,
    val isActive: Boolean,
    val isAllowedChangingState: Boolean,
    val extras: Bundle? = null,
) : DeviceSettingPreference(DeviceSettingType.MULTI_TOGGLE) {
    init {
        require(state >= 0) { "state must be >= 0, got $state" }
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeString(title)
        dest.writeTypedList(toggleInfos, flags)
        dest.writeInt(state)
        dest.writeBoolean(isActive)
        dest.writeBoolean(isAllowedChangingState)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        internal fun readBody(parcel: Parcel): MultiTogglePreference {
            val title = parcel.readString() ?: ""
            val toggleInfos = ArrayList<ToggleInfo>()
            parcel.readTypedList(toggleInfos, ToggleInfo.CREATOR)
            val state = parcel.readInt()
            val isActive = parcel.readBoolean()
            val allowed = parcel.readBoolean()
            val extras = parcel.readBundle(MultiTogglePreference::class.java.classLoader)
            return MultiTogglePreference(title, toggleInfos, state, isActive, allowed, extras)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<MultiTogglePreference> =
            object : Parcelable.Creator<MultiTogglePreference> {
                override fun createFromParcel(parcel: Parcel): MultiTogglePreference {
                    parcel.readInt()
                    return readBody(parcel)
                }

                override fun newArray(size: Int): Array<MultiTogglePreference?> =
                    arrayOfNulls(size)
            }
    }
}
