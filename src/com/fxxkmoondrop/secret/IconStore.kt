package com.fxxkmoondrop.secret

import android.content.Context
import android.util.Log
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 弹窗图标存储（3.0.5 起不再依赖 Root）。
 *
 * 旧实现把图标直接 cp 到 `/data/user/0/com.google.android.gms/files/moondrop_icon.png`
 * —— 那是 GMS 的私有目录，**必须 Root** 才能写；没有 Root（或 Root 被隐藏）时功能直接失效。
 *
 * 现在改为双写：
 * 1. **主路径（无需 Root）**：写进本应用 `filesDir/moondrop_icon.png`，
 *    由 exported 的 [PrefsProvider]（`content://com.fxxkmoondrop.secret.prefs/moondrop_icon`）
 *    提供给 GMS 进程里的 Hook 读取 —— 与 `show_wind` / `lang` 走的是同一条既有通道；
 * 2. **兼容路径（有 Root 时才写）**：照旧写 GMS 老位置，老安装直接生效、无需重启。
 *
 * `icon_ver` 每次改动自增，Hook 侧据此判断「图标换过了」。
 */
object IconStore {

    private const val TAG = "IconStore"

    /** 本地图标文件名。 */
    const val FILE_NAME = "moondrop_icon.png"

    /** 版本号 SP key（PrefsProvider 跨进程暴露给 Hook）。 */
    const val KEY_VER = "icon_ver"

    /** Hook 侧使用的读取 URI。 */
    const val URI = "content://com.fxxkmoondrop.secret.prefs/moondrop_icon"

    /** GMS 老路径（有 Root 时兼容写入）。 */
    const val GMS_LEGACY_PATH = "/data/user/0/com.google.android.gms/files/moondrop_icon.png"

    /** 图标上限（与旧实现一致）。 */
    const val MAX_BYTES = 1024 * 1024

    const val FALLBACK_SIZE_PX = 256
    const val FALLBACK_PADDING_PX = 24
    const val DEFAULT_ALPHA_THRESHOLD = 12
    const val DEFAULT_USABLE_RATIO = 0.94f

    enum class Slot(val providerKey: String, val fileName: String) {
        MAIN("moondrop_icon", FILE_NAME),
        LEFT("moondrop_icon_left", "moondrop_icon_left.png"),
        RIGHT("moondrop_icon_right", "moondrop_icon_right.png"),
        CASE("moondrop_icon_case", "moondrop_icon_case.png"),
    }

