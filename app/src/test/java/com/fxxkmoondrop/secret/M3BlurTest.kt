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
    fun `frostedAlpha uses higher default transparency and boosts contrast and amoled`() {
        for (role in M3Blur.SurfaceRole.entries) {
            val light = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.0)
            val dark = M3Blur.frostedAlpha(role, dark = true, amoledOn = false, contrastLevel = 0.0)
            val amoled = M3Blur.frostedAlpha(role, dark = true, amoledOn = true, contrastLevel = 0.0)
            val midContrast = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.25)
            val highContrast = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.5)
            val maxContrast = M3Blur.frostedAlpha(role, dark = true, amoledOn = true, contrastLevel = 1.0)

            assertTrue("light default alpha out of [120,195]: $light", light in 120..195)
            assertTrue("dark default alpha out of [120,195]: $dark", dark in 120..195)
            assertTrue("amoled default alpha out of [135,215]: $amoled", amoled in 135..215)
            assertTrue("AMOLED should increase alpha for $role ($amoled vs $dark)", amoled > dark)
            assertTrue("mid contrast should boost alpha for $role ($midContrast vs $light)", midContrast > light)
            assertTrue("high contrast should exceed mid contrast for $role ($highContrast vs $midContrast)", highContrast > midContrast)
            assertTrue("clamped at 245 ($maxContrast)", maxContrast <= 245)
        }
    }

    @Test
    fun `transparency slider clamps range and decreases frostedAlpha monotonically`() {
        assertEquals(M3Blur.MIN_TRANSPARENCY, M3Blur.clampTransparency(-5))
        assertEquals(M3Blur.MAX_TRANSPARENCY, M3Blur.clampTransparency(100))
        assertEquals(55, M3Blur.clampTransparency(55))

        for (role in M3Blur.SurfaceRole.entries) {
            val lowTrans = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.0, transparencyPercent = 15)
            val midTrans = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.0, transparencyPercent = 50)
            val highTrans = M3Blur.frostedAlpha(role, dark = false, amoledOn = false, contrastLevel = 0.0, transparencyPercent = 80)

            assertTrue("low transparency must be more opaque than default ($lowTrans vs $midTrans)", lowTrans > midTrans)
            assertTrue("default must be more opaque than high transparency ($midTrans vs $highTrans)", midTrans > highTrans)
            assertTrue("high transparency keeps minimum readability ($highTrans)", highTrans >= 45)
        }
    }

    @Test
    fun `blur radius preference clamps bounds and scales per role`() {
        assertEquals(M3Blur.MIN_RADIUS_DP, M3Blur.clampBlurRadiusDp(0))
        assertEquals(M3Blur.MAX_RADIUS_DP, M3Blur.clampBlurRadiusDp(99))
        assertEquals(24, M3Blur.clampBlurRadiusDp(24))

        val cardR = M3Blur.roleBlurRadiusDp(24, M3Blur.SurfaceRole.CARD)
        val drawerR = M3Blur.roleBlurRadiusDp(24, M3Blur.SurfaceRole.DRAWER)
        val topBarR = M3Blur.roleBlurRadiusDp(24, M3Blur.SurfaceRole.TOP_BAR)
        assertEquals(24f, cardR, 0.001f)
        assertTrue(drawerR > cardR)
        assertTrue(topBarR < cardR)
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
    fun `resolveTintColorWithMinAlpha enforces readability floor only when needed`() {
        val sample = 0x12345678
        val highTrans = M3Blur.resolveTintColorWithMinAlpha(
            baseColor = sample,
            role = M3Blur.SurfaceRole.CARD,
            dark = false,
            amoledOn = false,
            contrastLevel = 0.0,
            blurred = true,
            transparencyPercent = 80,
            minAlpha = 145
        )
        assertEquals(145, (highTrans ushr 24) and 0xFF)
        assertEquals(sample and 0x00FFFFFF, highTrans and 0x00FFFFFF)

        val lowTrans = M3Blur.resolveTintColorWithMinAlpha(
            baseColor = sample,
            role = M3Blur.SurfaceRole.CARD,
            dark = false,
            amoledOn = false,
            contrastLevel = 0.0,
            blurred = true,
            transparencyPercent = 15,
            minAlpha = 145
        )
        assertTrue(((lowTrans ushr 24) and 0xFF) > 145)

        val unblurred = M3Blur.resolveTintColorWithMinAlpha(
            baseColor = sample,
            role = M3Blur.SurfaceRole.CARD,
            dark = false,
            amoledOn = false,
            contrastLevel = 0.0,
            blurred = false,
            transparencyPercent = 80,
            minAlpha = 145
        )
        assertEquals(0xFF, (unblurred ushr 24) and 0xFF)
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
        val frostedAlpha = 140

        assertEquals(surface, M3Blur.blendHeaderFill(surface, scrolled, 0f, blurred = true, frostedAlpha = frostedAlpha))
        assertEquals(surface, M3Blur.blendHeaderFill(surface, scrolled, Float.NaN, blurred = true, frostedAlpha = frostedAlpha))

        val endBlurred = M3Blur.blendHeaderFill(surface, scrolled, 1f, blurred = true, frostedAlpha = frostedAlpha)
        assertEquals(frostedAlpha, (endBlurred ushr 24) and 0xFF)
        assertEquals(scrolled and 0x00FFFFFF, endBlurred and 0x00FFFFFF)

        val endOpaque = M3Blur.blendHeaderFill(surface, scrolled, 1f, blurred = false, frostedAlpha = frostedAlpha)
        assertEquals(scrolled, endOpaque)
    }

    @Test
    fun `blendHeaderFill with transparentAtTop is zero alpha at rest and fades in on scroll`() {
        val surface = 0xFF203040.toInt()
        val scrolled = 0xFF607080.toInt()
        val frostedAlpha = 140

        val topFill = M3Blur.blendHeaderFill(
            surface, scrolled, 0f, blurred = true, frostedAlpha = frostedAlpha, transparentAtTop = true
        )
        assertEquals(0, (topFill ushr 24) and 0xFF)

        val nanFill = M3Blur.blendHeaderFill(
            surface, scrolled, Float.NaN, blurred = true, frostedAlpha = frostedAlpha, transparentAtTop = true
        )
        assertEquals(0, (nanFill ushr 24) and 0xFF)

        val endBlurred = M3Blur.blendHeaderFill(
            surface, scrolled, 1f, blurred = true, frostedAlpha = frostedAlpha, transparentAtTop = true
        )
        assertEquals(frostedAlpha, (endBlurred ushr 24) and 0xFF)
        assertEquals(scrolled and 0x00FFFFFF, endBlurred and 0x00FFFFFF)

        val endFallback = M3Blur.blendHeaderFill(
            surface, scrolled, 1f, blurred = false, frostedAlpha = frostedAlpha, transparentAtTop = true
        )
        assertEquals(235, (endFallback ushr 24) and 0xFF)
    }

    @Test
    fun `cardFallbackAlpha stays within bounds and boosts on higher contrast`() {
        val light = M3Blur.cardFallbackAlpha(dark = false, contrastLevel = 0.0)
        val dark = M3Blur.cardFallbackAlpha(dark = true, contrastLevel = 0.0)
        val highContrast = M3Blur.cardFallbackAlpha(dark = true, contrastLevel = 0.8)
        assertTrue(light in 180..245)
        assertTrue(dark in 180..245)
        assertTrue(highContrast > dark)
        assertTrue(highContrast <= 245)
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
    fun `blur preferences update ThemeUtil themeSignature`() {
        val ctx = PrefsTestContext()
        assertTrue("ui_blur should default to true", M3Blur.isEnabled(ctx))
        assertEquals(M3Blur.DEFAULT_TRANSPARENCY, M3Blur.transparencyPercent(ctx))
        assertEquals(M3Blur.DEFAULT_RADIUS_DP, M3Blur.blurRadiusDp(ctx))
        val sigInit = ThemeUtil.themeSignature(ctx)

        M3Blur.setEnabled(ctx, false)
        assertFalse(M3Blur.isEnabled(ctx))
        val sigOff = ThemeUtil.themeSignature(ctx)
        assertNotEquals("themeSignature must change when blur toggles off", sigInit, sigOff)

        M3Blur.setEnabled(ctx, true)
        assertEquals(sigInit, ThemeUtil.themeSignature(ctx))

        M3Blur.setTransparencyPercent(ctx, 70)
        val sigTrans = ThemeUtil.themeSignature(ctx)
        assertNotEquals("themeSignature must change when transparency changes", sigInit, sigTrans)

        M3Blur.setBlurRadiusDp(ctx, 32)
        val sigRadius = ThemeUtil.themeSignature(ctx)
        assertNotEquals("themeSignature must change when blur radius changes", sigTrans, sigRadius)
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
