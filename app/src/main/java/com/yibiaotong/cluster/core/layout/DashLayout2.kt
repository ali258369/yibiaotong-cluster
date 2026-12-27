package com.yibiaotong.cluster.core.layout


import kotlin.math.min

/**
 * 布局 2（M3）自己的几何求解器——**不复用布局 1 的任何卡片切分**。
 *
 * 布局 1 是九号风的「三列卡片堆叠」：左三卡等分 / 中环 / 右两卡。
 * 布局 2 换成**单主视觉 + 数据面板**结构，信息层级完全不同：
 *
 * 横屏（设计稿 1568×720）
 * ```
 * ┌ 顶部状态条（一条线，不是卡片）──────────────────────────────┐
 * │ 21:12 星期三 │ 本次 12.3 │ 续航 84 │        22℃ 晴  ○BMS ○CTRL ○GPS │
 * ├──────────────┬────────────────────────────┬──────────────┤
 * │              │                            │  SOC（竖条）  │
 * │   速度环      │   功率 / 电气 面板          ├──────────────┤
 * │  （大圆）     │  （功率大字 + 四行读数）     │  单体电压     │
 * │  转速/折算    │                            │              │
 * ├──────────────┴────────────────────────────┴──────────────┤
 * │ 七格功能 + 两侧脚注                                        │
 * └──────────────────────────────────────────────────────────┘
 * ```
 *
 * 竖屏（设计稿 720×1568）
 * ```
 * 顶部状态条（两行：时间/天气 + 本次/续航 + 三个药丸）
 * 速度环（居中大圆）
 * 功率 / 电气 面板
 * SOC 面板（横条）
 * 单体电压
 * 七格功能 + 脚注
 * ```
 *
 * 规则与布局 1 相同：所有尺寸由基准单位 u 等比推导，任何分辨率都不越界、不重叠。
 */
object DashLayout2 {

    private const val MIN_TEXT_SP = 9f

    /**
     * 与布局 1 同一套规则：**用户字号缩放只作用于文字，绝不参与几何**。
     * （alpha49 把 scale 误乘进了 u，字号 150% 的机器上整张版面等比放大，
     *  环压住功率卡、四行读数被挤成一坨——就是真机截图里那堆错位。）
     */
    fun solve(w: Float, h: Float, scale: Float): DashFrame {
        val s = DashLayout.clampScale(scale)
        return if (h > w) portraitLayout(w, h, s) else landscapeLayout(w, h, s)
    }

    // ------------------------------------------------------------------ 横屏

