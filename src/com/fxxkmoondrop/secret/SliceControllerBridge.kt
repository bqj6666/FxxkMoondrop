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

    fun hasValidSliceView(slicePref: Any?): Boolean {
        if (slicePref == null) return false
        val field = findField(slicePref.javaClass) { f ->
            f.name == "mSliceView" || f.type.simpleName == "SliceView"
        } ?: return true
        return runCatching {
            field.isAccessible = true
            field.get(slicePref) != null
        }.getOrDefault(false)
    }

    fun findBoundSlicePreference(ctrl: Any?, slicePrefCls: Class<*>?): Any? {
        if (ctrl == null) return null
        val namedField = findField(ctrl.javaClass) { it.name == "mSlicePreference" }
        if (namedField != null) {
            val value = runCatching {
                namedField.isAccessible = true
                namedField.get(ctrl)
            }.getOrNull() ?: return null
            if (slicePrefCls != null && !slicePrefCls.isInstance(value)) return null
            return value.takeIf { hasValidSliceView(it) }
        }
        val typedField = findField(ctrl.javaClass) { f ->
            (slicePrefCls != null && slicePrefCls.isAssignableFrom(f.type)) ||
                f.type.simpleName == "SlicePreference"
        } ?: return null
        val value = runCatching {
            typedField.isAccessible = true
            typedField.get(ctrl)
        }.getOrNull() ?: return null
        if (slicePrefCls != null && !slicePrefCls.isInstance(value)) return null
        return value.takeIf { hasValidSliceView(it) }
    }

    private fun findField(cls: Class<*>, predicate: (java.lang.reflect.Field) -> Boolean): java.lang.reflect.Field? {
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            val match = cur.declaredFields.firstOrNull(predicate)
            if (match != null) return match
            cur = cur.superclass
        }
        return null
    }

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
            val slicePrefCls = runCatching {
                Class.forName("com.android.settings.slices.SlicePreference", true, cl)
            }.getOrNull()
            val methods = ctrlCls.declaredMethods.filter {
                it.name == "onChanged" && !it.isBridge && !it.isSynthetic && it.parameterTypes.size == 1
            }
            for (m in methods) {
                m.isAccessible = true
                module.hook(m).intercept { chain ->
                    if (shouldSkipOnChanged(findBoundSlicePreference(chain.thisObject, slicePrefCls))) {
                        return@intercept HookGuard.nullSafe(chain)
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
            val prefCtx = (HookHelper.callMethod(screen, "getContext") as? Context) ?: ctx
            val pref = runCatching {
                val ctor = slicePrefCls.getDeclaredConstructor(
                    Context::class.java,
                    android.util.AttributeSet::class.java,
                )
                ctor.isAccessible = true
                ctor.newInstance(prefCtx, null)
            }.getOrElse {
                val ctor = slicePrefCls.getDeclaredConstructor(Context::class.java)
                ctor.isAccessible = true
                ctor.newInstance(prefCtx)
            }
            HookHelper.callMethod(pref, "setKey", key)
            HookHelper.callMethod(pref, "setPersistent", false)
            HookHelper.callMethod(pref, "setVisible", false)
            pref
        }.getOrNull()

        override fun isSlicePreference(pref: Any): Boolean = slicePrefCls.isInstance(pref)

        override fun hasValidSliceView(pref: Any): Boolean =
            SliceControllerBridge.hasValidSliceView(pref)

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
            val prefCtx = (HookHelper.callMethod(screen, "getContext") as? Context) ?: ctx
            val ctor = ctrlCls.getDeclaredConstructor(Context::class.java, String::class.java)
            ctor.isAccessible = true
            ctor.newInstance(prefCtx, key)
        }.getOrNull()

        override fun setSliceUri(ctrl: Any, uri: String) {
            HookHelper.callMethod(ctrl, "setSliceUri", Uri.parse(uri))
        }

        override fun displayPreference(ctrl: Any) {
            HookHelper.callMethod(ctrl, "displayPreference", screen)
        }

        override fun isControllerBound(ctrl: Any): Boolean =
            findBoundSlicePreference(ctrl, slicePrefCls) != null

        override fun startController(ctrl: Any) {
            HookHelper.callMethod(ctrl, "onStart")
        }

        override fun stopController(ctrl: Any) {
            HookHelper.callMethod(ctrl, "onStop")
        }
    }
}
