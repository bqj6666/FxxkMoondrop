package com.fxxkmoondrop.secret

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * alpha1.34: 运行环境探测（Root / FastPairHook(LSPosed) 激活状态）。
 * 目的：决定「FastPairHook GMS 桥接」与「应用内置 BLE 自扫（备用模式）」二选一，
 *       并供权限自检弹窗显示真实环境状态。
 * 规则（用户约定）：应用内置自扫仅在【未检测到 Root 且 未检测到 LSPosed 模块】的纯净环境下启用。
 * Root 检测只探测文件存在（不执行 su，零副作用）；模块检测用 ping/pong 广播。
 * 注意：isFastPairHookActive 会阻塞等待 PONG（1.8s），必须在子线程调用；
 *       探测结果用 volatile 缓存（不做类锁互斥，避免长阻塞相互卡死）。
 */
class EnvProbe private constructor() {
    companion object {
        /** 探测广播：应用 -> GMS(FastPairHook) */
        const val ACTION_FASTPAIR_PING = "com.fxxkmoondrop.secret.FASTPAIR_PING"

        /** 探测广播：FastPairHook -> 应用 */
        const val ACTION_FASTPAIR_PONG = "com.fxxkmoondrop.secret.FASTPAIR_PONG"

        /** 探测广播：应用 -> SystemUI */
        const val ACTION_SYSTEMUI_PING = "com.fxxkmoondrop.secret.SYSTEMUI_PING"

        /** 探测广播：SystemUI -> 应用 */
        const val ACTION_SYSTEMUI_PONG = "com.fxxkmoondrop.secret.SYSTEMUI_PONG"

        private const val PKG_GMS = "com.google.android.gms"
        private const val PKG_SYSTEMUI = HookIpc.SYSTEM_UI
        /** PING 等待窗口。GMS 冷启动（刚开机 / 刚重启 GMS 进程）时 PING→PONG 实测迟到约 8.4s，
         *  4s 的窗口会把这种正常情况误判成「模块未激活」，故放宽到 10s。
         *  pingHook 阻塞等待，必须子线程调用。 */
        private const val PING_TIMEOUT_MS = 10000L
        private const val SYSTEMUI_PING_TIMEOUT_MS = 3000L

        /** 负结果缓存有效期。一次超时不代表模块没激活（见上），
         *  过期后允许重新探测，避免把「未激活」钉死到进程结束。 */
        private const val NEGATIVE_TTL_MS = 30_000L

        @Volatile
        private var sRooted: Boolean? = null
        @Volatile
        private var sHookActive: Boolean? = null

        /** sHookActive 的写入时刻（elapsedRealtime），用于负结果 TTL。 */
        @Volatile
        private var sHookActiveAt = 0L

        @Volatile
        private var sSystemUiActive: Boolean? = null
        @Volatile
        private var sSystemUiActiveAt = 0L

        /** 探测在途锁：同一进程内只允许一次 PING 在飞。 */
        private val probeLock = Any()
        private val systemUiProbeLock = Any()
        private val systemUiAsyncInFlight = AtomicBoolean(false)

        /** 负结果是否已过期：过期就允许重新探测。 */
        private fun negativeExpired(): Boolean =
                android.os.SystemClock.elapsedRealtime() - sHookActiveAt >= NEGATIVE_TTL_MS

        private fun systemUiNegativeExpired(): Boolean =
                android.os.SystemClock.elapsedRealtime() - sSystemUiActiveAt >= NEGATIVE_TTL_MS

        /** 是否检测到 Root（结果进程内缓存；无阻塞，可主线程调用） */
        @JvmStatic
        fun isRooted(): Boolean {
            sRooted?.let { return it }
            val r = detectRoot()
            sRooted = r
            return r
        }

        private fun detectRoot(): Boolean {
            // 1) 动态遍历 PATH 目录（不硬编码具体设备路径，仅处理系统惯例位置）
            val dirs = ArrayList<String>()
            try {
                val path = System.getenv("PATH")
                if (path != null) {
                    for (d in path.split(":")) {
                        if (d.isNotBlank()) dirs.add(d.trim())
                    }
                }
            } catch (_: Throwable) { }
            // 2) 惯例位置
            dirs.add("/sbin")
            dirs.add("/su/bin")
            dirs.add("/system/bin")
            dirs.add("/system/xbin")
            dirs.add("/system/sbin")
            dirs.add("/system/bin/magisk")
            dirs.add("/debug_ramdisk")
            // 3.0.4: APatch 系（含 FolkPatch / KernelSU 变体）的入口与工作目录。
            // 注意 /data/adb 实测是 drwx------ root（普通 App 读不进去），列在这里只作
            // 「碰到放宽权限的 ROM 就多一次命中机会」，真正起作用的是 /system/bin/kp 这类世界可读路径。
            dirs.add("/data/adb")
            dirs.add("/data/adb/magisk")
            dirs.add("/data/adb/ap")
            dirs.add("/data/adb/ap/bin")
            dirs.add("/data/adb/fp")
            dirs.add("/data/adb/fp/bin")
            dirs.add("/data/adb/ksu")
            dirs.add("/data/adb/ksu/bin")
            for (d in dirs) {
                try {
                    if (File(d, "su").exists()) return true
                    // 3.0.4: APatch / FolkPatch 默认把 root 入口装成 kp
                    // （反编译 FolkPatch uapi/scdefs.h：SU_PATH="/system/bin/kp"）。
                    // 旧实现只认 su/magisk，导致这类设备被判成「未检测到 Root」。
                    if (File(d, "kp").exists()) return true
                    if (File(d, "magisk").exists()) return true
                    if (File(d, "magisk64").exists()) return true
                } catch (_: Throwable) { }
            }
            return false
        }

        /**
         * FastPairHook（LSPosed 模块）是否激活：向 GMS 发 PING，收到 PONG 即激活。
         * 阻塞等待（PING_TIMEOUT_MS），请在子线程调用。
         *
         * 缓存策略：正结果永久缓存；负结果 30 秒 TTL（见 NEGATIVE_TTL_MS），过期自动重探 ——
         * 一次超时不代表模块没启用（GMS 冷启动时 PONG 可能迟到数秒）。
         * 用户显式「重新检测」走 [retryHookProbe]，无条件清空缓存后重测。
         */
        @JvmStatic
        fun isFastPairHookActive(ctx: Context?): Boolean {
            // 3.2.10: 正结果永久有效；负结果只在 NEGATIVE_TTL_MS 内有效。
            // 此前负结果也是永久缓存，而 GMS 冷启动时一次 PING 超时就会被判「未激活」
            // 并记到进程结束 —— 用户看到的就是永远未激活（issue #10）。
            sHookActive?.let { cached ->
                if (cached || !negativeExpired()) return cached
            }
            // 3.2.10: 在途锁。此前无互斥，主界面 / 引导页 / 权限页会各自发起一次探测，
            // 同一进程内就并发连发多个 PING，而 GMS 侧每个已注册的 receiver 各回一次 PONG
            // （实测一次进入页面 = 2 个 PING / 8 个 PONG）。锁内双检：等锁期间若已有人
            // 填好结果就直接复用，不再重复广播。pingHook 阻塞最多 PING_TIMEOUT_MS，须子线程调用。
            synchronized(probeLock) {
                sHookActive?.let { cached ->
                    if (cached || !negativeExpired()) return cached
                }
                val h = pingHook(ctx)
                sHookActive = h
                sHookActiveAt = android.os.SystemClock.elapsedRealtime()
                return h
            }
        }

        /** 非阻塞读 hook 激活缓存：null = 还没探测过 / 负结果已过期（调用方按旧行为保守处理）。
         *  负结果过期后返回 null 而不是 false，UI 会显示「检测中…」并触发重新探测，
         *  而不是把过期的「未激活」一直挂在界面上。 */
        @JvmStatic
        fun hookActiveCached(): Boolean? {
            val v = sHookActive ?: return null
            if (v) return true
            return if (negativeExpired()) null else false
        }

        /**
         * 用户在界面上显式要求「重新检测」：无条件丢弃缓存，下次调用重新 PING。
         *
         * 3.2.10: 正结果此前不清（激活了就不会变），但模块是可以在 LSPosed 里被停用的 ——
         * 那时 App 仍会一直显示「模块模式」，用户点刷新也查不出来。显式点击的语义就是
         * 「我要看当前真实状态」，故一律清空。仅用于用户动作，勿放进自动刷新路径
         * （那会让每次进页面都白跑一次最长 10s 的探测）。
         */
        @JvmStatic
        fun retryHookProbe() {
            synchronized(probeLock) {
                sHookActive = null
                sHookActiveAt = 0L
            }
            retrySystemUiHookProbe()
        }

        /** SystemUI 作用域是否已激活：向 SystemUI 发 PING，收到 PONG 即激活。阻塞，子线程调用。 */
        @JvmStatic
        fun isSystemUiHookActive(ctx: Context?): Boolean {
            sSystemUiActive?.let { cached ->
                if (cached || !systemUiNegativeExpired()) return cached
            }
            synchronized(systemUiProbeLock) {
                sSystemUiActive?.let { cached ->
                    if (cached || !systemUiNegativeExpired()) return cached
                }
                val h = pingTarget(
                    ctx = ctx,
                    targetPkg = PKG_SYSTEMUI,
                    pingAction = ACTION_SYSTEMUI_PING,
                    pongAction = ACTION_SYSTEMUI_PONG,
                    timeoutMs = SYSTEMUI_PING_TIMEOUT_MS,
                    label = "SystemUI",
                )
                sSystemUiActive = h
                sSystemUiActiveAt = android.os.SystemClock.elapsedRealtime()
                return h
            }
        }

        /** 非阻塞读 SystemUI hook 激活缓存。 */
        @JvmStatic
        fun systemUiHookActiveCached(): Boolean? {
            val v = sSystemUiActive ?: return null
            if (v) return true
            return if (systemUiNegativeExpired()) null else false
        }

        @JvmStatic
        fun retrySystemUiHookProbe() {
            synchronized(systemUiProbeLock) {
                sSystemUiActive = null
                sSystemUiActiveAt = 0L
            }
        }

        @JvmStatic
        fun probeSystemUiHookAsync(ctx: Context?, onDone: ((Boolean) -> Unit)? = null) {
            if (ctx == null) return
            systemUiHookActiveCached()?.let { cached ->
                onDone?.invoke(cached)
                return
            }
            if (!systemUiAsyncInFlight.compareAndSet(false, true)) return
            val appCtx = ctx.applicationContext ?: ctx
            Thread({
                try {
                    val active = isSystemUiHookActive(appCtx)
                    onDone?.invoke(active)
                } finally {
                    systemUiAsyncInFlight.set(false)
                }
            }, "EnvProbe-SystemUI").apply { isDaemon = true }.start()
        }

        private fun pingHook(ctx: Context?): Boolean = pingTarget(
            ctx = ctx,
            targetPkg = PKG_GMS,
            pingAction = ACTION_FASTPAIR_PING,
            pongAction = ACTION_FASTPAIR_PONG,
            timeoutMs = PING_TIMEOUT_MS,
            label = "GMS",
        )

        private fun pingTarget(
            ctx: Context?,
            targetPkg: String,
            pingAction: String,
            pongAction: String,
            timeoutMs: Long,
            label: String,
        ): Boolean {
            if (ctx == null) return false
            val appCtx = ctx.applicationContext ?: ctx
            val t0 = android.os.SystemClock.elapsedRealtime()
            val got = AtomicBoolean(false)
            val latch = java.util.concurrent.CountDownLatch(1)
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent?) {
                    got.set(true)
                    latch.countDown()
                    android.util.Log.d("EnvProbe", "$label PONG received: " + (i?.action ?: "null"))
                }
            }
            var registered = false
            try {
                try {
                    val f = IntentFilter(pongAction)
                    HookIpc.registerInternal(appCtx, r, f)
                    registered = true
                    android.util.Log.d("EnvProbe", "$label PONG receiver registered (internal), sending PING")
                    val ping = Intent(pingAction)
                    ping.setPackage(targetPkg)
                    appCtx.sendBroadcast(ping)
                    android.util.Log.d("EnvProbe", "PING sent -> $label")
                    AppLog.i("EnvProbe", "PING sent -> $label")
                } catch (t: Throwable) {
                    android.util.Log.w("EnvProbe", "$label ping send: " + t.message)
                }
                if (registered) {
                    latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            } catch (t: Throwable) {
                android.util.Log.w("EnvProbe", "$label pingHook: " + t.message)
            } finally {
                if (registered) {
                    try { appCtx.unregisterReceiver(r) } catch (_: Throwable) { }
                }
            }
            val waited = android.os.SystemClock.elapsedRealtime() - t0
            android.util.Log.d("EnvProbe", "$label hook probe result: " + got.get() + " (waited " + waited + "ms)")
            AppLog.i("EnvProbe", "$label hook probe result=" + got.get() + " waited=" + waited + "ms")
            return got.get()
        }

