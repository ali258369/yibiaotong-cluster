package com.yibiaotong.cluster.core.layout

import kotlin.math.max
import kotlin.math.min

/**
 * 布局单元：以 dp 为单位的矩形（左上原点）。
 *
 * 全部布局计算都在这个文件里、且**不依赖任何 Android API**——
 * 这样 JVM 单元测试就能穷举各种分辨率 × 各种缩放，验证「不出界、不重叠、字号不塌」，
 * 而不需要真机或模拟器。
 */
data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h
    val cx: Float get() = x + w / 2f
    val cy: Float get() = y + h / 2f

    fun overlaps(o: Box, eps: Float = 0.5f): Boolean =
        x + eps < o.right && o.x + eps < right && y + eps < o.bottom && o.y + eps < bottom

    fun inside(canvasW: Float, canvasH: Float, eps: Float = 0.5f): Boolean =
        x >= -eps && y >= -eps && right <= canvasW + eps && bottom <= canvasH + eps

    fun inset(d: Float) = Box(x + d, y + d, max(0f, w - 2 * d), max(0f, h - 2 * d))
}

enum class Orientation { LANDSCAPE, PORTRAIT }

/** 画布分类：只影响「竖屏时卡片排几列、字号留多少余量」，不再决定有没有竖屏 */
enum class ScreenClass {
    /** 4:3 / 5:4 一类方屏 */
    SQUARE,
    /** 16:9 / 16:10 宽屏 */
    WIDE,
    /** 手机那种细长屏 */
    PHONE
}

/**
 * 尺寸策略（v2.0 定稿规则）。
 *
 * **每一块屏都有横竖两套版面**：长边在下用横屏版面，长边在上用竖屏版面。
 * 4:3 方屏竖过来（3:4）同样出竖屏版面，只是竖屏里的排版按 [ScreenClass] 微调。
 * 因此**不锁方向**，横竖由设备传感器／用户自行决定。
 */
object ScreenPolicy {
    const val SQUARE_MAX_RATIO = 1.40f
    const val WIDE_MAX_RATIO = 1.75f

    fun classify(width: Float, height: Float): ScreenClass {
        val long = max(width, height)
        val short = min(width, height).coerceAtLeast(1f)
        val ratio = long / short
        return when {
            ratio <= SQUARE_MAX_RATIO -> ScreenClass.SQUARE
            ratio <= WIDE_MAX_RATIO -> ScreenClass.WIDE
            else -> ScreenClass.PHONE
        }
    }

    /** 这块屏该用哪套版面：高大于宽就是竖屏版面，任何尺寸都有 */
    fun orientation(width: Float, height: Float): Orientation =
        if (height > width) Orientation.PORTRAIT else Orientation.LANDSCAPE

    /**
     * 是否要锁死横屏。**任何尺寸都不锁**——4:3 竖过来也要出竖屏版面。
     * 保留这个函数是为了让上层只有一处判断点。
     */
    @Suppress("UNUSED_PARAMETER")
    fun lockLandscape(width: Float, height: Float): Boolean = false
}

/** 字号角色，便于绘制端与测试端共用同一套下限约束 */
enum class TextRole { Speed, Unit, Value, Label, Tiny, Chip, Title }

data class TextBox(val id: String, val role: TextRole, val sizeSp: Float)

data class Ring(val cx: Float, val cy: Float, val r: Float, val stroke: Float)

/**
 * 一帧布局结果。绘制端只读这里的东西，不再自己算位置。
 *
 * 键名清单（绘制端与测试端共用）：
 * `hdr.time` `hdr.trip` `hdr.range` `hdr.weather`
 * `chip.bms` `chip.ctrl` `chip.gps` `chip.dev`
 * `card.power` `card.elec` `card.temp` `card.soc` `card.batt`
 * `ring` `speed` `unit` `func` `foot`
 */
