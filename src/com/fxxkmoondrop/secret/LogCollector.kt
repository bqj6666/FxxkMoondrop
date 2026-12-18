package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Build
import android.os.Environment
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * alpha1.37: 设备适配日志收集器（多日志 ZIP 版）。
 * 收集 5 条分类日志：系统信息 / 应用与设置 / 蓝牙信息 / 运行环境 / logcat 尾部，
 * 打包为 ZIP 保存：优先写入手机根目录 /storage/emulated/0/（需 Root 复制，普通应用无法直接写公共根目录）；
 * Root 不可用时回退到应用外部私有目录 files/logs/（无需存储权限）。
 * 注意：收集内容含设备标识与系统信息（隐私），仅供用户本人调试使用。
 */
class LogCollector {
    companion object {
        /** 隐私声明（设置页弹窗复用） */
        /** 隐私声明（设置页弹窗复用）；按当前语言返回。 */
        @JvmStatic
        fun privacyNotice(ctx: Context): String =
                if (Lang.isZh(ctx))
                    "日志将打包为 ZIP（含多分类日志），包含：设备型号与系统版本、应用与模块版本、" +
                    "应用设置、Root/环境检测状态、蓝牙连接信息与系统日志等。\n\n" +
                    "这些信息可能涉及设备隐私，仅供您本人调试与设备适配使用；" +
                    "请勿上传至公开平台或分享给不可信的人。"
                else
                    "Logs will be packaged as ZIP (multiple categories): device model & OS version, app & module version, " +
                    "app settings, Root/env status, Bluetooth connection info, and system logs.\n\n" +
                    "These may contain device privacy info, only for your own debugging & adaptation; " +
                    "please do not upload publicly or share with untrusted people."

        private const val ZIP_PREFIX = "FxxkMoondrop_logs_"

        /** 收集日志并打包 ZIP，返回保存路径；失败返回错误说明。须在子线程调用。 */
        @JvmStatic
        fun collect(ctx: Context): String {
            AppLog.init(ctx) // alpha2.16: 确保运行日志目录就绪
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val baseName = ZIP_PREFIX + stamp
            try {
                // 1) 组装 5 条分类日志
                val names =
                        if (Lang.isZh(ctx)) arrayOf("01_系统信息.txt", "02_应用与设置.txt", "03_蓝牙信息.txt",
                        "04_运行环境.txt", "05_logcat.txt", "06_运行日志.txt")
                        else arrayOf("01_system.txt", "02_app_settings.txt", "03_bluetooth.txt",
                        "04_env.txt", "05_logcat.txt", "06_runtime_log.txt")
                val contents = arrayOf(
                        buildSystemInfo(ctx, stamp),
                        buildAppInfo(ctx),
                        buildBleInfo(),
                        buildEnvInfo(ctx),
                        buildLogcat(),
                        buildRuntimeLog())

                // 2) 先写入应用私有目录 files/logs/（打包 zip 的临时位置）
                val dir = File(ctx.filesDir, "logs")
                if (!dir.exists() && !dir.mkdirs()) return Lang.t(ctx, "保存失败: 无法创建目录 ", "Save failed: cannot create dir ") + dir
                val zipFile = File(dir, "$baseName.zip")

                // 3) 打包 ZIP
                val zos = ZipOutputStream(FileOutputStream(zipFile))
                try {
                    for (i in names.indices) {
                        zos.putNextEntry(ZipEntry(names[i]))
                        zos.write(contents[i].toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                    }
                } finally {
                    zos.close()
                }

                // 4) 尝试复制到手机根目录 /storage/emulated/0/（Android 11+ 普通应用不可直接写公共根，Root 可）
                val rootPath = tryCopyToPublicRoot(zipFile, "$baseName.zip")
                if (rootPath != null) {
                    zipFile.delete()
                    return rootPath
                }

                // 5) 无 Root：用 MediaStore 写入系统公共下载目录（Android 10+ 免存储权限，下载/文件里可见可分享）
                val mediaPath = tryExportViaMediaStore(ctx, zipFile, "$baseName.zip")
                if (mediaPath != null) {
                    zipFile.delete()
                    return mediaPath
                }

                // 6) 最终兜底：应用内部私有目录
                return zipFile.absolutePath + Lang.t(ctx, "\n（Root 与公共下载均不可用，已存应用内部目录；分享前请自行导出）", "\n(Root & public download unavailable, saved to app internal dir; export manually before sharing)")
            } catch (e: Exception) {
                return Lang.t(ctx, "保存失败: ", "Save failed: ") + e
            }
        }

        /** 用 MediaStore 写入系统公共下载目录（Android 10+，免存储权限）；失败返回 null。 */
        private fun tryExportViaMediaStore(ctx: Context, src: File, fileName: String): String? {
            try {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(src).use { it.copyTo(out) }
                } ?: return null
                return "Download/" + fileName
            } catch (_: Exception) {
                return null
            }
        }

        /** 用 Root 复制到公共根目录；失败返回 null。 */
        private fun tryCopyToPublicRoot(src: File, fileName: String): String? {
            // 这条链路要靠 su 复制，没有可用 root 入口时直接走兜底（调用方本来就有非 Root 路径）。
            // 只看 root：LSPosed 模块激活与否不影响这里 —— 模块不提供 su。
            if (!EnvProbe.isRooted()) return null
            try {
                val dest = Environment.getExternalStorageDirectory().absolutePath + "/" + fileName
                val qDest = dest.replace("'", "'\\''")
                val qSrc = src.absolutePath.replace("'", "'\\''")
                val cmd = "rm -f '$qDest' && cp '$qSrc' '$qDest' && chmod 644 '$qDest'"
                // 3.0.4: 走 RootShell（su/kp 自适应），不再硬编码 su
                val out = RootShell.exec(cmd) ?: return null
                if (File(dest).exists() && File(dest).length() > 0) return dest
                Log.w("LogCollector", "root copy 未见目标文件: " + out.takeLast(120))
            } catch (_: Exception) { }
            return null
        }

        private fun copy(src: File, dst: File) {
            FileInputStream(src).use { i ->
                FileOutputStream(dst).use { o ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = i.read(buf)
                        if (n <= 0) break
                        o.write(buf, 0, n)
                    }
                }
            }
        }

