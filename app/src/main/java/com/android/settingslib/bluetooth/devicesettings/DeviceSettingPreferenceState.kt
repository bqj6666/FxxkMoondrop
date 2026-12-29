package com.android.settingslib.bluetooth.devicesettings

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

open class DeviceSettingPreferenceState(
    val settingType: Int,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(settingType)
    }

    companion object {
        fun readFromParcel(parcel: Parcel): DeviceSettingPreferenceState =
            when (parcel.readInt()) {
                DeviceSettingType.ACTION_SWITCH -> ActionSwitchPreferenceState.readBody(parcel)
                DeviceSettingType.MULTI_TOGGLE -> MultiTogglePreferenceState.readBody(parcel)
                else -> DeviceSettingPreferenceState(DeviceSettingType.UNKNOWN)
            }

        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingPreferenceState> =
            object : Parcelable.Creator<DeviceSettingPreferenceState> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingPreferenceState =
                    readFromParcel(parcel)

                override fun newArray(size: Int): Array<DeviceSettingPreferenceState?> =
                    arrayOfNulls(size)
            }
    }
}

class ActionSwitchPreferenceState(
    val checked: Boolean,
    val extras: Bundle? = null,
) : DeviceSettingPreferenceState(DeviceSettingType.ACTION_SWITCH) {
    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeBoolean(checked)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        internal fun readBody(parcel: Parcel): ActionSwitchPreferenceState {
            val checked = parcel.readBoolean()
            val extras = parcel.readBundle(ActionSwitchPreferenceState::class.java.classLoader)
            return ActionSwitchPreferenceState(checked, extras)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<ActionSwitchPreferenceState> =
            object : Parcelable.Creator<ActionSwitchPreferenceState> {
                override fun createFromParcel(parcel: Parcel): ActionSwitchPreferenceState {
                    parcel.readInt()
                    return readBody(parcel)
                }

                override fun newArray(size: Int): Array<ActionSwitchPreferenceState?> =
                    arrayOfNulls(size)
            }
    }
}

class MultiTogglePreferenceState(
    val state: Int,
    val extras: Bundle? = null,
) : DeviceSettingPreferenceState(DeviceSettingType.MULTI_TOGGLE) {
    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeInt(state)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        internal fun readBody(parcel: Parcel): MultiTogglePreferenceState {
            val state = parcel.readInt()
            val extras = parcel.readBundle(MultiTogglePreferenceState::class.java.classLoader)
            return MultiTogglePreferenceState(state, extras)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<MultiTogglePreferenceState> =
            object : Parcelable.Creator<MultiTogglePreferenceState> {
                override fun createFromParcel(parcel: Parcel): MultiTogglePreferenceState {
                    parcel.readInt()
                    return readBody(parcel)
                }

                override fun newArray(size: Int): Array<MultiTogglePreferenceState?> =
                    arrayOfNulls(size)
            }
    }
}
