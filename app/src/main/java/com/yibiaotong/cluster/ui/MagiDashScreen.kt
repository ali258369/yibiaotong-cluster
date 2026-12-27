package com.yibiaotong.cluster.ui

import android.graphics.Bitmap as ABitmap
import android.graphics.Canvas as ACanvas
import android.graphics.Paint as APaint
import android.graphics.Typeface as ATypeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yibiaotong.cluster.R
import com.yibiaotong.cluster.data.Telemetry
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 动漫皮肤：MAGI ORG-01（复古街机像素风，alpha103 重做）。
 *
 * 照主人 2026-12-24 给的两张图 1:1 复刻：
 *  · 字体：全部走 [Px] 点阵字体（先按小字号栅格化再二值化成方块，最近邻放大）——跟参考图一样的
 *    「街机 CRT 点阵字」，不是系统平滑字体；字高按参考图比例（标签 ≈ 屏幕高的 6%、车速大数字 ≈ 30%）放大。
 *  · 背景：不再用纯黑。直接铺仪表设置里的**天气背景**（壁纸图 + 实时天气特效 WeatherFx），
 *    上面压一层 77% 暗罩 + 细扫描线 + 四角压暗，保证橙字对比度。
 *  · 立绘：明日香像素立绘（alpha103 重绘，见 重构说明）。
 *  · 底部一排「功能区」——参考图是 OBD 的进气温度/模块电压/水温/负载/节气门/歧管压力，
 *    这里**全部换成我们车真实有的数据**（电池电压 / 母线电流 / 实时功率 / 控制器温度 / 电机温度 / 电耗），
 *    数值一律来自 Telemetry，读不到就画 `--`（分段条不点亮），绝不编数。
 *  · 全部只读显示，没有任何可点控件。
 */
object Magi {
    const val SKIN = "magi"

    val bgTop = Color(0xFF140907)
    val bgBottom = Color(0xFF070505)
    /** 压住天气背景的暗罩（不是纯黑，底下的壁纸和天气还能透出来） */
    val scrim = Color(0xC40B0605)
    val orange = Color(0xFFFF9A2E)
    val orangeHot = Color(0xFFFFC75E)
    val orangeDim = Color(0xFFFFB66B)
    val faint = Color(0xFFB57C48)
    val cellEmpty = Color(0xFF3B2818)
    val line = Color(0xFF9A4C1E)
    val green = Color(0xFF6DF29A)
    val red = Color(0xFFFF5A3C)
    val cyan = Color(0xFF66DCF2)
    val ink = Color(0xFF120806)
}

// ------------------------------------------------------------------ 点阵字体
/**
 * 把任意文本栅格化成「点阵」（每个点 = 1 个物理像素块）：
 *  1) 用 Android Paint（等宽 + 粗体 + 0.80 横向压缩，仿参考图的窄体）按 emDots 字号画到小位图上；
 *  2) alpha 阈值二值化（≥ 阈值 → 实心，否则透明）——消掉抗锯齿灰边，得到街机点阵字形；
 *  3) 画的时候最近邻放大 dotPx 倍（FilterQuality.None），并整体着色。
 * 带 LRU 缓存（文本 + 点阵字号 + 粗细），数据每秒变也只重画变化的几十个小位图。
 */
private object MagiFont {
    class Glyph(val img: ImageBitmap, val w: Int, val h: Int)

