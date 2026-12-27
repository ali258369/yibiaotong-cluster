package com.yibiaotong.cluster.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 五个分区：仪表 / 连接 / 数据 / 历史 / 设置 —— 液态玻璃底栏（窄屏）与侧栏（宽屏）共用这一份定义 */
internal enum class Dest(val label: String, val icon: ImageVector) {
    Dash("仪表", Icons.Filled.Home),
    Link("连接", NavIcons.Bluetooth),
    Data("数据", Icons.AutoMirrored.Filled.List),
    History("历史", NavIcons.History),
    Settings("设置", Icons.Filled.Settings)
}

/**
 * iOS 26 风「液态玻璃」浅色体系（主人 2026-12-24：底栏 + 其余四个页面都改成这种明亮玻璃，不要暗色）。
 *
 * 液态玻璃的三层观感，全部在 [glassFill] / [glassSheen] / [glassEdge] 里：
 *  1. 玻璃体：竖向上亮下略暗的半透明白渐变（上方光进来、玻璃沉下去）；
 *  2. 掠射光：左上到右下的一条斜向高光带（玻璃被光斜切过的感觉）；
 *  3. 透镜边：1dp 以上的亮边，上缘近纯白、两侧弱下去、下缘留一点反光 —— 「玻璃有厚度」全靠这一圈。
 * 底栏后面铺的是 [IosPageBackdrop]（浅色底 + 三团淡蓝/粉/紫光斑），玻璃透出底色、看起来才像真的在折射；
 * 没用 RenderEffect 模糊（minSdk 28，RenderEffect 要 API 31），靠渐变 + 亮边把质感做出来。
 */
internal object IosGlass {
    /** 选中项（iOS 系统蓝压一档，白底上够深） */
    val accent = Color(0xFF0A6BDF)
    /** 未选中图标 / 文字 */
    val ink2 = Color(0xFF455566)

    // 列表页底色：冷白 → 淡蓝
    val pageTop = Color(0xFFF4F8FE)
    val pageMid = Color(0xFFEAF1FB)
    val pageBottom = Color(0xFFD9E6F7)
    // 三团光斑（低透明，给玻璃透出颜色用）
    val blobBlue = Color(0x6678C6FF)
    val blobPink = Color(0x55FFB4CC)
    val blobViolet = Color(0x40988CFF)

    /** 玻璃体：半透明白，上亮下略沉 */
    val glassFill = Brush.verticalGradient(
        0f to Color(0xCFFFFFFF),
        0.45f to Color(0x9EFFFFFF),
        1f to Color(0xB3FFFFFF)
    )
    /** 掠射光：从左上到右下斜切一条亮带（默认起止点 = 绘制区左上→右下，随控件尺寸走） */
    val glassSheen = Brush.linearGradient(
        0.00f to Color(0x55FFFFFF),
        0.30f to Color(0x0AFFFFFF),
        0.62f to Color(0x00FFFFFF),
        0.86f to Color(0x1FFFFFFF),
        1.00f to Color(0x40FFFFFF)
    )
    /** 透镜边：上缘白、两侧淡、下缘一点反光 */
    val glassEdge = Brush.verticalGradient(
        0f to Color(0xF5FFFFFF),
        0.42f to Color(0x59FFFFFF),
        0.62f to Color(0x3DFFFFFF),
        1f to Color(0x99FFFFFF)
    )
    /** 选中胶囊：比栏体再亮一档，带一条很淡的蓝 */
    val pillFill = Brush.verticalGradient(
        0f to Color(0xF2FFFFFF),
        0.55f to Color(0xD6FFFFFF),
        1f to Color(0xB8FFFFFF)
    )
    val pillSheen = Brush.verticalGradient(
        0f to Color(0x260073E6),
        0.55f to Color(0x0A0073E6),
        1f to Color(0x000073E6)
    )
    val pillEdge = Brush.verticalGradient(
        0f to Color(0xFFFFFFFF),
        0.5f to Color(0x8CFFFFFF),
        1f to Color(0x66FFFFFF)
    )

    /** 玻璃投影：冷灰蓝，不用纯黑 */
    val shadowAmbient = Color(0x2B33517F)
    val shadowSpot = Color(0x333A5A8C)
}

/** 四个列表页（连接 / 数据 / 历史 / 设置）的浅色 Material 3 色板：主色 iOS 蓝，底浅字深 */
internal val IosLightScheme = lightColorScheme(
    primary = Color(0xFF0073E6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3E7FF),
    onPrimaryContainer = Color(0xFF063E7D),
    secondary = Color(0xFF5856D6),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE4E3FF),
    onSecondaryContainer = Color(0xFF27246B),
    tertiary = Color(0xFF00897B),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF2F6FC),
    onBackground = Color(0xFF0B1622),
    surface = Color(0xFFF7FAFF),
    onSurface = Color(0xFF0B1622),
    surfaceVariant = Color(0xFFE1E9F4),
    onSurfaceVariant = Color(0xFF4C5C6D),
    outline = Color(0xFF92A1B2),
    outlineVariant = Color(0xFFC2CEDB),
    error = Color(0xFFD7263D),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE0E4),
    onErrorContainer = Color(0xFF6B0B18)
)

