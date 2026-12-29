package com.fxxkmoondrop.secret

/**
 * Pure Kotlin helpers + metadata synthesis for BluetoothDevice metadata keys 5..18 and 25
 * (DeviceSettings AIDL endpoints, untethered 3-icon vs single-icon header, and TWS summary).
 */
object BluetoothMetadataBridge {
    const val METADATA_MAIN_ICON = 5
    const val METADATA_IS_UNTETHERED_HEADSET = 6
    const val METADATA_UNTETHERED_LEFT_ICON = 7
    const val METADATA_UNTETHERED_RIGHT_ICON = 8
    const val METADATA_UNTETHERED_CASE_ICON = 9
    const val METADATA_UNTETHERED_LEFT_BATTERY = 10
    const val METADATA_UNTETHERED_RIGHT_BATTERY = 11
    const val METADATA_UNTETHERED_CASE_BATTERY = 12
    const val METADATA_UNTETHERED_LEFT_CHARGING = 13
    const val METADATA_UNTETHERED_RIGHT_CHARGING = 14
    const val METADATA_UNTETHERED_CASE_CHARGING = 15
    const val METADATA_DEVICE_TYPE = 17
    const val METADATA_MAIN_BATTERY = 18
    const val METADATA_FAST_PAIR_CUSTOMIZED_FIELDS = 25

    const val MAX_METADATA_BYTES = 2048

    private val MANAGED_TAGS = listOf(
        "DEVICE_SETTINGS_CONFIG_PACKAGE_NAME",
        "DEVICE_SETTINGS_CONFIG_CLASS",
        "DEVICE_SETTINGS_CONFIG_ACTION",
        "HEARABLE_CONTROL_SLICE_WITH_WIDTH",
    )

    private val TWS_SUMMARY_SUFFIX_REGEX = Regex(
        """(?:\s*[·•|]\s*|\s*)?(?:(?:左|右|盒|L|R|Case)\s*\d+%)(?:\s*[·•|]\s*(?:左|右|盒|L|R|Case)\s*\d+%)*\s*$"""
    )

    data class MetaSnapshot(
        val connected: Boolean = false,
        val gaiaReady: Boolean = false,
        val left: Int = -1,
        val right: Int = -1,
        val caseBatt: Int = -1,
        val sys: Int = -1,
        val iconVer: Int = 0,
        val untetheredHeader: Boolean = true,
        val officialPanel: Boolean = true,
        val selfDrawPanel: Boolean = true,
        val deviceName: String? = null,
        val deviceAddress: String? = null,
        val isTws: Boolean = true,
    ) {
        val useUntetheredHeader: Boolean
            get() = untetheredHeader && isTws

        val hasTwsBattery: Boolean
            get() = isTws && (left in 0..100 || right in 0..100 || caseBatt in 0..100)
    }

    data class HeaderSummaryLabels(
        val leftPrefix: String = "左 ",
        val rightPrefix: String = "右 ",
        val casePrefix: String = "盒 ",
        val separator: String = " · ",
    )

    fun buildPersistedFastPairFields(
        existingXml: String?,
        appPackage: String,
        configClassName: String,
        configAction: String,
        sliceUri: String?,
        enableOfficial: Boolean,
    ): String? {
        var cleaned = existingXml.orEmpty()
        for (tag in MANAGED_TAGS) {
            val pattern = Regex("<$tag>.*?</$tag>", RegexOption.DOT_MATCHES_ALL)
            cleaned = cleaned.replace(pattern, "")
        }
        cleaned = cleaned.trim()

        if (!enableOfficial) {
            return if (cleaned.toByteArray(Charsets.UTF_8).size <= MAX_METADATA_BYTES) cleaned else null
        }

        val coreTags = buildString {
            append("<DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>").append(appPackage)
                .append("</DEVICE_SETTINGS_CONFIG_PACKAGE_NAME>")
            append("<DEVICE_SETTINGS_CONFIG_CLASS>").append(configClassName)
                .append("</DEVICE_SETTINGS_CONFIG_CLASS>")
            append("<DEVICE_SETTINGS_CONFIG_ACTION>").append(configAction)
                .append("</DEVICE_SETTINGS_CONFIG_ACTION>")
        }
        val sliceTag = if (!sliceUri.isNullOrEmpty()) {
            "<HEARABLE_CONTROL_SLICE_WITH_WIDTH>$sliceUri</HEARABLE_CONTROL_SLICE_WITH_WIDTH>"
        } else {
            ""
        }

        val full = if (cleaned.isEmpty()) coreTags + sliceTag else cleaned + coreTags + sliceTag
        if (full.toByteArray(Charsets.UTF_8).size <= MAX_METADATA_BYTES) {
            return full
        }

        if (sliceTag.isNotEmpty()) {
            val withoutSlice = if (cleaned.isEmpty()) coreTags else cleaned + coreTags
            if (withoutSlice.toByteArray(Charsets.UTF_8).size <= MAX_METADATA_BYTES) {
                return withoutSlice
            }
        }
        return null
    }

