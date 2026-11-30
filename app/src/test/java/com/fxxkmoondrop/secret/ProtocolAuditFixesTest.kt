package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.os.Handler
import java.io.ByteArrayOutputStream
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

/** Unit tests for the protocol fixes audited against MOONDROP Link 2.25.0c. */
class ProtocolAuditFixesTest {

    @Test
    fun puddingProfile_usesStandardGainAndLedFeaturesAndOfficialGainMap() {
        assertEquals(GaiaConstants.FEATURE_DAC_GAIN, AncProfileLib.gainFeatureFor("MOONDROP Pudding"))
        assertEquals(GaiaConstants.FEATURE_LED, AncProfileLib.ledFeatureFor("MOONDROP Pudding"))
        for (name in listOf("MOONDROP Pudding", "MOONDROP Nekocake", "MOONDROP Pill", "MOONDROP MOCA")) {
            assertArrayEquals(
                "gainMap for $name must match DeviceV3.dart [2=Low, 1=Mid, 0=High]",
                intArrayOf(2, 1, 0),
                AncProfileLib.resolveDc(name).gainMap
            )
        }
    }

    @Test
    fun moondropEq_encodesDynamicEndBandAndPreservesFilterTypes() {
        val profile = MoondropEq.Profile(
            preampDb = -2.5f,
            bands = mutableListOf(
                MoondropEq.Band(60, 1.5f, 0.7f, filterType = 4),   // LOW_SHELF_1
                MoondropEq.Band(250, -1.0f, 1.2f, filterType = 13), // PARAMETRIC_EQUALIZER
                MoondropEq.Band(1000, 0.5f, 1.0f, filterType = 0),  // BYPASS
                MoondropEq.Band(4000, 2.0f, 0.8f, filterType = 5),  // HIGH_SHELF_1
                MoondropEq.Band(8000, -0.5f, 1.4f, filterType = 10),
                MoondropEq.Band(12000, 1.0f, 1.1f, filterType = 11),
                MoondropEq.Band(16000, 0.0f, 0.9f, filterType = 13)
            )
        )
        val encoded = MoondropEq.encode(profile)
        assertEquals(0, encoded[0].toInt() and 0xFF)
        assertEquals(6, encoded[1].toInt() and 0xFF) // n - 1, not hardcoded 0x04
        val decoded = MoondropEq.decode(encoded)
        assertNotNull(decoded)
        assertEquals(7, decoded!!.bands.size)
        assertEquals(listOf(4, 13, 0, 5, 10, 11, 13), decoded.bands.map { it.filterType })
        assertTrue(MoondropEq.roundTrips(encoded))

        // Invalid filter type (>13) and mismatched endBand are rejected.
        val badFilter = encoded.copyOf().also { it[8] = 0x7F }
        assertNull(MoondropEq.decode(badFilter))
        val badEndBand = encoded.copyOf().also { it[1] = 0x04 }
        assertNull(MoondropEq.decode(badEndBand))
    }

