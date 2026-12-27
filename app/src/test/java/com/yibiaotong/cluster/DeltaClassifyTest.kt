package com.yibiaotong.cluster

import com.yibiaotong.cluster.data.track.DeltaStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 动态 / 静态压差判定（2026-12-23 主人口径：有功率运行 = 动态，没有大功率运行 = 静态）。
 * 分界 |瞬时功率| ≥ 50 W（沿用 energyTick「50 瓦以内不记录」的口径）。
 */
class DeltaClassifyTest {
    @Test fun boundary() {
        assertEquals(true, DeltaStore.isDynamic(50.0))     // 正好 50 W：动态
        assertEquals(false, DeltaStore.isDynamic(49.99))   // 差一点：静态
        assertEquals(false, DeltaStore.isDynamic(0.0))
        assertEquals(true, DeltaStore.isDynamic(412.0))
        assertEquals(true, DeltaStore.isDynamic(-120.0))   // 回充（负功率）也是有大功率运行
        assertEquals(false, DeltaStore.isDynamic(-49.0))
        assertNull(DeltaStore.isDynamic(null))             // 没功率读数：判不了
        assertEquals(50.0, DeltaStore.DYNAMIC_POWER_MIN_W, 0.0)
    }
}
