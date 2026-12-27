package com.yibiaotong.cluster.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.yibiaotong.cluster.data.Telemetry

/**
 * 车辆信息悬浮窗（1.0 HudOverlay.java / b150 图标版 的 2.0 移植）。
 *
 * 主人 2026-12-23 问「1.0 的悬浮窗是不是没搬过来」—— 2.0 之前确实没有，这一版补上。
 * 1.0 的那套行为逐条照搬：
 *  - 离开仪表（按 Home / 切到高德导航）时自动浮出来，回到仪表就收起（1.0 的 onPause / onResume）；
 *  - 必须**控制器与电池两条链路都 ready** 才自动弹（b150 的 bothLinksReady，避免弹一个全是 -- 的空窗）；
 *  - 链路由 ready 掉到断开 → 立刻收掉（1.0 的 stopHudOnLinkLost）；
 *  - 竖条：状态点「● 车辆」→ 功率 / 电流 / 电量 / 续航 / 控温 / 电池温 → 分隔线 → 7 个功能格；
 *    **没有时速**（1.0 b148 定的：看导航就行）；功能格与主仪表同一份状态（P/D、定速、刹车、陡坡、档位、倒车、回收）；
 *  - 交互：拖动摆位、双指缩放（0.75~2.2 倍）、双击在 5 档尺寸间切换、单击折叠成一条；
 *  - 昼夜：1.0 跟系统深色模式（白底黑字 / 黑底白字两套色）；2.0 改成**跟仪表同一套昼夜判定**
 *    （[com.yibiaotong.cluster.ui.theme.ThemeMode]，由 ViewModel 算好写进 [HudFeed.light]）。
 *
 * 数据纪律：悬浮窗自己**不跑蓝牙、不算任何东西**，只读 [HudFeed.snapshot]（ViewModel 每帧写入的真实遥测，
 * 演示数据不写进来）；读不到的字段一律画 `--`，不补零、不推算。
 */

/** 悬浮窗数据源：ViewModel 收到真实遥测就写进来（演示数据不写），服务每秒读一次。 */
object HudFeed {
    @Volatile
    var snapshot: Telemetry = Telemetry()

    /** 浮窗明暗：跟仪表同一套昼夜判定（ThemeMode.wantLight），算好写进来。默认亮色（亮地图上更清楚）。 */
    @Volatile
    var light: Boolean = true
}

class HudOverlay : Service() {

    companion object {
        @Volatile
        var running: Boolean = false
            private set

        private const val CHANNEL = "hud"
        private const val NOTIF_ID = 0x5A11

        /** 竖条基准宽度（dp），缩放时按比例放大；96dp 只占手机屏 1/4 左右，不压导航 */
        private const val BAR_W = 96f

        /** 「显示在其他应用上层」权限有没有 */
        fun canDraw(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

        /** 开悬浮窗：没权限返回 noperm（与 1.0 的 startHud 同口径） */
        fun start(ctx: Context): String {
            if (!canDraw(ctx)) return "noperm"
            return try {
                val it = Intent(ctx, HudOverlay::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(it) else ctx.startService(it)
                "ok"
            } catch (t: Throwable) {
                "err:" + t.message
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, HudOverlay::class.java)) }
        }

        /** 去系统里给「显示在其他应用上层」授权 */
        fun askPermission(ctx: Context) {
            runCatching {
                val it = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + ctx.packageName)
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(it)
            }
        }

