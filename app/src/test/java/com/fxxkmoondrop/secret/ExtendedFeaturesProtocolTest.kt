package com.fxxkmoondrop.secret

import android.os.Handler
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExtendedFeaturesProtocolTest {

    private lateinit var client: GaiaBleClient
    private lateinit var socket: FakeRfcommSocket

    @Before
    fun setup() {
        DeviceFeatures.clear()
        ExtendedFeaturesState.clear()
        DeviceControlBridge.reset()
        GaiaBleClient.setSimConnected(false)
        client = GaiaBleClient::class.java.getDeclaredConstructor(Function0::class.java)
            .apply { isAccessible = true }
            .newInstance({ 0L })
        GaiaBleClient.instance = client
        connectRfcomm()
    }

    @After
    fun cleanup() {
        GaiaBleClient.setSimConnected(false)
        client.shutdown()
        GaiaBleClient.instance = null
        DeviceFeatures.clear()
        ExtendedFeaturesState.clear()
    }

    private fun field(name: String) =
        GaiaBleClient::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun connectRfcomm() {
        socket = FakeRfcommSocket()
        val transport = GaiaRfcommTransport({ it() }, {}, {}, { error(it) })
        assertTrue(transport.connectSocket(socket))
        field("rfcommTransport").set(client, transport)
        field("useRfcomm").setBoolean(client, true)
        field("connected").setBoolean(client, true)
        field("gaiaReady").setBoolean(client, true)
        client.setDcBridge(DeviceControlBridge)
    }

    private fun sentPackets() = GaiaRfcommFramer().feed(socket.outputStream.toByteArray(), true)

    @Test
    fun packetEncoding_matchesInternalSpecForFeatures35_34_33_31() {
        // DUAL_MIC_ENC(35 = 0x23): (0x23 << 9) = 0x4600
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x46, 0x01), GaiaCommands.dualMicEncGetState())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x46, 0x02, 0x01), GaiaCommands.dualMicEncSetState(true))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x46, 0x02, 0x00), GaiaCommands.dualMicEncSetState(false))

        // FIND_EARBUD(34 = 0x22): (0x22 << 9) = 0x4400
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x44, 0x01, 0x01), GaiaCommands.findEarbudRing(1))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x44, 0x02), GaiaCommands.findEarbudStop())
        assertThrows(IllegalArgumentException::class.java) { GaiaCommands.findEarbudRing(256) }

        // ANC_V3(33 = 0x21): (0x21 << 9) = 0x4200
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x42, 0x03), GaiaCommands.anc3GetMode())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x42, 0x04, 0x04), GaiaCommands.anc3SetMode(4))
        assertThrows(IllegalArgumentException::class.java) { GaiaCommands.anc3SetMode(5) }
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x42, 0x05), GaiaCommands.anc3GetAntiWind())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x42, 0x06, 0x01), GaiaCommands.anc3SetAntiWind(true))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x42, 0x29), GaiaCommands.anc3GetSwitchConf())
        val conf5 = byteArrayOf(1, 2, 3, 4, 5)
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x42, 0x2A, 1, 2, 3, 4, 5), GaiaCommands.anc3SetSwitchConf(conf5))
        assertThrows(IllegalArgumentException::class.java) { GaiaCommands.anc3SetSwitchConf(byteArrayOf(1, 2, 3, 4)) }

        // TOUCHV4(31 = 0x1F): (0x1F << 9) = 0x3E00
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x3E, 0x01), GaiaCommands.touch4GetKnockState())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x3E, 0x02, 0x01), GaiaCommands.touch4SetKnockState(true))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x3E, 0x03), GaiaCommands.touch4GetDefaultAction())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x3E, 0x04), GaiaCommands.touch4GetCurrentAction())
        val actions = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 7, 0)
        assertArrayEquals(
            byteArrayOf(0x00, 0x1D, 0x3E, 0x05, 0x01, 0x23, 0x45, 0x67, 0x70),
            GaiaCommands.touch4SetCurrentAction(actions)
        )
    }

    @Test
    fun touch4NibbleCodec_roundTripsAndRejectsOutOfRangeValues() {
        val actions = intArrayOf(0, 7, 3, 4, 1, 2, 5, 6, 2, 0)
        val encoded = GaiaCommands.encodeTouch4Actions(actions)
        assertArrayEquals(byteArrayOf(0x07, 0x34, 0x12, 0x56, 0x20), encoded)
        assertArrayEquals(actions, GaiaCommands.decodeTouch4Actions(encoded))

        assertNull(GaiaCommands.decodeTouch4Actions(null))
        assertNull(GaiaCommands.decodeTouch4Actions(byteArrayOf(0x01, 0x02, 0x03, 0x04)))
        assertNull(GaiaCommands.decodeTouch4Actions(byteArrayOf(0x08, 0x00, 0x00, 0x00, 0x00)))
        assertNull(GaiaCommands.decodeTouch4Actions(byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x00, 0x00)))
        assertThrows(IllegalArgumentException::class.java) {
            GaiaCommands.encodeTouch4Actions(IntArray(9))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GaiaCommands.encodeTouch4Actions(intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 0))
        }
    }

    @Test
    fun anc3PathRouting_prefersAncV3OverV2AndMapsModes0To4() {
        assertEquals(
            GaiaCommands.ANC_PATH_ANC_V3,
            GaiaCommands.ancPathFrom(setOf(GaiaCommands.F_ANC, GaiaCommands.F_ANC_V2, GaiaCommands.F_ANC_V3))
        )
        assertEquals(
            GaiaCommands.ANC_PATH_AUDIO_CURATION,
            GaiaCommands.ancPathFrom(setOf(GaiaCommands.F_AUDIO_CURATION, GaiaCommands.F_ANC_V3))
        )
        for (m in 0..4) {
            assertEquals(m, GaiaCommands.ancUiFromDev(GaiaCommands.ANC_PATH_ANC_V3, m))
            assertEquals(m, GaiaCommands.ancDevFromUi(GaiaCommands.ANC_PATH_ANC_V3, m))
        }
        assertEquals(-1, GaiaCommands.ancUiFromDev(GaiaCommands.ANC_PATH_ANC_V3, 5))
        assertEquals(-1, GaiaCommands.ancDevFromUi(GaiaCommands.ANC_PATH_ANC_V3, 5))
    }

    @Test
    fun packetHandler_validatesAndRoutesFeatures35_33_31() {
        val probe = CapabilityProbe(Handler(), { true }, { true }) { _, _, _ -> }
        val acks = mutableListOf<Pair<Int, Int>>()
        val handler = GaiaPacketHandler(
            Handler(), { null }, { null }, probe,
            { AncProfileLib.DEFAULT_MAP }, { null }, { _, _ -> }, { null },
            onExtraFeatureSetAck = { feature, cmd -> acks.add(feature to cmd) }
        )

        fun rx(feature: Int, cmd: Int, payload: ByteArray, type: Int = GaiaCommands.TYPE_RESPONSE) {
            handler.handlePacket(
                GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, feature, type, cmd, payload)
            )
        }

        // Malformed inputs supply no evidence
        rx(GaiaConstants.FEATURE_DUAL_MIC_ENC, GaiaConstants.CMD_DMIC_GET_STATE, byteArrayOf(2))
        rx(GaiaConstants.FEATURE_DUAL_MIC_ENC, GaiaConstants.CMD_DMIC_GET_STATE, byteArrayOf(1), GaiaCommands.TYPE_NOTIFICATION)
        rx(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_GET_ANTI_WIND, byteArrayOf(1, 0))
        rx(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_GET_SWITCH_CONF, byteArrayOf(1, 2, 3))
        rx(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_GET_KNOCK_STATE, byteArrayOf(9))
        rx(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_GET_CURRENT_ACTION, byteArrayOf(0x88.toByte(), 0, 0, 0, 0))
        assertFalse(ExtendedFeaturesState.isDualMicEncKnown())
        assertFalse(ExtendedFeaturesState.isAnc3AntiWindKnown())
        assertNull(ExtendedFeaturesState.getAnc3SwitchConf())
        assertFalse(ExtendedFeaturesState.isTouch4KnockKnown())
        assertNull(ExtendedFeaturesState.getTouch4CurrentActions())
        assertTrue(probe.features.isEmpty())

        // Valid responses and ANC_V3 notifications
        rx(GaiaConstants.FEATURE_DUAL_MIC_ENC, GaiaConstants.CMD_DMIC_GET_STATE, byteArrayOf(1))
        assertTrue(ExtendedFeaturesState.isDualMicEncOn())
        assertTrue(probe.hasFeature(GaiaConstants.FEATURE_DUAL_MIC_ENC))

        rx(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_NOTIFY_ANTI_WIND, byteArrayOf(1), GaiaCommands.TYPE_NOTIFICATION)
        assertTrue(ExtendedFeaturesState.isAnc3AntiWindOn())
        rx(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_NOTIFY_SWITCH_CONF, byteArrayOf(1, 2, 3, 4, 5), GaiaCommands.TYPE_NOTIFICATION)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), ExtendedFeaturesState.getAnc3SwitchConf())
        assertTrue(probe.hasFeature(GaiaConstants.FEATURE_ANC_V3))

        val defBytes = byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x70)
        val curBytes = byteArrayOf(0x10, 0x32, 0x54, 0x76, 0x07)
        rx(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_GET_KNOCK_STATE, byteArrayOf(1))
        rx(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_DEFAULT_ACTION, defBytes)
        rx(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_GET_CURRENT_ACTION, curBytes)
        assertTrue(ExtendedFeaturesState.isTouch4KnockOn())
        assertArrayEquals(intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 7, 0), ExtendedFeaturesState.getTouch4DefaultActions())
        assertArrayEquals(intArrayOf(1, 0, 3, 2, 5, 4, 7, 6, 0, 7), ExtendedFeaturesState.getTouch4CurrentActions())
        assertTrue(probe.hasFeature(GaiaConstants.FEATURE_TOUCHV4))

        // SET ACKs trigger readback callbacks
        rx(GaiaConstants.FEATURE_DUAL_MIC_ENC, GaiaConstants.CMD_DMIC_SET_STATE, byteArrayOf())
        rx(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_SET_ANTI_WIND, byteArrayOf())
        rx(GaiaConstants.FEATURE_ANC_V3, GaiaConstants.CMD_ANC3_SET_SWITCH_CONF, byteArrayOf())
        rx(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_SET_KNOCK_STATE, byteArrayOf())
        rx(GaiaConstants.FEATURE_TOUCHV4, GaiaConstants.CMD_TOUCH4_SET_CURRENT_ACTION, byteArrayOf())
        assertEquals(
            listOf(
                GaiaConstants.FEATURE_DUAL_MIC_ENC to GaiaConstants.CMD_DMIC_SET_STATE,
                GaiaConstants.FEATURE_ANC_V3 to GaiaConstants.CMD_ANC3_SET_ANTI_WIND,
                GaiaConstants.FEATURE_ANC_V3 to GaiaConstants.CMD_ANC3_SET_SWITCH_CONF,
                GaiaConstants.FEATURE_TOUCHV4 to GaiaConstants.CMD_TOUCH4_SET_KNOCK_STATE,
                GaiaConstants.FEATURE_TOUCHV4 to GaiaConstants.CMD_TOUCH4_SET_CURRENT_ACTION
            ),
            acks
        )
    }

    @Test
    fun ancSwitchConf_matchesOfficialFieldOrderAndValidatesBytes() {
        assertArrayEquals(
            arrayOf("STATE", "ANC_ON", "ANC_OFF", "TP", "ORDER"),
            GaiaCommands.ANC2_SWITCH_CONF_FIELDS
        )
        assertNull(GaiaCommands.parseAncSwitchConf(byteArrayOf(1, 1, 1, 1)))
        assertNull(GaiaCommands.parseAncSwitchConf(byteArrayOf(1, 2, 1, 1, 0)))
        assertNull(GaiaCommands.parseAncSwitchConf(byteArrayOf(1, 1, 1, 1, 6)))

        val parsed = GaiaCommands.parseAncSwitchConf(
            byteArrayOf(1, 0, 1, 0xFF.toByte(), GaiaCommands.SWITCH_ORDER_TP_OFF_ON.toByte())
        )!!
        assertEquals(1, parsed.state)
        assertEquals(0, parsed.ancOn)
        assertEquals(1, parsed.ancOff)
        assertEquals(0xFF, parsed.tp)
        assertEquals(5, parsed.order)
        val norm = parsed.normalized()
        assertEquals(0, norm.tp)

        val pkt = GaiaCommands.ancSwitchConfSetPacket(GaiaConstants.F_AUDIO_CURATION, parsed)
        assertEquals(9, pkt.size)
        assertArrayEquals(byteArrayOf(1, 0, 1, 0xFF.toByte(), 5), pkt.copyOfRange(4, 9))

        val probe = CapabilityProbe(Handler(), { true }, { true }) { _, _, _ -> }
        val acks = mutableListOf<Pair<Int, Int>>()
        val handler = GaiaPacketHandler(
            Handler(), { null }, { null }, probe,
            { AncProfileLib.DEFAULT_MAP }, { null }, { _, _ -> }, { null },
            onExtraFeatureSetAck = { f, c -> acks.add(f to c) }
        )
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR,
                GaiaConstants.F_AUDIO_CURATION,
                GaiaCommands.TYPE_RESPONSE,
                GaiaConstants.CMD_AC_GET_SWITCH_CONF,
                byteArrayOf(1, 1, 0, 1, 3)
            )
        )
        assertEquals(GaiaConstants.F_AUDIO_CURATION, ExtendedFeaturesState.getAncSwitchConfFeature())
        assertArrayEquals(byteArrayOf(1, 1, 0, 1, 3), ExtendedFeaturesState.getAncSwitchConf())

        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR,
                GaiaConstants.F_AUDIO_CURATION,
                GaiaCommands.TYPE_RESPONSE,
                GaiaConstants.CMD_AC_SET_SWITCH_CONF,
                byteArrayOf()
            )
        )
        assertEquals(
            listOf(GaiaConstants.F_AUDIO_CURATION to GaiaConstants.CMD_AC_SET_SWITCH_CONF),
            acks
        )
        ExtendedFeaturesState.clear()
        assertNull(ExtendedFeaturesState.getAncSwitchConf())
        assertEquals(-1, ExtendedFeaturesState.getAncSwitchConfFeature())
    }

    @Test
    fun clientMethodsSendExpectedFramesAndDisconnectClearsState() {
        val actions = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 7, 0)
        client.fetchDualMicEnc()
        client.setDualMicEnc(true)
        client.findEarbudRing(2)
        client.findEarbudStop()
        client.fetchAnc3AntiWind()
        client.setAnc3AntiWind(true)
        client.fetchAnc3SwitchConf()
        client.setAnc3SwitchConf(byteArrayOf(1, 2, 3, 4, 5))
        client.fetchTouch4KnockState()
        client.setTouch4KnockState(false)
        client.fetchTouch4DefaultActions()
        client.fetchTouch4CurrentActions()
        client.setTouch4CurrentActions(actions)

        val pkts = sentPackets()
        assertEquals(13, pkts.size)
        assertArrayEquals(GaiaCommands.dualMicEncGetState(), pkts[0])
        assertArrayEquals(GaiaCommands.dualMicEncSetState(true), pkts[1])
        assertArrayEquals(GaiaCommands.findEarbudRing(2), pkts[2])
        assertArrayEquals(GaiaCommands.findEarbudStop(), pkts[3])
        assertArrayEquals(GaiaCommands.anc3GetAntiWind(), pkts[4])
        assertArrayEquals(GaiaCommands.anc3SetAntiWind(true), pkts[5])
        assertArrayEquals(GaiaCommands.anc3GetSwitchConf(), pkts[6])
        assertArrayEquals(GaiaCommands.anc3SetSwitchConf(byteArrayOf(1, 2, 3, 4, 5)), pkts[7])
        assertArrayEquals(GaiaCommands.touch4GetKnockState(), pkts[8])
        assertArrayEquals(GaiaCommands.touch4SetKnockState(false), pkts[9])
        assertArrayEquals(GaiaCommands.touch4GetDefaultAction(), pkts[10])
        assertArrayEquals(GaiaCommands.touch4GetCurrentAction(), pkts[11])
        assertArrayEquals(GaiaCommands.touch4SetCurrentAction(actions), pkts[12])

        ExtendedFeaturesState.onDualMicEncState(1)
        ExtendedFeaturesState.onAnc3AntiWindState(1)
        ExtendedFeaturesState.onAnc3SwitchConf(byteArrayOf(1, 2, 3, 4, 5))
        ExtendedFeaturesState.onTouch4KnockState(1)
        ExtendedFeaturesState.onTouch4DefaultActions(actions)
        ExtendedFeaturesState.onTouch4CurrentActions(actions)
        client.disconnect()
        assertFalse(ExtendedFeaturesState.isDualMicEncKnown())
        assertFalse(ExtendedFeaturesState.isAnc3AntiWindKnown())
        assertNull(ExtendedFeaturesState.getAnc3SwitchConf())
        assertFalse(ExtendedFeaturesState.isTouch4KnockKnown())
        assertNull(ExtendedFeaturesState.getTouch4DefaultActions())
        assertNull(ExtendedFeaturesState.getTouch4CurrentActions())
        assertNull(ExtendedFeaturesState.getVoiceConf())
        assertNotNull(DeviceControlBridge)
    }

    @Test
    fun voiceProtocol_matchesOfficialV3VoicePluginLogcatAndPreservesFields() {
        // feature 14 (0x0E) << 9 = 0x1C00
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x1C, 0x01), GaiaCommands.voiceGetConf())
        assertArrayEquals(
            byteArrayOf(0x00, 0x1D, 0x1C, 0x02, 0x01, 0x14, 0x01),
            GaiaCommands.voiceSetConf(enabled = true, volume = 20, index = 1)
        )
        assertArrayEquals(
            byteArrayOf(0x00, 0x1D, 0x1C, 0x02, 0x00, 0x52, 0x01),
            GaiaCommands.voiceSetConf(enabled = false, volume = 82, index = 1)
        )
        assertThrows(IllegalArgumentException::class.java) {
            GaiaCommands.voiceSetConf(true, 101, 1)
        }

        // Parse strictly requires V2 (3B); size <= 2 is legacy voiceIndex only and returns null
        val v2 = GaiaCommands.parseVoiceConf(byteArrayOf(1, 20, 1))!!
        assertTrue(v2.enabled)
        assertEquals(20, v2.volume)
        assertEquals(1, v2.index)
        assertEquals(3, v2.format)
        assertTrue(v2.hasVolume && v2.hasIndex)

        assertNull(GaiaCommands.parseVoiceConf(byteArrayOf(0, 82)))
        assertNull(GaiaCommands.parseVoiceConf(byteArrayOf(0)))
        assertNull(GaiaCommands.parseVoiceConf(byteArrayOf(1)))
        assertNull(GaiaCommands.parseVoiceConf(null))
        assertNull(GaiaCommands.parseVoiceConf(byteArrayOf()))
        assertNull(GaiaCommands.parseVoiceConf(byteArrayOf(2, 50, 1)))
        assertNull(GaiaCommands.parseVoiceConf(byteArrayOf(1, 101, 1)))

        // Packet handler: GET parses 3B V2; GET <= 2B does not overwrite state;
        // SET response body (e.g. 1B status 0x00 or 3B) is NEVER parsed and ALWAYS triggers readback
        val probe = CapabilityProbe(Handler(), { true }, { true }) { _, _, _ -> }
        val acks = mutableListOf<Pair<Int, Int>>()
        val handler = GaiaPacketHandler(
            Handler(), { null }, { null }, probe,
            { AncProfileLib.DEFAULT_MAP }, { null }, { _, _ -> }, { null },
            onExtraFeatureSetAck = { feature, cmd -> acks.add(feature to cmd) }
        )
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_VOICE, GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_VOICE_GET_CONF, byteArrayOf(1, 20, 1))
        )
        assertTrue(probe.hasFeature(GaiaConstants.FEATURE_VOICE))
        assertEquals(v2, ExtendedFeaturesState.getVoiceConf())

        handler.handlePacket(
            GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_VOICE, GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_VOICE_GET_CONF, byteArrayOf(0))
        )
        assertEquals(v2, ExtendedFeaturesState.getVoiceConf())

        handler.handlePacket(
            GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_VOICE, GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_VOICE_SET_CONF, byteArrayOf(0))
        )
        assertEquals(v2, ExtendedFeaturesState.getVoiceConf())

        handler.handlePacket(
            GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_VOICE, GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_VOICE_SET_CONF, byteArrayOf(0, 82, 1))
        )
        assertEquals(v2, ExtendedFeaturesState.getVoiceConf())

        handler.handlePacket(
            GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_VOICE, GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_VOICE_SET_CONF, byteArrayOf())
        )
        assertEquals(
            listOf(
                GaiaConstants.FEATURE_VOICE to GaiaConstants.CMD_VOICE_SET_CONF,
                GaiaConstants.FEATURE_VOICE to GaiaConstants.CMD_VOICE_SET_CONF,
                GaiaConstants.FEATURE_VOICE to GaiaConstants.CMD_VOICE_SET_CONF
            ),
            acks
        )

        // Unknown conf refuses writes so volume/index cannot be wiped
        ExtendedFeaturesState.clear()
        client.setVoiceEnabled(true)
        client.setVoiceVolume(70)
        assertTrue(sentPackets().isEmpty())

        // Known conf preserves untouched fields on both switch toggle and volume change;
        // optimistic SET state is kept immediately so rapid slider/switch actions don't snap back or lose toggles
        ExtendedFeaturesState.onVoiceConf(GaiaCommands.VoiceConf(enabled = true, volume = 20, index = 1, format = 3))
        client.setVoiceEnabled(false)
        client.setVoiceVolume(150) // clamped to 100, preserves enabled=false
        val pkts = sentPackets()
        assertEquals(2, pkts.size)
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x1C, 0x02, 0x00, 0x14, 0x01), pkts[0])
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x1C, 0x02, 0x00, 0x64, 0x01), pkts[1])
        assertEquals(GaiaCommands.VoiceConf(enabled = false, volume = 100, index = 1, format = 3), ExtendedFeaturesState.getVoiceConf())
        assertTrue(ExtendedFeaturesState.isVoiceSetPending())

        // First ACK leaves one write pending; stale GET must still be suppressed
        assertFalse(ExtendedFeaturesState.onVoiceSetAck())
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_VOICE, GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_VOICE_GET_CONF, byteArrayOf(1, 20, 1))
        )
        assertEquals(100, ExtendedFeaturesState.getVoiceVolume())
        assertFalse(ExtendedFeaturesState.isVoiceEnabled())

        // Final ACK releases pending guard so device readback settles to quantized firmware value
        assertTrue(ExtendedFeaturesState.onVoiceSetAck())
        assertFalse(ExtendedFeaturesState.isVoiceSetPending())
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_VOICE, GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_VOICE_GET_CONF, byteArrayOf(0, 93, 1))
        )
        assertEquals(93, ExtendedFeaturesState.getVoiceVolume())
        assertFalse(ExtendedFeaturesState.isVoiceEnabled())

        // If ACK is dropped, pending guard expires automatically after TTL
        val optimistic = GaiaCommands.VoiceConf(enabled = true, volume = 40, index = 1, format = 3)
        assertTrue(ExtendedFeaturesState.markVoiceSetPending(optimistic, nowMs = 1000L, ttlMs = 2000L))
        assertFalse(ExtendedFeaturesState.onVoiceConfFromDevice(v2, nowMs = 2500L))
        assertEquals(40, ExtendedFeaturesState.getVoiceVolume())
        assertTrue(ExtendedFeaturesState.onVoiceConfFromDevice(v2, nowMs = 3001L))
        assertEquals(20, ExtendedFeaturesState.getVoiceVolume())
    }

    @Test
    fun touch2AndTouch3_codecRoutingAndUnknownNibblePreservation() {
        // FIND_EARBUD targets verified from official Lua1;.c
        assertEquals(0, GaiaConstants.FIND_TARGET_LEFT)
        assertEquals(1, GaiaConstants.FIND_TARGET_RIGHT)
        assertEquals(2, GaiaConstants.FIND_TARGET_BOTH)
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x44, 0x01, 0x00), GaiaCommands.findEarbudRing(GaiaConstants.FIND_TARGET_LEFT))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x44, 0x01, 0x01), GaiaCommands.findEarbudRing(GaiaConstants.FIND_TARGET_RIGHT))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x44, 0x01, 0x02), GaiaCommands.findEarbudRing(GaiaConstants.FIND_TARGET_BOTH))

        // TOUCHV2 (22 = 0x16): (0x16 << 9) = 0x2C00, 5B = 10 nibbles (preserves 8..15)
        val t2 = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 15)
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x2C, 0x01), GaiaCommands.touch2GetDefaultAction())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x2C, 0x02), GaiaCommands.touch2GetCurrentAction())
        assertArrayEquals(
            byteArrayOf(0x00, 0x1D, 0x2C, 0x03, 0x01, 0x23, 0x45, 0x67, 0x8F.toByte()),
            GaiaCommands.touch2SetCurrentAction(t2)
        )
        assertArrayEquals(t2, GaiaCommands.decodeTouchNibbleActions(byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x8F.toByte()), 5))
        assertNull(GaiaCommands.decodeTouchNibbleActions(byteArrayOf(0x01, 0x23, 0x45, 0x67), 5))
        assertThrows(IllegalArgumentException::class.java) {
            GaiaCommands.encodeTouchNibbleActions(intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 16, 0), 5)
        }

        // TOUCHV3 (26 = 0x1A): (0x1A << 9) = 0x3400, 7B = 14 nibbles (preserves 8..15)
        val t3 = intArrayOf(1, 1, 2, 3, 6, 6, 7, 7, 0, 0, 9, 10, 14, 15)
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x34, 0x01), GaiaCommands.touch3GetDefaultAction())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x34, 0x02), GaiaCommands.touch3GetCurrentAction())
        assertArrayEquals(
            byteArrayOf(0x00, 0x1D, 0x34, 0x03, 0x11, 0x23, 0x66, 0x77, 0x00, 0x9A.toByte(), 0xEF.toByte()),
            GaiaCommands.touch3SetCurrentAction(t3)
        )
        assertArrayEquals(
            t3,
            GaiaCommands.decodeTouchNibbleActions(byteArrayOf(0x11, 0x23, 0x66, 0x77, 0x00, 0x9A.toByte(), 0xEF.toByte()), 7)
        )
        assertNull(GaiaCommands.decodeTouchNibbleActions(byteArrayOf(0x11, 0x23, 0x66, 0x77, 0x00, 0x9A.toByte()), 7))

        // Packet handler routing + SET ACK readback for TOUCHV2 and TOUCHV3
        val probe = CapabilityProbe(Handler(), { true }, { true }) { _, _, _ -> }
        val acks = mutableListOf<Pair<Int, Int>>()
        val handler = GaiaPacketHandler(
            Handler(), { null }, { null }, probe,
            { AncProfileLib.DEFAULT_MAP }, { null }, { _, _ -> }, { null },
            onExtraFeatureSetAck = { feature, cmd -> acks.add(feature to cmd) }
        )
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_TOUCHV2,
                GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_TOUCH2_GET_DEFAULT_ACTION,
                byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x8F.toByte())
            )
        )
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_TOUCHV2,
                GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_TOUCH2_GET_CURRENT_ACTION,
                byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x8F.toByte())
            )
        )
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_TOUCHV2,
                GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_TOUCH2_SET_CURRENT_ACTION,
                byteArrayOf()
            )
        )
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_TOUCHV3,
                GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_TOUCH3_GET_DEFAULT_ACTION,
                byteArrayOf(0x11, 0x23, 0x66, 0x77, 0x00, 0x9A.toByte(), 0xEF.toByte())
            )
        )
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_TOUCHV3,
                GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_TOUCH3_GET_CURRENT_ACTION,
                byteArrayOf(0x11, 0x23, 0x66, 0x77, 0x00, 0x9A.toByte(), 0xEF.toByte())
            )
        )
        handler.handlePacket(
            GaiaCommands.v3PacketVendor(
                GaiaConstants.GAIA_VENDOR, GaiaConstants.FEATURE_TOUCHV3,
                GaiaCommands.TYPE_RESPONSE, GaiaConstants.CMD_TOUCH3_SET_CURRENT_ACTION,
                byteArrayOf()
            )
        )
        assertTrue(probe.hasFeature(GaiaConstants.FEATURE_TOUCHV2))
        assertTrue(probe.hasFeature(GaiaConstants.FEATURE_TOUCHV3))
        assertArrayEquals(t2, ExtendedFeaturesState.getTouch2DefaultActions())
        assertArrayEquals(t2, ExtendedFeaturesState.getTouch2CurrentActions())
        assertArrayEquals(t3, ExtendedFeaturesState.getTouch3DefaultActions())
        assertArrayEquals(t3, ExtendedFeaturesState.getTouch3CurrentActions())
        assertEquals(
            listOf(
                GaiaConstants.FEATURE_TOUCHV2 to GaiaConstants.CMD_TOUCH2_SET_CURRENT_ACTION,
                GaiaConstants.FEATURE_TOUCHV3 to GaiaConstants.CMD_TOUCH3_SET_CURRENT_ACTION
            ),
            acks
        )

        // Client TX methods & disconnect clears touch2/touch3 state
        client.fetchTouch2DefaultActions()
        client.fetchTouch2CurrentActions()
        client.setTouch2CurrentActions(t2)
        client.fetchTouch3DefaultActions()
        client.fetchTouch3CurrentActions()
        client.setTouch3CurrentActions(t3)
        val pkts = sentPackets()
        assertEquals(6, pkts.size)
        assertArrayEquals(GaiaCommands.touch2GetDefaultAction(), pkts[0])
        assertArrayEquals(GaiaCommands.touch2GetCurrentAction(), pkts[1])
        assertArrayEquals(GaiaCommands.touch2SetCurrentAction(t2), pkts[2])
        assertArrayEquals(GaiaCommands.touch3GetDefaultAction(), pkts[3])
        assertArrayEquals(GaiaCommands.touch3GetCurrentAction(), pkts[4])
        assertArrayEquals(GaiaCommands.touch3SetCurrentAction(t3), pkts[5])

        client.disconnect()
        assertNull(ExtendedFeaturesState.getTouch2DefaultActions())
        assertNull(ExtendedFeaturesState.getTouch2CurrentActions())
        assertNull(ExtendedFeaturesState.getTouch3DefaultActions())
        assertNull(ExtendedFeaturesState.getTouch3CurrentActions())
    }
}
