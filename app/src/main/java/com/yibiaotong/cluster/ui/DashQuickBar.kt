package com.yibiaotong.cluster.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yibiaotong.cluster.ui.theme.ThemeMode

/**
 * 仪表面板右下角的快捷开关（主人 2026-12-23 要求）：
 * 主题（明暗）/ 天气特效 / 音乐背景 / 歌词条 / 加速光效 —— 五个最常用的外观开关，
 * 从设置里搬到仪表页：**左边一行小字 + 右边一颗圆形小图标**，和 Dock 栏同一套显隐
 * （点屏幕出现、再点收起，跟着淡出下移）。
 *
 * 配色按主人第二次要求改成**灰白色系、简约**：不再用绿/琥珀当强调色，
 * 状态只靠「圆底是灰白实心还是深底 + 图标是墨色还是灰」区分，一眼能看出开关状态又不抢仪表的色。
 * 圆底一律**不透明**：月牙是「画满一个圆，再用圆底色的圆咬掉一块」，底色半透明就会露出两层。
 *
 * 为什么图标识是自绘（Compose Canvas 而不是图标字体）：工程只带 material-icons-core，
 * 太阳/月亮/云/黑胶/字幕/闪电都不在里面；自绘既不加依赖，也不会因为缺字形变成豆腐块。
 */

/** 五个开关的图标种类 */
private enum class Orb { THEME, WEATHER, COVER, LYRIC, ACCFX }

/** 灰白色系（不透明，见文件头注释） */
private val OrbBgOn = Color(0xFFF2F5F7)     // 开：灰白实心
private val OrbInkOn = Color(0xFF0B1620)    // 开：墨色图标
private val OrbBgOff = Color(0xFF121820)    // 关：深底
private val OrbInkOff = Color(0xFF8494A3)   // 关：灰图标
private val OrbRingOff = Color(0x26FFFFFF)
private val OrbBgTheme = Color(0xFF1A2129)  // 主题是三态循环，不当开关看，用中性底
private val OrbInkTheme = Color(0xFFF2F7FA)
private val OrbRingTheme = Color(0x33FFFFFF)

/** 整条胶囊的底（压住仪表内容，保证小字在任何壁纸上都读得清） */
private val BarBg = Color(0xC40A0F14)

/**
 * 竖排五颗。
 * @param onTheme 点主题：自动 → 亮色 → 暗色 → 自动
 */
@Composable
internal fun DashQuickBar(
    themeMode: String,
    weatherFx: Boolean,
    coverBg: Boolean,
    lyricOn: Boolean,
    accFxOn: Boolean,
    onTheme: () -> Unit,
    onWeather: () -> Unit,
    onCoverBg: () -> Unit,
    onLyric: () -> Unit,
    onAccFx: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.End
    ) {
        QuickOrb(
            Orb.THEME, label = "主题 " + when (themeMode) {
                ThemeMode.DAY -> "亮色"
                ThemeMode.NIGHT -> "暗色"
                else -> "自动"
            }, on = false, themeMode = themeMode, onClick = onTheme
        )
        QuickOrb(Orb.WEATHER, "天气特效", weatherFx, onClick = onWeather)
        QuickOrb(Orb.COVER, "音乐背景", coverBg, onClick = onCoverBg)
        QuickOrb(Orb.LYRIC, "歌词条", lyricOn, onClick = onLyric)
        QuickOrb(Orb.ACCFX, "加速光效", accFxOn, onClick = onAccFx)
    }
}

/**
 * 一颗：左小字 + 右圆钮（整颗是一枚胶囊，点哪里都算）。
 * @param on 开关状态；主题那颗不用这个值（三态循环，底色恒定）
 */
@Composable
private fun QuickOrb(
    orb: Orb,
    label: String,
    on: Boolean,
    themeMode: String = "",
    onClick: () -> Unit
) {
    val isTheme = orb == Orb.THEME
    val bg = when {
        isTheme -> OrbBgTheme
        on -> OrbBgOn
        else -> OrbBgOff
    }
    val ring = when {
        isTheme -> OrbRingTheme
        on -> Color.Transparent
        else -> OrbRingOff
    }
    val ink = when {
        isTheme -> OrbInkTheme
        on -> OrbInkOn
        else -> OrbInkOff
    }
    val labelInk = if (on) Color(0xFFF2F7FA) else Color(0xFF9AA8B5)
    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(BarBg)
            .clickable { onClick() }
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (isTheme) Color(0xFFF2F7FA) else labelInk,
            fontSize = 11.sp,
            modifier = Modifier.padding(end = 8.dp)
        )
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(bg)
                .border(1.dp, ring, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(18.dp)) { glyph(orb, ink, bg, themeMode) }
        }
    }
}

