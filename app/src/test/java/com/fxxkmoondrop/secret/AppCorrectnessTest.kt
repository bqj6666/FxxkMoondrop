package com.fxxkmoondrop.secret

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class AppCorrectnessTest {
    @After fun resetProfile() {
        DeviceControlBridge.applyProfile(AncProfileLib.DEFAULT_DC, null)
        DeviceControlBridge.reset()
    }

    @Test fun profileEditsAndResetTakeEffectWithoutReconnect() {
        val values = mutableMapOf<String, Any>()
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
                arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getInt", "getString" -> values[args!![0]] ?: args[1]
                else -> error("Unexpected preference call: ${method.name}")
            }
        } as SharedPreferences
        val profile = AncProfileLib.DEFAULT_DC
        DeviceControlBridge.applyProfile(profile, prefs)
        DeviceControlBridge.onGainResult(2)
        assertEquals(0, DeviceControlBridge.getGainLevel())

        values["gain_map_0"] = -1
        values["gain_map_1"] = 2
        values["track_label_1"] = "Custom tracking"
        DeviceControlBridge.applyProfile(profile, prefs)
        assertNull(DeviceControlBridge.gainDeviceCode(0))
        assertEquals(2, DeviceControlBridge.gainDeviceCode(1))
        assertEquals(1, DeviceControlBridge.getGainLevel())
        assertEquals("Custom tracking", DeviceControlBridge.trackingLabels()[1])

        values.clear()
        DeviceControlBridge.applyProfile(profile, prefs)
        assertEquals(2, DeviceControlBridge.gainDeviceCode(0))
        assertEquals(0, DeviceControlBridge.getGainLevel())
        assertArrayEquals(profile.trackingLabels, DeviceControlBridge.trackingLabels())
    }

    @Test fun hiddenGainRejectsCommandsWithoutRenumberingVisibleLevels() {
        DeviceControlBridge.applyProfile(AncProfileLib.DEFAULT_DC.copy(gainMap = intArrayOf(-1, 1, 0)), null)
        DeviceControlBridge.onGainResult(1)
        val version = DeviceControlBridge.getVersion()
        for (index in listOf(-1, 0, 3, 255)) {
            assertNull(DeviceControlBridge.gainDeviceCode(index))
            DeviceControlBridge.setGain(index)
        }
        assertEquals(version, DeviceControlBridge.getVersion())
        assertEquals(1, DeviceControlBridge.getGainLevel())
        assertEquals(1, DeviceControlBridge.gainDeviceCode(1))
        assertEquals(0, DeviceControlBridge.gainDeviceCode(2))
        DeviceControlBridge.onGainResult(0)
        assertEquals(2, DeviceControlBridge.getGainLevel())
        DeviceControlBridge.onGainResult(-1)
        assertEquals(-1, DeviceControlBridge.getGainLevel())
    }

    @Test fun ldacStateUpdatesAndResetsCleanly() {
        assertFalse(DeviceControlBridge.isLdacKnown())
        assertFalse(DeviceControlBridge.isLdacOn())
        assertEquals(-1, DeviceControlBridge.getLdacState())

        DeviceControlBridge.onLdacResult(1)
        assertTrue(DeviceControlBridge.isLdacKnown())
        assertTrue(DeviceControlBridge.isLdacOn())
        assertEquals(1, DeviceControlBridge.getLdacState())

        DeviceControlBridge.onLdacResult(0)
        assertTrue(DeviceControlBridge.isLdacKnown())
        assertFalse(DeviceControlBridge.isLdacOn())
        assertEquals(0, DeviceControlBridge.getLdacState())

        DeviceControlBridge.onLdacResult(2)
        assertFalse(DeviceControlBridge.isLdacKnown())
        assertEquals(-1, DeviceControlBridge.getLdacState())

        CodecState.onResponse(GaiaCommands.C_CODEC_GET_LDAC_STATE, byteArrayOf(1))
        DeviceControlBridge.onLdacResult(1)
        DeviceControlBridge.reset()
        assertFalse(DeviceControlBridge.isLdacKnown())
        assertFalse(CodecState.isKnown(CodecState.LDAC))
    }

    @Test fun allCodecsTrackStatePendingAndResetIndependently() {
        assertArrayEquals(
            intArrayOf(CodecState.LDAC, CodecState.LHDC, CodecState.LC3),
            CodecState.ALL
        )
        for (codec in CodecState.ALL) {
            assertFalse(DeviceControlBridge.isCodecKnown(codec))
            assertFalse(DeviceControlBridge.isCodecOn(codec))
            assertFalse(DeviceControlBridge.isCodecPending(codec))
            assertEquals(-1, DeviceControlBridge.getCodecState(codec))
        }
        assertFalse(DeviceControlBridge.isAnyCodecPending())
        assertEquals(-1, DeviceControlBridge.getPendingCodec())

        DeviceControlBridge.onCodecResult(CodecState.LHDC, 1)
        DeviceControlBridge.onCodecResult(CodecState.LC3, 0)
        assertTrue(DeviceControlBridge.isCodecKnown(CodecState.LHDC) && DeviceControlBridge.isCodecOn(CodecState.LHDC))
        assertTrue(DeviceControlBridge.isCodecKnown(CodecState.LC3) && !DeviceControlBridge.isCodecOn(CodecState.LC3))
        assertFalse(DeviceControlBridge.isCodecKnown(CodecState.LDAC))

        DeviceControlBridge.onCodecPending(CodecState.LHDC, true)
        assertTrue(DeviceControlBridge.isAnyCodecPending())
        assertEquals(CodecState.LHDC, DeviceControlBridge.getPendingCodec())
        assertTrue(DeviceControlBridge.isCodecPending(CodecState.LHDC))
        assertFalse(DeviceControlBridge.isCodecPending(CodecState.LC3))

        DeviceControlBridge.onCodecPending(CodecState.LHDC, false)
        assertFalse(DeviceControlBridge.isAnyCodecPending())
        assertEquals(-1, DeviceControlBridge.getPendingCodec())

        val uiState = ControlPanel.State(
            connected = true, gaiaReady = true,
            ancMode = 0, spatialOn = false, spatialUiMode = -1,
            gainLevel = 0, ledOn = false,
            hasSpatial = false, hasGain = false, hasLed = false,
            ldacState = 0, lhdcState = 1, lc3State = 1,
            pendingCodec = CodecState.LHDC
        )
        assertEquals(0, uiState.codecState(CodecState.LDAC))
        assertEquals(1, uiState.codecState(CodecState.LHDC))
        assertEquals(1, uiState.codecState(CodecState.LC3))
        assertTrue(uiState.isAnyCodecPending())

        DeviceControlBridge.reset()
        for (codec in CodecState.ALL) {
            assertFalse(DeviceControlBridge.isCodecKnown(codec))
            assertEquals(-1, DeviceControlBridge.getCodecState(codec))
        }
        assertFalse(DeviceControlBridge.isAnyCodecPending())
    }

    @Test fun batteryStoreRejectsOutOfRangeAndClearsNegativeAndDeviceFeaturesClears() {
        val addr = "AA:BB:CC:DD:EE:01"
        try {
            BatteryStore.set(addr, 85)
            assertEquals(85, BatteryStore.get(addr))
            BatteryStore.set(addr, 255)
            assertEquals(-1, BatteryStore.get(addr))
            BatteryStore.set(addr, 70)
            BatteryStore.set(addr, -1)
            assertEquals(-1, BatteryStore.get(addr))

            BatteryStore.setGaiaLevel(addr, 1, 255)
            assertEquals(-1, BatteryStore.getGaiaLeft(addr))
            BatteryStore.setGaiaLevel(addr, 1, 60)
            assertEquals(60, BatteryStore.getGaiaLeft(addr))
            BatteryStore.setGaiaLevel(addr, 1, -1)
            assertEquals(-1, BatteryStore.getGaiaLeft(addr))

            DeviceFeatures.onSupported(intArrayOf(8, 15))
            assertTrue(DeviceFeatures.supports(8))
            DeviceFeatures.clear()
            assertFalse(DeviceFeatures.supports(8))
        } finally {
            BatteryStore.set(addr, -1)
            BatteryStore.clearGaia(addr)
            DeviceFeatures.clear()
        }
    }
}
