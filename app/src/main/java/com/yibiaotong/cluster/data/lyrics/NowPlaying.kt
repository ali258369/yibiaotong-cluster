package com.yibiaotong.cluster.data.lyrics

import android.content.ComponentName
import android.graphics.Bitmap
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import com.yibiaotong.cluster.service.MusicListener

/** 当前在放的歌（全部来自系统 MediaSession，不猜、不补） */
data class NowPlaying(
    val title: String,
    val artist: String,
    val durationMs: Long,
    val positionMs: Long,
    val playing: Boolean,
    /** 专辑封面（MediaMetadata 里的 album art / art / display icon），取不到就是 null */
    val art: Bitmap? = null
)

/**
 * 通过 MediaSessionManager 读当前播放器状态。需要「通知使用权」（设置里手动授权），
 * 没授权时 read() 返回 null，界面就显示「未授权」。
 */
object NowPlayingReader {

    /** 设置里是否已经给了通知使用权 */
    fun enabled(ctx: Context): Boolean {
        val flat = try {
            Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")
        } catch (_: Exception) {
            null
        } ?: return false
        return flat.split(':').any { it.contains(ctx.packageName) }
    }

    fun read(ctx: Context): NowPlaying? {
        val comp = ComponentName(ctx, MusicListener::class.java)
        val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
        val sessions: List<MediaController> = try {
            msm.getActiveSessions(comp)
        } catch (_: SecurityException) {
            return null
        } catch (_: Exception) {
            return null
        }
        var fallback: NowPlaying? = null
        for (c in sessions) {
            val st = c.playbackState ?: continue
            val md = c.metadata ?: continue
            val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
            if (title.isEmpty()) continue
            val artist = (md.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: "").trim()
            val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
            val playing = st.state == PlaybackState.STATE_PLAYING
            // 播放进度要自己外推：position 只在事件时刻有效
            var pos = st.position
            if (playing && st.lastPositionUpdateTime > 0L) {
                val dt = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
                val rate = if (st.playbackSpeed > 0f) st.playbackSpeed else 1f
                pos += (dt * rate).toLong()
            }
            if (pos < 0) pos = 0
            if (dur > 0 && pos > dur) pos = dur
            // 专辑封面：优先 album art，其次 art，最后用通知图标兜底（1.0 的 #coverBg 一线）
            // 关键：MediaMetadata 把 Bitmap 本体借给我们，播放器随时可能 recycle 它，
            // 直接拿去铺满全屏会在几秒后炸「Canvas: trying to use a recycled bitmap」，
            // 表现就是「打开一会儿就闪退」。这里立刻自己复制一份（顺带压到 1024，省内存）。
            val art: Bitmap? = try {
                val raw = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                raw?.let { b ->
                    if (b.isRecycled) null else runCatching {
                        val maxSide = maxOf(b.width, b.height)
                        if (maxSide > 1024) {
                            val k = 1024f / maxSide
                            val w = (b.width * k).toInt().coerceAtLeast(1)
                            val h = (b.height * k).toInt().coerceAtLeast(1)
                            Bitmap.createScaledBitmap(b, w, h, true)
                        } else {
                            b.copy(Bitmap.Config.ARGB_8888, false)
                        }
                    }.getOrNull()
                }
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
            val np = NowPlaying(title, artist, dur, pos, playing, art)
            if (playing) return np
            if (fallback == null && pos > 0) fallback = np
        }
        return fallback
    }
}
