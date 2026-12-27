package com.yibiaotong.cluster.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import com.yibiaotong.cluster.core.layout.Box as LBox
import com.yibiaotong.cluster.core.layout.DashFrame
import com.yibiaotong.cluster.core.layout.DashLayout
import com.yibiaotong.cluster.core.layout.Orientation
import com.yibiaotong.cluster.data.Telemetry
import com.yibiaotong.cluster.data.VbMood
import com.yibiaotong.cluster.ui.theme.ClusterSkin
import com.yibiaotong.cluster.ui.theme.SkinOrig
import com.yibiaotong.cluster.ui.theme.ThemeMode
import com.yibiaotong.cluster.ui.theme.ink
import com.yibiaotong.cluster.ui.theme.resolved
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 仪表看板（第一套外观：原始）。
 *
 * 排版三条铁律，专治上一版的错位：
 * 1. **所有文字单行**，超宽按 0.92 逐级缩字号，缩到 9sp 为止；
 * 2. **每块卡片裁剪到自己的矩形内**，任何内容都不许溢出卡片；
 * 3. 大数字**从卡片底部往上锚定**，标题在上、压差在右上，三段永不抢同一行。
 */
@Composable
fun DashboardScreen(
    telemetry: Telemetry,
    uiScale: Float,
    skin: ClusterSkin = SkinOrig,
    modifier: Modifier = Modifier,
    background: ImageBitmap? = null,
    bgDim: Float = 0.55f,
    frosted: ImageBitmap? = null,
    /** 正在播放专辑封面时，卡片要模糊的是封面那张图，不是壁纸 */
    frostedCover: ImageBitmap? = null,
    cardAlpha: Float = 0.86f,
    lyric: com.yibiaotong.cluster.data.lyrics.LyricsController.State? = null,
    cover: ImageBitmap? = null,
    /** 左侧要让给侧边栏的宽度（dp）。背景仍然铺满整个画布，只有内容区避让 */
    insetStartDp: Float = 0f,
    /** 底部要让给底栏的高度（dp）。底栏收起时这里会平滑收到 0，仪表自己长到屏幕最底 */
    insetBottomDp: Float = 0f,
    /** 实时天气特效开关（设置里单独开关；关掉就一格不画） */
    weatherFxOn: Boolean = true,
    /** 当日日出/日落（Open-Meteo daily）：天气特效据此分清晨/白天/黄昏/夜间 —— 夜里不画太阳、改画月亮星空 */
    wxDay: com.yibiaotong.cluster.data.TelemetryRepository.WxDay =
        com.yibiaotong.cluster.data.TelemetryRepository.WxDay(),
    /** 主题模式：auto（白天亮色 / 夜间暗色，按日出日落 + 天气判）/ day（固定亮色）/ night（固定暗色） */
    themeMode: String = ThemeMode.AUTO,
    /** 加速光效款式：su7 / classic / nova / aurora / vortex（设置 › 外观设置 › 加速光效） */
    accFx: String = "su7",
    /** 加速光效总开关（关掉全部不画） */
    accFxOn: Boolean = true,
    /** 安全边距（左）：只作用于界面内容，**壁纸不吃这个边距**，永远铺满整块画布 */
    edgePadLDp: Float = 0f,
    /** 安全边距（右）：与左边距各自独立（-40~40，负值往外扩） */
    edgePadRDp: Float = 0f,
    /** 安全边距（上/下）：同上，只缩内容，不缩背景 */
    edgePadYDp: Float = 0f,
    /** 系统异形屏四边安全区（dp）：直接来自 rememberCutoutInsets()，四边各吃各的（见 ui/Cutout.kt） */
    cutout: CutoutInsets = CutoutInsets.NONE
) {
    val density = LocalDensity.current.density
    // 昼夜主题：每 20 秒对一次表（跨过日出/日落那一刻自动换肤，不用等重启或别的状态变化）。
    // 判定全在 ThemeMode 里（纯函数，单测覆盖），这里只负责「现在几点 + 今日日出日落 + 天气码」。
    var nowClockMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(20_000L)
            nowClockMs = System.currentTimeMillis()
        }
    }
    val lightBg = ThemeMode.wantLight(
        themeMode, nowClockMs, wxDay.sunriseMs, wxDay.sunsetMs, telemetry.weatherCode
    )
    val sk = skin.resolved(lightBg)
    val baseMod = if (background != null) Modifier.background(Color(0xFF05070A))
    else Modifier.background(Brush.verticalGradient(listOf(sk.bgTop, sk.bgBottom)))
    BoxWithConstraints(modifier.fillMaxSize().then(baseMod)) {
        val dpW = constraints.maxWidth / density
        val dpH = constraints.maxHeight / density
        // 内容区 = 画布减去让给侧边栏/底栏的那一块；背景不扣，所以底栏滑走时底下永远是背景图，不会露黑条
        // 安全边距只从内容里扣：左右各 edgePadX、上下各 edgePadY；背景层一格不扣
        // 四边安全区 = 系统挖孔 + 滑块（滑块可为负 → 往外扩，抵消挖孔；innerW/H 可以比屏幕大）
        val safeL = cutout.left + edgePadLDp
        val safeR = cutout.right + edgePadRDp
        val safeT = cutout.top + edgePadYDp
        val safeB = cutout.bottom + edgePadYDp
        val innerW = (dpW - insetStartDp - safeL - safeR).coerceAtLeast(240f)
        val innerH = (dpH - insetBottomDp - safeT - safeB).coerceAtLeast(240f)
        val frame = remember(innerW, innerH, uiScale) { DashLayout.solve(innerW, innerH, uiScale, density) }
        val measurer = rememberTextMeasurer(cacheSize = 256)
        // 呼吸/涟漪用的统一时钟：**逐帧**（60/90/120Hz 都跟屏幕刷新率走）。
        // 之前这里按 33ms 抽稀到约 30fps，涟漪看着一顿一顿；画布本身已经是 GPU 合成的，
        // 抽稀只省了几次绘制调用，代价却是明显掉帧，所以干脆不抽。
        val clock by produceState(0L) {
            while (true) {
                withFrameMillis { now -> value = now }
            }
        }

        val weatherFx = remember { WeatherFxState() }
        val ripple = remember { AccRipple() }
        Canvas(Modifier.fillMaxSize()) {
            val d = density
            val phase = (clock % 100000L) / 1000f   // 秒
            // 1.0 #coverBg(z0) / #bgLayer / #coverShade(z1) / .hud(z2) 的叠放顺序
            val onLight = sk.light
            if (background != null) drawBackdrop(background, bgDim, onLight)
            if (cover != null) {
                drawBackdrop(cover, 0f, onLight)
                drawCoverShade(onLight)
            }
            // 磨砂卡：按背景的 cover 映射取自己那块模糊像素，再压半透明深色
            // 1.0 的 backdrop-filter 模糊的是「此刻真正在底层的那张图」：
            // 有专辑封面时底层是封面（已压 #coverShade），没封面时是壁纸（已压暗化）。
            // 以前固定取壁纸，于是封面铺满全屏后卡片里还露着壁纸，看着像「背景图漏进卡片」。
            // 实时天气特效后层（#wxBack：压暗 / 太阳 / 云 / 雾 / 雾凇冰晶）：压在背景上、玻璃卡下面
            val wx = weatherFx
            val wxNow = System.currentTimeMillis()
            wx.sync(
                weatherFxOn, telemetry.weatherCode,
                dayPhaseOf(wxNow, wxDay.sunriseMs, wxDay.sunsetMs),
                sunProgressOf(wxNow, wxDay.sunriseMs, wxDay.sunsetMs)
            )
            wx.setLightBackground(sk.light)
            wx.beginFrame(clock, size.width / d, size.height / d)
            if (wx.active) with(wx) { drawBack(d) }
            val onCover = cover != null
            val frostSrc = if (onCover) (frostedCover ?: frosted) else frosted
            // 卡片不透明度完全按滑块的数画（0% 就是 0%）；亮底也不加地板，亮底靠深墨字 + 白色光晕保住可读性
            val glassA = cardAlpha
            val glass = GlassParams(
                backdrop = backdropOf(frostSrc, size.width, size.height),
                alpha = glassA,
                dim = if (onCover) 0f else bgDim,
                coverShade = onCover,
                light = onLight
            )
            // 文字阴影：暗底黑投影；亮底反色**一律不加阴影**（帧级临时值，见 gTextShadow 注释）
            gTextShadow = if (sk.light) Color.Transparent else sk.shadow
            // 内容层整体右移（让出侧边栏）后按 frame 绘制；背景层永远占满整幅画布。
            // 注意：光环(glow)和左右灯条(ambient)也算内容——它们的坐标都来自 frame（内容坐标系），
            // 之前放在 withTransform 外面，侧边栏一露出来灯条就整体偏左、被左列卡片盖住。
            withTransform({
                // 内容整体平移：左边让侧栏 + 安全边距，上边让安全边距；背景层不参与平移，所以壁纸不动
                val dx = (insetStartDp + safeL) * d
                val dy = safeT * d
                if (dx != 0f || dy != 0f) translate(dx, dy)
            }) {
            // body.has-cover 时绿色呼吸光团收起，别和专辑封面打架
            if (cover == null) drawGlow(frame, telemetry, sk, d, phase, telemetry.vbMood == VbMood.BOOST)
            drawAmbient(frame, telemetry, sk, d, phase)
            drawBrand(frame, telemetry, measurer, sk, d, glass)
            drawHeader(frame, telemetry, measurer, sk, d)
            drawChips(frame, telemetry, measurer, sk, d, glass)
            drawRing(frame, telemetry, measurer, sk, d)
            drawAccRipple(frame, telemetry, sk, d, clock, ripple, accFx, accFxOn)
            drawPowerCard(frame, telemetry, measurer, sk, d, glass)
            drawElecCard(frame, telemetry, measurer, sk, d, glass)
            drawTempCard(frame, telemetry, measurer, sk, d, glass)
            drawSocCard(frame, telemetry, measurer, sk, d, glass)
            drawBattCard(frame, telemetry, measurer, sk, d, glass)
            drawFuncRow(frame, telemetry, measurer, sk, d)
            drawFooter(frame, telemetry, measurer, sk, d)
            drawLyricBar(frame, lyric, measurer, d, sk)
            }
            // 实时天气特效前层（#wxFront：雨丝 / 雪花 / 雪粒 / 冰雹 / 闪电 + 闪白）：压在界面之上
            if (wx.active) with(wx) { drawFront(d) }
        }
    }
}

/**
 * 自定义背景：按 cover 铺满（不变形），再压一层可调「暗化」，保证卡片和数字始终压得住。
 * [light] 亮色主题下这层遮罩换成白色（就是把壁纸洗淡），否则深墨字压在压暗的图上会看不见。
 */
private fun DrawScope.drawBackdrop(img: ImageBitmap, dim: Float, light: Boolean = false) {
    val iw = img.width.toFloat()
    val ih = img.height.toFloat()
    if (iw <= 0f || ih <= 0f) return
    val k = maxOf(size.width / iw, size.height / ih)
    val dw = (iw * k).roundToInt().coerceAtLeast(1)
    val dh = (ih * k).roundToInt().coerceAtLeast(1)
    drawImage(
        image = img,
        dstOffset = androidx.compose.ui.unit.IntOffset(
            ((size.width - dw) / 2f).roundToInt(),
            ((size.height - dh) / 2f).roundToInt()
        ),
        dstSize = androidx.compose.ui.unit.IntSize(dw, dh),
        filterQuality = FilterQuality.Medium
    )
    val scrim = if (light) Color(0xFFF7FAFD) else Color(0xFF05070A)
    drawRect(scrim.copy(alpha = dim.coerceIn(0f, 0.92f)))
}

/** 1.0 #coverShade：rgba(3,7,9,.70) → .42 → .38 → .80 的竖向渐变（与卡片内补的那层同一支） */
private fun DrawScope.drawCoverShade(light: Boolean = false) {
    drawRect(coverShadeBrush(size.height, light))
}

// ------------------------------------------------------------------ 基础

/**
 * 当前帧的文字阴影颜色（暗底 black / 亮底 white）。
 * 为什么用文件级变量：label / glyphCentered / baselineText / runs 是最底层的排版工具，
 * 每个调用点都补一个 shadow 参数要改四十多处、还容易漏；这里的绘制只在主线程的
 * DrawScope 回调里同步发生，每帧开头由 Canvas 写一次，语义等同「当前帧的墨色」。
 */
private var gTextShadow: Color = Color(0xCC000000)

private data class Placed(val x: Float, val y: Float, val w: Float, val h: Float)

