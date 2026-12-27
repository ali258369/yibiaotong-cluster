package com.yibiaotong.cluster.data.settings

import android.content.Context

/** 设置持久化（缩放、校准系数）。用 SharedPreferences：安卓 9 起就稳，不引额外依赖。 */
class SettingsStore(context: Context) {

    private val sp = context.getSharedPreferences("cluster.v2.settings", Context.MODE_PRIVATE)

    /** 界面缩放（无极）：0.75 ~ 1.50 */
    var uiScale: Float
        get() = sp.getFloat(KEY_SCALE, 1f).coerceIn(0.75f, 1.5f)
        set(v) = sp.edit().putFloat(KEY_SCALE, v.coerceIn(0.75f, 1.5f)).apply()

    /** 横屏背景图（绝对路径，null = 没设） */
    var bgLand: String?
        get() = sp.getString(KEY_BG_LAND, null)
        set(v) = sp.edit().putString(KEY_BG_LAND, v).apply()

    /** 竖屏背景图（绝对路径，null = 没设） */
    var bgPort: String?
        get() = sp.getString(KEY_BG_PORT, null)
        set(v) = sp.edit().putString(KEY_BG_PORT, v).apply()

    /** 背景暗化 0~0.92，越大越压得住 */
    var bgDim: Float
        get() = sp.getFloat(KEY_BG_DIM, 0.55f)
        set(v) = sp.edit().putFloat(KEY_BG_DIM, v.coerceIn(0f, 0.92f)).apply()

    /**
     * 卡片底不透明度 = 面板上的「卡片底不透明度」（0~100%，步长 2，出厂 86）。
     * 1.0 把下限锁在 8%，这里按用户要求放开到 0%：存 0~1 的原始值，画的时候 glassTintAlpha() 只做上限 0.97 的压缩。
     */
    var cardAlpha: Float
        get() = sp.getFloat(KEY_CARD_ALPHA, 0.86f)
        set(v) = sp.edit().putFloat(KEY_CARD_ALPHA, v.coerceIn(0f, 1f)).apply()

    /**
     * 磨砂强度，内部 0~1 = 1.0 的 --glassBlur 0~30px 归一化（出厂 16px → 0.533）。
     * 面板上显示的就是 px 整数，不做百分比。
     */
    var frost: Float
        get() = sp.getFloat(KEY_FROST, 16f / 30f)
        set(v) = sp.edit().putFloat(KEY_FROST, v.coerceIn(0f, 1f)).apply()

    /** 歌词条开关（默认开；真正生效还需要系统「通知使用权」） */
    var lyricOn: Boolean
        get() = sp.getBoolean(KEY_LYRIC, true)
        set(v) = sp.edit().putBoolean(KEY_LYRIC, v).apply()

    /**
     * 上一次 BMS 会话的平均电耗（Wh/km）。
     * 新会话刚连上、里程还不够时拿它当兜底，让续航数不会一上来就乱跳；0 = 还没有过会话。
     */
    var lastSessWhKm: Float
        get() = sp.getFloat(KEY_LAST_WHKM, 0f)
        set(v) = sp.edit().putFloat(KEY_LAST_WHKM, v).apply()

    /**
     * 最后一次成功拉天气用的坐标（纬度 / 经度，0 = 没拉过）。
     * 冷启动 GPS 还没定上位（车机常见）时，拿它继续刷新天气，不至于一直挂着上一次的旧天气。
     */
    var lastWxLat: Float
        get() = sp.getFloat(KEY_WX_LAT, 0f)
        set(v) = sp.edit().putFloat(KEY_WX_LAT, v).apply()
    var lastWxLon: Float
        get() = sp.getFloat(KEY_WX_LON, 0f)
        set(v) = sp.edit().putFloat(KEY_WX_LON, v).apply()

    /** 音乐背景：播放时把专辑封面铺满整屏（1.0 的 #coverBg；默认开，可在设置里关掉） */
    var coverBgOn: Boolean
        get() = sp.getBoolean(KEY_COVER_BG, true)
        set(v) = sp.edit().putBoolean(KEY_COVER_BG, v).apply()

    /** 自动记录里程/轨迹（默认开） */
    var autoRecord: Boolean
        get() = sp.getBoolean(KEY_AUTO_REC, true)
        set(v) = sp.edit().putBoolean(KEY_AUTO_REC, v).apply()

    /**
     * 悬浮窗 · 后台自动（1.0 的 hudAuto，默认开）：
     * 离开仪表（按 Home / 切去高德导航）且控制器与电池两条链路都 ready 时，自动把车况竖条浮到桌面上。
     */
    var hudAuto: Boolean
        get() = sp.getBoolean(KEY_HUD_AUTO, true)
        set(v) = sp.edit().putBoolean(KEY_HUD_AUTO, v).apply()

    /** 实时天气特效（按定位处的真实天气画；单独开关，默认开 —— 1.0 的 LOOK.wx 默认开） */
    var weatherFx: Boolean
        get() = sp.getBoolean(KEY_WX, true)
        set(v) = sp.edit().putBoolean(KEY_WX, v).apply()

