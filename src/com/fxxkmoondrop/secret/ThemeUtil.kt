package com.fxxkmoondrop.secret

import android.content.Context
import android.content.res.Configuration
import android.os.Build

/**
 * alpha2.0: 官方 LSPosed 主题架构（VectorTheme 对位）——
 * 跟随系统/浅色/深色 主题模式 + 动态取色开关 + AMOLED 纯黑 + 种子颜色。
 * SP("cfg") 键：theme_mode(0系统/1浅/2深)、dynamic_color(bool,默认开)、amoled(bool)、seed(int)。
 *
 * alpha2.52: 色板按 Material 3 语义角色重排，修复「卡片被绑到强调色」的老问题：
 *  - card 改取中性 surfaceContainer。原先用 system_accent1_800，设备实测动态取色下
 *    卡片 = #49261E（棕）且占屏 67%，整页发棕 —— 这是"AMOLED 看起来奇怪"的真正来源。
 *  - AMOLED 改为真·纯黑：surface 与 card 同为 #000000，层级改由 1dp 描边(cardStroke)表达，
 *    不再是「黑底 + #0F0F0F 灰块」的混搭。
 *  - AMOLED 下强调容器(container)一并压暗，避免纯黑底上残留高饱和色块。
 *  - AMOLED 仅在深色主题生效，由 [amoledOn] 统一判定；浅色下不再是一个点了没反应的开关。
 */
