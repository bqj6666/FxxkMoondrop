package com.fxxkmoondrop.secret.hook

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import com.fxxkmoondrop.secret.DexKitLocator
import com.fxxkmoondrop.secret.DeviceMatcher
import com.fxxkmoondrop.secret.AncProfileLib
import com.fxxkmoondrop.secret.M3Ui
import com.fxxkmoondrop.secret.HookGuard
import com.fxxkmoondrop.secret.HookHelper
import com.fxxkmoondrop.secret.HookIpc
import com.fxxkmoondrop.secret.BatteryStore
import com.fxxkmoondrop.secret.BluetoothMetadataBridge
import com.fxxkmoondrop.secret.DeviceSettingsConfigService
import com.fxxkmoondrop.secret.DeviceSettingsCore
import com.fxxkmoondrop.secret.GaiaBleClient
import android.util.Log
import io.github.libxposed.api.XposedModule
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class FastPairHookEntry {

    /** 【数据对接接口】本模块不内置任何模拟/占位数据。真实数据由外部注入，两条通道：
     * 1. 【推荐·跨进程】ACTION_TRIGGER 广播（device_name/battery_left/battery_right/icon_path）
     * 2. 【同进程】setDataProvider(FastPairDataProvider) 注入数据源 */
    interface FastPairDataProvider {
        /** 设备显示名称；返回 null 表示未知（ACL 回退蓝牙真实名 / TRIGGER 跳过弹窗） */
        fun getDeviceName(): String?

        /** 左耳电量 0-100；返回 -1 表示未知（不显示电量行） */
        fun getBatteryLeft(): Int

        /** 右耳电量 0-100；返回 -1 表示未知（不显示电量行） */
        fun getBatteryRight(): Int

        /** 弹窗图标 PNG 字节；返回 null 使用默认图标（文件优先，其次代码绘制） */
        fun getIconBytes(): ByteArray?
    }

    fun onGmsLoaded(module: XposedModule, cl: ClassLoader) {
        sGmsCl = cl
        sModule = module
        xlog("GMS loaded, classLoader=" + cl)

        // Hearable Controls（GFPS 消息组 0x08）官方链路基座：
        // 捕获官方 ANC 子模块实例 + 只对目标设备放开 Fast Pair 缓存门禁。
        // 失败只降级、不影响既有弹窗/图标链路。
        try {
            // 第 3 项：官方集成开关（设置里可关；默认开）
            if (readFeatureToggle(cl, "feat_official_panel")) {
                HearableControlHook.install(module, cl)
            } else {
                Log.d(TAG, "[FastPairHook] HearableControlHook disabled by setting")
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] HearableControlHook.install failed: " + t)
        }

        try {
            hookBluetoothDeviceSetMetadata(module, cl)
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] hookBluetoothDeviceSetMetadata failed: " + t)
        }

        // alpha1.14fix4: 拿模块自身 context（读取内置默认图标 assets）
        try {
            val app = HookHelper.callStaticMethod(
                    Class.forName("android.app.ActivityThread"), "currentApplication")
            if (app is Context) {
                sModCtx = app.createPackageContext("com.fxxkmoondrop.secret",
                        Context.CONTEXT_IGNORE_SECURITY)
                Log.d(TAG, "[FastPairHook] mod ctx ready: " + sModCtx)
                // alpha2.52: GMS 进程侧也恢复指纹探测的学习/拒绝名单，
                // 使「服务发现确认过的型号」在本进程同样放行（与 HeadsetDetectService 同源 prefs）
                DeviceMatcher.loadPersisted(sModCtx)
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] mod ctx init fail: " + t)
        }

        // 1. 注册广播接收器：手动触发 + 蓝牙连接自动触发
        try {
            registerReceiverWhenReady(cl)
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] register receiver failed: " + t)
        }

        // 2. hook dtes.f：真实配对弹窗 UI 设置时改写设备名
        try {
            val dtesClass = DexKitLocator.resolveOrFallback(cl, DexKitLocator.DTES, "dtes")
            val m = dtesClass.getDeclaredMethod("f", Context::class.java,
                    Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            module.hook(m).intercept { chain ->
                try {
                    val dtok = HookHelper.getObjectField(chain.thisObject, "c")
                    if (dtok != null && shouldTouchSheet(dtok)) {
                        val name = sDataProvider?.getDeviceName()
                        if (!name.isNullOrEmpty()) {
                            HookHelper.setObjectField(dtok, "l", name)
                            HookHelper.setObjectField(dtok, "i", name)
                            Log.d(TAG, "[FastPairHook] (dtes.f) set name -> " + name)
                        }
                    }
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] dtes.f hook err: " + t)
                }
                chain.proceed()
            }
            Log.d(TAG, "[FastPairHook] dtes.f hooked")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] hook dtes.f failed: " + t)
        }

        // 3. hook dthi.O(ImageView, dtok)：弹窗图片注入（原图为 dtok.h 字节，为空时替换）
        try {
            val dthiClass = DexKitLocator.resolveOrFallback(cl, DexKitLocator.DTHI, "dthi")
            val dtokClass = DexKitLocator.resolveDtokClassFallback(cl, "dtok")
            val m = dthiClass.getDeclaredMethod("O", ImageView::class.java, dtokClass)
            module.hook(m).intercept { chain ->
                chain.proceed()
                try {
                    val iv = chain.args[0] as? ImageView ?: return@intercept HookGuard.nullSafe(chain)
                    if (!shouldTouchSheet(chain.args.getOrNull(1))) {
                        return@intercept HookGuard.nullSafe(chain)
                    }
                    val bmp = loadOrDrawIcon() ?: return@intercept HookGuard.nullSafe(chain)
                    iv.setImageBitmap(bmp)
                    Log.d(TAG, "[FastPairHook] (dthi.O) icon injected")
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] dthi.O icon inject fail: " + t)
                }
            }
            Log.d(TAG, "[FastPairHook] dthi.O hooked")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] hook dthi.O failed: " + t)
        }

        // 4. hook dthi.q(ImageView, dtok, boolean)：HalfSheetModuleFragment 图片渲染主入口
        try {
            val dthiClass = DexKitLocator.resolveOrFallback(cl, DexKitLocator.DTHI, "dthi")
            val dtokClass = DexKitLocator.resolveDtokClassFallback(cl, "dtok")
            val m = dthiClass.getDeclaredMethod("q", ImageView::class.java, dtokClass,
                    Boolean::class.javaPrimitiveType)
            module.hook(m).intercept { chain ->
                chain.proceed()
                try {
                    val iv = chain.args[0] as? ImageView ?: return@intercept HookGuard.nullSafe(chain)
                    if (!shouldTouchSheet(chain.args.getOrNull(1))) {
                        return@intercept HookGuard.nullSafe(chain)
                    }
                    val bmp = loadOrDrawIcon() ?: return@intercept HookGuard.nullSafe(chain)
                    iv.setImageBitmap(bmp)
                    Log.d(TAG, "[FastPairHook] (dthi.q) icon injected")
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] dthi.q icon inject fail: " + t)
                }
            }
            Log.d(TAG, "[FastPairHook] dthi.q hooked")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] hook dthi.q failed: " + t)
        }

        // 5. hook 框架层 Activity.onResume：HalfSheet 弹窗出现时注入图标
        try {
            val m = android.app.Activity::class.java.getDeclaredMethod("onResume")
            module.hook(m).intercept { chain ->
                chain.proceed()
                try {
                    val act = chain.thisObject as? android.app.Activity ?: return@intercept HookGuard.nullSafe(chain)
                    val cname = act.javaClass.name
                    if (!cname.contains("HalfSheet")) {
                        Log.d(TAG, "[FastPairHook] onResume seen: " + cname + " (not HalfSheet, skip)")
                        return@intercept HookGuard.nullSafe(chain)
                    }
                    Log.d(TAG, "[FastPairHook] HalfSheet MATCH onResume: " + cname)
                    // 3.2.1: 归属判定 —— 只介入「本模块自己拉起的」弹窗。
                    // Google 给真正支持 Fast Pair 的耳机（Pixel Buds / Sony 等）弹的原生卡片
                    // 用的是同一个 HalfSheetActivity；此前只判类名就把别人的卡片当成自己的，
                    // 会覆盖图标 / 电量、塞入降噪按钮，甚至短路人家的「连接」按钮。
                    if (!isOurSheetActivity(act)) {
                        Log.d(TAG, "[FastPairHook] HalfSheet 非本模块弹窗，不介入: " + cname)
                        return@intercept HookGuard.nullSafe(chain)
                    }
                    if (act !== sHalfSheetActivity) {
                        sHalfSheetActivity = act
                        Log.d(TAG, "[FastPairHook] HalfSheet 已认领为本模块弹窗: " + cname)
                    }
                                // 从 Intent 同步模拟电量与设备名（渲染进程与触发进程静态字段不共享）
                                try {
                                    val it = act.intent
                                    if (it != null) {
                                        val dn = it.getStringExtra(EXTRA_DEVICE_NAME)
                                        if (!dn.isNullOrEmpty()) sLastDeviceName = dn
                                        val bl = it.getIntExtra(EXTRA_BATTERY_LEFT, -1)
                                        val br = it.getIntExtra(EXTRA_BATTERY_RIGHT, -1)
                                        // alpha2.26.6: 无条件覆盖（含 -1），防止上次弹窗(如模拟连接 86/72)
                                        // 的渲染进程静态字段残留，导致真实弹窗显示旧模拟电量
                                        if (it.hasExtra(EXTRA_BATTERY_LEFT)) sBatteryLeft = bl
                                        if (it.hasExtra(EXTRA_BATTERY_RIGHT)) sBatteryRight = br
                                        Log.d(TAG, "[FastPairHook] battery from intent: L=" + sBatteryLeft + " R=" + sBatteryRight + " name=" + sLastDeviceName)
                                    }
                                } catch (t: Throwable) {
                                    Log.d(TAG, "[FastPairHook] intent battery fail: " + t)
                                }
                                Log.d(TAG, "[FastPairHook] HalfSheet onResume: " + cname)
                                Handler(Looper.getMainLooper()).postDelayed({
                                    try {
                                        injectIconOverlay(act)
                                        injectBatteryOverlay(act)
                                        injectModeButtons(act)
                                        injectSettingsButton(act)
                                        // alpha1.20: 已知模式立即高亮 + 向应用请求当前模式
                                        if (sLastMode >= 0) applyModeHighlight(sLastMode)
                                        sendModeRequest()
                                    } catch (t: Throwable) {
                                        Log.d(TAG, "[FastPairHook] inject fail: " + t)
                                    }
                                }, 400)
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] onResume inject fail: " + t)
                }
            }
            Log.d(TAG, "[FastPairHook] Activity.onResume hooked")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] hook Activity.onResume failed: " + t)
        }

        // 5.5. hook 框架层 Activity.onDestroy：HalfSheet 弹窗关闭时通知应用
        try {
            val m = android.app.Activity::class.java.getDeclaredMethod("onDestroy")
            module.hook(m).intercept { chain ->
                chain.proceed()
                try {
                    val act = chain.thisObject as? android.app.Activity ?: return@intercept HookGuard.nullSafe(chain)
                    if (act === sBatteryOverlayActivity) sBatteryOverlayActivity = null
                    if (!act.javaClass.name.contains("HalfSheet")) return@intercept HookGuard.nullSafe(chain)
                    if (act !== sHalfSheetActivity) return@intercept HookGuard.nullSafe(chain)
                    sHalfSheetActivity = null
                    // alpha2.41.6: 用户关闭弹窗后把最近显示时间刷新，让 postShow 的 12s 防重窗口生效，
                    // 并随广播带出设备名，供应用侧 PopupGate.markUserClosed 登记（本连接不再自动重弹）
                    sLastShowMs = System.currentTimeMillis()
                    val closedName = resolveSheetDeviceName(
                        act.intent?.getStringExtra(EXTRA_DEVICE_NAME),
                        sLastDeviceName
                    )
                    val ctx = sAppContext
                    if (ctx != null) {
                        val i = Intent(ACTION_FP_SHEET_CLOSED)
                        i.putExtra(EXTRA_DEVICE_NAME, closedName)
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        HookIpc.sendToApp(ctx, i)
                        Log.d(TAG, "[FastPairHook] half sheet closed -> sim restore signal name=" + closedName)
                    }
                    null
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] onDestroy hook fail: " + t)
                }
            }
            Log.d(TAG, "[FastPairHook] Activity.onDestroy hooked")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] hook Activity.onDestroy failed: " + t)
        }

        // 6. hook View.performClick：捕捉 central_btn（连接按钮）点击 -> 接管连接流程
        try {
            val m = android.view.View::class.java.getDeclaredMethod("performClick")
            module.hook(m).intercept { chain ->
                try {
                    val v = chain.thisObject as? android.view.View ?: return@intercept chain.proceed()
                    val ctx = v.context ?: return@intercept chain.proceed()
                    if (sCentralBtnId == 0) {
                        sCentralBtnId = ctx.resources.getIdentifier("central_btn", "id", PKG_GMS)
                        Log.d(TAG, "[FastPairHook] central_btn id resolved: " + sCentralBtnId)
                    }
                    if (sCentralBtnId != 0 && v.id == sCentralBtnId) {
                        // 3.2.1: 归属判定 —— 别吞掉 Google 原生卡片的「连接」按钮。
                        // 只有点击的视图确实长在本模块弹窗的窗口里才接管；否则原样放行，
                        // 让 Sony / Pixel Buds 这些真正支持 Fast Pair 的耳机走官方配对流程。
                        val sheetAct = sHalfSheetActivity
                        if (sheetAct == null || sheetAct.isFinishing ||
                                !isOurSheetActivity(sheetAct)) {
                            Log.d(TAG, "[FastPairHook] central_btn 非本模块弹窗，放行原生点击")
                            return@intercept chain.proceed()
                        }
                        val decor = try { sheetAct.window?.decorView } catch (_: Throwable) { null }
                        if (decor == null || v.rootView !== decor) {
                            Log.d(TAG, "[FastPairHook] central_btn 不在本模块弹窗窗口内，放行原生点击")
                            return@intercept chain.proceed()
                        }
                        Log.d(TAG, "[FastPairHook] central_btn click intercepted -> fake connect")
                        showConnectingUi()
                        startFakeConnectSequence()
                        return@intercept true  // short-circuit: don't call original
                    }
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] performClick hook err: " + t)
                }
                chain.proceed()
            }
            Log.d(TAG, "[FastPairHook] View.performClick hooked")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] hook View.performClick failed: " + t)
        }
    }

    /** 在弹窗 DecorView 上叠加自定义图标（标题与按钮之间的中央区域） */
    /** alpha2.38.4: 跨窗口屏幕绝对坐标定位。底部弹窗是独立 window，
     *  用 getLocationOnScreen 得到与窗口无关的真实屏幕像素，避免混用 decor/弹窗两个坐标系。 */
    private fun screenXY(v: android.view.View): IntArray {
        val loc = IntArray(2); v.getLocationOnScreen(loc); return loc
    }
    /** 轮询等待 ref 完成布局后执行 place 回调；回调内负责 show 与二次校验 */
    private fun schedulePlace(
        handler: android.os.Handler, view: android.view.View, decor: android.view.View,
        refId: Int, retries: Int, delayMs: Long,
        place: (android.view.View, android.view.View) -> Unit
    ) {
        handler.postDelayed({
            try {
                val ref = if (refId != 0) decor.findViewById<android.view.View>(refId) else null
                if (ref != null && ref.width > 0 && ref.height > 0) {
                    val rLoc = screenXY(ref)
                    if (rLoc[1] > 0) { place(view, ref); return@postDelayed }
                }
                if (retries > 0) schedulePlace(handler, view, decor, refId, retries - 1, delayMs, place)
            } catch (_: Throwable) { }
        }, delayMs)
    }

    /**
     * 弹窗是否属于本模块。
     *
     * **主判据走 Intent 标记**：弹窗渲染发生在 GMS 的**另一个进程**里（触发进程 startActivity、
     * 渲染进程跑 onResume），静态字段跨不了进程 —— 电量 extra 正是因此才经 Intent 传递，
     * 归属标志同理。自绘弹窗由本模块自己构造 Intent 并打上 [EXTRA_OUR_SHEET]；
     * Google 给真正支持 Fast Pair 的耳机（Pixel Buds / Sony 等）弹的原生卡片没有该标记。
     *
     * 实例相等与启动时间窗只作同进程场景的兜底，跨进程时它们天然为假、不会误放行。
     */
    private fun isOurSheetActivity(a: android.app.Activity?): Boolean {
        if (a == null) return false
        val it = try { a.intent } catch (_: Throwable) { null }

        // ① 权威判据：本模块自己 startActivity 时打的归属标记。
        //    Intent 是 Parcelable，跨进程会完整传递 —— 这正是当初引入它的原因
        //    （弹窗渲染在 GMS 的另一个进程，静态字段跨不了进程）。
        if (it?.getBooleanExtra(EXTRA_OUR_SHEET, false) == true) return true

        // ② 同进程场景：已认领过的那个实例（赋值前必已通过本判定，故安全）。
        if (a === sHalfSheetActivity && !a.isFinishing) return true

        // ③ 启动时间窗兜底。
        //
        // ⚠️ 3.3.2 修复「影响其他品牌耳机连接」：
        //
        // 此前这一级只判「距本模块上次拉起弹窗 < 8s」，**没有任何正向证据**。
        // 而 Google 给真正支持 Fast Pair 的耳机（Sony / Pixel Buds / Nothing）
        // 弹的原生卡片用的是**同一个** HalfSheetActivity。只要用户在这 8 秒窗口内
        // 触发原生配对，那张卡片就会被误认成我们的：
        //   · onResume    -> injectIconOverlay() 覆盖人家图标、同步我们的电量
        //   · central_btn -> 被短路成假连接，**直接干扰对方耳机正常配对/连接**
        //
        // 原注释其实自陈了这一点（「避免 Google 原生卡片恰好在此窗口内出现时被误认领」），
        // 但那靠的是「窗口够短」的概率防护，不是保证。产品要求是
        // 「对其他耳机零影响」，所以这里补上正向证据：
        //
        //   本模块构造的 Intent 一定会带电量 extra（真卡片不会）。
        //   Intent 读不到、或没有该 extra -> 无法证明是自己的弹窗 -> 不认领。
        //
        // 代价：极少数「Intent 可取但 EXTRA_OUR_SHEET 缺失」的异常路径不再被兜底。
        // 取舍明确 —— 宁可漏认领自己的弹窗，也不误伤别人的耳机。
        val hasOurIntentTrace = try {
            it?.hasExtra(EXTRA_BATTERY_LEFT) == true
        } catch (_: Throwable) { false }
        if (!hasOurIntentTrace) {
            Log.d(TAG, "[FastPairHook] 时间窗内但无本模块 Intent 痕迹，"
                    + "不认领（防误伤其他品牌卡片）")
            return false
        }
        val t = sOurSheetLaunchAt
        return t > 0 && System.currentTimeMillis() - t < OUR_SHEET_WINDOW_MS
    }

    /**
     * 渲染回调（`dtes.f` / `dthi.O` / `dthi.q`）的归属判定：只认**卡片里的设备名**。
     *
     * 这几个回调发生在 onResume 之前，且在渲染进程里拿不到触发进程的静态字段，
     * 所以用卡片数据里的设备名作判据：名字是本模块支持的耳机才动手，
     * 其余（Sony / Pixel Buds / Nothing 等）一律不碰。
     */
    private fun shouldTouchSheet(dtok: Any?): Boolean {
        val n = try { HookHelper.getObjectField(dtok, "l") as? String } catch (_: Throwable) { null }
        if (n.isNullOrEmpty()) {
            Log.d(TAG, "[FastPairHook] 弹窗设备名缺失，跳过注入")
            return false
        }
        if (!DeviceMatcher.isMoondrop(n)) {
            Log.d(TAG, "[FastPairHook] 弹窗设备名非本模块支持，跳过注入: " + n)
            return false
        }
        return true
    }

    private fun injectIconOverlay(act: android.app.Activity) {
        try {
            val decor = act.window.decorView
            if (decor.findViewWithTag<android.view.View>("fxxk_quickpair_icon") != null) return
            val bmp = loadOrDrawIcon() ?: return
            val prof = resolveScreenProfile(act)
            val iv = ImageView(act)
            iv.setImageBitmap(bmp)
            iv.tag = "fxxk_quickpair_icon"
            // alpha2.41.8: 先按档位放置，加视图后轮询等待 subhead 完成布局，
            // 再把图标 top 压到电量文字(subhead)下方；修复 Poco F6 / Android 17 遮挡电量问题。
            val size = prof.iconSizePx
            val lp = android.widget.FrameLayout.LayoutParams(size, size)
            lp.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            lp.topMargin = prof.iconTopPx
            (decor as android.view.ViewGroup).addView(iv, lp)
            Log.d(TAG, "[FastPairHook] icon overlay added (profile=" + prof.tag + " size=" + size + " top=" + lp.topMargin + ")")
            scheduleAvoidSubhead(act, decor, iv, prof.iconTopPx, prof.iconTitleGapPx, 0)
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] icon overlay fail: " + t)
        }
    }

    /** alpha2.41.8: 轮询等待 subhead 布局完成后，把图标 top 压到 subhead 底部下方，避免遮挡电量文字。
     *  最多重试 20 次 * 50ms（约 1s）；每轮记录 subhead 状态，便于远程定位（Poco F6 / Android 17）。 */
    private fun scheduleAvoidSubhead(act: android.app.Activity, decor: android.view.View,
                                     iv: ImageView, baseTop: Int, gap: Int, attempt: Int) {
        try {
            val subId = act.resources.getIdentifier("subhead", "id", PKG_GMS)
            val sub = if (subId != 0) decor.findViewById<android.view.View>(subId) else null
            if (sub != null && sub.visibility == android.view.View.VISIBLE && sub.width > 0 && sub.height > 0) {
                val dLoc = screenXY(decor)
                val sLoc = screenXY(sub)
                val subTop = sLoc[1] - dLoc[1]
                val subBottom = subTop + sub.height
                var top = baseTop
                val avoidTop = subBottom + gap
                if (avoidTop > top) top = avoidTop
                val lp = iv.layoutParams as? android.widget.FrameLayout.LayoutParams
                if (lp != null && lp.topMargin != top) {
                    lp.topMargin = top
                    iv.layoutParams = lp
                    iv.requestLayout()
                }
                Log.d(TAG, "[FastPairHook] icon avoid subhead: subId=" + subId + " subTop=" + subTop
                        + " subBottom=" + subBottom + " gap=" + gap + " baseTop=" + baseTop + " finalTop=" + top)
                return
            }
            Log.d(TAG, "[FastPairHook] avoid subhead wait#" + attempt + ": subId=" + subId + " found=" + (sub != null)
                    + (if (sub != null) " w=" + sub.width + " h=" + sub.height + " vis=" + sub.visibility else ""))
            if (attempt < 20) {
                iv.postDelayed({
                    if (iv.parent != null) scheduleAvoidSubhead(act, decor, iv, baseTop, gap, attempt + 1)
                }, 50)
            } else {
                Log.d(TAG, "[FastPairHook] avoid subhead give up after " + attempt + " attempts")
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] avoid subhead fail: " + t)
        }
    }

    /** 递归遍历视图树：给无 drawable 的 ImageView 注入自定义图标 */
    private fun injectIconIntoTree(root: android.view.View?) {
        if (root == null) return
        if (root is ImageView) {
            val iv = root
            if (iv.drawable == null) {
                val bmp = loadOrDrawIcon()
                if (bmp != null) {
                    iv.setImageBitmap(bmp)
                    // alpha1.14fix6: 放大 ImageView 布局尺寸 1.4x（仅正值，不动 wrap/match）
                    try {
                        iv.scaleType = ImageView.ScaleType.FIT_CENTER
                        val lp = iv.layoutParams
                        if (lp != null) {
                            if (lp.width > 0) lp.width = Math.round(lp.width * 1.4f)
                            if (lp.height > 0) lp.height = Math.round(lp.height * 1.4f)
                            iv.layoutParams = lp
                            iv.requestLayout()
                        }
                    } catch (t: Throwable) {
                        Log.d(TAG, "[FastPairHook] icon resize fail: " + t)
                    }
                    Log.d(TAG, "[FastPairHook] tree icon injected into " + iv.id)
                }
            }
        }
        if (root is android.view.ViewGroup) {
            val vg = root
            for (i in 0 until vg.childCount) {
                injectIconIntoTree(vg.getChildAt(i))
            }
        }
    }

    // ==================== 图标 ====================

    /** 加载自定义图标：优先 ContentProvider（无需 Root），其次 GMS 老路径，最后内置默认图 */
    private fun loadOrDrawIcon(): Bitmap? {
        // 3.0.5: 先试 Provider（应用内 filesDir，用户改图后无需 Root 即可生效）
        try {
            val bytes = readIconFromProvider()
            if (bytes != null && bytes.isNotEmpty()) {
                val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (b != null) {
                    Log.d(TAG, "[FastPairHook] icon from provider: " + bytes.size + "B")
                    return b
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] icon provider decode fail: " + t)
        }
        try {
            val f = File(ICON_PATH)
            if (f.exists() && f.length() > 0) {
                val b = BitmapFactory.decodeFile(f.absolutePath)
                if (b != null) {
                    Log.d(TAG, "[FastPairHook] icon from file: " + f.length() + "B")
                    return b
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] icon file load fail: " + t)
        }

        // alpha1.14fix4: 软件自带默认图标（打包在模块 APK assets/ga2_icon.png）
        try {
            var ctx = sModCtx
            if (ctx == null) {
                val app = HookHelper.callStaticMethod(
                        Class.forName("android.app.ActivityThread"), "currentApplication")
                if (app is Context) {
                    ctx = app.createPackageContext("com.fxxkmoondrop.secret",
                            Context.CONTEXT_IGNORE_SECURITY)
                    sModCtx = ctx
                }
            }
            if (ctx != null) {
                val input = ctx.assets.open(MOD_ASSET_ICON)
                try {
                    val b = BitmapFactory.decodeStream(input)
                    if (b != null) {
                        Log.d(TAG, "[FastPairHook] icon from builtin asset")
                        return b
                    }
                } finally {
                    input.close()
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] builtin asset load fail: " + t)
        }
        return drawDefaultIcon()
    }

    /** Moondrop 风格默认图标：深蓝紫渐变圆 + 品红环 + 白 M */
    private fun drawDefaultIcon(): Bitmap {
        val s = 512
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, s.toFloat(), s.toFloat(),
                0xFF0F2E5E.toInt(), 0xFF1A1A2E.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG)
        ring.style = Paint.Style.STROKE
        ring.strokeWidth = 28f
        ring.color = 0xFFE94560.toInt()
        c.drawCircle(s / 2f, s / 2f, s / 2f - 20f, ring)
        val t = Paint(Paint.ANTI_ALIAS_FLAG)
        t.color = 0xFFFFFFFF.toInt()
        t.textSize = 280f
        t.typeface = Typeface.DEFAULT_BOLD
        t.textAlign = Paint.Align.CENTER
        c.drawText("M", s / 2f, s / 2f + 100f, t)
        return bmp
    }

    /** alpha2.27: 电量显示——支持部分显示 + 系统电量兜底 + GAIA 回包后自动刷新 */
    /** alpha2.38.7: 电量文字恢复写进 GMS 的 subhead（耳机名的副标题）。
     *  alpha2.38.5 误改成自绘 overlay + 硬编码 batteryTopPx=1080，导致电量跑到屏幕中央、还加了圆角背景。
     *  恢复 subhead 方案：位置由 GMS 布局决定（天然在耳机名下方、图标上方），样式沿用系统原生，无自绘背景。
     *  不再散落硬编码坐标；仅当 subhead 缺失时的回退自绘位置从 PopupProfile 读，不写死。 */
    private fun injectBatteryOverlay(act: android.app.Activity) {
        val zh = langZh(act)
        try {
            sBatteryOverlayActivity = act
            val mac = GaiaBleClient.getInstance().deviceAddress
            var l = sBatteryLeft
            var r = sBatteryRight
            var sys = sBatterySysLevel
            if (l < 0 && mac != null) l = BatteryStore.getGaiaLeft(mac)
            if (r < 0 && mac != null) r = BatteryStore.getGaiaRight(mac)
            if (sys < 0 && mac != null) sys = BatteryStore.get(mac)
            val text: String = when {
                l > 0 && r > 0 -> if (zh) "左耳 " + l + "%  ·  右耳 " + r + "%" else "L " + l + "%  ·  R " + r + "%"
                l > 0 -> if (zh) "左耳 " + l + "%  ·  右耳 未连接" else "L " + l + "%  ·  R Not connected"
                r > 0 -> if (zh) "左耳 未连接  ·  右耳 " + r + "%" else "L Not connected  ·  R " + r + "%"
                sys > 0 -> if (zh) "耳机电量 " + sys + "%" else "Battery " + sys + "%"
                else -> if (zh) "耳机电量 --%" else "Battery --%"
            }
            val decor = act.window.decorView
            val subId = act.resources.getIdentifier("subhead", "id", PKG_GMS)
            val sub = if (subId != 0) decor.findViewById<android.view.View>(subId) else null
            if (sub is android.widget.TextView) {
                sub.text = text
                sub.visibility = android.view.View.VISIBLE
                Log.d(TAG, "[FastPairHook] battery on subhead: " + text)
            } else {
                // subhead 缺失时兜底自绘；位置读 PopupProfile（不硬编码）
                val prof = resolveScreenProfile(act)
                var tv = decor.findViewWithTag<android.widget.TextView>("fxxk_batt_tv")
                if (tv == null) {
                    tv = android.widget.TextView(act)
                    tv.tag = "fxxk_batt_tv"
                    tv.gravity = android.view.Gravity.CENTER
                    tv.textSize = 14f
                    tv.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    val lp = android.widget.FrameLayout.LayoutParams(
                            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT)
                    lp.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
                    lp.topMargin = prof.batteryTopPx
                    (decor as android.view.ViewGroup).addView(tv, lp)
                }
                tv.text = text
                tv.setTextColor(0xFFFFFFFF.toInt())
                tv.visibility = android.view.View.VISIBLE
                Log.d(TAG, "[FastPairHook] battery overlay fallback: " + text + " top=" + prof.batteryTopPx)
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] battery overlay fail: " + t)
        }
    }

    fun refreshBatteryOverlay(left: Int, right: Int) {
        val act = sBatteryOverlayActivity ?: return
        if (left >= 0) sBatteryLeft = left
        if (right >= 0) sBatteryRight = right
        if (act.isFinishing || act.isDestroyed) return
        Handler(Looper.getMainLooper()).post {
            try {
                if (sBatteryOverlayActivity === act && !act.isFinishing && !act.isDestroyed) {
                    injectBatteryOverlay(act)
                }
            } catch (_: Throwable) { }
        }
    }

    /** alpha2.27: 系统蓝牙电量广播更新、由广播接收器调用） */
    fun setSystemBattery(level: Int) {
        sBatterySysLevel = level
        val act = sBatteryOverlayActivity ?: return
        if (act.isFinishing || act.isDestroyed) return
        Handler(Looper.getMainLooper()).post {
            try {
                if (sBatteryOverlayActivity === act && !act.isFinishing && !act.isDestroyed) {
                    injectBatteryOverlay(act)
                }
            } catch (_: Throwable) { }
        }
    }

    /** 点击连接后自绘"正在连接"状态：subhead 文字 + 隐藏按钮 + 底部载条 */
    private fun showConnectingUi() {
        try {
            val act = sHalfSheetActivity ?: return
            val zh = langZh(act)
            Handler(Looper.getMainLooper()).post {
                try {
                    val decor = act.window.decorView
                    // subhead 显示"正在连接…"
                    val subId = act.resources.getIdentifier("subhead", "id", PKG_GMS)
                    val sub = if (subId != 0) decor.findViewById<android.view.View>(subId) else null
                    if (sub is android.widget.TextView) {
                        sub.text = if (zh) "正在连接…" else "Connecting…"
                        sub.visibility = android.view.View.VISIBLE
                    }
                    // v0.7: 连接中 -> 按钮禁用（原生置灰样式），不再自绘转圈
                    val btn = if (sCentralBtnId != 0) decor.findViewById<android.view.View>(sCentralBtnId) else null
                    if (btn != null) btn.isEnabled = false
                    Log.d(TAG, "[FastPairHook] connecting ui shown")
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] connecting ui fail: " + t)
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] showConnectingUi fail: " + t)
        }
    }

    /** 点击"确定"后的 UI 连接流程：等待 CONNECT_DELAY_MS -> 关闭弹窗 -> 发 ACTION_CONNECTED */
    private fun startFakeConnectSequence() {
        val act = sHalfSheetActivity
        val devName = resolveSheetDeviceName(
            act?.intent?.getStringExtra(EXTRA_DEVICE_NAME),
            sLastDeviceName
        )
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                if (act != null && !act.isFinishing) {
                    act.finish()
                    Log.d(TAG, "[FastPairHook] fake connect: half sheet finished")
                }
                val i = Intent(ACTION_CONNECTED)
                i.putExtra(EXTRA_DEVICE_NAME, devName)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ctx = sAppContext
                if (ctx != null) {
                    HookIpc.sendToApp(ctx, i)
                    Log.d(TAG, "[FastPairHook] CONNECTED broadcast sent, name=" + devName)
                }
            } catch (t: Throwable) {
                Log.d(TAG, "[FastPairHook] fake connect fail: " + t)
            }
        }, CONNECT_DELAY_MS)
    }

    // ==================== 三模式按钮（v0.8） ====================

    /** v1.0: 三模式按钮点击 -> 广播给 FxxkMoondrop 应用（MODE_CHANGED, extra mode=0关闭/1降噪/2透传） */
    private fun sendModeChanged(mode: Int) {
        try {
            val ctx = sAppContext
            if (ctx == null) {
                Log.d(TAG, "[FastPairHook] MODE_CHANGED skip: no app context")
                return
            }
            val i = Intent(ACTION_MODE_CHANGED)
            i.putExtra(EXTRA_MODE, mode)
            HookIpc.sendToApp(ctx, i)
            Log.d(TAG, "[FastPairHook] MODE_CHANGED sent, mode=" + mode)
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] MODE_CHANGED fail: " + t)
        }
    }

    /** alpha1.20: 向应用广播请求当前降噪模式（应用回发 MODE_STATE 驱动高亮） */
    private fun sendModeRequest() {
        try {
            val ctx = sAppContext
            if (ctx == null) {
                Log.d(TAG, "[FastPairHook] MODE_REQUEST skip: no app context")
                return
            }
            val i = Intent(ACTION_MODE_REQUEST)
            i.setPackage(PKG_APP)
            HookIpc.sendToApp(ctx, i)
            Log.d(TAG, "[FastPairHook] MODE_REQUEST sent")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] MODE_REQUEST fail: " + t)
        }
    }

    /** 档位按钮的底：方形=corners 12dp 的圆角方块，圆形=oval。直接返回新 drawable，不共享状态。 */
    private fun shapeBg(density: Float, color: Int, square: Boolean): android.graphics.drawable.GradientDrawable =
            android.graphics.drawable.GradientDrawable().apply {
                shape = if (square) android.graphics.drawable.GradientDrawable.RECTANGLE
                        else android.graphics.drawable.GradientDrawable.OVAL
                cornerRadius = if (square) 12f * density else 0f
                setColor(color)
            }

    /** alpha1.20: 把弹窗三按钮中对应 mode 的按钮置为高亮（其余恢复默认） */
    private fun applyModeHighlight(mode: Int) {
        try {
            val act = sHalfSheetActivity ?: return
            val decor = act.window.decorView
            for (m in 0..6) {
                val holder = decor.findViewWithTag<android.view.View>("fxxk_mode_btn_" + m) ?: continue
                val bgV = holder.findViewWithTag<android.view.View>("fxxk_mode_bg") ?: holder
                val mp = try { com.fxxkmoondrop.secret.ThemeUtil.Palette(act) } catch (_: Throwable) { null }
                val on = m == mode
                val fill = when {
                    mp == null -> if (on) 0x66FFFFFF else 0x29FFFFFF
                    on -> mp.primary
                    else -> mp.container
                }
                // 形状一律圆形（选中只换颜色）；「按下变方形」由 holder 的 OnTouchListener 负责。
                // 之前是「选中=圆角方形」，与主界面按钮不一致（用户要求统一为：松开圆形、按住方形）。
                bgV.background = shapeBg(act.resources.displayMetrics.density, fill, false)
                holder.isSelected = on
                // alpha2.26.3: 高亮切换淡入动画（避免生硬跳变）
                try {
                    bgV.alpha = 0.4f
                    bgV.animate().alpha(1f).setDuration(160).start()
                } catch (_: Throwable) { }
            }
            Log.d(TAG, "[FastPairHook] mode highlight -> " + mode)
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] mode highlight fail: " + t)
        }
    }

    /** alpha2.22: 按 ANC 能力状态驱动弹窗降噪按钮三态：
     *  0=探测中 -> 禁用一个 mode 按钮(置灰不可点，防误发)
     *  1=有ANC  -> 启用并恢复
     *  2=无ANC/截断 -> 隐藏整条 mode bar（不显示不支持的控件，符合跨机型适配） */
    private fun applyAncAvailability(status: Int) {
        try {
            sAncStatus = status
            val act = sHalfSheetActivity ?: return
            val decor = act.window.decorView
            var bar = decor.findViewWithTag<android.view.View>("fxxk_mode_bar") ?: return
            // 3.0.3: 能力档位集合变化 -> 重建 mode bar。弹窗先出现、能力后到达时（探测约 1.2s 起步），
            // 自适应按钮要能补上，否则「探测完成前开过的弹窗永远少一档」。
            val sig = sUiModes.joinToString(",")
            if (sig != sBarUiModesSig) {
                sBarUiModesSig = sig
                (bar.parent as? android.view.ViewGroup)?.removeView(bar)
                injectModeButtons(act)
                bar = decor.findViewWithTag<android.view.View>("fxxk_mode_bar") ?: return
            }
            // alpha2.26.7: 恢复函数头注释语义——status=2(无ANC/截断) 隐藏整条 mode bar（不显示不支持的控件，跨机型适配）
            if (status == 2) {
                bar.visibility = android.view.View.GONE
                Log.d(TAG, "[FastPairHook] ANC availability -> 2 (no ANC), mode bar hidden")
                return
            }
            bar.visibility = android.view.View.VISIBLE
            val enabled = status == 1
            for (m in 0..4) {
                val holder = decor.findViewWithTag<android.view.View>("fxxk_mode_btn_" + m) ?: continue
                holder.isEnabled = enabled
                holder.alpha = if (enabled) 1f else 0.4f
            }
            Log.d(TAG, "[FastPairHook] ANC availability -> " + status +
                    (if (enabled) " enabled" else " disabled"))
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] applyAncAvailability fail: " + t)
        }
    }

    /** alpha1.20: 高亮圆底：亮色半透明填充 + 白色描边（深色弹窗上醒目） */
    /** 当前选中态对应的「静止圆角半径」（dp）：选中=12（圆角方形），未选中=24（圆形） */
    @Volatile private var sModeIdleRadius = 12f

    /** 形状背景：selected -> 12dp 圆角方形，否则圆形；带圆形涟漪 */
    private fun modeShapeBg(density: Float, color: Int, selected: Boolean,
                            radiusDp: Float): android.graphics.drawable.Drawable {
        val g = android.graphics.drawable.GradientDrawable()
        if (selected) {
            g.shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            g.cornerRadius = radiusDp * density
        } else {
            g.shape = android.graphics.drawable.GradientDrawable.OVAL
        }
        g.setColor(color)
        val mask = android.graphics.drawable.GradientDrawable()
        mask.shape = android.graphics.drawable.GradientDrawable.OVAL
        mask.setColor(0xFFFFFFFF.toInt())
        return android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, mask)
    }

    /** 按压时把自绘背景的圆角从 current 动画到 target（M3 的按压缩角语义） */
    private fun animateModeShape(bgV: android.view.View?, density: Float, targetDp: Float) {
        val rp = bgV?.background as? android.graphics.drawable.RippleDrawable ?: return
        val g = try { rp.getDrawable(0) as? android.graphics.drawable.GradientDrawable } catch (_: Throwable) { null } ?: return
        val from = 24f  // 近似：圆的半径
        val anim = android.animation.ValueAnimator.ofFloat(from, targetDp)
        anim.duration = 120
        anim.interpolator = android.view.animation.DecelerateInterpolator()
        anim.addUpdateListener {
            val v = it.animatedValue as Float
            g.shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            g.cornerRadius = v * density
        }
        anim.start()
    }

    private fun buildModeHighlightBg(act: android.app.Activity): android.graphics.drawable.Drawable {
        try {
            val d = act.resources.displayMetrics.density
            val g = android.graphics.drawable.GradientDrawable()
            g.shape = android.graphics.drawable.GradientDrawable.OVAL
            g.setColor(0x66FFFFFF.toInt())
            g.setStroke((2.5f * d).toInt(), 0xFFFFFFFF.toInt())
            return android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x66FFFFFF.toInt()), g, g)
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] highlight bg fail: " + t)
            return buildCircleRipple(act)
        }
    }

    private fun injectModeButtons(act: android.app.Activity) {
        try {
            val decor = act.window.decorView
            if (decor.findViewWithTag<android.view.View>("fxxk_mode_bar") != null) return
            val zh = langZh(act)
            val bar = android.widget.LinearLayout(act)
            bar.tag = "fxxk_mode_bar"
            bar.orientation = android.widget.LinearLayout.HORIZONTAL
            bar.gravity = android.view.Gravity.CENTER
            var showWind = true
            try {
                val cur = act.applicationContext.contentResolver.query(
                        Uri.parse("content://com.fxxkmoondrop.secret.prefs/show_wind"),
                        null, null, null, null)
                if (cur != null) {
                    try {
                        if (cur.moveToFirst()) {
                            showWind = cur.getInt(cur.getColumnIndexOrThrow("_value")) == 1
                        }
                    } finally { cur.close() }
                }
            } catch (t: Throwable) {
                Log.d(TAG, "[FastPairHook] show_wind provider read fail: " + t)
            }
            // 出场顺序与通知栏、App 主界面同源（[AncProfileLib.ANC_UI_ORDER]）：
            // 降噪 / 关闭 / 透传 打头，自适应、抗风随后。弹窗没有直播档位，跳过。
            // 只描述顺序：抗风仍受「显示抗风档」偏好门控，自适应仍只在设备真支持时出现
            // （sUiModes 来自 App 能力探测的 ui_modes，布丁等 ANC_V2 设备含 4）。
            for (modeId in AncProfileLib.ANC_UI_ORDER) {
                val name = when (modeId) {
                    MODE_OFF -> if (zh) "关闭" else "Off"
                    MODE_ANC -> if (zh) "降噪" else "ANC"
                    MODE_TRANS -> if (zh) "透传" else "Transparency"
                    MODE_WIND -> if (zh) AncProfileLib.ANC_MODE_NAMES[3] else "Wind"
                    MODE_ADAPT -> if (zh) AncProfileLib.ANC_MODE_NAMES_FULL[4] else "Adaptive"
                    else -> continue
                }
                if (modeId == MODE_WIND && !showWind) continue
                if (modeId == MODE_ADAPT && !sUiModes.contains(MODE_ADAPT)) continue
                bar.addView(buildModeItem(act, modeId, name))
            }
            sBarUiModesSig = sUiModes.joinToString(",")
            val prof = resolveScreenProfile(act)
            val d = act.resources.displayMetrics.density
            val lp = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT)
            // alpha2.38.x: 从 Profile 读取集中配置坐标，水平居中，垂直固定 top
            lp.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            lp.topMargin = prof.modeBarTopPx
            lp.leftMargin = 0
            bar.visibility = android.view.View.INVISIBLE
            (decor as android.view.ViewGroup).addView(bar, lp)

            val btnId = act.resources.getIdentifier("central_btn", "id", PKG_GMS)
            if (sCentralBtnId != 0 || btnId != 0) {
                if (btnId != 0) sCentralBtnId = btnId
                val refId = sCentralBtnId
                val mainHandler = Handler(Looper.getMainLooper())
                val placeBar = object : Runnable {
                    private var tries = 0
                    override fun run() {
                        try {
                            if (act.isFinishing || act.isDestroyed || !bar.isAttachedToWindow ||
                                    bar.visibility == android.view.View.GONE || ++tries > 25) return
                            val ref = if (refId != 0) decor.findViewById<android.view.View>(refId) else null
                            if (ref != null && ref.width > 0 && ref.height > 0 && bar.width > 0 && bar.height > 0) {
                                val rLoc = screenXY(ref); val dLoc = screenXY(decor)
                                if (rLoc[1] > 0) {
                                    val gap = (8 * d).toInt()
                                    val settingsTop = rLoc[1] - dLoc[1] - ref.height - gap
                                    val modeBarTop = settingsTop - gap - bar.height
                                    val lp2 = bar.layoutParams as android.widget.FrameLayout.LayoutParams
                                    lp2.topMargin = modeBarTop
                                    bar.layoutParams = lp2
                                    bar.visibility = android.view.View.VISIBLE
                                    Log.d(TAG, "[FastPairHook] mode bar dynamic: top=" + modeBarTop + " barH=" + bar.height)
                                    return
                                }
                            }
                            mainHandler.postDelayed(this, 120)
                        } catch (_: Throwable) { }
                    }
                }
                mainHandler.postDelayed(placeBar, 120)
            } else {
                bar.visibility = android.view.View.VISIBLE
            }

            applyAncAvailability(sAncStatus)
            Log.d(TAG, "[FastPairHook] mode buttons injected (关闭/降噪/透传" +
                    (if (showWind) "/抗风" else "") + ")")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] mode buttons fail: " + t)
        }
    }


    /** alpha2.37: 在确定按钮旁注入"设置"入口 —— 动态定位 central_btn 同行对齐 */
    /** alpha2.38: 在确定按钮旁注入"设置"入口 —— 克隆 central_btn 插入同一父容器，共享布局流与动态取色 */
    /** alpha2.38.3: 设置按钮 —— overlay 到 central_btn 正上方，完全克隆宽高/minHeight/minWidth，上下平行对齐 */
    /**
     * 解析**当前弹窗这张卡片**对应的耳机地址。
     *
     * 优先按弹窗自己的设备名去已配对列表里匹配 —— 一台手机上可能配过多副水月雨，
     * 若只取「第一个水月雨」，弹窗在第二副上时设置键会跳到第一副的详情页。
     * 匹配不到再退回 [resolveMoondropAddress] 的宽松逻辑。
     */
    private fun resolveSheetDeviceAddress(act: android.app.Activity): String? {
        try {
            val name = resolveSheetDeviceName(
                act.intent?.getStringExtra(EXTRA_DEVICE_NAME),
                sLastDeviceName
            )
            if (!name.isNullOrEmpty()) {
                val devs = android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.bondedDevices
                if (devs != null) {
                    for (d in devs) {
                        if (d.name == name && !d.address.isNullOrEmpty()) {
                            Log.d(TAG, "[FastPairHook] sheet device addr by name: " + d.address + " (" + name + ")")
                            return d.address
                        }
                    }
                }
            }
        } catch (_: Throwable) { }
        return resolveMoondropAddress(act)
    }

    /** 动态解析当前 Moondrop 耳机的蓝牙地址（不硬编码）；找不到返回 null。 */
    private fun resolveMoondropAddress(act: android.app.Activity): String? {
        try {
            val ad = BluetoothAdapter.getDefaultAdapter() ?: return null
            val devs = ad.bondedDevices ?: return null
            var firstAddr: String? = null
            for (d in devs) {
                val n = d.name
                val a = d.address
                if (n == null || a == null) continue
                if (DeviceMatcher.isMoondrop(n)) {
                    Log.d(TAG, "[FastPairHook] resolveMoondropAddress hit: " + a + " name=" + n)
                    return a
                }
                if (firstAddr == null && DeviceMatcher.isMoondrop(a)) firstAddr = a
            }
            return firstAddr
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] resolveMoondropAddress fail: " + t)
            return null
        }
    }

    private fun injectSettingsButton(act: android.app.Activity) {
        try {
            val decor = act.window.decorView
            val zh = langZh(act)
            val old = decor.findViewWithTag<android.view.View>("fxxk_settings_btn")
            if (old != null) (decor as android.view.ViewGroup).removeView(old)

            val btnId = act.resources.getIdentifier("central_btn", "id", PKG_GMS)
            val centralBtn = if (btnId != 0) decor.findViewById<android.view.View>(btnId) else null
            if (centralBtn == null) {
                Log.d(TAG, "[FastPairHook] settings btn: central_btn not found, skip")
                return
            }

            val btn: android.widget.TextView = try {
                Class.forName("com.google.android.material.button.MaterialButton")
                    .getConstructor(android.content.Context::class.java)
                    .newInstance(act) as android.widget.TextView
            } catch (_: Throwable) {
                android.widget.TextView(act)
            }
            btn.tag = "fxxk_settings_btn"
            btn.text = if (zh) "设置" else "Settings"
            btn.gravity = android.view.Gravity.CENTER
            btn.isSingleLine = true

            if (centralBtn is android.widget.TextView) {
                btn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, centralBtn.textSize)
                btn.setTextColor(centralBtn.textColors)
                btn.typeface = centralBtn.typeface
                btn.letterSpacing = centralBtn.letterSpacing
                btn.setPadding(centralBtn.paddingLeft,
                        centralBtn.paddingTop,
                        centralBtn.paddingRight,
                        centralBtn.paddingBottom)
                btn.minHeight = centralBtn.minHeight
                btn.minWidth = centralBtn.minWidth
            }
            try {
                val cbBg = centralBtn.background
                val cbTint = centralBtn.backgroundTintList
                val cbTintMode = centralBtn.backgroundTintMode
                if (cbBg != null) btn.background = cbBg.constantState?.newDrawable() ?: cbBg
                if (cbTint != null) btn.backgroundTintList = cbTint
                if (cbTintMode != null) btn.backgroundTintMode = cbTintMode
            } catch (_: Throwable) { }
            try { btn.elevation = centralBtn.elevation } catch (_: Throwable) { }

            btn.setOnClickListener {
                try {
                    val devAddr = resolveSheetDeviceAddress(act)
                    if (devAddr != null) {
                        val argB = android.os.Bundle()
                        argB.putString("device_address", devAddr)
                        val i = android.content.Intent()
                        i.setClassName("com.android.settings",
                                "com.android.settings.Settings\$BluetoothDeviceDetailActivity")
                        i.putExtra(":settings:show_fragment",
                                "com.android.settings.bluetooth.BluetoothDeviceDetailsFragment")
                        i.putExtra(":settings:show_fragment_args", argB)
                        i.putExtra(":settings:show_fragment_as_subsetting", true)
                        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        act.startActivity(i)
                        Log.d(TAG, "[FastPairHook] settings btn -> BT device detail addr=" + devAddr)
                        return@setOnClickListener
                    }
                    Log.d(TAG, "[FastPairHook] settings btn: no Moondrop addr, fallback to MainActivity")
                    val i2 = android.content.Intent()
                    i2.setClassName(PKG_APP, "com.fxxkmoondrop.secret.MainActivity")
                    i2.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    act.startActivity(i2)
                    Log.d(TAG, "[FastPairHook] settings btn -> launch MainActivity (fallback)")
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] settings btn launch fail: " + t)
                }
            }

            val screenW = act.resources.displayMetrics.widthPixels
            val prof = resolveScreenProfile(act)
            val lp = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT)
            lp.gravity = android.view.Gravity.TOP or android.view.Gravity.LEFT
            lp.topMargin = -(2000)
            lp.leftMargin = 0
            btn.visibility = android.view.View.INVISIBLE
            (decor as android.view.ViewGroup).addView(btn, lp)

            if (btnId != 0) sCentralBtnId = btnId
            val handler = Handler(Looper.getMainLooper())
            schedulePlace(handler, btn, decor, sCentralBtnId, 12, 120) { v, ref ->
                val gap = (8 * act.resources.displayMetrics.density).toInt()
                val rLoc = screenXY(ref); val dLoc = screenXY(decor)
                val lp2 = v.layoutParams as android.widget.FrameLayout.LayoutParams
                lp2.width = ref.width
                lp2.height = ref.height
                lp2.leftMargin = (rLoc[0] - dLoc[0])
                lp2.topMargin = (rLoc[1] - dLoc[1] - ref.height - gap)
                lp2.gravity = android.view.Gravity.TOP or android.view.Gravity.LEFT
                v.layoutParams = lp2
                v.visibility = android.view.View.VISIBLE
                Log.d(TAG, "[FastPairHook] settings btn ABOVE: left=" + lp2.leftMargin +
                        " top=" + lp2.topMargin + " w=" + ref.width + " gap=" + gap +
                        " rLoc=" + rLoc[0] + "," + rLoc[1] +
                        " dLoc=" + dLoc[0] + "," + dLoc[1])
            }
            Log.d(TAG, "[FastPairHook] settings btn overlay added (pending)")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] settings button fail: " + t)
        }
    }


    /** 构建单个模式项：Material 风格圆形按钮 + 下方功能小字（克隆 central_btn 样式） */
    private fun buildModeItem(act: android.app.Activity, mode: Int, label: String): android.view.View {
        val d = act.resources.displayMetrics.density
        val prof = resolveScreenProfile(act)
        val item = android.widget.LinearLayout(act)
        item.orientation = android.widget.LinearLayout.VERTICAL
        item.gravity = android.view.Gravity.CENTER_HORIZONTAL
        val holder = android.widget.FrameLayout(act)
        holder.tag = "fxxk_mode_btn_" + mode
        // 自绘背景 + 居中图标：形状（圆 / 圆角方形）由我们自己控制。
        // 不用 MaterialButton —— 它每次状态变化都会重设 shapeAppearance，把选中态的圆角方形盖回圆形。
        val iconPx = (prof.modeItemIconPx * d).toInt()
        val themed = sModCtx?.let {
            android.view.ContextThemeWrapper(it, com.fxxkmoondrop.secret.R.style.Theme_FxxkMoondrop)
        }
        val bctx: android.content.Context = themed ?: act
        val pal = try { com.fxxkmoondrop.secret.ThemeUtil.Palette(bctx) } catch (_: Throwable) { null }
        val bg = android.view.View(act)
        bg.tag = "fxxk_mode_bg"
        // 初始态：圆形（未选中）。形状由 GradientDrawable 持有，任何状态刷新都改不动
        bg.background = shapeBg(d, if (pal != null) pal.container else 0x29FFFFFF, false)
        holder.addView(bg, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        val iv = ImageView(act)
        iv.setImageDrawable(buildModeIcon(act, mode, iconPx))
        iv.isClickable = false
        holder.addView(iv, android.widget.FrameLayout.LayoutParams(iconPx, iconPx,
                android.view.Gravity.CENTER))
        holder.setOnTouchListener { v, e ->
            val bgV = v.findViewWithTag<android.view.View>("fxxk_mode_bg")
            val bgd = bgV?.background as? android.graphics.drawable.GradientDrawable
            val cur = bgd?.color?.defaultColor ?: 0x29FFFFFF
            val dens = v.resources.displayMetrics.density
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    // 按住 = 圆角方形（M3 Expressive 的按压形变）
                    bgV?.background = shapeBg(dens, cur, true)
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start()
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    // 松开回到圆形，颜色不变
                    bgV?.background = shapeBg(dens, cur, false)
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                }
            }
            false
        }
        holder.setOnClickListener {
            Log.d(TAG, "[FastPairHook] mode clicked: " + mode)
            // alpha1.21: 点击立即乐观高亮（应用回发 MODE_STATE 仍会校准）
            sLastMode = mode
            applyModeHighlight(mode)
            sendModeChanged(mode)
        }
        item.addView(holder, android.widget.LinearLayout.LayoutParams((prof.modeItemBtnPx * d).toInt(), (prof.modeItemBtnPx * d).toInt()))
        val tv = android.widget.TextView(act)
        tv.text = label
        applyCentralTextStyle(act, tv)
        tv.gravity = android.view.Gravity.CENTER
        val tl = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT)
        tl.topMargin = (prof.modeItemLabelTopPx * d).toInt()
        item.addView(tv, tl)
        val ilp = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT)
        ilp.leftMargin = (prof.modeItemLabelMarginPx * d).toInt()
        ilp.rightMargin = (prof.modeItemLabelMarginPx * d).toInt()
        item.layoutParams = ilp
        return item
    }

    /** 圆形 Material 底：填充色克隆 central_btn 的 backgroundTintList，ripple 用主题 colorControlHighlight */
    private fun buildCircleRipple(act: android.app.Activity): android.graphics.drawable.Drawable {
        try {
            val btnId = act.resources.getIdentifier("central_btn", "id", PKG_GMS)
            val cv = if (btnId != 0) act.window.decorView.findViewById<android.view.View>(btnId) else null
            val tint = cv?.backgroundTintList
            val fill = tint?.defaultColor ?: 0x29FFFFFF.toInt() // 兜底：半透明白
            Log.d(TAG, "[FastPairHook] circle fill = 0x" + Integer.toHexString(fill) + " (from central tint=" + (tint != null) + ")")
            val content = android.graphics.drawable.GradientDrawable()
            content.shape = android.graphics.drawable.GradientDrawable.OVAL
            content.setColor(fill)
            val typed = android.util.TypedValue()
            var rippleColor = 0x66FFFFFF.toInt()
            if (act.theme.resolveAttribute(android.R.attr.colorControlHighlight, typed, true)) {
                rippleColor = typed.data
            }
            return android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(rippleColor), content, content)
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] circle ripple fail: " + t)
            val gd = android.graphics.drawable.GradientDrawable()
            gd.shape = android.graphics.drawable.GradientDrawable.OVAL
            gd.setColor(0x29FFFFFF.toInt())
            return gd
        }
    }

    /** 小字克隆 central_btn 的文字规格（size/color/typeface/letterSpacing） */
    private fun applyCentralTextStyle(act: android.app.Activity, dst: android.widget.TextView) {
        try {
            val btnId = act.resources.getIdentifier("central_btn", "id", PKG_GMS)
            val v = if (btnId != 0) act.window.decorView.findViewById<android.view.View>(btnId) else null
            if (v is android.widget.TextView) {
                val src = v
                dst.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,
                        src.textSize / act.resources.displayMetrics.scaledDensity)
                dst.setTextColor(src.currentTextColor)
                dst.typeface = src.typeface
                dst.letterSpacing = src.letterSpacing
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] central text style fail: " + t)
        }
    }

    /** Material 图标（24dp，2dp 描边）：颜色克隆 central_btn 前景色；关闭=电源 / 降噪=波浪 / 透传=耳朵 */
    private fun buildModeIcon(act: android.app.Activity, mode: Int, px: Int): android.graphics.drawable.Drawable {
        var iconColor = 0xFFFFFFFF.toInt()
        try {
            val btnId = act.resources.getIdentifier("central_btn", "id", PKG_GMS)
            val v = if (btnId != 0) act.window.decorView.findViewById<android.view.View>(btnId) else null
            if (v is android.widget.TextView) {
                iconColor = v.currentTextColor
            }
        } catch (_: Throwable) { }
        // alpha2.53: 与主界面/设置面板同源 —— 用模块内置 Material Symbols 矢量图标，
        // 取代原先手绘 Canvas 几何（弹窗按钮一直没跟着重绘的根因）。
        // 模块进程读不了自己的 R.drawable，M3Ui.moduleDrawable 内部会走 createPackageContext。
        try {
            val vd = M3Ui.ancModeDrawable(act, mode, px, iconColor)
            if (vd != null) return vd
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] vector mode icon fail: " + t)
        }
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.STROKE
        val density = act.resources.displayMetrics.density
        p.strokeWidth = 2f * density // Material 图标 2dp 描边
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.color = iconColor
        val cx = px / 2f
        val cy = px / 2f
        val ir = px * 0.36f
        when (mode) {
            MODE_OFF -> { // 电源符号
                val rect = android.graphics.RectF(cx - ir, cy - ir, cx + ir, cy + ir)
                c.drawArc(rect, 50f, 260f, false, p)
                c.drawLine(cx, cy - ir * 1.25f, cx, cy - ir * 0.35f, p)
            }
            MODE_ANC -> { // 降噪：三条水平波浪
                for (i in -1..1) {
                    val yy = cy + i * px * 0.16f
                    val wv = android.graphics.Path()
                    wv.moveTo(cx - px * 0.30f, yy)
                    wv.cubicTo(cx - px * 0.10f, yy - px * 0.14f, cx + px * 0.10f, yy + px * 0.14f, cx + px * 0.30f, yy)
                    c.drawPath(wv, p)
                }
            }
            MODE_ADAPT -> { // 自适应：双弧 + 中心点（自动调节语义）
                val rectA = android.graphics.RectF(cx - ir, cy - ir, cx + ir, cy + ir)
                c.drawArc(rectA, 40f, 280f, false, p)
                val irA = ir * 0.55f
                val rectB = android.graphics.RectF(cx - irA, cy - irA, cx + irA, cy + irA)
                c.drawArc(rectB, 40f, 280f, false, p)
                val dotA = Paint(Paint.ANTI_ALIAS_FLAG)
                dotA.style = Paint.Style.FILL
                dotA.color = iconColor
                c.drawCircle(cx, cy, px * 0.06f, dotA)
            }
            MODE_WIND -> { // 抗风：旋风/三弧线
                val rect3 = android.graphics.RectF(cx - ir, cy - ir, cx + ir, cy + ir)
                c.drawArc(rect3, 70f, 220f, false, p)
                val rect4 = android.graphics.RectF(cx - ir*0.7f, cy - ir*0.7f, cx + ir*0.7f, cy + ir*0.7f)
                c.drawArc(rect4, 90f, 200f, false, p)
                val rect5 = android.graphics.RectF(cx - ir*0.4f, cy - ir*0.4f, cx + ir*0.4f, cy + ir*0.4f)
                c.drawArc(rect5, 110f, 180f, false, p)
            }
            MODE_TRANS -> { // 透传：耳朵（双 C 弧 + 耳道圆点）
                val rect = android.graphics.RectF(cx - ir, cy - ir, cx + ir, cy + ir)
                c.drawArc(rect, 60f, 240f, false, p)
                val ir2 = ir * 0.5f
                val rect2 = android.graphics.RectF(cx - ir2, cy - ir2, cx + ir2, cy + ir2)
                c.drawArc(rect2, 90f, 180f, false, p)
                val dot = Paint(Paint.ANTI_ALIAS_FLAG)
                dot.style = Paint.Style.FILL
                dot.color = iconColor
                c.drawCircle(cx + ir * 0.10f, cy + ir * 0.14f, px * 0.05f, dot)
            }
        }
        return android.graphics.drawable.BitmapDrawable(act.resources, bmp)
    }

    // ==================== 广播注册 ====================

    private fun registerReceiverWhenReady(cl: ClassLoader) {
        try {
            val atClass = Class.forName("android.app.ActivityThread", true, cl)
            val at = HookHelper.callStaticMethod(atClass, "currentActivityThread")
            if (at != null) {
                val app = HookHelper.callMethod(at, "getApplication")
                if (app != null) {
                    val ctx = HookHelper.callMethod(app, "getApplicationContext") as Context
                    doRegister(ctx, cl)
                    Log.d(TAG, "[FastPairHook] receiver registered via currentApplication")
                    return
                }
            }
            Log.d(TAG, "[FastPairHook] application not ready yet")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] direct register path failed: " + t)
        }
        try {
            val appCls = Class.forName("android.app.Application", true, cl)
            val m = appCls.getDeclaredMethod("attach", Context::class.java)
            sModule?.hook(m)?.intercept { chain ->
                chain.proceed()
                try {
                    val ctx = chain.args[0] as Context
                    doRegister(ctx, cl)
                    Log.d(TAG, "[FastPairHook] receiver registered via Application.attach")
                } catch (t: Throwable) {
                    Log.d(TAG, "[FastPairHook] attach register failed: " + t)
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] Application.attach hook failed: " + t)
        }
    }

    /** 3.2.10: 模块自证日志 —— 同时写 logcat 与 LSPosed 模块日志。
     *
     *  此前全程只用 android.util.Log，于是用户按 LSPosed 常规方式导出的模块日志里
     *  看不到本模块的任何痕迹：「hook 究竟有没有加载」根本无法判定。issue #10 就卡在这里 ——
     *  报告者提交的日志里既没有本模块的注册记录，也没有任何报错，只能靠猜。
     *  走 XposedInterface.log 之后，加载与注册序列会直接进入模块日志。
     */
    /** 3.2.10: 本进程注册过的动态接收器，供热重载时统一注销。
     *
     *  框架的 hot reload 只恢复被 hook 的方法调用，不会碰动态注册的 receiver ——
     *  不在重载前注销，重装就会变成重复注册（同一广播被处理多次）。
     *  必须在 onHotReloading 里做：那时旧实例与旧 ClassLoader 仍然有效。 */
    private val regReceivers =
            java.util.Collections.synchronizedList(ArrayList<Pair<Context, BroadcastReceiver>>())

    private fun reg(ctx: Context, r: BroadcastReceiver, f: IntentFilter, flag: Int,
                    senderPermission: String? = HookIpc.PERMISSION) {
        val appCtx = ctx.applicationContext ?: ctx
        if (Build.VERSION.SDK_INT >= 33) appCtx.registerReceiver(r, f, senderPermission, null, flag)
        else @Suppress("UnspecifiedRegisterReceiverFlag") appCtx.registerReceiver(r, f, senderPermission, null)
        regReceivers.add(appCtx to r)
    }

    /** 注销本进程注册过的全部动态接收器（热重载前调用）。 */
    fun unregisterAllReceivers() {
        synchronized(regReceivers) {
            for ((c, r) in regReceivers) {
                try { c.unregisterReceiver(r) } catch (_: Throwable) { }
            }
            regReceivers.clear()
        }
        setMetaHooked = false
        persistedMetaStateByAddr.clear()
    }

    private fun xlog(msg: String) {
        Log.d(TAG, "[FastPairHook] " + msg)
        try {
            sModule?.log(Log.INFO, TAG, msg)
        } catch (_: Throwable) { }
    }

    private fun doRegister(ctx: Context, cl: ClassLoader) {
        sAppContext = ctx
        var exportedFlag: Int
        try {
            exportedFlag = Context::class.java.getField("RECEIVER_EXPORTED").getInt(null)
        } catch (_: Throwable) {
            exportedFlag = 0x2 // 兜底
        }
        // 手动触发广播
        try {
            val filter = IntentFilter(ACTION_TRIGGER)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    // 【数据对接·跨进程主入口】FxxkMoondrop 应用触发弹窗并传真实数据
                    val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME)
                    try {
                        val bl = intent.getStringExtra(EXTRA_BATTERY_LEFT)
                        if (bl != null) sBatteryLeft = bl.toInt()
                        else sBatteryLeft = sDataProvider?.getBatteryLeft() ?: -1 // alpha1.14fix3
                        val br = intent.getStringExtra(EXTRA_BATTERY_RIGHT)
                        if (br != null) sBatteryRight = br.toInt()
                        else sBatteryRight = sDataProvider?.getBatteryRight() ?: -1 // alpha1.14fix3
                        // alpha2.26.7: 同步重置模式高亮残留——模拟连接的乐观高亮不得带入真实弹窗
                        sLastMode = -1
                    } catch (t: Throwable) {
                        Log.d(TAG, "[FastPairHook] battery extra parse fail: " + t)
                    }
                    postShow(context, cl, deviceName)
                }
            }
            reg(ctx, receiver, filter, exportedFlag)
            xlog("trigger receiver registered")
        } catch (t: Throwable) {
            xlog("trigger receiver fail: " + t)
        }
        // Forward protected ACL events to the app's PopupGate, even when monitoring is off.
        try {
            val acl = IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED)
            acl.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            val btReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    var name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME)
                    var address = intent.getStringExtra("android.bluetooth.device.extra.ADDRESS")
                    try {
                        @Suppress("DEPRECATION")
                        val dev = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                        if (dev != null) {
                            address = HookHelper.callMethod(dev, "getAddress") as String? ?: address
                            name = HookHelper.callMethod(dev, "getName") as String? ?: name
                        }
                    } catch (t: Throwable) {
                        Log.d(TAG, "[FastPairHook] get bt name fail: " + t)
                    }
                    if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) {
                        if (name.isNullOrEmpty()) name = sDataProvider?.getDeviceName()
                        if (!DeviceMatcher.isMoondrop(name)) return
                    }
                    // A disconnect may have only an address; the app remembers its popup name.
                    try {
                        HookIpc.sendToApp(context, Intent(intent.action)
                                .putExtra(BluetoothDevice.EXTRA_NAME, name)
                                .putExtra("android.bluetooth.device.extra.ADDRESS", address))
                        if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED
                                && address != null && BluetoothAdapter.checkBluetoothAddress(address.uppercase())) {
                            sendLeAddr(address.uppercase())
                        }
                        if (intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED
                                && (DeviceMatcher.isMoondrop(name) || name.isNullOrEmpty())) {
                            sLastShowMs = 0L
                        }
                    } catch (t: Throwable) {
                        Log.d(TAG, "[FastPairHook] ACL forward fail: " + t)
                    }
                }
            }
            reg(ctx, btReceiver, acl, exportedFlag, senderPermission = null)
            xlog("bluetooth ACL receiver registered")
        } catch (t: Throwable) {
            xlog("bluetooth receiver fail: " + t)
        }
        // alpha1.20: 应用广播当前降噪模式 -> 弹窗按钮高亮
        try {
            val ms = IntentFilter(ACTION_MODE_STATE)
            val modeStateReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    try {
                        val mode = intent.getIntExtra(EXTRA_MODE, -1)
                        // Hearable Controls：原始模式先给官方桥接层（需全量程 0-5，
                        // 下面 0-3 是弹窗高亮的历史限制，两者不互相牵制）
                        HearableControlHook.onAncMode(mode)
                        if (mode < 0 || mode > 4) return
                        sLastMode = mode
                        Log.d(TAG, "[FastPairHook] MODE_STATE received, mode=" + mode)
                        applyModeHighlight(mode)
                    } catch (t: Throwable) {
                        Log.d(TAG, "[FastPairHook] MODE_STATE handle fail: " + t)
                    }
                }
            }
            reg(ctx, modeStateReceiver, ms, exportedFlag)
            xlog("mode state receiver registered")
        } catch (t: Throwable) {
            xlog("mode state receiver fail: " + t)
        }
        // alpha2.22: 应用广播 ANC 能力状态 -> 驱动弹窗降噪按钮三态
        try {
            val ancF = IntentFilter(ACTION_ANC_STATUS)
            val ancStatusReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    try {
                        val st = intent.getIntExtra(EXTRA_ANC_STATUS, 0)
                        sUiModes = intent.getIntArrayExtra("ui_modes") ?: IntArray(0)
                        // Hearable Controls：能力就绪时补推一次状态进官方存储；
                        // 同时把设备实际可用的 UI 档位转给桥接层，用于收窄官方面板的宣告。
                        HearableControlHook.onAncAvailability(
                                st, intent.getIntArrayExtra("ui_modes"))
                        Log.d(TAG, "[FastPairHook] ANC_STATUS received, status=" + st)
                        applyAncAvailability(st)
                    } catch (t: Throwable) {
                        Log.d(TAG, "[FastPairHook] ANC_STATUS handle fail: " + t)
                    }
                }
            }
            reg(ctx, ancStatusReceiver, ancF, exportedFlag)
            xlog("ANC status receiver registered")
        } catch (t: Throwable) {
            xlog("ANC status receiver fail: " + t)
        }
        // ** alpha1.32: 应用请求 LE 扫描 -> GMS 侧 receiver **
        try {
            val reqF = IntentFilter(ACTION_REQ_LE_SCAN)
            val reqReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    Log.d(TAG, "[FastPairHook] LE scan request received")
                    handleLeScanRequest()
                }
            }
            reg(ctx, reqReceiver, reqF, exportedFlag)
            xlog("LE scan request receiver registered")
        } catch (t: Throwable) {
            xlog("LE scan req receiver fail: " + t)
        }
        // ** alpha1.34: 应用探测模块激活 -> PING/PONG **
        // ** alpha1.34: 应用探测模块激活 -> PING/PONG **
        try {
            val pingF = IntentFilter(ACTION_FASTPAIR_PING)
            val pingReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    try {
                        val pong = Intent(ACTION_FASTPAIR_PONG)
                        pong.setPackage(PKG_APP)
                        pong.addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        HookIpc.sendToApp(context, pong)
                        xlog("ping -> pong")
                    } catch (t: Throwable) {
                        xlog("pong fail: " + t)
                    }
                }
            }
            reg(ctx, pingReceiver, pingF, exportedFlag)
            xlog("ping receiver registered")
        } catch (t: Throwable) {
            xlog("ping receiver fail: " + t)
        }

        // alpha2.27: 接收 app 进程广播的电量更新（GMS 弹窗刷新）
        // 3.2.10: 这段此前被重复粘贴了三份，且分别落在 ping 的 try 与 catch 块内部 ——
        // 于是电池接收器最多注册三遍（每条电量广播刷三次 UI），其中一份更是只在 ping
        // 注册抛异常时才会执行。现在收敛为独立的一份，与 ping 互不牵连。
        try {
            val battF = IntentFilter(ACTION_BATTERY_UPDATE)
            val battReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    try {
                        val l = intent.getIntExtra("left", -1)
                        val r = intent.getIntExtra("right", -1)
                        val sys = intent.getIntExtra("sys", -1)
                        if (l >= 0 || r >= 0) refreshBatteryOverlay(l, r)
                        if (sys >= 0) setSystemBattery(sys)
                        xlog("battery update RX: l=" + l + " r=" + r + " sys=" + sys)
                    } catch (t: Throwable) {
                        xlog("battery RX fail: " + t)
                    }
                }
            }
            reg(ctx, battReceiver, battF, exportedFlag)
            xlog("battery update receiver registered")
        } catch (t: Throwable) {
            xlog("battery receiver fail: " + t)
        }
    }

    // ** alpha1.32: 应用请求 -> GMS 侧 BLE 扫描发现耳机 LE 地址（ColorOS 放行 GMS，第三方应用被拦） **

    /** alpha1.32b: 跨进程扫描锁——GMS 多子进程只允许一个扫描（文件锁，原子 createNewFile） */

    /** alpha2.38.10: 读取弹窗显示语言（跨进程 content://...lang）返回是否中文 */
    private fun langZh(ctx: android.content.Context): Boolean {
        return try {
            val cur = ctx.contentResolver.query(
                    Uri.parse("content://com.fxxkmoondrop.secret.prefs/lang"),
                    null, null, null, null)
            var m = 0
            if (cur != null) {
                try { if (cur.moveToFirst()) m = cur.getInt(cur.getColumnIndexOrThrow("_value")) } finally { cur.close() }
            }
            when (m) { 1 -> true; 2 -> false; else -> java.util.Locale.getDefault().language.startsWith("zh") }
        } catch (t: Throwable) {
            java.util.Locale.getDefault().language.startsWith("zh")
        }
    }

    private fun gmsContext(): Context? {
        return try {
            val app = HookHelper.callStaticMethod(
                    Class.forName("android.app.ActivityThread"), "currentApplication")
            if (app is Context) app else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun acquireScanLock(): Boolean {
        return try {
            val c = gmsContext() ?: return false
            val f = File(c.filesDir, ".fxxk_le_scan_lock")
            if (f.exists() && System.currentTimeMillis() - f.lastModified() > 15000) {
                f.delete()
            }
            f.createNewFile()
        } catch (_: Throwable) {
            false
        }
    }

    private fun releaseScanLock() {
        try {
            val c = gmsContext() ?: return
            File(c.filesDir, ".fxxk_le_scan_lock").delete()
        } catch (_: Throwable) { }
    }

    internal fun beginLeScan(acquire: () -> Boolean): Boolean {
        if (sLeScanning || !acquire()) return false
        sLeScanning = true
        return true
    }

    private fun handleLeScanRequest() {
        var lockAcquired = false
        try {
            val now = System.currentTimeMillis()
            if (now - sLastScanReqMs < 30000) {
                Log.d(TAG, "[FastPairHook] LE scan req throttled (30s)")
                return
            }
            sLastScanReqMs = now
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) {
                Log.d(TAG, "[FastPairHook] LE scan skip: adapter off")
                return
            }
            val sc = adapter.bluetoothLeScanner ?: return
            if (!beginLeScan(::acquireScanLock)) {
                Log.d(TAG, "[FastPairHook] LE scan skip (locked by sibling process)")
                return
            }
            lockAcquired = true
            val st = ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            val cbRef = arrayOfNulls<ScanCallback>(1)
            cbRef[0] = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    try {
                        if (result.device == null) return
                        var n = result.scanRecord?.deviceName
                        if (n == null) n = result.device.name
                        val addr = result.device.address
                        if (addr == null) return
                        if (DeviceMatcher.isMoondrop(n)) {
                            Log.d(TAG, "[FastPairHook] LE scan result: " + addr
                                    + " name=" + n + " rssi=" + result.rssi)
                        }
                        var hit = false
                        if (!n.isNullOrEmpty() && DeviceMatcher.isMoondrop(n)) {
                            hit = true
                        } else if (n.isNullOrEmpty()) {
                            val pre = if (addr.length >= 12) addr.substring(0, 12).uppercase() else null
                            if (pre != null) {
                                for (d in adapter.bondedDevices) {
                                    val dn = d.name
                                    if (dn == null || !DeviceMatcher.isMoondrop(dn)) continue
                                    val da = d.address
                                    if (da != null && da.length >= 12
                                            && da.substring(0, 12).uppercase() == pre) {
                                        hit = true
                                        break
                                    }
                                }
                            }
                        }
                        if (!hit) return
                        Log.d(TAG, "[FastPairHook] LE scan hit: " + addr
                                + " name=" + (n ?: "<null>"))
                        try { sc.stopScan(cbRef[0]) } catch (_: Throwable) { }
                        sLeScanning = false
                        releaseScanLock()
                        sendLeAddr(addr.uppercase())
                    } catch (t: Throwable) {
                        Log.d(TAG, "[FastPairHook] LE scan result fail: " + t)
                    }
                }

                override fun onScanFailed(errorCode: Int) {
                    Log.d(TAG, "[FastPairHook] LE scan failed code=" + errorCode)
                    sLeScanning = false
                    releaseScanLock()
                }
            }
            sc.startScan(null, st, cbRef[0])
            Handler(Looper.getMainLooper()).postDelayed({
                if (!sLeScanning) return@postDelayed
                try { sc.stopScan(cbRef[0]) } catch (_: Throwable) { }
                sLeScanning = false
                releaseScanLock()
                Log.d(TAG, "[FastPairHook] LE scan window done (no hit)")
            }, 10000)
            Log.d(TAG, "[FastPairHook] LE scan started (GMS side)")
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] handleLeScanRequest fail: " + t)
            if (lockAcquired) {
                sLeScanning = false
                releaseScanLock()
            }
        }
    }

    /** 第 3 项：跨进程读设置页的 `feat_*` 开关；读不到返回 true（不因读取失败停用功能）。 */
    private fun readFeatureToggle(cl: ClassLoader, key: String): Boolean {
        return try {
            val app = HookHelper.callStaticMethod(
                    Class.forName("android.app.ActivityThread", true, cl), "currentApplication")
            val ctx = app as? Context ?: return true
            val cur = ctx.contentResolver.query(
                    android.net.Uri.parse("content://com.fxxkmoondrop.secret.prefs/" + key),
                    null, null, null, null) ?: return true
            cur.use {
                if (it.moveToFirst()) it.getInt(it.getColumnIndexOrThrow("_value")) == 1 else true
            }
        } catch (t: Throwable) {
            true
        }
    }

    private fun sendLeAddr(addr: String) {
        try {
            if (!addr.matches(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}"))) return
            // Hearable Controls：目标地址交由官方链路桥接层（不硬编码 MAC）。
            // 这里是本模块**唯一**汇聚了「已校验的水月雨设备地址」的位置，
            // ACL 连接与 LE 扫描两条发现路径都会经过，且位于 60s 广播节流之前。
            HearableControlHook.setTargetAddress(addr)
            sAppContext?.let { syncDeviceSettingsMetadataInGms(it, addr) }
            val now = System.currentTimeMillis()
            if (addr == sLastPushedAddr && now - sLastPushMs < 60000) return
            sLastPushedAddr = addr
            sLastPushMs = now
            val ctx = sAppContext
            if (ctx == null) {
                Log.d(TAG, "[FastPairHook] LE addr push skip: no app context")
                return
            }
            val i = Intent(ACTION_LE_ADDR_FOUND)
            i.putExtra(EXTRA_LE_ADDR, addr)
            i.setPackage(PKG_APP)
            HookIpc.sendToApp(ctx, i)
            Log.d(TAG, "[FastPairHook] LE addr pushed: " + addr)
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] sendLeAddr fail: " + t)
        }
    }

    private fun hookBluetoothDeviceSetMetadata(module: XposedModule, cl: ClassLoader) {
        if (setMetaHooked) return
        val devCls = BluetoothDevice::class.java
        val setMetaM = runCatching {
            devCls.getDeclaredMethod("setMetadata", Int::class.javaPrimitiveType, ByteArray::class.java)
        }.getOrNull() ?: return
        module.hook(setMetaM).intercept { chain ->
            val key = chain.args.getOrNull(0) as? Int ?: return@intercept chain.proceed()
            if (key != BluetoothMetadataBridge.METADATA_FAST_PAIR_CUSTOMIZED_FIELDS) {
                return@intercept chain.proceed()
            }
            if (inSetMetaHook.get() == true) {
                return@intercept chain.proceed()
            }
            val dev = chain.thisObject as? BluetoothDevice ?: return@intercept chain.proceed()
            val devAddr = runCatching { dev.address?.uppercase() }.getOrNull()
            val devName = runCatching { dev.name }.getOrNull()
            if (!isTargetDeviceForMetadata(devName, devAddr)) {
                return@intercept chain.proceed()
            }
            val existingBytes = chain.args.getOrNull(1) as? ByteArray
            val enableOfficial = readFeatureToggle(cl, "feat_official_panel")
            val sliceUri = devAddr?.let { BluetoothMetadataBridge.buildModuleSliceUri(it) }
            val merged = BluetoothMetadataBridge.buildPersistedFastPairBytes(
                existingBytes = existingBytes,
                appPackage = HookIpc.APP,
                configClassName = DeviceSettingsConfigService::class.java.name,
                configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
                sliceUri = sliceUri,
                enableOfficial = enableOfficial,
            )
            if (devAddr != null) {
                persistedMetaStateByAddr[devAddr] = enableOfficial
            }
            if (merged != null) {
                inSetMetaHook.set(true)
                return@intercept try {
                    chain.proceed(arrayOf(key, merged))
                } finally {
                    inSetMetaHook.set(false)
                }
            }
            chain.proceed()
        }
        setMetaHooked = true
        Log.d(TAG, "[FastPairHook] BluetoothDevice.setMetadata hooked")
    }

    private fun syncDeviceSettingsMetadataInGms(ctx: Context, addr: String) {
        val normAddr = addr.trim().uppercase()
        if (!BluetoothAdapter.checkBluetoothAddress(normAddr)) return
        val appCtx = ctx.applicationContext ?: ctx
        Thread({
            if (inSetMetaHook.get() == true) return@Thread
            inSetMetaHook.set(true)
            try {
                val adapter = BluetoothAdapter.getDefaultAdapter() ?: return@Thread
                val dev = runCatching { adapter.getRemoteDevice(normAddr) }.getOrNull() ?: return@Thread
                val devName = runCatching { dev.name }.getOrNull()
                if (!isTargetDeviceForMetadata(devName, normAddr)) return@Thread
                val enableOfficial = readFeatureToggle(appCtx.classLoader, "feat_official_panel")
                val existingBytes = runCatching {
                    HookHelper.callMethod(
                        dev,
                        "getMetadata",
                        BluetoothMetadataBridge.METADATA_FAST_PAIR_CUSTOMIZED_FIELDS,
                    ) as? ByteArray
                }.getOrNull()
                val sliceUri = BluetoothMetadataBridge.buildModuleSliceUri(normAddr)
                val merged = BluetoothMetadataBridge.buildPersistedFastPairBytes(
                    existingBytes = existingBytes,
                    appPackage = HookIpc.APP,
                    configClassName = DeviceSettingsConfigService::class.java.name,
                    configAction = DeviceSettingsCore.ACTION_DEVICE_SETTINGS_CONFIG,
                    sliceUri = sliceUri,
                    enableOfficial = enableOfficial,
                )
                if (merged == null) {
                    persistedMetaStateByAddr[normAddr] = enableOfficial
                    return@Thread
                }
                if (persistedMetaStateByAddr[normAddr] == enableOfficial) return@Thread
                val ok = HookHelper.callMethod(
                    dev,
                    "setMetadata",
                    BluetoothMetadataBridge.METADATA_FAST_PAIR_CUSTOMIZED_FIELDS,
                    merged,
                ) as? Boolean
                if (ok == true) {
                    persistedMetaStateByAddr[normAddr] = enableOfficial
                    Log.d(TAG, "[FastPairHook] persisted metadata(25) for $normAddr official=$enableOfficial")
                }
            } catch (t: Throwable) {
                Log.d(TAG, "[FastPairHook] syncDeviceSettingsMetadataInGms fail: " + t)
            } finally {
                inSetMetaHook.set(false)
            }
        }, "MoonEar-GmsMetaSync").apply { isDaemon = true }.start()
    }

    private fun isTargetDeviceForMetadata(devName: String?, devAddr: String?): Boolean {
        if (DeviceMatcher.isMoondrop(devName)) return true
        if (!devAddr.isNullOrEmpty()) {
            if (persistedMetaStateByAddr.containsKey(devAddr.uppercase())) return true
            if (sLastPushedAddr != null && sLastPushedAddr.equals(devAddr, ignoreCase = true)) return true
        }
        return false
    }

    private fun postShow(ctx: Context, cl: ClassLoader, deviceName: String?) {
        // 【设备过滤】仅 Moondrop 品牌耳机弹窗；其他蓝牙设备连接一律不弹
        if (!DeviceMatcher.isMoondrop(deviceName)) {
            Log.d(TAG, "[FastPairHook] postShow skip: not a Moondrop device -> " + deviceName)
            return
        }
        Handler(Looper.getMainLooper()).post {
            // alpha2.41.5: 弹窗统一防重。ACL_CONNECTED 与 PopupGate(ACTION_TRIGGER) 两条
            // 通道最终都汇聚到 postShow；若弹窗还开着(sheetLive) 或 距上次显示 < 窗口
            // (GAIA 就绪后的二次触发 / 双地址交替连接)，不再重复弹新窗，避免弹窗两次。
            // 弹窗内容(降噪可用性/电量)由 ACTION_ANC_STATUS / ACTION_BATTERY_UPDATE 刷新已有弹窗。
            val since = System.currentTimeMillis() - sLastShowMs
            val sheetLive = sHalfSheetActivity != null
            if (sheetLive || since < POPUP_REPEAT_GUARD_MS) {
                Log.d(TAG, "[FastPairHook] postShow suppress (sheet=" + sheetLive + " since=" + since + "ms) -> " + deviceName)
                return@post
            }
            try {
                showHalfSheet(ctx, cl, deviceName)
            } catch (t: Throwable) {
                Log.d(TAG, "[FastPairHook] show failed: " + t)
            }
        }
    }

    // ==================== 弹窗 ====================

    /** 手工构造 dtok protobuf payload（field 8 = l 设备名，field 5 = i）并启动 HalfSheetActivity */
    @Throws(Throwable::class)
    private fun showHalfSheet(ctx: Context, cl: ClassLoader, deviceName: String?) {
        // 【数据对接】名称优先级：广播 extra / 蓝牙真实名 > provider > 无数据不弹窗
        var name = deviceName
        val dp = sDataProvider
        if (name.isNullOrEmpty() && dp != null) {
            name = dp.getDeviceName()
        }
        if (name.isNullOrEmpty()) {
            Log.d(TAG, "[FastPairHook] showHalfSheet skip: no device name")
            return
        }
        sLastDeviceName = name
        // 电量：触发进程静态值（由广播 extra/provider 写入）；无数据保持 -1，渲染端不显示
        sDataProvider?.let {
            if (sBatteryLeft < 0) sBatteryLeft = it.getBatteryLeft()
            if (sBatteryRight < 0) sBatteryRight = it.getBatteryRight()
        }
        val icon = readIconBytes()
        val payload = buildProtoPayload(name, icon)
        Log.d(TAG, "[FastPairHook] payload icon bytes=" + (icon?.size ?: 0))
        Log.d(TAG, "[FastPairHook] manual payload len=" + payload.size + " name=" + name)

        val intent = Intent()
        intent.setClassName(ctx, "com.google.android.gms.nearby.discovery.fastpair.HalfSheetActivity")
        intent.putExtra("com.google.android.gms.nearby.discovery.fastpair.EXTRA_HALF_SHEET_TYPE", "SPOT")
        intent.putExtra("com.google.android.gms.nearby.discovery.HALF_SHEET", payload)
        intent.putExtra("com.google.android.gms.nearby.discovery.EXTRA_SPOT_FRAGMENT_STATE", 1) // FAST_PAIR_PROMPT
        intent.putExtra(EXTRA_DEVICE_NAME, name)
        intent.putExtra(EXTRA_BATTERY_LEFT, sBatteryLeft)   // 电量经 Intent 传给渲染进程
        intent.putExtra(EXTRA_BATTERY_RIGHT, sBatteryRight)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // 3.2.1: 打上归属标记 —— 弹窗渲染在 GMS 的另一个进程里，静态字段跨不了进程，
        // 只能靠这个 Intent extra 让渲染进程认出「这是本模块自己拉起的弹窗」。
        intent.putExtra(EXTRA_OUR_SHEET, true)
        Log.d(TAG, "[FastPairHook] starting HalfSheetActivity...")
        sOurSheetLaunchAt = System.currentTimeMillis()   // 同进程场景的兜底窗口
        ctx.startActivity(intent)
        sLastShowMs = System.currentTimeMillis()
        Log.d(TAG, "[FastPairHook] startActivity called")
    }

    /** 手工构造 dtok protobuf 字节：field 8 (l=设备名)、field 5 (i)、field 6 (h=图片 bytes) */
    private fun buildProtoPayload(name: String, icon: ByteArray?): ByteArray {
        return try {
            val str = name.toByteArray(Charsets.UTF_8)
            val bos = ByteArrayOutputStream()
            writeTagAndBytes(bos, 8, str)  // l: 设备名/标题
            writeTagAndBytes(bos, 5, str)  // i: 副标题
            if (icon != null && icon.isNotEmpty()) {
                writeTagAndBytes(bos, 6, icon)  // h: 图标字节（field 6 -> dtok.h）
            }
            bos.toByteArray()
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] buildProtoPayload fail: " + t)
            ByteArray(0)
        }
    }

    private fun writeTagAndBytes(bos: ByteArrayOutputStream, fieldNum: Int, data: ByteArray) {
        writeVarint(bos, (fieldNum shl 3) or 2)
        writeVarint(bos, data.size)
        bos.write(data, 0, data.size)
    }

    /** 读取自定义图标字节：优先 Provider（无需 Root），其次 GMS 老路径。 */
    private fun readIconBytes(): ByteArray? {
        readIconFromProvider()?.let { return it }
        try {
            val f = File(ICON_PATH)
            if (f.exists() && f.length() > 0 && f.length() < 1024 * 1024) {
                val buf = ByteArray(f.length().toInt())
                var off = 0
                java.io.FileInputStream(f).use { fis ->
                    while (off < buf.size) {
                        val n = fis.read(buf, off, buf.size - off)
                        if (n <= 0) break
                        off += n
                    }
                }
                if (off <= 0) return null
                val out = if (off < buf.size) buf.copyOf(off) else buf
                Log.d(TAG, "[FastPairHook] icon bytes loaded: " + out.size)
                return out
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] readIconBytes fail: " + t)
        }
        return null
    }

    /** 模块自身的 Context（GMS 进程内跨包取资源/解析器）。 */
    private fun modCtx(): Context? {
        sModCtx?.let { return it }
        return try {
            val app = HookHelper.callStaticMethod(
                    Class.forName("android.app.ActivityThread"), "currentApplication")
            if (app is Context) {
                val c = app.createPackageContext("com.fxxkmoondrop.secret",
                        Context.CONTEXT_IGNORE_SECURITY)
                sModCtx = c
                c
            } else null
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] modCtx fail: " + t)
            null
        }
    }

    /**
     * 3.0.5: 从模块的 ContentProvider 读取自定义图标（应用内 filesDir，无需 Root）。
     * 与 show_wind / lang 走同一条跨进程通道，任何机器上都能用。
     */
    private fun readIconFromProvider(): ByteArray? {
        return try {
            val ctx = modCtx() ?: return null
            val ins = ctx.contentResolver.openInputStream(Uri.parse(ICON_URI)) ?: return null
            ins.use { input ->
                val bos = ByteArrayOutputStream()
                val tmp = ByteArray(8192)
                while (true) {
                    val n = input.read(tmp)
                    if (n <= 0) break
                    bos.write(tmp, 0, n)
                    if (bos.size() > 1024 * 1024) return null   // 超限：当作没有自定义图标
                }
                val b = bos.toByteArray()
                if (b.isNotEmpty()) {
                    Log.d(TAG, "[FastPairHook] icon bytes from provider: " + b.size)
                    b
                } else null
            }
        } catch (t: Throwable) {
            Log.d(TAG, "[FastPairHook] readIconFromProvider fail: " + t)
            null
        }
    }

    private fun writeVarint(bos: ByteArrayOutputStream, v: Int) {
        var value = v
        while ((value and -0x80) != 0) {
            bos.write((value and 0x7F) or 0x80)
            value = value ushr 7
        }
        bos.write(value)
    }

    companion object {
        const val TAG = "FastPairHook"

        // ==================== 弹窗布局 Profile（集中配置，按屏幕档位选择） ====================
        // alpha2.38.x：不把坐标散落写死在函数里，统一收敛到一个可配置 Profile 表。
        // 坐标单位统一用设备绝对像素（px）。按屏幕分辨率+density 分档：
        //  - 6.1 寸档：1216x2640 / density 3.0 / 物理 460dpi（alpha2.38.x 真机验证）
        //  - 6.3 寸档：其它大屏档位（等比占位，待 6.3 寸真机精调）
        /** 单个屏幕档位的弹窗布局参数。字段均为绝对像素 px。 */
        data class PopupProfile(
            val tag: String,
            // 耳机图标
            val iconSizePx: Int,
            val iconTopPx: Int,
            // 电量文字（自绘 overlay）
            val batteryTopPx: Int,
            // 模式按钮条（关闭/降噪/透传/抗风）
            val modeBarTopPx: Int,
            val modeItemBtnPx: Int,
            val modeItemIconPx: Int,
            val modeItemLabelTopPx: Int,
            val modeItemLabelMarginPx: Int,
            // 底部设置按钮（相对确定按钮左侧的固定间距）
            val settingsOffsetFromBtnPx: Int,
            // 图标与标题/模式条的间距系数（用于不叠字的安全余量）
            val iconTitleGapPx: Int,
            val modeBarGapPx: Int,
        )

        // 6.1 寸档（1216x2640 / density 3.0）：沿用 alpha2.37 真机验证坐标
        private val PROFILE_61 = PopupProfile(
            tag = "6.1in-1216x2640",
            iconSizePx = 340,
            iconTopPx = 1520,
            batteryTopPx = 1080,
            modeBarTopPx = 1910,
            modeItemBtnPx = 46,
            modeItemIconPx = 24,
            modeItemLabelTopPx = 2,
            modeItemLabelMarginPx = 6,
            settingsOffsetFromBtnPx = 88,
            iconTitleGapPx = 12,
            modeBarGapPx = 100,
        )

        // 6.3 寸档：占位，按对角线比例缩放（6.3/6.1 ≈ 1.033），待真机精调
        private val PROFILE_63 = PopupProfile(
            tag = "6.3in-placeholder",
            iconSizePx = 352,
            iconTopPx = 1576,
            batteryTopPx = 1120,
            modeBarTopPx = 1979,
            modeItemBtnPx = 48,
            modeItemIconPx = 25,
            modeItemLabelTopPx = 2,
            modeItemLabelMarginPx = 6,
            settingsOffsetFromBtnPx = 91,
            iconTitleGapPx = 12,
            modeBarGapPx = 103,
        )

        /** 依据屏幕参数动态计算布局档位。以 6.1 寸档（1216x2640）为基准，
        / *  按当前屏幕相对基准的宽度/高度比例缩放所有绝对像素字段，
        / *  使不同分辨率/尺寸的机型都能自适应，不再落入固定的 6.3 占位档。
        / *  注意：iconTopPx 等绝对 px 字段按屏幕比例缩放；modeItem*Px 为 dp
        / *  字段（调用处乘 density），保持原值即可。 */
        @JvmStatic
        fun resolveScreenProfile(act: android.app.Activity): PopupProfile {
            return try {
                val dm = act.resources.displayMetrics
                val w = dm.widthPixels; val h = dm.heightPixels
                Log.d(TAG, "[FastPairHook] screen profile query: " + w + "x" + h)
                val sX = w / 1216.0f
                val sY = h / 2640.0f
                val base = PROFILE_61
                PopupProfile(
                    tag = "dyn-" + w + "x" + h,
                    iconSizePx = Math.round(base.iconSizePx * sX),
                    iconTopPx = Math.round(base.iconTopPx * sY),
                    batteryTopPx = Math.round(base.batteryTopPx * sY),
                    modeBarTopPx = Math.round(base.modeBarTopPx * sY),
                    modeItemBtnPx = base.modeItemBtnPx,
                    modeItemIconPx = base.modeItemIconPx,
                    modeItemLabelTopPx = base.modeItemLabelTopPx,
                    modeItemLabelMarginPx = base.modeItemLabelMarginPx,
                    settingsOffsetFromBtnPx = base.settingsOffsetFromBtnPx,
                    iconTitleGapPx = base.iconTitleGapPx,
                    modeBarGapPx = base.modeBarGapPx,
                )
            } catch (t: Throwable) {
                Log.d(TAG, "[FastPairHook] screen profile fail: " + t)
                PROFILE_61
            }
        }
        const val PKG_GMS = "com.google.android.gms"
        const val PKG_APP = "com.fxxkmoondrop.secret"
        const val ACTION_TRIGGER = "com.fxxkmoondrop.secret.FASTPAIR_TRIGGER"
        const val EXTRA_DEVICE_NAME = "device_name"
        /** 首选自定义图标路径（放到 Download 目录即可被读取） */
        const val ICON_PATH = "/data/user/0/com.google.android.gms/files/moondrop_icon.png"
        /** 3.0.5: 应用内图标的跨进程读取入口（无需 Root）。 */
        const val ICON_URI = "content://com.fxxkmoondrop.secret.prefs/moondrop_icon"
        const val MOD_ASSET_ICON = "ga2_icon.png" // alpha1.14fix4: 内置默认图标

        /** v1.0: 三模式按钮 -> FxxkMoondrop 应用（GAIA 降噪控制） */
        const val ACTION_MODE_CHANGED = "com.fxxkmoondrop.secret.FASTPAIR_MODE_CHANGED"
        const val EXTRA_MODE = "mode"
        /** alpha1.20: 弹窗按钮高亮双向同步 */
        const val ACTION_MODE_STATE = "com.fxxkmoondrop.secret.FASTPAIR_MODE_STATE"
        const val ACTION_MODE_REQUEST = "com.fxxkmoondrop.secret.FASTPAIR_MODE_REQUEST"
        /** alpha2.22: app -> GMS 广播 ANC 能力状态，驱动弹窗降噪按钮三态 */
        const val ACTION_ANC_STATUS = "com.fxxkmoondrop.secret.FASTPAIR_ANC_STATUS"
        /** alpha2.27: app -> GMS 广播电量更新（左耳/右耳/系统值） */
        const val ACTION_BATTERY_UPDATE = "com.fxxkmoondrop.secret.FASTPAIR_BATTERY_UPDATE"
        const val EXTRA_ANC_STATUS = "status"
        @JvmField @Volatile
        var sLastMode = -1 // 最近一次收到的模式状态（-1=未知/不高亮）
        /** alpha2.22: 最近一次 ANC 能力状态 0=探测中 1=有ANC 2=无ANC/截断；默认0保守禁用 */
        @JvmField @Volatile
        var sAncStatus = 0
        /** 3.0.3: 最近一次 App 上报的设备可用 UI 档位（决定 mode bar 里出现哪几档，含自适应）。 */
        @JvmField @Volatile
        var sUiModes: IntArray = IntArray(0)
        /** 3.0.3: 当前 mode bar 是按哪份档位集合建的（用于能力后到时重建）。 */
        @JvmField @Volatile
        var sBarUiModesSig = ""

        /** 【对接广播】弹窗点击"确定"后发出（extra: device_name），应用监听后执行真实连接 */
        const val ACTION_CONNECTED = "com.fxxkmoondrop.secret.FASTPAIR_CONNECTED"
        // alpha2.7: GMS HalfSheet 弹窗关闭回调（模拟连接弹窗消失后应用恢复模拟状态）
        const val ACTION_FP_SHEET_CLOSED = "com.fxxkmoondrop.secret.FASTPAIR_SHEET_CLOSED"
        const val ACTION_LE_ADDR_FOUND = "com.fxxkmoondrop.secret.ACTION_LE_ADDR_FOUND"
        const val ACTION_REQ_LE_SCAN = "com.fxxkmoondrop.secret.ACTION_REQ_LE_SCAN"
        /** alpha1.34: 应用探测本模块是否激活（PING -> PONG 回显） */
        const val ACTION_FASTPAIR_PING = "com.fxxkmoondrop.secret.FASTPAIR_PING"
        const val ACTION_FASTPAIR_PONG = "com.fxxkmoondrop.secret.FASTPAIR_PONG"
        const val EXTRA_LE_ADDR = "addr"
        /** 【对接广播】TRIGGER 的 extra：左耳电量（0-100，-1/缺失=不显示） */
        const val EXTRA_BATTERY_LEFT = "battery_left"
        /** 【对接广播】TRIGGER 的 extra：右耳电量（0-100，-1/缺失=不显示） */
        const val EXTRA_BATTERY_RIGHT = "battery_right"
        /** 弹窗关闭延迟：UI 呈现"正在连接…"的时长 */
        const val CONNECT_DELAY_MS = 1000L

        @JvmField @Volatile
        var sDataProvider: FastPairDataProvider? = null

        /** 【合入点】注入真实数据源（同进程）。跨进程场景请改用 ACTION_TRIGGER 广播传数据。 */
        @JvmStatic
        fun setDataProvider(provider: FastPairDataProvider?) {
            sDataProvider = provider
            Log.d(TAG, "[FastPairHook] data provider set: " + (provider != null))
        }

        /*** 当前 HalfSheet Activity 引用 —— **仅在本模块自己拉起的弹窗上赋值**。
         *  3.2.1 起这是「我们的弹窗」的唯一权威标志：Google 给真正支持 Fast Pair 的耳机
         *  （Pixel Buds / Sony / Nothing 等）弹的原生卡片用的是同一个 HalfSheetActivity，
         *  只有在归属判定通过后才会写这个字段，其余读取点因此天然不碰别人的卡片。 */
        @JvmField @Volatile
        var sHalfSheetActivity: android.app.Activity? = null

        /** 本模块最近一次 startActivity 拉起自己弹窗的时刻（0=没有待认领的弹窗）。
         *  用于把 onResume / 渲染回调上的 HalfSheet 认领为我们自己的那个。 */
        @JvmField @Volatile
        var sOurSheetLaunchAt = 0L

        /** 自己弹窗的「认领窗口」：仅同进程场景的兜底判据（跨进程时静态字段不可见，
         *  那时靠 [EXTRA_OUR_SHEET]）。取 8s 是让它在正常路径上几乎不生效，
         *  避免 Google 原生卡片恰好在此窗口内出现时被误认领。 */
        const val OUR_SHEET_WINDOW_MS = 8000L

        /** 弹窗归属标记：自绘弹窗的 Intent 带此 extra=true，Google 原生卡片没有。
         *  渲染回调与 onResume 都靠它区分「是不是本模块拉起的弹窗」。 */
        const val EXTRA_OUR_SHEET = "fxxk_our_sheet"
        /** alpha2.41.5: postShow 统一防重窗口——弹窗还开着或距上次显示 < 本值则不弹新窗。
         *  覆盖 GAIA 就绪后的二次触发(约 2-8s)与双地址交替连接，避免弹窗两次。 */
        const val POPUP_REPEAT_GUARD_MS = 12000L
        @JvmField @Volatile
        var sLastShowMs = 0L
        /** 最近一次弹窗的设备名（由广播 extra/provider/蓝牙真实名提供；null=未触发） */
        @JvmField @Volatile
        var sLastDeviceName: String? = null
        /** 电量渲染值：经 Intent 从触发进程传入渲染进程；-1=未知不显示 */
        @JvmField @Volatile
        var sBatteryLeft = -1
        @JvmField @Volatile
        var sBatteryRight = -1
        /** alpha2.27: GAIA 电量回包后刷新弹窗 */
        @JvmField @Volatile
        var sBatteryOverlayActivity: android.app.Activity? = null
        @JvmField @Volatile
        var sBatterySysLevel = -1
        /*** central_btn 资源 id（运行时解析后缓存） */
        @JvmField @Volatile
        var sCentralBtnId = 0

        @JvmField @Volatile
        var sAppContext: Context? = null
        @JvmField @Volatile
        var sModCtx: Context? = null // alpha1.14fix4: 模块 APK context（读内置 assets）
        @JvmField @Volatile
        var sGmsCl: ClassLoader? = null
        @JvmField @Volatile
        var sModule: XposedModule? = null

        const val MODE_OFF = 0
        const val MODE_ANC = 1
        const val MODE_TRANS = 2
        const val MODE_WIND = 3
        /** 3.0.3: 自适应（UI 4）。仅当设备能力含该档位时才加入 mode bar。 */
        const val MODE_ADAPT = 4

        @JvmField @Volatile
        var sLeScanning = false
        @JvmField @Volatile
        var sLastScanReqMs = 0L
        @JvmField @Volatile
        var sLastPushedAddr: String? = null
        @JvmField @Volatile
        var sLastPushMs = 0L

        internal fun resolveSheetDeviceName(intentName: String?, cachedName: String?): String? =
            intentName?.takeIf { it.isNotEmpty() } ?: cachedName?.takeIf { it.isNotEmpty() }

        @Volatile
        private var setMetaHooked = false
        private val inSetMetaHook = object : ThreadLocal<Boolean>() {
            override fun initialValue(): Boolean = false
        }
        private val persistedMetaStateByAddr = ConcurrentHashMap<String, Boolean>()
    }
}