        /** 纯净环境：未检测到 Root 且未检测到 FastPairHook（允许内置自扫）；阻塞，子线程调用 */
        @JvmStatic
        fun isCleanEnv(ctx: Context?): Boolean {
            return !isRooted() && !isFastPairHookActive(ctx)
        }

        /**
         * 「依赖 LSPosed Hook 的功能」是否应视为可用。
         *
         * 官方面板注入、蓝牙详情页面板、弹窗图标这几项由 **GMS 进程里的 Hook** 承担，
         * 与 App 自身有没有 root 无关：没 root 但模块已启用 = 照常可用。
         * 所以只有**确定**未激活（false）才算不可用；尚未探测（null）不得当作不可用 ——
         * 否则一进设置页就把整片功能置灰（3.0.5 的「没 root 就被禁用」即源于此）。
         *
         * 无阻塞，可主线程调用。
         */
        @JvmStatic
        fun hookUsable(): Boolean = hookActiveCached() != false

        /**
         * 当前运行模式**名称**（设置页那一行的标题）：Root 模式 / 模块模式 / 无 Root 模式。
         *
         * 由「有无可用 root 入口」×「FastPairHook 模块是否已激活」两轴决定；
         * 模块尚未探测（null）时如实写「检测中」，探测落定后由设置页就地刷新。
         * 无阻塞：只读 root 与 hook 的缓存结果，可主线程调用。
         */
        @JvmStatic
        fun runModeName(ctx: Context?): String {
            if (ctx == null) return ""
            val hook = hookActiveCached()
            return when {
                hook == null -> Lang.t(ctx, "检测中…", "Detecting…")
                // 既没有 root 入口、模块也没激活 —— 这种环境下功能不可用，
                // 标题直接点明「无 Root 模式」，比笼统的「运行模式」更有信息量。
                !isRooted() && hook == false -> Lang.t(ctx, "无 Root 模式", "No-root mode")
                else -> Lang.t(ctx, "运行模式", "Run mode")
            }
        }

        /** 当前运行模式的**一句说明**（设置页那一行的副标题）。 */
        @JvmStatic
        fun runModeDetail(ctx: Context?): String {
            if (ctx == null) return ""
            // 只保留两种状态说明：模块是否已激活（root 等信息由权限页展示）
            return if (hookActiveCached() == true)
                Lang.t(ctx, "模块已激活", "Module active")
            else
                Lang.t(ctx, "模块未激活", "Module inactive")
        }
    }
}