    private val cache = object : LinkedHashMap<String, Glyph>(64, 0.8f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Glyph>?): Boolean = size > 140
    }

    /** 大字号（>90 点）不进共享缓存（一张就上百 KB），由调用方 Px 的 remember 自己持有 */
    @Synchronized
    fun glyph(text: String, emDots: Int, bold: Boolean): Glyph {
        val key = "$emDots|${if (bold) 1 else 0}|$text"
        val cacheable = emDots <= 90
        if (cacheable) cache[key]?.let { return it }
        val p = APaint(APaint.ANTI_ALIAS_FLAG)
        p.textSize = emDots.toFloat()
        p.textScaleX = 0.80f
        p.typeface = ATypeface.create(
            ATypeface.MONOSPACE,
            if (bold) ATypeface.BOLD else ATypeface.NORMAL
        )
        val fm = p.fontMetrics
        val w = ceil(p.measureText(text)).toInt().coerceAtLeast(1) + 2
        val h = ceil(fm.descent - fm.ascent).toInt().coerceAtLeast(1) + 2
        val bmp = ABitmap.createBitmap(w, h, ABitmap.Config.ARGB_8888)
        val c = ACanvas(bmp)
        c.drawText(text, 1f, 1f - fm.ascent, p)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val a = (px[i] ushr 24) and 0xFF
            px[i] = if (a >= 96) -0x1000000 else 0   // 0xFFFF0000 → 不透明白
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        val g = Glyph(bmp.asImageBitmap(), w, h)
        if (cacheable) cache[key] = g
        return g
    }
}

/**
 * 点阵文字。[em] 是字号（设计单位 u）；[u] 是版面单位（dp）。
 * 点的大小固定在 ≈ 0.8u（真机 1.35u×2 密度时 ≈ 2px 一个点），跟参考图里 844 宽图 2px 的点一致。
 */
@Composable
private fun Px(
    text: String,
    em: Float,
    u: Float,
    color: Color,
    bold: Boolean = true,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current.density
    val dotPx = maxOf(2, (0.80f * u * density).roundToInt())
    val emDots = maxOf(7, (em * u * density / dotPx).roundToInt())
    val g = remember(text, emDots, bold) { MagiFont.glyph(text, emDots, bold) }
    val wDp = (g.w * dotPx / density).dp
    val hDp = (g.h * dotPx / density).dp
    Canvas(modifier.size(wDp, hDp)) {
        drawImage(
            image = g.img,
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(g.w * dotPx, g.h * dotPx),
            filterQuality = FilterQuality.None,
            colorFilter = ColorFilter.tint(color)
        )
    }
}