/**
 * 列表页底图：冷白 → 淡蓝的竖渐变 + 三团很淡的蓝/粉/紫光斑。
 * 光斑不是装饰：玻璃栏/玻璃卡要透出点颜色才像「液态玻璃」，纯白底透出来是一片死白。
 */
@Composable
internal fun IosPageBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(
            Brush.verticalGradient(
                0f to IosGlass.pageTop, 0.55f to IosGlass.pageMid, 1f to IosGlass.pageBottom
            )
        )
        fun blob(c: Offset, r: Float, color: Color) {
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to color,
                    0.55f to color.copy(alpha = color.alpha * 0.5f),
                    1.0f to Color.Transparent,
                    center = c, radius = r
                ),
                radius = r, center = c
            )
        }
        blob(Offset(w * 0.05f, h * 0.02f), w * 0.95f, IosGlass.blobBlue)
        blob(Offset(w * 1.02f, h * 0.34f), w * 0.70f, IosGlass.blobPink)
        blob(Offset(w * 0.55f, h * 0.96f), w * 1.05f, IosGlass.blobViolet)
    }
}

/**
 * 底栏：一枚悬在屏幕下方的液态玻璃胶囊（不是通栏），5 个分区横排，选中项套一颗更亮的玻璃胶囊。
 * 尺寸上报用 [onSized]（仪表要按它避让）。
 */
@Composable
internal fun LiquidGlassBar(
    selected: Dest,
    onSelect: (Dest) -> Unit,
    modifier: Modifier = Modifier,
    onSized: (IntSize) -> Unit = {}
) {
    val capsule = RoundedCornerShape(percent = 50)
    MaterialTheme(colorScheme = IosLightScheme) {
        Box(
            modifier
                .height(70.dp)
                .onSizeChanged(onSized)
                .shadow(
                    elevation = 20.dp, shape = capsule, clip = false,
                    ambientColor = IosGlass.shadowAmbient, spotColor = IosGlass.shadowSpot
                )
                .clip(capsule)
                .background(IosGlass.glassFill)
                .background(IosGlass.glassSheen)
                .border(1.2.dp, IosGlass.glassEdge, capsule)
                .padding(horizontal = 8.dp, vertical = 7.dp)
        ) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Dest.entries.forEach { d ->
                    val on = d == selected
                    val pill = RoundedCornerShape(percent = 50)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(pill)
                            .then(
                                if (on) Modifier
                                    .background(IosGlass.pillFill)
                                    .background(IosGlass.pillSheen)
                                    .border(1.dp, IosGlass.pillEdge, pill)
                                else Modifier
                            )
                            .clickable { onSelect(d) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            d.icon, contentDescription = d.label,
                            tint = if (on) IosGlass.accent else IosGlass.ink2,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            d.label, fontSize = 10.5.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (on) IosGlass.accent else IosGlass.ink2,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** 宽屏（≥700dp 且横向）的侧栏：同一条液态玻璃，竖着摆 */
@Composable
internal fun LiquidGlassRail(
    selected: Dest,
    onSelect: (Dest) -> Unit,
    modifier: Modifier = Modifier,
    onSized: (IntSize) -> Unit = {}
) {
    val capsule = RoundedCornerShape(34.dp)
    MaterialTheme(colorScheme = IosLightScheme) {
        Box(
            modifier
                .width(78.dp)
                .onSizeChanged(onSized)
                .shadow(
                    elevation = 20.dp, shape = capsule, clip = false,
                    ambientColor = IosGlass.shadowAmbient, spotColor = IosGlass.shadowSpot
                )
                .clip(capsule)
                .background(IosGlass.glassFill)
                .background(IosGlass.glassSheen)
                .border(1.2.dp, IosGlass.glassEdge, capsule)
                .padding(horizontal = 7.dp, vertical = 10.dp)
        ) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Dest.entries.forEach { d ->
                    val on = d == selected
                    val pill = RoundedCornerShape(24.dp)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(pill)
                            .then(
                                if (on) Modifier
                                    .background(IosGlass.pillFill)
                                    .background(IosGlass.pillSheen)
                                    .border(1.dp, IosGlass.pillEdge, pill)
                                else Modifier
                            )
                            .clickable { onSelect(d) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            d.icon, contentDescription = d.label,
                            tint = if (on) IosGlass.accent else IosGlass.ink2,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            d.label, fontSize = 10.5.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (on) IosGlass.accent else IosGlass.ink2,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}