    @Test
    fun moondropSpp_framingResponseMatchingPresetsAndChunking() {
        // Short payload uses flags=0x00, 1-byte length.
        val shortPdu = byteArrayOf(0x00, 0x1D, 0x0A, 0x05)
        val shortFrame = MoondropSpp.frame(shortPdu)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x04, 0x00, 0x00, 0x00, 0x1D, 0x0A, 0x05), shortFrame)

        // >255-byte payload uses flags=0x02 (LENGTH_EXTENSION) + 2-byte big-endian length.
        val longPdu = ByteArray(4 + 260).also {
            it[0] = 0x00; it[1] = 0x1D; it[2] = 0x0A; it[3] = 0x06
        }
        val longFrame = MoondropSpp.frame(longPdu)
        assertEquals(5 + longPdu.size, longFrame.size)
        assertEquals(0x02, longFrame[2].toInt() and 0xFF)
        assertEquals(0x01, longFrame[3].toInt() and 0xFF)
        assertEquals(0x04, longFrame[4].toInt() and 0xFF)

        // Frame extraction handles checksum flag (0x01) and strips trailing checksum from data.
        val withChecksum = byteArrayOf(0xFF.toByte(), 0x04, 0x01, 0x01, 0x00, 0x1D, 0x0B, 0x02, 0x3F, 0xAA.toByte())
        val stream = ByteArrayOutputStream().apply { write(withChecksum) }
        val popped = MoondropSpp.nextFrameFrom(stream)
        assertArrayEquals(withChecksum, popped)
        assertArrayEquals(byteArrayOf(0x3F), MoondropSpp.extractData(popped!!))

        // matchesResponse requires exact feature, TYPE_RESPONSE (2), and command.
        val req = byteArrayOf(0x00, 0x1D, 0x0A, 0x05)
        val okResp = MoondropSpp.frame(byteArrayOf(0x00, 0x1D, 0x0B, 0x05, 0x00))
        val notif = MoondropSpp.frame(byteArrayOf(0x00, 0x1D, 0x0A, 0x81.toByte(), 0x01))
        val wrongCmd = MoondropSpp.frame(byteArrayOf(0x00, 0x1D, 0x0B, 0x01, 0x00))
        val errorPkt = MoondropSpp.frame(byteArrayOf(0x00, 0x1D, 0x0B, 0x85.toByte(), 0x02))
        assertTrue(MoondropSpp.matchesResponse(okResp, req))
        assertFalse(MoondropSpp.matchesResponse(notif, req))
        assertFalse(MoondropSpp.matchesResponse(wrongCmd, req))
        assertFalse(MoondropSpp.matchesResponse(errorPkt, req))

        // Preset list preserves 0x3F (63 = PreSetType.USER).
        val presets = MoondropSpp.parsePresetIds(byteArrayOf(0x06, 0x00, 0x01, 0x02, 0x03, 0x04, 0x3F))
        assertArrayEquals(intArrayOf(0, 1, 2, 3, 4, 0x3F), presets)

        // >7 bands are split into <=7-band chunks with preamp preserved in every chunk.
        val tenBandProfile = MoondropEq.Profile(
            -3.0f,
            (0 until 10).map { MoondropEq.Band(100 + it * 200, (it - 5) * 0.5f, 1.0f) }.toMutableList()
        )
        val full = MoondropEq.encode(tenBandProfile)
        val chunks = MoondropSpp.splitWriteChunks(full)
        assertEquals(2, chunks.size)
        assertEquals(0, chunks[0][0].toInt() and 0xFF)
        assertEquals(6, chunks[0][1].toInt() and 0xFF)
        assertEquals(4 + 7 * 7, chunks[0].size)
        assertEquals(7, chunks[1][0].toInt() and 0xFF)
        assertEquals(9, chunks[1][1].toInt() and 0xFF)
        assertEquals(4 + 3 * 7, chunks[1].size)
        assertEquals(full[2], chunks[1][2])
        assertEquals(full[3], chunks[1][3])
    }

    @Test
    fun batteryStore_rejectsUnknown255AndSupportsSingleDevice() {
        val mac = "AA:BB:CC:DD:EE:01"
        BatteryStore.clearGaia(mac)
        try {
            BatteryStore.setGaiaLevel(mac, GaiaConstants.BATTERY_LEFT, 255)
            BatteryStore.setGaiaLevel(mac, GaiaConstants.BATTERY_SINGLE, 255)
            assertEquals(-1, BatteryStore.getGaiaLeft(mac))
            assertEquals(-1, BatteryStore.getGaiaSingle(mac))

            BatteryStore.setGaiaLevel(mac, GaiaConstants.BATTERY_SINGLE, 85)
            assertEquals(85, BatteryStore.getGaiaSingle(mac))
            assertEquals(85, BatteryStore.get(mac))
        } finally {
            BatteryStore.clearGaia(mac)
        }
    }

    @Test
    fun packetHandler_acceptsBatteryDiscoveryAndNotificationsAndAudioCurationToggleNotif() {
        val probe = CapabilityProbe(Handler(), { true }, { true }) { _, _, _ -> }
        val discoveredBatteries = ArrayList<IntArray>()
        val broadcasts = ArrayList<Pair<Int, Int>>()
        val handler = GaiaPacketHandler(
            Handler(), { null }, { null }, probe,
            { AncProfileLib.DEFAULT_MAP }, { null },
            { l, r -> broadcasts.add(l to r) },
            { null },
            onSupportedBatteries = { discoveredBatteries.add(it) }
        )

        // GET_SUPPORTED_BATTERIES response (cmd=0) and notification (cmd=0)
        handler.handlePacket(GaiaCommands.v3PacketVendor(
            GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_BATTERY,
            GaiaConstants.TYPE_RESPONSE, GaiaConstants.CMD_GET_SUPPORTED_BATTERIES,
            byteArrayOf(1, 2, 3)
        ))
        assertEquals(1, discoveredBatteries.size)
        assertArrayEquals(intArrayOf(1, 2, 3), discoveredBatteries[0])

        handler.handlePacket(GaiaCommands.v3PacketVendor(
            GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_BATTERY,
            GaiaConstants.TYPE_NOTIFICATION, GaiaConstants.CMD_GET_SUPPORTED_BATTERIES,
            byteArrayOf(0)
        ))
        assertEquals(2, discoveredBatteries.size)
        assertArrayEquals(intArrayOf(0), discoveredBatteries[1])

        // Battery notification (cmd=1) filters out 255 (unknown) while accepting valid levels.
        handler.handlePacket(GaiaCommands.v3PacketVendor(
            GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_BATTERY,
            GaiaConstants.TYPE_NOTIFICATION, GaiaConstants.CMD_GET_BATTERY_LEVELS,
            byteArrayOf(1, 80, 2, 0xFF.toByte())
        ))
        assertEquals(listOf(80 to -1), broadcasts)

        // AudioCuration V1_TOGGLE_CONFIGURATION notification (cmd=3) confirms path.
        probe.startProbes()
        handler.handlePacket(GaiaCommands.v3PacketVendor(
            GaiaConstants.GAIA_VENDOR, GaiaConstants.F_AUDIO_CURATION,
            GaiaConstants.TYPE_NOTIFICATION, 0x03,
            byteArrayOf(2, 1, 0, 0)
        ))
        assertEquals(GaiaCommands.ANC_PATH_AUDIO_CURATION, probe.ancPath)
    }

    @Test
    fun rfcommFramer_preservesFullAudioCurationModePayloadOverBareStream() {
        val framer = GaiaRfcommFramer()
        val acMode4 = GaiaCommands.v3PacketVendor(
            GaiaConstants.GAIA_VENDOR, GaiaConstants.F_AUDIO_CURATION,
            GaiaConstants.TYPE_RESPONSE, GaiaConstants.CMD_AC_GET_MODE,
            byteArrayOf(2, 1, 0, 3)
        )
        val acNotif5 = GaiaCommands.v3PacketVendor(
            GaiaConstants.GAIA_VENDOR, GaiaConstants.F_AUDIO_CURATION,
            GaiaConstants.TYPE_NOTIFICATION, 0x01,
            byteArrayOf(1, 2, 0, 4, 1)
        )
        assertArrayEquals(acMode4, framer.feed(acMode4, true).single())
        assertArrayEquals(acNotif5, framer.feed(acNotif5, true).single())
    }

    @Test
    fun airohaBleWrapper_usesPayloadLengthAndPreferNoResponseWriteMode() {
        // 6-byte PDU (4B GAIA header + 2B payload) -> Airoha header length byte is 2 (PDU.size - 4).
        val pdu = byteArrayOf(0x00, 0x1D, 0x1B, 0x01, 0x01, 0x50)
        val wrapped = GaiaBleClient.wrapAirohaBle(pdu)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x01, 0x00, 0x02) + pdu, wrapped)
        assertArrayEquals(pdu, GaiaBleClient.unwrapAirohaBle(wrapped))
        // 4-byte header-only PDU -> Airoha header length byte is 0.
        val headerOnly = byteArrayOf(0x00, 0x1D, 0x00, 0x01)
        val wrappedHeaderOnly = GaiaBleClient.wrapAirohaBle(headerOnly)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x01, 0x00, 0x00) + headerOnly, wrappedHeaderOnly)
        assertArrayEquals(headerOnly, GaiaBleClient.unwrapAirohaBle(wrappedHeaderOnly))
        // Wrong length (e.g. full PDU size instead of payload size) is rejected, unwrapped PDU returns null.
        assertNull(GaiaBleClient.unwrapAirohaBle(byteArrayOf(0xFF.toByte(), 0x01, 0x00, 0x06) + pdu))
        assertNull(GaiaBleClient.unwrapAirohaBle(pdu))

        val bothProps = BluetoothGattCharacteristic.PROPERTY_WRITE or
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        val seen = ArrayList<Int>()
        assertTrue(GaiaBleClient.submitGattWrite(bothProps, preferNoResponse = true) {
            seen.add(it); true
        })
        assertEquals(listOf(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE), seen)
    }

    @Test
    fun eqPresetStore_preservesFilterTypesAndDefaultsLegacyJson() {
        val profile = MoondropEq.Profile(
            preampDb = -1.5f,
            bands = mutableListOf(
                MoondropEq.Band(80, 2.0f, 0.7f, filterType = 4),
                MoondropEq.Band(1000, -1.0f, 1.5f, filterType = 13)
            )
        )
        val preset = EqPresetStore.fromProfile("Custom", "id-1", profile, 1234L)
        val json = EqPresetStore.encode(listOf(preset))
        val decoded = EqPresetStore.decode(json)
        assertEquals(1, decoded.size)
        val restored = EqPresetStore.toProfile(decoded[0])
        assertEquals(listOf(4, 13), restored.bands.map { it.filterType })

        // Legacy JSON without "t" defaults filterType to 0.
        val legacyJson = """[{"id":"old","name":"Old","preamp":0,"bands":[{"f":100,"g":1.0,"q":0.7}],"at":1}]"""
        val legacy = EqPresetStore.decode(legacyJson)
        assertEquals(1, legacy.size)
        assertEquals(0, legacy[0].bands[0].filterType)
    }

    @Test
    fun capabilityProbe_responseDiscoveredFeatureTriggersNotificationCallback() {
        val discovered = ArrayList<Set<Int>>()
        val probe = CapabilityProbe(
            Handler(), { true }, { true },
            onFeaturesDiscovered = { discovered.add(it) }
        ) { _, _, _ -> }
        probe.onFeatureResponseSeen(GaiaConstants.FEATURE_BATTERY)
        probe.onFeatureResponseSeen(GaiaConstants.FEATURE_BATTERY) // duplicate does not re-fire
        assertEquals(1, discovered.size)
        assertTrue(GaiaConstants.FEATURE_BATTERY in discovered[0])
    }

    @Test
    fun capabilityProbe_retrySendsUnwrappedAndFallbackAndReissueAncProbesWorks() {
        val posted = ArrayList<Pair<Long, Runnable>>()
        val sent = ArrayList<Pair<Int, Int>>()
        var fallbackInvoked = false
        val probe = CapabilityProbe(
            Handler(), { true }, { true },
            onRetryProbe = { fallbackInvoked = true },
            postDelayed = { r, d -> posted.add(d to r) }
        ) { feature, cmd, _ -> sent.add(feature to cmd) }

        probe.startProbes()
        val retryTask = posted.single { it.first == 3500L }.second
        sent.clear()
        posted.clear()

        retryTask.run()
        assertTrue(fallbackInvoked)
        // Unwrapped BASIC probes still run on retry for slow Qualcomm devices.
        assertEquals(
            listOf(
                GaiaConstants.FEATURE_BASIC to GaiaConstants.CMD_GET_SUPPORTED_FEATURES,
                GaiaConstants.FEATURE_BASIC to GaiaConstants.CMD_GET_VARIANT
            ),
            sent
        )

        // When a real Airoha reply later enables framing, reissueAncProbes schedules all 4 ANC probes.
        posted.clear()
        sent.clear()
        probe.reissueAncProbes()
        assertEquals(4, posted.size)
        posted.forEach { it.second.run() }
        assertTrue(sent.contains(GaiaConstants.F_AUDIO_CURATION to GaiaConstants.CMD_AC_GET_MODE))
        assertTrue(sent.contains(GaiaConstants.FEATURE_ANC_V2 to GaiaConstants.CMD_GET_CURRENT_MODE))

        // Once ancPath is resolved, reissueAncProbes is a no-op.
        probe.handleFeatureResponse(byteArrayOf(0, 8, 1))
        posted.clear()
        probe.reissueAncProbes()
        assertTrue(posted.isEmpty())
    }

    @Test
    fun airohaFallback_keepsUnwrappedForSlowDevicesAndFlipsOnlyOnWrappedReply() {
        GaiaBleClient.instance = null
        val client = GaiaBleClient.getInstance()
        try {
            val writes = ArrayList<ByteArray>()
            client.gattWriter = { _, _ -> true }
            val cmdChar = object : BluetoothGattCharacteristic(
                UUID.randomUUID(), BluetoothGattCharacteristic.PROPERTY_WRITE, 0
            ) {
                override fun setValue(value: ByteArray): Boolean {
                    writes.add(value.clone())
                    return true
                }
            }
            val gatt = BluetoothGatt::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            val cls = GaiaBleClient::class.java
            cls.getDeclaredField("gatt").apply { isAccessible = true }.set(client, gatt)
            cls.getDeclaredField("cmdChar").apply { isAccessible = true }.set(client, cmdChar)
            cls.getDeclaredField("connected").apply { isAccessible = true }.setBoolean(client, true)
            val queue = cls.getDeclaredField("gattOperations").apply { isAccessible = true }
                .get(client) as GattOperationQueue
            queue.open(gatt)
            val framingField = cls.getDeclaredField("useAirohaBleFraming").apply { isAccessible = true }

            // Retry fallback sends wrapped BASIC probes but does NOT flip sticky framing flag.
            client.sendAirohaProbeFallback()
            assertFalse(framingField.getBoolean(client))
            assertEquals(1, writes.size)
            assertArrayEquals(
                byteArrayOf(0xFF.toByte(), 0x01, 0x00, 0x00, 0x00, 0x1D, 0x00, 0x01),
                writes[0]
            )
            // Drain the two wrapped probe writes.
            assertTrue(queue.complete(gatt, GattOperationQueue.Kind.WRITE, cmdChar, 0))
            assertEquals(2, writes.size)
            assertArrayEquals(
                byteArrayOf(0xFF.toByte(), 0x01, 0x00, 0x00, 0x00, 0x1D, 0x00, 0x04),
                writes[1]
            )
            assertTrue(queue.complete(gatt, GattOperationQueue.Kind.WRITE, cmdChar, 0))

            // Subsequent commands for a slow Qualcomm device still go out unwrapped.
            val samplePdu = byteArrayOf(0x00, 0x1D, 0x1B, 0x01, 0x01)
            client.sendGaia(samplePdu)
            assertArrayEquals(samplePdu, writes.last())
            assertTrue(queue.complete(gatt, GattOperationQueue.Kind.WRITE, cmdChar, 0))

            // Only a genuine wrapped reply flips sticky Airoha framing on.
            val rxChar = object : BluetoothGattCharacteristic(UUID.randomUUID(), 0, 0) {
                private var v: ByteArray = ByteArray(0)
                override fun setValue(value: ByteArray): Boolean { v = value; return true }
                override fun getValue(): ByteArray = v
            }
            val wrappedVariantReply = GaiaBleClient.wrapAirohaBle(
                byteArrayOf(0x00, 0x1D, 0x01, 0x04, 0x41, 0x42)
            )
            rxChar.value = wrappedVariantReply
            val cb = cls.getDeclaredField("gattCallback").apply { isAccessible = true }
                .get(client) as BluetoothGattCallback
            cb.onCharacteristicChanged(gatt, rxChar)
            assertTrue(framingField.getBoolean(client))

            client.sendGaia(samplePdu)
            assertArrayEquals(GaiaBleClient.wrapAirohaBle(samplePdu), writes.last())
            assertTrue(queue.complete(gatt, GattOperationQueue.Kind.WRITE, cmdChar, 0))

            // An unwrapped 00 1D reply clears Airoha framing back to false.
            rxChar.value = byteArrayOf(0x00, 0x1D, 0x01, 0x04, 0x41, 0x42)
            cb.onCharacteristicChanged(gatt, rxChar)
            assertFalse(framingField.getBoolean(client))
        } finally {
            client.disconnect()
            GaiaBleClient.instance = null
        }
    }

    @Test
    fun gattOperationQueue_optionalMtuTimeoutAdvancesSessionWithoutFailure() {
        val tasks = linkedMapOf<Runnable, Long>()
        var now = 0L
        val failures = ArrayList<String>()
        val skipped = ArrayList<String>()
        val queue = GattOperationQueue(
            { r, ms -> tasks[r] = now + ms },
            { tasks.remove(it) },
            failures::add
        )
        val session = Any()
        val target = Any()
        queue.open(session)
        assertTrue(queue.enqueue(
            session, GattOperationQueue.Kind.MTU, target,
            onRejected = skipped::add, skipOnTimeout = true, timeoutMs = 3_000L
        ) { true })
        var ready = false
        queue.whenIdle(session) { ready = true }

        now += 3_000L
        tasks.filterValues { it <= now }.keys.toList().forEach { tasks.remove(it); it.run() }

        assertTrue(failures.isEmpty())
        assertEquals(1, skipped.size)
        assertTrue(ready)
        // Late onMtuChanged is harmlessly ignored.
        assertFalse(queue.complete(session, GattOperationQueue.Kind.MTU, target, 0))
    }

    @Test
    fun moondropSpp_matchesErrorAndCustomPresetCandidatesAvoidRealPresets() {
        val reqCurve = byteArrayOf(0x00, 0x1D, 0x0A, 0x05)
        val errCurve = MoondropSpp.frame(byteArrayOf(0x00, 0x1D, 0x0B, 0x85.toByte(), 0x01))
        val errOther = MoondropSpp.frame(byteArrayOf(0x00, 0x1D, 0x0B, 0x81.toByte(), 0x01))
        val notifCurve = MoondropSpp.frame(byteArrayOf(0x00, 0x1D, 0x0A, 0x85.toByte(), 0x01))
        assertTrue(MoondropSpp.matchesError(errCurve, reqCurve))
        assertFalse(MoondropSpp.matchesError(errOther, reqCurve))
        assertFalse(MoondropSpp.matchesError(notifCurve, reqCurve))

        // Device advertising 0x3F must never fall back to real preset 0x03.
        assertArrayEquals(
            intArrayOf(0x3F),
            MoondropSpp.customPresetCandidates(intArrayOf(0, 1, 2, 3, 4, 0x3F))
        )
        // Device advertising 0..3 without 0x3F skips real preset 3.
        assertArrayEquals(
            intArrayOf(0x3F, 0xFF),
            MoondropSpp.customPresetCandidates(intArrayOf(0, 1, 2, 3))
        )
        // Device advertising 0..2 without 0x3F can still probe 0x03 and 0xFF.
        assertArrayEquals(
            intArrayOf(0x3F, 0x03, 0xFF),
            MoondropSpp.customPresetCandidates(intArrayOf(0, 1, 2))
        )
    }
}