// ------------------------------------------------------------------ 入口
@Composable
fun MagiDashScreen(
    telemetry: Telemetry,
    uiScale: Float = 1f,
    modifier: Modifier = Modifier,
    insetStartDp: Float = 0f,
    insetBottomDp: Float = 0f,
    edgePadLDp: Float = 0f,
    edgePadRDp: Float = 0f,
    edgePadYDp: Float = 0f,
    /** 系统异形屏四边安全区（dp）：直接来自 rememberCutoutInsets()，四边各吃各的 */
    cutout: CutoutInsets = CutoutInsets.NONE,
    /** 天气背景：仪表设置里的壁纸（没有就暗色渐变兜底） */
    background: ImageBitmap? = null,
    bgDim: Float = 0.55f,
    /** 实时天气特效开关（设置里单独开关；关掉就一格不画） */
    weatherFxOn: Boolean = true,
    /** 当日日出/日落（Open-Meteo daily）：天气特效据此分清晨/白天/黄昏/夜间 */
    wxDay: com.yibiaotong.cluster.data.TelemetryRepository.WxDay =
        com.yibiaotong.cluster.data.TelemetryRepository.WxDay()
) {
    val density = LocalDensity.current.density
    val girl = painterResource(R.drawable.magi_girl)
    val clock by produceState(0L) {
        while (true) {
            androidx.compose.runtime.withFrameMillis { now -> value = now }
        }
    }
    val wx = remember { WeatherFxState() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val fullW = constraints.maxWidth.toFloat()
        val fullH = constraints.maxHeight.toFloat()

        // 背景层：天气壁纸 → 实时天气特效后层（云/日/月/雾）→ 暗罩 → 扫描线 → 四角压暗
        Canvas(Modifier.fillMaxSize()) {
            val d = density
            if (background != null) drawMagiBackdrop(background, bgDim, fullW, fullH)
            else drawRect(Brush.verticalGradient(listOf(Magi.bgTop, Magi.bgBottom)))
            val wxNow = System.currentTimeMillis()
            wx.sync(
                weatherFxOn, telemetry.weatherCode,
                dayPhaseOf(wxNow, wxDay.sunriseMs, wxDay.sunsetMs),
                sunProgressOf(wxNow, wxDay.sunriseMs, wxDay.sunsetMs)
            )
            wx.setLightBackground(false)
            wx.beginFrame(clock, fullW / d, fullH / d)
            if (wx.active) with(wx) { drawBack(d) }
            // 暗罩：压住壁纸/天气的亮度，但不压成纯黑
            drawRect(Magi.scrim)
            // CRT 扫描线
            val step = 3.4f * d
            var y = 0f
            while (y < fullH) {
                drawLine(Color(0x24000000), Offset(0f, y), Offset(fullW, y), strokeWidth = 1.2f * d)
                y += step
            }
            // 四角轻压暗
            drawRect(
                Brush.radialGradient(
                    0.74f to Color.Transparent, 1.0f to Color(0x66000000),
                    center = Offset(fullW / 2f, fullH / 2f), radius = maxOf(fullW, fullH) * 0.74f
                )
            )
        }
        // 四边分开：每边 = 系统挖孔 + 滑块（滑块 -40~40，可为负 → 往外扩；insetPad 允许负值）
        val safeL = cutout.left + edgePadLDp
        val safeR = cutout.right + edgePadRDp
        val safeT = cutout.top + edgePadYDp
        val safeB = cutout.bottom + edgePadYDp
        Box(
            Modifier.fillMaxSize().insetPad(
                start = (insetStartDp + safeL).dp,
                top = safeT.dp,
                end = safeR.dp,
                bottom = (insetBottomDp + safeB).dp
            )
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val w = constraints.maxWidth / density
                val h = constraints.maxHeight / density
                if (w > h * 1.15f) {
                    val u = min(w / 844f, h / 390f) * uiScale
                    MagiLandscape(telemetry, girl, u)
                } else {
                    val u = min(w / 390f, h / 844f) * uiScale
                    MagiPortrait(telemetry, girl, u)
                }
            }
        }
        // 实时天气特效前层（雨丝 / 雪花 / 冰雹 / 闪白）：压在界面之上
        Canvas(Modifier.fillMaxSize()) {
            val d = density
            if (wx.active) with(wx) { drawFront(d) }
        }
    }
}

