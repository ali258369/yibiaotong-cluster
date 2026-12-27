package com.yibiaotong.cluster

import com.yibiaotong.cluster.data.track.TrackPoint
import com.yibiaotong.cluster.data.track.batteryEnergyWh
import com.yibiaotong.cluster.data.track.batteryW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 轨迹电耗（alpha94 主人口径：按电池算 —— 保护板总压 × 保护板电流，放电为正、回充为负）。
 * BMS 电流约定：正 = 充电（回充），负 = 放电；所以 batteryW = -(V × I)。
 */
class TrackEnergyTest {
    @Test fun dischargeIsPositive() {
        // 83.3V、放电 -20A（BMS 负值）→ +1666 W
        val p = TrackPoint(t = 0L, lat = 0.0, lon = 0.0, voltV = 83.3, ampA = -20.0)
        assertEquals(1666.0, p.batteryW!!, 1e-6)
    }

    @Test fun regenIsNegative() {
        // 83.3V、回充 +1.1A → -91.63 W（回充减掉消耗 = 净耗电）
        val p = TrackPoint(t = 0L, lat = 0.0, lon = 0.0, voltV = 83.3, ampA = 1.1)
        assertEquals(-91.63, p.batteryW!!, 1e-6)
    }

    @Test fun noBatteryDataIsNull() {
        // 只有控制器电参（u/i 为空）不参与电耗：绝不拿控制器兜底
        val p = TrackPoint(t = 0L, lat = 0.0, lon = 0.0, powerW = 400.0)
        assertNull(p.batteryW)
        assertNull(batteryEnergyWh(listOf(p, p.copy(t = 1000L))))
    }

    @Test fun integralOverPoints() {
        // 0s → 10s：放电 1666W 走 10s = 4.6278 Wh；10s → 20s：回充 -91.63W 走 10s = -0.2545 Wh
        val a = TrackPoint(t = 0L, lat = 0.0, lon = 0.0, voltV = 83.3, ampA = -20.0)
        val b = TrackPoint(t = 10_000L, lat = 0.0, lon = 0.0, voltV = 83.3, ampA = -20.0)
        val c = TrackPoint(t = 20_000L, lat = 0.0, lon = 0.0, voltV = 83.3, ampA = 1.1)
        val wh = batteryEnergyWh(listOf(a, b, c))!!
        assertEquals(1666.0 * 10.0 / 3600.0 - 91.63 * 10.0 / 3600.0, wh, 1e-6)
    }

    @Test fun dtClampedTo10s() {
        // 两条定位隔了 60 秒：dt 夹在 10 秒（和里程同一口径），不会把 1 分钟的功耗一次记进来
        val a = TrackPoint(t = 0L, lat = 0.0, lon = 0.0, voltV = 80.0, ampA = -10.0)   // 800W
        val b = TrackPoint(t = 60_000L, lat = 0.0, lon = 0.0, voltV = 80.0, ampA = -10.0)
        assertEquals(800.0 * 10.0 / 3600.0, batteryEnergyWh(listOf(a, b))!!, 1e-6)
    }
}