/** 单行文字：给最大宽度就自动缩字号；绝不会换行溢出 */
private fun DrawScope.label(
    m: TextMeasurer,
    text: String,
    x: Float,
    y: Float,
    sizePx: Float,
    color: Color,
    maxWidth: Float = Float.MAX_VALUE,
    weight: FontWeight = FontWeight.Normal,
    align: TextAlign = TextAlign.Left,
    tnum: Boolean = false
): Placed {
    fun measure(size: Float) = m.measure(
        text = text,
        style = TextStyle(
            fontSize = size.toSp(), color = color, fontWeight = weight, textAlign = align,
            fontFeatureSettings = if (tnum) "tnum" else null,
            // 亮背景/磨砂卡上白字会糊，统一带一层柔和阴影当"底"
            shadow = androidx.compose.ui.graphics.Shadow(
                color = gTextShadow, offset = Offset(0f, 1.2f * density), blurRadius = 6f * density
            )
        ),
        constraints = Constraints(maxWidth = if (maxWidth == Float.MAX_VALUE) 100000 else maxWidth.toInt().coerceAtLeast(1)),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip
    )
    var size = sizePx
    var layout = measure(size)
    while (maxWidth != Float.MAX_VALUE && layout.size.width > maxWidth && size > 9f * density) {
        size *= 0.92f
        layout = measure(size)
    }
    val dx = when (align) {
        TextAlign.Center -> x - layout.size.width / 2f
        TextAlign.Right -> x - layout.size.width
        else -> x
    }
    drawText(layout, topLeft = Offset(dx, y))
    return Placed(dx, y, layout.size.width.toFloat(), layout.size.height.toFloat())
}


/** 按「字面中心」摆一个字符（P / N / 3 / R 这种），保证和两侧图标同一条水平中心线 */
private fun DrawScope.glyphCentered(
    m: TextMeasurer, text: String, cx: Float, cy: Float, sizePx: Float, color: Color, weight: FontWeight
) {
    val layout = m.measure(
        text = text,
        style = TextStyle(
            fontSize = sizePx.toSp(), color = color, fontWeight = weight, textAlign = TextAlign.Center,
            shadow = androidx.compose.ui.graphics.Shadow(
                color = gTextShadow, offset = Offset(0f, 1.2f * density), blurRadius = 6f * density
            )
        ),
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip
    )
    val w = layout.size.width.toFloat()
    val h = layout.size.height.toFloat()
    drawText(layout, topLeft = Offset(cx - w / 2f, cy - h * 0.46f))
}

/** 按基线摆一行字：七格/三段共用同一条基线，不会各跳各的 */
private fun DrawScope.baselineText(
    m: TextMeasurer, text: String, cx: Float, baseline: Float, sizePx: Float,
    color: Color, maxWidth: Float, weight: FontWeight
) {
    var size = sizePx
    var layout = m.measure(
        text = text,
        style = TextStyle(
            fontSize = size.toSp(), color = color, fontWeight = weight,
            shadow = androidx.compose.ui.graphics.Shadow(
                color = gTextShadow, offset = Offset(0f, 1.2f * density), blurRadius = 6f * density
            )
        ),
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
        constraints = Constraints(maxWidth = maxWidth.toInt().coerceAtLeast(1))
    )
    while (layout.size.width > maxWidth && size > 9f * density) {
        size *= 0.94f
        layout = m.measure(
            text = text,
            style = TextStyle(
                fontSize = size.toSp(), color = color, fontWeight = weight,
                shadow = androidx.compose.ui.graphics.Shadow(
                    color = gTextShadow, offset = Offset(0f, 1.2f * density), blurRadius = 6f * density
                )
            ),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
            constraints = Constraints(maxWidth = maxWidth.toInt().coerceAtLeast(1))
        )
    }
    drawText(layout, topLeft = Offset(cx - layout.size.width / 2f, baseline - layout.firstBaseline))
}

/** 一排「不同字号/颜色/字重」的文字（1.0 里 `<span>转速</span><b>--</b><u>RPM</u>` 那种），
 *  按基线对齐，整体按 align 放到 x 上；超宽就整体缩一档，不会溢出。 */
private data class Run(val text: String, val sizePx: Float, val color: Color, val weight: FontWeight = FontWeight.Normal)

private fun DrawScope.runs(
    m: TextMeasurer,
    list: List<Run>,
    x: Float,
    y: Float,
    gap: Float,
    maxWidth: Float,
    align: TextAlign
): Float {
    if (list.isEmpty()) return 0f
    fun mk(text: String, size: Float, color: Color, weight: FontWeight) = m.measure(
        text = text,
        style = TextStyle(
            fontSize = size.toSp(), color = color, fontWeight = weight,
            fontFeatureSettings = "tnum",
            shadow = androidx.compose.ui.graphics.Shadow(
                color = gTextShadow, offset = Offset(0f, 1.2f * density), blurRadius = 6f * density
            )
        ),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip
    )
    var k = 1f
    var laid = list.map { mk(it.text, it.sizePx, it.color, it.weight) }
    fun total(l: List<androidx.compose.ui.text.TextLayoutResult>) =
        l.sumOf { it.size.width.toDouble() }.toFloat() + gap * (l.size - 1)
    if (maxWidth > 1f) {
        var guard = 0
        while (total(laid) > maxWidth && guard < 8) {
            k *= 0.92f
            laid = list.map { mk(it.text, it.sizePx * k, it.color, it.weight) }
            guard++
        }
        if (total(laid) > maxWidth) { // 缩到底还放不下：裁掉尾巴
            val clip = maxWidth
            val startX0 = when (align) {
                TextAlign.Center -> x - clip / 2f
                TextAlign.Right -> x - clip
                else -> x
            }
            clipRect(startX0, y - 4f * density, startX0 + clip, y + laid[0].size.height + 6f * density) {
                drawRunsAt(laid, startX0, y, gap)
            }
            return clip
        }
    }
    val w = total(laid)
    val startX = when (align) {
        TextAlign.Center -> x - w / 2f
        TextAlign.Right -> x - w
        else -> x
    }
    drawRunsAt(laid, startX, y, gap)
    return w
}

/** 基线对齐地把一排文字画出来（y 是这一排的顶边，用第一个 run 的基线当公共基线） */
private fun DrawScope.drawRunsAt(
    laid: List<androidx.compose.ui.text.TextLayoutResult>,
    startX: Float,
    y: Float,
    gap: Float
) {
    if (laid.isEmpty()) return
    val baseline = y + laid[0].firstBaseline
    var cx = startX
    for (l in laid) {
        drawText(l, topLeft = Offset(cx, baseline - l.firstBaseline))
        cx += l.size.width + gap
    }
}

/** 玻璃参数：模糊底图映射 + 卡片不透明度 + 底层自带的遮罩（暗化 / 封面渐变） */
data class GlassParams(
    val backdrop: Backdrop?,
    val alpha: Float,
    val dim: Float = 0f,
    val coverShade: Boolean = false,
    val light: Boolean = false
)

private fun DrawScope.card(b: LBox, cornerDp: Float, skin: ClusterSkin, d: Float, g: GlassParams? = null) {
    if (g != null) {
        drawGlassCard(
            b = b, d = d, cornerDp = cornerDp, backdrop = g.backdrop,
            tint = skin.glassTint, alpha = g.alpha, stroke = skin.glassStroke,
            dim = g.dim, coverShade = g.coverShade, light = g.light
        )
        return
    }
    val r = CornerRadius(cornerDp * d, cornerDp * d)
    val tl = Offset(b.x * d, b.y * d)
    val sz = Size(b.w * d, b.h * d)
    drawRoundRect(skin.cardFill, tl, sz, r)
    drawRoundRect(skin.cardStroke, tl, sz, r, style = Stroke(1f * d))
}

/** 把绘制裁进卡片内，留 3dp 呼吸位 */
private inline fun DrawScope.inBox(b: LBox, d: Float, padDp: Float = 3f, block: DrawScope.() -> Unit) {
    clipRect(b.x * d + padDp * d, b.y * d + padDp * d, b.right * d - padDp * d, b.bottom * d - padDp * d) {
        block()
    }
}

private fun DrawScope.drawGlow(f: DashFrame, t: Telemetry, skin: ClusterSkin, d: Float, phase: Float, boost: Boolean) {
    // 1.0 的 #screenGlow 亮度只跟真实车速占比走（P 档归零、急加速直接拉满），
    // 之前这里是无条件一直呼吸，静止时也在发光，和 1.0 不一样。
    val parked = t.parkOn == true
    val spd = t.speedKmh
    val pct = if (parked || spd == null) 0f else (spd / 100f).coerceIn(0f, 1f)
    val op = if (boost) 1f else ((pct - 0.26f) * 1.5f).coerceIn(0f, 1f)
    if (op <= 0.02f) return
    val c = Offset(f.ring.cx * d, f.ring.cy * d)
    val r = f.ring.r * d * 1.55f
    if (r <= 0f) return
    // 匀速呼吸（b182 是 3.6s 一个周期）；急加速时整体提亮，不改变节奏
    val breath = 0.5f + 0.5f * sin(phase * 2.0 * Math.PI / 3.6).toFloat()
    // 亮底：橙色光团在白底上会糊成一块脏黄，按 1/4 收；急加速那层整屏暖雾也不铺
    val base = (if (boost) 0.20f else 0.10f) * op
    val k = if (skin.light) 0.25f else 1f
    drawCircle(
        brush = Brush.radialGradient(
            listOf(skin.accent.copy(alpha = (base + 0.06f * breath) * k), Color(0x00000000)),
            center = c, radius = r
        ),
        radius = r, center = c
    )
    // 急加速：整屏铺一层暖橙薄雾（真实急加速才亮）
    if (boost && !skin.light && op > 0.02f) {
        drawRect(
            brush = Brush.radialGradient(
                listOf(skin.arcHot.copy(alpha = 0.20f), Color(0x00000000)),
                center = c, radius = size.maxDimension * 0.75f
            )
        )
    }
}

/** 1.0 的 --vb 配色（真源 2172~2180 行） */
private val VB_CYAN = Color(0xFF2FE3FF)
private val VB_GREEN = Color(0xFF8CFF3D)
private val VB_ORANGE = Color(0xFFFF7A18)
private val VB_RED = Color(0xFFFF2D3C)
private val VB_ACC_A = Color(0xFFB44DFF)
private val VB_ACC_B = Color(0xFF8A2BFF)
private val VB_HOT_Y = Color(0xFFFFD400)
private val VB_HOT_R = Color(0xFFFF2A22)

/** 1.0 的定速跑马灯渐变，7 个停点首尾同色（真源 2228~2236 行） */
private val VB_CRUISE_STOPS = listOf(
    0f to Color(0xFFFF2D55), 0.16f to Color(0xFFFF9500), 0.32f to Color(0xFFFFE100),
    0.50f to Color(0xFF34C759), 0.66f to Color(0xFF00E5FF), 0.84f to Color(0xFF7C6BFF),
    1.00f to Color(0xFFFF2D55)
)

private fun rampAt(u: Float): Color {
    val x = ((u % 1f) + 1f) % 1f
    for (i in 0 until VB_CRUISE_STOPS.size - 1) {
        val (p0, c0) = VB_CRUISE_STOPS[i]
        val (p1, c1) = VB_CRUISE_STOPS[i + 1]
        if (x in p0..p1) {
            val k = ((x - p0) / (p1 - p0)).coerceIn(0f, 1f)
            return Color(
                red = c0.red + (c1.red - c0.red) * k,
                green = c0.green + (c1.green - c0.green) * k,
                blue = c0.blue + (c1.blue - c0.blue) * k,
                alpha = 1f
            )
        }
    }
    return VB_CYAN
}

/**
 * 左右竖向氛围灯（1.0 的 `.ns-vbar`，真源 2172~2240 行）：
 * 七个状态类 vb-idle/move/boost/brake/acc/hot/cruise，颜色、透明度、呼吸周期、闪烁节奏全部照抄：
 *   idle  青色  opacity .5 + vbBreath 3.6s（.42↔1）
 *   move  绿色  opacity .95 静止
 *   boost 橙色  vbBreath 1.05s
 *   brake 红色  opacity 1 静止
 *   acc   紫色  vbAccPulse 0.9s（#B44DFF↔#8A2BFF，辉光 .55↔.85）
 *   hot   黄红  vbHotFlash（60~70 每 2s、≥70 每 1s 硬切）+ vbHotBreath（2 倍周期，1↔.34）
 *   cruise 跑马灯，3.4s 自上而下流一遍
 */