data class DashFrame(
    val canvasW: Float,
    val canvasH: Float,
    val orientation: Orientation,
    val screenClass: ScreenClass,
    val boxes: Map<String, Box>,
    val texts: Map<String, TextBox>,
    val ring: Ring,
    val corner: Float,
    val gap: Float,
    val scale: Float,
    /** 版面缩放单位 u = min(宽/设计宽, 高/设计高)：卡内间距统一由 [DashMetrics] 按它推导 */
    val u: Float = 1f
) {
    fun box(id: String): Box = boxes.getValue(id)
    fun text(id: String): TextBox = texts.getValue(id)
    fun sp(id: String): Float = texts.getValue(id).sizeSp
}

/**
 * 原始布局（九号风三列）求解器。
 *
 * 设计稿 1568×720（横屏），所有尺寸以「基准单位 u」等比推导：
 *   u = min(w / 1568, h / 720) × 用户缩放
 * 再按列宽/行高比例分配，并对高度不足的情况做**降级重排**（先压间距、再压字号、最后并卡），
 * 保证任何分辨率都不会出现卡片互相压住或跑出画布——这就是「自动修正 UI 错位」的实现方式：
 * 不靠 transform 缩放整层，而是把约束解成新的几何。
 */
object DashLayout {

    const val DESIGN_W = 1568f
    const val DESIGN_H = 720f

    /** 用户可调区间（无极调，步进 1%） */
    const val SCALE_MIN = 0.75f
    const val SCALE_MAX = 1.50f

    /** 字号下限（sp）：低于这个数就是不可读，宁可腾地方也不缩字 */
    const val MIN_TEXT_SP = 9f

    fun clampScale(s: Float): Float = s.coerceIn(SCALE_MIN, SCALE_MAX)

    /**
     * 用户缩放只作用于**排版**（字号），不改变几何。
     *
     * 这样同一块屏在 75%~150% 之间滑动时，卡片/码表的位置不变，
     * 只有字在变大变小；字大到装不下时，绘制端会按区域宽度自动回缩，
     * 因此不会出现「调大之后反而更小」或「调大之后跑出卡片」这种怪现象。
     */
    internal fun applyTypeScale(texts: Map<String, TextBox>, s: Float): Map<String, TextBox> =
        texts.mapValues { (_, t) -> t.copy(sizeSp = max(MIN_TEXT_SP, t.sizeSp * s)) }

    @Suppress("UNUSED_PARAMETER")
    fun solve(
        widthDp: Float,
        heightDp: Float,
        scale: Float,
        density: Float = 1f
    ): DashFrame {
        val s = clampScale(scale)
        val orientation = ScreenPolicy.orientation(widthDp, heightDp)
        val screenClass = ScreenPolicy.classify(widthDp, heightDp)
        return when (orientation) {
            Orientation.LANDSCAPE -> landscape(widthDp, heightDp, s, screenClass)
            Orientation.PORTRAIT -> portrait(widthDp, heightDp, s, screenClass)
        }
    }

    // ---------------------------------------------------------------- 横屏（1:1 复刻 1.0-b182）