/** 图标绘制：坐标按 18dp 见方归一（画布尺寸即归一尺寸），改圆钮大小不用改这里 */
private fun DrawScope.glyph(orb: Orb, ink: Color, plate: Color, themeMode: String) {
    val w = size.width
    val cx = w / 2f
    val cy = size.height / 2f
    val u = w / 20f                     // 以 20 为参考单位的缩放
    val line = Stroke(width = 1.7f * u)
    when (orb) {
        Orb.THEME -> when (themeMode) {
            ThemeMode.DAY -> {
                // 亮色：实心太阳 + 八道光芒
                drawCircle(ink, radius = 4.2f * u, center = Offset(cx, cy))
                for (i in 0 until 8) {
                    val a = Math.toRadians((i * 45).toDouble())
                    val c = kotlin.math.cos(a).toFloat()
                    val s = kotlin.math.sin(a).toFloat()
                    drawLine(
                        ink,
                        Offset(cx + 6.3f * u * c, cy + 6.3f * u * s),
                        Offset(cx + 9.0f * u * c, cy + 9.0f * u * s),
                        strokeWidth = 1.4f * u
                    )
                }
            }
            ThemeMode.NIGHT -> {
                // 暗色：月牙（画满一个圆，再用**圆底色**的圆咬掉一块）
                drawCircle(ink, radius = 7.0f * u, center = Offset(cx - 1.4f * u, cy))
                drawCircle(plate, radius = 5.9f * u, center = Offset(cx + 3.4f * u, cy - 2.4f * u))
            }
            else -> {
                // 自动：左空右实的半盘（昼夜各一半）
                drawCircle(ink, radius = 7.0f * u, center = Offset(cx, cy))
                drawRect(plate, topLeft = Offset(cx - 7.6f * u, cy - 7.6f * u), size = Size(7.6f * u, 15.2f * u))
                drawCircle(ink, radius = 7.0f * u, center = Offset(cx, cy), style = line)
            }
        }
        Orb.WEATHER -> {
            // 云：三个圆 + 一条圆角底边（并集就是一朵云）
            val cy2 = cy + 1.2f * u
            drawCircle(ink, radius = 4.4f * u, center = Offset(cx - 3.2f * u, cy2 + 1.2f * u))
            drawCircle(ink, radius = 5.4f * u, center = Offset(cx + 0.4f * u, cy2 - 0.6f * u))
            drawCircle(ink, radius = 4.0f * u, center = Offset(cx + 4.6f * u, cy2 + 1.6f * u))
            drawRoundRect(
                ink,
                topLeft = Offset(cx - 7.4f * u, cy2 + 1.0f * u),
                size = Size(14.6f * u, 4.2f * u),
                cornerRadius = CornerRadius(2.1f * u, 2.1f * u)
            )
        }
        Orb.COVER -> {
            // 黑胶：实心盘 + 一圈留白 + 中心小点
            drawCircle(ink, radius = 7.4f * u, center = Offset(cx, cy))
            drawCircle(plate, radius = 2.6f * u, center = Offset(cx, cy))
            drawCircle(ink, radius = 1.0f * u, center = Offset(cx, cy))
        }
        Orb.LYRIC -> {
            // 字幕框：圆角矩形描边 + 两行字（长短各一行）
            drawRoundRect(
                ink,
                topLeft = Offset(cx - 8.2f * u, cy - 5.6f * u),
                size = Size(16.4f * u, 11.2f * u),
                cornerRadius = CornerRadius(2.4f * u, 2.4f * u),
                style = line
            )
            drawLine(
                ink, Offset(cx - 5.4f * u, cy - 1.2f * u), Offset(cx + 1.6f * u, cy - 1.2f * u),
                strokeWidth = 1.5f * u, cap = StrokeCap.Round
            )
            drawLine(
                ink, Offset(cx - 5.4f * u, cy + 2.4f * u), Offset(cx + 5.0f * u, cy + 2.4f * u),
                strokeWidth = 1.5f * u, cap = StrokeCap.Round
            )
        }
        Orb.ACCFX -> {
            // 闪电：六点闭合折线，全直线段，缩到 18dp 也不糊
            val p = Path().apply {
                moveTo(cx + 1.4f * u, cy - 8.2f * u)
                lineTo(cx - 5.4f * u, cy + 1.2f * u)
                lineTo(cx - 0.6f * u, cy + 1.2f * u)
                lineTo(cx - 1.8f * u, cy + 8.2f * u)
                lineTo(cx + 5.6f * u, cy - 1.6f * u)
                lineTo(cx + 0.5f * u, cy - 1.6f * u)
                close()
            }
            drawPath(p, ink)
        }
    }
}

/** 主题循环：自动 → 亮色 → 暗色 → 自动（手动选亮/暗就是固定住，再点一下回到自动） */
internal fun cycleTheme(cur: String): String = when (cur) {
    ThemeMode.AUTO -> ThemeMode.DAY
    ThemeMode.DAY -> ThemeMode.NIGHT
    else -> ThemeMode.AUTO
}
