package com.fxxkmoondrop.secret

import org.junit.Assert.*
import org.junit.Test

class BluetoothMetadataBridgeTest {

    @Test
    fun `buildPersistedFastPairFields merges without clobbering third party tags and enforces 2048B limit`() {
        val thirdParty = "<OTHER_VENDOR_TAG>keep_me</OTHER_VENDOR_TAG>"
        val moduleSlice = BluetoothMetadataBridge.buildModuleSliceUri("aa:bb:cc:dd:ee:ff")
        val merged = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = thirdParty,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = moduleSlice,
            enableOfficial = true,
        )!!
        assertTrue(merged.contains(thirdParty))
        assertTrue(merged.contains("<DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>${HookIpc.APP}</DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>"))
        assertTrue(merged.contains("<HEARABLE_CONTROL_SLICE_WITH_WIDTH>$moduleSlice</HEARABLE_CONTROL_SLICE_WITH_WIDTH>"))

        // Re-merging preserves existing slice tag and updates core tags without duplicating them
        val mergedAgain = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = merged,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = "content://ignored_because_existing",
            enableOfficial = true,
        )!!
        assertEquals(1, Regex("<DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>").findAll(mergedAgain).count())
        assertTrue(mergedAgain.contains(moduleSlice))
        assertFalse(mergedAgain.contains("content://ignored_because_existing"))

        // Disabling removes only our 3 core tags and our own module slice URI
        val cleaned = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = mergedAgain,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = null,
            enableOfficial = false,
        )!!
        assertEquals(thirdParty, cleaned)

        // Third-party package ownership is never stripped when disabling
        val otherVendorXml = "<DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>com.other.vendor</DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>" +
            "<HEARABLE_CONTROL_SLICE_WITH_WIDTH>content://com.other.vendor/slice</HEARABLE_CONTROL_SLICE_WITH_WIDTH>"
        assertNull(
            BluetoothMetadataBridge.buildPersistedFastPairFields(
                existingXml = otherVendorXml,
                appPackage = HookIpc.APP,
                configClassName = DeviceSettingsConfigService::class.java.name,
                configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
                sliceUri = null,
                enableOfficial = false,
            )
        )

        // Third-party slice tag is preserved on both enable and disable
        val thirdPartySlice = "<HEARABLE_CONTROL_SLICE_WITH_WIDTH>content://com.google.android.gms.nearby.fastpair/hearable_control?address=AA:BB:CC:DD:EE:FF&view_width=</HEARABLE_CONTROL_SLICE_WITH_WIDTH>"
        val mergedWithThirdPartySlice = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = thirdPartySlice,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = moduleSlice,
            enableOfficial = true,
        )!!
        assertTrue(mergedWithThirdPartySlice.contains(thirdPartySlice))
        assertFalse(mergedWithThirdPartySlice.contains(moduleSlice))
        val disabledKeepingThirdPartySlice = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = mergedWithThirdPartySlice,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = null,
            enableOfficial = false,
        )!!
        assertEquals(thirdPartySlice, disabledKeepingThirdPartySlice)

        // Exceeding 2048 bytes drops optional slice tag first, then returns null if still too big
        val bigVendor = "<VENDOR>${"x".repeat(1600)}</VENDOR>"
        val tight = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = bigVendor,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = "content://long/" + "y".repeat(200),
            enableOfficial = true,
        )!!
        assertTrue(tight.toByteArray(Charsets.UTF_8).size <= BluetoothMetadataBridge.MAX_METADATA_BYTES)
        assertFalse(tight.contains("<HEARABLE_CONTROL_SLICE_WITH_WIDTH>"))

        val overflow = "<VENDOR>${"x".repeat(2000)}</VENDOR>"
        assertNull(
            BluetoothMetadataBridge.buildPersistedFastPairFields(
                existingXml = overflow,
                appPackage = HookIpc.APP,
                configClassName = DeviceSettingsConfigService::class.java.name,
                configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
                sliceUri = null,
                enableOfficial = true,
            )
        )
    }

    @Test
    fun `resolveHeaderMetadata preserves existing icons and flags and gates battery on connection`() {
        val twsSnap = BluetoothMetadataBridge.MetaSnapshot(
            connected = true,
            gaiaReady = true,
            left = 85,
            right = -1,
            caseBatt = 90,
            sys = 80,
            iconVer = 7,
            untetheredHeader = true,
            isTws = true,
        )
        assertEquals("true", BluetoothMetadataBridge.resolveHeaderMetadata(6, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("Untethered Headset", BluetoothMetadataBridge.resolveHeaderMetadata(17, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("content://com.fxxkmoondrop.secret.prefs/moondrop_icon_left?v=7", BluetoothMetadataBridge.resolveHeaderMetadata(7, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("content://com.fxxkmoondrop.secret.prefs/moondrop_icon_right?v=7", BluetoothMetadataBridge.resolveHeaderMetadata(8, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("content://com.fxxkmoondrop.secret.prefs/moondrop_icon_case?v=7", BluetoothMetadataBridge.resolveHeaderMetadata(9, twsSnap, null)?.toString(Charsets.UTF_8))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(7, twsSnap, "content://official/left".toByteArray()))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(8, twsSnap, "content://official/right".toByteArray()))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(9, twsSnap, "content://official/case".toByteArray()))
        assertEquals("85", BluetoothMetadataBridge.resolveHeaderMetadata(10, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("-1", BluetoothMetadataBridge.resolveHeaderMetadata(11, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("90", BluetoothMetadataBridge.resolveHeaderMetadata(12, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("false", BluetoothMetadataBridge.resolveHeaderMetadata(13, twsSnap, null)?.toString(Charsets.UTF_8))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(13, twsSnap, "true".toByteArray()))

        // Disconnected suppresses battery and charging synthesis
        val disconnectedTws = twsSnap.copy(connected = false)
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(10, disconnectedTws, null))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(11, disconnectedTws, null))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(12, disconnectedTws, null))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(13, disconnectedTws, null))
        assertNull(BluetoothMetadataBridge.resolveBatteryLevel(50, disconnectedTws))

        // Single-icon mode only overrides key 6 from true and key 17 when empty or Untethered Headset
        val singleSnap = twsSnap.copy(right = 70, untetheredHeader = false)
        assertEquals("false", BluetoothMetadataBridge.resolveHeaderMetadata(6, singleSnap, "true".toByteArray())?.toString(Charsets.UTF_8))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(6, singleSnap, "false".toByteArray()))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(6, singleSnap, null))
        assertEquals("Default", BluetoothMetadataBridge.resolveHeaderMetadata(17, singleSnap, "Untethered Headset".toByteArray())?.toString(Charsets.UTF_8))
        assertEquals("Default", BluetoothMetadataBridge.resolveHeaderMetadata(17, singleSnap, null)?.toString(Charsets.UTF_8))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(17, singleSnap, "CustomType".toByteArray()))
        assertEquals("content://com.fxxkmoondrop.secret.prefs/moondrop_icon?v=7", BluetoothMetadataBridge.resolveHeaderMetadata(5, singleSnap, null)?.toString(Charsets.UTF_8))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(5, singleSnap, "content://existing".toByteArray()))
        assertEquals("70", BluetoothMetadataBridge.resolveHeaderMetadata(18, singleSnap, null)?.toString(Charsets.UTF_8))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(18, singleSnap, "50".toByteArray()))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(18, singleSnap.copy(connected = false), null))

        // resolveBatteryLevel returns new total only when connected and changed
        assertEquals(70, BluetoothMetadataBridge.resolveBatteryLevel(50, singleSnap))
        assertNull(BluetoothMetadataBridge.resolveBatteryLevel(70, singleSnap))
    }

    @Test
    fun `headerRefreshSignature includes useUntetheredHeader and formatTwsHeaderSummary deduplicates suffix`() {
        val s1 = BluetoothMetadataBridge.MetaSnapshot(connected = true, left = 80, right = 75, caseBatt = 90, untetheredHeader = true, isTws = true)
        val s2 = s1.copy(untetheredHeader = false)
        assertNotEquals(BluetoothMetadataBridge.headerRefreshSignature(s1), BluetoothMetadataBridge.headerRefreshSignature(s2))

        val en = BluetoothMetadataBridge.HeaderSummaryLabels("L ", "R ", "Case ", " · ")
        val first = BluetoothMetadataBridge.formatTwsHeaderSummary("Connected", 85, 72, -1, en)
        assertEquals("Connected · L 85% · R 72%", first)
        val second = BluetoothMetadataBridge.formatTwsHeaderSummary(first, 80, 70, 95, en)
        assertEquals("Connected · L 80% · R 70% · Case 95%", second)

        val zh = BluetoothMetadataBridge.HeaderSummaryLabels("左 ", "右 ", "盒 ", " · ")
        val zhFirst = BluetoothMetadataBridge.formatTwsHeaderSummary("已连接", 90, 88, 100, zh)
        assertEquals("已连接 · 左 90% · 右 88% · 盒 100%", zhFirst)
        val zhSecond = BluetoothMetadataBridge.formatTwsHeaderSummary(zhFirst, 85, 82, 95, zh)
        assertEquals("已连接 · 左 85% · 右 82% · 盒 95%", zhSecond)
    }

    @Test
    fun `buildPersistedFastPairBytes returns null when unchanged and resolveTotalBattery covers all fallbacks`() {
        val sliceUri = BluetoothMetadataBridge.buildModuleSliceUri("AA:BB:CC:DD:EE:FF")
        val initial = BluetoothMetadataBridge.buildPersistedFastPairBytes(
            existingBytes = null,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = sliceUri,
            enableOfficial = true,
        )!!
        assertNull(
            BluetoothMetadataBridge.buildPersistedFastPairBytes(
                existingBytes = initial,
                appPackage = HookIpc.APP,
                configClassName = DeviceSettingsConfigService::class.java.name,
                configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
                sliceUri = sliceUri,
                enableOfficial = true,
            )
        )

        assertEquals(65, BluetoothMetadataBridge.resolveTotalBattery(BluetoothMetadataBridge.MetaSnapshot(left = 80, right = 65, caseBatt = 90, sys = 70)))
        assertEquals(80, BluetoothMetadataBridge.resolveTotalBattery(BluetoothMetadataBridge.MetaSnapshot(left = 80, right = -1, caseBatt = 90, sys = 70)))
        assertEquals(65, BluetoothMetadataBridge.resolveTotalBattery(BluetoothMetadataBridge.MetaSnapshot(left = -1, right = 65, caseBatt = 90, sys = 70)))
        assertEquals(90, BluetoothMetadataBridge.resolveTotalBattery(BluetoothMetadataBridge.MetaSnapshot(left = -1, right = -1, caseBatt = 90, sys = 70)))
        assertEquals(70, BluetoothMetadataBridge.resolveTotalBattery(BluetoothMetadataBridge.MetaSnapshot(left = -1, right = -1, caseBatt = -1, sys = 70)))
        assertEquals(-1, BluetoothMetadataBridge.resolveTotalBattery(BluetoothMetadataBridge.MetaSnapshot()))
    }
}