        /** 离开 App 时该不该自动弹：后台自动开着 + 两条链路都 ready + 有权限（1.0 startHudIfAllowed） */
        fun wantAuto(ctx: Context, hudAuto: Boolean): Boolean {
            if (!hudAuto) return false
            if (running) return false
            if (!canDraw(ctx)) return false
            val t = HudFeed.snapshot
            return t.ctrlReady && t.bmsReady
        }
    }

    private lateinit var wm: WindowManager
    private var view: HudView? = null
    private lateinit var lp: WindowManager.LayoutParams
    private val h = Handler(Looper.getMainLooper())
    private var scale = 1f
    private var folded = false

    /** 上一拍的两条链路状态：只在「就绪 → 断开」这个跳变时收窗（对应 1.0 MainActivity.stopHudOnLinkLost） */
    private var prevBms = false
    private var prevCtl = false
    private var firstTick = true

    private val tick = object : Runnable {
        override fun run() {
            val t = HudFeed.snapshot
            view?.let { v ->
                v.light = HudFeed.light
                v.tele = t
                v.okBms = t.bmsReady
                v.okCtl = t.ctrlReady
            }
            if (!firstTick && ((prevBms && !t.bmsReady) || (prevCtl && !t.ctrlReady))) {
                // 链路由就绪掉到断开：立刻收掉，不留一个全是 -- 的空窗（1.0 b150）
                stopSelf()
                return
            }
            firstTick = false
            prevBms = t.bmsReady
            prevCtl = t.ctrlReady
            h.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        startForegroundCompat()
        buildView()
        h.post(tick)
    }

    private fun startForegroundCompat() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL, "车辆悬浮窗", NotificationManager.IMPORTANCE_MIN)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
            val n = NotificationCompat.Builder(this, CHANNEL)
                .setContentTitle("车辆信息悬浮窗")
                .setContentText("功率 / 电量 / 续航 / 温度 + 7 个功能状态")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .build()
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, NOTIF_ID, n, type)
        } catch (_: Throwable) {
        }
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun buildView() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val v = HudView(this)
        view = v
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        lp = WindowManager.LayoutParams(
            dp(BAR_W),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = dp(8f)
        lp.y = dp(120f)

        val sgd = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                applyScale((scale * d.scaleFactor).coerceIn(0.75f, 2.2f))
                return true
            }
        })
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                cycleSize(); return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                toggleFold(); return true
            }
        })
        v.setOnTouchListener { _, e ->
            sgd.onTouchEvent(e)
            gd.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (sx + (e.rawX - dx)).toInt()
                    lp.y = (sy + (e.rawY - dy)).toInt()
                    runCatching { wm.updateViewLayout(v, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> true
                else -> false
            }
        }
        try {
            wm.addView(v, lp)
        } catch (_: Throwable) {
        }
    }

    private var dx = 0f
    private var dy = 0f
    private var sx = 0
    private var sy = 0

    private fun applyScale(sc: Float) {
        scale = sc
        view?.scaleK = sc
        lp.width = dp(BAR_W * sc)
        runCatching { wm.updateViewLayout(view, lp) }
    }

    private fun cycleSize() {
        val steps = floatArrayOf(0.85f, 1.0f, 1.2f, 1.5f, 1.9f)
        var idx = 0
        for (i in steps.indices) if (Math.abs(steps[i] - scale) < 0.02f) {
            idx = i; break
        }
        applyScale(steps[(idx + 1) % steps.size])
    }

    private fun toggleFold() {
        folded = !folded
        view?.folded = folded
        view?.forceLayout()
        runCatching { wm.updateViewLayout(view, lp) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 1.0 b150：系统回收后别自己复活（会绕过「双连 ready 才显示」的守卫、冒出一个空窗）。
        // 进来再核一次权限：没权限就自己收掉。
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        h.removeCallbacksAndMessages(null)
        try {
            view?.let { wm.removeView(it) }
        } catch (_: Throwable) {
        }
        view = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/** 悬浮窗数据项：kind = drive / cruise / brake / hdc / gear / rev / regen */
private data class Chip(val kind: String, val on: Boolean?, val text: String?)

/**
 * 悬浮窗竖条本体：**一个 View 一次 onDraw 画完**（2.0 主仪表也是 Canvas 一次画完的路子）。
 * 相比 1.0 的几十个 TextView：不用维护「切昼夜要逐个改颜色」的映射表，每秒重画一次即可。
 * 尺寸全部按 1.0 b150 的数值 × 缩放系数：卡片宽 96dp、内边距 7dp、行距 3dp、功能格高 22dp、图标 16dp。
 */
private class HudView(ctx: Context) : View(ctx) {

    var scaleK = 1f
        set(v) {
            field = v; requestLayout(); invalidate()
        }
    var folded = false
        set(v) {
            if (field != v) {
                field = v; requestLayout(); invalidate()
            }
        }
    var light = true
        set(v) {
            if (field != v) {
                field = v; invalidate()
            }
        }
    var tele: Telemetry = Telemetry()
        set(v) {
            field = v; invalidate()
        }
    var okBms = false
    var okCtl = false

    private val dm get() = resources.displayMetrics
    private val den get() = dm.density

    // 两套色值逐值照 1.0 b150（暗：黑玻璃白字 / 亮：白玻璃黑字）
    private val cBg: Int get() = if (light) 0x9EFFFFFF.toInt() else 0x9E000000.toInt()
    private val cTxt: Int get() = if (light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    private val cDim: Int get() = if (light) 0xFF3D4A57.toInt() else 0xFFC6D3DF.toInt()
    private val cLime: Int get() = if (light) 0xFF0E9E4A.toInt() else 0xFF8CFF3D.toInt()
    private val cAmber: Int get() = if (light) 0xFFB26A00.toInt() else 0xFFFFB020.toInt()
    private val cRed: Int get() = if (light) 0xFFD32029.toInt() else 0xFFFF4D57.toInt()
    private val cOff: Int get() = if (light) 0xFF6A7480.toInt() else 0xFF8A98A6.toInt()
    private val cStroke: Int get() = if (light) 0x33000000 else 0x33FFFFFF

    private fun kDp(v: Float): Float = v * den * scaleK
    private fun kSp(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, v * scaleK, dm
    )

    private fun tf(bold: Boolean): Typeface =
        if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT

    private fun textH(sp: Float, bold: Boolean): Float {
        val p = Paint().apply { textSize = kSp(sp); typeface = tf(bold) }
        val fm = p.fontMetrics
        return fm.descent - fm.ascent
    }

    private fun headerH(): Float = textH(HEAD_SP, false)
    private fun rowH(): Float = textH(VALUE_SP, true)

    private fun fullHeight(): Float {
        val row = rowH()
        val chips = 7 * kDp(CHIP_H) + 6 * kDp(3f)
        return kDp(7f) + headerH() + kDp(4f) + 6 * row + 5 * kDp(3f) +
            (kDp(6f) + kDp(1f) + kDp(6f)) + chips + kDp(8f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = kDp(BAR_W).toInt().coerceAtLeast(1)
        val hh = if (folded) kDp(7f) + headerH() + kDp(7f) else fullHeight()
        setMeasuredDimension(w, hh.toInt().coerceAtLeast(1))
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        var y = kDp(7f)

        // 圆角玻璃底（1.0：圆角 17dp、无描边）
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cBg }
        c.drawRoundRect(RectF(0f, 0f, w, h), kDp(17f), kDp(17f), bg)

        // 状态点 + 「车辆」
        val dots = (if (okBms) 1 else 0) + (if (okCtl) 1 else 0)
        val headCol = when (dots) {
            2 -> cLime
            1 -> cAmber
            else -> cOff
        }
        drawTextCenter(c, "● 车辆", w / 2f, y, HEAD_SP, headCol, false)
        y += headerH()

        if (folded) return

        y += kDp(4f)
        val t = tele
        val row = rowH()

        val pw = t.powerW
        val amp = t.ampA ?: t.ctrlAmpA
        val soc = t.soc
        val rng = t.rangeKm
        val tctl = t.ecuTempC?.toDouble()
        val tbat = t.bmsTemps.filter { it in -40..120 }.maxOrNull()?.toDouble()

        val pwTxt = when {
            pw == null -> "--"
            Math.abs(pw) >= 1000 -> String.format(java.util.Locale.US, "%.1fkW", pw / 1000.0)
            else -> String.format(java.util.Locale.US, "%.0fW", pw)
        }
        val pwCol = when {
            pw == null -> cDim
            pw < 0 -> cLime   // 回充（负功率）与 1.0 一样用绿色
            else -> cTxt
        }
        val ampTxt = amp?.let { ampText(it) } ?: "--"
        val socTxt = soc?.let { String.format(java.util.Locale.US, "%.0f%%", it.toDouble()) } ?: "--"
        val socCol = when {
            soc == null -> cDim
            soc <= 15 -> cRed
            soc <= 30 -> cAmber
            else -> cTxt
        }
        val rngTxt = rng?.let { String.format(java.util.Locale.US, "%.0fkm", it.toDouble()) } ?: "--"
        val tctlTxt = tctl?.let { String.format(java.util.Locale.US, "%.0f℃", it) } ?: "--"
        val tctlCol = when {
            tctl == null -> cDim
            tctl >= 80 -> cRed
            tctl >= 60 -> cAmber
            else -> cTxt
        }
        val tbatTxt = tbat?.let { String.format(java.util.Locale.US, "%.0f℃", it) } ?: "--"
        val tbatCol = when {
            tbat == null -> cDim
            tbat >= 55 -> cRed
            tbat >= 45 -> cAmber
            else -> cTxt
        }

        val rows = listOf(
            "功率" to (pwTxt to pwCol),
            "电流" to (ampTxt to (if (amp == null) cDim else cTxt)),
            "电量" to (socTxt to socCol),
            "续航" to (rngTxt to (if (rng == null) cDim else cTxt)),
            "控温" to (tctlTxt to tctlCol),
            "电池温" to (tbatTxt to tbatCol)
        )

        // 标签（9sp）在行内垂直居中；数值（11.5sp 粗）右边对齐
        val lfm = Paint().apply { textSize = kSp(LABEL_SP) }.fontMetrics
        val vfm = Paint().apply {
            textSize = kSp(VALUE_SP); typeface = tf(true)
        }.fontMetrics
        val labelH = lfm.descent - lfm.ascent
        val labelOff = (row - labelH) / 2f - lfm.ascent

        rows.forEachIndexed { i, (label, value) ->
            if (i > 0) y += kDp(3f)
            val valueBaseline = y - vfm.ascent
            drawTextLeft(c, label, kDp(7f), y + labelOff, LABEL_SP, cDim, false)
            drawTextRight(c, value.first, w - kDp(7f), valueBaseline, VALUE_SP, value.second, true)
            y += row
        }

        // 分隔线
        y += kDp(6f)
        val hl = Paint().apply { color = cStroke; strokeWidth = kDp(1f).coerceAtLeast(1f) }
        c.drawLine(kDp(7f), y, w - kDp(7f), y, hl)
        y += kDp(1f) + kDp(6f)

        // 7 个功能格
        val chips = buildChips(t)
        val chipH = kDp(CHIP_H)
        chips.forEachIndexed { i, chip ->
            if (i > 0) y += kDp(3f)
            val r = RectF(kDp(7f), y, w - kDp(7f), y + chipH)
            drawChip(c, r, chip)
            y += chipH
        }
    }

    private fun ampText(a: Double): String {
        val v = if (Math.abs(a) < 0.5) 0.0 else a
        return String.format(java.util.Locale.US, "%.0fA", v)
    }

    /** 7 个功能格：与主仪表同一份状态（2.0 DashboardScreen.drawFuncRow 的同一组字段） */
    private fun buildChips(t: Telemetry): List<Chip> = listOf(
        Chip(
            "drive",
            t.parkOn != null,
            when (t.parkOn) {
                true -> "P"
                false -> "D"
                null -> "--"
            }
        ),
        Chip("cruise", t.cruiseOn, null),
        Chip("brake", t.brakeOn, null),
        Chip("hdc", t.hdcOn, null),
        Chip("gear", t.gearIndex != null, t.gearIndex?.toString() ?: "--"),
        Chip("rev", t.revOn, null),
        Chip("regen", t.ebsOn, null)
    )

    private fun drawChip(c: Canvas, r: RectF, chip: Chip) {
        val rad = kDp(7f)
        val fill: Int
        val stroke: Int
        val ink: Int
        val dashed: Boolean
        when {
            chip.on == null -> { // 未知：灰 + 虚线边（不假装已经有了）
                fill = 0x0EFFFFFF
                stroke = (cOff and 0xFFFFFF) or 0x99000000.toInt()
                ink = cOff
                dashed = true
            }
            chip.on -> { // 亮：绿
                fill = (cLime and 0xFFFFFF) or 0x30000000
                stroke = (cLime and 0xFFFFFF) or 0x88000000.toInt()
                ink = cLime
                dashed = false
            }
            else -> { // 灭：中性
                fill = 0x18FFFFFF
                stroke = cStroke
                ink = cDim
                dashed = false
            }
        }
        val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill; style = Paint.Style.FILL }
        c.drawRoundRect(r, rad, rad, fp)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = stroke
            style = Paint.Style.STROKE
            strokeWidth = kDp(1f).coerceAtLeast(1f)
            if (dashed) pathEffect = DashPathEffect(floatArrayOf(kDp(3f), kDp(3f)), 0f)
        }
        c.drawRoundRect(r, rad, rad, sp)

        val cx = r.centerX()
        val cy = r.centerY()
        val ic = kDp(16f)
        when (chip.kind) {
            "drive", "gear" -> {
                // 字符格：可行驶 P/D/H、「档位」数字
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = kSp(11f)
                    typeface = tf(true)
                    color = ink
                    textAlign = Paint.Align.CENTER
                }
                val fm = p.fontMetrics
                c.drawText(chip.text ?: "--", cx, cy - (fm.ascent + fm.descent) / 2f, p)
            }
            "cruise" -> {
                val sp2 = strokePaint(ink, ic * 0.075f)
                c.drawCircle(cx, cy, ic * 0.34f, sp2)
                val lp2 = linePaint(ink, ic * 0.085f)
                c.drawLine(cx, cy, cx + ic * 0.20f, cy - ic * 0.17f, lp2)
                c.drawCircle(cx, cy, ic * 0.055f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink })
                for (a in 0..3) {
                    val ang = Math.toRadians(90.0 * a)
                    val c0 = Math.cos(ang).toFloat()
                    val s0 = Math.sin(ang).toFloat()
                    c.drawLine(
                        cx + c0 * ic * 0.28f, cy + s0 * ic * 0.28f,
                        cx + c0 * ic * 0.36f, cy + s0 * ic * 0.36f,
                        linePaint(ink, ic * 0.065f)
                    )
                }
            }
            "brake" -> {
                c.drawCircle(cx, cy, ic * 0.34f, strokePaint(ink, ic * 0.08f))
                c.drawCircle(cx, cy, ic * 0.12f, strokePaint(ink, ic * 0.07f))
                val dp1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
                c.drawCircle(cx, cy - ic * 0.21f, ic * 0.045f, dp1)
                c.drawCircle(cx + ic * 0.18f, cy + ic * 0.10f, ic * 0.045f, dp1)
                c.drawCircle(cx - ic * 0.18f, cy + ic * 0.10f, ic * 0.045f, dp1)
            }
            "hdc" -> {
                val path = android.graphics.Path().apply {
                    moveTo(cx - ic * 0.36f, cy - ic * 0.10f)
                    lineTo(cx + ic * 0.03f, cy - ic * 0.10f)
                    lineTo(cx + ic * 0.32f, cy + ic * 0.22f)
                    lineTo(cx - ic * 0.36f, cy + ic * 0.22f)
                    close()
                }
                c.drawPath(path, strokePaint(ink, ic * 0.075f))
                val lp2 = linePaint(ink, ic * 0.085f)
                c.drawLine(cx + ic * 0.34f, cy - ic * 0.06f, cx + ic * 0.34f, cy + ic * 0.22f, lp2)
                c.drawLine(cx + ic * 0.24f, cy + ic * 0.12f, cx + ic * 0.34f, cy + ic * 0.22f, lp2)
                c.drawLine(cx + ic * 0.44f, cy + ic * 0.12f, cx + ic * 0.34f, cy + ic * 0.22f, lp2)
            }
            "rev" -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = kSp(11f)
                    typeface = tf(true)
                    color = ink
                    textAlign = Paint.Align.CENTER
                }
                val fm = p.fontMetrics
                c.drawText("R", cx - ic * 0.10f, cy - (fm.ascent + fm.descent) / 2f, p)
                c.drawLine(
                    cx + ic * 0.38f, cy - ic * 0.18f, cx + ic * 0.38f, cy + ic * 0.20f,
                    linePaint(ink, ic * 0.075f)
                )
            }
            "regen" -> {
                val arcR = ic * 0.34f
                val oval = RectF(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
                val ap = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = ink
                    style = Paint.Style.STROKE
                    strokeWidth = ic * 0.085f
                    strokeCap = Paint.Cap.ROUND
                }
                c.drawArc(oval, -80f, -250f, false, ap)
                val tri = android.graphics.Path().apply {
                    moveTo(cx + ic * 0.30f, cy - ic * 0.40f)
                    lineTo(cx + ic * 0.44f, cy - ic * 0.30f)
                    lineTo(cx + ic * 0.26f, cy - ic * 0.24f)
                    close()
                }
                c.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.FILL })
            }
        }
    }

    private fun strokePaint(color: Int, width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
    }

    private fun linePaint(color: Int, width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
    }

    private fun textPaint(sp: Float, color: Int, bold: Boolean, align: Paint.Align): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = kSp(sp)
            typeface = tf(bold)
            this.color = color
            textAlign = align
        }

    private fun drawTextLeft(c: Canvas, s: String, x: Float, baseline: Float, sp: Float, color: Int, bold: Boolean) =
        c.drawText(s, x, baseline, textPaint(sp, color, bold, Paint.Align.LEFT))

    private fun drawTextRight(c: Canvas, s: String, x: Float, baseline: Float, sp: Float, color: Int, bold: Boolean) =
        c.drawText(s, x, baseline, textPaint(sp, color, bold, Paint.Align.RIGHT))

    private fun drawTextCenter(c: Canvas, s: String, cx: Float, top: Float, sp: Float, color: Int, bold: Boolean) {
        val p = textPaint(sp, color, bold, Paint.Align.CENTER)
        c.drawText(s, cx, top - p.fontMetrics.ascent, p)
    }

    private companion object {
        const val BAR_W = 96f
        const val HEAD_SP = 9f
        const val LABEL_SP = 9f
        const val VALUE_SP = 11.5f
        const val CHIP_H = 22f
    }
}