    /**
     * 主题模式：auto（白天亮色 / 夜间暗色，按当天日出日落 + 天气）/ day（固定亮色）/ night（固定暗色）。
     * 默认 auto —— 主人 2026-12-23 的要求：日晴日间行车自动亮色，夜间自动暗色。
     */
    var themeMode: String
        get() = sp.getString(KEY_THEME, "auto")?.takeIf { it in setOf("auto", "day", "night") } ?: "auto"
        set(v) = sp.edit().putString(KEY_THEME, v).apply()

    /**
     * 功能演示：用合成数据把界面动效走一遍。
     * 默认关。**只在 ViewModel 出口替换数据**，不写历史、不进会话统计；演示帧里设备胶囊直接写「演示数据·非真实」。
     */
    var demoMode: Boolean
        get() = sp.getBoolean(KEY_DEMO, false)
        set(v) = sp.edit().putBoolean(KEY_DEMO, v).apply()

    /** 电池额定容量 Ah（1.0 的 userCapAh：手动设定，只存本机；0 = 未设） */
    var capAh: Float
        get() = sp.getFloat(KEY_CAP_AH, 0f).let { if (it > 0.5f && it <= 999f) it else 0f }
        set(v) = sp.edit().putFloat(KEY_CAP_AH, if (v > 0.5f && v <= 999f) v else 0f).apply()

    /** 加速光效款式：nova（脉冲光环）/ ray（光线）/ aurora（极光流带），默认 nova */
    var accFx: String
        get() = sp.getString(KEY_ACC_FX, "nova") ?: "nova"
        set(v) = sp.edit().putString(KEY_ACC_FX, v).apply()

    /** 仪表皮肤：orig（原始九号风）/ magi（动漫 MAGI ORG-01 像素复古），默认 orig */
    var dashSkin: String
        get() = if (sp.getString(KEY_DASH_SKIN, "orig") == "magi") "magi" else "orig"
        set(v) = sp.edit().putString(KEY_DASH_SKIN, if (v == "magi") "magi" else "orig").apply()

    /** 加速光效总开关（默认开；关掉则整个加速光效不画） */
    var accFxOn: Boolean
        get() = sp.getBoolean(KEY_ACC_FX_ON, true)
        set(v) = sp.edit().putBoolean(KEY_ACC_FX_ON, v).apply()

    // 四套边距：横屏一套、竖屏一套，各自管各自的屏幕，互不影响。
    // 数值是「整个 App」的外边距（侧边栏/低栏/所有页面一起内缩），不是某个页面的内边距。

    // 边距允许负值（-40~40dp）：正值内缩，负值把内容往外扩（可抵消「计入系统挖孔」多出来的边，伸到屏幕边/屏外）。
    /** 横屏 左右边距（-40~40dp，默认 10dp，左右强制相等） */
    var insetXLand: Float
        get() = sp.getFloat(KEY_IX_LAND, sp.getFloat(KEY_INSET_OLD, 10f)).coerceIn(-40f, 40f)
        set(v) = sp.edit().putFloat(KEY_IX_LAND, v.coerceIn(-40f, 40f)).apply()

    /** 横屏 上下边距 */
    var insetYLand: Float
        get() = sp.getFloat(KEY_IY_LAND, sp.getFloat(KEY_INSET_OLD, 10f)).coerceIn(-40f, 40f)
        set(v) = sp.edit().putFloat(KEY_IY_LAND, v.coerceIn(-40f, 40f)).apply()

    /** 竖屏 左右边距 */
    var insetXPort: Float
        get() = sp.getFloat(KEY_IX_PORT, sp.getFloat(KEY_INSET_OLD, 10f)).coerceIn(-40f, 40f)
        set(v) = sp.edit().putFloat(KEY_IX_PORT, v.coerceIn(-40f, 40f)).apply()

    /** 竖屏 上下边距 */
    var insetYPort: Float
        get() = sp.getFloat(KEY_IY_PORT, sp.getFloat(KEY_INSET_OLD, 10f)).coerceIn(-40f, 40f)
        set(v) = sp.edit().putFloat(KEY_IY_PORT, v.coerceIn(-40f, 40f)).apply()

    // 左右分开：横屏左/右、竖屏左/右各自独立（以前左右强制同值，遇上车机只上报一侧挖孔就没法单独补回来）。
    // 老版本只存过 insetXLand/insetXPort：新键没写过时回落到旧值，升级后手感不变。
    /** 横屏 左边距 */
    var insetLeftLand: Float
        get() = sp.getFloat(KEY_IL_LAND, insetXLand).coerceIn(-40f, 40f)
        set(v) = sp.edit().putFloat(KEY_IL_LAND, v.coerceIn(-40f, 40f)).apply()

    /** 横屏 右边距 */
    var insetRightLand: Float
        get() = sp.getFloat(KEY_IR_LAND, insetXLand).coerceIn(-40f, 40f)
        set(v) = sp.edit().putFloat(KEY_IR_LAND, v.coerceIn(-40f, 40f)).apply()

