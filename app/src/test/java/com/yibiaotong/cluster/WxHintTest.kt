package com.yibiaotong.cluster

import com.yibiaotong.cluster.data.weather.WxHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 天气提醒（alpha97）：只用 15 分钟档的降水 / 直射 / is_day 三种真值判，2 小时内没转折就不出话。 */
class WxHintTest {
    private val t0 = 1_000_000_000_000L
    private fun t(i: Int) = t0 + i * 15 * 60_000L

    @Test fun rainingThenStops() {
        val times = LongArray(8) { t(it) }
        val precip = doubleArrayOf(0.4, 0.3, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        val direct = DoubleArray(8) { 20.0 }
        val isDay = IntArray(8) { 1 }
        // 第 2 档（30 分钟后）开始不下 → 30分后雨停
        assertEquals("30分后雨停", WxHint.of(t0, times, precip, direct, isDay))
    }

    @Test fun rainNeverStopsWithin2h() {
        val times = LongArray(8) { t(it) }
        val precip = DoubleArray(8) { 0.5 }
        assertEquals("2小时内雨不停", WxHint.of(t0, times, precip, DoubleArray(8) { 10.0 }, IntArray(8) { 1 }))
    }

    @Test fun rainComingThenSun() {
        val times = LongArray(8) { t(it) }
        val precip = doubleArrayOf(0.0, 0.0, 0.6, 0.4, 0.0, 0.0, 0.0, 0.0)
        val direct = doubleArrayOf(60.0, 60.0, 20.0, 20.0, 130.0, 140.0, 140.0, 140.0)
        // 下雨（第 2 档）比出太阳（第 4 档）早 → 先报下雨
        assertEquals("30分后下雨", WxHint.of(t0, times, precip, direct, IntArray(8) { 1 }))
    }

    @Test fun cloudyThenSun() {
        val times = LongArray(8) { t(it) }
        val precip = DoubleArray(8) { 0.0 }
        val direct = doubleArrayOf(30.0, 50.0, 125.0, 130.0, 140.0, 140.0, 140.0, 140.0)
        assertEquals("30分后出太阳", WxHint.of(t0, times, precip, direct, IntArray(8) { 1 }))
    }

    @Test fun steadySunnySaysNothing() {
        val times = LongArray(8) { t(it) }
        val precip = DoubleArray(8) { 0.0 }
        val direct = DoubleArray(8) { 140.0 }
        assertNull(WxHint.of(t0, times, precip, direct, IntArray(8) { 1 }))   // 一直晴：不显示，不编
    }

    @Test fun nightSunIsNotSun() {
        val times = LongArray(8) { t(it) }
        val precip = DoubleArray(8) { 0.0 }
        val direct = DoubleArray(8) { 200.0 }
        // 夜里 is_day=0：辐射再大也不算「出太阳」
        assertNull(WxHint.of(t0, times, precip, direct, IntArray(8) { 0 }))
    }

    @Test fun tooFewPoints() {
        assertNull(WxHint.of(t0, LongArray(1) { t0 }, doubleArrayOf(0.0), doubleArrayOf(0.0), intArrayOf(1)))
    }
}
