package com.fxxkmoondrop.secret

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Handler
import java.lang.reflect.Proxy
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

class DualDeviceProtocolTest {

    private lateinit var client: GaiaBleClient
    private lateinit var socket: FakeRfcommSocket

    @Before
    fun setup() {
        DeviceFeatures.clear()
        DualDeviceState.clear()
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
        DualDeviceState.clear()
        // Restore Lang to neutral auto mode
        val ctx = langCtx(Lang.MODE_AUTO)
        Lang.refresh(ctx)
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
    fun deviceFeatures_containsAll35OfficialR14EntriesAndTriLingualNames() {
        val expectedIds = ((0..27) + (29..35)).toIntArray()
        assertEquals(35, expectedIds.size)
        DeviceFeatures.onSupported(expectedIds)
        for (id in expectedIds) {
            assertTrue("Missing feature $id in DeviceFeatures", DeviceFeatures.supports(id))
        }
        assertFalse(DeviceFeatures.supports(28))
        assertEquals(expectedIds.toSet(), DeviceFeatures.ordered().toSet())

        Lang.refresh(langCtx(Lang.MODE_ZH_CN))
        assertEquals("双设备连接", DeviceFeatures.name(GaiaCommands.F_ONEBRINGTWO))
        assertEquals("蓝牙地址", DeviceFeatures.name(GaiaCommands.F_BT_ADDRESS))
        assertEquals("触控 V4", DeviceFeatures.name(GaiaCommands.F_TOUCHV4))
        assertEquals("降噪 V3", DeviceFeatures.name(GaiaCommands.F_ANC_V3))
        assertEquals("查找耳机", DeviceFeatures.name(GaiaCommands.F_FIND_EARBUD))
        assertEquals("双麦降噪", DeviceFeatures.name(GaiaCommands.F_DUAL_MIC_ENC))

        Lang.refresh(langCtx(Lang.MODE_ZH_TW))
        assertEquals("雙裝置連線", DeviceFeatures.name(GaiaCommands.F_ONEBRINGTWO))
        assertEquals("藍牙位址", DeviceFeatures.name(GaiaCommands.F_BT_ADDRESS))
        assertEquals("觸控 V4", DeviceFeatures.name(GaiaCommands.F_TOUCHV4))
        assertEquals("尋找耳機", DeviceFeatures.name(GaiaCommands.F_FIND_EARBUD))
        assertEquals("雙麥降噪", DeviceFeatures.name(GaiaCommands.F_DUAL_MIC_ENC))

        Lang.refresh(langCtx(Lang.MODE_EN))
        assertEquals("Dual device", DeviceFeatures.name(GaiaCommands.F_ONEBRINGTWO))
        assertEquals("BT address", DeviceFeatures.name(GaiaCommands.F_BT_ADDRESS))
        assertEquals("Touch V4", DeviceFeatures.name(GaiaCommands.F_TOUCHV4))
        assertEquals("ANC V3", DeviceFeatures.name(GaiaCommands.F_ANC_V3))
        assertEquals("Find earbud", DeviceFeatures.name(GaiaCommands.F_FIND_EARBUD))
        assertEquals("Dual-mic ENC", DeviceFeatures.name(GaiaCommands.F_DUAL_MIC_ENC))
    }

    @Test
    fun onebringtwoAndBtAddressPackets_matchGaiaV3Encoding() {
        // feature 20 (0x14) << 9 = 0x2800
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x28, 0x01), GaiaCommands.onebringtwoGetState())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x28, 0x02, 0x01), GaiaCommands.onebringtwoSetState(true))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x28, 0x02, 0x00), GaiaCommands.onebringtwoSetState(false))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x28, 0x03), GaiaCommands.onebringtwoGetTimeout())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x28, 0x04, 0x03), GaiaCommands.onebringtwoSetTimeout(3))
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x28, 0x05), GaiaCommands.onebringtwoGetCurrentDevice())
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x28, 0x06), GaiaCommands.onebringtwoGetCurrentDeviceNext())

        val mac = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)
        assertArrayEquals(
            byteArrayOf(0x00, 0x1D, 0x28, 0x07, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66),
            GaiaCommands.onebringtwoDisconnectDevice(mac)
        )
        assertThrows(IllegalArgumentException::class.java) {
            GaiaCommands.onebringtwoDisconnectDevice(byteArrayOf(0x11, 0x22))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GaiaCommands.onebringtwoSetTimeout(256)
        }

        // feature 21 (0x15) << 9 = 0x2A00
        assertArrayEquals(byteArrayOf(0x00, 0x1D, 0x2A, 0x01), GaiaCommands.btAddressGet())
        assertArrayEquals(
            byteArrayOf(0x00, 0x1D, 0x2A, 0x02, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66),
            GaiaCommands.btAddressSet(mac)
        )

        // BASIC(0) REGISTER_NOTIFICATION(7) for ONEBRINGTWO(20)
        assertArrayEquals(
            byteArrayOf(0x00, 0x1D, 0x00, 0x07, 0x14),
            GaiaCommands.basicRegisterNotification(GaiaCommands.F_ONEBRINGTWO)
        )
    }

    @Test
    fun parseOnebringtwoPayloads_handlesUtf8NamesEmptySlotsAndMalformedInput() {
        assertEquals(0, GaiaCommands.parseOnebringtwoState(byteArrayOf(0)))
        assertEquals(1, GaiaCommands.parseOnebringtwoState(byteArrayOf(1)))
        assertEquals(-1, GaiaCommands.parseOnebringtwoState(byteArrayOf(2)))
        assertEquals(-1, GaiaCommands.parseOnebringtwoState(byteArrayOf()))
        assertEquals(-1, GaiaCommands.parseOnebringtwoState(byteArrayOf(1, 0)))

        assertEquals(0, GaiaCommands.parseOnebringtwoTimeout(byteArrayOf(0)))
        assertEquals(4, GaiaCommands.parseOnebringtwoTimeout(byteArrayOf(4)))
        assertEquals(-1, GaiaCommands.parseOnebringtwoTimeout(byteArrayOf()))
        assertEquals(-1, GaiaCommands.parseOnebringtwoTimeout(byteArrayOf(1, 2)))

        val nameBytes = "我的手机\u0000\u0000".toByteArray(Charsets.UTF_8)
        val payload = byteArrayOf(0x02, 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0x01, 0x02, 0x0F) + nameBytes
        val peer = GaiaCommands.parseOnebringtwoPeer(payload)
        assertNotNull(peer)
        assertEquals(2, peer!!.deviceNum)
        assertEquals("AA:BB:CC:01:02:0F", peer.macString())
        assertEquals("我的手机", peer.name)
        assertFalse(peer.isEmptySlot)

        val emptySlot = GaiaCommands.parseOnebringtwoPeer(ByteArray(7))
        assertNotNull(emptySlot)
        assertTrue(emptySlot!!.isZeroAddress)
        assertTrue(emptySlot.isEmptySlot)

        assertNull(GaiaCommands.parseOnebringtwoPeer(null))
        assertNull(GaiaCommands.parseOnebringtwoPeer(ByteArray(6)))
    }

    @Test
    fun packetHandler_validatesOnebringtwoResponsesNotificationsAndSetAcks() {
        val probe = CapabilityProbe(Handler(), { true }, { true }) { _, _, _ -> }
        val acks = mutableListOf<Int>()
        val handler = GaiaPacketHandler(
            Handler(), { null }, { null }, probe,
            { AncProfileLib.DEFAULT_MAP }, { null }, { _, _ -> }, { null },
            onDualDeviceSetAck = { cmd -> acks.add(cmd) }
        )

        fun rx(cmd: Int, payload: ByteArray, type: Int = GaiaCommands.TYPE_RESPONSE) {
            handler.handlePacket(
                GaiaCommands.v3PacketVendor(GaiaConstants.GAIA_VENDOR, GaiaCommands.F_ONEBRINGTWO, type, cmd, payload)
            )
        }

        // Invalid packets must not update state or mark feature supported
        rx(GaiaConstants.CMD_OBT_GET_STATE, byteArrayOf())
        rx(GaiaConstants.CMD_OBT_GET_STATE, byteArrayOf(2))
        rx(GaiaConstants.CMD_OBT_GET_TIMEOUT, byteArrayOf(1, 2))
        rx(GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE, byteArrayOf(1, 2, 3))
        rx(GaiaConstants.CMD_OBT_GET_STATE, byteArrayOf(1), GaiaCommands.TYPE_COMMAND)
        assertFalse(DualDeviceState.isStateKnown())
        assertFalse(probe.hasFeature(GaiaCommands.F_ONEBRINGTWO))

        // Notifications for cmds 1, 3, 5, 6 update state directly
        rx(GaiaConstants.CMD_OBT_GET_STATE, byteArrayOf(1), GaiaCommands.TYPE_NOTIFICATION)
        assertTrue(DualDeviceState.isEnabled())
        assertTrue(probe.hasFeature(GaiaCommands.F_ONEBRINGTWO))

        rx(GaiaConstants.CMD_OBT_GET_TIMEOUT, byteArrayOf(2), GaiaCommands.TYPE_NOTIFICATION)
        assertEquals(2, DualDeviceState.getTimeout())

        val peer1 = byteArrayOf(0x01, 0x10, 0x20, 0x30, 0x40, 0x50, 0x60) + "Pixel 9".toByteArray(Charsets.UTF_8)
        val peer2 = byteArrayOf(0x02, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F) + "MacBook".toByteArray(Charsets.UTF_8)
        rx(GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE, peer1, GaiaCommands.TYPE_NOTIFICATION)
        rx(GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE_NEXT, peer2, GaiaCommands.TYPE_RESPONSE)
        assertEquals(listOf("Pixel 9", "MacBook"), DualDeviceState.peers().map { it.name })

        // Empty-slot notification clears slot 1
        rx(GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE_NEXT, ByteArray(7), GaiaCommands.TYPE_NOTIFICATION)
        assertEquals(listOf("Pixel 9"), DualDeviceState.peers().map { it.name })

        // Real-device regression: firmware echoing same MAC with blank name in slot 1 collapses to 1 entry
        val dupAddr = byteArrayOf(0x0C, 0xBD.toByte(), 0x75, 0x76, 0x35, 0x10)
        rx(GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE, byteArrayOf(0x01) + dupAddr + "OnePlus 13T".toByteArray(Charsets.UTF_8))
        rx(GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE_NEXT, byteArrayOf(0x01) + dupAddr)
        assertEquals(listOf("OnePlus 13T"), DualDeviceState.peers().map { it.name })
        // Reversed order (blank name in slot 0, named in slot 1) also keeps the non-blank name
        rx(GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE, byteArrayOf(0x01) + dupAddr)
        rx(GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE_NEXT, byteArrayOf(0x01) + dupAddr + "OnePlus 13T".toByteArray(Charsets.UTF_8))
        assertEquals(listOf("OnePlus 13T"), DualDeviceState.peers().map { it.name })

        // SET ACKs trigger readback callbacks
        rx(GaiaConstants.CMD_OBT_SET_STATE, byteArrayOf(), GaiaCommands.TYPE_RESPONSE)
        rx(GaiaConstants.CMD_OBT_SET_TIMEOUT, byteArrayOf(), GaiaCommands.TYPE_RESPONSE)
        rx(GaiaConstants.CMD_OBT_DISCONNECT_DEVICE, byteArrayOf(), GaiaCommands.TYPE_RESPONSE)
        assertEquals(
            listOf(
                GaiaConstants.CMD_OBT_SET_STATE,
                GaiaConstants.CMD_OBT_SET_TIMEOUT,
                GaiaConstants.CMD_OBT_DISCONNECT_DEVICE
            ),
            acks
        )
    }

    @Test
    fun resolvePeerName_prefersPhoneRecordsThenLocalAddressThenEarbudAndCache() {
        val macBytes = byteArrayOf(0x98.toByte(), 0x55, 0x5B, 0x1C, 0x43, 0xE9.toByte())
        val blankPeer = GaiaCommands.ConnectedPeer(1, macBytes, "")
        val namedPeer = GaiaCommands.ConnectedPeer(1, macBytes, "EarbudName")

        // 1. Phone bonded device record wins over earbud name
        assertEquals(
            "My Phone Alias",
            DualDeviceState.resolvePeerName(
                namedPeer,
                bondedNamesByMac = mapOf("98:55:5B:1C:43:E9" to "My Phone Alias"),
                localBtAddress = "98:55:5B:1C:43:E9",
                localDeviceName = "LocalName"
            )
        )

        // 2. Local phone BT address resolves blank earbud name
        assertEquals(
            "OnePlus 13T",
            DualDeviceState.resolvePeerName(
                blankPeer,
                localBtAddress = "98:55:5b:1c:43:e9",
                localDeviceName = "OnePlus 13T"
            )
        )

        // 3. Earbud name used when no phone record matches
        assertEquals("EarbudName", DualDeviceState.resolvePeerName(namedPeer))

        // 4. Session cache fills in when earbud later omits name for same MAC
        DualDeviceState.onPeer(0, namedPeer)
        assertEquals("EarbudName", DualDeviceState.resolvePeerName(blankPeer))

        // 5. Clear removes cache and unresolved peer returns null
        DualDeviceState.clear()
        assertNull(DualDeviceState.resolvePeerName(blankPeer))
    }

    @Test
    fun clientGatingPollingDisconnectAndResetFlow() {
        val probe = field("probe").get(client) as CapabilityProbe
        // 1. Authoritative feature list excluding 20: fetchDualDeviceAll sends nothing
        probe.handleFeatureResponse(byteArrayOf(0x00, 0x00, 0x01, 0x0D, 0x01))
        assertTrue(probe.hasAuthoritativeFeatureList())
        client.fetchDualDeviceAll()
        assertTrue(sentPackets().isEmpty())

        // 2. Absent feature list (e.g. ST2 / GA2): sends read-only GETs without REGISTER_NOTIFICATION
        probe.reset()
        DeviceFeatures.clear()
        client.fetchDualDeviceAll()
        val probed = sentPackets()
        assertEquals(4, probed.size)
        assertArrayEquals(GaiaCommands.onebringtwoGetState(), probed[0])
        assertArrayEquals(GaiaCommands.onebringtwoGetTimeout(), probed[1])
        assertArrayEquals(GaiaCommands.onebringtwoGetCurrentDevice(), probed[2])
        assertArrayEquals(GaiaCommands.onebringtwoGetCurrentDeviceNext(), probed[3])

        // 3. Supported device: registers notifications once and fetches state/timeout/peers
        probe.reset()
        probe.handleFeatureResponse(byteArrayOf(0x00, 0x00, 0x01, 0x14, 0x01))
        client.fetchDualDeviceAll()
        client.registerDualDeviceNotifications()
        val mac = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte(), 0x00, 0x01)
        client.setDualDeviceState(true)
        client.setDualDeviceTimeout(4)
        client.disconnectDualDevicePeer(mac)

        val pkts = sentPackets()
        assertEquals(12, pkts.size)
        assertArrayEquals(GaiaCommands.basicRegisterNotification(GaiaCommands.F_ONEBRINGTWO), pkts[4])
        assertArrayEquals(GaiaCommands.onebringtwoGetState(), pkts[5])
        assertArrayEquals(GaiaCommands.onebringtwoGetTimeout(), pkts[6])
        assertArrayEquals(GaiaCommands.onebringtwoGetCurrentDevice(), pkts[7])
        assertArrayEquals(GaiaCommands.onebringtwoGetCurrentDeviceNext(), pkts[8])
        assertArrayEquals(GaiaCommands.onebringtwoSetState(true), pkts[9])
        assertArrayEquals(GaiaCommands.onebringtwoSetTimeout(4), pkts[10])
        assertArrayEquals(GaiaCommands.onebringtwoDisconnectDevice(mac), pkts[11])

        // Disconnect clears DualDeviceState and resets notification registration flag
        DualDeviceState.onState(1)
        DualDeviceState.onTimeout(3)
        DualDeviceState.onPeer(0, GaiaCommands.ConnectedPeer(1, mac, "Laptop"))
        client.disconnect()
        assertFalse(DualDeviceState.isStateKnown())
        assertFalse(DualDeviceState.isTimeoutKnown())
        assertTrue(DualDeviceState.peers().isEmpty())
    }

    @Test
    fun simulatedMode_updatesStateAndDisconnectsPeerWithoutPackets() {
        GaiaBleClient.setSimConnected(true)
        val mac = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        DualDeviceState.onPeer(0, GaiaCommands.ConnectedPeer(1, mac, "Phone"))
        client.setDualDeviceState(true)
        client.setDualDeviceTimeout(2)
        client.disconnectDualDevicePeer(mac)

        assertTrue(DeviceControlBridge.isDualDeviceEnabled())
        assertEquals(2, DeviceControlBridge.getDualDeviceTimeout())
        assertTrue(DeviceControlBridge.getDualDevicePeers().isEmpty())
        assertTrue(sentPackets().isEmpty())
    }

    private fun langCtx(mode: Int): Context {
        val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getInt" -> if (args[0] == "lang") mode else args[1]
                else -> null
            }
        } as SharedPreferences
        return object : ContextWrapper(null) {
            override fun getPackageName(): String = HookIpc.APP
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
    }
}
