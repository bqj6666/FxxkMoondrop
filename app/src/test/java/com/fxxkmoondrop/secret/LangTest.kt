package com.fxxkmoondrop.secret

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LangTest {

    @Test
    fun `resolveSystemKind distinguishes simplified traditional and non-zh locales`() {
        assertEquals(Lang.Kind.ZH_CN, Lang.resolveSystemKind(Locale.SIMPLIFIED_CHINESE))
        assertEquals(Lang.Kind.ZH_TW, Lang.resolveSystemKind(Locale.TRADITIONAL_CHINESE))
        assertEquals(Lang.Kind.ZH_TW, Lang.resolveSystemKind(Locale("zh", "HK")))
        assertEquals(Lang.Kind.ZH_TW, Lang.resolveSystemKind(Locale("zh", "MO")))
        assertEquals(Lang.Kind.ZH_TW, Lang.resolveSystemKind(Locale.forLanguageTag("zh-Hant")))
        assertEquals(Lang.Kind.ZH_TW, Lang.resolveSystemKind(Locale.forLanguageTag("zh-Hant-US")))
        assertEquals(Lang.Kind.ZH_CN, Lang.resolveSystemKind(Locale.forLanguageTag("zh-Hans-TW")))
        assertEquals(Lang.Kind.ZH_CN, Lang.resolveSystemKind(Locale("zh", "SG")))
        assertEquals(Lang.Kind.EN, Lang.resolveSystemKind(Locale.US))
        assertEquals(Lang.Kind.EN, Lang.resolveSystemKind(Locale.JAPAN))
    }

    @Test
    fun `dropdown indices round-trip all language modes and guard invalid values`() {
        assertEquals(Lang.MODE_AUTO, Lang.clampMode(-1))
        assertEquals(Lang.MODE_AUTO, Lang.clampMode(99))
        for (mode in listOf(Lang.MODE_AUTO, Lang.MODE_ZH_CN, Lang.MODE_ZH_TW, Lang.MODE_EN)) {
            val idx = Lang.dropdownIndexForMode(mode)
            assertEquals(mode, Lang.modeForDropdownIndex(idx))
        }
        assertEquals(0, Lang.dropdownIndexForMode(Lang.MODE_AUTO))
        assertEquals(1, Lang.dropdownIndexForMode(Lang.MODE_ZH_CN))
        assertEquals(2, Lang.dropdownIndexForMode(Lang.MODE_ZH_TW))
        assertEquals(3, Lang.dropdownIndexForMode(Lang.MODE_EN))
        assertEquals(Lang.MODE_AUTO, Lang.modeForDropdownIndex(99))
    }

    @Test
    fun `Lang refresh updates floating nav labels and themeSignature immediately across modes`() {
        val ctx = LangTestContext()

        ctx.setLangMode(Lang.MODE_ZH_CN)
        Lang.refresh(ctx)
        assertTrue(Lang.isZh(ctx))
        assertFalse(Lang.isTraditional(ctx))
        assertEquals("概览", Lang.t("概览", "Overview"))
        assertEquals("设置", Lang.t("设置", "Settings"))
        assertEquals("关于", Lang.t("关于", "About"))
        val sigCn = ThemeUtil.themeSignature(ctx)

        ctx.setLangMode(Lang.MODE_ZH_TW)
        Lang.refresh(ctx)
        assertTrue(Lang.isZh(ctx))
        assertTrue(Lang.isTraditional(ctx))
        assertEquals("概覽", Lang.t("概览", "Overview"))
        assertEquals("設定", Lang.t("设置", "Settings"))
        assertEquals("關於", Lang.t("关于", "About"))
        assertEquals("發現 2 項必要權限缺失", Lang.tf("发现 %d 项必要权限缺失", "%d required item(s) missing", 2))
        val sigTw = ThemeUtil.themeSignature(ctx)
        assertNotEquals(sigCn, sigTw)

        ctx.setLangMode(Lang.MODE_EN)
        Lang.refresh(ctx)
        assertFalse(Lang.isZh(ctx))
        assertFalse(Lang.isTraditional(ctx))
        assertEquals("Overview", Lang.t("概览", "Overview"))
        assertEquals("Settings", Lang.t("设置", "Settings"))
        assertEquals("About", Lang.t("关于", "About"))
        val sigEn = ThemeUtil.themeSignature(ctx)
        assertNotEquals(sigTw, sigEn)

        // Restore auto so global state stays neutral for other tests
        ctx.setLangMode(Lang.MODE_AUTO)
        Lang.refresh(ctx)
    }

    @Test
    fun `ZhConv converts UI phrases accurately and leaves ASCII and context-sensitive chars intact`() {
        assertEquals("", ZhConv.toTraditional(""))
        assertEquals("MoonEar 123", ZhConv.toTraditional("MoonEar 123"))
        assertEquals("設定", ZhConv.toTraditional("设置"))
        assertEquals("預設", ZhConv.toTraditional("默认"))
        assertEquals("自訂圖片", ZhConv.toTraditional("自定义图片"))
        assertEquals("跟隨系統桌布", ZhConv.toTraditional("跟随系统壁纸"))
        assertEquals("應用程式背景", ZhConv.toTraditional("应用背景"))
        assertEquals("套用", ZhConv.toTraditional("应用"))
        assertEquals("恢復預設", ZhConv.toTraditional("恢复默认"))
        assertEquals("懸浮導覽列", ZhConv.toTraditional("悬浮导航栏"))
        assertEquals("降噪控制", ZhConv.toTraditional("降噪控制"))
        assertEquals("重新整理狀態", ZhConv.toTraditional("刷新状态"))
        assertEquals("匯出日誌", ZhConv.toTraditional("导出日志"))
        assertEquals("等化器", ZhConv.toTraditional("均衡器"))
        assertEquals("空間音訊", ZhConv.toTraditional("空间音频"))
        assertEquals("GAIA 狀態", ZhConv.toTraditional("GAIA 状态"))
        assertEquals("5 段參數均衡", ZhConv.toTraditional("5 段参数均衡"))
        assertEquals("這台裝置", ZhConv.toTraditional("这台设备"))
        assertEquals("複製", ZhConv.toTraditional("复制"))
        assertEquals("背景監聽", ZhConv.toTraditional("后台监听"))

        assertEquals(ZhConv.SIMP.length, ZhConv.TRAD.length)
        val convertedAll = ZhConv.toTraditional(ZhConv.SIMP)
        val simpSet = ZhConv.SIMP.toSet()
        val preserved = setOf('制', '台', '只')
        val remaining = convertedAll.filter { c ->
            if (c in preserved) return@filter false
            val idx = ZhConv.SIMP.indexOf(c)
            idx >= 0 && ZhConv.TRAD[idx] != c && c in simpSet
        }
        assertTrue("Unconverted simplified chars remained: $remaining", remaining.isEmpty())
    }

    private class LangTestContext : ContextWrapper(null) {
        private val ints = mutableMapOf<String, Int>()
        private val flags = mutableMapOf<String, Boolean>()
        private val strings = mutableMapOf<String, String?>()

        private val editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { self, method, args ->
            when (method.name) {
                "putInt" -> { ints[args[0] as String] = args[1] as Int; self }
                "putBoolean" -> { flags[args[0] as String] = args[1] as Boolean; self }
                "putString" -> { strings[args[0] as String] = args[1] as? String; self }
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
                "getInt" -> ints[args[0] as String] ?: (args[1] as Int)
                "getBoolean" -> flags[args[0] as String] ?: (args[1] as Boolean)
                "getString" -> strings[args[0] as String] ?: (args[1] as? String)
                "edit" -> editor
                else -> null
            }
        } as SharedPreferences

        fun setLangMode(mode: Int) {
            ints["lang"] = mode
        }

        override fun getPackageName(): String = HookIpc.APP
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        override fun getSystemService(name: String): Any? = null
    }
}