    data class TrimBounds(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    @JvmStatic
    fun slotForProviderKey(key: String?): Slot? =
        Slot.entries.firstOrNull { it.providerKey == key }

    @JvmStatic
    fun uriForSlot(slot: Slot, version: Int = 0): String =
        "content://${HookIpc.APP}.prefs/${slot.providerKey}?v=$version"

    /** Pure JVM-testable alpha bounding-box computation (right/bottom exclusive). */
    @JvmStatic
    fun trimAlphaBounds(
        width: Int,
        height: Int,
        alphas: IntArray,
        alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD,
    ): TrimBounds? {
        if (width <= 0 || height <= 0 || alphas.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (alphas[rowOffset + x] >= alphaThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return TrimBounds(minX, minY, maxX + 1, maxY + 1)
    }

    @JvmStatic
    fun normalizeSquareBitmap(
        src: Bitmap,
        targetSize: Int = FALLBACK_SIZE_PX,
        usableRatio: Float = DEFAULT_USABLE_RATIO,
        alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD,
    ): Bitmap {
        require(targetSize > 0)
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        if (w <= 0 || h <= 0) return out
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val alphas = IntArray(w * h) { (pixels[it] ushr 24) and 0xFF }
        val bounds = trimAlphaBounds(w, h, alphas, alphaThreshold)
        val srcRect = if (bounds != null) {
            android.graphics.Rect(bounds.left, bounds.top, bounds.right, bounds.bottom)
        } else {
            android.graphics.Rect(0, 0, w, h)
        }
        val srcW = srcRect.width().coerceAtLeast(1)
        val srcH = srcRect.height().coerceAtLeast(1)
        val usable = targetSize * usableRatio
        val scale = usable / maxOf(srcW, srcH).toFloat()
        val dstW = (srcW * scale).coerceAtLeast(1f)
        val dstH = (srcH * scale).coerceAtLeast(1f)
        val dx = (targetSize - dstW) / 2f
        val dy = (targetSize - dstH) / 2f
        val dstRect = android.graphics.RectF(dx, dy, dx + dstW, dy + dstH)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
        canvas.drawBitmap(src, srcRect, dstRect, paint)
        return out
    }

    @JvmStatic
    fun resolveFallbackDrawableRes(slot: Slot): Int = when (slot) {
        Slot.MAIN -> R.drawable.ic_headphones
        Slot.LEFT -> R.drawable.ic_earbud_left
        Slot.RIGHT -> R.drawable.ic_earbud_right
        Slot.CASE -> R.drawable.ic_earbud_case
    }

    @JvmStatic
    fun renderFallbackPng(
        ctx: Context,
        slot: Slot,
        sizePx: Int = FALLBACK_SIZE_PX,
        paddingPx: Int = FALLBACK_PADDING_PX,
    ): ByteArray? {
        return try {
            val drawable = androidx.core.content.ContextCompat.getDrawable(
                ctx,
                resolveFallbackDrawableRes(slot),
            )?.mutate() ?: return null
            if (slot == Slot.MAIN) {
                drawable.setTint(0xFF5F6368.toInt())
            }
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(bmp)
                val pad = paddingPx.coerceIn(0, sizePx / 3)
                drawable.setBounds(pad, pad, sizePx - pad, sizePx - pad)
                drawable.draw(canvas)
                ByteArrayOutputStream().use { out ->
                    if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
                    out.toByteArray()
                }
            } finally {
                bmp.recycle()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "renderFallbackPng failed for $slot: $t")
            null
        }
    }

    @JvmStatic
    fun resolveSlotFile(ctx: Context, slot: Slot): File? {
        val custom = if (slot == Slot.MAIN) localFile(ctx) else File(ctx.filesDir, slot.fileName)
        if (custom.exists() && custom.length() > 0) return custom

        val ver = version(ctx)
        val cacheDir = File(ctx.filesDir, "icon_cache")
        val cached = File(cacheDir, "${slot.providerKey}_v$ver.png")
        if (cached.exists() && cached.length() > 0) return cached

        val png = renderFallbackPng(ctx, slot) ?: return null
        if (png.isEmpty() || png.size > MAX_BYTES) return null
        return try {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            cacheDir.listFiles { _, name ->
                name.startsWith("${slot.providerKey}_v") && name != cached.name
            }?.forEach { it.delete() }
            replaceLocal(cached, png)
            cached
        } catch (t: Throwable) {
            Log.w(TAG, "cache fallback icon failed for $slot: $t")
            null
        }
    }

    /** 本应用内的图标文件（无需 Root 即可读写）。 */
    @JvmStatic
    fun localFile(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    /** 是否已设置自定义图标（只看本地文件，零 Root 依赖，可主线程调用）。 */
    @JvmStatic
    fun exists(ctx: Context?): Boolean {
        val c = ctx ?: return false
        return try {
            val f = localFile(c)
            f.exists() && f.length() > 0
        } catch (_: Throwable) {
            false
        }
    }

    /** 图标版本号；每次改动 +1，Hook 侧用它判断是否换过。 */
    @JvmStatic
    fun version(ctx: Context?): Int =
        ctx?.getSharedPreferences("cfg", Context.MODE_PRIVATE)?.getInt(KEY_VER, 0) ?: 0

    /**
     * 保存 PNG 字节。
     * @return true = 本地写入成功（功能可用）；GMS 兼容写入失败不影响返回值。
     */
    @JvmStatic
    fun save(ctx: Context?, png: ByteArray): Boolean {
        val c = ctx ?: return false
        if (png.isEmpty() || png.size > MAX_BYTES) return false
        return try {
            replaceLocal(localFile(c), png)
            bump(c)
            Log.i(TAG, "icon saved locally: " + png.size + "B ver=" + version(c))
            writeGmsLegacyIfRooted(c, png)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "save icon failed", t)
            false
        }
    }

    fun readPng(ctx: Context, uri: Uri): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                ?: throw IOException("Cannot open the selected image")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Cannot decode the selected image")
        }
        var sample = 1
        while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: throw IOException("Cannot decode the selected image")
        try {
            val longSide = maxOf(bitmap.width, bitmap.height)
            return encodePng(longSide) { target ->
                val scaled = normalizeSquareBitmap(bitmap, targetSize = target)
                try {
                    ByteArrayOutputStream().use { out ->
                        if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("PNG encoding failed")
                        out.toByteArray()
                    }
                } finally {
                    scaled.recycle()
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    internal fun encodePng(longSide: Int, encode: (Int) -> ByteArray): ByteArray {
        require(longSide > 0)
        var target = minOf(longSide, 512)
        repeat(4) {
            val png = encode(target)
            if (png.isEmpty()) throw IOException("PNG encoding failed")
            if (png.size <= MAX_BYTES) return png
            target = (target * 0.75f).toInt()
            if (target < 128) throw IOException("Image exceeds 1 MB")
        }
        throw IOException("Image exceeds 1 MB")
    }

    internal fun replaceLocal(file: File, png: ByteArray) {
        require(png.isNotEmpty() && png.size <= MAX_BYTES)
        val tmp = File.createTempFile("moondrop-icon-", ".png", file.parentFile)
        try {
            tmp.outputStream().use { out ->
                out.write(png)
                out.fd.sync()
            }
            // Same-directory atomic replacement keeps the old icon intact on any write failure.
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    /** 恢复默认：删除本地文件 + 版本 +1（Hook 需要重建）+ 有 Root 时删 GMS 老文件。 */
    @JvmStatic
    fun clear(ctx: Context?): Boolean {
        val c = ctx ?: return false
        return try {
            localFile(c).delete()
            bump(c)
            Log.i(TAG, "icon cleared, ver=" + version(c))
            clearGmsLegacyIfRooted()
            true
        } catch (t: Throwable) {
            Log.e(TAG, "clear icon failed", t)
            false
        }
    }

    private fun bump(ctx: Context) {
        val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        sp.edit().putInt(KEY_VER, sp.getInt(KEY_VER, 0) + 1).apply()
        runCatching { CtrlBus.postDcChanged() }
    }

    private val legacyExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "IconStore-legacy").apply { isDaemon = true }
    }

    /** 有 Root 时兼容写 GMS 老位置（纯增强；失败只记日志，不做任何提示）。 */
    private fun writeGmsLegacyIfRooted(ctx: Context, png: ByteArray) {
        legacyExecutor.execute {
            try {
                if (!RootShell.isAvailable()) return@execute
                val tmp = File.createTempFile("moondrop-legacy-", ".png", ctx.cacheDir)
                try {
                    tmp.outputStream().use { it.write(png) }
                    val qTmp = tmp.absolutePath.replace("'", "'\\''")
                    val cmd = "cp '$qTmp' $GMS_LEGACY_PATH" +
                            " && chown $(stat -c %u:%g /data/user/0/com.google.android.gms) $GMS_LEGACY_PATH" +
                            " && chmod 644 $GMS_LEGACY_PATH && echo OK"
                    val out = RootShell.exec(cmd)
                    Log.i(TAG, "gms legacy write: " + (if (out != null && out.contains("OK")) "ok" else "skipped"))
                } finally {
                    tmp.delete()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "gms legacy write failed: $t")
            }
        }
    }

    private fun clearGmsLegacyIfRooted() {
        legacyExecutor.execute {
            try {
                if (!RootShell.isAvailable()) return@execute
                RootShell.exec("rm -f " + GMS_LEGACY_PATH)
            } catch (_: Throwable) { }
        }
    }
}
