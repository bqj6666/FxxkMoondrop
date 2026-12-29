package com.fxxkmoondrop.secret

import android.content.Context
import android.net.Uri
import android.util.Log
import io.github.libxposed.api.XposedModule

/**
 * Android 12-15 QPR0 protected SlicePreferenceController bridge.
 * Pure Kotlin state machine + reflection wrappers so Settings never crashes with
 * SlicePreferenceController.onChanged NPE when SlicePreference is missing or unbound.
 */
object SliceControllerBridge {
    private const val TAG = "FxxkMoondrop/SliceBridge"

    enum class BindOutcome {
        BOUND,
        SKIPPED_NOT_PREFERENCE,
        SKIPPED_NULL_SLICE_VIEW,
        FAILED,
    }

    interface HostPort {
        fun findPreference(key: String): Any?
        fun createSlicePreference(key: String): Any?
        fun isSlicePreference(pref: Any): Boolean
        fun hasValidSliceView(pref: Any): Boolean
        fun isInInvisibleCategory(pref: Any): Boolean
        fun removeFromInvisibleCategory(pref: Any)
        fun hasParent(pref: Any): Boolean
        fun addToScreen(pref: Any)
        fun createController(key: String): Any?
        fun setSliceUri(ctrl: Any, uri: String)
        fun displayPreference(ctrl: Any)
        fun isControllerBound(ctrl: Any): Boolean
        fun startController(ctrl: Any)
        fun stopController(ctrl: Any)
    }

    class Core {
        var activeController: Any? = null
            private set

        fun attach(port: HostPort, key: String, uriString: String): BindOutcome {
            stop(port)
            val pref = port.findPreference(key) ?: port.createSlicePreference(key)
                ?: return BindOutcome.FAILED
            if (!port.isSlicePreference(pref)) {
                return BindOutcome.SKIPPED_NOT_PREFERENCE
            }
            if (!port.hasValidSliceView(pref)) {
                return BindOutcome.SKIPPED_NULL_SLICE_VIEW
            }
            if (port.isInInvisibleCategory(pref)) {
                port.removeFromInvisibleCategory(pref)
                port.addToScreen(pref)
            } else if (!port.hasParent(pref)) {
                port.addToScreen(pref)
            }
            val ctrl = port.createController(key) ?: return BindOutcome.FAILED
            port.setSliceUri(ctrl, uriString)
            port.displayPreference(ctrl)
            if (!port.isControllerBound(ctrl)) {
                port.stopController(ctrl)
                return BindOutcome.SKIPPED_NULL_SLICE_VIEW
            }
            port.startController(ctrl)
            activeController = ctrl
            return BindOutcome.BOUND
        }

        fun stop(port: HostPort) {
            val ctrl = activeController ?: return
            activeController = null
            runCatching { port.stopController(ctrl) }
        }
    }

    fun shouldSkipOnChanged(slicePreference: Any?): Boolean = slicePreference == null

    private val core = Core()
    @Volatile
    private var lastPort: HostPort? = null
    @Volatile
    private var onChangedHooked = false

    fun installOnChangedGuard(module: XposedModule, cl: ClassLoader) {
        if (onChangedHooked) return
        try {
            val ctrlCls = DexKitLocator.resolveWithFallbackAndRelease(
                cl,
                DexKitLocator.BT_SLICE_CTRL,
                "com.android.settings.slices.SlicePreferenceController",
            )
            val methods = ctrlCls.declaredMethods.filter { it.name == "onChanged" }
            for (m in methods) {
                module.hook(m).intercept { chain ->
                    val boundPref = runCatching {
                        HookHelper.getObjectField(chain.thisObject, "mSlicePreference")
                    }.getOrNull()
                    if (shouldSkipOnChanged(boundPref)) {
                        return@intercept HookGuard.safe(chain, null)
                    }
                    chain.proceed()
                }
            }
            onChangedHooked = true
            Log.d(TAG, "SlicePreferenceController.onChanged guarded (${methods.size} methods)")
        } catch (t: Throwable) {
            Log.d(TAG, "installOnChangedGuard skipped: $t")
        }
    }

