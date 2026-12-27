package com.yibiaotong.cluster.data.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * 歌词三源，顺序与 1.0 b182 一致：LRCLIB（公开、免 key）→ 网易云 → QQ 音乐。
 * 只收带时间轴的歌词（syncedLyrics / lrc.lyric），且要求时长能对上；得不到就返回 null，
 * 界面上就显示「未获取到歌词」——绝不拿一首同名不同歌的歌词凑数。
 */
object LyricsRepo {

    data class Hit(val lines: List<LyricLine>, val source: String)

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/119.0 Mobile Safari/537.36"

    private val cache = object : LinkedHashMap<String, Hit>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Hit>) = size > 24
    }
    private val miss = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>) = size > 24
    }

    suspend fun fetch(title: String, artist: String, durationMs: Long?): Hit? =
        withContext(Dispatchers.IO) {
            val t = title.trim()
            if (t.isEmpty()) return@withContext null
            val key = (t + "|" + artist.trim() + "|" + (durationMs ?: 0L)).lowercase(Locale.US)
            synchronized(cache) { cache[key] }?.let { return@withContext it }
            if (synchronized(miss) { miss.containsKey(key) }) return@withContext null

            // 三个源都是「外面抓回来的 JSON」，服务端随时可能返回一段 HTML 错误页，
            // 直接 JSONObject 解析会抛 JSONException 并把整个歌词轮询协程打死（表现为闪退）。
            // 每个源各自兜底：解析失败就当没找到，绝不外抛。
            val hit = runCatching { fromLrclib(t, artist, durationMs) }.getOrNull()
                ?: runCatching { fromNetease(t, artist, durationMs) }.getOrNull()
                ?: runCatching { fromQQ(t, artist, durationMs) }.getOrNull()
            if (hit != null) {
                synchronized(cache) { cache[key] = hit }
            } else {
                synchronized(miss) { miss[key] = true }
            }
            hit
        }

    // ---------------------------------------------------------------- LRCLIB

    private fun fromLrclib(title: String, artist: String, durationMs: Long?): Hit? {
        val u = "https://lrclib.net/api/search?track_name=" + enc(title) +
            (if (artist.isBlank()) "" else "&artist_name=" + enc(artist))
        val arr = JSONArray(get(u, null) ?: return null)
        var best: JSONObject? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lrc = o.optString("syncedLyrics", "")
            if (lrc.isBlank()) continue
            val d = o.optDouble("duration", -1.0)
            if (durationMs != null && durationMs > 0 && d > 0 &&
                Math.abs(d * 1000.0 - durationMs) > 8_000.0
            ) continue
            best = o
            break
        }
        val lrc = best?.optString("syncedLyrics", "") ?: return null
        val lines = Lrc.parse(lrc, durationMs)
        return if (lines.isEmpty()) null else Hit(lines, "LRCLIB")
    }

    // ---------------------------------------------------------------- 网易云

    /**
     * 网易云搜索结果里同名不同歌极多（翻唱、变奏、原唱翻录），所以：
     * 1) 名字按「去括号后的主体」比，`晴天` 与 `晴天 (原唱 周杰伦)` 算同一首；
     * 2) 有媒体时长时，只留时长差 ≤8s 的候选，并且取差最小的那个；
     * 3) 一个都对不上就不给歌词 —— 宁可空着也不拿错歌糊上去。
     */
    private fun fromNetease(title: String, artist: String, durationMs: Long?): Hit? {
        val kw = if (artist.isBlank()) title else "$title $artist"
        val search = get("https://music.163.com/api/search/get?s=" + enc(kw) + "&type=1&limit=20", null) ?: return null
        val songs = JSONObject(search).optJSONObject("result")?.optJSONArray("songs") ?: return null
        val picked = pickBest(songs, title, durationMs, "name", "duration", durationInMs = true) ?: return null
        val id = picked.optLong("id", 0L)
        if (id <= 0L) return null
        val body = get("https://music.163.com/api/song/lyric?id=$id&lv=-1&kv=-1&tv=-1", null) ?: return null
        val lrc = JSONObject(body).optJSONObject("lrc")?.optString("lyric", "") ?: return null
        val lines = Lrc.parse(lrc, durationMs)
        return if (lines.isEmpty()) null else Hit(lines, "网易云")
    }

    /** 从候选里挑时长最接近、名字主体一致的那一个；没有时长信息时只按名字取第一个 */
    private fun pickBest(
        arr: JSONArray, title: String, durationMs: Long?,
        nameKey: String, durKey: String, durationInMs: Boolean
    ): JSONObject? {
        var best: JSONObject? = null
        var bestDelta = Long.MAX_VALUE
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val nm = o.optString(nameKey, "")
            if (!sameSong(nm, title)) continue
            if (durationMs == null || durationMs <= 0) return o
            val dRaw = o.optLong(durKey, 0L)
            if (dRaw <= 0L) continue
            val d = if (durationInMs) dRaw else dRaw * 1000L
            val delta = Math.abs(d - durationMs)
            if (delta > 8_000L) continue
            if (delta < bestDelta) { bestDelta = delta; best = o }
        }
        return best
    }

    /** 名字主体比较：去掉括号/书名号里的补充说明再比 */
    private fun sameSong(a: String, b: String): Boolean {
        val x = norm(baseName(a))
        val y = norm(baseName(b))
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y || x.startsWith(y) || y.startsWith(x)
    }

    private fun baseName(s: String): String = s.replace(Regex("[（(\\[【].*?[)）\\]】]"), "").trim()

    // ---------------------------------------------------------------- QQ 音乐

    private fun fromQQ(title: String, artist: String, durationMs: Long?): Hit? {
        val kw = if (artist.isBlank()) title else "$title $artist"
        val search = get(
            "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&n=6&w=" + enc(kw),
            "https://y.qq.com/"
        ) ?: return null
        val list = JSONObject(search).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
            ?: return null
        val picked = pickBest(list, title, durationMs, "songname", "interval", durationInMs = false)
            ?: return null
        val mid = picked.optString("songmid", "")
        if (mid.isBlank()) return null
        val body = get(
            "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$mid" +
                "&format=json&nobase64=1&g_tk=5381",
            "https://y.qq.com/"
        ) ?: return null
        val jo = JSONObject(body)
        if (jo.optInt("retcode", 0) != 0) return null   // -1310 = 缺 Referer
        val lrc = jo.optString("lyric", "")
        val lines = Lrc.parse(lrc, durationMs)
        return if (lines.isEmpty()) null else Hit(lines, "QQ音乐")
    }

    // ---------------------------------------------------------------- 网络

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[\\s\\-_/()（）\\[\\]【】·.,!?！？'\"“”‘’]"), "")

    private fun get(url: String, referer: String?): String? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 7_000
        conn.readTimeout = 7_000
        conn.setRequestProperty("User-Agent", UA)
        if (referer != null) conn.setRequestProperty("Referer", referer)
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }
        conn.disconnect()
        text
    } catch (_: Exception) {
        null
    }
}
