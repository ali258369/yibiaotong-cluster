package com.yibiaotong.cluster.core.crash

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃日志：把未捕获异常的完整堆栈落到应用私有目录，供用户复制后发给开发者。
 *
 * 三条硬约束（用户原话：日志不能一直变大，3 天或 7 天自动清一次）：
 *  1. 只留最近 [KEEP_DAYS] 天，开机就清，过期的直接删；
 *  2. 条数封顶 [MAX_FILES]，超了从最旧的删；
 *  3. 目录总占用封顶 [TOTAL_CAP_BYTES]，单条封顶 [FILE_CAP_BYTES]（只留栈顶 200KB，
 *     足够定位问题，又不会因为一张超大 Log 把存储吃掉）。
 *
 * 目录：files/crash/crash-yyyyMMdd-HHmmss.txt
 */
object CrashLog {

    /** 保留天数：7 天（用户要求「3 天或者 7 天自动清理」，取更长的一档，留足发送时间） */
    const val KEEP_DAYS = 7
    private const val MAX_FILES = 20
    private const val FILE_CAP_BYTES = 200 * 1024
    private const val TOTAL_CAP_BYTES = 1024L * 1024
    private const val DIR = "crash"
    private const val STAMP = "crash-"
    private const val DOWNLOAD_SUB = "智能无线仪表崩溃日志"

    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
    private val nameFmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA)

    fun dir(ctx: Context): File = File(ctx.filesDir, DIR).apply { if (!exists()) runCatching { mkdirs() } }

    /** 写一条崩溃记录；返回落盘文件（写不进去就 null，绝不因为记日志再崩一次） */
    fun record(ctx: Context, thread: Thread?, ex: Throwable): File? = runCatching {
        val d = dir(ctx)
        val now = Date()
        val f = File(d, STAMP + nameFmt.format(now) + ".txt")
        val sb = StringBuilder()
        sb.append("时间：").append(fmt.format(now)).append('\n')
        sb.append("版本：").append(appVersion(ctx)).append('\n')
        sb.append("系统：Android ").append(Build.VERSION.RELEASE)
            .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("机型：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("线程：").append(thread?.name ?: "?").append('\n')
        sb.append("异常：").append(ex.javaClass.name).append('\n')
        sb.append("----------------------------------------\n")
        val stack = runCatching { ex.stackTraceToString() }.getOrElse { ex.toString() }
        sb.append(stack)
        var text = sb.toString()
        if (text.length > FILE_CAP_BYTES / 2) text = text.substring(0, FILE_CAP_BYTES / 2) + "\n…（已截断）"
        f.writeText(text)
        // 同时落一份到「外部可访问」目录：/sdcard/Android/data/<包名>/files/crash/
        // 这样即使 App 一进去就闪退、点不到设置里的页面，也能用文件管理翻到文件直接发出来。
        runCatching { externalDir(ctx)?.let { d -> File(d, f.name).writeText(text) } }
        f
    }.getOrNull()

    /** 外部可见目录（不需要任何权限）：/sdcard/Android/data/<包名>/files/crash/ */
    fun externalDir(ctx: Context): File? = runCatching {
        val base = ctx.getExternalFilesDir(null) ?: return@runCatching null
        val d = File(base, DIR)
        if (!d.exists()) d.mkdirs()
        d
    }.getOrNull()

    /** 给界面看的「日志在哪」两行说明 */
    fun whereText(ctx: Context): String = buildString {
        append("应用内部：").append(File(ctx.filesDir, DIR).absolutePath)
        append('\n')
        append("文件管理可翻：").append(
            externalDir(ctx)?.absolutePath ?: "(此机无外部存储)"
        )
        append('\n')
        append("另存一份：/sdcard/Download/").append(DOWNLOAD_SUB).append("/")
    }

    /**
     * 崩溃时自动另存一份到「下载」目录，**固定文件名 crash-latest.txt 反复覆盖**，
     * 所以这个目录永远不会变大：/sdcard/Download/智能无线仪表崩溃日志/crash-latest.txt
     * Android 10+ 走 MediaStore（无需权限）；同一行存在就覆盖写，不产生 (1)(2) 副本。
     */
    fun exportLatestToDownload(ctx: Context, f: File): String? = runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            writeLatestApi29(ctx, f)
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                DOWNLOAD_SUB
            )
            dir.mkdirs()
            val dst = File(dir, "crash-latest.txt")
            f.copyTo(dst, overwrite = true)
            dst.absolutePath
        }
    }.getOrNull()

    /**
     * Android 10+ 的写法单独放一个 @RequiresApi 方法：
     * 老车机（API 28）根本不会进这里，避免类校验阶段就去摸 MediaStore.Downloads 而崩在启动处。
     */
    @androidx.annotation.RequiresApi(29)
    private fun writeLatestApi29(ctx: Context, f: File): String? {
        val rel = Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUB + "/"
        val name = "crash-latest.txt"
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        var uri: Uri? = null
        runCatching {
            ctx.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                arrayOf(name, rel),
                null
            )?.use { c ->
                if (c.moveToFirst()) uri = Uri.withAppendedPath(collection, c.getLong(0).toString())
            }
        }
        var target = uri
        if (target == null) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUB)
            }
            target = ctx.contentResolver.insert(collection, values)
        }
        val u = target ?: return null
        ctx.contentResolver.openOutputStream(u, "wt")?.use { out ->
            f.inputStream().use { it.copyTo(out) }
        } ?: return null
        return "/sdcard/Download/$DOWNLOAD_SUB/$name"
    }

    /** 分享用的 content:// URI（FileProvider，见 manifest 的 .fileprovider） */
    fun uriFor(ctx: Context, f: File): Uri? = runCatching {
        FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
    }.getOrNull()

    /** 启动时清理：过期 / 超条数 / 超总量，一律从最旧的删 */
    fun cleanup(ctx: Context) = runCatching {
        val d = dir(ctx)
        val files = files(d)
        if (files.isEmpty()) return@runCatching
        val deadline = System.currentTimeMillis() - KEEP_DAYS * 24L * 3600_000L
        files.forEach { f ->
            val t = runCatching { f.lastModified() }.getOrDefault(0L)
            if (t in 1 until deadline) runCatching { f.delete() }
        }
        val left = files(d).toMutableList()
        var total = left.sumOf { runCatching { it.length() }.getOrDefault(0L) }
        // 新的在前，从尾巴（最旧）开始删，直到条数与总占用都合规
        var i = left.size - 1
        while (i >= 0 && (left.size > MAX_FILES || total > TOTAL_CAP_BYTES)) {
            total -= runCatching { left[i].length() }.getOrDefault(0L)
            runCatching { left[i].delete() }
            left.removeAt(i)
            i--
        }
    }

    /** 日志列表，新的在前 */
    fun list(ctx: Context): List<File> = runCatching { files(dir(ctx)) }.getOrDefault(emptyList())

    /** 导出目录说明里的「另存一份」路径提示用 */

    fun read(f: File): String = runCatching { f.readText() }.getOrDefault("（读不出来）")

    fun clear(ctx: Context) = runCatching { files(dir(ctx)).forEach { it.delete() } }

    /** 最近一次崩溃时间（毫秒），没有就 0 */
    fun lastCrashAt(ctx: Context): Long =
        list(ctx).firstOrNull()?.let { runCatching { it.lastModified() }.getOrDefault(0L) } ?: 0L

    /** 文件名里的时间戳 → 「12-20 15:30」这种短标签 */
    fun label(f: File): String = runCatching {
        val s = f.name.removePrefix(STAMP).removeSuffix(".txt")   // yyyyMMdd-HHmmss
        s.substring(4, 6) + "-" + s.substring(6, 8) + " " + s.substring(9, 11) + ":" + s.substring(11, 13)
    }.getOrDefault(f.name)

    /** 取日志正文里的「异常：xxx」那一行，列表里当摘要 */
    fun brief(f: File): String = runCatching {
        read(f).lineSequence().firstOrNull { it.startsWith("异常：") }?.removePrefix("异常：") ?: "崩溃"
    }.getOrDefault("崩溃")

    /**
     * 崩溃后是否允许自动重启：5 分钟内已经因为崩溃重启过 2 次就不再重启（防止闪退死循环），
     * 交回系统按「已停止」处理。
     */
    fun allowRestart(ctx: Context): Boolean = runCatching {
        val sp = ctx.getSharedPreferences("cluster.v2.crash", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val recent = sp.getString("restarts", "").orEmpty()
            .split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { now - it in 0..(5 * 60_000L) }
        if (recent.size >= 2) return@runCatching false
        sp.edit().putString("restarts", (recent + now).joinToString(",")).apply()
        true
    }.getOrDefault(false)

    private fun files(d: File): List<File> = d.listFiles()
        ?.filter { it.isFile && it.name.startsWith(STAMP) && it.name.endsWith(".txt") }
        ?.sortedByDescending { runCatching { it.lastModified() }.getOrDefault(0L) }
        ?: emptyList()

    private fun appVersion(ctx: Context): String = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "${pi.versionName} (${pi.longVersionCode})"
    }.getOrDefault("--")
}
