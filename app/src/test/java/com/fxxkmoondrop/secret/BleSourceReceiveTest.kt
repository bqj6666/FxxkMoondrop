package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.os.Handler
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class BleSourceReceiveTest {
    private fun response(cmd: Int = BleSourceProtocol.CMD_GET_PRESET_EQ,
                         payload: ByteArray = byteArrayOf(0, 1, 8, 7)) =
        BleSourceProtocol.buildFrame(cmd, payload)

    private class Result<T> : BleSourceSwitchClient.SrcCallback<T> {
        val values = ArrayList<T>()
        val errors = ArrayList<String>()
        override fun onSuccess(value: T) { values.add(value) }
        override fun onError(message: String) { errors.add(message) }
    }

    private fun installPending(client: BleSourceSwitchClient, cmdId: Int = BleSourceProtocol.CMD_GET_PRESET_EQ,
                               cb: BleSourceSwitchClient.SrcCallback<BleSourceProtocol.SrcResponse>) {
        val pendingClass = BleSourceSwitchClient::class.java.declaredClasses.single { it.simpleName == "Pending" }
        val pending = pendingClass.declaredConstructors.single().apply { isAccessible = true }
            .newInstance(cmdId, cb)
        pendingClass.getDeclaredField("sent").apply { isAccessible = true }.setBoolean(pending, true)
        BleSourceSwitchClient::class.java.getDeclaredField("pending").apply { isAccessible = true }.set(client, pending)
    }

    @Test fun `parser requires valid 4-byte header bounded length and complete success payload`() {
        val valid = response()
        for (length in 0 until valid.size) assertNull(BleSourceProtocol.parseResponse(valid.copyOf(length)))
        for (index in 0..1) {
            val bad = valid.clone().apply { this[index] = 0 }
            assertFalse(BleSourceProtocol.isFrame(bad))
            assertNull(BleSourceProtocol.parseResponse(bad))
        }
        // Trailing bytes beyond payloadLen are tolerated per official BleSourceSwitchFrames.parseFrame.
        assertNotNull(BleSourceProtocol.parseResponse(valid + byteArrayOf(0x55)))
        // Empty response payload (missing status byte) is rejected.
        assertNull(BleSourceProtocol.parseResponse(response(payload = byteArrayOf())))
        // Success response missing body bytes is rejected, while status-only denial succeeds.
        assertNull(BleSourceProtocol.parseResponse(response(payload = byteArrayOf(0))))
        assertNotNull(BleSourceProtocol.parseResponse(valid))
        val denied = BleSourceProtocol.parseResponse(response(payload = byteArrayOf(BleSourceProtocol.ST_DENIED_BY_MODE.toByte())))
        assertNotNull(denied)
        assertEquals(BleSourceProtocol.ST_DENIED_BY_MODE, denied!!.statusCode)
        // Legacy revision conflict status 15 normalizes to 4.
        val legacyConflict = BleSourceProtocol.parseResponse(response(payload = byteArrayOf(15)))
        assertEquals(BleSourceProtocol.ST_REVISION_CONFLICT, legacyConflict!!.statusCode)

        // Notifications (2.25.0c): leading 1-byte status before body.
        val presetNotif = BleSourceProtocol.buildFrame(
            BleSourceProtocol.NOTIF_PRESET_EQ_CHANGED, byteArrayOf(0, 2, 1, 0))
        val parsedPreset = BleSourceProtocol.parseNotification(presetNotif)
        assertNotNull(parsedPreset)
        assertEquals(BleSourceProtocol.ST_OK, parsedPreset!!.statusCode)
        assertEquals(2, parsedPreset.presetCurrent)
        assertEquals(1, parsedPreset.presetPrevious)
        assertEquals(0, parsedPreset.presetReason)
        assertNull(BleSourceProtocol.parseNotification(
            BleSourceProtocol.buildFrame(BleSourceProtocol.NOTIF_PRESET_EQ_CHANGED, byteArrayOf(0, 2, 1))))

        val commitNotif = BleSourceProtocol.buildFrame(
            BleSourceProtocol.NOTIF_PEQ_COMMITTED, byteArrayOf(0, 0x34, 0x12, 7))
        val parsedCommit = BleSourceProtocol.parseNotification(commitNotif)
        assertNotNull(parsedCommit)
        assertEquals(0x1234, parsedCommit!!.peqRevision)
        assertEquals(7, parsedCommit.peqActivePreset)

        val micNotif = BleSourceProtocol.buildFrame(
            BleSourceProtocol.NOTIF_MIC_GAIN_CHANGED, byteArrayOf(0, 10, 0, -100, -1, 100, 0, 5, 0))
        val parsedMic = BleSourceProtocol.parseNotification(micNotif)
        assertNotNull(parsedMic)
        assertEquals(10, parsedMic!!.micGain.currentRaw)
        assertEquals(5, parsedMic.micGain.stepRaw)
    }

    @Test fun `simplified 2-25-0c responses parse firmware source capability volume and status`() {
        val fw = BleSourceProtocol.parseResponse(response(BleSourceProtocol.CMD_GET_FW_VERSION, byteArrayOf(0, 2, 5, 9)))
        assertNotNull(fw?.fw)
        assertEquals(2, fw!!.fw.major)
        assertEquals(5, fw.fw.minor)
        assertEquals(9, fw.fw.patch)

        val cur = BleSourceProtocol.parseResponse(response(BleSourceProtocol.CMD_GET_AUDIO_SOURCE, byteArrayOf(0, 2)))
        assertEquals(2, cur!!.currentSource.currentSource)

        val cap = BleSourceProtocol.parseResponse(response(BleSourceProtocol.CMD_GET_CAPABILITY, byteArrayOf(0, 0, 1, 2)))
        assertArrayEquals(intArrayOf(0, 1, 2), cap!!.capability.sources)

        val vol = BleSourceProtocol.parseResponse(response(BleSourceProtocol.CMD_GET_DEVICE_VOLUME, byteArrayOf(0, 75)))
        assertEquals(75, vol!!.volume.currentVolume)

        val pwr = BleSourceProtocol.parseResponse(response(BleSourceProtocol.CMD_SET_POWER_OFF, byteArrayOf(0)))
        assertTrue(pwr!!.status.ok())

        val setVol = BleSourceProtocol.parseResponse(response(BleSourceProtocol.CMD_SET_DEVICE_VOLUME, byteArrayOf(0)))
        assertTrue(setVol!!.status.ok())
    }

    @Test fun `late and malformed responses cannot consume the current transaction`() {
        val notifications = ArrayList<BleSourceProtocol.SrcNotification>()
        val client = BleSourceSwitchClient(Handler(), { notifications.add(it) })
        val notifyChar = BluetoothGattCharacteristic(UUID.randomUUID(), 0, 0)
        val cmdChar = BluetoothGattCharacteristic(UUID.randomUUID(), 0, 0)
        val gatt = BluetoothGatt::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        client.bind(gatt, cmdChar, notifyChar)
        assertTrue(client.isPresent)
        val expired = Result<BleSourceProtocol.SrcResponse>()
        installPending(client, BleSourceProtocol.CMD_GET_PRESET_EQ, expired)
        client.clear() // same retirement of pending as timeout; no Android scheduler in JVM stubs
        assertFalse(client.isPresent)
        client.bind(gatt, cmdChar, notifyChar)
        val current = Result<BleSourceProtocol.SrcResponse>()
        installPending(client, BleSourceProtocol.CMD_GET_PRESET_EQ, current)
        // Unmatched command response, truncated frame, missing body, and bad magic are ignored.
        client.onCharacteristicChanged(notifyChar, response(cmd = BleSourceProtocol.CMD_SET_PRESET_EQ, payload = byteArrayOf(0)))
        client.onCharacteristicChanged(notifyChar, response().copyOf(4))
        client.onCharacteristicChanged(notifyChar, response(payload = byteArrayOf(0)))
        client.onCharacteristicChanged(notifyChar, response().apply { this[0] = 0 })
        client.onCharacteristicChanged(notifyChar, null)
        assertTrue(expired.values.isEmpty())
        assertTrue(current.values.isEmpty())
        assertTrue(current.errors.isEmpty())
        assertTrue(notifications.isEmpty())
        // Valid notification on 9ECA0003 delivers to listener without consuming pending response.
        client.onCharacteristicChanged(notifyChar, BleSourceProtocol.buildFrame(
            BleSourceProtocol.NOTIF_PRESET_EQ_CHANGED, byteArrayOf(0, 3, 1, 0)))
        assertEquals(1, notifications.size)
        assertTrue(current.values.isEmpty())
        // Valid matching response completes pending once; duplicate is ignored.
        client.onCharacteristicChanged(notifyChar, response())
        client.onCharacteristicChanged(notifyChar, response())
        assertEquals(1, current.values.size)
        assertTrue(current.errors.isEmpty())
    }

    private class ReplyClient(var payload: ByteArray) : BleSourceSwitchClient(Handler(), null) {
        var requests = 0
        override fun execute(cmdId: Int, payload: ByteArray?, cb: SrcCallback<BleSourceProtocol.SrcResponse>) {
            requests++
            cb.onSuccess(BleSourceProtocol.parseResponse(BleSourceProtocol.buildFrame(cmdId, this.payload))!!)
        }
    }

    @Test fun `denied preset change takes rollback path and successful 1-byte ack selects preset`() {
        val client = ReplyClient(byteArrayOf(BleSourceProtocol.ST_DENIED_BY_MODE.toByte()))
        var selected = 1
        val previous = selected
        selected = 2 // caller's optimistic selection
        val cb = object : BleSourceSwitchClient.SrcCallback<BleSourceProtocol.SrcPresetEqChange> {
            override fun onSuccess(value: BleSourceProtocol.SrcPresetEqChange) { selected = 2 }
            override fun onError(message: String) { selected = previous }
        }
        client.setPresetEq(2, cb)
        assertEquals(previous, selected)
        client.payload = byteArrayOf(BleSourceProtocol.ST_OK.toByte())
        client.setPresetEq(2, cb)
        assertEquals(2, selected)
    }

    @Test fun `failed or out of bounds preset and config responses never reach success`() {
        val client = ReplyClient(byteArrayOf())
        for (payload in listOf(
                byteArrayOf(BleSourceProtocol.ST_DENIED_BY_MODE.toByte(), 0, 8, 7),
                byteArrayOf(0, 0, -1, 7),
                byteArrayOf(0, 8, 8, 7),
                byteArrayOf(0, 0, 0, 7))) {
            client.payload = payload
            val result = Result<BleSourceProtocol.SrcPresetEqInfo>()
            client.getPresetEq(result)
            assertTrue(result.values.isEmpty())
            assertEquals(1, result.errors.size)
        }
        for ((status, count) in listOf(BleSourceProtocol.ST_DENIED_BY_MODE to 32, 0 to 33, 0 to 255)) {
            client.payload = byteArrayOf(status.toByte(), 7, count.toByte(), 0, 0, 0, 0, 0)
            val result = Result<BleSourceProtocol.SrcPeqConfig>()
            client.getPeqConfig(result)
            assertTrue(result.values.isEmpty()) // EQ cannot start its point loop
            assertEquals(1, result.errors.size)
        }
        client.payload = byteArrayOf(0, 7, 32, 0, 0, 0, 0, 0)
        val good = Result<BleSourceProtocol.SrcPeqConfig>()
        client.getPeqConfig(good)
        assertEquals(32, good.values.single().pointCount)
    }

    @Test fun `point requests and response indexes are bounded and status checked`() {
        val client = ReplyClient(byteArrayOf(0, 31, 100, 0, 0, 0, 1, 0, 0))
        val invalid = Result<BleSourceProtocol.SrcPeqPoint>()
        for (index in listOf(-1, 32, 255, 256)) client.getPeqPoint(index, invalid)
        val preset = Result<BleSourceProtocol.SrcPresetEqChange>()
        client.setPresetEq(-1, preset)
        client.setPresetEq(8, preset)
        assertEquals(0, client.requests)
        assertEquals(4, invalid.errors.size)
        assertEquals(2, preset.errors.size)
        for ((status, index) in listOf(BleSourceProtocol.ST_DENIED_BY_MODE to 31, 0 to 32, 0 to 0, 0 to 255)) {
            client.payload = byteArrayOf(status.toByte(), index.toByte(), 100, 0, 0, 0, 1, 0, 0)
            val result = Result<BleSourceProtocol.SrcPeqPoint>()
            client.getPeqPoint(31, result)
            assertTrue(result.values.isEmpty())
            assertEquals(1, result.errors.size)
        }
        client.payload = byteArrayOf(0, 31, 100, 0, 0, 0, 1, 0, 0)
        val good = Result<BleSourceProtocol.SrcPeqPoint>()
        client.getPeqPoint(31, good)
        assertEquals(31, good.values.single().pointIndex)
    }
}