/** 壁纸按 cover 铺满（不变形），再压一层可调暗化 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMagiBackdrop(
    img: ImageBitmap, dim: Float, w: Float, h: Float
) {
    val iw = img.width.toFloat()
    val ih = img.height.toFloat()
    if (iw <= 0f || ih <= 0f) return
    val k = maxOf(w / iw, h / ih)
    val dw = (iw * k).roundToInt().coerceAtLeast(1)
    val dh = (ih * k).roundToInt().coerceAtLeast(1)
    drawImage(
        image = img,
        dstOffset = IntOffset(((w - dw) / 2f).roundToInt(), ((h - dh) / 2f).roundToInt()),
        dstSize = IntSize(dw, dh),
        filterQuality = FilterQuality.Medium
    )
    drawRect(Color(0xFF05070A).copy(alpha = dim.coerceIn(0f, 0.92f)))
}

// ------------------------------------------------------------------ 横屏（照参考图）
@Composable
private fun MagiLandscape(t: Telemetry, girl: Painter, u: Float) {
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp * u, vertical = 8.dp * u)) {
        MagiHeader(t, u)
        Spacer(Modifier.height(4.dp * u))
        MagiRpmBlock(t, u)
        Spacer(Modifier.height(4.dp * u))
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(0.44f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                MagiLabel("VEHICLE SPEED", "车速", u, em = 22f)
                Spacer(Modifier.height(8.dp * u))
                MagiSegBar(t.speedKmh?.div(100f), 20, 30.dp * u, Magi.orange, u, rows = 1)
                Spacer(Modifier.height(3.dp * u))
                MagiTicks(listOf("0", "25", "50", "75", "100"), u)
            }
            Box(Modifier.weight(0.34f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                MagiBigSpeed(t, u, 116f, Modifier.fillMaxWidth())
            }
            Image(
                painter = girl, contentDescription = "明日香立绘",
                modifier = Modifier.weight(0.22f).fillMaxHeight(),
                contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter
            )
        }
        Spacer(Modifier.height(4.dp * u))
        MagiTilesRowLand(t, u)
        Spacer(Modifier.height(3.dp * u))
        MagiFooter(t, u)
    }
}

// ------------------------------------------------------------------ 竖屏（手机）
@Composable
private fun MagiPortrait(t: Telemetry, girl: Painter, u: Float) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp * u, vertical = 10.dp * u)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MagiLogo(u)
            Spacer(Modifier.weight(1f))
            MagiClock(u)
        }
        Spacer(Modifier.height(8.dp * u))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            MagiChip("控制器", t.ctrlReady, u)
            Spacer(Modifier.width(8.dp * u))
            MagiChip("电池", t.bmsReady, u)
            Spacer(Modifier.width(8.dp * u))
            MagiChip("GPS", t.gpsReady, u)
        }
        Spacer(Modifier.height(12.dp * u))
        MagiRpmBlock(t, u)
        Spacer(Modifier.height(10.dp * u))
        // 速度区：吃掉剩余高度（不同屏幕/缩放比例都不会留大块空白），
        // 大字字号按「可用宽 × 可用高」自动取最大（MagiBigSpeed 里算）。
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val hu = constraints.maxHeight / LocalDensity.current.density / u   // 可用高度（u）
            val wu = constraints.maxWidth / LocalDensity.current.density / u    // 可用宽度（u）
            val imgW = minOf(150f, wu * 0.34f)
            val imgH = minOf(hu, imgW / 0.7875f)   // 立绘 756×960（宽高比 0.7875），不拉伸
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
                Column(
                    Modifier.width(((wu - imgW - 6f) * u).dp).fillMaxHeight(),
                    verticalArrangement = Arrangement.Center
                ) {
                    MagiLabel("VEHICLE SPEED", "车速", u, em = 24f)
                    Spacer(Modifier.height(8.dp * u))
                    MagiBigSpeed(t, u, minOf(hu * 0.55f, 420f), Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp * u))
                    MagiSegBar(t.speedKmh?.div(100f), 20, 28.dp * u, Magi.orange, u, rows = 1)
                    Spacer(Modifier.height(3.dp * u))
                    MagiTicks(listOf("0", "25", "50", "75", "100"), u)
                }
                Spacer(Modifier.width(6.dp * u))
                Image(
                    painter = girl, contentDescription = "明日香立绘",
                    modifier = Modifier.width((imgW * u).dp).height((imgH * u).dp),
                    contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter
                )
            }
        }
        Spacer(Modifier.height(14.dp * u))
        MagiTilesRow(t, u)
        Spacer(Modifier.height(10.dp * u))
        MagiTilesRow2(t, u)
        Spacer(Modifier.height(14.dp * u))
        MagiFooter(t, u)
    }
}

// ------------------------------------------------------------------ 顶栏
@Composable
private fun MagiHeader(t: Telemetry, u: Float) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MagiLogo(u)
        Spacer(Modifier.weight(1f))
        MagiClock(u)
        Spacer(Modifier.width(12.dp * u))
        MagiChip("控制器", t.ctrlReady, u)
        Spacer(Modifier.width(7.dp * u))
        MagiChip("电池", t.bmsReady, u)
        Spacer(Modifier.width(7.dp * u))
        MagiChip("GPS", t.gpsReady, u)
    }
}

@Composable
private fun MagiLogo(u: Float) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp * u, 32.dp * u).background(Magi.red, RoundedCornerShape(3.dp * u)),
            contentAlignment = Alignment.Center
        ) {
            Px("M", 30f, u, Magi.ink)
        }
        Spacer(Modifier.width(8.dp * u))
        Column {
            Px("MAGI", 28f, u, Magi.orangeHot)
            Px("ORG-01 / 车况诊断", 14f, u, Magi.orangeDim)
        }
    }
}

@Composable
private fun MagiClock(u: Float) {
    val clock by produceState(initialValue = SimpleDateFormat("HH:mm", Locale.US).format(Date())) {
        while (true) {
            value = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            delay(10_000)
        }
    }
    Px(clock, 32f, u, Magi.orange)
}

@Composable
private fun MagiChip(name: String, on: Boolean, u: Float) {
    val col = if (on) Magi.green else Magi.faint
    Row(
        Modifier.border(1.5.dp * u, if (on) Magi.green.copy(alpha = 0.85f) else Magi.line, RoundedCornerShape(3.dp * u))
            .padding(horizontal = 7.dp * u, vertical = 4.dp * u),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp * u).background(col, CircleShape))
        Spacer(Modifier.width(5.dp * u))
        Px("$name ${if (on) "在线" else "离线"}", 16f, u, col)
    }
}

// ------------------------------------------------------------------ 转速块
@Composable
private fun MagiRpmBlock(t: Telemetry, u: Float) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                MagiLabel("ENGINE RPM", "电机转速", u, em = 24f)
                Spacer(Modifier.weight(1f))
                Px(
                    t.rpm?.toString() ?: "--", 28f, u,
                    if (t.rpm != null) Magi.orange else Magi.faint
                )
                Spacer(Modifier.width(4.dp * u))
                Px("rpm", 17f, u, Magi.orangeDim)
            }
            Spacer(Modifier.height(4.dp * u))
            MagiSegBar(t.rpm?.div(2000f), 30, 28.dp * u, Magi.orange, u, rows = 3)
            Spacer(Modifier.height(3.dp * u))
            MagiTicks(listOf("0", "500", "1000", "1500", "2000"), u)
        }
        Spacer(Modifier.width(12.dp * u))
        // GEAR 档位框（参考图右上角 GEAR 3）：读的是控制器 0x62 状态字2 的档位，读不到就 --
        Column(
            Modifier.border(1.5.dp * u, Magi.line, RoundedCornerShape(3.dp * u))
                .padding(horizontal = 9.dp * u, vertical = 4.dp * u),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Px("GEAR", 15f, u, Magi.orangeDim)
            Px(t.gearIndex?.toString() ?: "--", 28f, u, Magi.orange)
        }
    }
}

// ------------------------------------------------------------------ 车速大数字
@Composable
private fun MagiBigSpeed(t: Telemetry, u: Float, emMax: Float, modifier: Modifier = Modifier) {
    val v = t.speedKmh
    val txt = if (v == null) "" else Math.round(v).toString()
    BoxWithConstraints(modifier) {
        // 按容器宽算不溢出：数字按 0.5em/字符（等宽 + 0.80 压缩后的实测宽），右侧 km/h 留 ~50u
        val availU = maxWidth.value / u
        val kmW = 4 * 0.50f * 22f + 8f
        val slots = if (txt.isEmpty()) 2.2f else txt.length.toFloat()
        val em = minOf(emMax, ((availU - kmW) / (slots * 0.50f)).coerceAtLeast(24f))
        Row(verticalAlignment = Alignment.Bottom) {
            if (v == null) {
                // 没有速度时不画细线的 "--"（超大字号下两根细线像没显示），画两根粗点阵条占位
                Column(Modifier.padding(bottom = (em * 0.12f * u).dp)) {
                    Box(Modifier.width((em * 0.30f * u).dp).height((em * 0.11f * u).dp).background(Magi.faint))
                    Spacer(Modifier.height((em * 0.10f * u).dp))
                    Box(Modifier.width((em * 0.30f * u).dp).height((em * 0.11f * u).dp).background(Magi.faint))
                }
                Spacer(Modifier.width((em * 0.10f * u).dp))
            } else {
                Px(txt, em, u, if (v > 0.5f) Magi.orange else Magi.orangeDim)
                Spacer(Modifier.width((em * 0.06f * u).dp))
            }
            Px("km/h", 22f, u, Magi.orangeDim, modifier = Modifier.padding(bottom = (em * 0.13f * u).dp))
        }
    }
}

@Composable
private fun MagiLabel(en: String, cn: String, u: Float, em: Float = 24f) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Px(en, em, u, Magi.orange)
        Px(" / $cn", em * 0.92f, u, Magi.orangeDim)
    }
}

@Composable
private fun MagiTicks(ticks: List<String>, u: Float) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ticks.forEach { Px(it, 15f, u, Magi.faint, bold = false) }
    }
}

// ------------------------------------------------------------------ 分段条（rows>1 时每格叠成参考图那种三层小方块）
@Composable
private fun MagiSegBar(frac: Float?, cells: Int, height: Dp, color: Color, u: Float, rows: Int = 1) {
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val gap = 2f * density
        val w = size.width
        val h = size.height
        val cw = (w - gap * (cells - 1)) / cells
        val rgap = 1.5f * density
        val rh = (h - rgap * (rows - 1)) / rows
        val f = (frac ?: 0f).coerceIn(0f, 1f)
        val litFloat = f * cells
        for (i in 0 until cells) {
            val x = i * (cw + gap)
            val lit = (litFloat - i).coerceIn(0f, 1f)
            val k = i.toFloat() / (cells - 1).coerceAtLeast(1)
            val c = if (k > 0.8f) Magi.orangeHot else color
            for (r in 0 until rows) {
                val y = r * (rh + rgap)
                drawRect(Magi.cellEmpty, Offset(x, y), Size(cw, rh))
                if (lit > 0f) {
                    drawRect(c, Offset(x, y), Size(cw * lit, rh))
                }
            }
        }
    }
}

/** 页脚 DATA LINK：12 格 = 控制器 4 格 / 电池 4 格 / GPS 4 格，在线就整段点亮（真实三路状态） */
@Composable
private fun MagiLinkBar(t: Telemetry, u: Float) {
    Canvas(Modifier.width(110.dp * u).height(12.dp * u)) {
        val cells = 12
        val gap = 2f * density
        val cw = (size.width - gap * (cells - 1)) / cells
        for (i in 0 until cells) {
            val col = when {
                i < 4 -> if (t.ctrlReady) Magi.orange else Magi.cellEmpty
                i < 8 -> if (t.bmsReady) Magi.orangeHot else Magi.cellEmpty
                else -> if (t.gpsReady) Magi.cyan else Magi.cellEmpty
            }
            drawRect(col, Offset(i * (cw + gap), 0f), Size(cw, size.height))
        }
    }
}

