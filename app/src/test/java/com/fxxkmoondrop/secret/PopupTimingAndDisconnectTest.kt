package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PopupTimingAndDisconnectTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() {
        PopupGate.clear(CLASSIC_ADDR, DEVICE_NAME)
        PopupGate.clear(GATT_ADDR, DEVICE_NAME)
        PopupGate.clear(OTHER_ADDR, OTHER_NAME)
    }

    @Test
    fun `filterStaleGattKeys drops zombie GATT sibling after audio disconnects`() {
        val gattKey = "$GATT_ADDR|$DEVICE_NAME"
        val audioKey = "$CLASSIC_ADDR|$DEVICE_NAME"

        // Audio disconnected while proxies are ready -> zombie GATT dropped
        val afterDisconnect = HeadsetDetectService.filterStaleGattKeys(
            audioKeys = emptySet(),
            gattKeys = setOf(gattKey),
            proxiesReady = true,
            prevAudioKeys = setOf(audioKey)
        )
        assertTrue(afterDisconnect.isEmpty())

        // Audio still connected -> GATT retained
        val whileConnected = HeadsetDetectService.filterStaleGattKeys(
            audioKeys = setOf(audioKey),
            gattKeys = setOf(gattKey),
            proxiesReady = true,
            prevAudioKeys = setOf(audioKey)
        )
        assertEquals(setOf(audioKey, gattKey), whileConnected)

        // Proxies not ready yet -> GATT retained
        val beforeProxiesReady = HeadsetDetectService.filterStaleGattKeys(
            audioKeys = emptySet(),
            gattKeys = setOf(gattKey),
            proxiesReady = false,
            prevAudioKeys = setOf(audioKey)
        )
        assertEquals(setOf(gattKey), beforeProxiesReady)

        // Device was never seen in prevAudioKeys -> GATT retained
        val neverAudio = HeadsetDetectService.filterStaleGattKeys(
            audioKeys = emptySet(),
            gattKeys = setOf(gattKey),
            proxiesReady = true,
            prevAudioKeys = emptySet()
        )
        assertEquals(setOf(gattKey), neverAudio)
    }

    @Test
    fun `shouldTriggerPollPopup fires only for newly connected audio keys`() {
        val gattKey = "$GATT_ADDR|$DEVICE_NAME"
        val audioKey = "$CLASSIC_ADDR|$DEVICE_NAME"
        val otherAudioKey = "$OTHER_ADDR|$OTHER_NAME"

        assertTrue(HeadsetDetectService.shouldTriggerPollPopup(audioKey, setOf(audioKey), emptySet()))
        assertFalse(HeadsetDetectService.shouldTriggerPollPopup(gattKey, setOf(audioKey), emptySet()))
        assertFalse(HeadsetDetectService.shouldTriggerPollPopup(audioKey, setOf(audioKey), setOf(audioKey)))
        assertFalse(HeadsetDetectService.shouldTriggerPollPopup(gattKey, emptySet(), emptySet()))
        assertTrue(HeadsetDetectService.shouldTriggerPollPopup(otherAudioKey, setOf(otherAudioKey), setOf(audioKey)))
    }

    @Test
    fun `isOtherAudioProfileConnected guards staggered HFP and A2DP disconnects only`() {
        assertTrue(
            HeadsetReceiver.isOtherAudioProfileConnected(
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                CLASSIC_ADDR,
                a2dpAddrs = { listOf(CLASSIC_ADDR.lowercase()) },
                headsetAddrs = { emptyList() }
            )
        )
        assertTrue(
            HeadsetReceiver.isOtherAudioProfileConnected(
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                CLASSIC_ADDR,
                a2dpAddrs = { emptyList() },
                headsetAddrs = { listOf(CLASSIC_ADDR) }
            )
        )
        assertFalse(
            HeadsetReceiver.isOtherAudioProfileConnected(
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                CLASSIC_ADDR,
                a2dpAddrs = { listOf(CLASSIC_ADDR) },
                headsetAddrs = { listOf(CLASSIC_ADDR) }
            )
        )
        assertFalse(
            HeadsetReceiver.isOtherAudioProfileConnected(
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                CLASSIC_ADDR,
                a2dpAddrs = { emptyList() },
                headsetAddrs = { emptyList() }
            )
        )
    }

    @Test
    fun `BootReceiver emits popup immediately when startService is rejected even with waitGaia true`() {
        val actions = listOf(
            BluetoothDevice.ACTION_ACL_CONNECTED to -1,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED to BluetoothProfile.STATE_CONNECTED,
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED to BluetoothProfile.STATE_CONNECTED,
        )
        for ((idx, pair) in actions.withIndex()) {
            val (action, state) = pair
            PopupGate.clear(CLASSIC_ADDR, DEVICE_NAME)
            val ctx = PopupTestContext(tmp.newFolder("boot_$idx")).apply {
                flags["monitor_idle"] = true
                flags["popup_wait_gaia"] = true
                rejectStart = true
            }
            val intent = BtEventIntent(action, state, DEVICE_NAME, CLASSIC_ADDR)
            BootReceiver().onReceive(ctx, intent)

            assertEquals("monitor_idle must remain true when startService fails", true, ctx.flags["monitor_idle"])
            assertEquals("expected popup broadcast on $action", 1, ctx.broadcasts.size)
        }
    }

    @Test
    fun `PopupGate emitPopup sets foreground flag and records AppLog`() {
        val ctx = PopupTestContext(tmp.newFolder("popup_fg")).apply {
            flags["popup_wait_gaia"] = false
        }
        assertTrue(PopupGate.tryShowConnected(ctx, CLASSIC_ADDR, DEVICE_NAME))
        assertEquals(1, ctx.broadcasts.size)
        assertTrue(
            "PopupGate.emitPopup should set Intent.FLAG_RECEIVER_FOREGROUND",
            repoFile("src/com/fxxkmoondrop/secret/PopupGate.kt").readText()
                .contains("i.addFlags(Intent.FLAG_RECEIVER_FOREGROUND)")
        )
        assertTrue(
            "AppLog should record fastpair trigger sent",
            AppLog.snapshot().contains("fastpair trigger sent for $DEVICE_NAME")
        )
    }

    @Test
    fun `GaiaBleClient rejects classic MAC as LE candidate and uses direct RFCOMM`() {
        assertFalse(GaiaBleClient.shouldAcceptLeAddressCandidate(BluetoothDevice.DEVICE_TYPE_CLASSIC))
        assertTrue(GaiaBleClient.shouldAcceptLeAddressCandidate(BluetoothDevice.DEVICE_TYPE_LE))
        assertTrue(GaiaBleClient.shouldAcceptLeAddressCandidate(BluetoothDevice.DEVICE_TYPE_DUAL))
        assertTrue(GaiaBleClient.shouldAcceptLeAddressCandidate(BluetoothDevice.DEVICE_TYPE_UNKNOWN))

        assertTrue(GaiaBleClient.shouldUseDirectRfcomm(BluetoothDevice.DEVICE_TYPE_CLASSIC, CLASSIC_ADDR, null, false))
        assertTrue(
            GaiaBleClient.shouldUseDirectRfcomm(
                BluetoothDevice.DEVICE_TYPE_CLASSIC,
                CLASSIC_ADDR,
                CLASSIC_ADDR.lowercase(),
                false
            )
        )
        assertFalse(
            GaiaBleClient.shouldUseDirectRfcomm(
                BluetoothDevice.DEVICE_TYPE_CLASSIC,
                CLASSIC_ADDR,
                GATT_ADDR,
                false
            )
        )
        assertFalse(
            GaiaBleClient.shouldUseDirectRfcomm(
                BluetoothDevice.DEVICE_TYPE_CLASSIC,
                CLASSIC_ADDR,
                CLASSIC_ADDR,
                true
            )
        )
        assertFalse(GaiaBleClient.shouldUseDirectRfcomm(BluetoothDevice.DEVICE_TYPE_DUAL, CLASSIC_ADDR, null, false))
    }

    @Test
    fun `FastPairHookEntry propagates device name via HalfSheet intent across GMS processes`() {
        assertEquals(
            "Space Travel 2",
            com.fxxkmoondrop.secret.hook.FastPairHookEntry.resolveSheetDeviceName("Space Travel 2", "Old Name")
        )
        assertEquals(
            "Old Name",
            com.fxxkmoondrop.secret.hook.FastPairHookEntry.resolveSheetDeviceName("", "Old Name")
        )
        assertEquals(
            "Old Name",
            com.fxxkmoondrop.secret.hook.FastPairHookEntry.resolveSheetDeviceName(null, "Old Name")
        )
        assertEquals(
            null,
            com.fxxkmoondrop.secret.hook.FastPairHookEntry.resolveSheetDeviceName(null, "")
        )
        val src = repoFile("src/com/fxxkmoondrop/secret/hook/FastPairHookEntry.kt").readText()
        assertTrue(src.contains("intent.putExtra(EXTRA_DEVICE_NAME, name)"))
        assertTrue(src.contains("val dn = it.getStringExtra(EXTRA_DEVICE_NAME)"))
    }

    private fun repoFile(path: String): File = sequenceOf(File(path), File("../$path")).first { it.isFile }

    private class BtEventIntent(
        private val actionName: String,
        private val state: Int,
        private val deviceName: String?,
        private val address: String?,
    ) : Intent() {
        override fun getAction(): String = actionName
        override fun getIntExtra(name: String?, defaultValue: Int): Int =
            if (name == BluetoothProfile.EXTRA_STATE) state else defaultValue
        override fun getStringExtra(name: String?): String? = when (name) {
            BluetoothDevice.EXTRA_NAME -> deviceName
            "android.bluetooth.device.extra.ADDRESS" -> address
            else -> null
        }
    }

    private class PopupTestContext(private val dir: File) : ContextWrapper(null) {
        val flags = mutableMapOf<String, Boolean>()
        val ints = mutableMapOf<String, Int>()
        val broadcasts = mutableListOf<Intent>()
        var rejectStart = false

        private val editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { self, method, args ->
            when (method.name) {
                "putBoolean" -> { flags[args[0] as String] = args[1] as Boolean; self }
                "putInt" -> { ints[args[0] as String] = args[1] as Int; self }
                "apply" -> null
                "commit" -> true
                else -> self
            }
        } as SharedPreferences.Editor

        private val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getBoolean" -> flags[args[0] as String] ?: args[1] as Boolean
                "getInt" -> ints[args[0] as String] ?: args[1] as Int
                "getString" -> args[1]
                "edit" -> editor
                else -> null
            }
        } as SharedPreferences

        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = HookIpc.APP
        override fun getFilesDir(): File = dir
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        override fun getSystemService(name: String): Any? = null
        override fun sendBroadcast(intent: Intent?) { if (intent != null) broadcasts.add(intent) }
        override fun startService(service: Intent?): ComponentName? {
            if (rejectStart) throw IllegalStateException("Background start denied")
            return null
        }
    }

    companion object {
        private const val CLASSIC_ADDR = "26:10:22:B6:58:FF"
        private const val GATT_ADDR = "26:10:22:B6:58:AA"
        private const val DEVICE_NAME = "Space Travel 2"
        private const val OTHER_ADDR = "11:22:33:44:55:66"
        private const val OTHER_NAME = "MOONDROP Robin"
    }
}