private fun DrawScope.drawAmbient(f: DashFrame, t: Telemetry, skin: ClusterSkin, d: Float, phase: Float) {
    if (!f.boxes.containsKey("vbar.l")) return
    val bl = f.box("vbar.l")
    val br = f.box("vbar.r")
    val top = bl.y
    val bottom = bl.bottom
    val barH = bottom - top
    if (barH <= 0f) return

    fun breath(period: Float, lo: Float, hi: Float): Float {
        if (period <= 0f) return hi
        val p = (phase % period) / period
        val k = 0.5f - 0.5f * cos(2.0 * Math.PI * p).toFloat()   // ease-in-out：0→1→0
        return lo + (hi - lo) * k
    }

    var mood = t.vbMood
    // 歌词/主题不影响灯条；雅迪那套（yadea）在 1.0 里灯条也不显示，这里按 skin 判断
    if (skin.id == "yadea") mood = VbMood.IDLE

    var color = VB_CYAN
    var alpha = 0.9f
    var glowA = 0.50f
    var cruise = false
    when (mood) {
        VbMood.IDLE -> { color = VB_CYAN; alpha = breath(3.6f, 0.42f, 1f); glowA = 0.50f }
        VbMood.MOVE -> { color = VB_GREEN; alpha = 0.95f; glowA = 0.55f }
        VbMood.BOOST -> { color = VB_ORANGE; alpha = breath(1.05f, 0.42f, 1f); glowA = 0.62f }
        VbMood.BRAKE -> { color = VB_RED; alpha = 1f; glowA = 0.68f }
        VbMood.ACC -> {
            val k = 0.5f - 0.5f * cos(2.0 * Math.PI * ((phase % 0.9f) / 0.9f)).toFloat()
            color = Color(
                red = VB_ACC_A.red + (VB_ACC_B.red - VB_ACC_A.red) * k,
                green = VB_ACC_A.green + (VB_ACC_B.green - VB_ACC_A.green) * k,
                blue = VB_ACC_A.blue + (VB_ACC_B.blue - VB_ACC_A.blue) * k,
                alpha = 1f
            )
            alpha = 1f
            glowA = 0.55f + 0.30f * k
        }
        VbMood.HOT -> {
            val period = t.hotSec.coerceIn(1f, 2f)
            val flashRed = ((phase % period) / period) >= 0.5f
            color = if (flashRed) VB_HOT_R else VB_HOT_Y
            glowA = if (flashRed) 0.88f else 0.80f
            // vbHotBreath：1↔.34，周期是闪烁的 2 倍
            alpha = 1f - 0.66f * (1f - breath(period * 2f, 0f, 1f))
        }
        VbMood.CRUISE -> { color = VB_CYAN; alpha = 1f; glowA = 0.26f; cruise = true }
    }
    if (mood == VbMood.IDLE && !t.ctrlReady && !t.bmsReady) alpha = breath(3.6f, 0.42f, 1f)
    // 亮底反色：#2FE3FF / #8CFF3D / #FFE100 这类荧光在浅色背景上「发光看不见」，
    // 整体按 0.5 压深成深青/墨绿/土黄（色调不变，只掉亮度），亮度关系仍然保留。
    if (skin.light) color = skin.ink(color, 0.5f)

    val barW = bl.w

    fun barAt(x: Float) {
        if (cruise) {
            // 跑马灯：3.4 秒自上而下流一遍，用横切片采样 7 色渐变
            val slices = 56
            val shift = (phase / 3.4f) / 1.5f
            for (i in 0 until slices) {
                val u0 = i / slices.toFloat()
                val u1 = (i + 1) / slices.toFloat()
                drawRoundRect(
                    color = skin.ink(rampAt(u0 + shift), 0.5f).copy(alpha = alpha),
                    topLeft = Offset(x * d - barW / 2f * d, (top + barH * u0) * d),
                    size = Size(barW * d, barH * (u1 - u0) * d + 1f),
                    cornerRadius = CornerRadius(0f, 0f)
                )
            }
            // 1.0 的 box-shadow：0 0 16px 3px rgba(255,255,255,.28) + 0 0 26px 8px rgba(0,229,255,.26)
            for (i in 3 downTo 1) {
                drawRoundRect(
                    color = Color(0xFF00E5FF).copy(alpha = 0.05f * i),
                    topLeft = Offset((x - barW * 0.55f * i) * d, top * d),
                    size = Size(barW * (1f + 1.1f * i) * d, barH * d),
                    cornerRadius = CornerRadius(barW * i * d, barW * i * d)
                )
            }
            return
        }
        // box-shadow: 0 0 18px 2px glow + 0 0 4px glow → 10 层二次衰减的柔光（不是硬边矩形）+ 灯芯
        val layers = 10
        for (i in layers downTo 1) {
            val k = i / layers.toFloat()                    // 1 = 最外层
            val grow = barW * 1.65f * k                     // 最外一层约等于 18px 辉光
            drawRoundRect(
                color = color.copy(alpha = alpha * glowA * 0.055f * (1f - 0.55f * k)),
                topLeft = Offset((x - grow / 2f) * d, top * d),
                size = Size((barW + grow) * d, barH * d),
                cornerRadius = CornerRadius((barW + grow) / 2f * d, (barW + grow) / 2f * d)
            )
        }
        drawRoundRect(
            color = color.copy(alpha = alpha),
            topLeft = Offset((x - barW / 2f) * d, top * d),
            size = Size(barW * d, barH * d),
            cornerRadius = CornerRadius(barW / 2f * d, barW / 2f * d)
        )
    }
    barAt(bl.cx)
    barAt(br.cx)
}

/**
 * 加速光效（原来叫「加速光圈」，1.0 的真源是 `#screenGlow` + `#waveCv`，5895~5990 / 7663~7790 行）。
 *
 * **关于「小米 SU7 同款」**：SU7 的公开资料里只有「运动模式有专属主题」「弹射模式时仪表和中控会有很酷的动画」
 * 这类描述，没有逐帧的参数或矢量稿可抄，所以这里不敢说「同款还原」。做法是把它那类**速度感光效**的通用构成
 * 都做上：切向速度线拖影 + 径向星芒 + 中心呼吸辉光 + 沿表盘弧跑的一道扫光 + 弹射瞬间的爆闪外扩，
 * 全部随「车速 / 加速度」实时变化，而不是只按车速淡淡地亮一下。
 *
 * 结构（从里到外，都压在卡片下面，玻璃卡会把它滤成柔光）：
 *  A 中心辉光：`radialGradient`，亮度 = 脉冲相位 + 加速度强度 + 弹射爆闪；
 *  B 1.0 的五层脉冲柔光环：完全保留（三笔叠柔光、周期随车速、5% 渐入），这是和 1.0 对齐的底子；
 *  C 切向速度线：沿半径 arcR×1.03~1.33 的一圈环带里 10~24 道短弧，整体按 `spin` 旋转（0.3~1.9 圈/秒），
 *    每道「暗尾巴 + 亮头芯」两笔，长度 = 车速 + 加速度；
 *  D 径向星芒：24/34 根由内向外放射的细线，反向慢转（-0.35×spin）做出远近层次；
 *  E 扫光：沿着 135°→405° 的表盘弧按脉冲相位跑一遍，宽度随车速变宽；
 *  F 弹射爆闪：BOOST 上升沿触发一次，620ms 内两圈环迅速外扩 + 一记整屏暖白闪（亮底不铺）。
 *
 * 亮度门限照 1.0：`op = boost ? 1 : clamp((pct-0.26)*1.5, 0, 1)`，也就是 26 km/h 以下完全不亮、P 档不亮。
 */
internal fun DrawScope.drawAccRipple(
    f: DashFrame, t: Telemetry, skin: ClusterSkin, d: Float, clockMs: Long, st: AccRipple,
    style: String = "su7", enabled: Boolean = true
) {
    val cx = f.ring.cx * d
    val cy = f.ring.cy * d
    val ringR = f.ring.r * d
    val arcR = ringR * 0.80f
    val arcW = ringR * 0.04f
    if (arcR <= 0f) return
    val c = Offset(cx, cy)
    val portrait = f.orientation == Orientation.PORTRAIT
    val parked = t.parkOn == true
    val speed = t.speedKmh
    val pctRaw = if (parked || speed == null) 0f else (speed / 100f).coerceIn(0f, 1f)
    val boost = t.vbMood == VbMood.BOOST
    // 不再是「26 km/h 以下完全不亮」的一刀切：从 4 km/h 起连续爬升，68 km/h 到顶。
    // 10/20/30…60 每一档都有肉眼可见的差别，元素数量也跟着这一条曲线一根一根长出来。
    if (!enabled) {
        st.tick(clockMs, 0f, 0f, speed, false)
        return
    }
    val period = (6.4f - 5.35f * pctRaw) * 0.62f * (if (boost) 0.92f else 1f)
    val fr = st.tick(clockMs, period, pctRaw, speed, boost)
    // 后面所有几何/亮度都用这条**平滑车速**，避免车速读数抖动被放大成画面抖动
    val pctS = (fr.spd / 100f).coerceIn(0f, 1f)
    val prog0 = smooth01(pctS / 0.55f)
    // 加速度强度只走 tick 里那条平滑曲线（8 km/h/s 记满、1.2s 回落），不再被 BOOST 一步顶到 1：
    // 否则一进 BOOST 光效会整块变粗变亮，就是「突然变多」
    val push = fr.push
    // push 本身是随加速度平滑涨落的量，所以「加速更亮」也是一条连续曲线，不会跳
    val op = (prog0 + (1f - prog0) * push * 0.40f).coerceIn(0f, 1f)
    if (op <= 0.008f) return
    val pct = pctS
    val lw = if (portrait) 0.5f else 1f
    val lightK = if (skin.light) 0.32f else 1f
    val base = skin.ink(Color(0xFFFFF6CE), 0.42f)
    val core = skin.ink(Color(0xFFFFFCEE), 0.42f)
    val warm = skin.ink(Color(0xFFFFB25E), 0.42f)

    when (style) {
        AccFx.AURORA -> drawAccAurora(cx, cy, arcR, c, portrait, pct, op, fr, push, lw, lightK, base, core, warm, skin, d)
        else -> drawAccNova(cx, cy, arcR, arcW, c, portrait, pct, op, fr, push, lw, lightK, base, core, warm, skin, d)
    }
}

/** 加速光效的款式 id（设置 › 外观设置 › 加速光效 里选） */
object AccFx {
    /** 脉冲光环（默认）：中心辉光 + 五层脉冲柔光环 + 切向拖影 + 弧上刻度 + 扫光 + 弹射爆闪（已单独摘掉星芒） */
    const val NOVA = "nova"
    /** 极光流带 */
    const val AURORA = "aurora"
    val all = listOf(NOVA, AURORA)
}

/**
 * 款式 1（默认）：螺旋丸 —— 照小米 SU7 Ultra 弹射画面重做。
 *
 * 参考来源：抖音「我发现好多车主不知道这个炫酷功能」(2025-03-20) 里演示的 SU7 弹射画面，
 * 原话就叫「**螺旋丸弹射画面**」；视频抽帧里能看到结构：
 *  · 一块黑底上，几道**螺旋臂**从中心甩出来，臂上是一串串小圆点，越往外点越小、越稀；
 *  · 中心是一团很亮的白核 + 一层同色雾（蓝版是青蓝，Ultra 金色版是琥珀金——用户截图那屏就是金的）；
 *  · 整体在高速旋转，车速越高转得越快，臂的卷曲度也更大；
 *  · 弹射瞬间先是一个亮点、随后螺旋张开铺满屏。
 * 之前做的「同心圆点阵」是错的：参考画面是**螺旋臂**不是同心环，所以重写。
 */
/**
 * 弹射爆闪：burst 阶段从环外推出几圈白光 + 宽光晕，900ms 内 smoothstep 收尾（各款式共用）。
 */
private fun DrawScope.drawAccBurst(
    arcR: Float, c: Offset, fr: AccRipple.Phase, op: Float, lw: Float,
    base: Color, core: Color, d: Float
) {
    val b = fr.burst
    if (b <= 0.01f) return
    for (i in 0 until 3) {
        val p = ((b * 1.6f) + i / 3f) % 1f
        val rr = arcR * (1.0f + 0.55f * p)
        val a = (1f - p) * b * op
        drawCircle(base.copy(alpha = (a * 0.28f).coerceIn(0f, 1f)), rr, c, style = Stroke((10f + 24f * p) * lw * d))
        drawCircle(core.copy(alpha = (a * 0.85f).coerceIn(0f, 1f)), rr, c, style = Stroke((2.2f + 6f * p) * lw * d))
    }
}

