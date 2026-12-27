package com.yibiaotong.cluster.ui

import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 实时天气特效（照 1.0 真源 `车机仪表-九号版.html` 10694~11519 行「实时天气特效（v7.0-x）」整套搬过来）。
 *
 * 数据只来自 [com.yibiaotong.cluster.data.Telemetry.weatherCode]（Open-Meteo 的 WMO 天气码）：
 * 没定位 / 没数据 / 码不在表里 → 一格不画，绝不编造天气。
 *
 * 两层（顺序与 1.0 的 z-index 一致）：
 *  - 后层 `#wxBack`（z=2）：天光压暗 / 太阳光晕 / 云层 / 雾带 / 雾凇冰晶 / 冻雨冷色底 —— 压在背景图上、玻璃卡下面；
 *  - 前层 `#wxFront`（z=9）：雨丝 / 雪花 / 雪粒 / 冰雹 / 闪电 —— 压在界面之上，像隔着雨水看屏；
 *    雷暴再叠 `#wxFlash` 全屏闪白。
 *
 * 坐标一律按 dp（= 1.0 的 CSS px）算，画的时候乘 density——跟 1.0 在浏览器里的观感同比例。
 * 贴图（太阳 / 云 / 雪花 / 冰雹 / 云内闪）用 android.graphics 预先烘成 Bitmap，每帧只 drawImage，
 * 不每帧建渐变（1.0 也是这么省的）。
 */
internal class WeatherFxState {

    /** 开关（设置里的「天气特效」独立开关）+ 当前天气码，由 UI 每次重组时喂进来 */
    private var enabled = true
    private var code: Int? = null

    /**
     * 一天里的时段（清晨 / 白天 / 黄昏 / 夜间）与「日出→日落」进度（0..1，夜间为 -1）。
     * 由 UI 按「手机时钟 + Open-Meteo 给的当日日出日落」算好喂进 [sync]。
     * 目的：修掉「22:50 晴夜里还在右上角画太阳」——夜里晴天改成月亮 + 星星，太阳位置也随钟点走。
     */
    private var phase = DayPhase.DAY
    private var sunT = 0.5f

    private var mode = "none"
    private var lv = 0
    private var needBuild = false

    /** 亮底反色态：雨丝/雪花/雪粒/冰雹这些白色系粒子在白底上看不见，统一转深灰 */
    private var lightBg = false
    private var lightFilter: androidx.compose.ui.graphics.ColorFilter? = null

    fun setLightBackground(v: Boolean) {
        if (lightBg == v) return
        lightBg = v
        lightFilter = if (v) androidx.compose.ui.graphics.ColorFilter.tint(
            androidx.compose.ui.graphics.Color(0xFF2B3A45),
            androidx.compose.ui.graphics.BlendMode.SrcIn
        ) else null
    }

    /** 画布尺寸（dp） */
    private var w = 0f
    private var h = 0f

    /** 累计动画时间（秒）与上一帧时钟（ms） */
    private var t = 0f
    private var lastClock = -1L

    /** 粒子 */
    private class Drop(val tier: Int, var x: Float, var y: Float, val l: Float, val v: Float, val w: Float, val a: Float)
    private class Flake(val tier: Int, var x: Float, var y: Float, val r: Float, val a: Float, val v: Float, var ph: Float, val sw: Float)
    private class Grain(var x: Float, var y: Float, val r: Float, val v: Float, val a: Float)
    private class Stone(var x: Float, var y: Float, val r: Float, val v: Float, val a: Float)
    private class Sparkle(var x: Float, var y: Float, val r: Float, var ph: Float, val v: Float, val sw: Float)
    private class Mote(val x: Float, var y: Float, val r: Float, var ph: Float, val v: Float, val sw: Float)
    /**
     * 一颗星。真实夜空的特点：绝大多数是极暗的细点、只有少数亮星、每颗亮暗和闪烁节奏都不一样。
     * baseA = 这颗星的基础亮度，warm = 色温（冷白 / 淡暖白），两者都随机分配，避免整片星星像一个模子刻的。
     */
    private class Star(
        var x: Float, var y: Float, var r: Float, var ph: Float, var tw: Float,
        var baseA: Float, var warm: Boolean,
        var vx: Float, var vy: Float, var life: Float, var maxLife: Float
    )
    /** 夜里的薄云带：横跨大半个屏、压得很扁、alpha 极低，缓慢横移 */
    private class NightCloud(
        var x: Float, val y: Float, val w: Float, val h: Float,
        val v: Float, val a: Float, val ph: Float
    )
    /** 一朵云：x/y 是左上角（dp），s 缩放，v 漂移速度（dp/s），a 浓度上限，vi 贴图变体（0..2） */
    private class Cloud(var x: Float, val y: Float, val s: Float, val v: Float, val a: Float, val vi: Int)
    private class FogBand(val y: Float, val h: Float, val v: Float, val a: Float, var ph: Float, val drift: Float)

    private val drops = ArrayList<Drop>()
    private val flakes = ArrayList<Flake>()
    private val grains = ArrayList<Grain>()
    private val stones = ArrayList<Stone>()
    private val sparkles = ArrayList<Sparkle>()
    private val motes = ArrayList<Mote>()
    private val stars = ArrayList<Star>()
    private val clouds = ArrayList<Cloud>()
    private val cloudsFar = ArrayList<Cloud>()
    private val fog = ArrayList<FogBand>()
    private val nightClouds = ArrayList<NightCloud>()

    /** 闪电折线（dp 坐标）、落雷时刻、闪光强度 */
    private var bolt: FloatArray? = null
    private var boltAt = -99f
    private var nextBolt = 0f
    private var flash = 0f
    private var cloudFlash = 0f
    private var flash2At = -1f
    private var flash3At = -1f
    private var gustPh = 0f

    /** 贴图缓存 */
    private var sunSp: ImageBitmap? = null
    private var moonSp: ImageBitmap? = null
    private var starCoolSp: ImageBitmap? = null
    private var starWarmSp: ImageBitmap? = null
    /** 云朵贴图：白 / 铅灰 两种色调各 3 个形状变体（免得满屏都是同一朵） */
    private var cloudWhite: Array<ImageBitmap?> = arrayOfNulls(3)
    private var cloudGray: Array<ImageBitmap?> = arrayOfNulls(3)
    /** 本次 build 的云是铅灰（阴天/雨/雪）还是白云（晴/少云） */
    private var cloudIsGray = false
    private var flakeSp: Array<ImageBitmap?> = arrayOfNulls(4)
    private var grainSp: ImageBitmap? = null
    private var hailSp: ImageBitmap? = null
    private var cflashSp: ImageBitmap? = null

    val active: Boolean get() = mode != "none"

    /** 把开关、天气码与时段喂进来；模式/等级/时段变了才重建粒子 */
    fun sync(enabled: Boolean, code: Int?, ph: DayPhase = DayPhase.DAY, st: Float = 0.5f) {
        sunT = st
        val phaseChanged = ph != phase
        if (this.enabled == enabled && this.code == code && !needBuild && lastSynced && !phaseChanged) return
        this.enabled = enabled
        this.code = code
        lastSynced = true
        phase = ph
        val fx = if (enabled) wxModeOf(code) else null
        val nm = fx?.m ?: "none"
        val nl = fx?.lv ?: 0
        if (nm != mode || nl != lv || phaseChanged) {
            mode = nm
            lv = nl
            resetTransient()
            needBuild = true
        }
    }
    private var lastSynced = false

    private fun resetTransient() {
        drops.clear(); flakes.clear(); grains.clear(); stones.clear(); sparkles.clear()
        motes.clear(); stars.clear(); clouds.clear(); cloudsFar.clear(); fog.clear(); nightClouds.clear()
        bolt = null; boltAt = -99f; flash = 0f; cloudFlash = 0f
        flash2At = -1f; flash3At = -1f
    }

