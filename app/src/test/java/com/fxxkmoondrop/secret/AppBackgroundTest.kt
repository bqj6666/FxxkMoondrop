package com.fxxkmoondrop.secret

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppBackgroundTest {

    @Test
    fun `clampMode rejects invalid modes and defaults to MODE_DEFAULT`() {
        assertEquals(AppBackground.MODE_DEFAULT, AppBackground.clampMode(-1))
        assertEquals(AppBackground.MODE_DEFAULT, AppBackground.clampMode(0))
        assertEquals(AppBackground.MODE_CUSTOM, AppBackground.clampMode(1))
        assertEquals(AppBackground.MODE_WALLPAPER, AppBackground.clampMode(2))
        assertEquals(AppBackground.MODE_DEFAULT, AppBackground.clampMode(99))
    }

    @Test
    fun `custom mode without image file falls back cleanly to default`() {
        val dir = Files.createTempDirectory("bg_test_empty").toFile()
        try {
            val ctx = BgTestContext(dir)
            AppBackground.setMode(ctx, AppBackground.MODE_CUSTOM)
            assertEquals(AppBackground.MODE_CUSTOM, AppBackground.mode(ctx))
            assertFalse(AppBackground.hasCustomImage(ctx))
            assertEquals(AppBackground.MODE_DEFAULT, AppBackground.effectiveMode(ctx))
            assertFalse(AppBackground.isActive(ctx))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `amoled and active background enforce mutual exclusion and ThemeUtil bypasses pure black`() {
        assertTrue(AppBackground.resolveAmoledActive(amoledPref = true, dark = true, bgActive = false))
        assertFalse(AppBackground.resolveAmoledActive(amoledPref = true, dark = true, bgActive = true))
        assertFalse(AppBackground.resolveAmoledActive(amoledPref = true, dark = false, bgActive = false))
        assertFalse(AppBackground.resolveAmoledActive(amoledPref = false, dark = true, bgActive = false))

        val dir = Files.createTempDirectory("bg_test_amoled").toFile()
        try {
            val ctx = BgTestContext(dir)
            // Force dark mode in SP
            ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putInt("theme_mode", 2).commit()

            AppBackground.setAmoled(ctx, true)
            assertTrue(ThemeUtil.amoled(ctx))
            assertTrue(ThemeUtil.amoledOn(ctx))
            assertEquals(AppBackground.MODE_DEFAULT, AppBackground.mode(ctx))

            // Switching to wallpaper sync clears amoled preference and disables amoledOn
            AppBackground.setMode(ctx, AppBackground.MODE_WALLPAPER)
            assertFalse(ThemeUtil.amoled(ctx))
            assertFalse(ThemeUtil.amoledOn(ctx))

            // Even if amoled pref is forced true in SP while custom image exists, ThemeUtil.amoledOn remains false
            val customFile = File(dir, "app_bg")
            customFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            AppBackground.setMode(ctx, AppBackground.MODE_CUSTOM)
            ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putBoolean("amoled", true).commit()
            assertTrue(AppBackground.isActive(ctx))
            assertFalse("amoledOn must remain false while custom background is active", ThemeUtil.amoledOn(ctx))

            // Enabling AMOLED through AppBackground resets background mode to default
            AppBackground.setAmoled(ctx, true)
            assertEquals(AppBackground.MODE_DEFAULT, AppBackground.mode(ctx))
            assertFalse(AppBackground.isActive(ctx))
            assertTrue(ThemeUtil.amoledOn(ctx))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `scrimAlpha and windowBlurBehindPx stay within readability bounds`() {
        val light = AppBackground.scrimAlpha(dark = false, contrastLevel = 0.0)
        val dark = AppBackground.scrimAlpha(dark = true, contrastLevel = 0.0)
        val high = AppBackground.scrimAlpha(dark = true, contrastLevel = 0.8)
        assertTrue(light in 50..165)
        assertTrue(dark in 50..165)
        assertTrue(high > dark)
        assertTrue(high <= 165)

        val scrim = AppBackground.scrimColor(0xFF112233.toInt(), dark = false, contrastLevel = 0.0)
        assertEquals(0x112233, scrim and 0x00FFFFFF)
        assertEquals(light, (scrim ushr 24) and 0xFF)

        assertEquals(0, AppBackground.windowBlurBehindPx(22, Float.NaN))
        assertEquals(0, AppBackground.windowBlurBehindPx(22, 0f))
        val blurPx = AppBackground.windowBlurBehindPx(22, 3f)
        assertTrue("expected positive blurBehindPx, got $blurPx", blurPx in 40..60)
    }

    @Test
    fun `themeSignature changes when background mode or revision changes`() {
        val dir = Files.createTempDirectory("bg_test_sig").toFile()
        try {
            val ctx = BgTestContext(dir)
            val sig0 = ThemeUtil.themeSignature(ctx)

            AppBackground.setMode(ctx, AppBackground.MODE_WALLPAPER)
            val sigWp = ThemeUtil.themeSignature(ctx)
            assertNotEquals(sig0, sigWp)

            ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .edit().putInt(AppBackground.KEY_REV, 1).commit()
            val sigRev = ThemeUtil.themeSignature(ctx)
            assertNotEquals(sigWp, sigRev)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `source code has no const val aliasing R resource ids`() {
        val srcDir = sequenceOf(
            File("src/com/fxxkmoondrop/secret"),
            File("../src/com/fxxkmoondrop/secret")
        ).first { it.isDirectory }
        val badPattern = Regex("""\bconst\s+val\b[^\n]*\bR\.""")
        val offending = mutableListOf<String>()
        srcDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    if (badPattern.containsMatchIn(line)) {
                        offending += "${file.name}:${idx + 1}: ${line.trim()}"
                    }
                }
            }
        assertTrue(
            "AGP 9 compiles R.* stubs as 0; const val aliases fold 0 into bytecode: $offending",
            offending.isEmpty()
        )
    }

    private class BgTestContext(private val dir: File) : ContextWrapper(null) {
        private val flags = mutableMapOf<String, Boolean>()
        private val ints = mutableMapOf<String, Int>()
        private val strings = mutableMapOf<String, String?>()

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
                "getBoolean" -> flags[args[0] as String] ?: (args[1] as Boolean)
                "getInt" -> ints[args[0] as String] ?: (args[1] as Int)
                "getString" -> strings[args[0] as String] ?: (args[1] as? String)
                "edit" -> editor
                else -> null
            }
        } as SharedPreferences

        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = dir
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        override fun getSystemService(name: String): Any? = null
    }
}