/** 款式 2：星芒速度线（alpha35 那套，A~F 六层）——默认款 */
private fun DrawScope.drawAccNova(
    cx: Float, cy: Float, arcR: Float, arcW: Float, c: Offset, portrait: Boolean, pct: Float, op: Float,
    fr: AccRipple.Phase, push: Float, lw: Float, lightK: Float,
    base: Color, core: Color, warm: Color, skin: ClusterSkin, d: Float
) {
    // ---- A 中心辉光（脉冲 + 加速度 + 弹射）
    val pulse = 0.5f + 0.5f * sin(fr.acc * TWO_PI)
    val gA = (0.09f + 0.09f * pulse + 0.18f * push + 0.30f * fr.burst) * op * lightK
    val gR = arcR * 1.45f
    drawCircle(
        brush = Brush.radialGradient(
            listOf(warm.copy(alpha = gA.coerceIn(0f, 0.6f)), Color(0x00000000)),
            center = c, radius = gR
        ),
        radius = gR, center = c
    )

    // ---- B 1.0 的五层脉冲柔光环（三笔叠柔光，参数不动）
    // 外扩光圈只在 45 km/h 以上才出现：45 码起淡入，57 码左右满（用户要求，低速时这圈太抢）
    val ringGate = smooth01((pct - 0.45f) / 0.12f)
    val maxR = (if (portrait) 400f else 1090f) * d
    var rStart = arcR + 10f * d
    if (rStart > maxR * 0.75f) rStart = maxR * 0.35f
    val layers = if (portrait) 4 else 5
    val visW = 1.4f + 3.4f * pct
    for (i in 0 until layers) {
        val p = (fr.acc + i / layers.toFloat()) % 1f
        val wgt = (visW - i).coerceIn(0f, 1f)
        if (wgt <= 0.01f) continue
        val a = op * alphaOfRipple(p, pct) * wgt * ringGate
        if (a < 0.02f) continue
        val rr = rStart + (maxR - rStart) * p
        drawCircle(base.copy(alpha = a * 0.10f), rr, c, style = Stroke((70f + 30f * p) * lw * d))
        drawCircle(base.copy(alpha = a * 0.26f), rr, c, style = Stroke((34f + 14f * p) * lw * d))
        drawCircle(core.copy(alpha = a * 0.85f), rr, c, style = Stroke((8f + 3f * p) * lw * d))
    }

    // ---- C 切向速度线（拖影）：环带 1.03~1.33 倍弧半径
    val prog = smooth01(pct / 0.55f)
    // 道数不再用 toInt() 一档一档跳：角度分布按上限铺满，靠权重一根一根淡入（视觉上是长出来的）
    val streakN = if (portrait) 18 else 24
    val angStep = TWO_PI / streakN
    for (i in 0 until streakN) {
        val j1 = (i * 0.618034f) % 1f          // 黄金比打散，免得看出格律
        val j2 = (i * 0.381966f) % 1f
        val ang = fr.spin + i * angStep + j2 * 0.55f
        val deg = ang * 180f / Math.PI.toFloat()
        val rr = arcR * (1.03f + 0.30f * j1)
        val lenDeg = (8f + 30f * pct) * (0.55f + 0.9f * j2) * (1f + 0.75f * push) * (0.30f + 0.70f * prog)
        val w = (2.0f + 3.2f * pct) * lw * d
        val aBase = op * (0.26f + 0.50f * pct) * (0.50f + 0.50f * j1)
        if (aBase <= 0.004f) continue
        // 暗尾巴（宽一点、更长）
        drawArc(
            color = warm.copy(alpha = aBase * 0.22f),
            startAngle = deg - lenDeg, sweepAngle = lenDeg, useCenter = false,
            topLeft = Offset(cx - rr, cy - rr), size = Size(rr * 2f, rr * 2f),
            style = Stroke(w * 1.7f, cap = StrokeCap.Round)
        )
        // 亮头芯（窄、短、白）
        drawArc(
            color = core.copy(alpha = aBase),
            startAngle = deg - lenDeg * 0.30f, sweepAngle = lenDeg * 0.30f, useCenter = false,
            topLeft = Offset(cx - rr, cy - rr), size = Size(rr * 2f, rr * 2f),
            style = Stroke(w, cap = StrokeCap.Round)
        )
    }

    // ---- D 径向星芒已单独拆成「光线」款（AccFx.RAY），本款不再画

    // ---- D2 弧上刻度点亮：参考图里光环上有一圈亮刻度，这里把 21 根刻度按相位轮流点亮
    val litCount = (0.35f + 0.5f * pct + 0.3f * push).coerceIn(0f, 1f)
    for (i in 0..20) {
        val ang = Math.toRadians(135.0 + 13.5 * i)
        val wave = 0.5f + 0.5f * sin(fr.spin * 1.2f - i * 0.55f)
        val a = op * litCount * (0.15f + 0.55f * wave)
        if (a < 0.03f) continue
        val major = i % 5 == 0
        drawLine(
            core.copy(alpha = a * (if (major) 1f else 0.6f)),
            Offset(cx + (cos(ang) * arcR * 1.10f).toFloat(), cy + (sin(ang) * arcR * 1.10f).toFloat()),
            Offset(cx + (cos(ang) * arcR * 1.15f).toFloat(), cy + (sin(ang) * arcR * 1.15f).toFloat()),
            strokeWidth = (1.2f + 1.4f * pct) * lw * d, cap = StrokeCap.Round
        )
    }

    // ---- E 沿表盘弧跑的一道扫光（跟着脉冲相位，一圈一次）
    val sweepPos = 135f + 270f * fr.acc
    val sweepLen = 16f + 44f * pct
    if (sweepPos - sweepLen >= 135f && sweepPos <= 405f) {
        drawArc(
            color = core.copy(alpha = op * 0.30f),
            startAngle = sweepPos - sweepLen, sweepAngle = sweepLen, useCenter = false,
            topLeft = Offset(cx - arcR, cy - arcR), size = Size(arcR * 2f, arcR * 2f),
            style = Stroke(arcW * 2.2f, cap = StrokeCap.Round)
        )
        drawArc(
            color = core.copy(alpha = op * 0.70f),
            startAngle = sweepPos - sweepLen * 0.55f, sweepAngle = sweepLen * 0.55f, useCenter = false,
            topLeft = Offset(cx - arcR, cy - arcR), size = Size(arcR * 2f, arcR * 2f),
            style = Stroke(arcW * 0.9f, cap = StrokeCap.Round)
        )
    }

    // ---- F 弹射爆闪：BOOST 上升沿，620ms 内两圈外扩 + 一记整屏暖白闪
    if (fr.burst > 0.02f) {
        val k = 1f - fr.burst
        val a = fr.burst * op
        val rr = arcR * (1.02f + 1.55f * k)
        drawCircle(core.copy(alpha = 0.40f * a), rr, c, style = Stroke((5f + 10f * k) * lw * d))
        drawCircle(base.copy(alpha = 0.16f * a), rr * 1.06f, c, style = Stroke((16f + 30f * k) * lw * d))
        if (!skin.light) drawRect(warm.copy(alpha = 0.09f * a))
    }
}

/** 款式 3：极光流带——5 条螺旋光带绕着码表盘旋转飘带，颜色青绿→紫→暖金渐变；加速度越大带子越粗越快 */
private fun DrawScope.drawAccAurora(
    cx: Float, cy: Float, arcR: Float, c: Offset, portrait: Boolean, pct: Float, op: Float,
    fr: AccRipple.Phase, push: Float, lw: Float, lightK: Float,
    base: Color, core: Color, warm: Color, skin: ClusterSkin, d: Float
) {
    val pulse = 0.5f + 0.5f * sin(fr.acc * TWO_PI)
    val gA = (0.10f + 0.10f * pulse + 0.20f * push + 0.28f * fr.burst) * op * lightK
    drawCircle(
        brush = Brush.radialGradient(
            listOf(warm.copy(alpha = gA.coerceIn(0f, 0.6f)), Color(0x00000000)),
            center = c, radius = arcR * 1.5f
        ),
        radius = arcR * 1.5f, center = c
    )
    val colA = skin.ink(Color(0xFF3CF5C8), 0.42f)   // 薄荷青绿
    val colB = skin.ink(Color(0xFF7B6BFF), 0.42f)   // 紫
    val colC = core                                 // 暖白
    val ribbons = if (portrait) 4 else 5
    val prog = smooth01(pct / 0.55f)
    val segs = 22
    val twist = 1.55f + 0.55f * pct + 0.5f * push
    val baseSpin = fr.spin * 0.55f
    for (r in 0 until ribbons) {
        // 带子一条一条飘进来：低速 1 条，60 码以后才 5 条齐飘
        val ribW = smooth01((prog * (ribbons + 1.7f) - r - 0.3f) / 1.7f)
        if (ribW <= 0.01f) continue
        val off = r * TWO_PI / ribbons + (r * 0.618f) % 1f
        val ph = 0.5f + 0.5f * sin(fr.spin * 0.8f + r * 1.9f)
        val thick = (3.2f + 3.4f * pct + 3.0f * push) * (0.7f + 0.5f * ph) * lw * d
        for (sIdx in 0 until segs) {
            val u0 = sIdx / segs.toFloat()
            val u1 = (sIdx + 1) / segs.toFloat()
            val aRad0 = arcR * (0.86f + (0.62f + 0.35f * pct) * u0)
            val aRad1 = arcR * (0.86f + (0.62f + 0.35f * pct) * u1)
            val ang0 = baseSpin + off + twist * u0
            val ang1 = baseSpin + off + twist * u1
            val p0 = Offset(cx + cos(ang0) * aRad0, cy + sin(ang0) * aRad0)
            val p1 = Offset(cx + cos(ang1) * aRad1, cy + sin(ang1) * aRad1)
            // 尾巴淡、头亮：u=0 头（亮），u=1 尾（淡）
            val fade = (1f - u0).coerceIn(0f, 1f)
            val a = op * (0.10f + 0.55f * fade * fade) * (0.55f + 0.45f * pct) * ribW
            if (a < 0.02f) continue
            val col = when {
                u0 < 0.38f -> lerpColor(colC, colA, u0 / 0.38f)
                u0 < 0.72f -> lerpColor(colA, colB, (u0 - 0.38f) / 0.34f)
                else -> lerpColor(colB, warm, (u0 - 0.72f) / 0.28f)
            }
            // 三笔：宽而淡的光晕 / 中 / 细亮芯
            drawLine(col.copy(alpha = a * 0.16f), p0, p1, strokeWidth = thick * 3.2f, cap = StrokeCap.Round)
            drawLine(col.copy(alpha = a * 0.42f), p0, p1, strokeWidth = thick * 1.5f, cap = StrokeCap.Round)
            drawLine(core.copy(alpha = a * 0.80f), p0, p1, strokeWidth = thick * 0.45f, cap = StrokeCap.Round)
        }
    }
    // 外圈一道极细的光环随带子反向转一点，收个边
    for (i in 0 until 3) {
        val p = (fr.acc + i / 3f) % 1f
        val rr = arcR * (1.02f + 0.9f * p)
        drawCircle(colA.copy(alpha = op * 0.22f * (1f - p)), rr, c, style = Stroke((6f + 10f * p) * lw * d))
    }
    drawAccBurst(arcR, c, fr, op, lw, base, core, d)
}

/** 0→1 的平滑过渡（smoothstep），光效所有「由少到多」的量都走它，保证没有台阶 */
private fun smooth01(v: Float): Float {
    val t = v.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun lerpColor(a: Color, b: Color, kIn: Float): Color {
    val k = kIn.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * k,
        green = a.green + (b.green - a.green) * k,
        blue = a.blue + (b.blue - a.blue) * k,
        alpha = 1f
    )
}

private const val TWO_PI = 6.2831855f

/** 1.0 的 alphaOf(p, k)：5% 处渐入，淡出点 end = 0.62 + 0.30k（b127 把中段拉平过，照抄） */
private fun alphaOfRipple(p: Float, k: Float): Float {
    val end = 0.62f + 0.30f * k
    return when {
        p < 0.05f -> 0.95f * (p / 0.05f)
        p < end -> 0.95f - 0.30f * ((p - 0.05f) / (end - 0.05f))
        else -> (0.65f * (1f - (p - end) / (1f - end))).coerceAtLeast(0f)
    }
}

/**
 * 光效相位积分器：周期 T 随车速变、切向转速随车速/加速度变、弹射要认上升沿，
 * 所以全部按帧积分（不能用「当前时刻 / 当前周期」直接算，否则车速一变整体跳一下）。
 */
internal class AccRipple {