    fun attach(
        cl: ClassLoader,
        ctx: Context,
        screen: Any,
        invisibleCat: Any?,
        key: String,
        uri: Uri,
    ): BindOutcome {
        val port = AndroidHostPort(cl, ctx, screen, invisibleCat)
        lastPort = port
        return try {
            core.attach(port, key, uri.toString())
        } catch (t: Throwable) {
            Log.w(TAG, "attach failed", t)
            BindOutcome.FAILED
        }
    }

    fun stop() {
        val port = lastPort ?: return
        core.stop(port)
        lastPort = null
    }

    fun resetForHotReload() {
        stop()
        onChangedHooked = false
    }

    private class AndroidHostPort(
        private val cl: ClassLoader,
        private val ctx: Context,
        private val screen: Any,
        private val invisibleCat: Any?,
    ) : HostPort {
        private val slicePrefCls by lazy {
            Class.forName("com.android.settings.slices.SlicePreference", true, cl)
        }
        private val ctrlCls by lazy {
            DexKitLocator.resolveWithFallbackAndRelease(
                cl,
                DexKitLocator.BT_SLICE_CTRL,
                "com.android.settings.slices.SlicePreferenceController",
            )
        }

        override fun findPreference(key: String): Any? =
            runCatching { HookHelper.callMethod(screen, "findPreference", key) }.getOrNull()

        override fun createSlicePreference(key: String): Any? = runCatching {
            val pref = slicePrefCls.getConstructor(Context::class.java).newInstance(ctx)
            HookHelper.callMethod(pref, "setKey", key)
            pref
        }.getOrNull()

        override fun isSlicePreference(pref: Any): Boolean = slicePrefCls.isInstance(pref)

        override fun hasValidSliceView(pref: Any): Boolean {
            return runCatching {
                val sv = HookHelper.getObjectField(pref, "mSliceView")
                if (sv != null) return@runCatching true
                // Dynamically constructed SlicePreference initializes mSliceView on onBindViewHolder
                // or in constructor on newer Settings; check constructor field first.
                false
            }.getOrDefault(false)
        }

        override fun isInInvisibleCategory(pref: Any): Boolean {
            val cat = invisibleCat ?: return false
            return runCatching {
                HookHelper.callMethod(pref, "getParent") === cat
            }.getOrDefault(false)
        }

        override fun removeFromInvisibleCategory(pref: Any) {
            val cat = invisibleCat ?: return
            runCatching { HookHelper.callMethod(cat, "removePreference", pref) }
        }

        override fun hasParent(pref: Any): Boolean = runCatching {
            HookHelper.callMethod(pref, "getParent") != null
        }.getOrDefault(false)

        override fun addToScreen(pref: Any) {
            runCatching { HookHelper.callMethod(screen, "addPreference", pref) }
        }

        override fun createController(key: String): Any? = runCatching {
            ctrlCls.getConstructor(Context::class.java, String::class.java).newInstance(ctx, key)
        }.getOrNull()

        override fun setSliceUri(ctrl: Any, uri: String) {
            HookHelper.callMethod(ctrl, "setSliceUri", Uri.parse(uri))
        }

        override fun displayPreference(ctrl: Any) {
            HookHelper.callMethod(ctrl, "displayPreference", screen)
        }

        override fun isControllerBound(ctrl: Any): Boolean = runCatching {
            val pref = HookHelper.getObjectField(ctrl, "mSlicePreference") ?: return@runCatching false
            isSlicePreference(pref) && hasValidSliceView(pref)
        }.getOrDefault(false)

        override fun startController(ctrl: Any) {
            HookHelper.callMethod(ctrl, "onStart")
        }

        override fun stopController(ctrl: Any) {
            HookHelper.callMethod(ctrl, "onStop")
        }
    }
}
