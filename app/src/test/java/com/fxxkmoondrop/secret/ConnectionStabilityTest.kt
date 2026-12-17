package com.fxxkmoondrop.secret

import android.os.Handler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ConnectionStabilityTest {

    private class ScriptedSocket(rxBytes: ByteArray) : GaiaRfcommTransport.Socket {
        override val inputStream: InputStream = ByteArrayInputStream(rxBytes)
        override val outputStream: OutputStream = ByteArrayOutputStream()
        @Volatile var closed = false
        override fun connect() {}
        override fun close() {
            closed = true
        }
    }

    private fun readField(target: Any, name: String): Any? {
        val f = target.javaClass.getDeclaredField(name)
        f.isAccessible = true
        return f.get(target)
    }

    private fun writeField(target: Any, name: String, value: Any?) {
        val f = target.javaClass.getDeclaredField(name)
        f.isAccessible = true
        f.set(target, value)
    }

    private fun newGaiaClient(clockMs: () -> Long = { 10_000L }): GaiaBleClient {
        val ctor = GaiaBleClient::class.java.getDeclaredConstructor(Function0::class.java)
        ctor.isAccessible = true
        return ctor.newInstance(clockMs)
    }

    @Test
    fun headsetDetectService_linkPresenceMatchesExactAliasAndSibling() {
        val nowKeys = setOf("AA:BB:CC:DD:EE:01|DeviceA", "11:22:33:44:55:66|DeviceB")
        assertTrue(
            HeadsetDetectService.isCurrentLinkStillPresent(
                "aa:bb:cc:dd:ee:01",
                nowKeys
            ) { it }
        )
        assertTrue(
            HeadsetDetectService.isCurrentLinkStillPresent(
                "99:88:77:66:55:44",
                setOf("FF:FF:FF:FF:FF:01|Alias")
            ) { key -> if (key == "FF:FF:FF:FF:FF:01") "99:88:77:66:55:44" else key }
        )
        // Sibling match via shared 12-char prefix ("11:22:33:44:")
        assertTrue(
            HeadsetDetectService.isCurrentLinkStillPresent(
                "11:22:33:44:99:99",
                nowKeys
            ) { it }
        )
        assertFalse(
            HeadsetDetectService.isCurrentLinkStillPresent(
                "DE:AD:BE:EF:00:01",
                nowKeys
            ) { it }
        )
    }

    @Test
    fun rfcommTransport_unsolicitedRxBeforeTxDoesNotLockMode() {
        // Framed GAIA v3 SOF=0xFF, version=0x03, flags=0x00, len=0x00 (4-byte payload after 4-byte header)
        val rxFrame = byteArrayOf(
            0xFF.toByte(), 0x03, 0x00, 0x00,
            0x00, 0x1D, 0x00, 0x01
        )
        val rxPackets = CopyOnWriteArrayList<ByteArray>()
        val disconnected = CountDownLatch(1)
        val transport = GaiaRfcommTransport(
            { it() },
            { pkt -> rxPackets.add(pkt) },
            { disconnected.countDown() },
            {}
        )
        val socket = ScriptedSocket(rxFrame)
        assertTrue(transport.connectSocket(socket))
        assertTrue("Expected RFCOMM read loop to finish EOF", disconnected.await(2, TimeUnit.SECONDS))
        assertTrue("Expected unsolicited RX packet to be decoded", rxPackets.isNotEmpty())

        val lockedMode = readField(transport, "lockedMode") as Int
        assertEquals("Unsolicited RX before first TX must not lock TX mode", -1, lockedMode)
        transport.disconnect()
    }

    @Test
    fun capabilityProbe_silentTimeoutFiresOnNoResponseTimeout() {
        val scheduled = mutableListOf<Runnable>()
        var noResponseCount = 0
        var txCount = 0
        val probe = CapabilityProbe(
            handler = Handler(),
            isConnected = { true },
            isGattReady = { true },
            lock = Any(),
            onNoResponseTimeout = { noResponseCount++ },
            scheduleDelayed = { runnable, _ -> scheduled.add(runnable) },
            writeCommand = { _, _, _ -> txCount++ }
        )

        probe.startProbes()
        assertTrue("Expected initial probe writes", txCount > 0)
        assertTrue("Expected delayed timeout task", scheduled.isNotEmpty())

        var idx = 0
        while (idx < scheduled.size) {
            scheduled[idx].run()
            idx++
        }
        assertEquals("Silent probe timeout should fire onNoResponseTimeout once", 1, noResponseCount)
    }

    @Test
    fun capabilityProbe_resetInvalidatesStaleDelayedGeneration() {
        val scheduled = mutableListOf<Runnable>()
        var noResponseCount = 0
        var txCount = 0
        val probe = CapabilityProbe(
            handler = Handler(),
            isConnected = { true },
            isGattReady = { true },
            lock = Any(),
            onNoResponseTimeout = { noResponseCount++ },
            scheduleDelayed = { runnable, _ -> scheduled.add(runnable) },
            writeCommand = { _, _, _ -> txCount++ }
        )

        probe.startProbes()
        val staleTasks = scheduled.toList()
        val txBeforeStaleRun = txCount

        probe.reset()
        staleTasks.forEach { it.run() }

        assertEquals("Stale generation tasks must not trigger timeout", 0, noResponseCount)
        assertEquals("Stale generation tasks must not resend probes", txBeforeStaleRun, txCount)
    }

    @Test
    fun gattOperationQueue_drainSkipsLargeStaleBacklogIteratively() {
        val executed = mutableListOf<Int>()
        val queue = GattOperationQueue(
            { _, _ -> },
            {},
            {}
        )
        val session = Any()
        queue.open(session)

        for (i in 0 until 10_000) {
            queue.enqueue(session, GattOperationQueue.Kind.WRITE, i, isCurrent = { false }) {
                executed.add(i)
                true
            }
        }
        val accepted = queue.enqueue(
            session,
            GattOperationQueue.Kind.WRITE,
            "final",
            isCurrent = { true }
        ) {
            executed.add(10_000)
            true
        }

        assertTrue(accepted)
        assertEquals(listOf(10_000), executed)
    }

    @Test
    fun deviceMatcher_learnedResistsRejectAndClearRejectedAllowsReprobe() {
        val learnedName = "__TestStability_Learned_${System.nanoTime()}__"
        val rejectedName = "__TestStability_Rejected_${System.nanoTime()}__"
        try {
            DeviceMatcher.learn(null, learnedName)
            DeviceMatcher.reject(null, learnedName)
            assertTrue(DeviceMatcher.isMoondrop(learnedName))
            assertTrue(DeviceMatcher.allowProbe(learnedName))

            DeviceMatcher.reject(null, rejectedName)
            assertFalse(DeviceMatcher.allowProbe(rejectedName))

            DeviceMatcher.clearRejected(null)
            assertTrue(DeviceMatcher.allowProbe(rejectedName))
        } finally {
            DeviceMatcher.clearRejected(null)
        }
    }

    @Test
    fun gaiaBleClient_adoptRfcommDoesNotLearnUntilGaiaVendorPacket() {
        val fakeName = "__TestStability_Rfcomm_${System.nanoTime()}__"
        val client = newGaiaClient()
        val prevCachedName = GaiaBleClient.cachedLeName
        val closedLatch = CountDownLatch(1)
        val readySocket = object : GaiaRfcommTransport.Socket {
            override val inputStream: InputStream = object : InputStream() {
                override fun read(): Int {
                    closedLatch.await()
                    return -1
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    closedLatch.await()
                    return -1
                }
            }
            override val outputStream: OutputStream = ByteArrayOutputStream()
            override fun connect() {}
            override fun close() {
                closedLatch.countDown()
            }
        }
        try {
            writeField(client, "connectedDeviceName", fakeName)
            GaiaBleClient.cachedLeName = fakeName
            val gen = client.getConnectionGeneration()
            val transport = GaiaRfcommTransport({ it() }, {}, {}, {})
            assertTrue(transport.connectSocket(readySocket))
            writeField(client, "rfcommTransport", transport)

            val adopt = GaiaBleClient::class.java.getDeclaredMethod(
                "adoptRfcomm",
                GaiaRfcommTransport::class.java,
                Long::class.javaPrimitiveType,
                String::class.java
            )
            adopt.isAccessible = true
            adopt.invoke(client, transport, gen, fakeName)

            assertEquals(true, readField(client, "useRfcomm"))
            assertEquals(true, readField(client, "connected"))
            assertFalse("adoptRfcomm must not prematurely learn name", DeviceMatcher.isMoondrop(fakeName))

            // Non-0x001D vendor packet should NOT verify GAIA or learn
            client.handleRfcommPacket(gen, byteArrayOf(0x12, 0x34, 0x00, 0x01))
            assertEquals(false, readField(client, "rfcommProtocolVerified"))
            assertFalse(DeviceMatcher.isMoondrop(fakeName))

            // Valid GAIA vendor 0x001D packet SHOULD verify and learn
            client.handleRfcommPacket(gen, byteArrayOf(0x00, 0x1D, 0x00, 0x01))
            assertEquals(true, readField(client, "rfcommProtocolVerified"))
            assertTrue(DeviceMatcher.isMoondrop(fakeName))
        } finally {
            closedLatch.countDown()
            GaiaBleClient.cachedLeName = prevCachedName
            client.shutdown()
            DeviceMatcher.clearRejected(null)
        }
    }

    @Test
    fun gaiaBleClient_disconnectAndShutdownClearCachedLinkState() {
        val client = newGaiaClient()
        writeField(client, "deviceAddress", "AA:BB:CC:DD:EE:22")
        writeField(client, "lastConnectedAddr", "AA:BB:CC:DD:EE:22")
        writeField(client, "connected", true)
        writeField(client, "useRfcomm", true)
        writeField(client, "protocolRefuted", true)

        client.disconnect()
        assertEquals(false, readField(client, "connected"))
        assertEquals(false, readField(client, "useRfcomm"))
        assertNull(readField(client, "lastConnectedAddr"))
        assertNull(readField(client, "deviceAddress"))

        writeField(client, "lastConnectedAddr", "AA:BB:CC:DD:EE:33")
        client.shutdown()
        assertNull(readField(client, "lastConnectedAddr"))
        assertNull(readField(client, "rfcommTransport"))
    }
}
