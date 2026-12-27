package com.yibiaotong.cluster.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yibiaotong.cluster.core.crash.CrashLog
import java.io.File

/**
 * 崩溃日志页：列出 7 天内（最多 20 条 / 1MB）的闪退记录，可整条查看、一键复制发给开发者。
 * 这里是唯一能拿到堆栈的地方——APK 没有连电脑的环境，靠它定位「打开一会儿就闪退」。
 */
@Composable
fun CrashLogScreen() {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(CrashLog.list(ctx)) }
    var sel by remember { mutableStateOf<File?>(items.firstOrNull()) }
    var text by remember { mutableStateOf(sel?.let { CrashLog.read(it) } ?: "") }
    var tip by remember { mutableStateOf<String?>(null) }

    fun reload() {
        runCatching { CrashLog.cleanup(ctx) }
        items = CrashLog.list(ctx)
        if (sel != null && sel !in items) sel = items.firstOrNull()
        if (sel == null) sel = items.firstOrNull()
        text = sel?.let { CrashLog.read(it) } ?: ""
    }

    fun share(files: List<File>) {
        if (files.isEmpty()) { tip = "没有可分享的日志"; return }
        val uris = files.mapNotNull { CrashLog.uriFor(ctx, it) }
        if (uris.isEmpty()) { tip = "分享失败：拿不到文件地址"; return }
        runCatching {
            val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "text/plain"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                putExtra(Intent.EXTRA_SUBJECT, "智能无线仪表 崩溃日志")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(i, "把崩溃日志发给我"))
            tip = "选豆包/微信发出即可"
        }.onFailure { tip = "分享失败：${it.message}" }
    }

    fun copy(s: String, label: String) {
        if (s.isBlank()) { tip = "没有可复制的内容"; return }
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("崩溃日志", s))
            tip = label
        }.onFailure { tip = "复制失败：${it.message}" }
    }

    Column(
        Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "闪退时自动记下完整堆栈，保留 ${CrashLog.KEEP_DAYS} 天（最多 20 条 / 1MB，超了从最旧的删）。" +
                "选中一条点「复制这条」，粘给我就能定位问题。",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { reload(); tip = "已刷新" }) { Text("刷新") }
            OutlinedButton(onClick = { copy(text, "已复制这条，去粘给我") }) { Text("复制这条") }
            OutlinedButton(onClick = { copy(items.joinToString("\n\n") { CrashLog.read(it) }, "已复制全部") }) {
                Text("复制全部")
            }
            TextButton(onClick = {
                runCatching { CrashLog.clear(ctx) }
                sel = null; text = ""; items = emptyList(); tip = "已清空"
            }) { Text("清空") }
        }

        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { share(items) }) { Text("分享日志") }
            OutlinedButton(onClick = {
                val f = sel ?: items.firstOrNull()
                if (f == null) { tip = "没有可导出的日志"; return@OutlinedButton }
                tip = runCatching { CrashLog.exportLatestToDownload(ctx, f) }.getOrNull()
                    ?.let { "已导出：$it" } ?: "导出失败"
            }) { Text("另存到下载目录") }
        }

        // 目录说明：主人要能自己用文件管理翻到
        Text(
            CrashLog.whereText(ctx),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        tip?.let {
            Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }

        if (items.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("还没有崩溃记录", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            return@Column
        }

        // 列表（新的在前）
        Column(
            Modifier.fillMaxWidth().height(150.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items.forEach { f ->
                val on = f == sel
                Row(
                    Modifier.fillMaxWidth()
                        .background(
                            if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable {
                            sel = f; text = CrashLog.read(f); tip = null
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        CrashLog.label(f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "  " + CrashLog.brief(f),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1
                    )
                    Text("${(f.length() / 1024).coerceAtLeast(1)}KB", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // 正文
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .background(Color(0xCCFFFFFF), RoundedCornerShape(14.dp))
                .padding(12.dp)
        ) {
            Text(
                text.ifBlank { "（空）" },
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF1B2A38),
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            )
        }
    }
}