    /** 每帧开头调：按真实时钟推进 dt（最多 0.05s，同 1.0），推进累计时间与闪光衰减 */
    fun tick(clockMs: Long) {
        if (clockMs == lastClock) return
        val raw = if (lastClock < 0) 33L else (clockMs - lastClock).coerceIn(0L, 200L)
        lastClock = clockMs
        val dt = min(0.05f, raw / 1000f)
        t += dt
        if (cloudFlash > 0f) cloudFlash = max(0f, cloudFlash - dt * 2.2f)
        if (flash2At > 0f && t >= flash2At) {
            flash = max(flash, 0.7f); cloudFlash = max(cloudFlash, 0.8f); flash2At = -1f
        }
        if (flash3At > 0f && t >= flash3At) {
            flash = max(flash, 0.42f); flash3At = -1f
        }
    }

    /** 画布尺寸变了（竖横切换 / 分屏）：重建粒子 */
    fun ensureSize(wDp: Float, hDp: Float) {
        if (wDp <= 0f || hDp <= 0f) return
        if (abs(wDp - w) < 0.5f && abs(hDp - h) < 0.5f) return
        w = wDp; h = hDp
        if (mode != "none") { resetTransient(); needBuild = true }
    }

    private fun rnd(a: Float, b: Float): Float = a + RND.nextFloat() * (b - a)

    private fun build() {
        needBuild = false
        val W = w; val H = h; val m = mode
        drops.clear(); flakes.clear(); grains.clear(); stones.clear(); sparkles.clear()
        motes.clear(); clouds.clear(); cloudsFar.clear(); fog.clear(); nightClouds.clear()
        bolt = null; flash = 0f; cloudFlash = 0f; gustPh = rnd(0f, 6.28f)
        flash2At = -1f; flash3At = -1f

        // ---- 雨：远/中/近三层景深 ----
        if (m in RAINY) {
            val base = R_COUNT[m] ?: intArrayOf(110, 175, 250)
            val total = base[(lv - 1).coerceIn(0, 2)]
            val drizzle = m == "drizzle"
            // 每层: k, w[min,max], a[min,max], v, l[min,max]
            val tiers: Array<FloatArray> = if (drizzle) arrayOf(
                floatArrayOf(.46f, .35f, .6f, .05f, .10f, .70f, .6f, .95f),
                floatArrayOf(.38f, .5f, .85f, .07f, .15f, 1.00f, .8f, 1.1f),
                floatArrayOf(.16f, .9f, 1.5f, .10f, .19f, 1.22f, 1.0f, 1.3f)
            ) else arrayOf(
                floatArrayOf(.44f, .35f, .75f, .045f, .09f, .60f, .5f, .8f),
                floatArrayOf(.40f, .7f, 1.6f, .09f, .22f, 1.00f, .95f, 1.1f),
                floatArrayOf(.16f, 1.7f, 3.2f, .16f, .30f, 1.32f, 1.2f, 1.55f)
            )
            tiers.forEachIndexed { ti, tf ->
                val n = max(1, (total * tf[0]).roundToInt())
                for (i in 0 until n) {
                    drops.add(
                        Drop(
                            tier = ti,
                            x = rnd(-W * .25f, W * 1.15f),
                            y = rnd(-H, H),
                            l = (if (drizzle) rnd(5f, 10f) else rnd(9f, 20f) + (if (lv == 3) 7f else 0f)) * rnd(tf[6], tf[7]),
                            v = (if (drizzle) rnd(360f, 560f) else rnd(620f, 980f) * (.75f + lv * .16f)) * tf[5],
                            w = rnd(tf[1], tf[2]),
                            a = rnd(tf[3], tf[4])
                        )
                    )
                }
            }
            if (m == "storm" || m == "hail") nextBolt = t + rnd(1.2f, 4.0f)
        }

        // ---- 雪 / 雨夹雪：三层 ----
        if (m in SNOWY || m == "sleet") {
            val total = if (m == "sleet") 62 else if (lv == 3) 190 else 115
            val tiers = arrayOf(
                floatArrayOf(.42f, .9f, 1.6f, .42f, .62f, 10f, 22f),
                floatArrayOf(.42f, 1.6f, 2.8f, .72f, 1.00f, 16f, 32f),
                floatArrayOf(.16f, 3.0f, 5.2f, .90f, 1.28f, 22f, 46f)
            )
            tiers.forEachIndexed { ti, tf ->
                val n = max(1, (total * tf[0]).roundToInt())
                for (i in 0 until n) {
                    flakes.add(
                        Flake(
                            tier = ti, x = rnd(0f, W), y = rnd(-H, H),
                            r = rnd(tf[1], tf[2]), a = tf[3], v = rnd(26f, 70f) * tf[4],
                            ph = rnd(0f, 6.28f), sw = rnd(tf[5], tf[6])
                        )
                    )
                }
            }
        }
        if (m == "grains") {
            for (i in 0 until 150) grains.add(Grain(rnd(0f, W), rnd(-H, H), rnd(.8f, 1.8f), rnd(260f, 420f), rnd(.35f, .8f)))
        }
        if (m == "hail") {
            val n = if (lv == 3) 90 else 55
            for (i in 0 until n) stones.add(Stone(rnd(-W * .1f, W * 1.1f), rnd(-H, H), rnd(1.6f, 3.4f), rnd(900f, 1350f), rnd(.55f, .95f)))
        }
        if (m == "rime") {
            for (i in 0 until 70) sparkles.add(Sparkle(rnd(0f, W), rnd(0f, H), rnd(.7f, 2.0f), rnd(0f, 6.28f), rnd(-10f, 10f), rnd(6f, 22f)))
        }
        // ---- 晴天：白天画浮尘/光斑，夜里换星星（不再画太阳）；多云夜（云稀）也给一层星星 ----
        if (m == "sun" && phase != DayPhase.NIGHT) {
            val n = if (lv == 3) 30 else 18
            for (i in 0 until n) motes.add(Mote(rnd(0f, W), rnd(0f, H), rnd(.6f, 2.0f), rnd(0f, 6.28f), rnd(-8f, 8f), rnd(6f, 20f)))
        }
        if (phase == DayPhase.NIGHT && (m == "sun" || (m == "cloud" && lv <= 2))) {
            // 用户要求「不用那么多星星」：自这张参考图起只放稀疏的十几颗，靠大小和亮度分出层次
            val n = when {
                m == "sun" && lv >= 3 -> 18
                m == "sun" -> 12
                else -> 8
            }
            buildStars(n, W, H)
            // 晴夜也要有云在飘（参考图里云是穿过星空的薄纱）：横跨大半屏、压很扁、alpha 极低
            val nc = if (lv >= 3) 3 else 2
            for (i in 0 until nc) {
                nightClouds.add(
                    NightCloud(
                        x = rnd(-W * .4f, W * 1.2f), y = rnd(H * .04f, H * .40f),
                        w = rnd(W * 1.30f, W * 2.40f), h = rnd(W * .16f, W * .30f),
                        v = rnd(1.2f, 3.4f), a = rnd(.05f, .10f), ph = rnd(0f, 6.28f)
                    )
                )
            }
        }
        // ---- 云：alpha62 配方（1.0 真源 drawClouds / cloudSprite 原样）——只有 CLOUDY 这十种天气才画 ----
        cloudIsGray = m in GRAYCLOUD
        if (m in CLOUDY) {
            val n = if (lv >= 3) 8 else if (lv == 2) 6 else 5
            for (i in 0 until n) {
                clouds.add(
                    Cloud(
                        x = rnd(-W * .5f, W * 1.4f), y = rnd(-H * .22f, H * .52f), s = rnd(1.0f, 2.3f),
                        v = rnd(5f, 15f) * (if (lv >= 3) .7f else 1f),
                        a = if (cloudIsGray) rnd(.14f, .30f) else if (lv >= 3) rnd(.10f, .20f) else rnd(.06f, .14f),
                        vi = RND.nextInt(3)
                    )
                )
            }
            val nf = if (lv >= 3) 5 else 4
            for (i in 0 until nf) {
                cloudsFar.add(
                    Cloud(
                        x = rnd(-W * .6f, W * 1.4f), y = rnd(-H * .30f, H * .30f), s = rnd(1.8f, 3.4f),
                        v = rnd(2f, 6f),
                        a = if (cloudIsGray) rnd(.10f, .20f) else rnd(.05f, .11f),
                        vi = RND.nextInt(3)
                    )
                )
            }
        }
        if (m == "fog" || m == "rime") {
            for (i in 0 until 8) fog.add(FogBand(rnd(H * .08f, H * .99f), rnd(H * .055f, H * .15f), rnd(3f, 13f), rnd(.10f, .19f), rnd(0f, 6.28f), rnd(.5f, 1.6f)))
        }
    }

