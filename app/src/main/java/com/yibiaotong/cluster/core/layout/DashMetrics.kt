package com.yibiaotong.cluster.core.layout

import kotlin.math.max
import kotlin.math.min

/**
 * 卡内间距规范（**全局唯一来源**）。
 *
 * 布局 1 是逐轮打磨出来的：卡片内边距 15×10、标题带按字号推、正文区在标题下沿与底内缩之间等分、
 * 行高上限吃行高的 0.70、任何字号都不许压过下面那一行。
 * 以前这些数字散落在 `DashboardScreen.kt` 和 `DashboardM3.kt` 各自的绘制函数里，
 * 于是布局 2 换了一套卡尺寸之后，四行读数就挤成一坨、SOC 数字压在分段条上。
 *
 * 从 alpha50 起，**所有皮肤（布局 1 / 布局 2 / 以后新增的任何皮肤）都只能从这里取内边距**：
 *
 * ```kotlin
 * val c = DashMetrics.card(f.box("card.power"), u, f.sp("card.title"))
 * c.innerLeft / c.innerRight / c.bodyTop / c.bodyBottom / c.rowH(4) / c.rowTop(2, 4)
 * ```
 *
 * 这样卡换成什么尺寸都不会错位——间距是从卡片实际矩形和标题字号推出来的，不是写死的。
 */
object DashMetrics {

    // ------------------------------------------------------------ 单体柱状图刻度（照 1.0 真源）

    /**
     * 1.0 真源 `cellScale(arr)`（车机仪表-九号版.html 8389 行）唯一口径：
     * 以「20 串均值按 10mV 取整」为中心，上下各 50mV 作为量程（lo..hi）。
     *
     * 为什么不用 min→max 归一化：压差只有 4mV 时，归一化会把 4mV 拉满整根柱子（22%↔100%），
     * 看着像电池严重不均衡——这是把读数放大，不是画法。1.0 的固定 ±50mV 量程下，4mV 就是
     * 4% 的柱高差，真实、不夸张，也一眼能看出「很均衡」。
     */
    data class CellScale(val mid: Double, val lo: Double, val hi: Double)

    fun cellScale(cells: List<Double>): CellScale? {
        if (cells.isEmpty()) return null
        var sum = 0.0
        for (v in cells) sum += v
        val mid = Math.round(sum / cells.size * 100.0) / 100.0
        return CellScale(mid, mid - 0.05, mid + 0.05)
    }

    /** 1.0 真源 `cellPct(v, sc, 8, 100)`：v 映射到 [minPct, maxPct]（0.08..1），超出量程夹到端点 */
    fun cellPct(v: Double, sc: CellScale, minPct: Float = 0.08f, maxPct: Float = 1f): Float {
        val p = ((v - sc.lo) / (sc.hi - sc.lo)).toFloat()
        if (p.isNaN()) return minPct
        return p.coerceIn(minPct, maxPct)
    }

    /** 卡片左右内边距（设计值，布局 1 打磨结果） */
    const val CARD_PAD_X = 15f

    /** 卡片上下内边距（设计值） */
    const val CARD_PAD_Y = 10f

    /** 内边距下限/上限：极小或极大的屏上也不至于没边、也不至于边比内容宽 */
    const val MIN_PAD_X = 8f
    const val MAX_PAD_X = 26f
    const val MIN_PAD_Y = 6f
    const val MAX_PAD_Y = 20f

    /** 行高上限系数：正文一行里的字号最多占行高的这个比例（布局 1 的 kvCap 规则） */
    const val ROW_TEXT_CAP = 0.70f

    /** 标题行高系数：标题占的高度 = 标题字号 × 该系数 */
    const val TITLE_LINE = 1.55f

    fun padX(u: Float): Float = (CARD_PAD_X * u).coerceIn(MIN_PAD_X, MAX_PAD_X)

    fun padY(u: Float): Float = (CARD_PAD_Y * u).coerceIn(MIN_PAD_Y, MAX_PAD_Y)

    /**
     * 解一张卡的内部栅格。
     *
     * @param box       卡片矩形（dp）
     * @param u         版面缩放单位（= min(w/设计宽, h/设计高)，**不含用户字号缩放**）
     * @param titleSp   标题字号（已含用户字号缩放，dp/sp）
     */
    fun card(box: Box, u: Float, titleSp: Float): Card {
        val px = padX(u)
        val py = padY(u)
        val tLine = titleSp * TITLE_LINE
        // 标题带高度不许超过卡高的 34%（小卡里标题不能吃掉正文）
        val titleH = min(tLine + py, box.h * 0.34f).coerceAtLeast(py + titleSp * 1.05f)
        return Card(box, px, py, titleH, titleSp, u)
    }

    /**
     * 一张卡的内部栅格。所有坐标都是 dp，原点与卡一致，取用时乘 density 即可。
     */
    class Card(
        val box: Box,
        val padX: Float,
        val padY: Float,
        /** 标题带高：从卡顶到正文区上沿 */
        val titleH: Float,
        val titleSp: Float,
        /** 版面缩放单位：卡内任何「设计值 dp」都要乘它，否则大屏上字不跟着长 */
        val u: Float
    ) {
        val innerLeft: Float get() = box.x + padX
        val innerRight: Float get() = box.right - padX
        val innerW: Float get() = (innerRight - innerLeft).coerceAtLeast(1f)

        /** 标题文字的基线区（左上 y） */
        val titleY: Float get() = box.y + padY * 0.72f

        /** 正文区上沿 */
        val bodyTop: Float get() = box.y + titleH

        /** 正文区下沿 */
        val bodyBottom: Float get() = box.bottom - padY

        val bodyH: Float get() = (bodyBottom - bodyTop).coerceAtLeast(1f)
        val bodyCx: Float get() = (innerLeft + innerRight) / 2f

        /** n 等分时的行高（可选行间距） */
        fun rowH(n: Int, gap: Float = 0f): Float =
            ((bodyH - gap * (n - 1).coerceAtLeast(0)) / n.coerceAtLeast(1)).coerceAtLeast(1f)

        /** 第 i 行的上沿 */
        fun rowTop(i: Int, n: Int, gap: Float = 0f): Float =
            bodyTop + i * (rowH(n, gap) + gap)

        /** 第 i 行的竖直中心 */
        fun rowCy(i: Int, n: Int, gap: Float = 0f): Float =
            rowTop(i, n, gap) + rowH(n, gap) / 2f

        /** 行内字号上限：一行字最高只能占行高的 [ROW_TEXT_CAP] */
        fun rowTextCap(n: Int, gap: Float = 0f): Float = rowH(n, gap) * ROW_TEXT_CAP

        /** 把正文区按高度切成上下两块，top 占 [weight] 比例（用于大数字 + 四行读数这种） */
        fun splitBody(topWeight: Float, gap: Float = 0f): Pair<Box, Box> {
            val h = (bodyH - gap).coerceAtLeast(2f)
            val h1 = h * topWeight.coerceIn(0.05f, 0.95f)
            val a = Box(innerLeft, bodyTop, innerW, h1)
            val b = Box(innerLeft, bodyTop + h1 + gap, innerW, h - h1)
            return a to b
        }
    }
}