class ThemeUtil {
    companion object {
        private const val SP = "cfg"

        /** 主题模式：0=跟随系统 1=浅色 2=深色 */
        @JvmStatic
        fun themeMode(c: Context): Int =
                c.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt("theme_mode", 0)

        /** 动态取色（跟随壁纸），默认开 */
        @JvmStatic
        fun dynColor(c: Context): Boolean =
                c.getSharedPreferences(SP, Context.MODE_PRIVATE).getBoolean("dynamic_color", true)

        /** AMOLED 纯黑开关（仅深色主题下生效） */
        @JvmStatic
        fun amoled(c: Context): Boolean =
                c.getSharedPreferences(SP, Context.MODE_PRIVATE).getBoolean("amoled", false)

        /** AMOLED 是否真的生效：开着 且 当前为深色 且 未启用自定义背景。UI 与色板统一用这个判定 */
        @JvmStatic
        fun amoledOn(c: Context): Boolean =
                AppBackground.resolveAmoledActive(amoled(c), isDark(c), AppBackground.isActive(c))

        /** 系统无障碍对比度偏好（API 34+ UiModeManager.contrast，范围 [-1.0, 1.0]）。 */
        @JvmStatic
        fun contrastLevel(c: Context): Double {
            if (Build.VERSION.SDK_INT >= 34) {
                try {
                    val um = c.getSystemService(android.app.UiModeManager::class.java)
                    if (um != null) return um.contrast.toDouble().coerceIn(-1.0, 1.0)
                } catch (_: Throwable) { }
            }
            return 0.0
        }

        const val MIN_UI_SCALE = 0.8f
        const val DEFAULT_UI_SCALE = 1.0f
        const val MAX_UI_SCALE = 1.2f

        /** 界面缩放钳制：异常值（NaN/Infinity）回退 1.0，其余限制在 [0.8, 1.2]。 */
        @JvmStatic
        fun clampUiScale(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_UI_SCALE
            return value.coerceIn(MIN_UI_SCALE, MAX_UI_SCALE)
        }

        /** 用于 Activity onResume 检测任意主题项变更（模式/动态色/AMOLED/种子/规范/风格/对比度/模糊/背景）。 */
        @JvmStatic
        fun themeSignature(c: Context): String =
                "${themeMode(c)}|${dynColor(c)}|${amoled(c)}|${seed(c)}|${ColorSpec.current(c).key}|${M3SchemeVariant.current(c).key}|${contrastLevel(c)}|${M3Blur.isEnabled(c)}|${M3Blur.transparencyPercent(c)}|${M3Blur.blurRadiusDp(c)}|${AppBackground.mode(c)}|${AppBackground.revision(c)}|${AppBackground.bgBlurRadiusDp(c)}|${AppBackground.bgTransparencyPercent(c)}|${AppBackground.usesLiveWallpaperWindow(c)}|${Lang.mode(c)}"

        /** 种子颜色索引（动态色关闭时生效），默认 0=官方 LSPosed 粉 #f48fb1 */
        @JvmStatic
        fun seed(c: Context): Int =
                Math.max(0, Math.min(SEEDS.size - 1,
                        c.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt("seed", 0)))

        /** 官方种子色表（首项 = LSPosed Manager colors.xml 里的 #f48fb1） */
        @JvmField
        val SEEDS = intArrayOf(
                0xFFF48FB1.toInt(), 0xFF6750A4.toInt(), 0xFF4FC3F7.toInt(),
                0xFF81C784.toInt(), 0xFFFFB74D.toInt())
        @JvmField
        val SEED_NAMES = arrayOf("粉色", "紫色", "蓝色", "绿色", "橙色")

        @JvmStatic
        fun seedColor(c: Context): Int = SEEDS[seed(c)]

        /** 深色判定：主题模式优先，跟随系统时读系统 uiMode */
        @JvmStatic
        fun isDark(c: Context): Boolean {
            return when (themeMode(c)) {
                1 -> false
                2 -> true
                else -> (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                        Configuration.UI_MODE_NIGHT_YES
            }
        }

        /**
         * 宿主进程注入时 `c.getColor(R.color.*)` 可能因宿主 Resources 不含模块 ID 抛异常；
         * 统一经此安全读取并保留明确回退值。
         */
        private fun safeColor(c: Context, resId: Int, fallback: Int): Int = try {
            c.getColor(resId)
        } catch (_: Throwable) {
            fallback
        }

        /**
         * 按**应用自己的**亮暗偏好解析 @color 资源。
         */
        @JvmStatic
        fun themedColor(c: Context, dark: Boolean, resId: Int): Int = try {
            val cfg = android.content.res.Configuration(c.resources.configuration)
            val mask = android.content.res.Configuration.UI_MODE_NIGHT_MASK
            cfg.uiMode = (cfg.uiMode and mask.inv()) or
                    (if (dark) android.content.res.Configuration.UI_MODE_NIGHT_YES
                    else android.content.res.Configuration.UI_MODE_NIGHT_NO)
            c.createConfigurationContext(cfg).getColor(resId)
        } catch (_: Throwable) {
            try {
                c.getColor(resId)
            } catch (_: Throwable) {
                0
            }
        }

        /** Android 12+ 系统莫奈动态色（动态色开启时）；关闭或低版本回退 fallback */
        @JvmStatic
        fun dyn(c: Context, resName: String, fallback: Int): Int {
            if (dynColor(c) && Build.VERSION.SDK_INT >= 31) {
                try {
                    val id = c.resources.getIdentifier(resName, "color", "android")
                    if (id != 0) return c.resources.getColor(id, c.theme)
                } catch (_: Exception) { }
            }
            return fallback
        }

        /** 与白色/黑色按比例混合（官方种子调色近似） */
        private fun mix(color: Int, t: Float, towardWhite: Boolean): Int {
            val r = (color ushr 16) and 0xFF
            val g = (color ushr 8) and 0xFF
            val b = color and 0xFF
            val k = if (towardWhite) t else (1 - t)
            val R = Math.round(r * k + (if (towardWhite) 255 * (1 - k) else 0f))
            val G = Math.round(g * k + (if (towardWhite) 255 * (1 - k) else 0f))
            val B = Math.round(b * k + (if (towardWhite) 255 * (1 - k) else 0f))
            return 0xFF000000.toInt() or (R shl 16) or (G shl 8) or B
        }
    }

    /**
     * 一套与 Material 3 Expressive 语义角色完全对齐的色板（深浅／动态／种子／AMOLED 全支持）。
     */
    class Palette(c: Context) {
        @JvmField val dark: Boolean
        @JvmField val amoledOn: Boolean
        @JvmField val primary: Int
        @JvmField val onPrimary: Int
        @JvmField val container: Int
        @JvmField val onContainer: Int
        @JvmField val secondary: Int
        @JvmField val onSecondary: Int
        @JvmField val secondaryContainer: Int
        @JvmField val onSecondaryContainer: Int
        @JvmField val tertiary: Int
        @JvmField val onTertiary: Int
        @JvmField val tertiaryContainer: Int
        @JvmField val onTertiaryContainer: Int
        @JvmField val error: Int
        @JvmField val onError: Int
        @JvmField val errorContainer: Int
        @JvmField val onErrorContainer: Int
        @JvmField val surface: Int
        @JvmField val surfaceBase: Int
        @JvmField val surfaceContainerLowest: Int
        @JvmField val surfaceContainerLow: Int
        @JvmField val surfaceContainer: Int
        @JvmField val surfaceContainerHigh: Int
        @JvmField val surfaceContainerHighest: Int
        @JvmField val card: Int
        @JvmField val cardStroke: Int
        @JvmField val onSurface: Int
        @JvmField val onVariant: Int
        @JvmField val outline: Int
        @JvmField val divider: Int
        @JvmField val inverseSurface: Int
        @JvmField val inverseOnSurface: Int
        @JvmField val inversePrimary: Int
        @JvmField val green: Int
        @JvmField val red: Int

        init {
            dark = isDark(c)
            val on = amoledOn(c)
            amoledOn = on

            val prim: Int
            val onPrim: Int
            var cont: Int
            var onCont: Int
            val sec: Int
            val onSec: Int
            val secCont: Int
            val onSecCont: Int
            val tert: Int
            val onTert: Int
            val tertCont: Int
            val onTertCont: Int
            val err: Int
            val onErr: Int
            val errCont: Int
            val onErrCont: Int
            var surf: Int
            var sBase: Int
            var sLowest: Int
            var sLow: Int
            var sCont: Int
            var sHigh: Int
            var sHighest: Int
            var cardC: Int
            val invSurf: Int
            val invOnSurf: Int
            val invPrim: Int

            val m3: Map<String, Int>? = runCatching {
                val raw = if (dynColor(c)) dyn(c, "system_accent1_500", seedColor(c)) else seedColor(c)
                M3Scheme.roles(raw, M3SchemeVariant.current(c), dark, ColorSpec.current(c), contrastLevel(c))
            }.getOrNull()

            if (m3 != null) {
                prim = m3.getValue("primary")
                onPrim = m3.getValue("onPrimary")
                cont = m3.getValue("primaryContainer")
                onCont = m3.getValue("onPrimaryContainer")
                sec = m3.getValue("secondary")
                onSec = m3.getValue("onSecondary")
                secCont = m3.getValue("secondaryContainer")
                onSecCont = m3.getValue("onSecondaryContainer")
                tert = m3.getValue("tertiary")
                onTert = m3.getValue("onTertiary")
                tertCont = m3.getValue("tertiaryContainer")
                onTertCont = m3.getValue("onTertiaryContainer")
                err = m3.getValue("error")
                onErr = m3.getValue("onError")
                errCont = m3.getValue("errorContainer")
                onErrCont = m3.getValue("onErrorContainer")

                sBase = m3.getValue("surface")
                sLowest = m3.getValue("surfaceContainerLowest")
                sLow = m3.getValue("surfaceContainerLow")
                sCont = m3.getValue("surfaceContainer")
                sHigh = m3.getValue("surfaceContainerHigh")
                sHighest = m3.getValue("surfaceContainerHighest")
                if (!dark) {
                    // Android 16 Settings (MD3e): 浅色用微着色的 surfaceContainer 作页面底，纯白 surfaceContainerLowest 作卡片
                    surf = sCont
                    cardC = sLowest
                } else {
                    surf = sBase
                    cardC = sCont
                }

                onSurface = m3.getValue("onSurface")
                onVariant = m3.getValue("onSurfaceVariant")
                outline = m3.getValue("outline")
                cardStroke = m3.getValue("outlineVariant")
                invSurf = m3.getValue("inverseSurface")
                invOnSurf = m3.getValue("inverseOnSurface")
                invPrim = m3.getValue("inversePrimary")
                green = themedColor(c, dark, R.color.m3_green)
                red = err
            } else if (dynColor(c)) {
                prim = dyn(c, if (dark) "system_accent1_200" else "system_accent1_600", themedColor(c, dark, R.color.m3_primary))
                onPrim = dyn(c, if (dark) "system_accent1_800" else "system_accent1_0", themedColor(c, dark, R.color.m3_on_primary))
                cont = dyn(c, if (dark) "system_accent1_700" else "system_accent1_100", themedColor(c, dark, R.color.m3_primary_container))
                onCont = dyn(c, if (dark) "system_accent1_100" else "system_accent1_900", themedColor(c, dark, R.color.m3_on_primary_container))

                sec = dyn(c, if (dark) "system_accent2_200" else "system_accent2_600", themedColor(c, dark, R.color.m3_secondary))
                onSec = dyn(c, if (dark) "system_accent2_800" else "system_accent2_0", themedColor(c, dark, R.color.m3_on_secondary))
                secCont = dyn(c, if (dark) "system_accent2_700" else "system_accent2_100", themedColor(c, dark, R.color.m3_secondary_container))
                onSecCont = dyn(c, if (dark) "system_accent2_100" else "system_accent2_900", themedColor(c, dark, R.color.m3_on_secondary_container))

                tert = dyn(c, if (dark) "system_accent3_200" else "system_accent3_600", themedColor(c, dark, R.color.m3_tertiary))
                onTert = dyn(c, if (dark) "system_accent3_800" else "system_accent3_0", themedColor(c, dark, R.color.m3_on_tertiary))
                tertCont = dyn(c, if (dark) "system_accent3_700" else "system_accent3_100", themedColor(c, dark, R.color.m3_tertiary_container))
                onTertCont = dyn(c, if (dark) "system_accent3_100" else "system_accent3_900", themedColor(c, dark, R.color.m3_on_tertiary_container))

                err = themedColor(c, dark, R.color.m3_error)
                onErr = themedColor(c, dark, R.color.m3_on_error)
                errCont = themedColor(c, dark, R.color.m3_error_container)
                onErrCont = themedColor(c, dark, R.color.m3_on_error_container)

                sBase = dyn(c, if (dark) "system_neutral1_900" else "system_neutral1_50", themedColor(c, dark, R.color.m3_surface))
                sLowest = dyn(c, if (dark) "system_neutral1_1000" else "system_neutral1_0", themedColor(c, dark, R.color.m3_surface_container_lowest))
                sLow = dyn(c, if (dark) "system_neutral1_900" else "system_neutral1_10", themedColor(c, dark, R.color.m3_surface_container_low))
                sCont = dyn(c, if (dark) "system_neutral1_800" else "system_neutral1_50", themedColor(c, dark, R.color.m3_surface_container))
                sHigh = dyn(c, if (dark) "system_neutral1_700" else "system_neutral1_100", themedColor(c, dark, R.color.m3_surface_container_high))
                sHighest = dyn(c, if (dark) "system_neutral1_700" else "system_neutral1_100", themedColor(c, dark, R.color.m3_surface_container_highest))
                surf = if (!dark) sCont else sBase
                cardC = if (!dark) sLowest else sCont

                onSurface = dyn(c, if (dark) "system_neutral1_100" else "system_neutral1_900", themedColor(c, dark, R.color.m3_on_surface))
                onVariant = dyn(c, if (dark) "system_neutral1_200" else "system_neutral1_700", themedColor(c, dark, R.color.m3_on_surface_variant))
                outline = dyn(c, if (dark) "system_neutral1_400" else "system_neutral1_500", themedColor(c, dark, R.color.m3_outline))
                cardStroke = dyn(c, if (dark) "system_neutral1_700" else "system_neutral1_200", themedColor(c, dark, R.color.m3_outline_variant))
                invSurf = dyn(c, if (dark) "system_neutral1_100" else "system_neutral1_800", themedColor(c, dark, R.color.m3_inverse_surface))
                invOnSurf = dyn(c, if (dark) "system_neutral1_800" else "system_neutral1_50", themedColor(c, dark, R.color.m3_inverse_on_surface))
                invPrim = dyn(c, if (dark) "system_accent1_600" else "system_accent1_200", themedColor(c, dark, R.color.m3_inverse_primary))
                green = themedColor(c, dark, R.color.m3_green)
                red = themedColor(c, dark, R.color.m3_red)
            } else {
                val seed = seedColor(c)
                prim = if (dark) mix(seed, 0.55f, false) else seed
                onPrim = if (dark) mix(seed, 0.55f, true) else themedColor(c, dark, R.color.m3_on_primary)
                cont = if (dark) mix(seed, 0.60f, false) else mix(seed, 0.72f, true)
                onCont = if (dark) mix(seed, 0.60f, true) else mix(seed, 0.55f, false)
                sec = themedColor(c, dark, R.color.m3_secondary)
                onSec = themedColor(c, dark, R.color.m3_on_secondary)
                secCont = themedColor(c, dark, R.color.m3_secondary_container)
                onSecCont = themedColor(c, dark, R.color.m3_on_secondary_container)
                tert = themedColor(c, dark, R.color.m3_tertiary)
                onTert = themedColor(c, dark, R.color.m3_on_tertiary)
                tertCont = themedColor(c, dark, R.color.m3_tertiary_container)
                onTertCont = themedColor(c, dark, R.color.m3_on_tertiary_container)
                err = themedColor(c, dark, R.color.m3_error)
                onErr = themedColor(c, dark, R.color.m3_on_error)
                errCont = themedColor(c, dark, R.color.m3_error_container)
                onErrCont = themedColor(c, dark, R.color.m3_on_error_container)

                sBase = themedColor(c, dark, R.color.m3_surface)
                sLowest = themedColor(c, dark, R.color.m3_surface_container_lowest)
                sLow = themedColor(c, dark, R.color.m3_surface_container_low)
                sCont = themedColor(c, dark, R.color.m3_surface_container)
                sHigh = themedColor(c, dark, R.color.m3_surface_container_high)
                sHighest = themedColor(c, dark, R.color.m3_surface_container_highest)
                surf = if (!dark) sCont else sBase
                cardC = if (!dark) sLowest else sCont

                onSurface = themedColor(c, dark, R.color.m3_on_surface)
                onVariant = themedColor(c, dark, R.color.m3_on_surface_variant)
                outline = themedColor(c, dark, R.color.m3_outline)
                cardStroke = themedColor(c, dark, R.color.m3_outline_variant)
                invSurf = themedColor(c, dark, R.color.m3_inverse_surface)
                invOnSurf = themedColor(c, dark, R.color.m3_inverse_on_surface)
                invPrim = themedColor(c, dark, R.color.m3_inverse_primary)
                green = themedColor(c, dark, R.color.m3_green)
                red = themedColor(c, dark, R.color.m3_red)
            }

            if (on) {
                surf = android.graphics.Color.BLACK
                cardC = safeColor(c, R.color.m3_amoled_card, 0xFF101010.toInt())
                sBase = android.graphics.Color.BLACK
                sLowest = android.graphics.Color.BLACK
                sLow = 0xFF0A0A0A.toInt()
                sCont = cardC
                sHigh = 0xFF1A1A1A.toInt()
                sHighest = safeColor(c, R.color.m3_amoled_surface_container_highest, 0xFF262626.toInt())
                cont = safeColor(c, R.color.m3_amoled_container, 0xFF1C1C1C.toInt())
                onCont = onSurface
            }

            divider = ((outline and 0x00FFFFFF) or 0x2E000000.toInt())

            primary = prim
            onPrimary = onPrim
            container = cont
            onContainer = onCont
            secondary = sec
            onSecondary = onSec
            secondaryContainer = secCont
            onSecondaryContainer = onSecCont
            tertiary = tert
            onTertiary = onTert
            tertiaryContainer = tertCont
            onTertiaryContainer = onTertCont
            error = err
            onError = onErr
            errorContainer = errCont
            onErrorContainer = onErrCont
            surface = surf
            surfaceBase = sBase
            surfaceContainerLowest = sLowest
            surfaceContainerLow = sLow
            surfaceContainer = sCont
            surfaceContainerHigh = sHigh
            surfaceContainerHighest = sHighest
            card = cardC
            inverseSurface = invSurf
            inverseOnSurface = invOnSurf
            inversePrimary = invPrim
        }
    }
}