    /**
     * 造一片「像真的」的星空（主人给的天气 App 参考图）：
     *  - 数量极少（晴夜 18 / 多云 12 / 云厚 8）；
     *  - 尺寸亮度分三档：6 成小星、3 成中星、1 成大亮星，四芒在大亮星上最明显；
     *  - 色温两档：冷白（214,228,255）为主，约两成偏淡暖白（255,246,226）；
     *  - 每颗星有自己的闪烁节奏 + 漂移速度 + 寿命：闪几下、慢慢挪一段，淡出后在别处重新出现。
     */
    private fun buildStars(n: Int, W: Float, H: Float) {
        // 分层采样而不是纯拒绝采样：少星时纯随机会留下大片空洞，
        // 按序号把纵向分成 n 段、段内再抖一下，并用 pow 让天空深处（上部）更密、贴地更稀。
        for (p in 0 until n) {
            val u = (p + RND.nextFloat()) / n
            val y = H * .94f * Math.pow(u.toDouble(), 1.55).toFloat()
            val st = Star(rnd(0f, W), y, 1f, 0f, .5f, .5f, false, 0f, 0f, rnd(0f, 8f), 12f)
            reseedStar(st, W, H, rnd(.008f * W, .992f * W), y)
            stars.add(st)
        }
    }

    /** 给一颗星重新分配「身份」：大小 / 亮度 / 色温 / 闪烁 / 漂移 / 寿命。x0/y0 给了就落在那里。 */
    private fun reseedStar(s: Star, W: Float, H: Float, x0: Float? = null, y0: Float? = null) {
        s.x = x0 ?: rnd(.004f * W, .996f * W)
        s.y = y0 ?: (H * .94f * Math.pow(RND.nextDouble(), 1.55).toFloat())
        val pick = RND.nextFloat()
        if (pick < .60f) {                       // 小星：多、暗、闪得细碎
            s.r = rnd(.95f, 1.45f); s.baseA = rnd(.42f, .66f); s.tw = rnd(1.10f, 1.90f)
        } else if (pick < .90f) {                // 中星
            s.r = rnd(1.45f, 2.25f); s.baseA = rnd(.62f, .82f); s.tw = rnd(.75f, 1.30f)
        } else {                                 // 大亮星：四芒最明显，闪得慢而稳
            s.r = rnd(2.25f, 3.30f); s.baseA = rnd(.80f, 1.00f); s.tw = rnd(.45f, .85f)
        }
        s.warm = RND.nextFloat() < .22f
        s.ph = rnd(0f, 6.28f)
        // 漂移：以缓慢横移为主 + 极轻上飘；十来秒走十几到几十 dp，然后淡出（用户要求「移动一定距离后消失」）
        val dir = if (RND.nextBoolean()) 1f else -1f
        s.vx = dir * rnd(.8f, 3.0f)
        s.vy = rnd(-1.1f, .20f)
        s.maxLife = rnd(10f, 24f)
        // 首次生成时把寿命摊开（否则 18 颗会同时出生、几秒后又同时消失）；重生时从 0 开始淡入
        s.life = if (x0 != null) rnd(0f, s.maxLife * .80f) else 0f
    }

    // ------------------------------------------------------------------ 贴图

    private fun sunSprite(): ImageBitmap = sunSp ?: makeSunSprite().also { sunSp = it }
    private fun moonSprite(): ImageBitmap = moonSp ?: makeMoonSprite().also { moonSp = it }
    private fun starSprite(warm: Boolean): ImageBitmap =
        if (warm) starWarmSp ?: makeStarSprite(true).also { starWarmSp = it }
        else starCoolSp ?: makeStarSprite(false).also { starCoolSp = it }
    private fun cloudSprite(gray: Boolean, variant: Int = 0): ImageBitmap {
        val arr = if (gray) cloudGray else cloudWhite
        val i = ((variant % arr.size) + arr.size) % arr.size
        return arr[i] ?: makeCloudSprite(gray, i).also { arr[i] = it }
    }

    private fun flakeSprite(tier: Int): ImageBitmap =
        flakeSp[tier] ?: makeFlakeSprite(tier).also { flakeSp[tier] = it }
    private fun grainSprite(): ImageBitmap = grainSp ?: makeGrainSprite().also { grainSp = it }
    private fun hailSprite(): ImageBitmap = hailSp ?: makeHailSprite().also { hailSp = it }
    private fun cflashSprite(): ImageBitmap = cflashSp ?: makeCloudFlashSprite().also { cflashSp = it }

    // ------------------------------------------------------------------ 画：后层