    /** 一帧的相位快照 */
    data class Phase(
        val acc: Float, val spin: Float, val burst: Float, val push: Float,
        /** 光刺专用转角：逐帧积分出来的，不随车速乘系数，所以不会「抽一下」 */
        val ray: Float = 0f,
        /** 一阶低通后的车速（km/h）：光效的长度/亮度都吃它，读数抖也不会跳 */
        val spd: Float = 0f
    )

    private var acc = 0f              // 慢脉冲 0..1
    private var spin = 0f             // 切向旋转角 0..2π
    private var last = -1L
    private var lastSpeed: Float? = null
    private var push = 0f             // 加速度强度 0~1（8 km/h/s 记满，1.2s 时间常数回落）
    private var lastBoost = false
    private var burstAt = -1_000_000L
    private var ray = 0f              // 光刺转角（反方向慢慢转），逐帧积分
    private var spdS = 0f             // 平滑车速

    fun tick(
        clockMs: Long, periodSec: Float, pct: Float, speedKmh: Float?, boost: Boolean
    ): Phase {
        val dtMs = if (last < 0L) 0L else (clockMs - last).coerceIn(0L, 200L)
        last = clockMs
        val dt = dtMs / 1000f
        if (periodSec > 0.02f) acc = (acc + dt / periodSec) % 1f
        // 切向转速：静止 0.30 圈/秒 → 满速 1.75 圈/秒，急加速再 ×1.35
        val turns = (0.30f + 1.45f * pct) * (if (boost) 1.35f else 1f)
        spin = (spin + dt * turns * TWO_PI) % TWO_PI
        // 平滑车速：0.35s 时间常数的一阶低通。车速读数本来就会抖，直接拿它算长度/亮度就会一顿一顿的
        val spdTarget = speedKmh ?: 0f
        if (dtMs == 0L || dt <= 0f) spdS = spdTarget   // 首帧 / 时间没走：直接对齐，别从 0 爬
        spdS += (spdTarget - spdS) * (dt / 0.35f).coerceAtMost(1f)
        // 光刺自转：转速随平滑车速连续变化，但角度是**积分**出来的 → 变速只改变「转多快」，不会跳相位
        val rayTurns = 0.07f + 0.33f * (spdS / 100f).coerceIn(0f, 1f)
        ray = (ray - dt * rayTurns * TWO_PI) % TWO_PI
        // 加速度：用相邻两帧车速差分；上升立刻跟上，回落走 1.2s 时间常数（不然一松电门光就没了）
        val prev = lastSpeed
        if (prev != null && speedKmh != null && dt > 0.001f) {
            val a = ((speedKmh - prev) / dt).coerceIn(-30f, 40f)
            val target = (a / 8f).coerceIn(0f, 1f)
            push = if (target > push) target else push + (target - push) * (dt / 1.2f).coerceAtMost(1f)
        } else {
            push *= 0.98f
        }
        lastSpeed = speedKmh
        if (boost && !lastBoost) burstAt = clockMs
        lastBoost = boost
        // 弹射爆闪：时长 620→900ms，且用 smoothstep 收尾，不会「啪」一下就没了
        val burst = smooth01(1f - (clockMs - burstAt) / 900f)
        return Phase(acc, spin, burst, push.coerceIn(0f, 1f), ray, spdS)
    }
}

// ------------------------------------------------------------------ 顶栏 / 胶囊

private fun DrawScope.drawHeader(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float) {
    val b = f.box("mid")
    val spBig = min(f.sp("hdr.time") * d, b.h * d * 0.52f)
    val spCap = min(f.sp("hdr.caption") * d, b.h * d * 0.20f)
    val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
    // 1.0 的四格：时间 / 本次 / 续航 / 天气（天气的值是温度，标签是晴/多云这种）
    // 本次里程：1.0 mgTrip —— <10km 两位小数、<100km 一位、再大取整
    val tripTxt = when {
        t.tripKm < 10f -> String.format(java.util.Locale.US, "%.2f", t.tripKm)
        t.tripKm < 100f -> String.format(java.util.Locale.US, "%.1f", t.tripKm)
        else -> t.tripKm.roundToInt().toString()
    }
    val rangeTxt = t.rangeKm?.let { it.roundToInt().toString() } ?: "--"
    val vals = listOf(time, tripTxt, rangeTxt, t.weatherTempC?.let { "$it℃" } ?: "--")
    // 天气那一格：标签（晴/阴…）后面跟一句 2 小时内的转折提醒；没有转折就只显示标签（不编话）
    val wxCap = (t.weatherLabel ?: "天气") + (t.wxHint?.let { " · " + it } ?: "")
    val caps = listOf("时间", "本次", "续航", wxCap)
    val cw = b.w / vals.size
    inBox(b, d, 1f) {
        vals.forEachIndexed { i, v ->
            val cx = (b.x + cw * i + cw / 2f) * d
            // 值：数字与单位分开量，单位跟在大字右侧基线
            val placed = label(
                m, v, cx, b.y * d + b.h * d * 0.10f, spBig,
                if (v == "--") skin.textFaint else skin.textMain,
                cw * d * 0.86f, FontWeight.Bold, TextAlign.Center, tnum = v != time
            )
            label(
                m, caps[i], cx, (b.y + b.h * 0.66f) * d, spCap, skin.textCap,
                cw * d * 0.94f, FontWeight.Normal, TextAlign.Center
            )
            // 竖分隔线（1.0 的 .mg-sep）
            if (i < vals.size - 1) {
                val sepX = (b.x + cw * (i + 1)) * d
                drawLine(
                    skin.hair, Offset(sepX, b.y * d + b.h * d * 0.16f),
                    Offset(sepX, b.y * d + b.h * d * 0.72f), strokeWidth = 1f * d
                )
            }
            if (placed.w > cw * d) { /* 已在 label 内部缩过字号 */ }
        }
    }
}

/** 左上设备胶囊（1.0 的 .hud-top .brand）：与卡片同一块玻璃、同一个 alpha */
private fun DrawScope.drawBrand(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float, glass: GlassParams? = null) {
    if (!f.boxes.containsKey("chip.dev")) return
    val b = f.box("chip.dev")
    val a = glass?.alpha ?: 0.86f
    val r = CornerRadius(b.h * d / 2f, b.h * d / 2f)
    drawGlassSlab(b.x * d, b.y * d, b.w * d, b.h * d, b.h * d / 2f, skin.glassTint, a)
    drawRoundRect(skin.glassStroke, Offset(b.x * d, b.y * d), Size(b.w * d, b.h * d), r, style = Stroke(1f * d))
    val dotR = b.h * d * 0.11f
    val dotC = Offset(b.x * d + b.h * d * 0.42f, b.cy * d)
    val on = t.ctrlReady
    drawCircle(if (on) skin.accentGood else skin.textFaint.copy(alpha = 0.65f), dotR, dotC)
    if (on) drawCircle(skin.accentGood.copy(alpha = 0.28f), dotR * 2.1f, dotC)
    val spName = min(f.sp("chip.dev") * d, b.h * d * 0.46f)
    val nameX = dotC.x + dotR * 2.4f
    val placed = label(
        m, if (on) (t.ctrlName ?: "控制器") else "未连接控制器", nameX, b.cy * d - spName * 0.62f,
        spName, if (on) skin.textMain else skin.textDim, b.right * d - nameX - b.h * d * 0.2f,
        FontWeight.SemiBold
    )
    label(
        m, if (on) "蓝牙已连接" else "蓝牙未连接",
        placed.x + placed.w + 6f * d, b.cy * d - spName * 0.44f,
        spName * 0.66f, skin.textFaint, b.right * d - (placed.x + placed.w) - 6f * d
    )
}

/**
 * 三枚状态胶囊（1.0 的 .hud-top .chip）：**和卡片同一块玻璃、同一个 alpha**。
 * 1.0 的取值：背景 rgba(12,17,23,glassA)、描边 rgba(12,17,23,.14)、圆角 20px、
 * 内文 `<span>BMS</span><b>连接中</b>` —— span 用 #CBD8E4，b 用 #F7FBFF 加粗。
 * 1.0 新版把 .chip.ok 的背景/描边也压成同一块玻璃，所以状态只靠文字体现，不再单独加色底。
 */
private fun DrawScope.drawChips(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float, glass: GlassParams? = null) {
    val sp = f.sp("chip") * d
    data class Chip(val id: String, val name: String, val on: Boolean, val state: String)
    // 文案照 1.0 的 onNativeState：有帧 = 已连接；蓝牙连着但还没回帧 = 连接中；否则未连接。
    // 之前把「有帧」写成「连接中」、断帧写「未连接」，所以明明连上了界面却说连接中。
    val chips = listOf(
        Chip("chip.bms", "BMS", t.bmsReady || t.cloudSoc != null,
            when {
                t.bmsReady -> "已连接"
                t.bmsName != null -> "连接中"
                t.cloudSoc != null -> "云端连接"
                else -> "未连接"
            }),
        Chip("chip.ctrl", "CTRL", t.ctrlReady,
            when {
                t.ctrlReady -> "已连接"
                t.ctrlName != null -> "连接中"
                else -> "未连接"
            }),
        Chip("chip.gps", "GPS", t.gpsReady, if (t.gpsReady) "已锁定" else "未定位")
    )
    val a = glass?.alpha ?: 0.86f
    for (c in chips) {
        val b = f.box(c.id)
        val r = CornerRadius(b.h * d / 2f, b.h * d / 2f)
        drawGlassSlab(b.x * d, b.y * d, b.w * d, b.h * d, b.h * d / 2f, skin.glassTint, a)
        drawRoundRect(skin.glassStroke, Offset(b.x * d, b.y * d), Size(b.w * d, b.h * d), r, style = Stroke(1f * d))
        inBox(b, d, 0.5f) {
            runs(
                m,
                listOf(
                    Run(c.name, sp, skin.chipName),
                    Run(c.state, sp, skin.chipVal, FontWeight.Bold)
                ),
                b.cx * d, b.cy * d - sp * 0.62f, 4f * d, b.w * d * 0.86f, TextAlign.Center
            )
        }
    }
}

// ------------------------------------------------------------------ 码表

private fun DrawScope.drawRing(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float) {
    val cx = f.ring.cx * d
    val cy = f.ring.cy * d
    val r = f.ring.r * d
    if (r <= 0f) return

    // 1.0 的码表环（真源 4849~4851 / 5500~5513）：
    //   SVG viewBox 250、圆心 125、弧半径 100（= 半径的 0.80）、rotate(135)、dasharray 471.2/628.3 → 270° 弧
    //   也就是**底下 90° 是空的**，只有左下一段起、右下一段落；
    //   刻度 21 根（i=0..20，角度 135+13.5i），落在弧外 110~115（= 弧半径的 1.10~1.15），每 5 根加亮。
    val arcR = r * 0.80f
    val arcW = r * 0.04f                      // 1.0 的 stroke-width 5 / 半径 125
    drawArc(
        color = skin.ringTrack, startAngle = 135f, sweepAngle = 270f, useCenter = false,
        topLeft = Offset(cx - arcR, cy - arcR), size = Size(arcR * 2f, arcR * 2f),
        style = Stroke(width = arcW, cap = StrokeCap.Round)
    )
    for (i in 0..20) {
        val ang = Math.toRadians(135.0 + 13.5 * i)
        val major = i % 5 == 0
        drawLine(
            if (major) skin.ringTick.copy(alpha = 0.32f) else skin.ringTick.copy(alpha = 0.22f),
            Offset(cx + (cos(ang) * arcR * 1.10f).toFloat(), cy + (sin(ang) * arcR * 1.10f).toFloat()),
            Offset(cx + (cos(ang) * arcR * 1.15f).toFloat(), cy + (sin(ang) * arcR * 1.15f).toFloat()),
            strokeWidth = r * 0.0104f,          // 1.0 的 1.3 / 半径 125
            cap = StrokeCap.Round
        )
    }
    val speed = t.speedKmh
    if (speed != null) {
        // 1.0：pct = min(1, 车速 / 满速)，满速默认 100；P 档（驻车）一律归零
        val parked = t.parkOn == true
        val pct = if (parked) 0f else (speed / 100f).coerceIn(0f, 1f)
        val arcColor = if (speed >= 60f) skin.arcHot else skin.arcNormal
        // 1.0 的 drop-shadow(0 0 12px …)：先铺一层更宽更淡的弧当辉光
        drawArc(
            color = arcColor.copy(alpha = 0.28f), startAngle = 135f, sweepAngle = 270f * pct, useCenter = false,
            topLeft = Offset(cx - arcR, cy - arcR), size = Size(arcR * 2f, arcR * 2f),
            style = Stroke(width = arcW * 3f, cap = StrokeCap.Round)
        )
        drawArc(
            color = arcColor, startAngle = 135f, sweepAngle = 270f * pct, useCenter = false,
            topLeft = Offset(cx - arcR, cy - arcR), size = Size(arcR * 2f, arcR * 2f),
            style = Stroke(width = arcW, cap = StrokeCap.Round)
        )
    }
    // 车速：字号按环半径限高，km/h 与定位状态**跟着数字的下沿**排，绝不压字
    // 空数据态不给超大字号：`--` 用 0.26r 的尺寸和弱色，避免出现两块白色横砖
    //
    // P 档（驻车）时整块换成一个大写 P：照 1.0 真源 5981 行
    // `spdTxt = parkNow ? 'P' : ...`（注释：P 档置位时整块换成字母 P，解除立刻回数字，无过渡免误读）
    // 以及 4510 行 `.g-num.park + .g-unit{visibility:hidden}`（P 时 km/h 单位行隐藏），
    // 字号按 1.0 的 178px/150px ≈ 1.19 倍放大，单字符撑得开。
    val parked = t.parkOn == true
    val spSpeed = when {
        parked -> min(f.sp("speed") * d, r * 0.55f) * 1.22f
        speed == null -> min(f.sp("speed") * d, r * 0.26f)
        else -> min(f.sp("speed") * d, r * 0.55f)
    }
    val bigTxt = if (parked) "P" else (speed?.roundToInt()?.toString() ?: "--")
    val placed = label(
        m, bigTxt, cx, cy - spSpeed * 0.60f, spSpeed,
        if (!parked && speed == null) skin.textFaint else skin.textMain,
        r * 1.10f, FontWeight.Bold, TextAlign.Center, tnum = !parked
    )
    val unitSize = min(f.sp("unit") * d, r * 0.10f)
    val gpsSize = min(f.sp("gps") * d, r * 0.062f)
    val unitY = min(placed.y + placed.h + 2f * d, cy + r * 0.62f)
    // P 档不画 km/h（1.0 的 .g-unit 隐藏），但「霍尔 / GPS」来源照旧显示
    val srcY = if (parked) unitY else min(unitY + unitSize * 1.55f, cy + r * 0.8f)
    if (!parked) {
        label(m, "km / h", cx, unitY, unitSize, skin.textDim, r * 0.8f, FontWeight.Medium, TextAlign.Center)
    }
    // 1.0 的 spdSrcTag（5917 行）：霍尔档写「霍尔」，GPS 档写「GPS」，没定位才写「no fix」
    val srcText = when {
        t.speedFromHall -> "霍尔"
        t.gpsReady -> "GPS"
        else -> "no fix"
    }
    label(
        m, srcText, cx, srcY,
        gpsSize, skin.textFaint, r * 0.7f, FontWeight.Medium, TextAlign.Center
    )
}

