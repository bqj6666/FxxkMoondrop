package com.fxxkmoondrop.secret

import android.os.Handler
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BatteryFixRegressionTest {

    private var client: GaiaBleClient? = null
    private val trackedAddrs = listOf(
        "24:01:30:B5:9C:39",
        "24:01:30:b5:9c:39",
        "24:01:30:B5:C9:39",
        "AA:BB:CC:DD:11:22"
    )

    @Before
    fun clearStoreBefore() {
        clearBatteryStore()
    }

    @After
    fun tearDown() {
        client?.shutdown()
        client = null
        GaiaBleClient.instance = null
        GaiaBleClient.setSimConnected(false)
        clearBatteryStore()
    }

    private fun clearBatteryStore() {
        for (a in trackedAddrs) {
            BatteryStore.set(a, -1)
            BatteryStore.clearGaia(a)
        }
    }

    private fun receivePacket(handler: GaiaPacketHandler, feature: Int, command: Int, payload: ByteArray) {
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR,
                feature,
                GaiaCommands.TYPE_RESPONSE,
                command,
                payload
            )
        )
    }

    @Test
    fun `CapabilityProbe hasAuthoritativeFeatureList distinguishes partial responses from full list`() {
        val probe = CapabilityProbe(Handler(), { true }, { true }) { _, _, _ -> }
        assertFalse(probe.hasAuthoritativeFeatureList())

        // Unsolicited/opportunistic AudioCuration response marks partial evidence, not complete list.
        probe.onFeatureResponseSeen(GaiaConstants.F_AUDIO_CURATION)
        assertTrue(probe.hasFeatures())
        assertFalse(probe.hasAuthoritativeFeatureList())

        // Truncated bitmap does not produce an authoritative complete list.
        probe.handleFeatureResponse(byteArrayOf(0, 0, 0, 4, 0x12, 0x34))
        assertFalse(probe.hasAuthoritativeFeatureList())

        // Complete pair-list pagination sets featureListComplete = true.
        probe.reset()
        assertFalse(probe.hasAuthoritativeFeatureList())
        probe.handleFeatureResponse(byteArrayOf(1, GaiaConstants.F_AUDIO_CURATION.toByte(), 1))
        assertFalse(probe.hasAuthoritativeFeatureList())
        probe.handleFeatureResponse(
            byteArrayOf(0, GaiaConstants.FEATURE_BATTERY.toByte(), 1),
            GaiaCommands.C_BASIC_GET_SUPPORTED_FEATURES_NEXT
        )
        assertTrue(probe.hasAuthoritativeFeatureList())

        // Single-page complete bitmap sets featureListComplete = true, and reset() clears it.
        probe.reset()
        assertFalse(probe.hasAuthoritativeFeatureList())
        probe.handleFeatureResponse(byteArrayOf(0, 0, 0x20, 0x01))
        assertTrue(probe.hasAuthoritativeFeatureList())
        probe.reset()
        assertFalse(probe.hasAuthoritativeFeatureList())

        // Timed-out continuation leaves featureListComplete = false.
        val timeoutField = CapabilityProbe::class.java.getDeclaredField("featurePageTimeout").apply { isAccessible = true }
        probe.handleFeatureResponse(byteArrayOf(1, 0x08, 1))
        (timeoutField.get(probe) as Runnable).run()
        assertTrue(probe.probeDone)
        assertTrue(probe.probeTruncated)
        assertFalse(probe.hasAuthoritativeFeatureList())
    }

    @Test
    fun `GaiaPacketHandler battery parsing records support handles single earbud and sanitizes 0xFF`() {
        val probe = CapabilityProbe(Handler(), { true }, { true }) { _, _, _ -> }
        val broadcasts = ArrayList<Pair<Int, Int>>()
        val packets = GaiaPacketHandler(
            Handler(),
            { null },
            { null },
            probe,
            { AncProfileLib.DEFAULT_MAP },
            { null },
            { l, r -> broadcasts.add(l to r) },
            { null }
        )

        // Left=100%, Right=0% (right earbud in case)
        receivePacket(
            packets,
            GaiaConstants.FEATURE_BATTERY,
            GaiaConstants.CMD_GET_BATTERY_LEVELS,
            byteArrayOf(1, 100, 2, 0)
        )
        assertTrue(probe.hasFeature(GaiaConstants.FEATURE_BATTERY))
        assertEquals(100 to 0, broadcasts.last())

        // Left=0%, Right=90% (left earbud in case)
        receivePacket(
            packets,
            GaiaConstants.FEATURE_BATTERY,
            GaiaConstants.CMD_GET_BATTERY_LEVELS,
            byteArrayOf(1, 0, 2, 90)
        )
        assertEquals(0 to 90, broadcasts.last())

        // 0xFF unavailable must sanitize to -1 rather than forwarding 255
        receivePacket(
            packets,
            GaiaConstants.FEATURE_BATTERY,
            GaiaConstants.CMD_GET_BATTERY_LEVELS,
            byteArrayOf(1, 0xFF.toByte(), 2, 80)
        )
        assertEquals(-1 to 80, broadcasts.last())
    }

    @Test
    fun `GaiaBleClient fetchBatteryLevels queries under partial evidence and skips only on authoritative list without battery`() {
        val c = GaiaBleClient::class.java.getDeclaredConstructor(Function0::class.java)
            .apply { isAccessible = true }
            .newInstance({ 0L })
        client = c
        GaiaBleClient.instance = c
        GaiaBleClient.setSimConnected(false)

        val field = { name: String ->
            GaiaBleClient::class.java.getDeclaredField(name).apply { isAccessible = true }
        }
        val socket = FakeRfcommSocket()
        val transport = GaiaRfcommTransport({ it() }, {}, {}, { error("unexpected transport error: $it") })
        assertTrue(transport.connectSocket(socket))
        field("rfcommTransport").set(c, transport)
        field("useRfcomm").setBoolean(c, true)
        field("connected").setBoolean(c, true)
        field("gaiaReady").setBoolean(c, true)

        val probe = field("probe").get(c) as CapabilityProbe
        fun outgoingCount(): Int = GaiaRfcommFramer().feed(socket.outputStream.toByteArray(), true).size

        // Case 1: Only AudioCuration response seen (BLE GATT without GET_SUPPORTED_FEATURES) -> must still query battery.
        probe.onFeatureResponseSeen(GaiaConstants.F_AUDIO_CURATION)
        c.fetchBatteryLevels()
        val firstPackets = GaiaRfcommFramer().feed(socket.outputStream.toByteArray(), true)
        assertEquals(1, firstPackets.size)
        val expectedQuery = GaiaCommands.v3Packet(
            GaiaConstants.FEATURE_BATTERY,
            GaiaConstants.CMD_GET_BATTERY_LEVELS,
            byteArrayOf(GaiaConstants.BATTERY_LEFT.toByte(), GaiaConstants.BATTERY_RIGHT.toByte())
        )
        assertArrayEquals(expectedQuery, firstPackets[0])

        // Case 2: Authoritative complete GET_SUPPORTED_FEATURES list without FEATURE_BATTERY -> skip query.
        probe.reset()
        probe.handleFeatureResponse(byteArrayOf(0, GaiaConstants.F_AUDIO_CURATION.toByte(), 1))
        assertTrue(probe.hasAuthoritativeFeatureList())
        assertFalse(probe.hasFeature(GaiaConstants.FEATURE_BATTERY))
        c.fetchBatteryLevels()
        assertEquals(1, outgoingCount())

        // Case 3: Authoritative complete list including FEATURE_BATTERY -> send query.
        probe.reset()
        probe.handleFeatureResponse(byteArrayOf(0, GaiaConstants.FEATURE_BATTERY.toByte(), 1))
        assertTrue(probe.hasAuthoritativeFeatureList())
        assertTrue(probe.hasFeature(GaiaConstants.FEATURE_BATTERY))
        c.fetchBatteryLevels()
        assertEquals(2, outgoingCount())
    }

    @Test
    fun `BatteryStore normalizes MAC casing clears on invalid 255 and resolves sibling and system fallback`() {
        val leUpper = "24:01:30:B5:9C:39"
        val leLower = "24:01:30:b5:9c:39"
        val brUpper = "24:01:30:B5:C9:39"

        // Out-of-range 255 clears previously stored GAIA reading.
        BatteryStore.setGaiaLevel(leLower, 1, 60)
        assertEquals(60, BatteryStore.getGaiaLeft(leUpper))
        BatteryStore.setGaiaLevel(leUpper, 1, 255)
        assertEquals(-1, BatteryStore.getGaiaLeft(leLower))

        // Single-earbud wear on primary LE MAC (L=100, R=0 in case) takes precedence over system fallback.
        BatteryStore.setGaiaLevel(leLower, 1, 100)
        BatteryStore.setGaiaLevel(leLower, 2, 0)
        BatteryStore.set(brUpper, 95)
        val snapLe = BatteryStore.resolve(leUpper, brUpper)
        assertTrue(snapLe.hasGaia)
        assertEquals(100, snapLe.left)
        assertEquals(0, snapLe.right)
        assertEquals(95, snapLe.system)
        assertTrue(BatteryStore.isSideConnected(leUpper, 1))
        assertFalse(BatteryStore.isSideConnected(leUpper, 2))

        // Fallback to sibling BR/EDR MAC GAIA cache when primary LE MAC has none.
        BatteryStore.clearGaia(leUpper)
        BatteryStore.setGaiaLevel(brUpper, 1, 0)
        BatteryStore.setGaiaLevel(brUpper, 2, 75)
        val snapSibling = BatteryStore.resolve(leLower, brUpper)
        assertTrue(snapSibling.hasGaia)
        assertEquals(0, snapSibling.left)
        assertEquals(75, snapSibling.right)

        // Fallback to BR/EDR system battery when neither MAC has GAIA values.
        BatteryStore.clearGaia(brUpper)
        val snapSys = BatteryStore.resolve(leUpper, brUpper)
        assertFalse(snapSys.hasGaia)
        assertEquals(-1, snapSys.left)
        assertEquals(-1, snapSys.right)
        assertEquals(95, snapSys.system)
    }
}