        // ── 01 系统信息 ──
        private fun buildSystemInfo(ctx: Context, stamp: String): String {
            val sb = StringBuilder()
            sb.append("==== FxxkMoondrop 设备适配日志 · 系统信息 ====\n")
            sb.append("生成时间: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
            sb.append("设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            sb.append("代号: ").append(Build.DEVICE).append(" / ").append(Build.PRODUCT).append(" / ")
                    .append(Build.BRAND).append(" / ").append(Build.BOARD).append('\n')
            sb.append("硬件: ").append(Build.HARDWARE).append('\n')
            sb.append("系统: Android ").append(Build.VERSION.RELEASE)
                    .append(" (SDK ").append(Build.VERSION.SDK_INT).append(") ").append(Build.ID).append('\n')
            // 设备 OS 详细信息（对适配与问题定位尤其有用）
            sb.append("OS 版本: code=").append(Build.VERSION.CODENAME)
                    .append(" incremental=").append(Build.VERSION.INCREMENTAL)
                    .append(" 安全补丁=").append(Build.VERSION.SECURITY_PATCH).append('\n')
            sb.append("OS 基底: ").append(Build.VERSION.BASE_OS)
                    .append(" previewSdk=").append(Build.VERSION.PREVIEW_SDK_INT).append('\n')
            sb.append("OS 显示: ").append(Build.DISPLAY).append('\n')
            sb.append("内核: ").append(System.getProperty("os.version")).append('\n')
            sb.append("指纹: ").append(Build.FINGERPRINT).append('\n')
            sb.append("ABI: ").append(Arrays.toString(Build.SUPPORTED_ABIS)).append('\n')
            try {
                val dm = ctx.resources.displayMetrics
                sb.append("屏幕: ").append(dm.widthPixels).append('x').append(dm.heightPixels)
                        .append(" density ").append(dm.density).append(" dpi ").append(dm.densityDpi).append('\n')
            } catch (e: Exception) {
                sb.append("屏幕: 读取失败 ").append(e).append('\n')
            }
            sb.append("语言: ").append(Locale.getDefault().toLanguageTag())
                    .append(" 时区 ").append(java.util.TimeZone.getDefault().id).append('\n')
            sb.append("==== 结束 ====\n")
            return sb.toString()
        }

        // ── 02 应用与设置 ──
        private fun buildAppInfo(ctx: Context): String {
            val sb = StringBuilder()
            sb.append("==== 应用与设置 ====\n")
            try {
                val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                sb.append("应用: ").append(ctx.packageName).append(" v")
                        .append(pi.versionName).append(" (").append(pi.versionCode).append(")\n")
            } catch (e: Exception) {
                sb.append("应用: 读取失败 ").append(e).append('\n')
            }
            sb.append("GMS 版本: ").append(appVersion(ctx, "com.google.android.gms")).append('\n')
            sb.append("Moondrop 官方 App: ")
                    .append(appVersion(ctx, "com.moondroplab.moondrop.moondrop_app")).append('\n')
            // alpha2.26.11: ANC 映射状态（SET/GET 生效映射 + 档案匹配 + SP 自定义），
            // 供其他型号适配诊断（抓官方 App 对比设备码时必看）
            sb.append("---- ANC 映射状态 ----\n")
            try {
                val client = GaiaBleClient.getInstance()
                sb.append("设备名: ").append(client.getConnectedDeviceName() ?: "(未连接)").append('\n')
                sb.append("匹配档案: ").append(AncProfileLib.matchedProfileName(client.getConnectedDeviceName())).append('\n')
                sb.append("生效 SET 映射(UI[关,降,透,抗]->dev): ")
                        .append(client.getEffectiveAncMap().contentToString()).append('\n')
            } catch (e: Exception) {
                sb.append("ANC 映射读取失败: ").append(e).append('\n')
            }
            sb.append("---- 应用设置 (cfg) ----\n")
            try {
                val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                val all = sp.all
                if (all.isEmpty()) sb.append("(空)\n")
                for ((k, v) in all) {
                    sb.append(k).append(" = ").append(v.toString()).append('\n')
                }
            } catch (e: Exception) {
                sb.append("读取设置失败: ").append(e).append('\n')
            }
            sb.append("==== 结束 ====\n")
            return sb.toString()
        }

        // ── 03 蓝牙信息 ──
        private fun buildBleInfo(): String {
            val sb = StringBuilder()
            sb.append("==== 蓝牙信息 ====\n")
            try {
                val ba = BluetoothAdapter.getDefaultAdapter()
                if (ba != null) {
                    sb.append("蓝牙状态: ").append(bluetoothStateName(ba.state)).append('\n')
                    val bonded = ba.bondedDevices
                    if (bonded != null) {
                        sb.append("配对设备 (").append(bonded.size).append("):\n")
                        for (d in bonded) {
                            val addr = if (DeviceMatcher.isMoondrop(d.name)) d.address else redactMac(d.address)
                            sb.append("  ").append(d.name).append("  ").append(addr).append('\n')
                        }
                    }
                } else {
                    sb.append("蓝牙: 本机无蓝牙适配器\n")
                }
            } catch (e: Exception) {
                sb.append("蓝牙读取失败（可能缺权限）: ").append(e).append('\n')
            }
            sb.append("==== 结束 ====\n")
            return sb.toString()
        }

        private fun redactMac(addr: String?): String {
            if (addr.isNullOrBlank()) return "(none)"
            val parts = addr.split(':')
            return if (parts.size == 6) "**:**:**:**:${parts[4]}:${parts[5]}" else "***"
        }

        // ── 04 运行环境 ──
        private fun buildEnvInfo(ctx: Context): String {
            val sb = StringBuilder()
            sb.append("==== 运行环境 ====\n")
            try {
                // 3.0.4: 附上实际选中的 root 入口，便于定位 FolkPatch（kp）这类非 su 设备
                sb.append("Root: ").append(if (EnvProbe.isRooted()) "检测到" else "未检测到")
                sb.append(" | 入口=").append(RootShell.binary() ?: "无").append('\n')
                sb.append("FastPairHook 模块: ")
                        .append(if (EnvProbe.isFastPairHookActive(ctx)) "已激活" else "未激活").append('\n')
            } catch (e: Exception) {
                sb.append("环境探测失败: ").append(e).append('\n')
            }
            sb.append("==== 结束 ====\n")
            return sb.toString()
        }

        // ── 06 应用内运行日志（alpha2.16：BLE/协议全链路，无 Root 也可收集）──
        private fun buildRuntimeLog(): String {
            val sb = StringBuilder()
            sb.append("==== 应用内运行日志 (AppLog) ====\n")
            val fp = AppLog.filePath()
            sb.append("文件: ").append(fp ?: "(未初始化/不可用)").append('\n')
            // alpha2.16.1: 导出文件全文 + 内存增量（进程重启后历史不丢）
            sb.append(AppLog.dumpAll())
            sb.append("==== 结束 ====\n")
            return sb.toString()
        }

        // ── 05 logcat 尾部 ──
        private fun buildLogcat(): String {
            val sb = StringBuilder()
            sb.append("==== logcat (tail 1000) ====\n")
            var p: Process? = null
            try {
                p = ProcessBuilder("logcat", "-d", "-t", "1000")
                        .redirectErrorStream(true)
                        .start()
                p.outputStream.close()
                var n = 0
                BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                    while (n < 1200) {
                        val line = r.readLine() ?: break
                        sb.append(line).append('\n')
                        n++
                    }
                }
                if (n >= 1200 || !p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                }
            } catch (e: Exception) {
                sb.append("logcat 读取失败: ").append(e).append('\n')
            } finally {
                p?.destroyForcibly()
            }
            sb.append("==== 结束 ====\n")
            return sb.toString()
        }

        private fun appVersion(ctx: Context, pkg: String): String {
            return try {
                val pi = ctx.packageManager.getPackageInfo(pkg, 0)
                pi.versionName + " (" + pi.versionCode + ")"
            } catch (_: PackageManager.NameNotFoundException) {
                "未安装"
            } catch (_: Exception) {
                "读取失败"
            }
        }

        private fun bluetoothStateName(state: Int): String {
            return when (state) {
                BluetoothAdapter.STATE_ON -> "已开启"
                BluetoothAdapter.STATE_OFF -> "已关闭"
                BluetoothAdapter.STATE_TURNING_ON -> "开启中"
                BluetoothAdapter.STATE_TURNING_OFF -> "关闭中"
                else -> "未知($state)"
            }
        }
    }
}