// ------------------------------------------------------------------ 卡片

/** 布局单位 u（与 DashLayout 同一支）：卡片内边距/间距都以它为基准，竖横屏等比一致 */
private fun frameU(f: DashFrame): Float =
    if (f.orientation == Orientation.LANDSCAPE) min(f.canvasW / 1568f, f.canvasH / 720f)
    else min(f.canvasW / 720f, f.canvasH / 1568f)

/**
 * 卡片内边距（dp）：照 1.0 的 `.ns-card{padding:9px 15px}` 取 横向 15 / 纵向 10（随 u 等比）。
 * 之前写死成 `gap*0.62 ≈ 4.96`——字几乎贴着卡片左边和上边，右/下却空一大块。
 * 现在左列三卡、右列两卡共用同一套内边距，标题、数值、分隔线全部落在同一条内边距线上。
 */
// 卡内边距一律从全局规范取（DashMetrics 是唯一来源，新皮肤也必须用它）
private val CARD_PAD_X = com.yibiaotong.cluster.core.layout.DashMetrics.CARD_PAD_X
private val CARD_PAD_Y = com.yibiaotong.cluster.core.layout.DashMetrics.CARD_PAD_Y
private fun cardPadX(f: DashFrame): Float = CARD_PAD_X * frameU(f)
private fun cardPadY(f: DashFrame): Float = CARD_PAD_Y * frameU(f)

/** 只量宽度（不画，measure 与 `label` 同一套）：给「数字 + 单位」整组水平居中用 */
private fun DrawScope.textW(
    m: TextMeasurer, text: String, sizePx: Float, weight: FontWeight = FontWeight.Normal, tnum: Boolean = false
): Float = m.measure(
    text = text,
    style = TextStyle(
        fontSize = sizePx.toSp(), fontWeight = weight,
        fontFeatureSettings = if (tnum) "tnum" else null
    ),
    maxLines = 1, softWrap = false, overflow = TextOverflow.Clip
).size.width.toFloat()

/** 只量高度（不画）：给「两行不同字号底对齐 / 竖直居中」用 */
private fun DrawScope.textH(
    m: TextMeasurer, text: String, sizePx: Float, weight: FontWeight = FontWeight.Normal, tnum: Boolean = false
): Float {
    val l = m.measure(
        text = text,
        style = TextStyle(
            fontSize = sizePx.toSp(), fontWeight = weight,
            fontFeatureSettings = if (tnum) "tnum" else null
        ),
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip
    )
    return l.size.height.toFloat()
}

/** 单行文字按竖直中心摆：cy = 这一行的中心（`label` 是按顶边摆，两种字号并排时就会一高一低） */
private fun DrawScope.labelMid(
    m: TextMeasurer, text: String, x: Float, cy: Float, sizePx: Float, color: Color,
    maxWidth: Float = Float.MAX_VALUE, weight: FontWeight = FontWeight.Normal,
    align: TextAlign = TextAlign.Left, tnum: Boolean = false
): Placed {
    fun measure(size: Float) = m.measure(
        text = text,
        style = TextStyle(
            fontSize = size.toSp(), color = color, fontWeight = weight, textAlign = align,
            fontFeatureSettings = if (tnum) "tnum" else null,
            shadow = androidx.compose.ui.graphics.Shadow(
                color = gTextShadow, offset = Offset(0f, 1.2f * density), blurRadius = 6f * density
            )
        ),
        constraints = Constraints(maxWidth = if (maxWidth == Float.MAX_VALUE) 100000 else maxWidth.toInt().coerceAtLeast(1)),
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip
    )
    var size = sizePx
    var layout = measure(size)
    while (maxWidth != Float.MAX_VALUE && layout.size.width > maxWidth && size > 9f * density) {
        size *= 0.92f
        layout = measure(size)
    }
    val dx = when (align) {
        TextAlign.Center -> x - layout.size.width / 2f
        TextAlign.Right -> x - layout.size.width
        else -> x
    }
    val dy = cy - layout.size.height / 2f
    drawText(layout, topLeft = Offset(dx, dy))
    return Placed(dx, dy, layout.size.width.toFloat(), layout.size.height.toFloat())
}

/**
 * 卡片标题行：标题左对齐、右上角备注右对齐，**两者共用一条竖直中心线**
 * （原来都按顶边摆，小一号的备注浮在标题上半截）。返回标题行下沿（px），卡片其余内容从这里往下排。
 */
private fun DrawScope.cardHead(
    f: DashFrame, m: TextMeasurer, skin: ClusterSkin, d: Float,
    id: String, title: String?, tag: String? = null, tagColor: Color = skin.textFaint
): Float {
    val b = f.box(id)
    val padX = cardPadX(f) * d
    val padY = cardPadY(f) * d
    val ts = f.sp("card.title") * d
    val titleCy = b.y * d + padY + textH(m, title ?: "", ts, FontWeight.Medium) / 2f
    if (title == null) return b.y * d + padY
    val placed = labelMid(m, title, b.x * d + padX, titleCy, ts, skin.textCap, b.w * d * 0.58f, FontWeight.Medium)
    if (tag != null) {
        labelMid(m, tag, b.right * d - padX, titleCy, ts * 0.85f, tagColor, b.w * d * 0.36f,
            FontWeight.Normal, TextAlign.Right)
    }
    return placed.y + placed.h
}

private fun DrawScope.drawPowerCard(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float, g: GlassParams?) {
    val b = f.box("card.power")
    card(b, f.corner, skin, d, g)
    // 标题后跟来源小字（1.0 的 <i class="kv-src" id="tPowSrc">BMS</i>）：BMS 帧算的写 BMS，控制器兜底的写 CTRL
    val titleBottom = cardHead(
        f, m, skin, d, "card.power",
        if (t.powerSrc.isNotEmpty()) "实时功率 ${t.powerSrc}" else "实时功率"
    )
    val u = frameU(f) * d
    val padY = cardPadY(f) * d
    inBox(b, d) {
        // 压差已挪到「电气」卡（主人圈的那块位置），本卡只剩功率：数字与单位当作**一整组**水平居中、竖直居中
        val left = b.x * d + cardPadX(f) * d
        val right = b.right * d - cardPadX(f) * d
        val maxTotal = (right - left).coerceAtLeast(10f * d)
        val numText = t.powerW?.let { formatW(it) } ?: "--"
        val hasNum = t.powerW != null
        val unitTxt = if (hasNum) "W" else ""

        val regTop = titleBottom + 2f * u
        val regH = (b.bottom * d - padY - regTop).coerceAtLeast(10f * d)
        var unitSp = f.sp("card.key") * d * 1.15f
        val gapUnit = 6f * u

        var bigSize = min(f.sp("card.big") * d * 1.32f, regH * 0.86f)
        var numW = textW(m, numText, bigSize, FontWeight.Bold, tnum = true)
        var unitW = textW(m, unitTxt, unitSp, FontWeight.Medium)
        // 整组超宽就等比收（先收字号，单位跟着数字走）
        val need = numW + (if (unitTxt.isEmpty()) 0f else gapUnit + unitW)
        if (need > maxTotal) {
            val k = (maxTotal / need).coerceIn(0.4f, 1f)
            bigSize *= k
            unitSp *= k
            numW = textW(m, numText, bigSize, FontWeight.Bold, tnum = true)
            unitW = textW(m, unitTxt, unitSp, FontWeight.Medium)
        }
        val bigH = textH(m, numText, bigSize, FontWeight.Bold, tnum = true)
        val totalW = numW + (if (unitTxt.isEmpty()) 0f else gapUnit + unitW)
        val startX = b.cx * d - totalW / 2f
        val numY = regTop + (regH - bigH) / 2f
        label(
            m, numText, startX, numY, bigSize,
            if (hasNum) skin.textMain else skin.textFaint,
            maxTotal, FontWeight.Bold, tnum = true
        )
        if (unitTxt.isNotEmpty()) {
            // 单位 W 与数字**底对齐**（1.0 的 align-items:baseline），整组因此还是视觉居中
            val unitH = textH(m, unitTxt, unitSp, FontWeight.Medium)
            label(
                m, unitTxt, startX + numW + gapUnit, numY + bigH - unitH, unitSp,
                skin.textCap, maxTotal, FontWeight.Medium
            )
        }
    }
}

private fun DrawScope.drawKvCard(
    f: DashFrame, m: TextMeasurer, skin: ClusterSkin, d: Float,
    id: String, title: String?, rows: List<Pair<String, String>>, tag: String? = null,
    g: GlassParams? = null
) {
    val b = f.box(id)
    card(b, f.corner, skin, d, g)
    val u = frameU(f) * d
    val padX = cardPadX(f) * d
    val padY = cardPadY(f) * d
    val titleBottom = if (title != null) cardHead(f, m, skin, d, id, title, tag) else b.y * d + padY
    inBox(b, d) {
        var kv = f.sp("card.kv") * d
        var key = f.sp("card.key") * d
        // 1.0 的 .ns-kv 是「标签左、值右，行与行之间一条 1px 分隔线」，整块在（标题下沿→下内边距）里上下居中
        val top = titleBottom + 4f * u
        val bottom = b.bottom * d - padY
        val avail = (bottom - top).coerceAtLeast(kv * 1.25f)
        val rowH = min(avail / rows.size, kv * 2.05f)
        // 行数多（电气三行）或卡矮时把字号收到行高以内，绝不上下叠字；上限仍是原字号，不会无故变大
        // 行内字号上限：走全局规范（DashMetrics.ROW_TEXT_CAP），不再各处写 0.70
        val kvCap = rowH * com.yibiaotong.cluster.core.layout.DashMetrics.ROW_TEXT_CAP
        if (kv > kvCap) { kv = kvCap; key = min(key, kv * 0.78f) }
        val y0 = top + ((avail - rowH * rows.size) / 2f).coerceAtLeast(0f)
        rows.forEachIndexed { i, (k, v) ->
            // 标签与值共用同一条竖直中心线（原来按顶边摆，小标签飘在数字上半截）
            val cy = y0 + rowH * i + rowH / 2f
            labelMid(m, k, b.x * d + padX, cy, key, skin.textCap, b.w * d * 0.46f)
            labelMid(m, v, b.right * d - padX, cy, kv, skin.textMain, b.w * d * 0.52f,
                FontWeight.SemiBold, TextAlign.Right, tnum = true)
        }
        // 分隔线：只画在行与行之间，左右端与文字同一条内边距线
        for (i in 1 until rows.size) {
            val ly = y0 + rowH * i
            drawLine(
                skin.hairSoft, Offset(b.x * d + padX, ly), Offset(b.right * d - padX, ly),
                strokeWidth = 1f * d
            )
        }
    }
}

