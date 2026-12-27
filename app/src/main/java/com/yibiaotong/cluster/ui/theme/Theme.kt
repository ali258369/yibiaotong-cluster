package com.yibiaotong.cluster.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 外观系统（shipped 只有一套：原始布局 ORIG）。
 *
 * 为什么留这个文件：你要的是「保留外观系统，但只留第一套皮肤」。
 * 所以这里把颜色/字体集中成一份 [ClusterSkin]，以后加 jihe / yadea / niu 只要再加一个实例，
 * 界面代码不用动。
 */
data class ClusterSkin(
    val id: String,
    val name: String,
    val bgTop: Color,
    val bgBottom: Color,
    val cardFill: Color,
    val cardStroke: Color,
    val textMain: Color,
    val textDim: Color,
    val textFaint: Color,
    /** 卡片里的说明文字/标签：1.0 是浅灰白，亮背景 + 低不透明度下也读得清 */
    val textCap: Color,
    val accent: Color,
    val accentGood: Color,
    val accentInfo: Color,
    val accentBad: Color,
    /** 码表环底环与刻度 */
    val ringTrack: Color,
    val ringTick: Color,
    /** 进度弧是否用渐变（原始皮肤：低段绿、高段橙，单色画） */
    val arcNormal: Color,
    val arcHot: Color,
    /** 左右竖向氛围灯：静止 / 行驶 / 急加速 / 刹车 */
    val barIdle: Color,
    val barMove: Color,
    val barBoost: Color,
    val barBrake: Color,
    /**
     * 是否「亮底」那一套（白天 / 手动亮色时用 [SkinDay]）。
     * 亮底：字/描边转深墨，玻璃卡转白，氛围灯与天气粒子一起压深，正文一律不加文字阴影。
     */
    val light: Boolean = false,
    /** 玻璃底色（暗底 rgb(12,17,23)；亮底白玻璃） */
    val glassTint: Color = Color(0xFF0C1117),
    val glassStroke: Color = Color(0x240C1117),
    /** 分隔线（顶栏竖线 / 明细行、三格之间的 1px 线） */
    val hair: Color = Color(0x1FFFFFFF),
    val hairSoft: Color = Color(0x12FFFFFF),
    /** 文字阴影：暗底是黑色投影，亮底是白色光晕（否则深字压在花底上会糊） */
    val shadow: Color = Color(0xCC000000),
    /** 七格功能格：底 / 描边 / 未点亮图标 / 未点亮名字 / 点亮名字 */
    val funcFill: Color = Color(0x09FFFFFF),
    val funcStroke: Color = Color(0x1AFFFFFF),
    val funcOff: Color = Color(0xFF8494A3),
    val funcOffText: Color = Color(0xFF8A99A8),
    val funcOnText: Color = Color(0xFFB9F5CE),
    /** 状态胶囊里的小字 / 粗体值（1.0 的 #CBD8E4 / #F7FBFF） */
    val chipName: Color = Color(0xFFCBD8E4),
    val chipVal: Color = Color(0xFFF7FBFF),
    /** footer 三段：标签 / 值 / 空值 */
    val footLabel: Color = Color(0xFFA3B3BF),
    val footValue: Color = Color(0xFFF2F8FA),
    val footDim: Color = Color(0xFF8494A3),
    /** SOC 分段条里没亮的那几格 */
    val segEmpty: Color = Color(0x1AFFFFFF)
)

/** 亮色主题（日间行车）—— 与 [SkinOrig] **同一份版面代码**，只换色板：
 *  - 底：冷白（#F8FBFF → #DCE7F0），像白天天空反光；卡片白玻璃压在壁纸上，仍是「玻璃卡」而不是纯白块；
 *  - 字：深墨 #0B1620 / #3E5265 / #78899A 三级，白天强光下对比比灰字更高；
 *  - accent 系整体压深一档（橙→#D95A00、绿→#12732F、青→#006A80、红→#BE2018），
 *    因为 #2FE3FF / #8CFF3D 这种荧光色在白底上等于「发光看不见」；
 *  - 环底/刻度改成半透明墨色，进度弧、两侧氛围灯同步压深；
 *  - 文字阴影一律透明（主人 2026-12-22 定的：亮底不要任何文字阴影）。 */
