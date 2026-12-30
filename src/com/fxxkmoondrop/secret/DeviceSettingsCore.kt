package com.fxxkmoondrop.secret

import com.android.settingslib.bluetooth.devicesettings.DeviceSettingId
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingItem
import com.android.settingslib.bluetooth.devicesettings.DeviceSettingsConfig

/**
 * Pure Kotlin core logic for Android 16/17 native DeviceSettings AIDL integration.
 * Kept free of Android runtime singletons so all mapping, ordering, and anti-oscillation
 * invariants can be verified directly on the JVM.
 */
object DeviceSettingsCore {
    const val ACTION_DEVICE_SETTINGS_CONFIG =
        "com.fxxkmoondrop.secret.action.DEVICE_SETTINGS_CONFIG"
    const val ACTION_DEVICE_SETTINGS_PROVIDER =
        "com.fxxkmoondrop.secret.action.DEVICE_SETTINGS_PROVIDER"

    const val SETTING_ID_CUSTOM_PANEL = 10000
    const val SETTING_ID_OPEN_APP = 10001

    const val KEY_META_PACKAGE = "DEVICE_SETTINGS_CONFIG_PACKAGE_NAME"
    const val KEY_META_CLASS = "DEVICE_SETTINGS_CONFIG_CLASS"
    const val KEY_META_ACTION = "DEVICE_SETTINGS_CONFIG_ACTION"

    const val PREF_KEY_NATIVE_ANC = "DEVICE_SETTING_1001"
    const val PREF_KEY_NATIVE_ANC_WRAPPER = "DEVICE_SETTING_CHAINED_WRAPPER_1001"
    const val PREF_KEY_CUSTOM_GROUP = "GENERATED_CATEGORY_$SETTING_ID_CUSTOM_PANEL"
    const val PREF_KEY_NATIVE_OPEN_APP = "DEVICE_SETTING_$SETTING_ID_OPEN_APP"
    const val PREF_KEY_NATIVE_OPEN_APP_WRAPPER = "DEVICE_SETTING_CHAINED_WRAPPER_$SETTING_ID_OPEN_APP"

    private val CORE_MODE_PRIORITY = intArrayOf(1, 0, 2, 4, 3, 5)

    fun isConfigMetadataKey(fieldKey: String?): Boolean =
        fieldKey == KEY_META_PACKAGE || fieldKey == KEY_META_CLASS || fieldKey == KEY_META_ACTION

    fun resolveMetadataField(
        fieldKey: String,
        isMoondrop: Boolean,
        officialEnabled: Boolean,
        selfDrawPanel: Boolean,
        isSystemUi: Boolean,
    ): String? {
        if (!isMoondrop || !officialEnabled) return null
        if (!isSystemUi && selfDrawPanel) return null
        return when (fieldKey) {
            KEY_META_PACKAGE -> HookIpc.APP
            KEY_META_CLASS -> DeviceSettingsConfigService::class.java.name
            KEY_META_ACTION -> ACTION_DEVICE_SETTINGS_CONFIG
            else -> null
        }
    }

    fun shouldServeConfig(
        officialEnabled: Boolean,
        selfDrawPanel: Boolean,
        isSettingsCaller: Boolean,
    ): Boolean {
        if (!officialEnabled) return false
        if (isSettingsCaller && selfDrawPanel) return false
        return true
    }

