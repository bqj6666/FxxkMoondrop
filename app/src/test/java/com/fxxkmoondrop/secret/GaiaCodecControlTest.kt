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

    private fun reply(state: Int) {
        CodecState.onResponse(GaiaConstants.CMD_CODEC_GET_LDAC_STATE, byteArrayOf(state.toByte()))
        GaiaBleClient::class.java.getDeclaredMethod("onLdacResult", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(client, state)
    }

    private fun packets() = GaiaRfcommFramer().feed(socket.outputStream.toByteArray(), true)
    private fun timeout() = field("ldacChangeTimeout").get(client) as Runnable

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
}