    private fun DrawScope.back(d: Float) {
        val W = w; val H = h; val m = mode
        // 3D 体积云的受光方向跟着太阳 / 月亮走：默认就是下面太阳、月亮用的那个发散点
        val dark = DARKEN[m] ?: 0f
        // 亮底（日间主题）整屏压暗一律不画：那张深色渐变铺在白底上就是整屏发灰发脏（主人 2026-12-24 明确要求
        // 「日间模式下不要压暗」，天气改由云、雾带、雨丝、雪粒、雷闪这些元素本身表现）。
        if (dark > 0f && !lightBg) {
            val dd = if (m == "cloud") (if (lv == 3) .26f else .12f) else dark
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color(3, 6, 11).copy(alpha = (dd * 1.15f).coerceAtMost(1f)),
                    .55f to Color(3, 6, 11).copy(alpha = dd),
                    1f to Color(3, 6, 11).copy(alpha = dd * .8f),
                    startY = 0f, endY = H * d
                ),
                topLeft = Offset.Zero, size = Size(W * d, H * d)
            )
        }
        if (m == "sun") {
            if (phase == DayPhase.NIGHT) {
                // 夜里晴天：不再画太阳，改画月亮 + 星星 + 冷色天光
                drawNightSky(d, starsOn = true, moonAlpha = if (lv >= 3) 1f else .86f)
            } else {
                // 太阳位置跟着「日出 → 日落」的进度走：u=0 清晨低角靠左，u=0.5 正午最高，u=1 黄昏低角靠右。
                // （原来固定在右上角 .97W/.085H，昼夜晨昏一个样。）
                val u = sunT.coerceIn(0f, 1f)
                val elev = kotlin.math.sin(u * Math.PI).toFloat().coerceIn(0f, 1f)   // 0 地平线 .. 1 天顶
                // 太阳和月亮共用同一个「发散点」（主人实拍红圈标出的位置：横屏 .735W/.165H，竖屏 .80W/.19H）。
                // 不再横跨整屏走大弧，只在这个点附近做小幅起落，光晕 / 天光都从这里向外发。
                val portraitS = H > W * 1.3f
                val ax = if (portraitS) .78f else .71f
                val ay = if (portraitS) .19f else .165f
                val cx = W * (ax + (u - .5f) * (if (portraitS) .105f else .085f))
                val cy = H * (ay + .030f - .046f * elev)
                val rr = min(W, H) * (0.20f + 0.07f * elev)
                val pulse = 1f + sin(t * .55f) * .022f
                val br = 1f + sin(t * .31f + 1.2f) * .05f
                val D = rr * 5.4f * pulse
                drawImage(
                    image = sunSprite(),
                    srcOffset = IntOffset.Zero, srcSize = IntSize(sunSprite().width, sunSprite().height),
                    dstOffset = IntOffset(((cx - D / 2f) * d).roundToInt(), ((cy - D / 2f) * d).roundToInt()),
                    dstSize = IntSize((D * d).roundToInt(), (D * d).roundToInt()),
                    alpha = ((.92f - .30f * (1f - elev)) * br).coerceIn(0f, 1f),
                    blendMode = BlendMode.Plus
                )
                // 天光颜色也随高度变：正午浅金白 → 低角暖橙（清晨偏粉、黄昏偏橙红）
                val lowCol = when (phase) {
                    DayPhase.DAWN -> Color(255, 178, 158)
                    DayPhase.DUSK -> Color(255, 138, 82)
                    else -> Color(255, 160, 96)
                }
                val k = (1f - elev).coerceIn(0f, 1f)
                val cTop = lerpRgb(Color(255, 228, 176), lowCol, k)
                val cMid = lerpRgb(Color(255, 208, 142), lowCol, k)
                // 天光 wash：以太阳（发散点）为中心向外做径向扩散，越远越淡
                drawRect(
                    brush = Brush.radialGradient(
                        .0f to cTop.copy(alpha = .155f + .05f * k),
                        .30f to cMid.copy(alpha = .062f + .02f * k),
                        .66f to cMid.copy(alpha = .022f + .01f * k),
                        1f to cMid.copy(alpha = 0f),
                        center = Offset(cx * d, cy * d),
                        radius = (kotlin.math.max(W, H) * 1.02f) * d
                    ),
                    topLeft = Offset.Zero, size = Size(W * d, H * d),
                    blendMode = BlendMode.Plus
                )
                // 顶部天光带
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to cTop.copy(alpha = .115f + .04f * k),
                        .30f to cMid.copy(alpha = .046f + .015f * k),
                        1f to cMid.copy(alpha = 0f),
                        startY = 0f, endY = H * .40f * d
                    ),
                    topLeft = Offset.Zero, size = Size(W * d, H * .40f * d),
                    blendMode = BlendMode.Plus
                )
                // 空气里的浮尘
                val c = Color(255, 246, 220).copy(alpha = .26f)
                for (o in motes) {
                    o.ph += 0.9f * dtLast
                    o.y += o.v * dtLast
                    if (o.y < -6f) o.y = H + 6f
                    if (o.y > H + 6f) o.y = -6f
                    val x = o.x + sin(o.ph) * o.sw
                    val r2 = o.r * (.8f + .5f * abs(sin(o.ph * 1.7f)))
                    drawCircle(color = c, radius = r2 * d, center = Offset(x * d, o.y * d))
                }
            }
        }
        // 其它天气：夜里压一层冷色（天黑得沉下去）；清晨 / 黄昏给地平线一抹暖色（时间感）
        if (m != "sun") {
            if (phase == DayPhase.NIGHT) {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(10, 18, 42).copy(alpha = .34f),
                        .55f to Color(8, 14, 30).copy(alpha = .22f),
                        1f to Color(6, 10, 22).copy(alpha = .14f),
                        startY = 0f, endY = H * d
                    ),
                    topLeft = Offset.Zero, size = Size(W * d, H * d)
                )
            } else if (phase == DayPhase.DAWN || phase == DayPhase.DUSK) {
                val warm = if (phase == DayPhase.DAWN) Color(255, 196, 170) else Color(255, 150, 96)
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to warm.copy(alpha = .10f), .40f to warm.copy(alpha = .03f),
                        1f to warm.copy(alpha = 0f), startY = 0f, endY = H * .50f * d
                    ),
                    topLeft = Offset.Zero, size = Size(W * d, H * .50f * d)
                )
            }
        }
        // 多云夜（code 2，lvl <= 2）：云后面透出淡淡的月亮和几颗星
        if (m == "cloud" && phase == DayPhase.NIGHT && lv <= 2) {
            drawNightSky(d, starsOn = true, moonAlpha = .55f)
        }
        if (clouds.isNotEmpty() || cloudsFar.isNotEmpty()) drawClouds(d)
        if (m == "fog" || m == "rime") {
            // 雾带基色：暗底用近白（像真的水汽），亮底换灰蓝（近白在白底上等于没画），亮底透明度也压低，不压暗
            val fogBase = if (lightBg) Color(61, 74, 87) else Color(206, 222, 236)
            val fogTopA = if (lightBg) .10f else .16f
            val fogBandMax = if (lightBg) .15f else .34f
            // 顶部雾带渐变
            drawRect(
                brush = Brush.verticalGradient(
                    0f to fogBase.copy(alpha = fogTopA),
                    1f to fogBase.copy(alpha = 0f),
                    startY = 0f, endY = H * .42f * d
                ),
                topLeft = Offset.Zero, size = Size(W * d, H * .42f * d)
            )
            for (f in fog) {
                f.ph += dtLast * .5f * f.drift
                val off = sin(f.ph) * W * .05f
                val fh = f.h
                val faAdj = min(fogBandMax, f.a * (if (lightBg) .8f else 1f))
                val brush = Brush.verticalGradient(
                    0f to fogBase.copy(alpha = 0f),
                    .5f to fogBase.copy(alpha = faAdj),
                    1f to fogBase.copy(alpha = 0f),
                    startY = (f.y - fh / 2f) * d, endY = (f.y + fh / 2f) * d
                )
                drawRect(brush = brush, topLeft = Offset(off * d, (f.y - fh / 2f) * d), size = Size(W * d, fh * d))
                drawRect(brush = brush, topLeft = Offset((off - W) * d, (f.y - fh / 2f) * d), size = Size(W * d, fh * d))
            }
        }
        if (m == "rime") {
            val c = if (lightBg) Color(58, 78, 96).copy(alpha = .42f) else Color(226, 244, 255).copy(alpha = .50f)
            for (sp in sparkles) {
                sp.ph += dtLast * 1.4f; sp.y += sp.v * dtLast
                if (sp.y < -6f) sp.y = H + 6f
                if (sp.y > H + 6f) sp.y = -6f
                val x = sp.x + sin(sp.ph) * sp.sw
                val r3 = sp.r * (.6f + .8f * abs(sin(sp.ph)))
                drawCircle(color = c, radius = r3 * d, center = Offset(x * d, sp.y * d))
            }
        }
        if (m == "freezrain") {
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color(150, 205, 255).copy(alpha = 0f),
                    1f to Color(150, 205, 255).copy(alpha = .16f),
                    startY = H * .35f * d, endY = H * d
                ),
                topLeft = Offset(0f, H * .35f * d), size = Size(W * d, H * .65f * d)
            )
        }
    }

    /** 夜空：冷色天光 + 月亮（右上）+ 星星闪烁。夜里晴天 / 多云夜都走这儿，不再有太阳 */
    private fun DrawScope.drawNightSky(d: Float, starsOn: Boolean, moonAlpha: Float) {
        val W = w; val H = h
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color(38, 66, 128).copy(alpha = .20f),
                .55f to Color(20, 36, 74).copy(alpha = .07f),
                1f to Color(10, 16, 34).copy(alpha = .0f),
                startY = 0f, endY = H * d
            ),
            topLeft = Offset.Zero, size = Size(W * d, H * d),
            blendMode = BlendMode.Plus
        )
        // 星星（在月亮后面）：带柔光的贴图，而不是纯白实心圆点
        if (starsOn) {
            for (s in stars) {
                s.life += dtLast
                s.x += s.vx * dtLast
                s.y += s.vy * dtLast
                // 到寿或漂出画面：在别处重新点亮一颗（用户要求「移动一定距离后消失」）
                if (s.life >= s.maxLife || s.x < -W * .02f || s.x > W * 1.02f || s.y < -H * .04f) {
                    reseedStar(s, W, H)
                }
                s.ph += dtLast * s.tw
                // 0..1 的平滑明暗；用 (.5+.5*sin) 而不是 abs(sin)，否则每半周期有一个折点，闪起来像跳
                val breath = .5f + .5f * sin(s.ph)
                // 叠一层更快的细闪：亮星「稳稳亮 + 偶尔一抖」，小星细碎地眨，而不是整片同步呼吸
                val flick = .5f + .5f * sin(s.ph * 2.7f + 1.7f)
                val twk = (.34f + .60f * breath + .06f * flick).coerceIn(0f, 1f)
                // 出场 / 退场：0.9s 淡入、1.4s 淡出，不会凭空冒出来
                val env = (min(1f, s.life / .9f) * min(1f, (s.maxLife - s.life) / 1.4f)).coerceIn(0f, 1f)
                if (env <= 0.004f) continue
                val a = (s.baseA * twk * env).coerceIn(0f, 1f)
                val sp = starSprite(s.warm)
                val dst = (s.r * 7.2f * d)
                drawImage(
                    image = sp,
                    srcOffset = IntOffset.Zero, srcSize = IntSize(sp.width, sp.height),
                    dstOffset = IntOffset(
                        ((s.x * d) - dst / 2f).roundToInt(),
                        ((s.y * d) - dst / 2f).roundToInt()
                    ),
                    dstSize = IntSize(dst.roundToInt().coerceAtLeast(2), dst.roundToInt().coerceAtLeast(2)),
                    alpha = a
                )
            }
        }
        // 月亮：位置固定在右上（与原来太阳同一个方位），整夜极慢地小幅移动
        if (moonAlpha > 0.01f) {
            // 月亮收小并下移：原来 0.16×短边 的光晕直径在竖屏上会盖住「9℃ 晴」那一行（实拍截图可见）。
            // 竖屏短边小、顶部信息更密，再额外缩一点。
            // 和太阳同一个发散点（主人实拍红圈：横屏 .735W/.165H，竖屏 .80W/.19H）。
            // 原来的 .86W/.175H 在横屏正好压在「电量 SOC」卡片上。
            val portrait = H > W * 1.3f
            val cx = W * ((if (portrait) .78f else .71f) + .004f * sin(t * .02f))
            val cy = H * (if (portrait) .19f else .165f)
            val rr = min(W, H) * (if (portrait) .098f else .112f)
            val D = rr * 4.6f
            val sp = moonSprite()
            drawImage(
                image = sp,
                srcOffset = IntOffset.Zero, srcSize = IntSize(sp.width, sp.height),
                dstOffset = IntOffset(((cx - D / 2f) * d).roundToInt(), ((cy - D / 2f) * d).roundToInt()),
                dstSize = IntSize((D * d).roundToInt(), (D * d).roundToInt()),
                alpha = (.80f * moonAlpha).coerceIn(0f, 1f),
                blendMode = BlendMode.Plus
            )
        }
        // 夜里的薄云：缓慢横移 + 极慢的明暗起伏，穿过星空时把星挡淡一点（参考图里就是这层「薄纱」）
        if (nightClouds.isNotEmpty()) {
            val cs = cloudSprite(false, 0)
            for (c in nightClouds) {
                c.x += c.v * dtLast
                if (c.x - c.w * .5f > W) c.x = -c.w * .5f
                val yy = c.y + sin(t * .11f + c.ph) * H * .007f
                val al = (c.a * (.74f + .26f * sin(t * .085f + c.ph * 1.7f))).coerceIn(0f, 1f)
                drawImage(
                    image = cs,
                    srcOffset = IntOffset.Zero, srcSize = IntSize(cs.width, cs.height),
                    dstOffset = IntOffset(((c.x - c.w / 2f) * d).roundToInt(), ((yy - c.h / 2f) * d).roundToInt()),
                    dstSize = IntSize((c.w * d).roundToInt(), (c.h * d).roundToInt()),
                    alpha = al
                )
            }
        }
    }

    private fun DrawScope.drawClouds(d: Float) {
        val W = w; val H = h; val m = mode
        if (lv == 3 && !lightBg) {   // 亮底不压暗：靠云贴图本身的灰白层次表示阴天
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color(6, 10, 16).copy(alpha = .34f),
                    1f to Color(6, 10, 16).copy(alpha = 0f),
                    startY = 0f, endY = H * .75f * d
                ),
                topLeft = Offset.Zero, size = Size(W * d, H * .75f * d)
            )
        }
        val gray = cloudIsGray
        // alpha62 配方：近层在 GRAYCLOUD 天气上整体提亮 1.5 倍（1.0 真源 drawClouds 的 boost）
        val boost = if (gray) 1.5f else 1f
        // 远层（更慢更淡，垫层次）先画
        for (c in cloudsFar) {
            c.x += c.v * dtLast
            if (c.x > W + 720f * c.s) c.x = -720f * c.s
            val sp = cloudSprite(gray, c.vi)
            drawImage(
                image = sp, srcOffset = IntOffset.Zero, srcSize = IntSize(sp.width, sp.height),
                dstOffset = IntOffset((c.x * d).roundToInt(), (c.y * d).roundToInt()),
                dstSize = IntSize((720f * c.s * d).roundToInt(), (340f * c.s * d).roundToInt()),
                alpha = min(1f, c.a)
            )
        }
        // 近层（大、实、快）压在上面；每朵的 a 已在 build 里按该天气的云量算好，这里直接画
        for (c in clouds) {
            c.x += c.v * dtLast
            if (c.x > W + 720f * c.s) c.x = -720f * c.s
            val sp = cloudSprite(gray, c.vi)
            drawImage(
                image = sp, srcOffset = IntOffset.Zero, srcSize = IntSize(sp.width, sp.height),
                dstOffset = IntOffset((c.x * d).roundToInt(), (c.y * d).roundToInt()),
                dstSize = IntSize((720f * c.s * d).roundToInt(), (340f * c.s * d).roundToInt()),
                alpha = min(1f, c.a * boost)
            )
        }
        if (cloudFlash > 0f && (m == "storm" || m == "hail")) {
            val cs = cflashSprite()
            val dw = W * 1.5f; val dh = H * 1.15f
            drawImage(
                image = cs, srcOffset = IntOffset.Zero, srcSize = IntSize(cs.width, cs.height),
                dstOffset = IntOffset(((W * .5f - dw / 2f) * d).roundToInt(), ((H * .10f - dh * .35f) * d).roundToInt()),
                dstSize = IntSize((dw * d).roundToInt(), (dh * d).roundToInt()),
                alpha = (cloudFlash * .55f).coerceIn(0f, 1f),
                blendMode = BlendMode.Plus
            )
        }
    }

    // ------------------------------------------------------------------ 画：前层

    private fun DrawScope.front(d: Float) {
        val W = w; val H = h; val m = mode
        if (m in RAINY) drawRain(d)
        if (m == "sleet") { drawRain(d); drawSnow(d) }
        if (m in SNOWY) drawSnow(d)
        if (m == "grains") {
            val sp = grainSprite()
            for (g in grains) {
                g.y += g.v * dtLast
                if (g.y > H + 4f) { g.y = -4f; g.x = rnd(0f, W) }
                val d2 = g.r * 4.2f
                drawImage(
                    image = sp, srcOffset = IntOffset.Zero, srcSize = IntSize(sp.width, sp.height),
                    dstOffset = IntOffset(((g.x - d2 / 2f) * d).roundToInt(), ((g.y - d2 / 2f) * d).roundToInt()),
                    dstSize = IntSize((d2 * d).roundToInt(), (d2 * d).roundToInt()),
                    alpha = g.a, colorFilter = lightFilter
                )
            }
        }
        if (m == "hail") {
            val sp = hailSprite()
            for (s in stones) {
                s.y += s.v * dtLast
                if (s.y > H + 6f) { s.y = rnd(-40f, -6f); s.x = rnd(-W * .1f, W * 1.1f) }
                val d2 = s.r * 4.6f
                drawImage(
                    image = sp, srcOffset = IntOffset.Zero, srcSize = IntSize(sp.width, sp.height),
                    dstOffset = IntOffset(((s.x - d2 / 2f) * d).roundToInt(), ((s.y - d2 / 2f) * d).roundToInt()),
                    dstSize = IntSize((d2 * d).roundToInt(), (d2 * d).roundToInt()),
                    alpha = s.a, colorFilter = lightFilter
                )
            }
        }
        if (m == "storm" || m == "hail") stormTick()
        val b = bolt
        if (b != null && (t - boltAt) < .16f) {
            val pts = b
            val n = pts.size / 2
            // 1.0 是 shadowColor + shadowBlur 18：这里用三层由粗到细的半透明描边模拟辉光
            for (k in intArrayOf(4, 2, 0)) {
                val wMul = when (k) { 4 -> 3.6f; 2 -> 2.0f; else -> 1f }
                val a = when (k) { 4 -> .10f; 2 -> .28f; else -> .95f }
                val col = if (k == 0) Color(226, 240, 255).copy(alpha = a) else Color(160, 200, 255).copy(alpha = a)
                val sw = 2.6f * wMul * d
                for (i in 1 until n) {
                    drawLine(
                        color = col,
                        start = Offset(pts[(i - 1) * 2] * d, pts[(i - 1) * 2 + 1] * d),
                        end = Offset(pts[i * 2] * d, pts[i * 2 + 1] * d),
                        strokeWidth = sw, cap = StrokeCap.Round
                    )
                }
            }
        }
        if (flash > 0f) {
            flash = max(0f, flash - dtLast * 3.2f)
            // 1.0 的 #wxFlash：radial-gradient(120% 90% at 62% 8%, …) + opacity flash*.55
            // 亮底：白闪在白底上看不见，改成短促的灰闪（不压暗整屏，只是云下发一下暗）
            val a = (flash * (if (lightBg) .22f else .55f)).coerceIn(0f, 1f)
            if (a > 0.002f) {
                val cx = W * .62f; val cy = H * .08f
                val rr = max(W, H) * .95f
                val c0 = if (lightBg) Color(70, 84, 98) else Color(214, 232, 255)
                val c1 = if (lightBg) Color(96, 110, 124) else Color(160, 196, 255)
                val c2 = if (lightBg) Color(120, 134, 148) else Color(120, 160, 220)
                drawRect(
                    brush = Brush.radialGradient(
                        0f to c0.copy(alpha = a * .95f),
                        .42f to c1.copy(alpha = a * .42f),
                        .74f to c2.copy(alpha = 0f),
                        1f to c2.copy(alpha = 0f),
                        center = Offset(cx * d, cy * d), radius = rr * d
                    ),
                    topLeft = Offset.Zero, size = Size(W * d, H * d)
                )
            }
        }
    }

    private fun DrawScope.drawRain(d: Float) {
        val W = w; val H = h; val m = mode
        gustPh += dtLast * .45f
        val surge = if (m == "shower" || m == "storm" || m == "hail")
            1f + .42f * (0.5f + 0.5f * sin(gustPh)) else 1f + .11f * sin(gustPh)
        val slant = -.22f + .10f * sin(gustPh * .7f)
        val dv = dtLast * surge
        for (dr in drops) {
            dr.y += dr.v * dv
            dr.x += dr.v * dv * slant
            if (dr.y > H + 30f) { dr.y = rnd(-70f, -10f); dr.x = rnd(-W * .15f, W * 1.15f) }
            if (dr.x < -50f) dr.x = W + 20f
        }
        val drizzle = m == "drizzle"
        // 每层: [线宽, 低透明度, 高透明度]
        val styleTiers = if (drizzle) arrayOf(
            floatArrayOf(0.45f, .05f, .08f), floatArrayOf(0.70f, .07f, .12f), floatArrayOf(1.05f, .10f, .16f)
        ) else arrayOf(
            floatArrayOf(0.55f, .05f, .09f), floatArrayOf(1.05f, .09f, .19f), floatArrayOf(2.30f, .16f, .27f)
        )
        // 亮底：白蓝雨丝看不见 → 换深石板灰（冻雨再偏冷一点），透明度不变
        val tint = if (lightBg) {
            if (m == "freezrain") Color(28, 58, 78) else Color(43, 58, 69)
        } else if (m == "freezrain") Color(206, 240, 255) else Color(196, 224, 255)
        for (ti in 0 until 3) {
            val st = styleTiers[ti]
            val midA = (st[1] + st[2]) * .5f
            val cLow = tint.copy(alpha = min(.62f, st[1]))
            val cHigh = tint.copy(alpha = min(.62f, st[2]))
            val sw = st[0] * d
            for (dr in drops) {
                if (dr.tier != ti) continue
                val col = if (dr.a >= midA) cHigh else cLow
                drawLine(
                    color = col,
                    start = Offset(dr.x * d, dr.y * d),
                    end = Offset((dr.x + dr.l * slant) * d, (dr.y + dr.l) * d),
                    strokeWidth = sw, cap = StrokeCap.Round
                )
            }
        }
    }

    private fun DrawScope.drawSnow(d: Float) {
        val W = w; val H = h
        if (drops.isEmpty()) gustPh += dtLast * .45f
        val wind = 10f * sin(gustPh)
        for (f in flakes) {
            f.y += f.v * dtLast
            f.ph += dtLast * 1.6f
            val x = f.x + sin(f.ph) * f.sw + wind * (f.tier + 1) * .35f
            if (f.y > H + 8f) { f.y = -10f; f.x = rnd(0f, W) }
            val tier = when { f.r < 1.4f -> 0; f.r < 2.4f -> 1; f.r < 3.6f -> 2; else -> 3 }
            val sp = flakeSprite(tier)
            val d2 = f.r * 3.7f
            drawImage(
                image = sp, srcOffset = IntOffset.Zero, srcSize = IntSize(sp.width, sp.height),
                dstOffset = IntOffset(((x - d2 / 2f) * d).roundToInt(), ((f.y - d2 / 2f) * d).roundToInt()),
                dstSize = IntSize((d2 * d).roundToInt(), (d2 * d).roundToInt()),
                alpha = f.a,
                // 亮底：白色雪花贴图改成深灰（SrcIn 保形不变形），否则白底白花等于没画
                colorFilter = lightFilter
            )
        }
    }

    private fun stormTick() {
        if (t < nextBolt) return
        nextBolt = t + rnd(3.0f, 8.0f)
        cloudFlash = 1f
        flash = 1f
        val bx = rnd(w * .15f, w * .85f)
        val list = ArrayList<Float>()
        list.add(bx); list.add(-10f)
        var x = bx; var y = -10f
        while (y < h * .62f) {
            y += rnd(24f, 58f); x += rnd(-26f, 26f)
            list.add(x); list.add(y)
        }
        bolt = list.toFloatArray()
        boltAt = t
        flash2At = t + .11f
        flash3At = t + .21f
    }

    /** 本帧 dt（tick 里算好，绘制里直接用） */
    private var dtLast = 0f

    /** UI 每帧调用：时钟推进一次，再画后层 / 前层 */
    fun beginFrame(clockMs: Long, wDp: Float, hDp: Float) {
        ensureSize(wDp, hDp)
        if (mode == "none") { lastClock = clockMs; return }
        if (needBuild) build()
        val prevClock = lastClock
        tick(clockMs)
        dtLast = if (prevClock < 0) 0.033f else min(0.05f, (clockMs - prevClock).coerceIn(0L, 200L) / 1000f)
    }

    fun DrawScope.drawBack(d: Float) = back(d)
    fun DrawScope.drawFront(d: Float) = front(d)

    private companion object {
        val RND = java.util.Random()
    }
}