    fun buildPersistedFastPairBytes(
        existingBytes: ByteArray?,
        appPackage: String,
        configClassName: String,
        configAction: String,
        sliceUri: String?,
        enableOfficial: Boolean,
    ): ByteArray? {
        val existingXml = existingBytes?.toString(Charsets.UTF_8)
        val updated = buildPersistedFastPairFields(
            existingXml = existingXml,
            appPackage = appPackage,
            configClassName = configClassName,
            configAction = configAction,
            sliceUri = sliceUri,
            enableOfficial = enableOfficial,
        ) ?: return null
        if (updated == existingXml.orEmpty()) return null
        return updated.toByteArray(Charsets.UTF_8)
    }

    fun resolveTotalBattery(snapshot: MetaSnapshot): Int {
        val lValid = snapshot.left in 0..100
        val rValid = snapshot.right in 0..100
        return when {
            lValid && rValid -> minOf(snapshot.left, snapshot.right)
            lValid -> snapshot.left
            rValid -> snapshot.right
            snapshot.caseBatt in 0..100 -> snapshot.caseBatt
            snapshot.sys in 0..100 -> snapshot.sys
            else -> -1
        }
    }

    fun resolveHeaderMetadata(
        key: Int,
        snapshot: MetaSnapshot,
        existingBytes: ByteArray?,
    ): ByteArray? {
        val existing = existingBytes?.toString(Charsets.UTF_8)?.trim()
        val value: String? = if (snapshot.useUntetheredHeader) {
            when (key) {
                METADATA_IS_UNTETHERED_HEADSET -> "true"
                METADATA_DEVICE_TYPE -> "Untethered Headset"
                METADATA_UNTETHERED_LEFT_ICON ->
                    IconStore.uriForSlot(IconStore.Slot.LEFT, snapshot.iconVer)
                METADATA_UNTETHERED_RIGHT_ICON ->
                    IconStore.uriForSlot(IconStore.Slot.RIGHT, snapshot.iconVer)
                METADATA_UNTETHERED_CASE_ICON ->
                    IconStore.uriForSlot(IconStore.Slot.CASE, snapshot.iconVer)
                METADATA_UNTETHERED_LEFT_BATTERY -> when {
                    snapshot.left in 0..100 -> snapshot.left.toString()
                    snapshot.hasTwsBattery -> "-1"
                    else -> null
                }
                METADATA_UNTETHERED_RIGHT_BATTERY -> when {
                    snapshot.right in 0..100 -> snapshot.right.toString()
                    snapshot.hasTwsBattery -> "-1"
                    else -> null
                }
                METADATA_UNTETHERED_CASE_BATTERY -> when {
                    snapshot.caseBatt in 0..100 -> snapshot.caseBatt.toString()
                    snapshot.hasTwsBattery -> "-1"
                    else -> null
                }
                METADATA_UNTETHERED_LEFT_CHARGING,
                METADATA_UNTETHERED_RIGHT_CHARGING,
                METADATA_UNTETHERED_CASE_CHARGING ->
                    if (existing.isNullOrEmpty()) "false" else null
                else -> null
            }
        } else {
            when (key) {
                METADATA_MAIN_ICON ->
                    if (existing.isNullOrEmpty()) {
                        IconStore.uriForSlot(IconStore.Slot.MAIN, snapshot.iconVer)
                    } else {
                        null
                    }
                METADATA_IS_UNTETHERED_HEADSET -> "false"
                METADATA_DEVICE_TYPE -> "Default"
                METADATA_MAIN_BATTERY ->
                    resolveTotalBattery(snapshot).takeIf { it in 0..100 }?.toString()
                else -> null
            }
        }
        return value?.toByteArray(Charsets.UTF_8)
    }

    fun headerRefreshSignature(snapshot: MetaSnapshot): String =
        "${snapshot.useUntetheredHeader}|${snapshot.connected}|${snapshot.gaiaReady}|" +
            "${snapshot.left}|${snapshot.right}|${snapshot.caseBatt}|${snapshot.sys}|${snapshot.iconVer}"

    fun formatTwsHeaderSummary(
        baseSummary: String?,
        left: Int,
        right: Int,
        caseBatt: Int,
        labels: HeaderSummaryLabels = HeaderSummaryLabels(),
    ): String? {
        val cleanBase = baseSummary.orEmpty()
            .replace(TWS_SUMMARY_SUFFIX_REGEX, "")
            .trim()
            .trimEnd('·', '•', '|', ' ')
        val parts = ArrayList<String>(3)
        if (left in 0..100) parts.add("${labels.leftPrefix}$left%")
        if (right in 0..100) parts.add("${labels.rightPrefix}$right%")
        if (caseBatt in 0..100) parts.add("${labels.casePrefix}$caseBatt%")
        if (parts.isEmpty()) return cleanBase.ifEmpty { null }
        val suffix = parts.joinToString(labels.separator)
        return if (cleanBase.isEmpty()) suffix else "$cleanBase${labels.separator}$suffix"
    }
}
