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

    const val DEVICE_TYPE_DEFAULT = "Default"
    const val DEVICE_TYPE_UNTETHERED_HEADSET = "Untethered Headset"
    const val KEY_HEARABLE_CONTROL_SLICE = "HEARABLE_CONTROL_SLICE_WITH_WIDTH"
    const val MAX_METADATA_BYTES = 2048

    private val RELEVANT_KEYS = setOf(
        METADATA_MAIN_ICON,
        METADATA_IS_UNTETHERED_HEADSET,
        METADATA_UNTETHERED_LEFT_ICON,
        METADATA_UNTETHERED_RIGHT_ICON,
        METADATA_UNTETHERED_CASE_ICON,
        METADATA_UNTETHERED_LEFT_BATTERY,
        METADATA_UNTETHERED_RIGHT_BATTERY,
        METADATA_UNTETHERED_CASE_BATTERY,
        METADATA_UNTETHERED_LEFT_CHARGING,
        METADATA_UNTETHERED_RIGHT_CHARGING,
        METADATA_UNTETHERED_CASE_CHARGING,
        METADATA_DEVICE_TYPE,
        METADATA_MAIN_BATTERY,
        METADATA_FAST_PAIR_CUSTOMIZED_FIELDS,
    )

    fun isRelevantMetadataKey(key: Int): Boolean = key in RELEVANT_KEYS

    fun buildModuleSliceUri(address: String): String {
        val encodedAddr = java.net.URLEncoder.encode(address.trim().uppercase(), "UTF-8")
        return "content://${HearableSliceProvider.AUTHORITY}/hearable?address=$encodedAddr&name=&view_width="
    }

    fun upsertXmlTag(raw: String, tag: String, value: String): String {
        val replacement = "<$tag>$value</$tag>"
        val regex = Regex("<${Regex.escape(tag)}>.*?</${Regex.escape(tag)}>", setOf(RegexOption.DOT_MATCHES_ALL))
        return if (regex.containsMatchIn(raw)) {
            regex.replace(raw, Regex.escapeReplacement(replacement))
        } else {
            raw + replacement
        }
    }

    fun extractXmlTag(raw: String, tag: String): String? {
        val regex = Regex("<${Regex.escape(tag)}>(.*?)</${Regex.escape(tag)}>", setOf(RegexOption.DOT_MATCHES_ALL))
        return regex.find(raw)?.groupValues?.getOrNull(1)
    }

    fun removeXmlTag(raw: String, tag: String): String {
        val regex = Regex("<${Regex.escape(tag)}>.*?</${Regex.escape(tag)}>", setOf(RegexOption.DOT_MATCHES_ALL))
        return regex.replace(raw, "")
    }

    fun hasXmlTag(raw: String, tag: String): Boolean {
        val regex = Regex("<${Regex.escape(tag)}>.*?</${Regex.escape(tag)}>", setOf(RegexOption.DOT_MATCHES_ALL))
        return regex.containsMatchIn(raw)
    }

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
        val raw = existingXml.orEmpty()
        if (!enableOfficial) {
            if (extractXmlTag(raw, DeviceSettingsCore.KEY_META_PACKAGE) != appPackage) {
                return null
            }
            var cleaned = removeXmlTag(raw, DeviceSettingsCore.KEY_META_PACKAGE)
            cleaned = removeXmlTag(cleaned, DeviceSettingsCore.KEY_META_CLASS)
            cleaned = removeXmlTag(cleaned, DeviceSettingsCore.KEY_META_ACTION)
            val sliceVal = extractXmlTag(cleaned, KEY_HEARABLE_CONTROL_SLICE)
            if (sliceVal != null && sliceVal.startsWith("content://${HearableSliceProvider.AUTHORITY}/")) {
                cleaned = removeXmlTag(cleaned, KEY_HEARABLE_CONTROL_SLICE)
            }
            cleaned = cleaned.trim()
            return if (cleaned.toByteArray(Charsets.UTF_8).size <= MAX_METADATA_BYTES) cleaned else null
        }

        var merged = raw.trim()
        merged = upsertXmlTag(merged, DeviceSettingsCore.KEY_META_PACKAGE, appPackage)
        merged = upsertXmlTag(merged, DeviceSettingsCore.KEY_META_CLASS, configClassName)
        merged = upsertXmlTag(merged, DeviceSettingsCore.KEY_META_ACTION, configAction)
        val withoutSlice = merged
        val withSlice = if (!sliceUri.isNullOrEmpty() && !hasXmlTag(merged, KEY_HEARABLE_CONTROL_SLICE)) {
            upsertXmlTag(merged, KEY_HEARABLE_CONTROL_SLICE, sliceUri)
        } else {
            merged
        }
        if (withSlice.toByteArray(Charsets.UTF_8).size <= MAX_METADATA_BYTES) {
            return withSlice
        }
        if (withoutSlice.toByteArray(Charsets.UTF_8).size <= MAX_METADATA_BYTES) {
            return withoutSlice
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
        val updatedBytes = updated.toByteArray(Charsets.UTF_8)
        if (existingBytes != null && updatedBytes.contentEquals(existingBytes)) return null
        return updatedBytes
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

    fun resolveBatteryLevel(original: Int, snapshot: MetaSnapshot): Int? {
        if (!snapshot.connected) return null
        val total = resolveTotalBattery(snapshot)
        return if (total in 0..100 && total != original) total else null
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
                METADATA_DEVICE_TYPE -> DEVICE_TYPE_UNTETHERED_HEADSET
                METADATA_UNTETHERED_LEFT_ICON ->
                    if (existing.isNullOrEmpty()) IconStore.uriForSlot(IconStore.Slot.LEFT, snapshot.iconVer) else null
                METADATA_UNTETHERED_RIGHT_ICON ->
                    if (existing.isNullOrEmpty()) IconStore.uriForSlot(IconStore.Slot.RIGHT, snapshot.iconVer) else null
                METADATA_UNTETHERED_CASE_ICON ->
                    if (existing.isNullOrEmpty()) IconStore.uriForSlot(IconStore.Slot.CASE, snapshot.iconVer) else null
                METADATA_UNTETHERED_LEFT_BATTERY -> when {
                    !snapshot.connected -> null
                    snapshot.left in 0..100 -> snapshot.left.toString()
                    snapshot.hasTwsBattery -> "-1"
                    else -> null
                }
                METADATA_UNTETHERED_RIGHT_BATTERY -> when {
                    !snapshot.connected -> null
                    snapshot.right in 0..100 -> snapshot.right.toString()
                    snapshot.hasTwsBattery -> "-1"
                    else -> null
                }
                METADATA_UNTETHERED_CASE_BATTERY -> when {
                    !snapshot.connected -> null
                    snapshot.caseBatt in 0..100 -> snapshot.caseBatt.toString()
                    snapshot.hasTwsBattery -> "-1"
                    else -> null
                }
                METADATA_UNTETHERED_LEFT_CHARGING,
                METADATA_UNTETHERED_RIGHT_CHARGING,
                METADATA_UNTETHERED_CASE_CHARGING ->
                    if (snapshot.connected && existing.isNullOrEmpty()) "false" else null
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
                METADATA_IS_UNTETHERED_HEADSET ->
                    if (!snapshot.untetheredHeader && existing.equals("true", ignoreCase = true)) {
                        "false"
                    } else {
                        null
                    }
                METADATA_DEVICE_TYPE ->
                    if (existing.isNullOrEmpty() ||
                        (!snapshot.untetheredHeader && existing.equals(DEVICE_TYPE_UNTETHERED_HEADSET, ignoreCase = true))
                    ) {
                        DEVICE_TYPE_DEFAULT
                    } else {
                        null
                    }
                METADATA_MAIN_BATTERY ->
                    if (existing.isNullOrEmpty() && snapshot.connected) {
                        resolveTotalBattery(snapshot).takeIf { it in 0..100 }?.toString()
                    } else {
                        null
                    }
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