// ---------------------------------------------------------------------- 一天里的时段

/** 一天里的时段：清晨 / 白天 / 黄昏 / 夜间（天气特效据此换表现：太阳位置、月亮星空、冷暖色） */
internal enum class DayPhase(val label: String) {
    DAWN("清晨"), DAY("白天"), DUSK("黄昏"), NIGHT("夜间")
}

private const val MIN_MS = 60_000L
private const val DAY_MS = 24 * 60 * MIN_MS

/**
 * 当日 [日出, 日落]（本地毫秒）：
 *  - 优先用 Open-Meteo `daily=sunrise,sunset` 的真实值；跨过零点自动顺延一天（日出每天只差几十秒，顺延够用）；
 *  - 接口还没回来（0）时退回本地钟点兜底 06:00 / 18:30 —— 只用来分时段画特效，不参与任何读数。
 */
internal fun daySunTimes(nowMs: Long, sunriseMs: Long, sunsetMs: Long): LongArray {
    if (sunriseMs > 0L && sunsetMs > sunriseMs + 10 * MIN_MS) {
        var sr = sunriseMs
        var ss = sunsetMs
        val k = Math.floorDiv(nowMs - sr, DAY_MS).toInt()
        if (k > 0) { sr += k * DAY_MS; ss += k * DAY_MS }
        return longArrayOf(sr, ss)
    }
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = nowMs
    cal.set(java.util.Calendar.HOUR_OF_DAY, 6); cal.set(java.util.Calendar.MINUTE, 0)
    cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
    val sr = cal.timeInMillis
    cal.set(java.util.Calendar.HOUR_OF_DAY, 18); cal.set(java.util.Calendar.MINUTE, 30)
    return longArrayOf(sr, cal.timeInMillis)
}