/**
 * 电气卡：总电压 / 电流 / 压差。
 * 兜底顺序（主人 18:5x 要求「读不到的就用控制器数据」）：
 *   总电压、电流 → 先 BMS，没有就用凌博控制器自报的 `ctrlVoltV / ctrlAmpA`，标题右侧小字标出来源（BMS / CTRL）；
 *   压差 → 只有 BMS 能算（要单体），控制器和云端都给不了，保持 `-- mV`，不拿别的数凑。
 */
private fun DrawScope.drawElecCard(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float, g: GlassParams?) {
    val volt = t.voltV ?: t.ctrlVoltV
    val amp = t.ampA ?: t.ctrlAmpA
    val src = when {
        t.voltV != null || t.ampA != null -> "BMS"
        t.ctrlVoltV != null || t.ctrlAmpA != null -> "CTRL"
        else -> null
    }
    drawKvCard(
        f, m, skin, d, "card.elec", "电气", listOf(
            "总电压" to (volt?.let { fmt1(it) + " V" } ?: "-- V"),
            // 电流零值不带符号：fmt1(-0.02f) 会输出「-0.0」，看着像在放电（主人 16:31 截图里的 −0.0 A）
            "电流" to (amp?.let { fmt1(if (Math.abs(it) < 0.05) 0.0 else it) + " A" } ?: "-- A"),
            // 压差（1.0 的 tDelta，单位 mV）：原来挤在功率卡右上角，现在作为电气第三行，标签左、值右
            "压差 mV" to (t.deltaMv?.let { "$it mV" } ?: "-- mV")
        ), tag = src, g = g
    )
}

private fun DrawScope.drawTempCard(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float, g: GlassParams?) =
    drawKvCard(
        f, m, skin, d, "card.temp", null, listOf(
            "控制器温度" to (t.ecuTempC?.let { "$it ℃" } ?: "-- ℃"),
            "电机温度" to (t.motorTempC?.let { "$it ℃" } ?: "-- ℃")
        ), g = g
    )

/** 云端数据有多旧：「刚刚 / N 分钟前 / N 小时前 / 日期」 */
internal fun cloudAgeText(at: Long): String {
    if (at <= 0L) return "--"
    val dt = System.currentTimeMillis() - at
    return when {
        dt < 60_000L -> "刚刚"
        dt < 3_600_000L -> "${dt / 60_000L} 分钟前"
        dt < 86_400_000L -> "${dt / 3_600_000L} 小时前"
        else -> java.text.SimpleDateFormat("MM-dd", java.util.Locale.CHINA).format(java.util.Date(at))
    }
}

private fun DrawScope.drawSocCard(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float, g: GlassParams?) {
    val b = f.box("card.soc")
    card(b, f.corner, skin, d, g)
    val titleBottom = cardHead(f, m, skin, d, "card.soc", "电量 SOC",
        t.voltV?.let { fmt1(it) + " V" } ?: "-- V")
    val u = frameU(f) * d
    val padX = cardPadX(f) * d
    val padY = cardPadY(f) * d
    inBox(b, d) {
        val left = b.x * d + padX
        val right = b.right * d - padX
        val tiny = f.sp("soc.tiny") * d
        val rowH = maxOf(textH(m, "剩余容量", tiny), textH(m, "-- Ah", tiny, FontWeight.SemiBold, tnum = true))

        // 底部「剩余容量 / -- Ah」一行：贴着下内边距、竖直居中，左右两端对齐同一条内边距线
        val remainCy = b.bottom * d - padY - rowH / 2f
        // 分段条在它上面
        val barH = (b.h * d * 0.055f).coerceIn(3f * d, 9f * d)
        val barY = remainCy - rowH / 2f - 6f * u - barH

        // 中间大数字：在「标题行下沿 → 分段条上沿」这块区域里**上下居中**（原来按 h*0.24 写死，偏上）
        val regTop = titleBottom + 4f * u
        val regH = (barY - 10f * u - regTop).coerceAtLeast(12f * d)
        // 蓝牙 BMS 没给 SOC 时用「小哈换电云端」的值兜底，但底部小字会写明来源（绝不冒充本地读数）
        val cloudOnly = t.soc == null && t.cloudSoc != null
        val shownSoc = t.soc ?: t.cloudSoc
        val numText = shownSoc?.toString() ?: "--"
        val hasSoc = shownSoc != null
        val innerW = (right - left).coerceAtLeast(10f * d)
        // 「76 %」当作一整组：水平居中在卡片内边距线之间、竖直居中在（标题下沿→分段条）区间里
        var bigSize = min(f.sp("soc.big") * d * 1.12f, regH * 0.92f).coerceAtLeast(14f * d)
        var bigH = textH(m, numText, bigSize, FontWeight.Bold, tnum = true)
        if (bigH > regH * 0.94f) { bigSize *= regH * 0.94f / bigH; bigH = textH(m, numText, bigSize, FontWeight.Bold, tnum = true) }
        var pctSp = min(tiny * 1.9f, bigSize * 0.44f)
        val gapPct = 4f * u
        var numW = textW(m, numText, bigSize, FontWeight.Bold, tnum = true)
        var pctW = textW(m, "%", pctSp, FontWeight.Medium)
        val needW = numW + gapPct + pctW
        if (needW > innerW) {
            val k = (innerW / needW).coerceIn(0.4f, 1f)
            bigSize *= k; pctSp *= k; bigH *= k
            numW = textW(m, numText, bigSize, FontWeight.Bold, tnum = true)
            pctW = textW(m, "%", pctSp, FontWeight.Medium)
        }
        val startX = b.cx * d - (numW + gapPct + pctW) / 2f
        val numY = regTop + (regH - bigH) / 2f
        label(
            m, numText, startX, numY, bigSize,
            if (hasSoc) skin.textMain else skin.textFaint,
            innerW, FontWeight.Bold, tnum = true
        )
        // 单位 % 与数字**底对齐**，整组因此仍是视觉居中
        val pctH = textH(m, "%", pctSp, FontWeight.Medium)
        label(m, "%", startX + numW + gapPct, numY + bigH - pctH, pctSp, skin.textCap,
            pctW + 1f, FontWeight.Medium)

        // 电量条：一整条（底槽 + 按比例填充），不再切成 10 段
        val lenW = right - left
        val radius = CornerRadius(barH / 2f, barH / 2f)
        drawRoundRect(
            color = skin.segEmpty,
            topLeft = Offset(left, barY), size = Size(lenW, barH), cornerRadius = radius
        )
        val pctFill = ((shownSoc ?: 0).coerceIn(0, 100)) / 100f
        val fillW = lenW * pctFill
        if (fillW > 0.5f) {
            // 填充宽度小于圆角直径时收窄圆角，避免小百分比画成一坨圆点
            val rr = min(barH / 2f, fillW / 2f)
            drawRoundRect(
                color = skin.accentGood.copy(alpha = 0.9f),
                topLeft = Offset(left, barY), size = Size(fillW, barH),
                cornerRadius = CornerRadius(rr, rr)
            )
        }
        // 左上小字：本地 BMS 有 SOC 就写「剩余容量」，靠云端兜底就写「小哈云端 · 时间」——来源必须看得见
        labelMid(
            m, if (cloudOnly) "小哈云端 · " + cloudAgeText(t.cloudAt) else "剩余容量",
            left, remainCy, tiny,
            if (cloudOnly) skin.textCap else skin.textCap,
            (right - left) * 0.5f
        )
        // 剩余容量：1.0 remainAh（额定容量 × SOC ÷ 100），没有额定容量就是 --（不拿标称值冒充）
        val remainTxt = t.remainAh?.let { String.format(java.util.Locale.US, "%.1f Ah", it) } ?: "-- Ah"
        labelMid(m, remainTxt, right, remainCy, tiny, skin.textDim, (right - left) * 0.45f,
            FontWeight.SemiBold, TextAlign.Right, tnum = true)
    }
}

private fun DrawScope.drawBattCard(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float, g: GlassParams?) {
    val b = f.box("card.batt")
    card(b, f.corner, skin, d, g)
    // 1.0 的 .ns-cells：只有标题，没有右上角备注
    val titleBottom = cardHead(f, m, skin, d, "card.batt", "单体电压")
    val u = frameU(f) * d
    val padX = cardPadX(f) * d
    val padY = cardPadY(f) * d
    val tiny = f.sp("soc.tiny") * d
    inBox(b, d) {
        val left = b.x * d + padX
        val right = b.right * d - padX
        val innerW = (right - left).coerceAtLeast(10f * d)
        val cw = innerW / 3f

        // 底栏三格（最高 / 最低 / 电池温度）：标签在上、值在下，**格内水平居中**
        // （原来按格左线摆，每格右侧留一大块空白，整排看着往左倒）
        val labSp = min(tiny * 1.02f, cw * 0.195f)  // 横屏右栏 cw 窄，"最高7号"能放下且不贴邻格
        var valSp = min(tiny * 1.95f, cw * 0.30f)
        // 标签带串号：14 根柱子高度差只有几 mV 时，「最高/最低」不知道是哪一串，加「第N串」才能直接定位
        // 用「7号」不用「第7串」：横屏右栏每格只有 cw≈100px，「最高 第14串」会顶满格宽、两格贴到一起
        val labels = arrayOf(
            if (t.cellMaxIndex > 0) "最高 ${t.cellMaxIndex}号" else "最高",
            if (t.cellMinIndex > 0) "最低 ${t.cellMinIndex}号" else "最低",
            "电池温度"
        )
        val values = arrayOf(
            t.cellMax?.let { fmt3(it) } ?: "--",
            t.cellMin?.let { fmt3(it) } ?: "--",
            t.bmsTemps.firstOrNull()?.let { "$it℃" } ?: "--℃"
        )
        val labH = textH(m, "电池温度", labSp)
        // 块高超过卡高四成时收值字号（矮卡/竖屏也不会把柱区吃光）
        val maxBlock = (b.h * d * 0.36f).coerceAtLeast(20f * d)
        var valH = textH(m, "4.102", valSp, FontWeight.SemiBold, tnum = true)
        val innerGap = 3f * u
        if (labH + innerGap + valH > maxBlock) {
            val k = ((maxBlock - labH - innerGap) / valH).coerceIn(0.55f, 1f)
            valSp *= k
            valH = textH(m, "4.102", valSp, FontWeight.SemiBold, tnum = true)
        }
        // 值再卡一道格宽（"--℃"、"4.102" 都不能溢出格）
        var vSp = valSp
        while (vSp > 9f * d && textW(m, "4.102", vSp, FontWeight.SemiBold, tnum = true) > cw * 0.88f) vSp *= 0.94f
        valSp = vSp
        val blockH = labH + innerGap + valH
        val blockBottom = b.bottom * d - padY
        val blockTop = blockBottom - blockH
        val labCy = blockTop + labH / 2f
        val valCy = blockTop + labH + innerGap + valH / 2f

        // 柱状区：标题下沿 → 三格上沿之间**垂直居中**，高度最多吃卡高一半
        // （原来柱高被卡在 0.34 卡高又贴底，顶上留一大片死白；完全撑满又会变成一排细针）
        val chartTop = titleBottom + 6f * u
        val chartBottom = blockTop - 8f * u
        val chartArea = (chartBottom - chartTop).coerceAtLeast(0f)
        val chartH = min(chartArea, b.h * d * 0.52f)
        val chartTop0 = chartTop + (chartArea - chartH) / 2f
        val chartBottom0 = chartTop0 + chartH

        if (t.cells.isEmpty()) {
            // 空态：在整块空白区（标题下沿 → 三格上沿）正中
            labelMid(
                m,
                if (t.cloudSoc != null) "小哈云端不提供单体 / 温度" else "未连接 BMS · 无单体数据",
                b.cx * d, (titleBottom + blockTop) / 2f, tiny,
                skin.textCap, innerW, FontWeight.Normal, TextAlign.Center)
        } else if (chartH >= 6f * d) {
            // 柱高刻度假 1.0 真源 cellScale/cellPct：以均值（10mV 取整）为中心 ±50mV 量程，映射 8%..100%。
            // 以前是 min→max 归一化：4mV 的压差被拉成 22%↔100% 的柱高差，看着像严重不均衡——太夸张了。
            val mn = t.cells.min()
            val mx = t.cells.max()
            val sc = com.yibiaotong.cluster.core.layout.DashMetrics.cellScale(t.cells)
            val slot = innerW / t.cells.size
            val barW = slot * 0.78f
            val corner = min(barW * 0.30f, 5f * d)
            val regH = (chartH - 2f * u).coerceAtLeast(1f * d)
            t.cells.forEachIndexed { i, v ->
                val ratio = if (sc != null) com.yibiaotong.cluster.core.layout.DashMetrics.cellPct(v, sc) else 0.08f
                val hgt = (regH * ratio).coerceAtLeast(1.5f * d)
                val x = left + i * slot + (slot - barW) / 2f
                // 三色 + 上浓下淡渐变，严格照 1.0 真源（车机仪表-九号版.html L396-398）：
                // `.mc` 普通 = 青(47,227,255,.9→.25)、`.mc.max` = lime 绿、`.mc.min` = 红。
                // alpha72 及之前最高格错用 skin.accent（橙）、且是纯色平涂，两处都跟 1.0 不一致。
                val c = when {
                    v >= mx - 1e-6 -> skin.accentGood
                    v <= mn + 1e-6 -> skin.accentBad
                    else -> skin.accentInfo
                }
                val top = chartBottom0 - hgt
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(c.copy(alpha = 0.9f), c.copy(alpha = 0.25f)),
                        startY = top, endY = chartBottom0
                    ),
                    topLeft = Offset(x, top),
                    size = Size(barW, hgt),
                    cornerRadius = CornerRadius(corner, corner)
                )
            }
        }

        // 三格：格内居中，格与格之间 1px 竖线（1.0 的 .cell-grid）
        for (i in 0 until 3) {
            val cx0 = left + cw * i + cw / 2f
            labelMid(m, labels[i], cx0, labCy, labSp, skin.textCap, cw * 0.94f,
                FontWeight.Normal, TextAlign.Center)
            labelMid(
                m, values[i], cx0, valCy, valSp,
                if (values[i].startsWith("--")) skin.textFaint else skin.textMain,
                cw * 0.94f, FontWeight.SemiBold, TextAlign.Center, tnum = true
            )
            if (i > 0) {
                val lx = left + cw * i
                drawLine(skin.hairSoft, Offset(lx, blockTop), Offset(lx, blockBottom), strokeWidth = 1f * d)
            }
        }
    }
}

