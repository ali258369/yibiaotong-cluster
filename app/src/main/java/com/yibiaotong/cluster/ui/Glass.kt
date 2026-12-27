package com.yibiaotong.cluster.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.yibiaotong.cluster.core.layout.Box as LBox
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 磨砂玻璃（1.0 的 `--glassTint / --glassA / --glassBlur` 那一套，逐值照抄）。
 *
 * 1.0 的真源（车机仪表-九号版.html 4168 / 4214 / 4217 / 9301）：
 *   :root{--glassTint:12,17,23;}
 *   background: rgba(var(--glassTint), var(--glassA))
 *   border-color: rgba(var(--glassTint), .14)
 *   backdrop-filter: blur(var(--glassBlur,14px)) saturate(1.15)
 *   滑块写值：--glassA = clamp(.08, cardA/100, .97)
 *
 * 也就是**一层直给**：滑块多少就是多少，没有曲线、没有地板、没有另加遮罩。
 * 卡片、右列明细、左上设备胶囊、三枚状态胶囊全部用同一个 alpha —— 这才是「一起变」。
 *
 * 做法（不用 RenderEffect，API 28 也能跑）：
 * 1. 底图事先在 IO 线程做「缩小 → 盒式模糊 → 放大」，得到一张模糊版；
 * 2. 每张卡片按背景的 cover 映射，取自己那一块模糊像素画在自己圆角矩形里；
 * 3. 上面压一层 rgba(12,17,23,a)，再补 1dp 描边（描边也是这层深色，不是白线）。
 */
data class Backdrop(val bmp: ImageBitmap, val k: Float, val ox: Float, val oy: Float)

/**
 * 1.0 #coverShade 的竖向渐变：rgba(3,7,9,.70) → .42 → .38 → .80（整幅画布坐标）。
 * [light] 为亮色主题时换成同一支白色渐变：白天亮色主题下封面还要压成暗底，字就整片糊了。
 */
fun coverShadeBrush(h: Float, light: Boolean = false): Brush {
    val base = if (light) Color(0xFFF6FAFD) else Color(0xFF030709)
    val a0 = if (light) 0.80f else 0.70f
    val a1 = if (light) 0.55f else 0.42f
    val a2 = if (light) 0.50f else 0.38f
    val a3 = if (light) 0.86f else 0.80f
    return Brush.verticalGradient(
        0.00f to base.copy(alpha = a0),
        0.26f to base.copy(alpha = a1),
        0.58f to base.copy(alpha = a2),
        1.00f to base.copy(alpha = a3),
        startY = 0f, endY = if (h > 1f) h else 1f
    )
}

/** 滑块映射：--glassA = clamp(0, cardA/100, .97)，直给（下限按用户要求从 1.0 的 .08 放开到 0） */
fun glassTintAlpha(a: Float): Float = a.coerceIn(0f, 0.97f)

/** 按 cover 规则算背景图相对画布的映射（与 DashboardScreen.drawBackdrop 一致） */
fun backdropOf(bmp: ImageBitmap?, w: Float, h: Float): Backdrop? {
    if (bmp == null || bmp.width <= 0 || bmp.height <= 0 || w <= 0f || h <= 0f) return null
    val iw = bmp.width.toFloat()
    val ih = bmp.height.toFloat()
    val k = max(w / iw, h / ih)
    val dw = iw * k
    val dh = ih * k
    return Backdrop(bmp, k, (w - dw) / 2f, (h - dh) / 2f)
}

/**
 * 画一张磨砂卡：模糊底 → 半透明深色 → 描边。
 * @param tint 卡片底色（深色，一般用 #0A0E13 一类）
 * @param alpha 卡片不透明度（0~1，内部映射到 0.28~0.90 的深色层）
 * @param dim 底层图被压暗的强度：1.0 的 backdrop-filter 模糊的是「已经压暗过」的底图，这里补上同一层
 * @param coverShade 当前底层是专辑封面：封面上面还压着 #coverShade 竖向渐变，卡片里也要跟着压
 */
