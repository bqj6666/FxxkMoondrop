package com.fxxkmoondrop.secret

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3BlurTest {

    @Test
    fun `frostedAlpha stays within translucent bounds and boosts contrast and amoled`() {
        for (role in M3Blur.SurfaceRole.entries) {
            val light = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.0)
            val dark = M3Blur.frostedAlpha(role, dark = true, amoledOn = false, contrastLevel = 0.0)
            val amoled = M3Blur.frostedAlpha(role, dark = true, amoledOn = true, contrastLevel = 0.0)
            val midContrast = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.25)
            val highContrast = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.5)
            val maxContrast = M3Blur.frostedAlpha(role, dark = true, amoledOn = true, contrastLevel = 1.0)

            assertTrue("light alpha out of [180,245]: $light", light in 180..245)
            assertTrue("dark alpha out of [180,245]: $dark", dark in 180..245)
            assertTrue("amoled alpha out of [180,245]: $amoled", amoled in 180..245)
            assertTrue("AMOLED should increase alpha for $role ($amoled vs $dark)", amoled > dark)
            assertTrue("mid contrast should boost alpha for $role ($midContrast vs $light)", midContrast > light)
            assertTrue("high contrast should exceed mid contrast for $role ($highContrast vs $midContrast)", highContrast > midContrast)
            assertTrue("clamped at 245 ($maxContrast)", maxContrast <= 245)
        }
    }

    @Test
    fun `resolveTintColor preserves RGB and sets opaque alpha when blur disabled`() {
        val sample = 0x12345678
        val rgbMask = 0x00FFFFFF
        for (role in M3Blur.SurfaceRole.entries) {
            for (dark in listOf(false, true)) {
                val opaque = M3Blur.resolveTintColor(sample, role, dark, amoledOn = false, contrastLevel = 0.0, blurred = false)
                assertEquals(0xFF, (opaque ushr 24) and 0xFF)
                assertEquals(sample and rgbMask, opaque and rgbMask)

                val frosted = M3Blur.resolveTintColor(sample, role, dark, amoledOn = false, contrastLevel = 0.0, blurred = true)
                val expectedAlpha = M3Blur.frostedAlpha(role, dark, amoledOn = false, contrastLevel = 0.0)
                assertEquals(expectedAlpha, (frosted ushr 24) and 0xFF)
                assertEquals(sample and rgbMask, frosted and rgbMask)
            }
        }
    }

    @Test
    fun `headerBlurFraction handles boundaries NaN and monotonicity`() {
        assertEquals(0f, M3Blur.headerBlurFraction(Float.NaN), 0.0001f)
        assertEquals(0f, M3Blur.headerBlurFraction(-0.5f), 0.0001f)
        assertEquals(0f, M3Blur.headerBlurFraction(0f), 0.0001f)
        assertEquals(0f, M3Blur.headerBlurFraction(0.04f), 0.0001f)
        assertEquals(1f, M3Blur.headerBlurFraction(0.60f), 0.0001f)
        assertEquals(1f, M3Blur.headerBlurFraction(1f), 0.0001f)
        assertEquals(1f, M3Blur.headerBlurFraction(2f), 0.0001f)

        var prev = -1f
        for (step in 0..100) {
            val t = step / 100f
            val frac = M3Blur.headerBlurFraction(t)
            assertTrue("frac out of [0,1] at t=$t: $frac", frac in 0f..1f)
            assertTrue("non-monotonic at t=$t: $frac < $prev", frac >= prev)
            prev = frac
        }
    }

    @Test
    fun `blendHeaderFill returns opaque surface at 0 and target fill at 1`() {
        val surface = 0xFF203040.toInt()
        val scrolled = 0xFF607080.toInt()
        val frostedAlpha = 198

        assertEquals(surface, M3Blur.blendHeaderFill(surface, scrolled, 0f, blurred = true, frostedAlpha = frostedAlpha))
        assertEquals(surface, M3Blur.blendHeaderFill(surface, scrolled, Float.NaN, blurred = true, frostedAlpha = frostedAlpha))

        val endBlurred = M3Blur.blendHeaderFill(surface, scrolled, 1f, blurred = true, frostedAlpha = frostedAlpha)
        assertEquals(frostedAlpha, (endBlurred ushr 24) and 0xFF)
        assertEquals(scrolled and 0x00FFFFFF, endBlurred and 0x00FFFFFF)

        val endOpaque = M3Blur.blendHeaderFill(surface, scrolled, 1f, blurred = false, frostedAlpha = frostedAlpha)
        assertEquals(scrolled, endOpaque)
    }

    @Test
    fun `clampBlurRadiusPx handles non finite negative and oversized inputs`() {
        assertEquals(0f, M3Blur.clampBlurRadiusPx(Float.NaN), 0.0001f)
        assertEquals(0f, M3Blur.clampBlurRadiusPx(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0f, M3Blur.clampBlurRadiusPx(Float.NEGATIVE_INFINITY), 0.0001f)
        assertEquals(0f, M3Blur.clampBlurRadiusPx(-12f), 0.0001f)
        assertEquals(48f, M3Blur.clampBlurRadiusPx(48f), 0.0001f)
        assertEquals(M3Blur.MAX_BLUR_RADIUS_PX, M3Blur.clampBlurRadiusPx(500f), 0.0001f)
    }

    @Test
    fun `dialogDimAmount uses lighter scrim when blur is active`() {
        assertEquals(0.50f, M3Blur.dialogDimAmount(blurred = false, dark = false), 0.0001f)
        assertEquals(0.50f, M3Blur.dialogDimAmount(blurred = false, dark = true), 0.0001f)
        assertTrue(M3Blur.dialogDimAmount(blurred = true, dark = false) < 0.50f)
        assertTrue(M3Blur.dialogDimAmount(blurred = true, dark = true) < 0.50f)
    }

    @Test
    fun `blur preference defaults to true and updates ThemeUtil themeSignature`() {
        val ctx = PrefsTestContext()
        assertTrue("ui_blur should default to true", M3Blur.isEnabled(ctx))
        val sigOn = ThemeUtil.themeSignature(ctx)

        M3Blur.setEnabled(ctx, false)
        assertFalse(M3Blur.isEnabled(ctx))
        val sigOff = ThemeUtil.themeSignature(ctx)
        assertNotEquals("themeSignature must change when blur toggles off", sigOn, sigOff)

        M3Blur.setEnabled(ctx, true)
        assertTrue(M3Blur.isEnabled(ctx))
        assertEquals(sigOn, ThemeUtil.themeSignature(ctx))
    }

    private class PrefsTestContext : ContextWrapper(null) {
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
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        override fun getSystemService(name: String): Any? = null
    }
}
