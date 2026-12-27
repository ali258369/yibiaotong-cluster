package com.yibiaotong.cluster.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 「仪表以外」四个页面（连接 / 数据 / 历史 / 设置）共用的一套视觉件。
 *
 * 2026-12-24 起整体改成 **iOS 风浅色液态玻璃**（主人：底栏 + 其他页面都换这种明亮玻璃，不要暗色）：
 *  - 背景：浅冷白 → 淡蓝竖渐变 + 三团淡蓝/粉/紫光斑（IosPageBackdrop）；
 *  - 卡片：半透明白玻璃（上亮下略沉）+ 1dp 白高光边 + 22dp 大圆角 + 冷灰蓝轻投影（不是纯黑）；
 *  - 字：深墨三级（#0C1723 / #3D4C5B / #5D6D7E），强调一律走 MaterialTheme 的 iOS 蓝 #0073E6；
 *  - 小按钮：主按钮蓝底白字；次按钮白玻璃 + 白边 + 深蓝字。
 * 所有玻璃/填充/描边/文字色都收在 [PageSkin] 里，页面代码只引用 token，不再写死白透明
 * （白透明压在亮底上等于什么都没有）。
 */
internal object PageSkin {
    val cardShape = RoundedCornerShape(22.dp)
    /** 玻璃卡底：上亮下略沉的半透明白 */
    val cardBrush: Brush = Brush.verticalGradient(listOf(Color(0xC8FFFFFF), Color(0x8CFFFFFF)))
    /** 白高光边（上缘更亮） */
    val cardStroke = Color(0xCCFFFFFF)
    /** 卡片投影：冷灰蓝，轻 */
    val shadowAmbient = Color(0x1F33517F)
    val shadowSpot = Color(0x263A5A8C)

    /** 说明文字 / 次要标签 */
    val dim = Color(0xFF5D6D7E)
    /** 行标签（比 dim 深一档，压在白卡上要读得清） */
    val dimSoft = Color(0xFF3D4C5B)
    /** 数值 */
    val value = Color(0xFF0C1723)
    /** 次按钮 / 返回箭头字色：深蓝 */
    val btnText = Color(0xFF15529B)

    /** 状态点：熄灭 / 点亮 */
    val dotOff = Color(0xFFB4C0CD)
    val dotOn = Color(0xFF16A34A)

    /** 分隔线：深墨 8%（亮底上不能用白线） */
    val hair = Color(0x14000000)
    /** 卡内小块填充（原先的 0x0DFFFFFF / 0x10FFFFFF 白透明在亮底上全失效） */
    val fill = Color(0x66FFFFFF)
    val fillSoft = Color(0x40FFFFFF)
    /** 卡内小块的描边（白色高光） */
    val strokeSoft = Color(0x99FFFFFF)
    val strokeStrong = Color(0xCCFFFFFF)
    /** 选中态淡蓝底 */
    val tintSoft = Color(0x1F0073E6)
}

/** 页面大标题：深墨超粗 + 小灰副标题 */
@Composable
internal fun PageHead(title: String, sub: String? = null, titleSp: Int = 30) {
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
        Text(
            title, fontSize = titleSp.sp, fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface, lineHeight = (titleSp * 1.1f).sp
        )
        if (!sub.isNullOrBlank()) {
            Spacer(Modifier.width(12.dp))
            Text(
                sub, fontSize = 12.sp, color = PageSkin.dim,
                modifier = Modifier.padding(bottom = 3.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 液态玻璃卡：白玻璃渐变 + 白高光边 + 22dp 圆角 + 冷灰蓝轻投影 */
@Composable
internal fun GCard(
    modifier: Modifier = Modifier,
    padH: Dp = 18.dp,
    padV: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier.fillMaxWidth()
            .shadow(
                10.dp, PageSkin.cardShape, clip = false,
                ambientColor = PageSkin.shadowAmbient, spotColor = PageSkin.shadowSpot
            )
            .clip(PageSkin.cardShape)
            .background(PageSkin.cardBrush)
            .border(1.dp, PageSkin.cardStroke, PageSkin.cardShape)
            .padding(horizontal = padH, vertical = padV),
        content = content
    )
}

/** 次按钮：白玻璃 + 白边 + 深蓝字；primary 用 iOS 蓝填充 + 白字 */
@Composable
internal fun MiniBtn(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    fontSize: Int = 13,
    height: Dp = 42.dp,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val priBg = MaterialTheme.colorScheme.primary
    val bg = when {
        !enabled -> Color(0x40FFFFFF)
        primary -> priBg
        else -> Color(0x99FFFFFF)
    }
    val fg = when {
        !enabled -> Color(0x66101C28)
        primary -> Color(0xFFFFFFFF)
        else -> PageSkin.btnText
    }
    val edge = when {
        primary && enabled -> Color.Transparent
        else -> PageSkin.strokeStrong
    }
    Box(
        modifier
            .height(height)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, edge, shape)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = fontSize.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

/** 状态圆点：9dp（亮 = 绿） */
@Composable
internal fun StatusDot(color: Color, on: Boolean) {
    Box(
        Modifier.size(10.dp).clip(CircleShape)
            .background(if (on) color else PageSkin.dotOff)
    )
}

/** 标签 + 值，底 1px 分隔线 */
@Composable
internal fun DRow(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 13.sp, color = PageSkin.dimSoft, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(
                value, fontSize = 14.sp, color = PageSkin.value, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(PageSkin.hair))
    }
}

/** 小标签 + 大数值 + 单位 */
@Composable
internal fun DataTile(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .shadow(
                8.dp, PageSkin.cardShape, clip = false,
                ambientColor = PageSkin.shadowAmbient, spotColor = PageSkin.shadowSpot
            )
            .clip(PageSkin.cardShape)
            .background(PageSkin.cardBrush)
            .border(1.dp, PageSkin.cardStroke, PageSkin.cardShape)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Text(label, fontSize = 12.sp, color = PageSkin.dim)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold,
                color = PageSkin.value, maxLines = 1
            )
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(3.dp))
                Text(unit, fontSize = 12.sp, color = PageSkin.dim, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
    }
}