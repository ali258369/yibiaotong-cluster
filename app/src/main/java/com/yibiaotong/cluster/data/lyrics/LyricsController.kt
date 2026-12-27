package com.yibiaotong.cluster.data.lyrics

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 歌词总线：轮询 MediaSession 拿歌名/进度 → 换歌就拉一次歌词 → 逐帧算当前句与卡拉OK进度。
 * 状态字段全是真实读到的值：读不到就是 null / 空表，UI 显示「未在播放 / 未授权 / 无歌词」。
 */
class LyricsController(private val ctx: Context) {

    enum class Status { Off, NoPermission, Idle, Searching, NoLyric, Ready }

    data class State(
        val status: Status = Status.Off,
        val title: String? = null,
        val artist: String? = null,
        val lines: List<LyricLine> = emptyList(),
        val index: Int = -1,
        val progress: Float = 0f,
        val source: String? = null,
        val enabled: Boolean = false,
        val permission: Boolean = false,
        /** 专辑封面（来自 MediaSession），null = 没拿到，界面就不铺封面、保持纯黑 */
        val art: android.graphics.Bitmap? = null,
        /**
         * 逐帧插值用：posMs = 最近一次从 MediaSession 读到的播放位置，
         * anchorElapsed = 读到它那一刻的 elapsedRealtime()。
         * UI 每帧算 pos = posMs + (now - anchorElapsed)，卡拉OK 才不会被 400/700ms 的轮询卡成一跳一跳。
         */
        val posMs: Long = 0L,
        val anchorElapsed: Long = 0L,
        val playing: Boolean = false
    ) {
        val current: String? get() = lines.getOrNull(index)?.text
    }

    private val _state = MutableStateFlow(State(permission = NowPlayingReader.enabled(ctx)))
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var on = false
    private var started = false

    // ---- 平滑播放时钟 ----
    // 播放器给的 position 很粗（多数播放器只按 500~1000ms 粒度更新，有的干脆只在 state 变化时才改）。
    // 以前每轮询一次就拿 positionMs 直接覆盖 posMs 并重置锚点，于是卡拉OK每 700ms 被拉回去一次，
    // 看着就是「卡/掉帧」。现在维持一条自己往前走的时钟，新读数只做小误差收敛，只有真正的跳转才重锚。
    private var softMs = 0L          // 当前认定的播放位置
    private var softAnchor = 0L      // 认定它时的 elapsedRealtime
    private var softTitle = ""       // 换歌必须重锚
    private var softPlaying = false

    /** 用一次真实读数校准软时钟；返回 (posMs, anchorElapsed) 给 UI 逐帧外推 */
    private fun syncClock(rawMs: Long, playing: Boolean, key: String, now: Long): Pair<Long, Long> {
        val proj = softMs + (now - softAnchor)
        val hard = !softPlaying && playing                                  // 从暂停恢复
        val jumped = rawMs > proj + 1500L || rawMs < proj - 1500L           // 拖进度条 / 跳转
        val other = key != softTitle
        if (hard || jumped || other || !playing) {
            softMs = rawMs
            softAnchor = now
        } else {
            val err = rawMs - proj
            // 只消化 35% 的误差，并且保证不倒退 —— 单调前进，画面才不会有回拉感
            val step = (err * 0.35).toLong()
            softMs = (proj + step).coerceAtLeast(softMs)
            softAnchor = now
        }
        softTitle = key
        softPlaying = playing
        return softMs to softAnchor
    }

    fun setEnabled(v: Boolean) {
        on = v
        _state.update {
            if (!v) it.copy(enabled = false, status = Status.Off, lines = emptyList(), index = -1, progress = 0f)
            else it.copy(enabled = true)
        }
    }

    fun refreshPermission() {
        val p = NowPlayingReader.enabled(ctx)
        _state.update { it.copy(permission = p) }
    }

    /** 只跑一个循环，重复调用无副作用 */
    fun start(scope: CoroutineScope) {
        if (started) return
        started = true
        scope.launch {
            var lastKey = ""
            var lastPerm = -1L
            // 整个循环体兜底：任何一次读 MediaSession / 抓歌词抛异常，都只丢一帧，不让 App 闪退
            while (isActive) try {
                val perm = NowPlayingReader.enabled(ctx)
                if (perm != (lastPerm == 1L)) {
                    lastPerm = if (perm) 1L else 0L
                    _state.update { it.copy(permission = perm) }
                }
                if (!on) {
                    delay(700)
                    continue
                }
                if (!perm) {
                    _state.update { it.copy(status = Status.NoPermission, title = null, artist = null, lines = emptyList(), index = -1) }
                    delay(700)
                    continue
                }
                val np = NowPlayingReader.read(ctx)
                if (np == null) {
                    lastKey = ""
                    _state.update {
                        it.copy(status = Status.Idle, title = null, artist = null, lines = emptyList(),
                            index = -1, progress = 0f, source = null, art = null)
                    }
                    delay(700)
                    continue
                }
                val key = np.title + "|" + np.artist + "|" + np.durationMs
                if (key != lastKey) {
                    lastKey = key
                    _state.update {
                        it.copy(status = Status.Searching, title = np.title, artist = np.artist,
                            lines = emptyList(), index = -1, progress = 0f, source = null, art = np.art)
                    }
                    val hit = LyricsRepo.fetch(np.title, np.artist, if (np.durationMs > 0) np.durationMs else null)
                    if (!isActive) break
                    _state.update {
                        if (hit == null) it.copy(status = Status.NoLyric, lines = emptyList(), index = -1, progress = 0f)
                        else it.copy(status = Status.Ready, lines = hit.lines, source = hit.source)
                    }
                }
                val st = _state.value
                val (pMs, pAnchor) = syncClock(np.positionMs, np.playing, key, android.os.SystemClock.elapsedRealtime())
                if (st.lines.isNotEmpty()) {
                    val idx = Lrc.indexAt(st.lines, pMs)
                    _state.update {
                        it.copy(
                            status = Status.Ready,
                            index = idx,
                            progress = Lrc.progress(st.lines, idx, pMs),
                            title = np.title,
                            artist = np.artist,
                            art = if (np.art != null) np.art else it.art,
                            posMs = pMs, anchorElapsed = pAnchor, playing = np.playing
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            title = np.title, artist = np.artist, art = if (np.art != null) np.art else it.art,
                            posMs = pMs, anchorElapsed = pAnchor, playing = np.playing
                        )
                    }
                }
                // 进度条不再靠轮询推进：这里只负责「校准锚点」，UI 侧逐帧插值（误差只在软时钟里消化）。
                // 播放中 500ms 校准一次，暂停拉到 1200ms：暂停时不该再动。
                delay(if (np.playing) 500 else 1200)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 读不到就等一会儿再试，界面上保持「未在播放 / 无歌词」，不崩
                delay(1_000)
                lastKey = ""
            }
        }
    }
}
