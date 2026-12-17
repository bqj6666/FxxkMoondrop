package com.fxxkmoondrop.secret

import com.materialkolor.contrast.Contrast
import com.materialkolor.hct.Hct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Material3ExpressiveComponentsTest {

    @Test
    fun segmentedCornerRadiiMatchMd3ExpressiveRules() {
        assertEquals(28 to 28, M3Ui.segmentedCornerRadiiDp(0, 1))
        assertEquals(28 to 4, M3Ui.segmentedCornerRadiiDp(0, 2))
        assertEquals(4 to 28, M3Ui.segmentedCornerRadiiDp(1, 2))

        val expectedFour = listOf(
            28 to 4,
            4 to 4,
            4 to 4,
            4 to 28
        )
        for (index in 0 until 4) {
            assertEquals(expectedFour[index], M3Ui.segmentedCornerRadiiDp(index, 4))
        }
    }

    @Test
    fun m3UiShapeAndGapTokensMatchMd3ExpressiveSpec() {
        assertEquals(28, M3Ui.RADIUS_CARD)
        assertEquals(28, M3Ui.RADIUS_DIALOG)
        assertEquals(4, M3Ui.RADIUS_SEGMENT_INNER)
        assertEquals(2, M3Ui.SEGMENT_GAP_DP)
    }

    @Test
    fun motionSpringConstantsMatchMd3ExpressiveTokens() {
        assertEquals(1400f, Motion.FAST_SPATIAL_STIFFNESS, 0.001f)
        assertEquals(700f, Motion.DEFAULT_SPATIAL_STIFFNESS, 0.001f)
        assertEquals(300f, Motion.SLOW_SPATIAL_STIFFNESS, 0.001f)
        assertEquals(0.9f, Motion.SPATIAL_DAMPING, 0.001f)

        assertEquals(3800f, Motion.FAST_EFFECTS_STIFFNESS, 0.001f)
        assertEquals(1600f, Motion.DEFAULT_EFFECTS_STIFFNESS, 0.001f)
        assertEquals(800f, Motion.SLOW_EFFECTS_STIFFNESS, 0.001f)
        assertEquals(1.0f, Motion.EFFECTS_DAMPING, 0.001f)
    }

    @Test
    fun iconChipBucketCoversThreeRolesIncludingNegativeKeys() {
        val seen = mutableSetOf<Int>()
        for (key in -10..10) {
            val bucket = M3Ui.iconChipBucket(key)
            assertEquals(Math.floorMod(key, 3), bucket)
            assertTrue(bucket in 0..2)
            seen.add(bucket)
        }
        assertEquals(setOf(0, 1, 2), seen)
    }

    @Test
    fun allIconChipContainerPairsMeetWcagAaContrast() {
        val seeds = intArrayOf(
            0xFF6750A4.toInt(),
            0xFF0061A4.toInt(),
            0xFF2E7D32.toInt(),
            0xFFBA1A1A.toInt()
        )
        val pairs = listOf(
            "primaryContainer" to "onPrimaryContainer",
            "secondaryContainer" to "onSecondaryContainer",
            "tertiaryContainer" to "onTertiaryContainer"
        )
        for (seed in seeds) {
            for (variant in M3SchemeVariant.values()) {
                for (dark in booleanArrayOf(false, true)) {
                    val roles = M3Scheme.roles(seed, variant, dark, ColorSpec.SPEC_2025)
                        ?: error("Null roles for $variant (dark=$dark)")
                    for ((bgKey, fgKey) in pairs) {
                        val bg = roles[bgKey] ?: error("Missing role $bgKey")
                        val fg = roles[fgKey] ?: error("Missing role $fgKey")
                        val ratio = Contrast.ratioOfTones(
                            Hct.fromInt(fg).tone,
                            Hct.fromInt(bg).tone
                        )
                        assertTrue(
                            "Expected >= 4.5 contrast for $fgKey/$bgKey in $variant (dark=$dark), got $ratio",
                            ratio >= 4.5
                        )
                    }
                }
            }
        }
    }
}
