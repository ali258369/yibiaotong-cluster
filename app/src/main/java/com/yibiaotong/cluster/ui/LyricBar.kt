package com.yibiaotong.cluster.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextMeasurer
import com.yibiaotong.cluster.ui.theme.ClusterSkin
import com.yibiaotong.cluster.ui.theme.SkinOrig
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.yibiaotong.cluster.core.layout.DashFrame
import com.yibiaotong.cluster.data.lyrics.Lrc
import com.yibiaotong.cluster.data.lyrics.LyricsController

/**
 * 歌词条（对齐 1.0 的 `#stage > .o-lyr`）：
 * **只显示正在唱的那一句**，整行居中、占满歌词区宽度；这一句做卡拉OK（已唱部分实白、未唱半透明白），
 * 唱完自然换下一句（alpha93 起去掉「当前句 + 下一句并排」——主人要的就是只留当前句）。
 * 没有底托胶囊（1.0 是纯文字 + 双重投影）。
 * 无歌 / 无歌词 / 未授权时只显示一行真实状态文字，不做假动画。
 */
fun DrawScope.drawLyricBar(
    f: DashFrame,
    st: LyricsController.State?,
    m: TextMeasurer,
    d: Float,
    /** 皮肤：亮底反色时歌词也要转深字（默认沿用原始皮肤） */
    skin: ClusterSkin = SkinOrig
) {
    if (!f.boxes.containsKey("lyric")) return
    val b = f.boxes.getValue("lyric")
    val enabled = st?.enabled == true
    if (!enabled) return

    // 字号单位是画布像素：f.sp 是布局给的 dp，乘以 density 得 px，再 toSp() 交给 TextMeasurer
    val sizePx = f.sp("lyric") * d
    // 暗底：白字 + 黑投影；亮底：深字 + 白光晕（跟 skin 走，不再写死白色）
    // 点亮 = 不透明度拉满；未唱 = 压在 32%。没有任何扫光/辉光叠加，纯靠明度差。
    val sungColor = skin.textMain
    val unsungColor = skin.textMain.copy(alpha = 0.32f)
    // 下一句点亮后的颜色：比当前句稍收敛一点，但明显亮起来

    // 只留一层「硬」暗影：blurRadius = 0，不上模糊。
    // 之前 blurRadius = 6dp 在亮背景（照片/封面）上就是一圈光晕，主人要的就是「不要光效，字亮起来就行」，
    // 所以这里去掉发光，只保留 1.2dp 的实心暗边保证照片背景上看得清。
    fun mkShadow(style: TextStyle) = style.copy(
        shadow = androidx.compose.ui.graphics.Shadow(
            color = skin.shadow.copy(alpha = skin.shadow.alpha * 0.9f),
            offset = Offset(0f, 1.2f * d), blurRadius = 0f
        )
    )

    // ---- 卡拉OK 进度改成「逐帧插值」----
    // 之前进度来自 LyricsController 每 400ms 轮询一次的结果，于是擦亮位置每 400ms 跳一格（看着就是低帧率）。
    // 现在轮询只负责校准锚点（posMs + 读到它的 elapsedRealtime），这里按当前帧时间自己往前推，
    // 画布本来就是每帧重绘（withFrameMillis），所以擦亮是跟着屏幕刷新率走的。
    val lines = st?.lines ?: emptyList()
    val live = st != null && st.playing && st.anchorElapsed > 0L && lines.isNotEmpty()
    val posMs = if (live) {
        // 超前量夹在 0~1.2s：轮询 500ms 一次校准，1.2s 足够覆盖抖动；
        // 万一某些播放器的 MediaSession position 卡住不更新，最多超前 1.2 秒，不会提前跳到下一句。
        val s0 = st!!
        s0.posMs + (android.os.SystemClock.elapsedRealtime() - s0.anchorElapsed).coerceIn(0L, 1200L)
    } else st?.posMs ?: 0L
    val hitIdx = if (live) Lrc.indexAt(lines, posMs) else (st?.index ?: -1)
    // 只显示「正在唱的那一句」：整条宽给它，唱完这一句自然换成下一句（不再并排预告下一句）。
    val karaoke = when {
        hitIdx < 0 -> 0f
        live -> Lrc.progress(lines, hitIdx, posMs)
        else -> st?.progress ?: 0f
    }

    val cur: String?
    val stateLine: String?
    when {
        st == null -> return
        st.status == LyricsController.Status.NoPermission -> { cur = null; stateLine = "歌词未授权 · 设置 › 歌词" }
        // 没在放歌就整块不画（主人要求：不要出现「未在播放」这种占位文字）
        st.status == LyricsController.Status.Idle -> return
        st.status == LyricsController.Status.Searching -> { cur = null; stateLine = (st.title ?: "") + " · 正在找歌词" }
        st.status == LyricsController.Status.NoLyric -> { cur = null; stateLine = (st.title ?: "") + " · 无同步歌词" }
        hitIdx < 0 -> {
            val t = st.title ?: ""
            cur = null
            stateLine = if (t.isBlank()) "♪ 前奏" else "♪ " + t + (st.artist?.takeIf { a -> a.isNotBlank() }?.let { " - $it" } ?: "")
        }
        else -> {
            cur = lines.getOrNull(hitIdx)?.text
            stateLine = null
        }
    }

    val maxW = b.w * d
    val dimColor = skin.textMain.copy(alpha = 0.42f)
    if (stateLine != null) {
        if (stateLine.isBlank()) return
        val laid = m.measure(
            text = stateLine,
            style = mkShadow(TextStyle(fontSize = sizePx.toSp(), fontWeight = FontWeight.SemiBold, color = dimColor)),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxW.toInt().coerceAtLeast(1))
        )
        drawText(laid, topLeft = Offset(b.cx * d - laid.size.width / 2f, b.cy * d - laid.size.height / 2f))
        return
    }
    if (cur.isNullOrBlank()) return

    // 当前句已唱/未唱两层同文，用 clipRect 擦出卡拉OK（一行，居中，占满整个歌词区宽度）
    val styleCur = mkShadow(TextStyle(fontSize = sizePx.toSp(), fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp))
    val cw = maxW.toInt().coerceAtLeast(1)
    val wCur = m.measure(
        text = cur, style = styleCur.copy(color = unsungColor), maxLines = 1, softWrap = false,
        overflow = TextOverflow.Ellipsis,
        constraints = androidx.compose.ui.unit.Constraints(maxWidth = cw)
    )
    val startX = b.cx * d - wCur.size.width / 2f
    val baseline = b.cy * d - wCur.size.height / 2f + wCur.firstBaseline

    // 未唱底字（半透明白/深字）
    drawText(wCur, topLeft = Offset(startX, baseline - wCur.firstBaseline))
    // 已唱：按这一句自己的进度从左往右点亮（实色），不加任何扫光/高光条
    if (karaoke > 0.001f) {
        val hot = m.measure(
            text = cur, style = styleCur.copy(color = sungColor), maxLines = 1, softWrap = false,
            overflow = TextOverflow.Ellipsis,
            constraints = androidx.compose.ui.unit.Constraints(maxWidth = cw)
        )
        val cut = startX + wCur.size.width * karaoke.coerceIn(0f, 1f)
        clipRect(left = startX - 2f * d, right = cut) {
            drawText(hot, topLeft = Offset(startX, baseline - hot.firstBaseline))
        }
    }
}
