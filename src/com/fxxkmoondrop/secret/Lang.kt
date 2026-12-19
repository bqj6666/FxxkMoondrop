package com.fxxkmoondrop.secret

import android.content.Context
import java.util.Locale

/**
 * alpha2.38.10: 显示层简中 / 繁中 / 英文切换。
 *
 * 语言偏好存在 "cfg" SharedPreferences 的 "lang" 键：
 * 0=跟随系统(auto) 1=简体中文 2=English 3=繁體中文（保持历史 0/1/2 兼容）。
 * 显示文字统一走 [t]/[tf] 取当前语言；弹窗(注入 GMS 进程)通过 PrefsProvider 跨进程读 lang。
 *
 * 仅翻"显示文字"，不改任何蓝牙/ANC/图标/逻辑；GMS 原生按钮(确定/关闭)不动。
 */
object Lang {

    const val MODE_AUTO = 0
    const val MODE_ZH_CN = 1
    const val MODE_EN = 2
    const val MODE_ZH_TW = 3

    enum class Kind {
        ZH_CN,
        ZH_TW,
        EN
    }

    private val TRAD_COUNTRIES = setOf("TW", "HK", "MO")

    @JvmStatic
    fun clampMode(mode: Int): Int = if (mode in MODE_AUTO..MODE_ZH_TW) mode else MODE_AUTO

    @JvmStatic
    fun dropdownIndexForMode(mode: Int): Int = when (clampMode(mode)) {
        MODE_ZH_CN -> 1
        MODE_ZH_TW -> 2
        MODE_EN -> 3
        else -> 0
    }

    @JvmStatic
    fun modeForDropdownIndex(index: Int): Int = when (index) {
        1 -> MODE_ZH_CN
        2 -> MODE_ZH_TW
        3 -> MODE_EN
        else -> MODE_AUTO
    }

    @JvmStatic
    @JvmOverloads
    fun resolveSystemKind(locale: Locale = Locale.getDefault()): Kind {
        if (!locale.language.equals("zh", ignoreCase = true)) return Kind.EN
        val script = try { locale.script } catch (_: Throwable) { "" }
        if (script.equals("Hant", ignoreCase = true)) return Kind.ZH_TW
        if (script.equals("Hans", ignoreCase = true)) return Kind.ZH_CN
        val country = locale.country.uppercase(Locale.US)
        return if (country in TRAD_COUNTRIES) Kind.ZH_TW else Kind.ZH_CN
    }

    @JvmStatic
    @JvmOverloads
    fun resolveKind(mode: Int, locale: Locale = Locale.getDefault()): Kind = when (clampMode(mode)) {
        MODE_ZH_CN -> Kind.ZH_CN
        MODE_ZH_TW -> Kind.ZH_TW
        MODE_EN -> Kind.EN
        else -> resolveSystemKind(locale)
    }

    @JvmStatic
    fun resolveKind(ctx: Context): Kind = resolveKind(mode(ctx))

    /** 进程内缓存，首次/切语言后刷新。 */
    @Volatile
    private var currentKind: Kind = resolveSystemKind()

    @Volatile
    private var remoteMode: Int = MODE_AUTO

    @Volatile
    private var remoteCheckedAt: Long = 0L

    private fun sp(ctx: Context): android.content.SharedPreferences =
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /** 读原始语言偏好：0=auto 1=zh-CN 2=en 3=zh-TW */
    @JvmStatic
    fun mode(ctx: Context): Int {
        if (ctx.packageName != HookIpc.APP) {
            val now = try { android.os.SystemClock.elapsedRealtime() } catch (_: Throwable) { 0L }
            val checkedAt = remoteCheckedAt
            if (checkedAt > 0L && now >= checkedAt && now - checkedAt < 2000L) {
                return remoteMode
            }
            val queried = try {
                val cur = ctx.contentResolver.query(
                    android.net.Uri.parse("content://com.fxxkmoondrop.secret.prefs/lang"),
                    null, null, null, null)
                var m = -1
                if (cur != null) {
                    try {
                        if (cur.moveToFirst()) m = cur.getInt(cur.getColumnIndexOrThrow("_value"))
                    } finally {
                        cur.close()
                    }
                }
                if (m in MODE_AUTO..MODE_ZH_TW) m else null
            } catch (_: Throwable) {
                null
            }
            if (queried != null) {
                remoteMode = queried
                if (now > 0L) remoteCheckedAt = now
                return queried
            }
        }
        return clampMode(sp(ctx).getInt("lang", MODE_AUTO))
    }

    /** 解析当前是否中文（简体或繁体） */
    @JvmStatic
    fun isZh(ctx: Context): Boolean = resolveKind(ctx) != Kind.EN

    /** 解析当前是否为繁体中文 */
    @JvmStatic
    fun isTraditional(ctx: Context): Boolean = resolveKind(ctx) == Kind.ZH_TW

    /** 刷新进程内缓存（界面构造/弹窗注入前调用） */
    @JvmStatic
    fun refresh(ctx: Context) {
        currentKind = resolveKind(ctx)
    }

    /** 将已有简体中文文案按当前语言输出（简中保持原样，繁中自动转换）。 */
    @JvmStatic
    fun zhText(ctx: Context, zhCn: String): String =
        if (resolveKind(ctx) == Kind.ZH_TW) ZhConv.toTraditional(zhCn) else zhCn

    /** 无格式化翻译：zh=简体中文原文，en=英文原文；繁体模式下自动转繁。需在调用前已 refresh(ctx)。 */
    @JvmStatic
    fun t(zh: String, en: String): String = when (currentKind) {
        Kind.ZH_CN -> zh
        Kind.ZH_TW -> ZhConv.toTraditional(zh)
        Kind.EN -> en
    }

    /** 三语显式翻译：zhCn=简体，zhTw=繁体，en=英文。需在调用前已 refresh(ctx)。 */
    @JvmStatic
    fun t(zhCn: String, zhTw: String, en: String): String = when (currentKind) {
        Kind.ZH_CN -> zhCn
        Kind.ZH_TW -> zhTw
        Kind.EN -> en
    }

    /** 带 context 的翻译（内部先 refresh）：适合弹窗/无固定 Activity 的注入点。 */
    @JvmStatic
    fun t(ctx: Context, zh: String, en: String): String {
        refresh(ctx)
        return t(zh, en)
    }

    /** 带 context 的三语显式翻译（内部先 refresh）。 */
    @JvmStatic
    fun t(ctx: Context, zhCn: String, zhTw: String, en: String): String {
        refresh(ctx)
        return t(zhCn, zhTw, en)
    }

    /** 数值拼接翻译：用于 "左耳 92%  ·  右耳 88%" 这种含数字的文案。 */
    @JvmStatic
    fun tf(zhFmt: String, enFmt: String, vararg args: Any): String {
        val fmt = t(zhFmt, enFmt)
        return String.format(Locale.US, fmt, *args)
    }
}
