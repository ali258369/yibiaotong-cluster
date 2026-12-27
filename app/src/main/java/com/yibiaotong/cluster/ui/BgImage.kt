package com.yibiaotong.cluster.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 原图 + 磨砂版（磨砂版专给磨砂卡取块用） */
data class BgSet(val sharp: ImageBitmap?, val frosted: ImageBitmap?)

/** 磨砂程度按 0.05 一档量化，拖滑块不会疯狂重算 */
private fun quant(f: Float): Float = (Math.round(f * 20f) / 20f).toFloat()

/**
 * 读背景图：按 2048 长边采样解码（车机内存紧，几千万像素原图会 OOM），
 * 路径变了才重解码；磨砂版按强度缓存。解码与模糊都在 IO 线程。
 */
@Composable
fun rememberBackgroundSet(path: String?, frost: Float): BgSet {
    val src by produceState<Bitmap?>(initialValue = null, path) {
        value = if (path.isNullOrBlank() || !File(path).exists()) null else withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                while (maxSide / sample > 2048) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(path, opts)
            }.getOrNull()
        }
    }
    val sharp = remember(src) { src?.asImageBitmap() }
    val q = remember(frost) { quant(frost) }
    val frosted = produceState<ImageBitmap?>(initialValue = null, src, q) {
        val b = src
        value = if (b == null) null else withContext(Dispatchers.IO) {
            runCatching { Frost.of(b, q).asImageBitmap() }.getOrNull()
        }
    }.value
    return BgSet(sharp, frosted)
}

/**
 * 给「已经在底层、但不是壁纸」的图做磨砂版（专辑封面用）。
 * 1.0 的 backdrop-filter 模糊的永远是此刻真正在底下那张图，封面一铺满，
 * 卡片就该模糊封面；不这样做，卡片里会继续露着被盖住的壁纸。
 */
@Composable
fun rememberFrosted(bmp: ImageBitmap?, frost: Float): ImageBitmap? {
    val q = remember(frost) { quant(frost) }
    return produceState<ImageBitmap?>(initialValue = null, bmp, q) {
        val b = bmp
        value = if (b == null) null else withContext(Dispatchers.IO) {
            runCatching { Frost.of(b.asAndroidBitmap(), q).asImageBitmap() }.getOrNull()
        }
    }.value
}
