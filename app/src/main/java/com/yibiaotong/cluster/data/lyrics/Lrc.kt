package com.yibiaotong.cluster.data.lyrics

/**
 * LRC 解析（对齐 1.0 b182 的实现口径）：
 * - 支持 [mm:ss.xx] / [mm:ss:xx] / [mm:ss]，一行多标签（同一句重复出现在多个时间点）
 * - 丢掉 [ti:]/[ar:] 这类元信息行
 * - 丢掉「作词：xxx / 出品：xxx」这类幕后署名行（1.0 也做了同样的过滤）
 * - 解析不出时间轴的纯文本歌词一律当无效，宁可显示「无歌词」也不乱滚
 */
data class LyricLine(val atMs: Long, val text: String)

object Lrc {

    private val TAG = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val META = Regex("^\\[(ti|ar|al|by|offset|re|ve|length|language|kana)\\s*:.*]$", RegexOption.IGNORE_CASE)

    /** 幕后署名行：1.0 里这些行不参与滚动 */
    private val CREDIT = Regex(
        "^\\s*(作词|作曲|编曲|填词|词|曲|出品|制作人|监制|混音|母带|和声|录音|配唱|吉他|贝斯|鼓|弦乐|" +
            "统筹|企划|策划|发行|唱片|词曲|OP|SP|Lyricist|Composer|Arranger|Producer|Mixed|Mastered)\\s*[:：]",
        RegexOption.IGNORE_CASE
    )

    fun parse(raw: String?, durationMs: Long? = null): List<LyricLine> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<LyricLine>(64)
        for (line in raw.split('\n')) {
            val s = line.trim()
            if (s.isEmpty() || META.matches(s)) continue
            val tags = TAG.findAll(s).toList()
            if (tags.isEmpty()) continue
            val body = s.substring(tags.last().range.last + 1).trim()
            if (body.isEmpty()) continue
            if (CREDIT.containsMatchIn(body)) continue
            for (t in tags) {
                val mm = t.groupValues[1].toLongOrNull() ?: continue
                val ss = t.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = t.groupValues[3]
                val ms = when {
                    fracRaw.isEmpty() -> 0L
                    fracRaw.length == 1 -> fracRaw.toLong() * 100L
                    fracRaw.length == 2 -> fracRaw.toLong() * 10L
                    else -> fracRaw.take(3).toLong()
                }
                out += LyricLine(mm * 60_000L + ss * 1000L + ms, body)
            }
        }
        if (out.size < 3) return emptyList()
        out.sortBy { it.atMs }
        // 时长对不上（末尾还留出 25s 以上的空白）就认为不是同一首歌：宁可不用
        if (durationMs != null && durationMs > 0) {
            val last = out.last().atMs
            if (last > durationMs + 5_000L || durationMs - last > 120_000L) return emptyList()
        }
        return out
    }

    /** 当前应当高亮第几句；返回 -1 表示还没到第一句 */
    fun indexAt(lines: List<LyricLine>, posMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].atMs <= posMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }

    /** 卡拉OK进度 0~1：当前句到下一句之间 */
    fun progress(lines: List<LyricLine>, idx: Int, posMs: Long): Float {
        if (idx < 0 || idx >= lines.size) return 0f
        val a = lines[idx].atMs
        val b = if (idx + 1 < lines.size) lines[idx + 1].atMs else a + 4_000L
        if (b <= a) return 1f
        return ((posMs - a).toFloat() / (b - a).toFloat()).coerceIn(0f, 1f)
    }
}