    fun matchesDeviceAddress(
        requestedAddr: String?,
        connectedAddr: String?,
        requestedName: String? = null,
        connectedName: String? = null,
    ): Boolean {
        if (connectedAddr.isNullOrBlank()) return false
        if (requestedAddr.isNullOrBlank()) return true
        val normReq = requestedAddr.trim()
        val normConn = connectedAddr.trim()
        if (normReq.equals(normConn, ignoreCase = true)) return true
        if (!requestedName.isNullOrBlank() && !connectedName.isNullOrBlank() &&
            requestedName.trim().equals(connectedName.trim(), ignoreCase = true)
        ) {
            return true
        }
        if ((requestedName.isNullOrBlank() || connectedName.isNullOrBlank()) &&
            normReq.length >= 12 && normConn.length >= 12 &&
            normReq.substring(0, 12).equals(normConn.substring(0, 12), ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    fun buildConfig(
        appPackage: String,
        providerClassName: String,
        isSystemUi: Boolean,
    ): DeviceSettingsConfig {
        if (isSystemUi) {
            return DeviceSettingsConfig(
                mainContentItems = listOf(
                    DeviceSettingItem(
                        settingId = DeviceSettingId.ANC,
                        packageName = appPackage,
                        className = providerClassName,
                        intentAction = ACTION_DEVICE_SETTINGS_PROVIDER,
                        preferenceKey = null,
                        highlighted = false,
                        isOptional = false,
                    )
                ),
                moreSettingsItems = emptyList(),
                moreSettingsHelpItem = null,
                extras = null,
            )
        }

        fun builtIn(
            settingId: Int,
            preferenceKey: String,
            groupIndex: Int? = null,
        ) = DeviceSettingItem(
            settingId = settingId,
            packageName = null,
            className = null,
            intentAction = null,
            highlighted = false,
            preferenceKey = preferenceKey,
            groupIndex = groupIndex,
            isOptional = false,
        )

        val items = listOf(
            builtIn(DeviceSettingId.HEADER, "bluetooth_details_banner"),
            builtIn(DeviceSettingId.GENERAL_BLUETOOTH_DEVICE_HEADER, "general_bluetooth_device_header"),
            builtIn(DeviceSettingId.ADVANCED_HEADER, "advanced_bluetooth_device_header"),
            builtIn(DeviceSettingId.LE_AUDIO_HEADER, "le_audio_bluetooth_device_header"),
            builtIn(DeviceSettingId.HEARING_AID_PAIR_OTHER_BUTTON, "hearing_aid_pair_other_button"),
            builtIn(DeviceSettingId.HEARING_AID_SPACE_LAYOUT, "hearing_aid_space_layout"),
            builtIn(DeviceSettingId.ACTION_BUTTONS, "action_buttons"),
            DeviceSettingItem(
                settingId = DeviceSettingId.ANC,
                packageName = appPackage,
                className = providerClassName,
                intentAction = ACTION_DEVICE_SETTINGS_PROVIDER,
                preferenceKey = null,
                highlighted = false,
                groupIndex = null,
                isOptional = false,
            ),
            builtIn(SETTING_ID_CUSTOM_PANEL, DeviceDetailsPanel.KEY, groupIndex = 0),
            DeviceSettingItem(
                settingId = SETTING_ID_OPEN_APP,
                packageName = appPackage,
                className = providerClassName,
                intentAction = ACTION_DEVICE_SETTINGS_PROVIDER,
                preferenceKey = null,
                highlighted = false,
                groupIndex = 0,
                isOptional = false,
            ),
            builtIn(DeviceSettingId.DEVICE_STYLUS, "device_stylus", groupIndex = 1),
            builtIn(DeviceSettingId.UNKNOWN, "audio_sharing_control", groupIndex = 1),
            builtIn(DeviceSettingId.BLUETOOTH_DEVICE_SLICE_CATEGORY, "bt_device_slice_category"),
            builtIn(DeviceSettingId.DEVICE_COMPANION_APPS, "device_companion_apps"),
            builtIn(DeviceSettingId.HEARING_DEVICE_GROUP, "hearing_device_group"),
            builtIn(DeviceSettingId.BLUETOOTH_AUDIO_DEVICE_TYPE_GROUP, "bluetooth_audio_device_type_group", groupIndex = 1),
            builtIn(DeviceSettingId.SPATIAL_AUDIO_GROUP, "spatial_audio_group", groupIndex = 1),
            builtIn(DeviceSettingId.BLUETOOTH_PROFILES, "bluetooth_profiles", groupIndex = 1),
            builtIn(DeviceSettingId.BLUETOOTH_EXTRA_OPTIONS, "bt_extra_options", groupIndex = 1),
            builtIn(DeviceSettingId.BLUETOOTH_RELATED_TOOLS, "bluetooth_related_tools"),
            builtIn(DeviceSettingId.DATA_SYNC_GROUP, "data_sync_group", groupIndex = 1),
            builtIn(DeviceSettingId.KEYBOARD_SETTINGS, "keyboard_settings", groupIndex = 1),
            builtIn(DeviceSettingId.GAME_CONTROLLER_SETTINGS, "game_controller_settings", groupIndex = 1),
            builtIn(DeviceSettingId.DEVICE_DETAILS_FOOTER, "device_details_footer"),
        )

        return DeviceSettingsConfig(
            mainContentItems = items,
            moreSettingsItems = emptyList(),
            moreSettingsHelpItem = null,
            extras = null,
        )
    }

    fun resolveExposedAncModes(
        modes: IntArray,
        showWind: Boolean,
        deviceName: String?,
        ready: Boolean,
    ): List<Int> {
        val rawModes = when {
            modes.isNotEmpty() -> modes
            !ready -> AncProfileLib.supportedUiModes(deviceName) ?: intArrayOf(1, 0, 2)
            else -> IntArray(0)
        }
        if (rawModes.isEmpty()) return emptyList()
        val filtered = AncProfileLib.ANC_UI_ORDER.filter { mode ->
            (mode != 3 || showWind) && rawModes.contains(mode)
        }
        if (filtered.size < 2) return emptyList()
        if (filtered.size <= 4) return filtered
        val keep = CORE_MODE_PRIORITY.filter { it in filtered }.take(4).toSet()
        return filtered.filter { it in keep }
    }

    data class AncToggleModel(
        val exposedModes: List<Int>,
        val stateIndex: Int,
        val isActive: Boolean,
        val isAllowedChangingState: Boolean,
    )

    fun buildAncToggleModel(
        connected: Boolean,
        ready: Boolean,
        ancMode: Int,
        modes: IntArray,
        showWind: Boolean,
        deviceName: String?,
    ): AncToggleModel? {
        if (!connected && !ready) return null
        val exposed = resolveExposedAncModes(modes, showWind, deviceName, ready)
        if (exposed.size < 2) return null
        if (!ready) {
            return AncToggleModel(
                exposedModes = exposed,
                stateIndex = 0,
                isActive = false,
                isAllowedChangingState = false,
            )
        }
        val idx = exposed.indexOf(ancMode)
        return AncToggleModel(
            exposedModes = exposed,
            stateIndex = if (idx >= 0) idx else 0,
            isActive = idx >= 0,
            isAllowedChangingState = true,
        )
    }

    fun renderSignature(
        isSystemUi: Boolean,
        ancTitle: String,
        model: AncToggleModel?,
        toggleLabels: List<String>,
        openAppTitle: String?,
        openAppSummary: String?,
        isTarget: Boolean = true,
    ): String {
        val prefix = if (isSystemUi) "sysui" else "settings"
        val openStr = if (isSystemUi || !isTarget) "" else "|open|${openAppTitle.orEmpty()}|${openAppSummary.orEmpty()}"
        if (model == null) return "$prefix|empty$openStr"
        val modesStr = model.exposedModes.joinToString(",")
        val labelsStr = toggleLabels.joinToString("|")
        return "$prefix|$ancTitle|$modesStr|${model.stateIndex}|${model.isActive}|${model.isAllowedChangingState}|$labelsStr$openStr"
    }

    sealed class GuardResult {
        abstract val allowed: Boolean

        data object Accept : GuardResult() {
            override val allowed: Boolean = true
        }

        data class Reject(val reason: String) : GuardResult() {
            override val allowed: Boolean = false
        }
    }

    data class SwitchPushState(
        val prevChecked: Boolean? = null,
        val lastChecked: Boolean? = null,
        val wasPresent: Boolean = false,
        val justInserted: Boolean = false,
        val lastPushMs: Long = Long.MIN_VALUE,
    )

    class UpdateGuard(
        private val registerSettleMs: Long = 350L,
        private val bounceWindowMs: Long = 500L,
        private val oscillationWindowMs: Long = 2_000L,
        private val oscillationThreshold: Int = 4,
        private val oscillationCooldownMs: Long = 2_500L,
    ) {
        private var lastRegisterPushMs: Long = Long.MIN_VALUE
        private var prevAncMode: Int? = null
        private var lastAncMode: Int? = null
        private var lastAncPushMs: Long = Long.MIN_VALUE
        private var cooldownUntilMs: Long = Long.MIN_VALUE
        private val recentTransitions = ArrayDeque<Long>()
        private val switchStates = HashMap<Int, SwitchPushState>()

        @Synchronized
        fun onPushAnc(ancMode: Int?, force: Boolean, nowMs: Long) {
            if (force) {
                lastRegisterPushMs = nowMs
            }
            if (ancMode != null && ancMode >= 0) {
                // Preserve prevAncMode when the same mode is pushed to multiple listeners (Settings + SystemUI).
                if (lastAncMode != null && lastAncMode != ancMode) {
                    prevAncMode = lastAncMode
                }
                lastAncMode = ancMode
                lastAncPushMs = nowMs
            }
        }

        @Synchronized
        fun onSwitchPush(settingId: Int, present: Boolean, checked: Boolean?, nowMs: Long) {
            val prev = switchStates[settingId]
            if (!present) {
                if (prev != null && prev.wasPresent) {
                    switchStates[settingId] = prev.copy(
                        wasPresent = false,
                        justInserted = false,
                        lastPushMs = nowMs,
                    )
                }
                return
            }
            val justInserted = when {
                prev == null || !prev.wasPresent -> true
                prev.justInserted && prev.lastPushMs != Long.MIN_VALUE && (nowMs - prev.lastPushMs) in 0 until bounceWindowMs -> true
                else -> false
            }
            val newPrevChecked = if (prev != null && prev.lastChecked != checked) {
                prev.lastChecked
            } else {
                prev?.prevChecked
            }
            switchStates[settingId] = SwitchPushState(
                prevChecked = newPrevChecked,
                lastChecked = checked,
                wasPresent = true,
                justInserted = justInserted,
                lastPushMs = nowMs,
            )
        }

        @Synchronized
        fun checkAncUpdate(
            requestedUiMode: Int,
            liveAncUiMode: Int,
            ready: Boolean,
            ancSupported: Boolean,
            nowMs: Long,
        ): GuardResult {
            if (!ready || !ancSupported) return GuardResult.Reject("not_ready")
            if (requestedUiMode == liveAncUiMode) {
                return GuardResult.Reject("already_in_mode")
            }
            if (cooldownUntilMs != Long.MIN_VALUE && nowMs < cooldownUntilMs) {
                return GuardResult.Reject("oscillation_cooldown")
            }
            if (lastRegisterPushMs != Long.MIN_VALUE && (nowMs - lastRegisterPushMs) in 0 until registerSettleMs) {
                return GuardResult.Reject("register_settle")
            }
            if (lastAncPushMs != Long.MIN_VALUE && (nowMs - lastAncPushMs) in 0 until bounceWindowMs) {
                if (requestedUiMode == lastAncMode && requestedUiMode != liveAncUiMode) {
                    return GuardResult.Reject("push_echo")
                }
                if (prevAncMode != null && requestedUiMode == prevAncMode && requestedUiMode != lastAncMode) {
                    return GuardResult.Reject("post_push_bounce")
                }
            }
            return recordAndCheckOscillation(nowMs)
        }

        @Synchronized
        fun checkSwitchUpdate(
            settingId: Int,
            requestedChecked: Boolean,
            liveChecked: Boolean,
            ready: Boolean,
            nowMs: Long,
        ): GuardResult {
            if (!ready) return GuardResult.Reject("not_ready")
            if (requestedChecked == liveChecked) return GuardResult.Reject("no_op")
            if (lastRegisterPushMs != Long.MIN_VALUE && (nowMs - lastRegisterPushMs) in 0 until registerSettleMs) {
                return GuardResult.Reject("register_settle")
            }
            val st = switchStates[settingId]
            if (st != null && st.lastPushMs != Long.MIN_VALUE && (nowMs - st.lastPushMs) in 0 until bounceWindowMs) {
                if (st.justInserted) return GuardResult.Reject("just_inserted")
                if (!st.wasPresent) return GuardResult.Reject("just_toggled_presence")
                if (st.prevChecked != null &&
                    requestedChecked == st.prevChecked &&
                    requestedChecked != st.lastChecked
                ) {
                    return GuardResult.Reject("ambient_voice_rebind")
                }
            }
            return recordAndCheckOscillation(nowMs)
        }

        private fun recordAndCheckOscillation(nowMs: Long): GuardResult {
            if (cooldownUntilMs != Long.MIN_VALUE && nowMs < cooldownUntilMs) {
                return GuardResult.Reject("oscillation_cooldown")
            }
            pruneOld(recentTransitions, nowMs, oscillationWindowMs)
            recentTransitions.addLast(nowMs)
            if (recentTransitions.size >= oscillationThreshold) {
                cooldownUntilMs = nowMs + oscillationCooldownMs
                recentTransitions.clear()
                return GuardResult.Reject("oscillation_tripped")
            }
            return GuardResult.Accept
        }

        @Synchronized
        fun reset() {
            lastRegisterPushMs = Long.MIN_VALUE
            prevAncMode = null
            lastAncMode = null
            lastAncPushMs = Long.MIN_VALUE
            cooldownUntilMs = Long.MIN_VALUE
            recentTransitions.clear()
            switchStates.clear()
        }
    }

    class AncIpcGuard(
        private val windowMs: Long = 1_500L,
        private val maxTransitions: Int = 4,
        private val cooldownMs: Long = 2_000L,
    ) {
        private var lastMode: Int = -1
        private var cooldownUntilMs: Long = Long.MIN_VALUE
        private val transitions = ArrayDeque<Long>()

        @Synchronized
        fun check(mode: Int, nowMs: Long): GuardResult {
            if (cooldownUntilMs != Long.MIN_VALUE && nowMs < cooldownUntilMs) {
                return GuardResult.Reject("ipc_cooldown")
            }
            if (lastMode != -1 && mode != lastMode) {
                pruneOld(transitions, nowMs, windowMs)
                transitions.addLast(nowMs)
                if (transitions.size >= maxTransitions) {
                    cooldownUntilMs = nowMs + cooldownMs
                    transitions.clear()
                    lastMode = mode
                    return GuardResult.Reject("ipc_oscillation_tripped")
                }
            }
            lastMode = mode
            return GuardResult.Accept
        }

        @Synchronized
        fun reset() {
            lastMode = -1
            cooldownUntilMs = Long.MIN_VALUE
            transitions.clear()
        }
    }

    private fun pruneOld(queue: ArrayDeque<Long>, nowMs: Long, windowMs: Long) {
        while (queue.isNotEmpty()) {
            val age = nowMs - queue.first()
            if (age < 0 || age > windowMs) {
                queue.removeFirst()
            } else {
                break
            }
        }
    }
}