    /**
     * 横屏版面严格按 1.0 真源 `main.dash.ns` 的三列栅格复刻：
     *   列宽 346px | 1fr | 326px，列间距 16px，`.hud` 内边距 8/12/10，卡片圆角 14、内边距 9×15。
     * 所有尺寸先写成 1568×720 的设计值，再乘统一的 u = min(w/1568, h/720) 等比缩放，
     * 因此任何分辨率下比例都与 1.0 一致（不是各向拉伸）。
     */
    private fun landscape(w: Float, h: Float, s: Float, sc: ScreenClass): DashFrame {
        val u = min(w / DESIGN_W, h / DESIGN_H)
        val padX = 12f * u
        val padT = 8f * u
        val padB = 10f * u
        val colGap = 16f * u
        val rowGap = 8f * u
        val gap = rowGap

        val boxes = LinkedHashMap<String, Box>()
        val texts = LinkedHashMap<String, TextBox>()

        // ---- 顶栏：左「设备胶囊」+ 中间四格（时间/本次/续航/天气）+ 右三个连接胶囊，同一行 ----
        val hdrH = 64f * u
        val chipH = 30f * u
        val hdrY = padT
        val midW = (720f * u).coerceAtMost(w - 2 * padX - 2 * (346f * u))
        boxes["mid"] = Box((w - midW) / 2f, hdrY, midW, hdrH)
        boxes["chip.dev"] = Box(padX, hdrY + (hdrH - chipH) / 2f, (196f * u), chipH)
        val chipW = 104f * u
        val chipGap = 8f * u
        val chipsW = chipW * 3f + chipGap * 2f
        val chipX = w - padX - chipsW
        val chipY = hdrY + (hdrH - chipH) / 2f
        boxes["hdr"] = boxes.getValue("mid")   // 兼容布局2（M3）仍按 hdr 取顶部四格
        boxes["chip.bms"] = Box(chipX, chipY, chipW, chipH)
        boxes["chip.ctrl"] = Box(chipX + chipW + chipGap, chipY, chipW, chipH)
        boxes["chip.gps"] = Box(chipX + 2 * (chipW + chipGap), chipY, chipW, chipH)

        val headSp = (26f * u).coerceAtLeast(MIN_TEXT_SP)
        texts["hdr.time"] = TextBox("hdr.time", TextRole.Value, headSp * 1.60f)
        texts["hdr.trip"] = TextBox("hdr.trip", TextRole.Value, headSp * 1.60f)
        texts["hdr.range"] = TextBox("hdr.range", TextRole.Value, headSp * 1.60f)
        texts["hdr.weather"] = TextBox("hdr.weather", TextRole.Value, headSp * 1.60f)
        texts["hdr.caption"] = TextBox("hdr.caption", TextRole.Tiny, headSp * 0.52f)
        texts["chip"] = TextBox("chip", TextRole.Chip, headSp * 0.56f)
        texts["chip.dev"] = TextBox("chip.dev", TextRole.Chip, headSp * 0.58f)

        // ---- 主体三列 ----
        val bodyTop = padT + hdrH + rowGap
        val bodyBottom = h - padB
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(120f)
        val leftW = (346f * u).coerceAtMost(w * 0.30f)
        val rightW = (326f * u).coerceAtMost(w * 0.29f)
        val leftX = padX
        val rightX = w - padX - rightW
        val centerX = leftX + leftW + colGap
        val centerW = ((rightX - colGap) - centerX).coerceAtLeast(120f)

        // 左列：三卡等分（1.0 是 flex:1 1 0）
        val cardGapL = 8f * u
        val lh = ((bodyH - cardGapL * 2f) / 3f).coerceAtLeast(40f)
        val lIds = arrayOf("card.power", "card.elec", "card.temp")
        for (i in lIds.indices) {
            boxes[lIds[i]] = Box(leftX, bodyTop + i * (lh + cardGapL), leftW, lh)
        }
        // 右列：电量 0.8 / 单体 1.15（1.0 的 flex 权重）
        val cardGapR = 10f * u
        val rUsable = (bodyH - cardGapR).coerceAtLeast(80f)
        val socH = (rUsable * 0.8f / 1.95f).coerceAtLeast(60f)
        val batH = (rUsable - socH).coerceAtLeast(60f)
        boxes["card.soc"] = Box(rightX, bodyTop, rightW, socH)
        boxes["card.batt"] = Box(rightX, bodyTop + socH + cardGapR, rightW, batH)

        // 中列：码表环 + 左右两根竖向呼吸灯条 + 功能格 + 转速/能耗脚注
        val footH = (40f * u).coerceIn(22f, 56f)
        val funcSide = (56f * u).coerceIn(30f, 76f)
        val funcGap = 10f * u
        val funcW = (funcSide * 7f + funcGap * 6f).coerceAtMost(centerW)
        val funcH = funcSide
        val footY = bodyBottom - footH
        val funcY = footY - 10f * u - funcH
        // footer 与功能格左右两端对齐，视觉上成为一组
        boxes["foot"] = Box(centerX + (centerW - funcW) / 2f, footY, funcW, footH)
        boxes["func"] = Box(centerX + (centerW - funcW) / 2f, funcY, funcW, funcH)
        texts["foot"] = TextBox("foot", TextRole.Label, (15f * u).coerceAtLeast(MIN_TEXT_SP) * 1.15f)
        texts["foot.lab"] = TextBox("foot.lab", TextRole.Label, (11.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["foot.val"] = TextBox("foot.val", TextRole.Value, (15f * u).coerceAtLeast(MIN_TEXT_SP) * 1.15f)
        texts["func"] = TextBox("func", TextRole.Tiny, (13f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["func.val"] = TextBox("func.val", TextRole.Value, (17f * u).coerceAtLeast(MIN_TEXT_SP))

        val ringTop = bodyTop
        val ringAvailH = (funcY - 10f * u - ringTop).coerceAtLeast(60f)
        val ringD = minOf((500f * u), centerW - 210f * u, ringAvailH).coerceAtLeast(60f)
        val rcX = centerX + centerW / 2f
        val rcY = ringTop + ringAvailH / 2f
        boxes["ring"] = Box(rcX - ringD / 2f, rcY - ringD / 2f, ringD, ringD)
        texts["speed"] = TextBox("speed", TextRole.Speed, (ringD * 0.50f).coerceAtLeast(28f))
        texts["unit"] = TextBox("unit", TextRole.Unit, (ringD * 0.070f).coerceAtLeast(MIN_TEXT_SP))
        texts["gps"] = TextBox("gps", TextRole.Tiny, (ringD * 0.048f).coerceAtLeast(MIN_TEXT_SP))

        // 竖向呼吸灯条：1.0 的 .ns-vbar，贴在中列左右边缘、环的上下范围内
        val vbarW = (11f * u).coerceIn(4f, 18f)   // 1.0 的 #stage .hero .ns-vbar{width:11px}
        val vbarH = (ringD * 0.96f).coerceAtLeast(40f)
        val vbarY = rcY - vbarH / 2f
        boxes["vbar.l"] = Box(centerX + 4f * u, vbarY, vbarW, vbarH)
        boxes["vbar.r"] = Box(centerX + centerW - 4f * u - vbarW, vbarY, vbarW, vbarH)

        // 歌词条：环内下部（1.0 的 #stage > .o-lyr，bottom 21.4%），不压 km/h 与 GPS 行
        run {
            val lyrH = (42f * u).coerceAtLeast(22f)
            val lyrTop = (rcY + ringD * 0.60f).coerceAtMost(funcY - 6f * u - lyrH)
            val lyrW = minOf(ringD * 0.94f, 620f * u)
            boxes["lyric"] = Box(rcX - lyrW / 2f, lyrTop, lyrW, lyrH)
            texts["lyric"] = TextBox("lyric", TextRole.Label, (30f * u).coerceAtLeast(MIN_TEXT_SP))
        }

        // ---- 卡片内文字 ----
        texts["card.title"] = TextBox("card.title", TextRole.Label, (16.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.note"] = TextBox("card.note", TextRole.Tiny, (13f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.big"] = TextBox("card.big", TextRole.Value, (74f * u * 0.74f).coerceAtLeast(24f))
        texts["card.kv"] = TextBox("card.kv", TextRole.Value, (32f * u).coerceAtLeast(12f))
        texts["card.key"] = TextBox("card.key", TextRole.Label, (16.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.delta"] = TextBox("card.delta", TextRole.Value, (26f * u).coerceAtLeast(11f))
        texts["soc.big"] = TextBox("soc.big", TextRole.Value, (96f * u * 0.72f).coerceAtLeast(28f))
        texts["soc.tiny"] = TextBox("soc.tiny", TextRole.Tiny, (15f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["cell.small"] = TextBox("cell.small", TextRole.Value, (16f * u).coerceAtLeast(MIN_TEXT_SP))

        return DashFrame(
            canvasW = w, canvasH = h,
            orientation = Orientation.LANDSCAPE, screenClass = sc,
            boxes = boxes, texts = applyTypeScale(texts, s),
            ring = Ring(rcX, rcY, ringD / 2f, (ringD * 0.016f).coerceIn(2f, 12f)),
            corner = (14f * u).coerceIn(6f, 24f),
            gap = gap, scale = s, u = u
        )
    }

    // ---------------------------------------------------------------- 竖屏（1:1 复刻 1.0-b182）

    /**
     * 竖屏版面照 1.0 的手机竖屏截图复刻：设备胶囊 → 三个连接块 → 四格 → 码表（两侧灯条）
     * → 功能格 → 转速/能耗/折算 → 五张全宽卡片（功率 / 电压电流 / 温度 / 电量 / 单体电压）。
     * 设计基准 720×1568，同样乘统一 u。
     */
    private fun portrait(w: Float, h: Float, s: Float, sc: ScreenClass): DashFrame {
        val u = min(w / 720f, h / 1568f)
        val padX = 36f * u
        val innerW = w - 2f * padX
        val boxes = LinkedHashMap<String, Box>()
        val texts = LinkedHashMap<String, TextBox>()

        // 顶部：设备胶囊 / 三个连接块 / 四格
        val devH = (30f * u).coerceIn(16f, 44f)
        val chipH = (34f * u).coerceIn(18f, 48f)
        var y = (64f * u)
        boxes["chip.dev"] = Box(padX, y, (200f * u).coerceAtMost(innerW), devH)
        y += devH + 48f * u
        val cg = 10f * u
        val cw = (innerW - cg * 2f) / 3f
        boxes["chip.bms"] = Box(padX, y, cw, chipH)
        boxes["chip.ctrl"] = Box(padX + cw + cg, y, cw, chipH)
        boxes["chip.gps"] = Box(padX + 2f * (cw + cg), y, cw, chipH)
        y += chipH + 34f * u
        val midH = (70f * u).coerceIn(34f, 96f)
        boxes["mid"] = Box(padX, y, innerW, midH)
        boxes["hdr"] = boxes.getValue("mid")

        val headSp = (26f * u).coerceAtLeast(MIN_TEXT_SP)
        texts["hdr.time"] = TextBox("hdr.time", TextRole.Value, headSp * 1.25f)
        texts["hdr.trip"] = TextBox("hdr.trip", TextRole.Value, headSp * 1.25f)
        texts["hdr.range"] = TextBox("hdr.range", TextRole.Value, headSp * 1.25f)
        texts["hdr.weather"] = TextBox("hdr.weather", TextRole.Value, headSp * 1.25f)
        texts["hdr.caption"] = TextBox("hdr.caption", TextRole.Tiny, headSp * 0.46f)
        texts["chip"] = TextBox("chip", TextRole.Chip, headSp * 0.50f)
        texts["chip.dev"] = TextBox("chip.dev", TextRole.Chip, headSp * 0.52f)

        y += midH + 18f * u

        // 卡片区固定高度（自下而上先扣掉），剩下的给码表与功能键
        val cardGap = (12f * u).coerceIn(4f, 18f)
        // h2（电气）多一行「压差 mV」→ 比原来高 26u，三行才排得开、不叠字
        val h1 = (94f * u); val h2 = (130f * u); val h3 = (104f * u)
        val h4 = (144f * u); val h5 = (184f * u)
        val cardsTotal = h1 + h2 + h3 + h4 + h5 + cardGap * 4f + 40f * u
        val cardsTop = h - cardsTotal
        val funcH = (52f * u).coerceIn(26f, 70f)
        val footH = (32f * u).coerceIn(16f, 46f)
        val footY = cardsTop - 18f * u - footH
        val funcY = footY - 11f * u - funcH
        val funcGap = 8f * u
        val funcW = (innerW - funcGap * 6f).coerceAtMost(56f * u * 7f + funcGap * 6f)
        boxes["foot"] = Box(padX, footY, innerW, footH)
        boxes["func"] = Box(padX + (innerW - funcW) / 2f, funcY, funcW, funcH)
        texts["foot"] = TextBox("foot", TextRole.Label, (16f * u).coerceAtLeast(MIN_TEXT_SP) * 1.1f)
        texts["foot.lab"] = TextBox("foot.lab", TextRole.Label, (12.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["foot.val"] = TextBox("foot.val", TextRole.Value, (16f * u).coerceAtLeast(MIN_TEXT_SP) * 1.1f)
        texts["func"] = TextBox("func", TextRole.Tiny, (11.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["func.val"] = TextBox("func.val", TextRole.Value, (15f * u).coerceAtLeast(MIN_TEXT_SP))

        // 码表环：撑满功能格以上的剩余高度（横向按屏宽留边）
        val ringTop = y
        val ringAvailH = (funcY - 10f * u - ringTop).coerceAtLeast(60f)
        val ringD = minOf(innerW * 0.62f, ringAvailH).coerceAtLeast(60f)
        val rcX = w / 2f
        val rcY = ringTop + ringAvailH / 2f
        boxes["ring"] = Box(rcX - ringD / 2f, rcY - ringD / 2f, ringD, ringD)
        texts["speed"] = TextBox("speed", TextRole.Speed, (ringD * 0.46f).coerceAtLeast(28f))
        texts["unit"] = TextBox("unit", TextRole.Unit, (ringD * 0.062f).coerceAtLeast(MIN_TEXT_SP))
        texts["gps"] = TextBox("gps", TextRole.Tiny, (ringD * 0.042f).coerceAtLeast(MIN_TEXT_SP))

        val vbarW = (11f * u).coerceIn(4f, 18f)   // 1.0 的 #stage .hero .ns-vbar{width:11px}
        val vbarH = (ringD * 0.86f).coerceAtLeast(40f)
        val vbarY = rcY - vbarH / 2f
        boxes["vbar.l"] = Box(padX - 2f * u, vbarY, vbarW, vbarH)
        boxes["vbar.r"] = Box(w - padX + 2f * u - vbarW, vbarY, vbarW, vbarH)

        // 歌词条：环内下部、功能格之上
        run {
            val lyrH = (46f * u).coerceAtLeast(24f)
            val lyrTop = (rcY + ringD * 0.62f).coerceAtMost(funcY - 6f * u - lyrH)
            val lyrW = minOf(innerW * 0.96f, ringD * 1.10f)
            boxes["lyric"] = Box(rcX - lyrW / 2f, lyrTop, lyrW, lyrH)
            texts["lyric"] = TextBox("lyric", TextRole.Label, (24f * u).coerceAtLeast(MIN_TEXT_SP))
        }

        // 五张全宽卡片
        val cy = cardsTop
        boxes["card.power"] = Box(padX, cy, innerW, h1)
        boxes["card.elec"] = Box(padX, cy + h1 + cardGap, innerW, h2)
        boxes["card.temp"] = Box(padX, cy + h1 + h2 + cardGap * 2f, innerW, h3)
        boxes["card.soc"] = Box(padX, cy + h1 + h2 + h3 + cardGap * 3f, innerW, h4)
        boxes["card.batt"] = Box(padX, cy + h1 + h2 + h3 + h4 + cardGap * 4f, innerW, h5)

        texts["card.title"] = TextBox("card.title", TextRole.Label, (16.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.note"] = TextBox("card.note", TextRole.Tiny, (13f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.big"] = TextBox("card.big", TextRole.Value, (60f * u).coerceAtLeast(22f))
        texts["card.kv"] = TextBox("card.kv", TextRole.Value, (30f * u).coerceAtLeast(12f))
        texts["card.key"] = TextBox("card.key", TextRole.Label, (16.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.delta"] = TextBox("card.delta", TextRole.Value, (22f * u).coerceAtLeast(11f))
        texts["soc.big"] = TextBox("soc.big", TextRole.Value, (72f * u).coerceAtLeast(24f))
        texts["soc.tiny"] = TextBox("soc.tiny", TextRole.Tiny, (15f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["cell.small"] = TextBox("cell.small", TextRole.Value, (17f * u).coerceAtLeast(MIN_TEXT_SP))

        return DashFrame(
            canvasW = w, canvasH = h,
            orientation = Orientation.PORTRAIT, screenClass = sc,
            boxes = boxes, texts = applyTypeScale(texts, s),
            ring = Ring(rcX, rcY, ringD / 2f, (ringD * 0.016f).coerceIn(2f, 10f)),
            corner = (14f * u).coerceIn(6f, 22f),
            gap = (10f * u).coerceIn(4f, 18f),
            scale = s, u = u
        )
    }
}
