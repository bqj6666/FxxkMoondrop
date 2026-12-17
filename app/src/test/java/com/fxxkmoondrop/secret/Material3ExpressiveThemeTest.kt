package com.fxxkmoondrop.secret

import com.materialkolor.contrast.Contrast
import com.materialkolor.dynamiccolor.ColorSpec.SpecVersion
import com.materialkolor.hct.Hct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Material3ExpressiveThemeTest {

    private val expectedRoles = listOf(
        "primary", "onPrimary", "primaryContainer", "onPrimaryContainer",
        "secondary", "onSecondary", "secondaryContainer", "onSecondaryContainer",
        "tertiary", "onTertiary", "tertiaryContainer", "onTertiaryContainer",
        "error", "onError", "errorContainer", "onErrorContainer",
        "surface", "surfaceDim", "surfaceBright",
        "surfaceContainerLowest", "surfaceContainerLow", "surfaceContainer",
        "surfaceContainerHigh", "surfaceContainerHighest",
        "onSurface", "onSurfaceVariant", "outline", "outlineVariant",
        "inverseSurface", "inverseOnSurface", "inversePrimary"
    )

    private fun tone(argb: Int): Double = Hct.fromInt(argb).tone

    private fun contrast(fgArgb: Int, bgArgb: Int): Double =
        Contrast.ratioOfTones(tone(fgArgb), tone(bgArgb))

    @Test
    fun colorSpec_mapsDirectlyToOfficialSpecVersion() {
        assertEquals(SpecVersion.SPEC_2021, ColorSpec.SPEC_2021.toSpecVersion())
        assertEquals(SpecVersion.SPEC_2025, ColorSpec.SPEC_2025.toSpecVersion())
    }

    @Test
    fun allVariantsAndSpecsReturnComplete31Roles() {
        val seed = 0xFFF48FB1.toInt()
        for (variant in M3SchemeVariant.entries) {
            for (dark in listOf(false, true)) {
                for (spec in ColorSpec.entries) {
                    val map = M3Scheme.roles(seed, variant, dark, spec)
                    assertNotNull("Null scheme for $variant dark=$dark spec=$spec", map)
                    for (role in expectedRoles) {
                        assertTrue(
                            "Missing role '$role' for $variant dark=$dark spec=$spec",
                            map!!.containsKey(role)
                        )
                    }
                    assertEquals(expectedRoles.size, map!!.size)
                }
            }
        }
    }

    @Test
    fun colorSpec2025_producesDistinctPaletteFrom2021() {
        val seed = 0xFFF48FB1.toInt()
        for (variant in listOf(M3SchemeVariant.TONAL_SPOT, M3SchemeVariant.EXPRESSIVE)) {
            for (dark in listOf(false, true)) {
                val p21 = M3Scheme.roles(seed, variant, dark, ColorSpec.SPEC_2021)!!
                val p25 = M3Scheme.roles(seed, variant, dark, ColorSpec.SPEC_2025)!!
                val diffs = expectedRoles.count { role -> p21[role] != p25[role] }
                assertTrue(
                    "Expected SPEC_2025 to diverge from SPEC_2021 for $variant dark=$dark",
                    diffs > 0
                )
            }
        }
    }

    @Test
    fun surfaceContainerTonesAreMonotonicInLightAndDark() {
        val seed = 0xFF6750A4.toInt()
        for (spec in ColorSpec.entries) {
            for (variant in M3SchemeVariant.entries) {
                val light = M3Scheme.roles(seed, variant, dark = false, spec = spec)!!
                val lightOrder = listOf(
                    "surfaceContainerLowest",
                    "surface",
                    "surfaceContainerLow",
                    "surfaceContainer",
                    "surfaceContainerHigh",
                    "surfaceContainerHighest"
                )
                for (i in 0 until lightOrder.size - 1) {
                    val tHi = tone(light.getValue(lightOrder[i]))
                    val tLo = tone(light.getValue(lightOrder[i + 1]))
                    assertTrue(
                        "Light monotonicity failed ($variant $spec): ${lightOrder[i]}=$tHi < ${lightOrder[i + 1]}=$tLo",
                        tHi >= tLo - 0.5
                    )
                }

                val darkMap = M3Scheme.roles(seed, variant, dark = true, spec = spec)!!
                for (i in 0 until lightOrder.size - 1) {
                    val tLo = tone(darkMap.getValue(lightOrder[i]))
                    val tHi = tone(darkMap.getValue(lightOrder[i + 1]))
                    assertTrue(
                        "Dark monotonicity failed ($variant $spec): ${lightOrder[i]}=$tLo > ${lightOrder[i + 1]}=$tHi",
                        tLo <= tHi + 0.5
                    )
                }
            }
        }
    }

    @Test
    fun criticalTextAndContainerPairsMeetWcagAaContrast() {
        val seeds = intArrayOf(0xFFF48FB1.toInt(), 0xFF6750A4.toInt(), 0xFF4FC3F7.toInt())
        val pairs = listOf(
            "onPrimary" to "primary",
            "onSurface" to "surface",
            "onPrimaryContainer" to "primaryContainer",
            "onSecondaryContainer" to "secondaryContainer",
            "onTertiaryContainer" to "tertiaryContainer",
            "onError" to "error"
        )
        for (seed in seeds) {
            for (spec in ColorSpec.entries) {
                for (dark in listOf(false, true)) {
                    val map = M3Scheme.roles(seed, M3SchemeVariant.TONAL_SPOT, dark, spec)!!
                    for ((fg, bg) in pairs) {
                        val ratio = contrast(map.getValue(fg), map.getValue(bg))
                        assertTrue(
                            "Low contrast for $fg/$bg (seed=0x${Integer.toHexString(seed)}, dark=$dark, spec=$spec): ratio=$ratio",
                            ratio >= 4.5
                        )
                    }
                }
            }
        }
    }

    @Test
    fun highContrastLevelIncreasesPrimaryAndSurfaceContrast() {
        val seed = 0xFF4FC3F7.toInt()
        for (spec in ColorSpec.entries) {
            for (dark in listOf(false, true)) {
                val base = M3Scheme.roles(seed, M3SchemeVariant.EXPRESSIVE, dark, spec, contrastLevel = 0.0)!!
                val high = M3Scheme.roles(seed, M3SchemeVariant.EXPRESSIVE, dark, spec, contrastLevel = 1.0)!!
                val basePrimaryC = contrast(base.getValue("onPrimary"), base.getValue("primary"))
                val highPrimaryC = contrast(high.getValue("onPrimary"), high.getValue("primary"))
                val baseSurfaceC = contrast(base.getValue("onSurface"), base.getValue("surface"))
                val highSurfaceC = contrast(high.getValue("onSurface"), high.getValue("surface"))
                assertTrue(
                    "Expected contrastLevel=1.0 to raise primary or surface contrast (spec=$spec dark=$dark): " +
                        "primary $basePrimaryC->$highPrimaryC, surface $baseSurfaceC->$highSurfaceC",
                    highPrimaryC > basePrimaryC || highSurfaceC > baseSurfaceC
                )
            }
        }
    }
}
