package com.fxxkmoondrop.secret

/**
 * 轻量纯 JVM 简体 → 繁体中文转换器（台湾常用界面术语优先）。
 *
 * 先做最长优先的词组替换（修正「设置/默认/自定义/壁纸/菜单/导出/应用」等
 * 一对多与两岸术语差异），再逐字回退映射剩余常用简体字。
 * 刻意不在单字表里映射 `制` / `台` / `只`，避免把「控制」「这台」「只有」转错。
 */
object ZhConv {

    private val PHRASES: Array<Pair<String, String>> = arrayOf(
        "应用与设置" to "應用程式與設定",
        "应用背景" to "應用程式背景",
        "应用设置" to "應用程式設定",
        "应用名称" to "應用程式名稱",
        "应用内" to "應用程式內",
        "本应用" to "本應用程式",
        "悬浮导航栏" to "懸浮導覽列",
        "背景透明度" to "背景透明度",
        "模糊透明度" to "模糊透明度",
        "空间音频" to "空間音訊",
        "恢复默认" to "恢復預設",
        "跟随系统" to "跟隨系統",
        "开源许可" to "開源授權",
        "更新日志" to "更新日誌",
        "导出日志" to "匯出日誌",
        "界面缩放" to "介面縮放",
        "背景模糊" to "背景模糊",
        "模糊强度" to "模糊強度",
        "高斯模糊" to "高斯模糊",
        "编解码器" to "編解碼器",
        "音频定制" to "音訊客製",
        "连接断开" to "連線中斷",
        "许可证" to "授權條款",
        "导航栏" to "導覽列",
        "通知栏" to "通知列",
        "状态栏" to "狀態列",
        "调色板" to "調色盤",
        "充电仓" to "充電盒",
        "均衡器" to "等化器",
        "自定义" to "自訂",
        "白名单" to "白名單",
        "未连接" to "未連線",
        "已连接" to "已連線",
        "未激活" to "未啟用",
        "已激活" to "已啟用",
        "激活" to "啟用",
        "设置" to "設定",
        "默认" to "預設",
        "界面" to "介面",
        "全屏" to "全螢幕",
        "屏幕" to "螢幕",
        "壁纸" to "桌布",
        "菜单" to "選單",
        "图标" to "圖示",
        "软件" to "軟體",
        "硬件" to "硬體",
        "信息" to "資訊",
        "设备" to "裝置",
        "地址" to "位址",
        "连接" to "連線",
        "导出" to "匯出",
        "导入" to "匯入",
        "保存" to "儲存",
        "复制" to "複製",
        "粘贴" to "貼上",
        "撤销" to "復原",
        "重置" to "重設",
        "刷新" to "重新整理",
        "加载" to "載入",
        "支持" to "支援",
        "跳过" to "略過",
        "音频" to "音訊",
        "固件" to "韌體",
        "网络" to "網路",
        "联网" to "連網",
        "模块" to "模組",
        "日志" to "日誌",
        "权限" to "權限",
        "反馈" to "回報",
        "后台" to "背景",
        "实时" to "即時",
        "当前" to "目前",
        "运行" to "執行",
        "滚动" to "捲動",
        "查看" to "檢視",
        "点击" to "點擊",
        "仓库" to "儲存庫",
        "文件" to "檔案",
        "本地" to "本機",
        "许可" to "授權",
        "导航" to "導覽",
        "打开" to "開啟",
        "禁用" to "停用",
        "获取" to "取得",
        "检测" to "偵測",
        "探测" to "探測",
        "恢复" to "恢復",
        "修复" to "修復",
        "重复" to "重複",
        "反复" to "反覆",
        "联系" to "聯繫",
        "一只" to "一隻",
        "控制" to "控制",
        "定制" to "客製",
        "系统" to "系統",
        "这里" to "這裡",
        "哪里" to "哪裡",
        "应用" to "套用"
    ).sortedByDescending { it.first.length }.toTypedArray()

    // 简体与繁体逐字对应表（长度必须完全相等）
    internal const val SIMP =
        "个与两临为举么义乐于仅从仓们优会传体余侧储关内写决准击则创删别务动势区协单占历压参双发变叠号后听启响围图场块声处备复头实宽对导将尔尝层屉属岛帮并广库应开异弹强归当录彩影征径态悬户扩扫报拟择换据摆数断无旧时明映是显暂机杀权条来标栏样档桥梦检横残没浅测满灯点状环现电监盖码础确碍离种称签类约级纯纸纹线组细终绑结绘绝统继绪续绿编缩节范获蓝补装见观规览认议讯记许设证识诊译试询该详语误说请读调败转软载较辑输边达过运近返还这远连迟适选透逐逻里钮钳链销锁错键长闪闭问间际险随隐页顶项顺须预频题颜风饱馈驻验鸟麦黑默齐进总简网门让给话谢欢视觉触滚筛贴"
    internal const val TRAD =
        "個與兩臨為舉麼義樂於僅從倉們優會傳體餘側儲關內寫決準擊則創刪別務動勢區協單佔歷壓參雙發變疊號後聽啟響圍圖場塊聲處備複頭實寬對導將爾嘗層屜屬島幫並廣庫應開異彈強歸當錄彩影徵徑態懸戶擴掃報擬擇換據擺數斷無舊時明映是顯暫機殺權條來標欄樣檔橋夢檢橫殘沒淺測滿燈點狀環現電監蓋碼礎確礙離種稱籤類約級純紙紋線組細終綁結繪絕統繼緒續綠編縮節範獲藍補裝見觀規覽認議訊記許設證識診譯試詢該詳語誤說請讀調敗轉軟載較輯輸邊達過運近返還這遠連遲適選透逐邏裡鈕鉗鏈銷鎖錯鍵長閃閉問間際險隨隱頁頂項順須預頻題顏風飽饋駐驗鳥麥黑默齊進總簡網門讓給話謝歡視覺觸滾篩貼"

    private val CHAR_MAP: Map<Char, Char> = HashMap<Char, Char>(SIMP.length * 2).apply {
        require(SIMP.length == TRAD.length) { "SIMP/TRAD length mismatch: ${SIMP.length} vs ${TRAD.length}" }
        for (i in SIMP.indices) {
            val s = SIMP[i]
            val t = TRAD[i]
            if (s != t) put(s, t)
        }
    }

    @JvmStatic
    fun toTraditional(text: String): String {
        if (text.isEmpty()) return text
        var hasCjk = false
        for (i in text.indices) {
            val c = text[i]
            if (c in '\u4E00'..'\u9FFF') {
                hasCjk = true
                break
            }
        }
        if (!hasCjk) return text

        var s = text
        for ((from, to) in PHRASES) {
            if (s.contains(from)) {
                s = s.replace(from, to)
            }
        }

        val out = StringBuilder(s.length)
        var changed = s !== text
        for (i in s.indices) {
            val c = s[i]
            val mapped = CHAR_MAP[c]
            if (mapped != null) {
                out.append(mapped)
                changed = true
            } else {
                out.append(c)
            }
        }
        return if (changed) out.toString() else text
    }
}
