package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.os.Handler
import android.os.Looper
import java.util.UUID
import java.util.function.BooleanSupplier
import org.junit.Assert.*
import org.junit.Test

class BleSourceSubmissionTest {
    private class Fixture {
        val gatt = BluetoothGatt::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val command = characteristic()
        val notify = characteristic()
        val client = BleSourceSwitchClient(Handler(Looper.getMainLooper()), null)
        val submissions = mutableListOf<Pair<GattOperationQueue.Kind, BluetoothGattCharacteristic>>()
        val queue = GattOperationQueue({ _, _ -> }, {}, { client.clear() })
        var accept = true
        init {
            queue.open(gatt)
            client.bind(gatt, command, notify)
            client.setGattOperations(object : BleSourceSwitchClient.GattOperations {
                override fun write(ch: BluetoothGattCharacteristic, value: ByteArray, start: BooleanSupplier) =
                    queue.enqueue(gatt, GattOperationQueue.Kind.WRITE, ch, isCurrent = { start.asBoolean }) {
                        submissions.add(GattOperationQueue.Kind.WRITE to ch)
                        accept
                    }
            })
        }
        fun timeout() = BleSourceSwitchClient::class.java.getDeclaredField("timeout").apply { isAccessible = true }.get(client)
        companion object {
            fun characteristic() = BluetoothGattCharacteristic(UUID.randomUUID(), 0, 0)
        }
    }
    private class Callback<T> : BleSourceSwitchClient.SrcCallback<T> {
        var errors = 0
        var successes = 0
        override fun onSuccess(value: T) { successes++ }
        override fun onError(message: String) { errors++ }
    }

    @Test fun `9ECA write waits behind GAIA and starts 3s protocol timeout only on submission`() {
        assertEquals(3000L, BleSourceSwitchClient.OP_TIMEOUT_MS)
        val f = Fixture()
        val gaia = Any()
        f.queue.enqueue(f.gatt, GattOperationQueue.Kind.WRITE, gaia) { true }
        val cb = Callback<BleSourceProtocol.SrcResponse>()
        f.client.execute(BleSourceProtocol.CMD_GET_AUDIO_SOURCE, null, cb)
        assertTrue(f.submissions.isEmpty())
        assertNull(f.timeout())
        f.queue.complete(f.gatt, GattOperationQueue.Kind.WRITE, gaia, 0)
        assertEquals(listOf(GattOperationQueue.Kind.WRITE to f.command), f.submissions)
        assertNotNull(f.timeout())
        f.queue.close()
        f.client.clear()
        assertNull(f.timeout())
        assertFalse(f.client.isPresent)
        assertEquals(1, cb.errors)
    }

    @Test fun `retired queued writes are skipped without failing the ATT session`() {
        val f = Fixture()
        val gaia = Any()
        f.queue.enqueue(f.gatt, GattOperationQueue.Kind.WRITE, gaia) { true }
        val cb = Callback<BleSourceProtocol.SrcResponse>()
        f.client.execute(BleSourceProtocol.CMD_SET_PRESET_EQ, byteArrayOf(1), cb)
        f.client.clear()
        assertEquals(1, cb.errors)
        var followingStarted = false
        f.queue.enqueue(f.gatt, GattOperationQueue.Kind.WRITE, Any()) { followingStarted = true; true }
        f.queue.complete(f.gatt, GattOperationQueue.Kind.WRITE, gaia, 0)
        assertTrue(f.submissions.isEmpty())
        assertNull(f.timeout())
        assertTrue(followingStarted)
        assertEquals(1, cb.errors)
    }

    @Test fun `expired command and stale deadline cannot retire or complete an unsent same-opcode retry`() {
        val f = Fixture()
        val first = Callback<BleSourceProtocol.SrcResponse>()
        f.client.execute(BleSourceProtocol.CMD_GET_PRESET_EQ, null, first)
        val expired = f.timeout() as Runnable
        expired.run()
        assertNull(f.timeout())
        assertEquals(1, first.errors)
        val second = Callback<BleSourceProtocol.SrcResponse>()
        // Same opcode retry queued behind the still-in-flight first ATT write.
        f.client.execute(BleSourceProtocol.CMD_GET_PRESET_EQ, null, second)
        val reply = BleSourceProtocol.buildFrame(BleSourceProtocol.CMD_GET_PRESET_EQ, byteArrayOf(0, 1, 8, 7))
        // Late reply from the first write arrives before the retry has been transmitted: must be ignored!
        f.client.onCharacteristicChanged(f.notify, reply)
        expired.run()
        assertEquals(0, second.errors)
        assertEquals(0, second.successes)
        // Complete the first ATT write so the queued retry transmits now.
        f.queue.complete(f.gatt, GattOperationQueue.Kind.WRITE, f.command, 0)
        assertEquals(2, f.submissions.size)
        val currentDeadline = f.timeout() as Runnable
        f.client.onCharacteristicChanged(f.notify, reply.copyOf(4))
        assertSame(currentDeadline, f.timeout())
        f.client.onCharacteristicChanged(f.notify, reply)
        assertEquals(1, second.successes)
        assertNull(f.timeout())
        expired.run()
        currentDeadline.run()
        assertEquals(0, second.errors)
    }

    @Test fun `completion error clears pending 9ECA command once`() {
        val f = Fixture()
        val cb = Callback<BleSourceProtocol.SrcResponse>()
        f.client.execute(BleSourceProtocol.CMD_GET_AUDIO_SOURCE, null, cb)
        assertEquals(0, cb.errors)
        f.queue.complete(f.gatt, GattOperationQueue.Kind.WRITE, f.command, 133)
        f.client.clear()
        assertEquals(1, cb.errors)
        assertFalse(f.client.isPresent)
        assertNull(f.timeout())
    }
}