/**
 * 时段 + 太阳进度。
 *  - 清晨 = 日出前 35 分 ~ 日出后 50 分；黄昏 = 日落前 50 分 ~ 日落后 35 分；其余白天/夜间；
 *  - 太阳进度 = (now - 日出) / (日落 - 日出)，夹在 0..1；夜间返回 -1（不画太阳）。
 * 返回值：`longArrayOf(phase.ordinal.toLong(), (sunT * 1000).toLong())` 怕每帧建对象，直接拆两个函数。
 */
internal fun dayPhaseOf(nowMs: Long, sunriseMs: Long, sunsetMs: Long): DayPhase {
    val t = daySunTimes(nowMs, sunriseMs, sunsetMs)
    val sr = t[0]; val ss = t[1]
    return when {
        nowMs < sr - 35 * MIN_MS || nowMs > ss + 35 * MIN_MS -> DayPhase.NIGHT
        nowMs < sr + 50 * MIN_MS -> DayPhase.DAWN
        nowMs < ss - 50 * MIN_MS -> DayPhase.DAY
        else -> DayPhase.DUSK
    }
}

/**
 * 日出→日落的进度（0..1）：日出前夹成 0（太阳贴左低角），日落后夹成 1（贴右低角）。
 * 夜间不画太阳，所以这里不再返回 -1（原来返回 -1 会被夹成 0，导致日落后那 35 分钟黄昏太阳跳回左侧）。
 */