fun DrawScope.drawGlassCard(
    b: LBox,
    d: Float,
    cornerDp: Float,
    backdrop: Backdrop?,
    tint: Color,
    alpha: Float,
    stroke: Color,
    dim: Float = 0f,
    coverShade: Boolean = false,
    /** 亮色主题：卡片里补的那层底图遮罩也要跟着变白，否则白卡里会透出一块深色「脏块」 */
    light: Boolean = false
) {
    val x = b.x * d
    val y = b.y * d
    val w = b.w * d
    val h = b.h * d
    if (w <= 1f || h <= 1f) return
    val r = cornerDp * d
    val rr = RoundRect(Rect(x, y, x + w, y + h), CornerRadius(r, r))
    val path = Path().apply { addRoundRect(rr) }

    val ta = glassTintAlpha(alpha)
    // 0%~8% 这一段的连续过渡：滑块放开到 0% 后，卡片里「磨砂底图 + 暗化」这两层要跟着一起淡出，
    // 否则 0% 时卡片底那层暗化还在、卡片位置会留一块比周围更暗的方块。≥8% 时 k=1，与 1.0 完全一致。
    val k = (ta / 0.08f).coerceIn(0f, 1f)

    if (k > 0f) clipPath(path) {
        // 1) 底图的模糊像素：只取卡片覆盖的那一块，起止坐标按 cover 映射换算
        val bd = backdrop
        if (bd != null) {
            val bmp = bd.bmp
            val sxF = (x - bd.ox) / bd.k
            val syF = (y - bd.oy) / bd.k
            val swF = w / bd.k
            val shF = h / bd.k
            val sx = sxF.coerceIn(0f, (bmp.width - 1).toFloat())
            val sy = syF.coerceIn(0f, (bmp.height - 1).toFloat())
            val sw = swF.coerceIn(1f, bmp.width - sx)
            val sh = shF.coerceIn(1f, bmp.height - sy)
            drawImage(
                image = bmp,
                srcOffset = IntOffset(sx.roundToInt(), sy.roundToInt()),
                srcSize = IntSize(sw.roundToInt().coerceAtLeast(1), sh.roundToInt().coerceAtLeast(1)),
                dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
                alpha = k
            )
        }
        // 1.5) 底层图自己带的遮罩：暗化（底图）或 #coverShade（专辑封面）。
        //      1.0 的 backdrop-filter 模糊的是「已叠好遮罩」的那一层，所以这里必须先补上，
        //      否则卡片会比周围亮一截、还会露出被封面盖住的壁纸。
        if (coverShade) drawRect(brush = coverShadeBrush(size.height, light), alpha = k)
        if (dim > 0f) {
            val scrim = if (light) Color(0xFFF7FAFD) else Color(0xFF05070A)
            drawRect(scrim.copy(alpha = dim.coerceIn(0f, 0.92f) * k))
        }
        // 2) 半透明底色：这是唯一决定「有多透」的一层，磨砂感来自上面那张模糊底图
        drawRect(tint.copy(alpha = ta))
    }
    // 3) 描边（画在裁剪之外，避免被自身 clip 切掉一半）；0% 时只剩这一圈 1px 描边
    drawRoundRect(stroke, Offset(x, y), Size(w, h), CornerRadius(r, r), style = Stroke(1f * d))
}

/** 小控件（功能格、状态胶囊）用同一条透明度曲线，保证和卡片同步 */
fun DrawScope.drawGlassSlab(
    x: Float, y: Float, w: Float, h: Float, corner: Float,
    tint: Color, alpha: Float
) {
    if (w <= 1f || h <= 1f) return
    val path = Path().apply {
        addRoundRect(RoundRect(Rect(x, y, x + w, y + h), CornerRadius(corner, corner)))
    }
    clipPath(path) {
        drawRect(tint.copy(alpha = glassTintAlpha(alpha)))
    }
}

/** 磨砂：缩小 → 两遍盒式模糊 → 放大（纯 Kotlin，API 28 可用，不需要 RenderScript） */
object Frost {
    /** 磨砂底图长边上限：模糊以后本来就没有细节，1600 已经过剩，再大只是白吃内存 */
    private const val MAX_SIDE = 1600

    fun of(src: Bitmap, strength: Float): Bitmap {
        val s = strength.coerceIn(0f, 1f)
        // 先按长边封顶缩一次：4K 壁纸/专辑封面直接算，几百万像素的临时位图很容易 OOM
        val longSide = max(src.width, src.height)
        val base: Bitmap = if (longSide > MAX_SIDE) {
            val k = MAX_SIDE.toFloat() / longSide
            Bitmap.createScaledBitmap(
                src,
                (src.width * k).toInt().coerceAtLeast(1),
                (src.height * k).toInt().coerceAtLeast(1),
                true
            )
        } else src
        try {
            // 强度 0 只缩一点；强度 1 缩到 1/24，基本看不清内容，只剩色块
            val div = (3f + 21f * s).toInt().coerceAtLeast(1)
            val sw = max(1, base.width / div)
            val sh = max(1, base.height / div)
            val small = Bitmap.createScaledBitmap(base, sw, sh, true)
            val blurred = boxBlur(boxBlur(small, if (s > 0.45f) 2 else 1), if (s > 0.75f) 2 else 1)
            val out = Bitmap.createScaledBitmap(blurred, base.width, base.height, true)
            if (blurred !== small) blurred.recycle()
            if (small !== out) small.recycle()
            return out
        } finally {
            if (base !== src) base.recycle()
        }
    }

    /** 半径 1 的盒式模糊（可重复叠加） */
    private fun boxBlur(src: Bitmap, passes: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 3 || h < 3) return src
        var a = IntArray(w * h)
        src.getPixels(a, 0, w, 0, 0, w, h)
        val b = IntArray(w * h)
        repeat(passes.coerceAtLeast(1)) {
            // 横向
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var r = 0; var g = 0; var bl = 0; var cnt = 0
                    for (k in -1..1) {
                        val xx = (x + k).coerceIn(0, w - 1)
                        val c = a[row + xx]
                        r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; bl += c and 0xFF; cnt++
                    }
                    b[row + x] = (0xFF shl 24) or ((r / cnt) shl 16) or ((g / cnt) shl 8) or (bl / cnt)
                }
            }
            // 纵向
            for (x in 0 until w) {
                for (y in 0 until h) {
                    var r = 0; var g = 0; var bl = 0; var cnt = 0
                    for (k in -1..1) {
                        val yy = (y + k).coerceIn(0, h - 1)
                        val c = b[yy * w + x]
                        r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; bl += c and 0xFF; cnt++
                    }
                    a[y * w + x] = (0xFF shl 24) or ((r / cnt) shl 16) or ((g / cnt) shl 8) or (bl / cnt)
                }
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(a, 0, w, 0, 0, w, h)
        return out
    }
}
