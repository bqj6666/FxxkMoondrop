package com.fxxkmoondrop.secret

import org.junit.Assert.*
import org.junit.Test

class SliceControllerBridgeTest {

    private class FakeHostPort(
        var existingPref: Any? = null,
        var createdPref: Any? = "slice_pref",
        var validSlicePref: Boolean = true,
        var validSliceView: Boolean = true,
        var inInvisible: Boolean = false,
        var hasParentInitial: Boolean = false,
        var boundAfterDisplay: Boolean = true,
    ) : SliceControllerBridge.HostPort {
        var removedFromInvisible = false
        var addedToScreen = false
        var started = false
        var stopped = false
        var uriSet: String? = null
        val ctrl = Any()

        override fun findPreference(key: String) = existingPref
        override fun createSlicePreference(key: String) = createdPref
        override fun isSlicePreference(pref: Any) = validSlicePref
        override fun hasValidSliceView(pref: Any) = validSliceView
        override fun isInInvisibleCategory(pref: Any) = inInvisible
        override fun removeFromInvisibleCategory(pref: Any) {
            removedFromInvisible = true
            inInvisible = false
        }
        override fun hasParent(pref: Any) = hasParentInitial
        override fun addToScreen(pref: Any) {
            addedToScreen = true
        }
        override fun createController(key: String) = ctrl
        override fun setSliceUri(ctrl: Any, uri: String) {
            uriSet = uri
        }
        override fun displayPreference(ctrl: Any) {}
        override fun isControllerBound(ctrl: Any) = boundAfterDisplay
        override fun startController(ctrl: Any) {
            started = true
        }
        override fun stopController(ctrl: Any) {
            stopped = true
        }
    }

    @Test
    fun `dynamically creates SlicePreference and starts controller when valid`() {
        val core = SliceControllerBridge.Core()
        val port = FakeHostPort()
        val outcome = core.attach(port, "bt_extra_control", "content://test/slice")
        assertEquals(SliceControllerBridge.BindOutcome.BOUND, outcome)
        assertTrue(port.addedToScreen)
        assertTrue(port.started)
        assertFalse(port.stopped)
        assertEquals("content://test/slice", port.uriSet)

        core.stop(port)
        assertTrue(port.stopped)
        assertNull(core.activeController)
    }

    @Test
    fun `migrates existing SlicePreference from invisible category`() {
        val core = SliceControllerBridge.Core()
        val port = FakeHostPort(existingPref = "existing_slice_pref", inInvisible = true)
        val outcome = core.attach(port, "bt_extra_control", "content://test/slice")
        assertEquals(SliceControllerBridge.BindOutcome.BOUND, outcome)
        assertTrue(port.removedFromInvisible)
        assertTrue(port.addedToScreen)
        assertTrue(port.started)
    }

    @Test
    fun `rejects wrong preference type and null SliceView without starting`() {
        val core = SliceControllerBridge.Core()
        val wrongTypePort = FakeHostPort(existingPref = "wrong_pref", validSlicePref = false)
        assertEquals(SliceControllerBridge.BindOutcome.SKIPPED_NOT_PREFERENCE, core.attach(wrongTypePort, "bt_extra_control", "content://test"))
        assertFalse(wrongTypePort.started)

        val nullViewPort = FakeHostPort(existingPref = "slice_pref", validSliceView = false)
        assertEquals(SliceControllerBridge.BindOutcome.SKIPPED_NULL_SLICE_VIEW, core.attach(nullViewPort, "bt_extra_control", "content://test"))
        assertFalse(nullViewPort.started)
    }

    @Test
    fun `skips onStart and calls onStop when unbound after displayPreference`() {
        val core = SliceControllerBridge.Core()
        val port = FakeHostPort(boundAfterDisplay = false)
        val outcome = core.attach(port, "bt_extra_control", "content://test/slice")
        assertEquals(SliceControllerBridge.BindOutcome.SKIPPED_NULL_SLICE_VIEW, outcome)
        assertFalse(port.started)
        assertTrue(port.stopped)
        assertNull(core.activeController)
    }

    @Test
    fun `shouldSkipOnChanged guards null mSlicePreference`() {
        assertTrue(SliceControllerBridge.shouldSkipOnChanged(null))
        assertFalse(SliceControllerBridge.shouldSkipOnChanged(Any()))
    }

    private class SliceView
    private open class BasePref(private val mSliceView: Any? = SliceView())
    private class SlicePreference(view: Any? = SliceView()) : BasePref(view)
    private class TypedOnlyPref(private val obfView: SliceView?)

    private class NamedController(private val mSlicePreference: Any?)
    private open class BaseTypedController(private val obfPref: SlicePreference?)
    private class SubTypedController(pref: SlicePreference?) : BaseTypedController(pref)

    @Test
    fun `reflection helpers locate SliceView and SlicePreference across superclasses and obfuscated names`() {
        assertFalse(SliceControllerBridge.hasValidSliceView(null))
        assertTrue(SliceControllerBridge.hasValidSliceView(SlicePreference(SliceView())))
        assertFalse(SliceControllerBridge.hasValidSliceView(SlicePreference(null)))
        assertTrue(SliceControllerBridge.hasValidSliceView(TypedOnlyPref(SliceView())))
        assertFalse(SliceControllerBridge.hasValidSliceView(TypedOnlyPref(null)))
        assertTrue(SliceControllerBridge.hasValidSliceView(Any()))

        val validPref = SlicePreference(SliceView())
        val nullViewPref = SlicePreference(null)
        assertSame(validPref, SliceControllerBridge.findBoundSlicePreference(NamedController(validPref), SlicePreference::class.java))
        assertNull(SliceControllerBridge.findBoundSlicePreference(NamedController(nullViewPref), SlicePreference::class.java))
        assertNull(SliceControllerBridge.findBoundSlicePreference(NamedController("wrong_type"), SlicePreference::class.java))
        assertSame(validPref, SliceControllerBridge.findBoundSlicePreference(SubTypedController(validPref), SlicePreference::class.java))
        assertNull(SliceControllerBridge.findBoundSlicePreference(SubTypedController(nullViewPref), SlicePreference::class.java))
        assertNull(SliceControllerBridge.findBoundSlicePreference(SubTypedController(null), SlicePreference::class.java))
    }
}