// ------------------------------------------------------------------ 底部功能区（换成我们的真数据）
private data class MagiTile(
    val en: String,
    val cn: String,
    val value: String,
    val unit: String,
    val frac: Float?,
    val color: Color = Magi.orange
)

private fun magiTiles(t: Telemetry): List<MagiTile> {
    val fmt1 = Locale.US
    return listOf(
        // 电压：20 串三元锂 52~84V，条按 40~90V 铺
        MagiTile("PACK VOLT", "电池电压", t.voltV?.let { String.format(fmt1, "%.1f", it) } ?: "--", "V",
            t.voltV?.let { ((it - 40.0) / 50.0).toFloat() }, Magi.orange),
        // 母线电流：放电为正、回充为负；条按 I/60A 铺（回充不点亮）
        MagiTile("PACK AMP", "母线电流", t.ampA?.let { String.format(fmt1, "%.1f", it) } ?: "--", "A",
            t.ampA?.let { (it / 60.0).toFloat().coerceAtLeast(0f) }, Magi.orangeHot),
        // 实时功率：放电为正、回充为负；条按 0~4000W 铺
        MagiTile("POWER", "实时功率", t.powerW?.let { String.format(fmt1, "%.0f", it) } ?: "--", "W",
            t.powerW?.let { (it / 4000.0).toFloat().coerceAtLeast(0f) }, Magi.green),
        MagiTile("CTRL TEMP", "控制器温度", t.ecuTempC?.toString() ?: "--", "℃",
            t.ecuTempC?.let { (it / 100f) }, Magi.cyan),
        MagiTile("MOTOR TEMP", "电机温度", t.motorTempC?.toString() ?: "--", "℃",
            t.motorTempC?.let { (it / 120f) }, Magi.red),
        MagiTile("ENERGY", "实时电耗", t.energyWhPerKm?.let { String.format(fmt1, "%.1f", it) } ?: "--", "Wh/km",
            t.energyWhPerKm?.let { (it / 60f) }, Magi.orangeDim)
    )
}

