package com.fxxkmoondrop.secret

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewLayoutPrefsTest {

    @Test
    fun normalizeOrder_deduplicatesDropsUnknownAndAppendsMissing() {
        val norm = OverviewLayoutPrefs.normalizeOrder("touch_gesture,bad_id,touch_gesture,voice_prompt")
        assertEquals("touch_gesture", norm[0])
        assertEquals("voice_prompt", norm[1])
        assertEquals(OverviewLayoutPrefs.DEFAULT_ORDER.size, norm.size)
        assertTrue(norm.containsAll(OverviewLayoutPrefs.DEFAULT_ORDER))
        assertEquals(OverviewLayoutPrefs.DEFAULT_ORDER, OverviewLayoutPrefs.normalizeOrder(null))
        assertEquals(OverviewLayoutPrefs.DEFAULT_ORDER, OverviewLayoutPrefs.normalizeOrder(""))
    }

    @Test
    fun parseHidden_andMoveItem_behaveDeterministically() {
        val hidden = OverviewLayoutPrefs.parseHidden("dual_device,unknown,voice_prompt,dual_device")
        assertEquals(setOf("dual_device", "voice_prompt"), hidden)
        assertEquals(emptySet<String>(), OverviewLayoutPrefs.parseHidden(""))

        val moved = OverviewLayoutPrefs.moveItem(OverviewLayoutPrefs.DEFAULT_ORDER, 4, 0)
        assertEquals(OverviewLayoutPrefs.CARD_DUAL_DEVICE, moved[0])
        assertEquals(OverviewLayoutPrefs.CARD_STATUS_PANEL, moved[1])
        assertEquals(OverviewLayoutPrefs.DEFAULT_ORDER, OverviewLayoutPrefs.moveItem(OverviewLayoutPrefs.DEFAULT_ORDER, -1, 2))
        assertEquals(OverviewLayoutPrefs.DEFAULT_ORDER, OverviewLayoutPrefs.moveItem(OverviewLayoutPrefs.DEFAULT_ORDER, 2, 2))

        val sig1 = OverviewLayoutPrefs.layoutSignature(moved, setOf("voice_prompt", "dual_device"))
        val sig2 = OverviewLayoutPrefs.layoutSignature(moved, setOf("dual_device", "voice_prompt"))
        assertEquals(sig1, sig2)
    }
}
