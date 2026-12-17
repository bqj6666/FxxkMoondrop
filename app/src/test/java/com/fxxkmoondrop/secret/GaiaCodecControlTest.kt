package com.fxxkmoondrop.secret

import java.io.IOException
import java.io.OutputStream
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class GaiaCodecControlTest {
    private lateinit var client: GaiaBleClient
    private lateinit var socket: FakeRfcommSocket

    @Before fun setup() {
        client = GaiaBleClient::class.java.getDeclaredConstructor(Function0::class.java)
                .apply { isAccessible = true }.newInstance({ 0L })
        GaiaBleClient.instance = client
        GaiaBleClient.setSimConnected(false)
        DeviceControlBridge.reset()
        connect()
    }

    @After fun cleanup() {
        GaiaBleClient.setSimConnected(false)
        client.shutdown()
        GaiaBleClient.instance = null
    }

    private fun field(name: String) = GaiaBleClient::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun connect() {
        socket = FakeRfcommSocket()
        val transport = GaiaRfcommTransport({ it() }, {}, {}, { fail(it) })
        assertTrue(transport.connectSocket(socket))
        field("rfcommTransport").set(client, transport)
        field("useRfcomm").setBoolean(client, true)
        field("connected").setBoolean(client, true)
        field("gaiaReady").setBoolean(client, true)
        client.setDcBridge(DeviceControlBridge)
    }

    private fun reply(state: Int) = reply(CodecState.LDAC, state)

    private fun reply(codec: Int, state: Int) {
        val getCmd = GaiaCommands.codecGetCommand(codec)
        CodecState.onResponse(getCmd, byteArrayOf(state.toByte()))
        GaiaBleClient::class.java.getDeclaredMethod("onCodecResult", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(client, codec, state)
    }

    private fun packets() = GaiaRfcommFramer().feed(socket.outputStream.toByteArray(), true)
    private fun timeout() = field("codecChangeTimeout").get(client) as Runnable

    @Test fun `unknown codec and unready connections cannot send or invent LDAC state`() {
        DeviceControlBridge.setLdacEnabled(true)
        assertFalse(DeviceControlBridge.isLdacKnown())
        assertFalse(DeviceControlBridge.isLdacPending())
        reply(0)
        field("gaiaReady").setBoolean(client, false)
        DeviceControlBridge.setLdacEnabled(true)
        assertEquals(0, DeviceControlBridge.getLdacState())
        assertFalse(DeviceControlBridge.isLdacPending())
        assertTrue(packets().isEmpty())
    }

    @Test fun `pending changes retain confirmed state and reject duplicate commands`() {
        reply(0)
        client.setCodec(GaiaCommands.CODEC_LDAC, true)
        assertTrue(DeviceControlBridge.isLdacPending())
        assertEquals(0, DeviceControlBridge.getLdacState())
        val timeout = timeout()
        client.setLdac(true)
        client.setLdac(false)
        assertArrayEquals(GaiaCommands.codecSetLdac(1), packets().single())
        reply(0)
        assertTrue(DeviceControlBridge.isLdacPending())
        reply(1)
        assertFalse(DeviceControlBridge.isLdacPending())
        assertTrue(DeviceControlBridge.isLdacOn())
        timeout.run()
        assertEquals(1, packets().size)
    }

    @Test fun `missing response clears pending state and reads back without claiming success`() {
        reply(0)
        client.setLdac(true)
        timeout().run()
        assertFalse(DeviceControlBridge.isLdacPending())
        assertEquals(0, DeviceControlBridge.getLdacState())
        val packets = packets()
        assertEquals(2, packets.size)
        assertArrayEquals(GaiaCommands.codecSetLdac(1), packets[0])
        assertArrayEquals(GaiaCommands.codecGetLdac(), packets[1])
    }

    @Test fun `failed RFCOMM write clears confirmed and pending state on disconnect`() {
        client.disconnect()
        val backing = FakeRfcommSocket()
        val failing = object : GaiaRfcommTransport.Socket by backing {
            override val outputStream = object : OutputStream() {
                override fun write(value: Int) { throw IOException("test write failure") }
            }
        }
        var errors = 0
        val transport = GaiaRfcommTransport({ it() }, {}, { client.disconnect() }, { errors++ })
        assertTrue(transport.connectSocket(failing))
        field("rfcommTransport").set(client, transport)
        field("useRfcomm").setBoolean(client, true)
        field("connected").setBoolean(client, true)
        field("gaiaReady").setBoolean(client, true)
        client.setDcBridge(DeviceControlBridge)
        reply(0)
        client.setLdac(true)
        assertEquals(1, errors)
        assertFalse(client.isConnected())
        assertFalse(DeviceControlBridge.isLdacKnown())
        assertFalse(DeviceControlBridge.isLdacPending())
        assertFalse(CodecState.isKnown(CodecState.LDAC))
    }

    @Test fun `reconnect clears pending state and rejects old confirmation and timeout`() {
        reply(0)
        val generation = client.getConnectionGeneration()
        client.setLdac(true, generation)
        val oldTimeout = timeout()
        client.disconnect()
        assertFalse(DeviceControlBridge.isLdacKnown())
        assertFalse(DeviceControlBridge.isLdacPending())
        assertFalse(CodecState.isKnown(CodecState.LDAC))
        connect()
        reply(0)
        client.setLdac(true, generation)
        assertTrue(packets().isEmpty())
        client.setLdac(true, client.getConnectionGeneration())
        assertTrue(DeviceControlBridge.isLdacPending())
        val newTimeout = timeout()
        oldTimeout.run()
        assertTrue(DeviceControlBridge.isLdacPending())
        assertSame(newTimeout, timeout())
        assertEquals(1, packets().size)
    }

    @Test fun `simulated fetch preserves the selected LDAC state`() {
        GaiaBleClient.setSimConnected(true)
        client.fetchLdac()
        client.setLdac(true)
        client.fetchLdac()
        assertTrue(DeviceControlBridge.isLdacOn())
        assertTrue(CodecState.isOn(CodecState.LDAC))
        assertTrue(packets().isEmpty())
    }

    @Test fun `LHDC and LC3 full fetch set confirm and timeout readback cycle`() {
        client.fetchCodec(CodecState.LHDC)
        client.fetchCodec(CodecState.LC3)
        val initial = packets()
        assertEquals(2, initial.size)
        assertArrayEquals(GaiaCommands.codecGetLhdc(), initial[0])
        assertArrayEquals(GaiaCommands.codecGetLc3(), initial[1])

        reply(CodecState.LHDC, 0)
        reply(CodecState.LC3, 1)
        assertTrue(DeviceControlBridge.isCodecKnown(CodecState.LHDC) && !DeviceControlBridge.isCodecOn(CodecState.LHDC))
        assertTrue(DeviceControlBridge.isCodecKnown(CodecState.LC3) && DeviceControlBridge.isCodecOn(CodecState.LC3))

        DeviceControlBridge.setCodecEnabled(CodecState.LHDC, true)
        assertTrue(DeviceControlBridge.isCodecPending(CodecState.LHDC))
        assertTrue(DeviceControlBridge.isAnyCodecPending())
        assertFalse(DeviceControlBridge.isCodecPending(CodecState.LC3))
        assertArrayEquals(GaiaCommands.codecSetLhdc(1), packets()[2])

        reply(CodecState.LHDC, 1)
        assertFalse(DeviceControlBridge.isAnyCodecPending())
        assertTrue(DeviceControlBridge.isCodecOn(CodecState.LHDC))

        DeviceControlBridge.setCodecEnabled(CodecState.LC3, false)
        assertTrue(DeviceControlBridge.isCodecPending(CodecState.LC3))
        timeout().run()
        assertFalse(DeviceControlBridge.isAnyCodecPending())
        val after = packets()
        assertEquals(5, after.size)
        assertArrayEquals(GaiaCommands.codecSetLc3(0), after[3])
        assertArrayEquals(GaiaCommands.codecGetLc3(), after[4])
    }

    @Test fun `pending codec switch blocks concurrent switches for other codecs`() {
        reply(CodecState.LHDC, 0)
        reply(CodecState.LDAC, 0)
        reply(CodecState.LC3, 0)
        client.setCodec(CodecState.LHDC, true)
        assertEquals(CodecState.LHDC, DeviceControlBridge.getPendingCodec())

        client.setCodec(CodecState.LDAC, true)
        client.setCodec(CodecState.LC3, true)
        assertEquals(CodecState.LHDC, DeviceControlBridge.getPendingCodec())
        assertArrayEquals(GaiaCommands.codecSetLhdc(1), packets().single())
    }

    @Test fun `fetchCodec still probes after unrelated feature responses and ignores unknown codecs`() {
        val probe = field("probe").get(client) as CapabilityProbe
        probe.onFeatureResponseSeen(GaiaConstants.FEATURE_ANC_V2)
        for (codec in CodecState.ALL) client.fetchCodec(codec)
        val initial = packets()
        assertEquals(3, initial.size)
        assertArrayEquals(GaiaCommands.codecGetLdac(), initial[0])
        assertArrayEquals(GaiaCommands.codecGetLhdc(), initial[1])
        assertArrayEquals(GaiaCommands.codecGetLc3(), initial[2])

        client.fetchCodec(99)
        client.setCodec(99, true)
        assertEquals(3, packets().size)
    }

    @Test fun `simulated fetch and set work for LHDC and LC3`() {
        GaiaBleClient.setSimConnected(true)
        for (codec in listOf(CodecState.LHDC, CodecState.LC3)) {
            client.fetchCodec(codec)
            client.setCodec(codec, true)
            client.fetchCodec(codec)
            assertTrue(DeviceControlBridge.isCodecOn(codec))
            assertTrue(CodecState.isOn(codec))
        }
        assertTrue(packets().isEmpty())
    }
}
