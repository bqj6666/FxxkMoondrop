package com.fxxkmoondrop.secret

import com.android.settingslib.bluetooth.devicesettings.DeviceSettingId
import com.android.settingslib.bluetooth.devicesettings.MultiTogglePreference
import org.junit.Assert.*
import org.junit.Test

class DeviceSettingsCoreTest {

    @Test
    fun `resolveMetadataField respects brand, toggles, SystemUI override, and irrelevant keys`() {
        val pkgKey = "DEVICE_SETTINGS_CONFIG_PACKAGE_NAME"
        val clsKey = "DEVICE_SETTINGS_CONFIG_CLASS"
        val actKey = "DEVICE_SETTINGS_CONFIG_ACTION"

        assertNull(DeviceSettingsCore.resolveMetadataField(pkgKey, isMoondrop = false, officialEnabled = true, selfDrawPanel = false, isSystemUi = false))
        assertNull(DeviceSettingsCore.resolveMetadataField(pkgKey, isMoondrop = true, officialEnabled = false, selfDrawPanel = false, isSystemUi = false))
        assertNull(DeviceSettingsCore.resolveMetadataField(pkgKey, isMoondrop = true, officialEnabled = true, selfDrawPanel = true, isSystemUi = false))
        assertNull(DeviceSettingsCore.resolveMetadataField("HEARABLE_CONTROL_SLICE_WITH_WIDTH", isMoondrop = true, officialEnabled = true, selfDrawPanel = false, isSystemUi = false))

        assertEquals(HookIpc.APP, DeviceSettingsCore.resolveMetadataField(pkgKey, isMoondrop = true, officialEnabled = true, selfDrawPanel = false, isSystemUi = false))
        assertEquals(DeviceSettingsConfigService::class.java.name, DeviceSettingsCore.resolveMetadataField(clsKey, isMoondrop = true, officialEnabled = true, selfDrawPanel = false, isSystemUi = false))
        assertEquals(DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG, DeviceSettingsCore.resolveMetadataField(actKey, isMoondrop = true, officialEnabled = true, selfDrawPanel = false, isSystemUi = false))

        // SystemUI ignores selfDrawPanel setting
        assertEquals(HookIpc.APP, DeviceSettingsCore.resolveMetadataField(pkgKey, isMoondrop = true, officialEnabled = true, selfDrawPanel = true, isSystemUi = true))
    }

