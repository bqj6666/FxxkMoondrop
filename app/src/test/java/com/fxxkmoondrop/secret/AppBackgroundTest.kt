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
        val zero = AppBackground.scrimAlpha(dark = false, contrastLevel = 0.0, bgTransparencyPercent = 0)
        val zeroDark = AppBackground.scrimAlpha(dark = true, contrastLevel = 0.0, bgTransparencyPercent = 0)
        val light = AppBackground.scrimAlpha(dark = false, contrastLevel = 0.0)
        val dark = AppBackground.scrimAlpha(dark = true, contrastLevel = 0.0)
        val heavy = AppBackground.scrimAlpha(dark = false, contrastLevel = 0.0, bgTransparencyPercent = 85)
        val high = AppBackground.scrimAlpha(dark = true, contrastLevel = 0.8)
        assertEquals(0, zero)
        assertEquals(0, zeroDark)
        assertTrue(light in 50..200)
        assertTrue(dark > light)
        assertTrue(heavy > light)
        assertTrue(high > dark)
        assertTrue(high <= 230)

        val scrim = AppBackground.scrimColor(0xFF112233.toInt(), dark = false, contrastLevel = 0.0)
        assertEquals(0x112233, scrim and 0x00FFFFFF)
        assertEquals(light, (scrim ushr 24) and 0xFF)

        assertEquals(0, AppBackground.windowBlurBehindPx(0, 3f))
        assertEquals(0, AppBackground.windowBlurBehindPx(-5, 3f))
        assertEquals(0, AppBackground.windowBlurBehindPx(22, Float.NaN))
        assertEquals(0, AppBackground.windowBlurBehindPx(22, 0f))
        val blurPx = AppBackground.windowBlurBehindPx(22, 3f)
        assertTrue("expected positive blurBehindPx, got $blurPx", blurPx in 40..60)
    }

    @Test
    fun `background blur and transparency preferences clamp defaults and update themeSignature`() {
        assertEquals(AppBackground.MIN_BG_BLUR_DP, AppBackground.clampBgBlurRadiusDp(-10))
        assertEquals(AppBackground.MAX_BG_BLUR_DP, AppBackground.clampBgBlurRadiusDp(99))
        assertEquals(18, AppBackground.clampBgBlurRadiusDp(18))

        assertEquals(AppBackground.MIN_BG_TRANSPARENCY, AppBackground.clampBgTransparency(-1))
        assertEquals(AppBackground.MAX_BG_TRANSPARENCY, AppBackground.clampBgTransparency(120))
        assertEquals(45, AppBackground.clampBgTransparency(45))

        assertEquals(22f, AppBackground.effectiveCardBlurDp(22f, 0), 0.001f)
        assertTrue(AppBackground.effectiveCardBlurDp(22f, 20) >= 28f)
        assertEquals(44f, AppBackground.effectiveCardBlurDp(36f, 36), 0.001f)
        assertEquals(
            AppBackground.MAX_EFFECTIVE_CARD_BLUR_DP,
            AppBackground.effectiveCardBlurDp(60f, 36),
            0.001f
        )

        val dir = Files.createTempDirectory("bg_test_sig").toFile()
        try {
            val ctx = BgTestContext(dir)
            assertEquals(AppBackground.DEFAULT_BG_BLUR_DP, AppBackground.bgBlurRadiusDp(ctx))
            assertEquals(AppBackground.DEFAULT_BG_TRANSPARENCY, AppBackground.bgTransparencyPercent(ctx))

            val sig0 = ThemeUtil.themeSignature(ctx)

            AppBackground.setMode(ctx, AppBackground.MODE_WALLPAPER)
            val sigWp = ThemeUtil.themeSignature(ctx)
            assertNotEquals(sig0, sigWp)

            ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .edit().putInt(AppBackground.KEY_REV, 1).commit()
            val sigRev = ThemeUtil.themeSignature(ctx)
            assertNotEquals(sigWp, sigRev)

            AppBackground.setBgBlurRadiusDp(ctx, 20)
            assertEquals(20, AppBackground.bgBlurRadiusDp(ctx))
            val sigBgBlur = ThemeUtil.themeSignature(ctx)
            assertNotEquals(sigRev, sigBgBlur)

            AppBackground.setBgTransparencyPercent(ctx, 60)
            assertEquals(60, AppBackground.bgTransparencyPercent(ctx))
            val sigBgAlpha = ThemeUtil.themeSignature(ctx)
            assertNotEquals(sigBgBlur, sigBgAlpha)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `boxBlurArgb preserves uniform colors softens stripes monotonically and guards edge cases`() {
        // Uniform color must stay pixel-for-pixel identical (no darkening or edge artifacts)
        val uniformColor = 0xFF7B5EA7.toInt()
        val w = 24
        val h = 18
        val uniform = IntArray(w * h) { uniformColor }
        AppBackground.boxBlurArgb(uniform, w, h, radius = 5, passes = 3)
        for (p in uniform) {
            assertEquals(uniformColor, p)
        }

        // Black / white vertical stripe pattern: gradient must decrease as radius grows
        fun maxHorizontalGradient(buf: IntArray): Int {
            var maxGrad = 0
            for (y in 0 until h) {
                for (x in 1 until w) {
                    val c0 = buf[y * w + x - 1]
                    val c1 = buf[y * w + x]
                    val grad = kotlin.math.abs((c1 and 0xFF) - (c0 and 0xFF))
                    if (grad > maxGrad) maxGrad = grad
                }
            }
            return maxGrad
        }

        fun makeStripes(): IntArray = IntArray(w * h) { idx ->
            val x = idx % w
            if (x < w / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }

        val r0 = makeStripes()
        val r2 = makeStripes().also { AppBackground.boxBlurArgb(it, w, h, radius = 2, passes = 3) }
        val r6 = makeStripes().also { AppBackground.boxBlurArgb(it, w, h, radius = 6, passes = 3) }
        val g0 = maxHorizontalGradient(r0)
        val g2 = maxHorizontalGradient(r2)
        val g6 = maxHorizontalGradient(r6)
        assertTrue("expected g0($g0) > g2($g2) > g6($g6) > 0", g0 > g2 && g2 > g6 && g6 > 0)
        for (p in r6) {
            assertEquals(0xFF, (p ushr 24) and 0xFF)
        }

        // Degenerate inputs must not throw
        val single = intArrayOf(0xFF123456.toInt())
        AppBackground.boxBlurArgb(single, 1, 1, radius = 10, passes = 3)
        assertEquals(0xFF123456.toInt(), single[0])
        AppBackground.boxBlurArgb(single, 1, 1, radius = 0, passes = 3)
        AppBackground.boxBlurArgb(intArrayOf(), 0, 0, radius = 3, passes = 3)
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