@Composable
private fun MagiTilesRow(t: Telemetry, u: Float) {
    val tiles = magiTiles(t)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp * u)) {
        tiles.take(3).forEach { MagiTileBox(it, u, Modifier.weight(1f), compact = false) }
    }
}

@Composable
private fun MagiTilesRow2(t: Telemetry, u: Float) {
    val tiles = magiTiles(t)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp * u)) {
        tiles.drop(3).forEach { MagiTileBox(it, u, Modifier.weight(1f), compact = false) }
    }
}

@Composable
private fun MagiTilesRowLand(t: Telemetry, u: Float) {
    val tiles = magiTiles(t)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp * u)) {
        tiles.forEach { MagiTileBox(it, u, Modifier.weight(1f), compact = true) }
    }
}

@Composable
private fun MagiTileBox(tile: MagiTile, u: Float, mod: Modifier, compact: Boolean) {
    val enEm = if (compact) 13f else 17f
    val cnEm = if (compact) 12f else 15f
    val valEm = if (compact) 22f else 32f
    val unitEm = if (compact) 12f else 14f
    Column(
        mod.border(1.5.dp * u, Magi.line, RoundedCornerShape(3.dp * u))
            .padding(horizontal = 7.dp * u, vertical = 5.dp * u)
    ) {
        Px(tile.en, enEm, u, Magi.orange)
        Px(tile.cn, cnEm, u, Magi.orangeDim, bold = false)
        Spacer(Modifier.height(2.dp * u))
        Row(verticalAlignment = Alignment.Bottom) {
            Px(tile.value, valEm, u, if (tile.value == "--") Magi.faint else Magi.orangeHot)
            Spacer(Modifier.width(4.dp * u))
            Px(tile.unit, unitEm, u, Magi.orangeDim)
        }
        Spacer(Modifier.height(4.dp * u))
        MagiSegBar(tile.frac, 10, (if (compact) 7f else 9f).dp * u, tile.color, u, rows = 1)
    }
}

// ------------------------------------------------------------------ 页脚
@Composable
private fun MagiFooter(t: Telemetry, u: Float) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Px(
            "SOC ${t.soc?.let { "$it%" } ?: "--"} · 续航 ${t.rangeKm?.let { String.format(Locale.US, "%.1f", it) + "km" } ?: "--"}" +
                " · 里程 ${String.format(Locale.US, "%.1f", t.tripKm)}km",
            15f, u, Magi.orangeDim
        )
        Spacer(Modifier.weight(1f))
        Px("DATA LINK", 15f, u, Magi.orange)
        Spacer(Modifier.width(8.dp * u))
        MagiLinkBar(t, u)
    }
}