internal fun sunProgressOf(nowMs: Long, sunriseMs: Long, sunsetMs: Long): Float {
    val t = daySunTimes(nowMs, sunriseMs, sunsetMs)
    val sr = t[0]; val ss = t[1]
    return ((nowMs - sr).toFloat() / (ss - sr).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
}

private fun lerpRgb(a: Color, b: Color, t: Float): Color {
    val k = t.coerceIn(0f, 1f)
    return Color(a.red + (b.red - a.red) * k, a.green + (b.green - a.green) * k, a.blue + (b.blue - a.blue) * k)
}

// ---------------------------------------------------------------------- 模式表（照 1.0 fxOf 逐条）

private data class WxMode(val m: String, val lv: Int)

private val FX_NAME = mapOf(
    "sun" to "晴天光晕", "cloud" to "云层流动", "fog" to "雾带漂移", "rime" to "雾凇 + 冰晶",
    "drizzle" to "细密毛雨", "rain" to "雨丝", "freezrain" to "冻雨（冷色）", "shower" to "阵雨 + 云",
    "snow" to "落雪", "grains" to "雪粒", "snowshower" to "阵雪 + 云", "storm" to "雷雨 + 闪电",
    "hail" to "雷雨 + 冰雹", "sleet" to "雨夹雪"
)

private fun wxModeOf(code: Int?): WxMode? = when (code) {
    null -> null
    0 -> WxMode("sun", 3)
    1 -> WxMode("sun", 2)
    2 -> WxMode("cloud", 2)
    3 -> WxMode("cloud", 3)
    45 -> WxMode("fog", 2)
    48 -> WxMode("rime", 1)
    51 -> WxMode("drizzle", 1)
    53 -> WxMode("drizzle", 2)
    55 -> WxMode("drizzle", 3)
    56 -> WxMode("freezrain", 1)
    57 -> WxMode("freezrain", 3)
    61 -> WxMode("rain", 1)
    63 -> WxMode("rain", 2)
    65 -> WxMode("rain", 3)
    66 -> WxMode("freezrain", 2)
    67 -> WxMode("freezrain", 3)
    68, 69 -> WxMode("sleet", 2)
    71 -> WxMode("snow", 1)
    73 -> WxMode("snow", 2)
    75 -> WxMode("snow", 3)
    77 -> WxMode("grains", 2)
    80 -> WxMode("shower", 1)
    81 -> WxMode("shower", 2)
    82 -> WxMode("shower", 3)
    85 -> WxMode("snowshower", 2)
    86 -> WxMode("snowshower", 3)
    95 -> WxMode("storm", 2)
    96 -> WxMode("hail", 2)
    99 -> WxMode("hail", 3)
    else -> null
}

private val RAINY = setOf("drizzle", "rain", "freezrain", "shower", "storm", "hail")

/** 有云的天气（1.0 真源 10835 行 CLOUDY 原样） */
private val CLOUDY = setOf(
    "cloud", "rain", "drizzle", "freezrain", "shower", "storm", "hail", "sleet", "snow", "snowshower"
)
/** 用铅灰云的天气（1.0 真源 10836 行 GRAYCLOUD 原样） */
private val GRAYCLOUD = setOf("rain", "freezrain", "shower", "storm", "hail", "sleet", "cloud")
private val SNOWY = setOf("snow", "snowshower")
private val DARKEN = mapOf(
    "drizzle" to .20f, "rain" to .32f, "freezrain" to .34f, "shower" to .32f, "storm" to .44f, "hail" to .46f,
    "sleet" to .30f, "snow" to .24f, "snowshower" to .26f, "grains" to .22f, "fog" to .12f, "rime" to .14f, "cloud" to .16f
)
private val R_COUNT = mapOf(
    "drizzle" to intArrayOf(80, 120, 165), "rain" to intArrayOf(140, 215, 320), "freezrain" to intArrayOf(130, 195, 260),
    "shower" to intArrayOf(150, 215, 290), "storm" to intArrayOf(265, 265, 265), "hail" to intArrayOf(235, 255, 255)
)

/** 设置页「天气特效」状态文案（照 1.0 stateText） */
internal fun weatherFxStateText(
    enabled: Boolean, code: Int?, tempC: Int?, label: String?,
    phase: DayPhase = DayPhase.DAY
): String {
    if (!enabled) return "已关闭，不画任何天气特效"
    if (code == null) return "还没拿到天气（要定位 + 联网），不画特效"
    val fx = wxModeOf(code) ?: return "天气代码 $code 不在 WMO 清单里，不画"
    val head = buildString {
        if (tempC != null) append("$tempC℃ ")
        if (!label.isNullOrBlank()) append("$label ")
        append("（代码 $code）")
    }
    // 晴天按当前时段给准确的名字（夜里是月亮星空，不是太阳）
    val nm = when {
        fx.m == "sun" && phase == DayPhase.NIGHT -> if (fx.lv >= 3) "晴夜 · 月光星空" else "晴夜 · 月朗星稀"
        fx.m == "sun" && phase == DayPhase.DAWN -> "晴天光晕 · 清晨朝阳"
        fx.m == "sun" && phase == DayPhase.DUSK -> "晴天光晕 · 黄昏落日"
        fx.m == "cloud" && phase == DayPhase.NIGHT -> "云层流动 · 夜间"
        else -> FX_NAME[fx.m] ?: fx.m
    }
    return "$head · ${phase.label} → $nm"
}

// ---------------------------------------------------------------------- 贴图烘制（android.graphics）

private fun argb(a: Float, r: Int, g: Int, b: Int): Int =
    ((a.coerceIn(0f, 1f) * 255f).roundToInt() shl 24) or (r shl 16) or (g shl 8) or b

private fun makeSunSprite(): ImageBitmap {
    val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
    val c = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    // 外层大光晕
    p.shader = RadialGradient(256f, 256f, 256f,
        intArrayOf(argb(.66f, 255, 244, 210), argb(.40f, 255, 226, 162), argb(.18f, 255, 206, 126),
            argb(.062f, 255, 198, 112), argb(0f, 255, 190, 100)),
        floatArrayOf(0f, .28f, .58f, .84f, 1f), Shader.TileMode.CLAMP)
    c.drawCircle(256f, 256f, 256f, p)
    // 内核
    p.shader = RadialGradient(256f, 256f, 52f,
        intArrayOf(argb(.88f, 255, 253, 246), argb(.38f, 255, 242, 202), argb(0f, 255, 226, 150)),
        floatArrayOf(0f, .38f, 1f), Shader.TileMode.CLAMP)
    c.drawCircle(256f, 256f, 50f, p)
    // 柔光带：压扁的椭圆径向渐变
    val bands = arrayOf(
        floatArrayOf(18f, .170f), floatArrayOf(74f, .126f), floatArrayOf(126f, .098f),
        floatArrayOf(196f, .074f), floatArrayOf(252f, .056f), floatArrayOf(318f, .042f)
    )
    for (band in bands) {
        val al = band[1]
        c.save()
        c.translate(256f, 256f)
        c.rotate(band[0])
        c.scale(1f, .105f)
        p.shader = RadialGradient(0f, 0f, 252f,
            intArrayOf(argb(al, 255, 236, 186), argb(al * .42f, 255, 222, 158), argb(0f, 255, 210, 140)),
            floatArrayOf(0f, .44f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(0f, 0f, 252f, p)
        c.restore()
    }
    return bmp.asImageBitmap()
}

/** 月亮贴图：冷色月晕 + 月牙（用两个圆 Path.DIFFERENCE 抠出来），512 见方，画的时候由外圈整体缩放 */
private fun makeMoonSprite(): ImageBitmap {
    val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
    val c = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    // 月晕：外圈冷白光慢慢淡掉
    p.shader = RadialGradient(256f, 256f, 256f,
        intArrayOf(argb(.34f, 196, 218, 255), argb(.18f, 162, 192, 248), argb(.06f, 132, 168, 232), argb(0f, 110, 150, 220)),
        floatArrayOf(0f, .28f, .66f, 1f), Shader.TileMode.CLAMP)
    c.drawCircle(256f, 256f, 256f, p)
    // 月牙：圆盘减去偏右上的一块
    val disc = android.graphics.Path().apply { addCircle(256f, 256f, 76f, android.graphics.Path.Direction.CW) }
    val cut = android.graphics.Path().apply { addCircle(256f + 36f, 256f - 26f, 70f, android.graphics.Path.Direction.CW) }
    disc.op(disc, cut, android.graphics.Path.Op.DIFFERENCE)
    p.shader = null
    p.color = argb(.97f, 240, 245, 255)
    c.drawPath(disc, p)
    return bmp.asImageBitmap()
}

/**
 * 星点贴图（128×128）：柔光芯 + 一长一短两层十字芒 + 两束很淡的对角芒 —— 就是用户给的那张参考图的样子。
 * 画的时候整体缩放到约 7.2×半径，靠 alpha 控制单颗亮度；只烘冷 / 暖两张，不做每颗一张位图。
 *
 * 之前用纯色实心圆点（drawCircle）是最「假」的画法：屏幕上就是一颗颗白噪点，没有亮度层次也没有光芒。
 */
private fun makeStarSprite(warm: Boolean): ImageBitmap {
    val S = 128
    val c0 = S / 2f
    val bmp = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
    val c = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = if (warm) 255 else 214
    val g = if (warm) 246 else 230
    val b = if (warm) 224 else 255

    fun ray(angleDeg: Float, len: Float, half: Float, aMax: Float) {
        c.save()
        c.translate(c0, c0)
        c.rotate(angleDeg)
        // 中段最亮、两头淡出：叠三层不同长短/粗细的横条，堆出「菱形尖芒」的收窄轮廓
        val layers = arrayOf(
            floatArrayOf(len, half * .42f, aMax * .42f),
            floatArrayOf(len * .68f, half * .72f, aMax * .72f),
            floatArrayOf(len * .40f, half, aMax)
        )
        for (L in layers) {
            p.shader = LinearGradient(
                -L[0], 0f, L[0], 0f,
                intArrayOf(argb(0f, r, g, b), argb(L[2], r, g, b), argb(0f, r, g, b)),
                floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP
            )
            c.drawRect(-L[0], -L[1], L[0], L[1], p)
        }
        c.restore()
    }

    // 十字主芒（参考图里最明显的四条）
    ray(0f, 62f, 1.15f, .95f)
    ray(90f, 62f, 1.15f, .95f)
    // 对角副芒：更短更淡，避免看起来像个「加号」
    ray(45f, 30f, .85f, .34f)
    ray(135f, 30f, .85f, .34f)

    // 中心柔光芯
    p.shader = RadialGradient(
        c0, c0, 17f,
        intArrayOf(argb(1f, 255, 255, 255), argb(.86f, r, g, b), argb(.30f, r, g, b), argb(0f, r, g, b)),
        floatArrayOf(0f, .30f, .62f, 1f), Shader.TileMode.CLAMP
    )
    c.drawCircle(c0, c0, 17f, p)
    return bmp.asImageBitmap()
}

/**
 * 云朵贴图（720×340）—— **alpha62 原配方**，即 1.0 真源 `cloudSprite(rgb)` 的逐行移植：
 * 11 个半径 60~120 的径向渐变圆随机叠在 x 110~610 / y 150~250 的带子里，
 * 圆心 alpha .62、55% 半径处 .26、边缘 0。
 * 白云 = 255,255,255；铅灰云（阴 / 雨 / 雪 / 雷暴，见 [GRAYCLOUD]）= 172,186,200。
 * seed 0/1/2 三个形状变体，每变体只烘一次。
 */
private fun makeCloudSprite(gray: Boolean, seed: Int): ImageBitmap {
    val W = 720; val H = 340
    val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    val c = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val rnd = java.util.Random(seed * 7919L + if (gray) 104729L else 13007L)
    val r = if (gray) 172 else 255
    val g = if (gray) 186 else 255
    val b = if (gray) 200 else 255
    for (i in 0 until 11) {
        val x = 110f + rnd.nextFloat() * 500f
        val y = 150f + rnd.nextFloat() * 100f
        val rad = 60f + rnd.nextFloat() * 60f
        p.shader = RadialGradient(
            x, y, rad,
            intArrayOf(argb(.62f, r, g, b), argb(.26f, r, g, b), argb(0f, r, g, b)),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(x, y, rad, p)
    }
    return bmp.asImageBitmap()
}

private fun makeFlakeSprite(tier: Int): ImageBitmap {
    val R = intArrayOf(6, 11, 16, 23)[tier]
    val bmp = Bitmap.createBitmap(R * 2, R * 2, Bitmap.Config.ARGB_8888)
    val c = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = RadialGradient(R.toFloat(), R.toFloat(), R.toFloat(),
        intArrayOf(argb(.98f, 255, 255, 255), argb(.92f, 245, 251, 255), argb(.42f, 232, 244, 255), argb(0f, 226, 242, 255)),
        floatArrayOf(0f, .34f, .62f, 1f), Shader.TileMode.CLAMP)
    c.drawCircle(R.toFloat(), R.toFloat(), R.toFloat(), p)
    return bmp.asImageBitmap()
}

private fun makeGrainSprite(): ImageBitmap {
    val R = 8
    val bmp = Bitmap.createBitmap(R * 2, R * 2, Bitmap.Config.ARGB_8888)
    val c = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = RadialGradient(R.toFloat(), R.toFloat(), R.toFloat(),
        intArrayOf(argb(1f, 255, 255, 255), argb(.85f, 232, 244, 255), argb(0f, 232, 244, 255)),
        floatArrayOf(0f, .40f, 1f), Shader.TileMode.CLAMP)
    c.drawCircle(R.toFloat(), R.toFloat(), R.toFloat(), p)
    return bmp.asImageBitmap()
}

private fun makeHailSprite(): ImageBitmap {
    val R = 16
    val bmp = Bitmap.createBitmap(R * 2, R * 2, Bitmap.Config.ARGB_8888)
    val c = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = RadialGradient(R.toFloat(), R.toFloat(), R.toFloat(),
        intArrayOf(argb(1f, 255, 255, 255), argb(.95f, 250, 253, 255), argb(.55f, 236, 246, 255), argb(0f, 210, 235, 255)),
        floatArrayOf(0f, .30f, .48f, 1f), Shader.TileMode.CLAMP)
    c.drawCircle(R.toFloat(), R.toFloat(), R.toFloat(), p)
    return bmp.asImageBitmap()
}

private fun makeCloudFlashSprite(): ImageBitmap {
    val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
    val c = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = RadialGradient(128f, 128f, 128f,
        intArrayOf(argb(.95f, 196, 218, 255), argb(.34f, 196, 218, 255), argb(0f, 196, 218, 255)),
        floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, 256f, 256f, p)
    return bmp.asImageBitmap()
}