private fun DrawScope.drawFuncRow(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float) {
    val b = f.box("func")
    val cw = b.w / 7f
    // 1.0 是 52px 方块；这里按区高收到 52 的比例，窄画布上也不会互相挤
    val side = min(cw * 0.90f, b.h) * d
    val corner = side * (12f / 52f)
    val lime = skin.accentGood
    val off = skin.funcOff
    val offTxt = skin.funcOffText
    val spName = min(f.sp("func") * d, side * 0.26f)
    // 图标尺寸 = 24/52 × 边长
    val ic = side * (24f / 52f)

    data class Cell(
        val name: String, val digit: String?, val kind: String, val active: Boolean
    )
    val cells = listOf(
        // 驻车/行驶：1.0 的 drive 格（状态字2 bit6 为 0 是驻车 P，为 1 是可行驶 D）。
        // 用户要求：挂 P 时这格写「驻车 / P」并高亮；**解除 P 后写「行驶档 / D」同样高亮**（绿色），
        // 让这一格始终表示「当前是驻车还是能走」，而不是撤掉高光看起来像「功能没开」。
        Cell(
            // 读不到状态位（null）时不许亮：那会把「不知道」画成「可行驶」
            when (t.parkOn) {
                true -> "驻车"
                false -> "行驶档"
                null -> "驻车"
            },
            when (t.parkOn) {
                true -> "P"
                false -> "D"
                null -> "--"
            },
            "gear",
            t.parkOn != null
        ),
        Cell("定速", null, "cruise", t.cruiseOn == true),
        Cell("刹车", null, "brake", t.brakeOn == true),
        // 陡坡 = 状态字1 bit14（1.0 parseCtrlBits 的 hdc）
        Cell("陡坡", null, "hdc", t.hdcOn == true),
        // 档位 = 状态字2 bit0-3，1~15 有效，0 视为未知显示 --
        Cell("档位", t.gearIndex?.toString() ?: "--", "gear", t.gearIndex != null),
        // 倒车 = 状态字1 bit5（1.0 的 rev）；之前错写成「档位==0」，把 N 档当成了倒车
        Cell("倒车", null, "rev", t.revOn == true),
        Cell("回收", null, "regen", t.ebsOn == true)
    )
    cells.forEachIndexed { i, c ->
        val cx = (b.x + cw * i + cw / 2f) * d
        val left = cx - side / 2f
        val top = b.y * d + (b.h * d - side) / 2f
        val col = if (c.active) lime else off

        // 底与描边永远是同一套（白 3.5% / 白 10%）：**亮的是图标和名字，不是框**
        drawRoundRect(
            skin.funcFill, Offset(left, top), Size(side, side), CornerRadius(corner, corner)
        )
        drawRoundRect(
            skin.funcStroke, Offset(left, top), Size(side, side), CornerRadius(corner, corner),
            style = Stroke(1f * d)
        )

        // 上半：图标（或大号档位字符）；下半：名字。七格共用同一个图标中心与名字基线
        val iconCy = top + side * 0.38f
        when (c.kind) {
            "gear" -> glyphCentered(m, c.digit ?: "--", cx, iconCy, side * 0.46f, col, FontWeight.ExtraBold)
            "cruise" -> {
                drawCircle(col, ic * 0.34f, Offset(cx, iconCy), style = Stroke(ic * 0.075f))
                drawLine(col, Offset(cx, iconCy), Offset(cx + ic * 0.20f, iconCy - ic * 0.17f), ic * 0.085f, StrokeCap.Round)
                drawCircle(col, ic * 0.055f, Offset(cx, iconCy))
                for (a in 0..3) {
                    val ang = Math.toRadians(90.0 * a)
                    val c0 = cos(ang).toFloat(); val s0 = sin(ang).toFloat()
                    drawLine(
                        col, Offset(cx + c0 * ic * 0.28f, iconCy + s0 * ic * 0.28f),
                        Offset(cx + c0 * ic * 0.36f, iconCy + s0 * ic * 0.36f), ic * 0.065f, StrokeCap.Round
                    )
                }
            }
            "brake" -> {
                drawCircle(col, ic * 0.34f, Offset(cx, iconCy), style = Stroke(ic * 0.08f))
                drawCircle(col, ic * 0.12f, Offset(cx, iconCy), style = Stroke(ic * 0.07f))
                drawCircle(col, ic * 0.045f, Offset(cx, iconCy - ic * 0.21f))
                drawCircle(col, ic * 0.045f, Offset(cx + ic * 0.18f, iconCy + ic * 0.10f))
                drawCircle(col, ic * 0.045f, Offset(cx - ic * 0.18f, iconCy + ic * 0.10f))
            }
            "hdc" -> {
                // 梯形车头 + 下行箭头
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(cx - ic * 0.36f, iconCy - ic * 0.10f)
                    lineTo(cx + ic * 0.03f, iconCy - ic * 0.10f)
                    lineTo(cx + ic * 0.32f, iconCy + ic * 0.22f)
                    lineTo(cx - ic * 0.36f, iconCy + ic * 0.22f)
                    close()
                }
                drawPath(path, col, style = Stroke(ic * 0.075f))
                drawLine(
                    col, Offset(cx + ic * 0.34f, iconCy - ic * 0.06f),
                    Offset(cx + ic * 0.34f, iconCy + ic * 0.22f), ic * 0.085f, StrokeCap.Round
                )
                drawLine(col, Offset(cx + ic * 0.24f, iconCy + ic * 0.12f), Offset(cx + ic * 0.34f, iconCy + ic * 0.22f), ic * 0.085f, StrokeCap.Round)
                drawLine(col, Offset(cx + ic * 0.44f, iconCy + ic * 0.12f), Offset(cx + ic * 0.34f, iconCy + ic * 0.22f), ic * 0.085f, StrokeCap.Round)
            }
            "rev" -> {
                glyphCentered(m, "R", cx - ic * 0.10f, iconCy, ic * 0.78f, col, FontWeight.ExtraBold)
                drawLine(col, Offset(cx + ic * 0.38f, iconCy - ic * 0.18f), Offset(cx + ic * 0.38f, iconCy + ic * 0.20f), ic * 0.075f, StrokeCap.Round)
            }
            "regen" -> {
                // 顺时针开口圆 + 箭头 + 中间的闪电
                drawArc(
                    col, startAngle = -80f, sweepAngle = -250f, useCenter = false,
                    topLeft = Offset(cx - ic * 0.34f, iconCy - ic * 0.34f),
                    size = Size(ic * 0.68f, ic * 0.68f),
                    style = Stroke(ic * 0.085f, cap = StrokeCap.Round)
                )
                val tri = androidx.compose.ui.graphics.Path().apply {
                    moveTo(cx + ic * 0.30f, iconCy - ic * 0.40f)
                    lineTo(cx + ic * 0.44f, iconCy - ic * 0.30f)
                    lineTo(cx + ic * 0.26f, iconCy - ic * 0.24f)
                    close()
                }
                drawPath(tri, col)
            }
        }
        // 名字：七格同一条基线（top + 81% 边长），不会因为上面是图标还是数字而上下跳
        baselineText(
            m, c.name, cx, top + side * 0.81f, spName,
            if (c.active) skin.funcOnText else offTxt, side * 1.10f, FontWeight.SemiBold
        )
    }
}

/**
 * footer 三段（1.0 的 .hero-foot + .hf-row/.hf-sub）：
 * 「转速 1234 RPM」「能耗 12.3 Wh/km」「折算 45 km/h」，
 * 标签 11.5 #A3B3BF、值 15 粗 #F2F8FA、单位 12 #A3B3BF，三段左/中/右对齐到功能格两端。
 */
private fun DrawScope.drawFooter(f: DashFrame, t: Telemetry, m: TextMeasurer, skin: ClusterSkin, d: Float) {
    val b = f.box("foot")
    val spLab = f.sp("foot.lab") * d
    val spVal = f.sp("foot.val") * d
    val lab = skin.footLabel
    val valC = skin.footValue
    val dimC = skin.footDim
    // 能耗：1.0 的 whkmNote —— 长线累计 Wh/km（2~200 才算数），没有就 --
    val wh = t.energyWhPerKm?.takeIf { it > 2f && it < 200f }
    val whText = wh?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "--"
    // 折算：1.0 的 rpmKmh —— 控制器转速 × 当前周长（带符号，倒转给负值；-0.05 以内归 0.0）
    val hs = t.hallKmhSigned
    val hsText = when {
        hs == null -> "--"
        kotlin.math.abs(hs) < 0.05f -> "0.0"
        else -> String.format(java.util.Locale.US, "%.1f", hs)
    }
    val seg = listOf(
        listOf(
            Run("转速", spLab, lab),
            Run(t.rpm?.toString() ?: "--", spVal, if (t.rpm == null) dimC else valC, FontWeight.Bold),
            Run("RPM", spLab, lab)
        ),
        listOf(
            Run("能耗", spLab, lab),
            Run(whText, spVal, if (wh == null) dimC else valC, FontWeight.Bold),
            Run("Wh/km", spLab, lab)
        ),
        listOf(
            Run("折算", spLab, lab),
            Run(hsText, spVal, if (hs == null) dimC else valC, FontWeight.Bold),
            Run("km/h", spLab, lab)
        )
    )
    val cw = b.w / 3f
    inBox(b, d, 1f) {
        seg.forEachIndexed { i, list ->
            val align = when (i) { 0 -> TextAlign.Left; 2 -> TextAlign.Right; else -> TextAlign.Center }
            val ax = when (i) { 0 -> b.x * d; 2 -> b.right * d; else -> (b.x + cw * i + cw / 2f) * d }
            runs(m, list, ax, b.cy * d - spVal * 0.62f, 5f * d, cw * d * 0.94f, align)
        }
    }
}

// ------------------------------------------------------------------ 数字格式

private fun fmt1(v: Float) = String.format(java.util.Locale.US, "%.1f", v)
private fun fmt1(v: Double) = String.format(java.util.Locale.US, "%.1f", v)
private fun fmt3(v: Double) = String.format(java.util.Locale.US, "%.3f", v)
private fun formatW(v: Double) = String.format(java.util.Locale.US, "%.0f", v)