val SkinDay = ClusterSkin(
    id = "orig-day",
    name = "原始布局 · 日间亮色",
    bgTop = Color(0xFFF8FBFF),
    bgBottom = Color(0xFFDCE7F0),
    cardFill = Color(0xD9FFFFFF),
    cardStroke = Color(0x1A0A1520),
    textMain = Color(0xFF0B1620),
    textDim = Color(0xFF3E5265),
    textFaint = Color(0xFF78899A),
    textCap = Color(0xFF16242F),
    accent = Color(0xFFD95A00),
    accentGood = Color(0xFF12732F),
    accentInfo = Color(0xFF006A80),
    accentBad = Color(0xFFBE2018),
    ringTrack = Color(0x1F000000),
    ringTick = Color(0x52000000),
    arcNormal = Color(0xFF12732F),
    arcHot = Color(0xFFD95A00),
    barIdle = Color(0xFFA06A00),
    barMove = Color(0xFF12732F),
    barBoost = Color(0xFF5A28A8),
    barBrake = Color(0xFFBE2018),
    light = true,
    glassTint = Color(0xFFFFFFFF),
    glassStroke = Color(0x2E000000),
    hair = Color(0x33000000),
    hairSoft = Color(0x1F000000),
    shadow = Color.Transparent,
    funcFill = Color(0x14000000),
    funcStroke = Color(0x2B000000),
    funcOff = Color(0xFF334655),
    funcOffText = Color(0xFF2C3F4C),
    funcOnText = Color(0xFF126B2B),
    chipName = Color(0xFF2C3F4C),
    chipVal = Color(0xFF0B1620),
    footLabel = Color(0xFF334655),
    footValue = Color(0xFF08121A),
    footDim = Color(0xFF78899A),
    segEmpty = Color(0x2B000000)
)

/** 当前皮肤 → 亮底/暗底两套里挑一套（昼夜主题的唯一入口） */
fun ClusterSkin.resolved(lightBg: Boolean): ClusterSkin = if (lightBg && !light) SkinDay else if (!lightBg && light) SkinOrig else this

/** 亮底时把荧光色压深（氛围灯、天气雨丝共用），暗底原样返回 */
fun ClusterSkin.ink(c: Color, k: Float = 0.55f): Color =
    if (!light) c else Color(c.red * k, c.green * k, c.blue * k, c.alpha)

/** 第一套皮肤：原始（九号风黑玻璃 + 橙绿） */
val SkinOrig = ClusterSkin(
    id = "orig",
    name = "原始布局",
    bgTop = Color(0xFF05070A),
    bgBottom = Color(0xFF0B1016),
    // 卡片回到 b182 那种「黑玻璃」：半透明，背景光圈能透上来
    cardFill = Color(0xA80E141B),
    cardStroke = Color(0x240C1117),
    textMain = Color(0xFFE9F1F7),
    textDim = Color(0xFF8B99A7),
    textFaint = Color(0xFF5A6875),
    textCap = Color(0xFFE3ECF3),
    accent = Color(0xFFFF8A2B),
    accentGood = Color(0xFF8CFF3D),
    accentInfo = Color(0xFF2FE3FF),
    accentBad = Color(0xFFFF5C5C),
    ringTrack = Color(0x12FFFFFF),
    ringTick = Color(0x2EFFFFFF),
    arcNormal = Color(0xFF7BE07B),
    arcHot = Color(0xFFFF8A2B),
    barIdle = Color(0xFFFFE100),
    barMove = Color(0xFF7BE07B),
    barBoost = Color(0xFFB06BFF),
    barBrake = Color(0xFFFF3B30)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF7BE07B),
    onPrimary = Color(0xFF06210B),
    primaryContainer = Color(0xFF17351B),
    onPrimaryContainer = Color(0xFFB8F5B8),
    secondary = Color(0xFFFF8A2B),
    onSecondary = Color(0xFF2A1400),
    background = Color(0xFF05070A),
    onBackground = Color(0xFFE9F1F7),
    surface = Color(0xFF0E141B),
    onSurface = Color(0xFFE9F1F7),
    surfaceVariant = Color(0xFF141C24),
    onSurfaceVariant = Color(0xFF8B99A7),
    outline = Color(0xFF2A3540),
    error = Color(0xFFFF5C5C)
)

private val ClusterTypography = Typography().let { base ->
    base.copy(
        titleLarge = base.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        bodyMedium = base.bodyMedium.copy(fontSize = 14.sp),
        labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium)
    )
}

@Composable
fun ClusterTheme(content: @Composable () -> Unit) {
    isSystemInDarkTheme() // 仪表固定暗色，这里只为了让编译器不留未用警告
    MaterialTheme(colorScheme = DarkScheme, typography = ClusterTypography, content = content)
}