    @Test
    fun `buildConfig sets exact AOSP order, groupIndex, non-optional endpoints, and SystemUI minimal layout`() {
        val providerCls = DeviceSettingsProviderService::class.java.name
        val sysUiCfg = DeviceSettingsCore.buildConfig(HookIpc.APP, providerCls, isSystemUi = true)
        assertEquals(1, sysUiCfg.mainContentItems.size)
        val sysItem = sysUiCfg.mainContentItems.single()
        assertEquals(DeviceSettingId.ANC, sysItem.settingId)
        assertEquals(HookIpc.APP, sysItem.packageName)
        assertEquals(providerCls, sysItem.className)
        assertEquals(DeviceSettingsCore.ACTION_DEVICE_SETTINGS_PROVIDER, sysItem.intentAction)
        assertFalse(sysItem.isOptional)
        assertTrue(sysUiCfg.moreSettingsItems.isEmpty())
        assertNull(sysUiCfg.moreSettingsHelpItem)
        assertNull(sysUiCfg.extras)

        val cfg = DeviceSettingsCore.buildConfig(HookIpc.APP, providerCls, isSystemUi = false)
        assertTrue(cfg.moreSettingsItems.isEmpty())
        assertNull(cfg.moreSettingsHelpItem)
        assertNull(cfg.extras)

        val items = cfg.mainContentItems
        val actionIdx = items.indexOfFirst { it.preferenceKey == "action_buttons" }
        val ancIdx = items.indexOfFirst { it.settingId == DeviceSettingId.ANC }
        val panelIdx = items.indexOfFirst { it.preferenceKey == DeviceDetailsPanel.KEY }
        val openIdx = items.indexOfFirst { it.settingId == DeviceSettingsCore.SETTING_ID_OPEN_APP }
        assertTrue(actionIdx >= 0)
        assertEquals(actionIdx + 1, ancIdx)
        assertEquals(ancIdx + 1, panelIdx)
        assertEquals(panelIdx + 1, openIdx)

        assertNull(items[ancIdx].groupIndex)
        assertEquals(0, items[panelIdx].groupIndex)
        assertEquals(0, items[openIdx].groupIndex)

        for (catKey in listOf(
            "bt_device_slice_category",
            "device_companion_apps",
            "hearing_device_group",
            "bluetooth_related_tools",
            "device_details_footer",
        )) {
            val catItem = items.first { it.preferenceKey == catKey }
            assertNull("Category $catKey must never be nested", catItem.groupIndex)
        }

        for (rowKey in listOf(
            "device_stylus",
            "audio_sharing_control",
            "bluetooth_audio_device_type_group",
            "spatial_audio_group",
            "bluetooth_profiles",
            "bt_extra_options",
            "data_sync_group",
            "keyboard_settings",
            "game_controller_settings",
        )) {
            val rowItem = items.first { it.preferenceKey == rowKey }
            assertEquals("Row $rowKey should be in groupIndex 1", 1, rowItem.groupIndex)
        }

        val providerItems = items.filter { it.packageName != null }
        assertEquals(setOf(DeviceSettingId.ANC, DeviceSettingsCore.SETTING_ID_OPEN_APP), providerItems.map { it.settingId }.toSet())
        for (item in providerItems) {
            assertEquals(HookIpc.APP, item.packageName)
            assertEquals(providerCls, item.className)
            assertEquals(DeviceSettingsCore.ACTION_DEVICE_SETTINGS_PROVIDER, item.intentAction)
            assertFalse(item.isOptional)
        }

        val builtInItems = items.filter { it.packageName == null }
        for (item in builtInItems) {
            assertNull(item.className)
            assertNull(item.intentAction)
        }
    }

