package com.yibiaotong.cluster.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 昼夜主题判定：主人要求「日晴日间行车用亮色、夜间用暗色」，所以这几条必须钉死：
 *  1. 白天 + 好天气 → 亮色；2. 夜间 → 暗色；3. 白天 + 雨雪雾 → 暗色；
 *  4. 手动亮/暗 → 完全不看时间与天气。
 * 时间都从「本地某天 0 点 + 偏移」算，不假设时区。
 */
class ThemeModeTest {

    // 2026-12-23 00:00（本地），日出 07:05、日落 17:48 —— 广州冬至附近的真实量级
    private val day0 = run {
        val cal = java.util.Calendar.getInstance()
        cal.set(2026, 11, 23, 0, 0, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        cal.timeInMillis
    }
    private val sr = day0 + (7 * 60 + 5) * 60_000L
    private val ss = day0 + (17 * 60 + 48) * 60_000L

    private fun at(h: Int, m: Int) = day0 + (h * 60L + m) * 60_000L

    @Test
    fun dayClear_usesLight() {
        assertTrue(ThemeMode.wantLight(ThemeMode.AUTO, at(12, 0), sr, ss, 0))    // 正午晴
        assertTrue(ThemeMode.wantLight(ThemeMode.AUTO, at(12, 0), sr, ss, 2))    // 少云
        assertTrue(ThemeMode.wantLight(ThemeMode.AUTO, at(12, 0), sr, ss, 3))    // 阴
        assertTrue(ThemeMode.wantLight(ThemeMode.AUTO, at(12, 0), sr, ss, null)) // 天气没取到只按昼夜
    }

    @Test
    fun night_usesDark() {
        assertFalse(ThemeMode.wantLight(ThemeMode.AUTO, at(19, 0), sr, ss, 0))
        assertFalse(ThemeMode.wantLight(ThemeMode.AUTO, at(2, 0), sr, ss, null))
        // 日落前 50 分钟内算傍晚（与天气特效「白天」同一口径），走暗色
        assertFalse(ThemeMode.wantLight(ThemeMode.AUTO, at(17, 30), sr, ss, 0))
    }

    @Test
    fun dayBadWeather_usesDark() {
        assertFalse(ThemeMode.wantLight(ThemeMode.AUTO, at(12, 0), sr, ss, 45))  // 雾
        assertFalse(ThemeMode.wantLight(ThemeMode.AUTO, at(12, 0), sr, ss, 63))  // 雨
        assertFalse(ThemeMode.wantLight(ThemeMode.AUTO, at(12, 0), sr, ss, 75))  // 雪
        assertFalse(ThemeMode.wantLight(ThemeMode.AUTO, at(12, 0), sr, ss, 95))  // 雷暴
    }

    @Test
    fun manual_ignoresClockAndWeather() {
        assertTrue(ThemeMode.wantLight(ThemeMode.DAY, at(2, 0), sr, ss, 95))
        assertFalse(ThemeMode.wantLight(ThemeMode.NIGHT, at(12, 0), sr, ss, 0))
    }

    @Test
    fun noSunTimes_fallsBackTo6to1830() {
        assertTrue(ThemeMode.isDaytime(at(12, 0), 0L, 0L))
        assertFalse(ThemeMode.isDaytime(at(5, 0), 0L, 0L))
        assertFalse(ThemeMode.isDaytime(at(19, 0), 0L, 0L))
    }
}
