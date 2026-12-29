package com.fxxkmoondrop.secret

import org.junit.Assert.*
import org.junit.Test

class BluetoothMetadataBridgeTest {

    @Test
    fun `buildPersistedFastPairFields merges without clobbering third party tags and enforces 2048B limit`() {
        val thirdParty = "<OTHER_VENDOR_TAG>keep_me</OTHER_VENDOR_TAG>"
        val merged = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = thirdParty,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = "content://com.google.android.gms.nearby.fastpair/hearable_control?address=AA:BB:CC:DD:EE:FF&view_width=",
            enableOfficial = true,
        )!!
        assertTrue(merged.contains(thirdParty))
        assertTrue(merged.contains("<DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>${HookIpc.APP}</DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>"))
        assertTrue(merged.contains("<HEARABLE_CONTROL_SLICE_WITH_WIDTH>"))

        // Re-merging updates cleanly without duplicating tags
        val mergedAgain = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = merged,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = "content://slice2",
            enableOfficial = true,
        )!!
        assertEquals(1, Regex("<DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>").findAll(mergedAgain).count())
        assertTrue(mergedAgain.contains("content://slice2"))

        // Disabling removes only our 4 tags
        val cleaned = BluetoothMetadataBridge.buildPersistedFastPairFields(
            existingXml = mergedAgain,
            appPackage = HookIpc.APP,
            configClassName = DeviceSettingsConfigService::class.java.name,
            configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
            sliceUri = null,
            enableOfficial = false,
        )!!
        assertEquals(thirdParty, cleaned)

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
    fun `resolveHeaderMetadata synthesizes 3-icon and forces single-icon override`() {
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
        assertEquals("85", BluetoothMetadataBridge.resolveHeaderMetadata(10, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("-1", BluetoothMetadataBridge.resolveHeaderMetadata(11, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("90", BluetoothMetadataBridge.resolveHeaderMetadata(12, twsSnap, null)?.toString(Charsets.UTF_8))
        assertEquals("false", BluetoothMetadataBridge.resolveHeaderMetadata(13, twsSnap, null)?.toString(Charsets.UTF_8))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(13, twsSnap, "true".toByteArray()))

        // Single-icon mode forces override even when original metadata had Untethered Headset
        val singleSnap = twsSnap.copy(right = 70, untetheredHeader = false)
        assertEquals("false", BluetoothMetadataBridge.resolveHeaderMetadata(6, singleSnap, "true".toByteArray())?.toString(Charsets.UTF_8))
        assertEquals("Default", BluetoothMetadataBridge.resolveHeaderMetadata(17, singleSnap, "Untethered Headset".toByteArray())?.toString(Charsets.UTF_8))
        assertEquals("content://com.fxxkmoondrop.secret.prefs/moondrop_icon?v=7", BluetoothMetadataBridge.resolveHeaderMetadata(5, singleSnap, null)?.toString(Charsets.UTF_8))
        assertNull(BluetoothMetadataBridge.resolveHeaderMetadata(5, singleSnap, "content://existing".toByteArray()))
        assertEquals("70", BluetoothMetadataBridge.resolveHeaderMetadata(18, singleSnap, null)?.toString(Charsets.UTF_8))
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
        val sliceUri = "content://com.google.android.gms.nearby.fastpair/hearable_control?address=AA:BB:CC:DD:EE:FF&view_width="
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