    @Test
    fun `dynamic 2 to 4 ANC mode mapping handles lt2, 2 to 4, gt4, wind toggle, and non-negative stateIndex`() {
        assertNull(DeviceSettingsCore.buildAncToggleModel(connected = false, ready = false, ancMode = 1, modes = intArrayOf(0, 1, 2), showWind = true, deviceName = null))

        // < 2 modes -> hidden
        assertTrue(DeviceSettingsCore.resolveExposedAncModes(intArrayOf(1), showWind = true, deviceName = null, ready = true).isEmpty())
        assertNull(DeviceSettingsCore.buildAncToggleModel(connected = true, ready = true, ancMode = 1, modes = intArrayOf(1), showWind = true, deviceName = null))

        // 2-mode device (e.g. Robin)
        assertEquals(listOf(1, 2), DeviceSettingsCore.resolveExposedAncModes(intArrayOf(1, 2), showWind = true, deviceName = null, ready = true))

        // 4-mode with showWind toggled
        assertEquals(listOf(1, 0, 2, 3), DeviceSettingsCore.resolveExposedAncModes(intArrayOf(0, 1, 2, 3), showWind = true, deviceName = null, ready = true))
        assertEquals(listOf(1, 0, 2), DeviceSettingsCore.resolveExposedAncModes(intArrayOf(0, 1, 2, 3), showWind = false, deviceName = null, ready = true))

        // > 4 modes capped to top 4 core modes
        assertEquals(listOf(1, 0, 2, 4), DeviceSettingsCore.resolveExposedAncModes(intArrayOf(0, 1, 2, 3, 4, 5), showWind = true, deviceName = null, ready = true))

        // Connected but not ready -> stateIndex = 0, isActive = false, isAllowedChangingState = false
        val unready = DeviceSettingsCore.buildAncToggleModel(connected = true, ready = false, ancMode = -1, modes = intArrayOf(), showWind = true, deviceName = "ROBIN'S EARPHONES")!!
        assertEquals(listOf(1, 2), unready.exposedModes)
        assertEquals(0, unready.stateIndex)
        assertFalse(unready.isActive)
        assertFalse(unready.isAllowedChangingState)

        // Connected & ready -> active index, or 0 + inactive when current mode excluded
        val active = DeviceSettingsCore.buildAncToggleModel(connected = true, ready = true, ancMode = 2, modes = intArrayOf(0, 1, 2), showWind = true, deviceName = null)!!
        assertEquals(2, active.stateIndex)
        assertTrue(active.isActive)
        assertTrue(active.isAllowedChangingState)

        val unexposed = DeviceSettingsCore.buildAncToggleModel(connected = true, ready = true, ancMode = 3, modes = intArrayOf(0, 1, 2, 3), showWind = false, deviceName = null)!!
        assertEquals(0, unexposed.stateIndex)
        assertFalse(unexposed.isActive)
        assertTrue(unexposed.isAllowedChangingState)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `MultiTogglePreference rejects negative state`() {
        MultiTogglePreference(
            title = "ANC",
            toggleInfos = emptyList(),
            state = -1,
            isActive = false,
            isAllowedChangingState = false,
        )
    }

    @Test
    fun `renderSignature isolates SystemUI and Settings and deduplicates unrendered changes`() {
        val model = DeviceSettingsCore.AncToggleModel(listOf(1, 0, 2), stateIndex = 0, isActive = true, isAllowedChangingState = true)
        val s1 = DeviceSettingsCore.renderSignature(false, "Noise", model, listOf("ANC", "Off", "Trans"), "Open", "Summary")
        val s2 = DeviceSettingsCore.renderSignature(true, "Noise", model, listOf("ANC", "Off", "Trans"), "Open", "Summary")
        assertNotEquals(s1, s2)
        val s1Again = DeviceSettingsCore.renderSignature(false, "Noise", model, listOf("ANC", "Off", "Trans"), "Open", "Summary")
        assertEquals(s1, s1Again)
    }

    @Test
    fun `UpdateGuard blocks settle, not_ready, already_in_mode, multi-listener bounce, switch rebind, and oscillation`() {
        val guard = DeviceSettingsCore.UpdateGuard()

        assertEquals(DeviceSettingsCore.GuardResult.Reject("not_ready"), guard.checkAncUpdate(1, 0, ready = false, ancSupported = true, nowMs = 1000L))

        guard.onPushAnc(0, force = true, nowMs = 1000L)
        assertEquals(DeviceSettingsCore.GuardResult.Reject("register_settle"), guard.checkAncUpdate(1, 0, ready = true, ancSupported = true, nowMs = 1100L))

        // Transition 0 -> 2 pushed to Settings and then SystemUI (multi-listener same-mode push must preserve prevAncMode=0)
        guard.onPushAnc(2, force = false, nowMs = 2000L)
        guard.onPushAnc(2, force = false, nowMs = 2001L)
        // Bounce back to 0 within 500ms (2ms later)
        assertEquals(DeviceSettingsCore.GuardResult.Reject("post_push_bounce"), guard.checkAncUpdate(0, 2, ready = true, ancSupported = true, nowMs = 2003L))
        // Echo of 2 while live is still 0
        assertEquals(DeviceSettingsCore.GuardResult.Reject("push_echo"), guard.checkAncUpdate(2, 0, ready = true, ancSupported = true, nowMs = 2005L))
        // Already in mode 2 when live is 2
        assertEquals(DeviceSettingsCore.GuardResult.Reject("already_in_mode"), guard.checkAncUpdate(2, 2, ready = true, ancSupported = true, nowMs = 2600L))

        // Dynamic switch presence & rebind protection
        guard.onSwitchPush(10005, present = true, checked = false, nowMs = 3000L)
        assertEquals(DeviceSettingsCore.GuardResult.Reject("just_inserted"), guard.checkSwitchUpdate(10005, true, false, ready = true, nowMs = 3100L))
        guard.onSwitchPush(10005, present = true, checked = true, nowMs = 3600L)
        assertEquals(DeviceSettingsCore.GuardResult.Reject("ambient_voice_rebind"), guard.checkSwitchUpdate(10005, false, true, ready = true, nowMs = 3605L))
        guard.onSwitchPush(10005, present = false, checked = null, nowMs = 4200L)
        assertEquals(DeviceSettingsCore.GuardResult.Reject("just_toggled_presence"), guard.checkSwitchUpdate(10005, false, true, ready = true, nowMs = 4250L))
        assertEquals(DeviceSettingsCore.GuardResult.Reject("no_op"), guard.checkSwitchUpdate(10005, true, true, ready = true, nowMs = 4800L))

        // Oscillation circuit breaker (4 transitions inside 2000ms)
        guard.reset()
        assertTrue(guard.checkAncUpdate(1, 0, true, true, 10_000L).allowed)
        assertTrue(guard.checkAncUpdate(2, 1, true, true, 10_200L).allowed)
        assertTrue(guard.checkAncUpdate(0, 2, true, true, 10_400L).allowed)
        assertEquals(DeviceSettingsCore.GuardResult.Reject("oscillation_tripped"), guard.checkAncUpdate(1, 0, true, true, 10_600L))
        assertEquals(DeviceSettingsCore.GuardResult.Reject("oscillation_cooldown"), guard.checkAncUpdate(2, 1, true, true, 11_000L))
        assertTrue(guard.checkAncUpdate(2, 1, true, true, 13_200L).allowed)
    }

    @Test
    fun `AncIpcGuard trips after 4 rapid transitions and resets on active user action`() {
        val guard = DeviceSettingsCore.AncIpcGuard()
        assertTrue(guard.check(0, 1000L).allowed)
        assertTrue(guard.check(1, 1100L).allowed)
        assertTrue(guard.check(0, 1200L).allowed)
        assertTrue(guard.check(1, 1300L).allowed)
        assertEquals(DeviceSettingsCore.GuardResult.Reject("ipc_oscillation_tripped"), guard.check(0, 1400L))
        assertEquals(DeviceSettingsCore.GuardResult.Reject("ipc_cooldown"), guard.check(1, 2000L))

        guard.reset()
        assertTrue(guard.check(1, 2001L).allowed)

        // Repeated identical mode does not accumulate oscillation transitions
        for (i in 0..9) {
            assertTrue(guard.check(1, 2100L + i * 50L).allowed)
        }
        assertTrue(guard.check(2, 2700L).allowed)
    }

    @Test
    fun `UpdateGuard does not arm bounce when dedup skips onPushAnc`() {
        val guard = DeviceSettingsCore.UpdateGuard()
        guard.onPushAnc(0, force = false, nowMs = 1000L)
        guard.onPushAnc(2, force = false, nowMs = 2000L)
        // More than 500ms passed since last real ANC push; unrelated deduped DC events must not re-arm bounce.
        assertTrue(guard.checkAncUpdate(0, 2, ready = true, ancSupported = true, nowMs = 2600L).allowed)
    }

    @Test
    fun `shouldServeConfig and matchesDeviceAddress enforce caller and alias rules`() {
        assertFalse(DeviceSettingsCore.shouldServeConfig(officialEnabled = false, selfDrawPanel = false, isSettingsCaller = false))
        assertFalse(DeviceSettingsCore.shouldServeConfig(officialEnabled = true, selfDrawPanel = true, isSettingsCaller = true))
        assertTrue(DeviceSettingsCore.shouldServeConfig(officialEnabled = true, selfDrawPanel = false, isSettingsCaller = true))
        assertTrue(DeviceSettingsCore.shouldServeConfig(officialEnabled = true, selfDrawPanel = true, isSettingsCaller = false))

        assertFalse(DeviceSettingsCore.matchesDeviceAddress("AA:BB:CC:DD:EE:FF", null))
        assertTrue(DeviceSettingsCore.matchesDeviceAddress("", "AA:BB:CC:DD:EE:FF"))
        assertTrue(DeviceSettingsCore.matchesDeviceAddress("aa:bb:cc:dd:ee:ff", "AA:BB:CC:DD:EE:FF"))
        assertTrue(
            DeviceSettingsCore.matchesDeviceAddress(
                "11:22:33:44:55:66",
                "AA:BB:CC:DD:EE:FF",
                requestedName = "Golden Ages 2",
                connectedName = "golden ages 2",
            )
        )
        assertTrue(
            DeviceSettingsCore.matchesDeviceAddress(
                "AA:BB:CC:DD:11:22",
                "AA:BB:CC:DD:EE:FF",
                requestedName = null,
                connectedName = "Golden Ages 2",
            )
        )
        assertFalse(
            DeviceSettingsCore.matchesDeviceAddress(
                "AA:BB:CC:DD:11:22",
                "AA:BB:CC:DD:EE:FF",
                requestedName = "Other Headset",
                connectedName = "Golden Ages 2",
            )
        )
    }

    @Test
    fun `renderSignature tracks Open MoonEar target and language changes when disconnected`() {
        val targetEn = DeviceSettingsCore.renderSignature(false, "Noise", null, emptyList(), "Open MoonEar", "Summary", isTarget = true)
        val targetZh = DeviceSettingsCore.renderSignature(false, "Noise", null, emptyList(), "打开 MoonEar", "摘要", isTarget = true)
        val nonTarget = DeviceSettingsCore.renderSignature(false, "Noise", null, emptyList(), "Open MoonEar", "Summary", isTarget = false)
        val sysUi = DeviceSettingsCore.renderSignature(true, "Noise", null, emptyList(), "Open MoonEar", "Summary", isTarget = true)
        assertNotEquals(targetEn, targetZh)
        assertNotEquals(targetEn, nonTarget)
        assertEquals(nonTarget, "settings|empty")
        assertEquals(sysUi, "sysui|empty")
    }

    @Test
    fun `UpdateGuard and AncIpcGuard handle nowMs=0L sentinel and prioritize already_in_mode and no_op`() {
        val guard = DeviceSettingsCore.UpdateGuard()
        guard.onPushAnc(0, force = true, nowMs = 0L)
        assertEquals(
            DeviceSettingsCore.GuardResult.Reject("already_in_mode"),
            guard.checkAncUpdate(0, 0, ready = true, ancSupported = true, nowMs = 100L),
        )
        assertEquals(
            DeviceSettingsCore.GuardResult.Reject("register_settle"),
            guard.checkAncUpdate(1, 0, ready = true, ancSupported = true, nowMs = 100L),
        )
        assertEquals(
            DeviceSettingsCore.GuardResult.Reject("no_op"),
            guard.checkSwitchUpdate(10005, false, false, ready = true, nowMs = 100L),
        )
        assertEquals(
            DeviceSettingsCore.GuardResult.Reject("register_settle"),
            guard.checkSwitchUpdate(10005, true, false, ready = true, nowMs = 100L),
        )

        // justInserted carries forward within bounceWindowMs
        guard.onSwitchPush(10005, present = true, checked = false, nowMs = 1000L)
        guard.onSwitchPush(10005, present = true, checked = false, nowMs = 1100L)
        assertEquals(
            DeviceSettingsCore.GuardResult.Reject("just_inserted"),
            guard.checkSwitchUpdate(10005, true, false, ready = true, nowMs = 1200L),
        )

        val ipc = DeviceSettingsCore.AncIpcGuard()
        assertTrue(ipc.check(0, 0L).allowed)
        assertTrue(ipc.check(1, 100L).allowed)
        assertTrue(ipc.check(0, 200L).allowed)
        assertTrue(ipc.check(1, 300L).allowed)
        assertEquals(DeviceSettingsCore.GuardResult.Reject("ipc_oscillation_tripped"), ipc.check(0, 400L))
    }
}
