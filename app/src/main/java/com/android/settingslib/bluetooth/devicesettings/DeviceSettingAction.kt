package com.android.settingslib.bluetooth.devicesettings

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

open class DeviceSettingAction(
    val actionType: Int,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(actionType)
    }

    companion object {
        @JvmField
        val EMPTY_ACTION = DeviceSettingAction(DeviceSettingActionType.UNKNOWN)

        fun readFromParcel(parcel: Parcel): DeviceSettingAction = when (parcel.readInt()) {
            DeviceSettingActionType.INTENT -> DeviceSettingIntentAction.readBody(parcel)
            DeviceSettingActionType.PENDING_INTENT ->
                DeviceSettingPendingIntentAction.readBody(parcel)
            else -> EMPTY_ACTION
        }

        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingAction> =
            object : Parcelable.Creator<DeviceSettingAction> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingAction =
                    readFromParcel(parcel)

                override fun newArray(size: Int): Array<DeviceSettingAction?> = arrayOfNulls(size)
            }
    }
}

class DeviceSettingIntentAction(
    val intent: Intent,
    val extras: Bundle? = null,
) : DeviceSettingAction(DeviceSettingActionType.INTENT) {
    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeParcelable(intent, flags)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        @Suppress("DEPRECATION")
        internal fun readBody(parcel: Parcel): DeviceSettingIntentAction {
            val intent = parcel.readParcelable<Intent>(Intent::class.java.classLoader)
                ?: Intent()
            val extras = parcel.readBundle(DeviceSettingIntentAction::class.java.classLoader)
            return DeviceSettingIntentAction(intent, extras)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingIntentAction> =
            object : Parcelable.Creator<DeviceSettingIntentAction> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingIntentAction {
                    parcel.readInt()
                    return readBody(parcel)
                }

                override fun newArray(size: Int): Array<DeviceSettingIntentAction?> =
                    arrayOfNulls(size)
            }
    }
}

class DeviceSettingPendingIntentAction(
    val pendingIntent: PendingIntent,
    val extras: Bundle? = null,
) : DeviceSettingAction(DeviceSettingActionType.PENDING_INTENT) {
    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeParcelable(pendingIntent, flags)
        dest.writeBundle(extras ?: Bundle.EMPTY)
    }

    companion object {
        @Suppress("DEPRECATION")
        internal fun readBody(parcel: Parcel): DeviceSettingPendingIntentAction {
            val pendingIntent =
                parcel.readParcelable<PendingIntent>(PendingIntent::class.java.classLoader)
                    ?: throw IllegalStateException("Missing PendingIntent")
            val extras =
                parcel.readBundle(DeviceSettingPendingIntentAction::class.java.classLoader)
            return DeviceSettingPendingIntentAction(pendingIntent, extras)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<DeviceSettingPendingIntentAction> =
            object : Parcelable.Creator<DeviceSettingPendingIntentAction> {
                override fun createFromParcel(parcel: Parcel): DeviceSettingPendingIntentAction {
                    parcel.readInt()
                    return readBody(parcel)
                }

                override fun newArray(size: Int): Array<DeviceSettingPendingIntentAction?> =
                    arrayOfNulls(size)
            }
    }
}
