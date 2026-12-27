package com.yibiaotong.cluster

import com.yibiaotong.cluster.core.layout.DashLayout
import com.yibiaotong.cluster.core.layout.Orientation
import com.yibiaotong.cluster.core.layout.ScreenClass
import com.yibiaotong.cluster.core.layout.ScreenPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 布局求解器的回归测试：穷举常见车机/平板/手机分辨率 × 全档缩放，
 * 逐条验证「不重叠、不出界、字号不塌、4:3 不出竖屏」。
 *
 * 这些断言就是「不同分辨率自动修正 UI 错位」的可执行定义：
 * 只要有人改动布局，这组测试会立刻指出哪种屏在哪种缩放下坏了。
 */
class DashLayoutTest {

    private val resolutions = listOf(
        // 名称, 宽dp, 高dp
        "车机 7寸 1024x600" to (1024f to 600f),
        "车机 7寸 1280x720" to (1280f to 720f),
        "车机 1568x720(设计稿)" to (1568f to 720f),
        "方屏 4:3 1024x768" to (1024f to 768f),
        "方屏 4:3 800x600" to (800f to 600f),
        "方屏 4:3 竖 768x1024" to (768f to 1024f),
        "方屏 4:3 竖 600x800" to (600f to 800f),
        "方屏 5:4 1280x1024" to (1280f to 1024f),
        "方屏 5:4 竖 1024x1280" to (1024f to 1280f),
        "宽屏 1920x1080" to (1920f to 1080f),
        "宽屏 2560x1600" to (2560f to 1600f),
        "平板竖 1600x2560" to (1600f to 2560f),
        "手机横 2340x1080" to (2340f to 1080f),
        "手机竖 1080x2340" to (1080f to 2340f),
        "手机竖 720x1280" to (720f to 1280f),
        "极小 640x480" to (640f to 480f),
        "极小 854x480" to (854f to 480f),
        "怪异 1200x900" to (1200f to 900f)
    )

    private val scales = listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.3f, 1.5f)

    @Test
    fun `所有分辨率与缩放组合都不出界`() {
        for ((name, wh) in resolutions) {
            for (s in scales) {
                val f = DashLayout.solve(wh.first, wh.second, s)
                for ((id, box) in f.boxes) {
                    assertTrue(
                        "$name @${s}x 的 $id 跑出画布: $box canvas=${f.canvasW}x${f.canvasH}",
                        box.inside(f.canvasW, f.canvasH, 1f)
                    )
                }
            }
        }
    }

    @Test
    fun `卡片之间不重叠`() {
        // 只校验「应该互不相交」的卡片类盒子
        val cardIds = listOf("card.power", "card.elec", "card.temp", "card.soc", "card.batt")
        for ((name, wh) in resolutions) {
            for (s in scales) {
                val f = DashLayout.solve(wh.first, wh.second, s)
                for (i in cardIds.indices) {
                    for (j in i + 1 until cardIds.size) {
                        val a = f.boxes[cardIds[i]] ?: continue
                        val b = f.boxes[cardIds[j]] ?: continue
                        assertTrue(
                            "$name @${s}x 的 ${cardIds[i]} 与 ${cardIds[j]} 重叠: $a / $b",
                            !a.overlaps(b)
                        )
                    }
                }
                // 码表环不能压到左右两列卡片
                val ring = f.boxes.getValue("ring")
                for (id in listOf("card.power", "card.elec", "card.temp", "card.soc", "card.batt")) {
                    val c = f.boxes[id] ?: continue
                    assertTrue("$name @${s}x 码表环压住了 $id", !ring.overlaps(c))
                }
                // 顶部信息条与码表环不重叠
                val hdr = f.boxes.getValue("hdr")
                assertTrue("$name @${s}x 顶栏压住码表环", !hdr.overlaps(ring))
                // 功能键与脚注不重叠
                val func = f.boxes.getValue("func")
                val foot = f.boxes.getValue("foot")
                assertTrue("$name @${s}x 功能键压住脚注", !func.overlaps(foot))
            }
        }
    }

    @Test
    fun `字号不低于可读下限`() {
        for ((name, wh) in resolutions) {
            for (s in scales) {
                val f = DashLayout.solve(wh.first, wh.second, s)
                for ((id, t) in f.texts) {
                    assertTrue("$name @${s}x 的 $id 字号塌了: ${t.sizeSp}", t.sizeSp >= 9f)
                }
            }
        }
    }

    @Test
    fun `四比三屏幕竖过来要出竖屏版面 且不锁方向`() {
        val squareLandscape = listOf(1024f to 768f, 800f to 600f, 1280f to 1024f)
        val squarePortrait = listOf(768f to 1024f, 600f to 800f, 1024f to 1280f)
        for ((w, h) in squareLandscape + squarePortrait) {
            assertEquals(
                "屏幕 ${w}x$h 被分成了 ${ScreenPolicy.classify(w, h)}",
                ScreenClass.SQUARE, ScreenPolicy.classify(w, h)
            )
            assertTrue("任何屏幕都不该被锁成只能横屏（含 4:3 ${w}x$h）", !ScreenPolicy.lockLandscape(w, h))
        }
        for ((w, h) in squareLandscape) {
            assertEquals(Orientation.LANDSCAPE, ScreenPolicy.orientation(w, h))
            assertEquals(Orientation.LANDSCAPE, DashLayout.solve(w, h, 1f).orientation)
        }
        for ((w, h) in squarePortrait) {
            assertEquals("4:3 竖屏 ${w}x$h 应走竖屏版面",
                Orientation.PORTRAIT, ScreenPolicy.orientation(w, h))
            assertEquals(Orientation.PORTRAIT, DashLayout.solve(w, h, 1f).orientation)
        }
    }

    @Test
    fun `细长手机屏横竖都成立`() {
        assertEquals(Orientation.PORTRAIT, ScreenPolicy.orientation(1080f, 2340f))
        assertEquals(Orientation.PORTRAIT, ScreenPolicy.orientation(720f, 1280f))
        assertEquals(Orientation.LANDSCAPE, ScreenPolicy.orientation(2340f, 1080f))
        assertEquals(false, ScreenPolicy.lockLandscape(1080f, 2340f))
        assertEquals(Orientation.PORTRAIT, DashLayout.solve(1080f, 2340f, 1f).orientation)
    }

    @Test
    fun `缩放真的会改变几何 且被夹在区间内`() {
        val a = DashLayout.solve(1568f, 720f, 0.75f)
        val b = DashLayout.solve(1568f, 720f, 1.5f)
        assertTrue("放大后字号应更大", b.sp("speed") > a.sp("speed"))
        // 缩放只动排版不动几何：同一块屏，卡片位置必须完全一致
        assertEquals("缩放不该改变卡片几何", a.box("card.power"), b.box("card.power"))
        assertEquals("缩放不该改变码表环", a.ring.r, b.ring.r, 1e-3f)

        assertEquals(0.75f, DashLayout.clampScale(0.1f), 1e-4f)
        assertEquals(1.5f, DashLayout.clampScale(9f), 1e-4f)
        // 越界输入也必须给出合法布局
        for (s in listOf(-1f, 0f, 99f)) {
            val f = DashLayout.solve(1024f, 600f, s)
            for ((id, box) in f.boxes) assertTrue("缩放 $s 下 $id 出界", box.inside(f.canvasW, f.canvasH, 1f))
        }
    }
}