    private fun landscapeLayout(w: Float, h: Float, s: Float): DashFrame {
        val u = min(w / 1568f, h / 720f)
        val padX = 16f * u
        val padT = 10f * u
        val padB = 10f * u
        val innerW = w - padX * 2f

        val boxes = LinkedHashMap<String, Box>()
        val texts = LinkedHashMap<String, TextBox>()

        // ---- 顶部状态条：一条通栏，靠一条 1px 分隔线和主体分开（不用卡片） ----
        val hdrH = 74f * u
        boxes["hdr"] = Box(padX, padT, innerW, hdrH)
        val clockW = (232f * u).coerceAtMost(innerW * 0.24f)
        boxes["hdr.clock"] = Box(padX, padT, clockW, hdrH)
        // 中间两格：本次 / 续航
        val midW = (300f * u).coerceAtMost(innerW * 0.30f)
        val midX = padX + innerW / 2f - midW / 2f
        val halfW = midW / 2f
        boxes["hdr.trip"] = Box(midX, padT, halfW, hdrH)
        boxes["hdr.range"] = Box(midX + halfW, padT, halfW, hdrH)
        // 右侧：三个连接药丸贴右，天气在它们左边
        val chipH = 30f * u
        val chipGap = 7f * u
        val chipW = (96f * u).coerceAtMost(innerW * 0.10f)
        val chipsW = chipW * 3f + chipGap * 2f
        val chipX = padX + innerW - chipsW
        val chipY = padT + (hdrH - chipH) / 2f
        boxes["chip.bms"] = Box(chipX, chipY, chipW, chipH)
        boxes["chip.ctrl"] = Box(chipX + chipW + chipGap, chipY, chipW, chipH)
        boxes["chip.gps"] = Box(chipX + 2f * (chipW + chipGap), chipY, chipW, chipH)
        boxes["hdr.weather"] = Box(chipX - (120f * u) - 10f * u, padT, 120f * u, hdrH)

        texts["hdr.time"] = TextBox("hdr.time", TextRole.Value, (40f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.sub"] = TextBox("hdr.sub", TextRole.Tiny, (13f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.trip"] = TextBox("hdr.trip", TextRole.Value, (28f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.range"] = TextBox("hdr.range", TextRole.Value, (28f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.weather"] = TextBox("hdr.weather", TextRole.Value, (28f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.caption"] = TextBox("hdr.caption", TextRole.Tiny, (13f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["chip"] = TextBox("chip", TextRole.Chip, (12.5f * u).coerceAtLeast(MIN_TEXT_SP))

        // ---- 底部：七格功能 + 脚注（一条带，不是卡片） ----
        val footH = 44f * u
        val funcSide = (54f * u).coerceAtLeast(26f)
        val funcGap = 9f * u
        val funcW = funcSide * 7f + funcGap * 6f
        val footY = h - padB - footH
        boxes["foot"] = Box(padX, footY, innerW, footH)
        boxes["func"] = Box(padX + innerW / 2f - funcW / 2f, footY - 8f * u - funcSide, funcW, funcSide)
        texts["foot"] = TextBox("foot", TextRole.Label, (15f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["foot.lab"] = TextBox("foot.lab", TextRole.Label, (11.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["foot.val"] = TextBox("foot.val", TextRole.Value, (17f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["func"] = TextBox("func", TextRole.Tiny, (13f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["func.val"] = TextBox("func.val", TextRole.Value, (17f * u).coerceAtLeast(MIN_TEXT_SP))

        // ---- 主体三块：速度环 / 功率电气面板 / 右列（SOC + 单体） ----
        val bodyTop = padT + hdrH + 12f * u
        val bodyBottom = footY - 8f * u - funcSide - 20f * u
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(120f)
        val colGap = 18f * u

        val rightW = (innerW * 0.255f).coerceAtMost(430f * u)
        val lyricH = 30f * u
        val ringReserve = lyricH + 6f * u
        val ringMaxD = min(bodyH - ringReserve, innerW * 0.36f)
        val ringD = ringMaxD.coerceAtLeast(120f)
        val ringX = padX
        val ringY = bodyTop + ((bodyH - ringD - ringReserve) / 2f).coerceAtLeast(0f)
        boxes["ring"] = Box(ringX, ringY, ringD, ringD)
        texts["speed"] = TextBox("speed", TextRole.Speed, (ringD * 0.50f).coerceAtLeast(28f))
        texts["unit"] = TextBox("unit", TextRole.Unit, (ringD * 0.070f).coerceAtLeast(MIN_TEXT_SP))
        texts["gps"] = TextBox("gps", TextRole.Tiny, (ringD * 0.045f).coerceAtLeast(MIN_TEXT_SP))

        val powerX = ringX + ringD + colGap
        val powerW = (padX + innerW - rightW - colGap - powerX).coerceAtLeast(160f * u)
        boxes["card.power"] = Box(powerX, bodyTop, powerW, bodyH)

        val rightX = padX + innerW - rightW
        val socH = (bodyH * 0.52f).coerceAtLeast(96f * u)
        boxes["card.soc"] = Box(rightX, bodyTop, rightW, socH)
        boxes["card.batt"] = Box(rightX, bodyTop + socH + colGap, rightW,
            (bodyH - socH - colGap).coerceAtLeast(70f * u))

        texts["card.title"] = TextBox("card.title", TextRole.Label, (15f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.note"] = TextBox("card.note", TextRole.Tiny, (12.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.big"] = TextBox("card.big", TextRole.Value, (86f * u).coerceAtLeast(24f))
        texts["card.kv"] = TextBox("card.kv", TextRole.Value, (26f * u).coerceAtLeast(12f))
        texts["card.key"] = TextBox("card.key", TextRole.Label, (14f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.delta"] = TextBox("card.delta", TextRole.Value, (24f * u).coerceAtLeast(11f))
        texts["soc.big"] = TextBox("soc.big", TextRole.Value, (96f * u).coerceAtLeast(26f))
        texts["soc.tiny"] = TextBox("soc.tiny", TextRole.Tiny, (13.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["cell.small"] = TextBox("cell.small", TextRole.Value, (16f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["lyric"] = TextBox("lyric", TextRole.Label, (22f * u).coerceAtLeast(MIN_TEXT_SP))

        // 环下两行：转速/折算 + 歌词（1.0 也是这么挂的，不放卡里、不压读数）
        boxes["lyric"] = Box(ringX, ringY + ringD + 4f * u, ringD, lyricH)

        return DashFrame(
            canvasW = w, canvasH = h,
            orientation = Orientation.LANDSCAPE, screenClass = ScreenClass.WIDE,
            boxes = boxes, texts = DashLayout.applyTypeScale(texts, s),
            ring = Ring(ringX + ringD / 2f, ringY + ringD / 2f, ringD / 2f, (ringD * 0.018f).coerceIn(2f, 12f)),
            corner = (20f * u).coerceIn(8f, 28f),
            gap = (10f * u).coerceIn(4f, 18f),
            scale = s, u = u
        )
    }

    // ------------------------------------------------------------------ 竖屏

    private fun portraitLayout(w: Float, h: Float, s: Float): DashFrame {
        val u = min(w / 720f, h / 1568f)
        val padX = 14f * u
        val padT = 10f * u
        val padB = 10f * u
        val innerW = w - padX * 2f

        val boxes = LinkedHashMap<String, Box>()
        val texts = LinkedHashMap<String, TextBox>()

        // ---- 顶部状态条：两行（时间/天气 → 本次/续航 → 三个药丸） ----
        val row1H = 54f * u
        val row2H = 46f * u
        val row3H = 30f * u
        val gapY = 6f * u
        val hdrH = row1H + row2H + row3H + gapY * 2f
        boxes["hdr"] = Box(padX, padT, innerW, hdrH)
        boxes["hdr.clock"] = Box(padX, padT, innerW * 0.55f, row1H)
        boxes["hdr.weather"] = Box(padX + innerW * 0.55f, padT, innerW * 0.45f, row1H)
        val row2Y = padT + row1H + gapY
        boxes["hdr.trip"] = Box(padX, row2Y, innerW / 2f, row2H)
        boxes["hdr.range"] = Box(padX + innerW / 2f, row2Y, innerW / 2f, row2H)
        val row3Y = row2Y + row2H + gapY
        val chipGap = 8f * u
        val chipW = (innerW - chipGap * 2f) / 3f
        boxes["chip.bms"] = Box(padX, row3Y, chipW, row3H)
        boxes["chip.ctrl"] = Box(padX + chipW + chipGap, row3Y, chipW, row3H)
        boxes["chip.gps"] = Box(padX + 2f * (chipW + chipGap), row3Y, chipW, row3H)

        texts["hdr.time"] = TextBox("hdr.time", TextRole.Value, (34f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.sub"] = TextBox("hdr.sub", TextRole.Tiny, (12.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.trip"] = TextBox("hdr.trip", TextRole.Value, (28f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.range"] = TextBox("hdr.range", TextRole.Value, (28f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.weather"] = TextBox("hdr.weather", TextRole.Value, (26f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["hdr.caption"] = TextBox("hdr.caption", TextRole.Tiny, (12f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["chip"] = TextBox("chip", TextRole.Chip, (12f * u).coerceAtLeast(MIN_TEXT_SP))

        // ---- 底部：七格 + 脚注 ----
        val footH = 40f * u
        val funcSide = (50f * u).coerceAtLeast(24f)
        val funcGap = 7f * u
        val funcW = funcSide * 7f + funcGap * 6f
        val footY = h - padB - footH
        boxes["foot"] = Box(padX, footY, innerW, footH)
        boxes["func"] = Box(padX + innerW / 2f - funcW / 2f, footY - 8f * u - funcSide, funcW, funcSide)
        texts["foot"] = TextBox("foot", TextRole.Label, (13f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["foot.lab"] = TextBox("foot.lab", TextRole.Label, (11f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["foot.val"] = TextBox("foot.val", TextRole.Value, (15f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["func"] = TextBox("func", TextRole.Tiny, (11f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["func.val"] = TextBox("func.val", TextRole.Value, (15f * u).coerceAtLeast(MIN_TEXT_SP))

        // ---- 中部：环 → 功率 → SOC → 单体（自上而下，环吃剩余高度） ----
        val gap = 9f * u
        val powerH = 300f * u
        val socH = 156f * u
        val battH = 210f * u
        val bodyTop = padT + hdrH + 8f * u
        val cardsBottom = footY - 8f * u - funcSide - gap
        val fixed = powerH + socH + battH + gap * 3f
        val ringLyricH = 26f * u
        val ringD = ((cardsBottom - bodyTop - fixed - ringLyricH - 14f * u))
            .coerceAtMost(innerW * 0.94f).coerceAtLeast(140f * u)
        val ringX = padX + (innerW - ringD) / 2f
        val ringY = bodyTop
        boxes["ring"] = Box(ringX, ringY, ringD, ringD)
        texts["speed"] = TextBox("speed", TextRole.Speed, (ringD * 0.50f).coerceAtLeast(28f))
        texts["unit"] = TextBox("unit", TextRole.Unit, (ringD * 0.072f).coerceAtLeast(MIN_TEXT_SP))
        texts["gps"] = TextBox("gps", TextRole.Tiny, (ringD * 0.046f).coerceAtLeast(MIN_TEXT_SP))
        boxes["lyric"] = Box(padX, ringY + ringD + 4f * u, innerW, ringLyricH)

        var y = ringY + ringD + ringLyricH + 14f * u
        boxes["card.power"] = Box(padX, y, innerW, powerH)
        y += powerH + gap
        boxes["card.soc"] = Box(padX, y, innerW, socH)
        y += socH + gap
        boxes["card.batt"] = Box(padX, y, innerW, (cardsBottom - y).coerceAtLeast(80f * u))

        texts["card.title"] = TextBox("card.title", TextRole.Label, (14.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.note"] = TextBox("card.note", TextRole.Tiny, (12f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.big"] = TextBox("card.big", TextRole.Value, (74f * u).coerceAtLeast(22f))
        texts["card.kv"] = TextBox("card.kv", TextRole.Value, (24f * u).coerceAtLeast(12f))
        texts["card.key"] = TextBox("card.key", TextRole.Label, (13.5f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["card.delta"] = TextBox("card.delta", TextRole.Value, (22f * u).coerceAtLeast(11f))
        texts["soc.big"] = TextBox("soc.big", TextRole.Value, (84f * u).coerceAtLeast(24f))
        texts["soc.tiny"] = TextBox("soc.tiny", TextRole.Tiny, (13f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["cell.small"] = TextBox("cell.small", TextRole.Value, (15f * u).coerceAtLeast(MIN_TEXT_SP))
        texts["lyric"] = TextBox("lyric", TextRole.Label, (20f * u).coerceAtLeast(MIN_TEXT_SP))

        return DashFrame(
            canvasW = w, canvasH = h,
            orientation = Orientation.PORTRAIT, screenClass = ScreenClass.PHONE,
            boxes = boxes, texts = DashLayout.applyTypeScale(texts, s),
            ring = Ring(ringX + ringD / 2f, ringY + ringD / 2f, ringD / 2f, (ringD * 0.018f).coerceIn(2f, 12f)),
            corner = (18f * u).coerceIn(8f, 26f),
            gap = gap.coerceIn(4f, 18f),
            scale = s, u = u
        )
    }

}
