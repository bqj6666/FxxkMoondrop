package com.fxxkmoondrop.secret

import com.materialkolor.hct.Hct

/**
 * Material 3 调色板风格（Monet 的 9 个 variant）。
 *
 * 直接委托给 material-color-utilities 5.0.1 的官方 `Scheme*` 实现，
 * 按选择的 [ColorSpec]（SPEC_2021 / SPEC_2025）与系统对比度生成完整语义色板。
 */
enum class M3SchemeVariant(val key: String, val zh: String, val en: String) {

    TONAL_SPOT("tonal_spot", "Tonal Spot", "Tonal Spot"),
    VIBRANT("vibrant", "Vibrant", "Vibrant"),
    EXPRESSIVE("expressive", "Expressive", "Expressive"),
    FIDELITY("fidelity", "Fidelity", "Fidelity"),
    CONTENT("content", "Content", "Content"),
    NEUTRAL("neutral", "Neutral", "Neutral"),
    MONOCHROME("monochrome", "Monochrome", "Monochrome"),
    RAINBOW("rainbow", "Rainbow", "Rainbow"),
    FRUIT_SALAD("fruit_salad", "Fruit Salad", "Fruit Salad");

    companion object {
        private const val PREF = "m3_variant"

        @JvmStatic
        fun current(c: android.content.Context?): M3SchemeVariant {
            val v = try {
                c?.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE)
                        ?.getString(PREF, null)
            } catch (_: Throwable) {
                null
            }
            return entries.firstOrNull { it.key == v } ?: TONAL_SPOT
        }

        @JvmStatic
        fun set(c: android.content.Context, v: M3SchemeVariant) {
            try {
                c.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE)
                        .edit().putString(PREF, v.key).commit()
            } catch (_: Throwable) {
            }
        }
    }
}

/**
 * 从种子色生成全套 Material 3 / Material 3 Expressive 语义角色。
 */
object M3Scheme {

    private fun buildScheme(
        seed: Int,
        variant: M3SchemeVariant,
        dark: Boolean,
        spec: ColorSpec,
        contrastLevel: Double
    ): com.materialkolor.scheme.DynamicScheme {
        val hct = Hct.fromInt(seed or 0xFF000000.toInt())
        val sv = spec.toSpecVersion()
        val platform = com.materialkolor.scheme.DynamicScheme.Platform.PHONE
        return when (variant) {
            M3SchemeVariant.TONAL_SPOT  -> com.materialkolor.scheme.SchemeTonalSpot(hct, dark, contrastLevel, sv, platform)
            M3SchemeVariant.VIBRANT     -> com.materialkolor.scheme.SchemeVibrant(hct, dark, contrastLevel, sv, platform)
            M3SchemeVariant.EXPRESSIVE  -> com.materialkolor.scheme.SchemeExpressive(hct, dark, contrastLevel, sv, platform)
            M3SchemeVariant.FIDELITY    -> com.materialkolor.scheme.SchemeFidelity(hct, dark, contrastLevel, sv, platform)
            M3SchemeVariant.CONTENT     -> com.materialkolor.scheme.SchemeContent(hct, dark, contrastLevel, sv, platform)
            M3SchemeVariant.NEUTRAL     -> com.materialkolor.scheme.SchemeNeutral(hct, dark, contrastLevel, sv, platform)
            M3SchemeVariant.MONOCHROME  -> com.materialkolor.scheme.SchemeMonochrome(hct, dark, contrastLevel, sv, platform)
            M3SchemeVariant.RAINBOW     -> com.materialkolor.scheme.SchemeRainbow(hct, dark, contrastLevel, sv, platform)
            M3SchemeVariant.FRUIT_SALAD -> com.materialkolor.scheme.SchemeFruitSalad(hct, dark, contrastLevel, sv, platform)
        }
    }

    /** 对外入口：种子 + 风格 + 亮暗 + 规范 + 对比度 → 31 个语义角色表（失败返回 null）。 */
    @JvmStatic
    @JvmOverloads
    fun roles(
        seed: Int,
        variant: M3SchemeVariant,
        dark: Boolean,
        spec: ColorSpec = ColorSpec.current(null),
        contrastLevel: Double = 0.0
    ): Map<String, Int>? = try {
        val s = buildScheme(seed, variant, dark, spec, contrastLevel)
        linkedMapOf(
            "primary" to s.primary,
            "onPrimary" to s.onPrimary,
            "primaryContainer" to s.primaryContainer,
            "onPrimaryContainer" to s.onPrimaryContainer,
            "secondary" to s.secondary,
            "onSecondary" to s.onSecondary,
            "secondaryContainer" to s.secondaryContainer,
            "onSecondaryContainer" to s.onSecondaryContainer,
            "tertiary" to s.tertiary,
            "onTertiary" to s.onTertiary,
            "tertiaryContainer" to s.tertiaryContainer,
            "onTertiaryContainer" to s.onTertiaryContainer,
            "error" to s.error,
            "onError" to s.onError,
            "errorContainer" to s.errorContainer,
            "onErrorContainer" to s.onErrorContainer,
            "surface" to s.surface,
            "surfaceDim" to s.surfaceDim,
            "surfaceBright" to s.surfaceBright,
            "surfaceContainerLowest" to s.surfaceContainerLowest,
            "surfaceContainerLow" to s.surfaceContainerLow,
            "surfaceContainer" to s.surfaceContainer,
            "surfaceContainerHigh" to s.surfaceContainerHigh,
            "surfaceContainerHighest" to s.surfaceContainerHighest,
            "onSurface" to s.onSurface,
            "onSurfaceVariant" to s.onSurfaceVariant,
            "outline" to s.outline,
            "outlineVariant" to s.outlineVariant,
            "inverseSurface" to s.inverseSurface,
            "inverseOnSurface" to s.inverseOnSurface,
            "inversePrimary" to s.inversePrimary
        )
    } catch (_: Throwable) {
        null
    }
}
