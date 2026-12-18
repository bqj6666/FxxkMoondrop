package com.fxxkmoondrop.secret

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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Stage3RegressionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() {
        ProbeBudget.reset()
        PopupGate.clear("AA:BB:CC:DD:EE:FF", "MOONDROP Pill")
        PopupGate.clear("11:22:33:44:55:01", "MOONDROP Pill")
        PopupGate.clear("11:22:33:44:55:02", "MOONDROP Edge")
        PopupGate.clear("11:22:33:44:55:66", "MOONDROP Robin")
    }

    @Test
    fun `ProbeBudget exhaustedNames preserves original display casing and resets cleanly`() {
        ProbeBudget.reset()
        ProbeBudget.note("  Moondrop Pill  ")
        ProbeBudget.note("moondrop pill")
        assertFalse(ProbeBudget.allow("MOONDROP PILL"))
        assertEquals(listOf("Moondrop Pill"), ProbeBudget.exhaustedNames())

        ProbeBudget.reset()
        assertEquals(emptyList<String>(), ProbeBudget.exhaustedNames())
        ProbeBudget.note("MOONDROP ROBIN")
        ProbeBudget.note("moondrop robin")
        assertEquals(listOf("MOONDROP ROBIN"), ProbeBudget.exhaustedNames())
    }

    @Test
    fun `PopupGate clear clears userClosedKeys so real headset reconnect can show popup again`() {
        val ctx = TestAppContext(tmp.newFolder("pg_clear"))
        assertTrue(PopupGate.tryShowConnected(ctx, "11:22:33:44:55:66", "MOONDROP Robin"))

        PopupGate.markUserClosed("11:22:33:44:55:66", "MOONDROP Robin")
        // Simulates disconnect cleanup via clear()
        PopupGate.clear("11:22:33:44:55:66", "MOONDROP Robin")
        assertTrue(PopupGate.tryShowConnected(ctx, "11:22:33:44:55:66", "MOONDROP Robin"))
    }

    @Test
    fun `PopupGate markUserClosed on simulated or disconnected device does not suppress real device`() {
        val ctx = TestAppContext(tmp.newFolder("pg_sim"))

        // Simulated popup opened, then closed via simulated key and/or null-address sheet broadcast
        assertTrue(PopupGate.tryShowConnected(ctx, "AA:BB:CC:DD:EE:FF", "MOONDROP Pill"))
        PopupGate.markUserClosed("AA:BB:CC:DD:EE:FF", "MOONDROP Pill")
        PopupGate.markUserClosed(null, "MOONDROP Pill")

        // Real headset with the same model name must still show popup
        assertTrue(PopupGate.tryShowConnected(ctx, "11:22:33:44:55:01", "MOONDROP Pill"))

        // Closing when no real device is connected must not suppress later real connection
        PopupGate.markUserClosed("11:22:33:44:55:02", "MOONDROP Edge")
        PopupGate.markUserClosed(null, "MOONDROP Edge")
        assertTrue(PopupGate.tryShowConnected(ctx, "11:22:33:44:55:02", "MOONDROP Edge"))
    }

    @Test
    fun `AppLog dumpAll outputs rotated runtime_1_log before active runtime_log chronologically`() {
        val dir = tmp.newFolder("applog")
        val ctx = TestAppContext(dir)
        AppLog.init(ctx)
        AppLog.i("Stage3Test", "second-active-entry")
        AppLog.dumpAll()

        val activeLog = dir.walkTopDown().firstOrNull { it.isFile && it.name == "runtime.log" }
        assertNotNull("runtime.log should exist under filesDir", activeLog)
        val rotatedLog = File(activeLog!!.parentFile, "runtime.1.log")
        rotatedLog.writeText("2026-01-01 00:00:00 [I] [Stage3Test] first-rotated-entry\n", Charsets.UTF_8)

        val dump = AppLog.dumpAll()
        val firstIdx = dump.indexOf("first-rotated-entry")
        val secondIdx = dump.indexOf("second-active-entry")
        assertTrue("rotated entry missing: $dump", firstIdx >= 0)
        assertTrue("active entry missing: $dump", secondIdx >= 0)
        assertTrue("rotated log must precede active log in dumpAll()", firstIdx < secondIdx)
    }

    @Test
    fun `BootReceiver keeps monitor_idle when startService fails`() {
        val ctx = TestAppContext(tmp.newFolder("boot"))
        ctx.flags["monitor_idle"] = true
        ctx.rejectStart = true

        val bootIntent = object : Intent() {
            override fun getAction(): String = Intent.ACTION_BOOT_COMPLETED
        }
        BootReceiver().onReceive(ctx, bootIntent)
        assertEquals(true, ctx.flags["monitor_idle"])
        assertEquals(1, ctx.starts)
    }

    @Test
    fun `UpdateChecker setChannel clears stale pendingUpdate when switching channels`() {
        val ctx = TestAppContext(tmp.newFolder("upd_ch"))
        ctx.strings["update_avail_tag"] = "999-9.9.9"
        ctx.strings["update_avail_name"] = "9.9.9"
        assertEquals("999-9.9.9" to "9.9.9", UpdateChecker.pendingUpdate(ctx))

        UpdateChecker.setChannel(ctx, UpdateChecker.Channel.STABLE)
        assertNotNull(UpdateChecker.pendingUpdate(ctx))

        UpdateChecker.setChannel(ctx, UpdateChecker.Channel.PRERELEASE)
        org.junit.Assert.assertNull(UpdateChecker.pendingUpdate(ctx))
    }

    private class TestAppContext(private val dir: File) : ContextWrapper(null) {
        val flags = mutableMapOf<String, Boolean>()
        val ints = mutableMapOf<String, Int>()
        val strings = mutableMapOf<String, String?>()
        var starts = 0
        var rejectStart = false

        private val editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { self, method, args ->
            when (method.name) {
                "putBoolean" -> { flags[args[0] as String] = args[1] as Boolean; self }
                "putInt" -> { ints[args[0] as String] = args[1] as Int; self }
                "putString" -> { strings[args[0] as String] = args[1] as? String; self }
                "remove" -> {
                    val key = args[0] as String
                    flags.remove(key)
                    ints.remove(key)
                    strings.remove(key)
                    self
                }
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
                "getString" -> strings[args[0] as String] ?: (args[1] as? String)
                "edit" -> editor
                else -> null
            }
        } as SharedPreferences

        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = HookIpc.APP
        override fun getFilesDir(): File = dir
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        override fun getSystemService(name: String): Any? = null
        override fun sendBroadcast(intent: Intent?) {}
        override fun startService(service: Intent?): ComponentName? {
            starts++
            if (rejectStart) throw IllegalStateException("Background start denied")
            return null
        }
    }
}
