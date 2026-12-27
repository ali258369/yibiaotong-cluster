package com.yibiaotong.cluster.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * 系统异形屏（圆角 / 刘海 / 挖孔 / 摄像头上方空位）**四边各自的**安全区，单位 dp。
 *
 * 主人 2026-12-24 的要求：
 *  「异形屏适配直接读取系统的异形屏文件，所有以后的仪表盘开发都要照顾到异形屏自适应」
 *
 * 所以这里只做一件事：**把系统给的 displayCutout 原样读出来，四边分开**。
 *  · 数据源是 `Window.rootWindowInsets.displayCutout` 的 `safeInsetLeft/Top/Right/Bottom`
 *    —— 这就是系统「异形屏文件」（厂商在 framework/overlay 里配的 cutout 路径）算出来的结果；
 *  · **四边分开记**：以前为了省事取「左右较大值 / 上下较大值」再对称加边距，
 *    车机常常只报一边，结果整幅画面被顶歪；现在左边不吃右边的量；
 *  · 只在 API 28（Android 9）及以上有值，更低版本一律 0；
 *  · 每 1.5 秒重读一次（旋转、进/出全屏、车机切换显示区域都会变，不需要重启 App）。
 *
 * 新做仪表/页面时：把 `rememberCutoutInsets()` 拿到的值加进四边内边距即可（见 MagiDashScreen / DashboardScreen）。
 */
data class CutoutInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f
) {
    val any: Boolean get() = left > 0.01f || top > 0.01f || right > 0.01f || bottom > 0.01f

    /** 一段时间内四边都取较大值（用于「多帧取最大」，避免首帧读到 0 就再也不更新） */
    fun maxWith(o: CutoutInsets) = CutoutInsets(
        left = maxOf(left, o.left), top = maxOf(top, o.top),
        right = maxOf(right, o.right), bottom = maxOf(bottom, o.bottom)
    )

    companion object { val NONE = CutoutInsets() }
}

/** 读系统异形屏安全区（dp）。窗口 insets 没准备好时返回 0，稍后自动重读。 */
@Composable
fun rememberCutoutInsets(): CutoutInsets {
    val view = LocalView.current
    val den = LocalDensity.current.density.coerceAtLeast(0.1f)
    val insets by produceState(initialValue = CutoutInsets.NONE, view, den) {
        while (true) {
            value = readCutout(view, den)
            delay(1_500)
        }
    }
    return insets
}

private fun readCutout(view: android.view.View, den: Float): CutoutInsets {
    return try {
        if (android.os.Build.VERSION.SDK_INT < 28) return CutoutInsets.NONE
        val c = view.rootWindowInsets?.displayCutout ?: return CutoutInsets.NONE
        CutoutInsets(
            left = (c.safeInsetLeft / den).coerceAtLeast(0f),
            top = (c.safeInsetTop / den).coerceAtLeast(0f),
            right = (c.safeInsetRight / den).coerceAtLeast(0f),
            bottom = (c.safeInsetBottom / den).coerceAtLeast(0f)
        )
    } catch (t: Throwable) {
        CutoutInsets.NONE
    }
}
/**
 * 支持**负值**的「内边距」：Compose 自带的 Modifier.padding 不允许负数（会直接抛异常），
 * 而布局设置里的边距滑块允许负值（负 = 把内容往外扩 / 抵消挖孔多出来的边 / 伸到屏幕边甚至被窗口裁掉一点）。
 * 做法：按 (max - l - r) 给子节点量尺，再把它放在 (l, t) 处 —— l 为负就是往左上多伸出去 |l| dp。
 */
fun Modifier.insetPad(
    start: Dp = 0.dp,
    top: Dp = 0.dp,
    end: Dp = 0.dp,
    bottom: Dp = 0.dp
): Modifier = this.then(
    Modifier.layout { measurable, constraints ->
        val l = start.roundToPx()
        val t = top.roundToPx()
        val r = end.roundToPx()
        val b = bottom.roundToPx()
        val cw = if (constraints.hasBoundedWidth) (constraints.maxWidth - l - r).coerceAtLeast(0)
        else constraints.maxWidth
        val ch = if (constraints.hasBoundedHeight) (constraints.maxHeight - t - b).coerceAtLeast(0)
        else constraints.maxHeight
        val child = measurable.measure(
            Constraints(minWidth = 0, maxWidth = cw, minHeight = 0, maxHeight = ch)
        )
        val w = (child.width + l + r).coerceAtLeast(0)
        val h = (child.height + t + b).coerceAtLeast(0)
        layout(w.coerceIn(constraints.minWidth, constraints.maxWidth), h.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            child.place(l, t)
        }
    }
)
