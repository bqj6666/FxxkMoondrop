package com.fxxkmoondrop.secret

/**
 * 色彩规范：直接映射到 material-color-utilities:5.0.1 的官方 [com.materialkolor.dynamiccolor.ColorSpec.SpecVersion]。
 *
 * `SPEC_2021` 对应 Material 3 (2021 baseline) 规范，`SPEC_2025` 对应 Material 3 Expressive (2025) 规范。
 */
enum class ColorSpec(val key: String, val zh: String, val en: String) {
    SPEC_2021("2021", "Material 3", "Material 3"),
    SPEC_2025("2025", "Expressive", "Expressive");

    fun toSpecVersion(): com.materialkolor.dynamiccolor.ColorSpec.SpecVersion = when (this) {
        SPEC_2021 -> com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.SPEC_2021
        SPEC_2025 -> com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.SPEC_2025
    }

    companion object {
        private const val PREF = "color_spec"

        @JvmStatic
        fun current(c: android.content.Context?): ColorSpec {
            val v = try {
                c?.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE)
                        ?.getString(PREF, null)
            } catch (_: Throwable) {
                null
            }
            return entries.firstOrNull { it.key == v } ?: SPEC_2025
        }

        @JvmStatic
        fun set(c: android.content.Context, v: ColorSpec) {
            try {
                c.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE)
                        .edit().putString(PREF, v.key).commit()
            } catch (_: Throwable) {
            }
        }
    }
}
