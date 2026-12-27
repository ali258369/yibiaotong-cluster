package com.yibiaotong.cluster

import com.yibiaotong.cluster.data.weather.WxCode
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 晴/阴订正（alpha97）：报「阴」但太阳照得下来时改成少云/晴。
 * 实测样本（2026-12-24 11:15 广州）：GRAPES 模式 code=1 / direct=134.8；默认模式 code=3 / direct=14。
 */
class WxCodeTest {
    @Test fun strongDirectBecomesSunny() {
        assertEquals(0, WxCode.refine(3, 1, 134.8, 223.0))   // 直射够强 → 晴
        assertEquals(0, WxCode.refine(1, 1, 300.0, 500.0))
    }

    @Test fun weakDirectBecomesPartly() {
        assertEquals(1, WxCode.refine(3, 1, 50.0, 150.0))    // 薄云透光 → 少云
    }

    @Test fun lowDirectKeepsCode() {
        assertEquals(3, WxCode.refine(3, 1, 14.0, 172.0))    // 直射很小 → 保持原来的阴
    }

    @Test fun precipitationNeverTouched() {
        assertEquals(51, WxCode.refine(51, 1, 200.0, 400.0)) // 毛毛雨：不改
        assertEquals(95, WxCode.refine(95, 1, 200.0, 400.0)) // 雷暴：不改
        assertEquals(45, WxCode.refine(45, 1, 200.0, 400.0)) // 雾：不改
    }

    @Test fun nightNotTouched() {
        assertEquals(3, WxCode.refine(3, 0, 200.0, 400.0))
    }

    @Test fun shortwaveFallback() {
        // 没有直射量时按总辐射 ×0.35 估：223 × .35 = 78 → 少云；300 × .35 = 105 → 少云；400 × .35 = 140 → 晴
        assertEquals(1, WxCode.refine(3, 1, null, 223.0))
        assertEquals(0, WxCode.refine(3, 1, null, 400.0))
        assertEquals(3, WxCode.refine(3, 1, null, null))     // 两个都没有：原码不动
    }
}