    /** 竖屏 左边距 */
    var insetLeftPort: Float
        get() = sp.getFloat(KEY_IL_PORT, insetXPort).coerceIn(-40f, 40f)
        set(v) = sp.edit().putFloat(KEY_IL_PORT, v.coerceIn(-40f, 40f)).apply()

    /** 竖屏 右边距 */
    var insetRightPort: Float
        get() = sp.getFloat(KEY_IR_PORT, insetXPort).coerceIn(-40f, 40f)
        set(v) = sp.edit().putFloat(KEY_IR_PORT, v.coerceIn(-40f, 40f)).apply()

    /** 是否把系统上报的挖孔（displayCutout）也算进去。默认关：车机报的挖孔常常只报一边，会把画面顶歪 */
    var respectCutout: Boolean
        get() = sp.getBoolean(KEY_CUTOUT, false)
        set(v) = sp.edit().putBoolean(KEY_CUTOUT, v).apply()

    /**
     * 码表时速来源：'hall' = 控制器 0x62 帧转速 × 轮周长（1.0 的「霍尔」档）；
     * 'gps' = 本机 GPS 实测。默认霍尔（主人指定按霍尔测速），控制器没报就给 --，不推算。
     */
    var spdSrc: String
        get() = if (sp.getString(KEY_SPD_SRC, "hall") == "gps") "gps" else "hall"
        set(v) = sp.edit().putString(KEY_SPD_SRC, if (v == "gps") "gps" else "hall").apply()

    /** 轮毂周长（mm，400~3000）。1.0 出厂 1467mm = 12寸 90/90-12 */
    var wheelMm: Int
        get() = sp.getInt(KEY_WHEEL, 1467).coerceIn(400, 3000)
        set(v) = sp.edit().putInt(KEY_WHEEL, v.coerceIn(400, 3000)).apply()

    /** 控制器母线电压换算系数（官方默认 100） */
    var voltDivisor: Float
        get() = sp.getFloat(KEY_VOLT_DIV, 100f)
        set(v) = sp.edit().putFloat(KEY_VOLT_DIV, v).apply()

    /** 控制器母线电流换算系数（1.0 MainActivity.ampDiv：默认 50；实测 -17/50=-0.34A 与官方同屏一致） */
    var ampDivisor: Float
        get() = sp.getFloat(KEY_AMP_DIV, 50f).let { if (it > 0f && it < 100000f) it else 50f }
        set(v) = sp.edit().putFloat(KEY_AMP_DIV, if (v > 0f && v < 100000f) v else 50f).apply()

    /** 用户在选择区挑中的控制器 MAC（空 = 每次自动扫） */
    var ctrlAddr: String?
        get() = sp.getString(KEY_CTRL, null)
        set(v) = sp.edit().putString(KEY_CTRL, v).apply()

    /** 用户在选择区挑中的电池保护板 MAC */
    var bmsAddr: String?
        get() = sp.getString(KEY_BMS, null)
        set(v) = sp.edit().putString(KEY_BMS, v).apply()

    private companion object {
        const val KEY_CTRL = "ctrlAddr"
        const val KEY_BMS = "bmsAddr"

        const val KEY_THEME = "themeMode"
        const val KEY_WX = "weatherFx"
        const val KEY_HUD_AUTO = "hudAuto"
        const val KEY_DEMO = "demoMode"
        const val KEY_ACC_FX = "accFx"
        const val KEY_DASH_SKIN = "dashSkin"
        const val KEY_ACC_FX_ON = "accFxOn"
        const val KEY_CAP_AH = "capAh"
        const val KEY_WX_LAT = "wxLat"
        const val KEY_WX_LON = "wxLon"
        const val KEY_AUTO_REC = "autoRecord"
        const val KEY_BG_LAND = "bgLand"
        const val KEY_BG_PORT = "bgPort"
        const val KEY_BG_DIM = "bgDim"
        const val KEY_CARD_ALPHA = "cardAlpha"
        const val KEY_FROST = "frost"
        const val KEY_LYRIC = "lyricOn"
        const val KEY_COVER_BG = "coverBgOn"
        const val KEY_LAST_WHKM = "lastSessWhKm"
        const val KEY_INSET_OLD = "safeInset"
        const val KEY_IX_LAND = "insetXLand"
        const val KEY_IY_LAND = "insetYLand"
        const val KEY_IX_PORT = "insetXPort"
        const val KEY_IY_PORT = "insetYPort"
        const val KEY_IL_LAND = "insetLeftLand"
        const val KEY_IR_LAND = "insetRightLand"
        const val KEY_IL_PORT = "insetLeftPort"
        const val KEY_IR_PORT = "insetRightPort"
        const val KEY_CUTOUT = "respectCutout"
        const val KEY_SCALE = "uiScale"
        
        const val KEY_VOLT_DIV = "voltDivisor"
        const val KEY_SPD_SRC = "spdSrc"
        const val KEY_WHEEL = "wheelMm"
        const val KEY_AMP_DIV = "ampDivisor"
    }
}
