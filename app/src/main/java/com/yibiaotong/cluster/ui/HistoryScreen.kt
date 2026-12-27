package com.yibiaotong.cluster.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yibiaotong.cluster.data.Telemetry
import com.yibiaotong.cluster.data.track.TrackMeta
import com.yibiaotong.cluster.data.track.TrackMode
import com.yibiaotong.cluster.data.track.TrackPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.tan

/**
 * 「导航与轨迹」页（按 1.0 的结构重构，功能对齐）：
 * 头部「标题 + GPS 状态 + 存为历史 + 重置轨迹」→ 分段「本次骑行 / 历史记录(N)」。
 * 本次骑行：里程大数 + 最高/平均/时长/轨迹点 2×2 + 起点终点 + 高德导航。
 * 历史记录：每条一张卡（日期、起止、里程、时长/均速/最高/轨迹点、轨迹 ›、×）。
 */
@Composable
fun HistoryScreen(vm: DashViewModel, t: Telemetry, session: DashViewModel.Session, landscape: Boolean = true) {
    val tracks by vm.tracks.collectAsState()
    val active by vm.activeTrack.collectAsState()
    val autoRec by vm.autoRecord.collectAsState()
    val deltaDays by vm.deltaDays.collectAsState()
    var tab by remember { mutableStateOf(0) }
    var open by remember { mutableStateOf<TrackMeta?>(null) }
    // 压差记录里点某一天 → 进二级页看这一天峰值的全部参数（alpha88）
    var openDelta by remember { mutableStateOf<com.yibiaotong.cluster.data.track.DeltaDay?>(null) }
    // 轨迹详情 / 压差详情都是更深一层：侧滑/返回键先收回详情，回到列表
    BackHandler(enabled = open != null || openDelta != null) {
        if (openDelta != null) openDelta = null else open = null
    }

    val curDelta = openDelta
    if (curDelta != null) {
        DeltaDetail(curDelta, onBack = { openDelta = null })
        return
    }
    val cur = open
    if (cur != null) {
        TrackDetail(vm, cur, onBack = { open = null })
        return
    }

    val titleSp = if (landscape) 30 else 26
    Column(Modifier.fillMaxSize()) {
        // 标题行照 1.0 的 .tp-head（30px/800 + 12px 副标题）。
        // 横屏宽（896dp）标题 + GPS 状态 + 两枚按钮一行放得下；竖屏只有 411dp，
        // 26sp 的「导航与轨迹」+「GPS · 已锁定」+ 两枚按钮会把最后一枚挤出屏幕，
        // 所以竖屏把按钮单独放第二行右对齐（系统字体放大时也不会顶出去）。
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("导航与轨迹", fontSize = titleSp.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.width(10.dp))
            Text(
                if (t.gpsReady) "GPS · 已锁定" else "GPS · 未定位",
                fontSize = 12.sp,
                color = if (t.gpsReady) MaterialTheme.colorScheme.primary
                else PageSkin.dim,
                modifier = Modifier.padding(bottom = 2.dp)
            )
            if (landscape) {
                Spacer(Modifier.weight(1f))
                // 没有正在记录的骑行时这两个按钮直接置灰（不再是「看着能点、点了只弹提示」）
                MiniBtn("存为历史", enabled = active != null, height = 38.dp, fontSize = 12) { vm.stopTrack() }
                Spacer(Modifier.width(6.dp))
                MiniBtn("重置轨迹", enabled = active != null, height = 38.dp, fontSize = 12) { vm.discardTrack() }
            }
        }
        if (!landscape) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MiniBtn("存为历史", enabled = active != null, height = 38.dp, fontSize = 12) { vm.stopTrack() }
                Spacer(Modifier.width(6.dp))
                MiniBtn("重置轨迹", enabled = active != null, height = 38.dp, fontSize = 12) { vm.discardTrack() }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SegTab("本次骑行", tab == 0, Modifier.weight(1f)) { tab = 0 }
            SegTab(
                if (tracks.isEmpty()) "历史记录" else "历史记录  ${tracks.size}",
                tab == 1, Modifier.weight(1f)
            ) { tab = 1 }
            SegTab("压差记录", tab == 2, Modifier.weight(1f)) { tab = 2 }
        }

        if (tab == 0) {
            RideTab(vm, t, session, active, autoRec)
        } else if (tab == 2) {
            DeltaTab(deltaDays, t.deltaMv, onOpen = { openDelta = it })
        } else if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    "还没有历史。开了自动记录后骑出去就会自动生成一段；也可以点「手动开始记录」，回来再「存为历史」。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item { Spacer(Modifier.height(10.dp)) }
                items(tracks) { m ->
                    RecordCard(m, onOpen = { open = m }, onDelete = { vm.deleteTrack(m.id) })
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun SegTab(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else Color(0x99FFFFFF))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color(0xFFFFFFFF) else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ------------------------------------------------------------------ 本次骑行

/**
 * 压差记录页：每天只记当天出现过的最大压差（数据来自 BMS 真实 0x11 帧，落盘 DeltaStore）。
 * 顶部两块：今日峰值 / 历史最高；下面按日期倒序列出每天峰值（时间、最高/最低单体序号与电压）。
 */
@Composable
private fun DeltaTab(
    days: List<com.yibiaotong.cluster.data.track.DeltaDay>,
    liveMv: Int?,
    onOpen: (com.yibiaotong.cluster.data.track.DeltaDay) -> Unit = {}
) {
    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    val todayPeak = days.firstOrNull { it.day == today }
    val best = days.maxByOrNull { it.mv }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 今日：已落盘峰值；实时帧有压差就顺带显示当前值
            StatBox(
                if (liveMv != null) "今日峰值（当前 $liveMv mV）" else "今日峰值",
                todayPeak?.mv?.toString() ?: "--",
                "mV",
                Modifier.weight(1f)
            )
            StatBox(
                if (best != null) "历史最高 · ${best.day}" else "历史最高",
                best?.mv?.toString() ?: "--",
                "mV",
                Modifier.weight(1f)
            )
        }
        if (days.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    "还没有压差记录。连上 BMS 收到 0x11 帧后，会自动记下当天出现过的最大压差；没有数据就是 --，不补数。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return
        }
        val hm = remember { SimpleDateFormat("HH:mm", Locale.US) }
        LazyColumn(
            Modifier.fillMaxSize().padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(days) { d ->
                // 整张卡可点：进二级页看这一天峰值时刻的全部参数（alpha88）
                Column(
                    Modifier.fillMaxWidth()
                        .clip(PageSkin.cardShape)
                        .background(PageSkin.cardBrush)
                        .border(1.dp, PageSkin.cardStroke, PageSkin.cardShape)
                        .clickable { onOpen(d) }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(d.day, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (d.day == today) "今天 · " + hm.format(Date(d.ts)) else hm.format(Date(d.ts)),
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        DeltaKindTag(d.dynamic)
                        if (d.dynamic != null) Spacer(Modifier.width(6.dp))
                        Text(
                            "${d.mv} mV",
                            fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                            color = if (d.mv >= 50) Color(0xFFC2410C) else MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (d.maxMv > 0 && d.minMv > 0)
                            "最高 #${d.maxIdx} ${d.maxMv} mV · 最低 #${d.minIdx} ${d.minMv} mV"
                        else "最高/最低单体：--",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (d.powerW != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "当时 " + deltaPowerText(d.powerW) +
                                (d.ampA?.let { " · " + deltaAmpText(it) } ?: ""),
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "点开看全部参数 ›",
                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            item {
                Text(
                    "动态 / 静态按当时瞬时功率判定：|功率| ≥ ${com.yibiaotong.cluster.data.track.DeltaStore.DYNAMIC_POWER_MIN_W.toInt()} W 为动态压差" +
                        "（有大功率运行），< ${com.yibiaotong.cluster.data.track.DeltaStore.DYNAMIC_POWER_MIN_W.toInt()} W 为静态压差（没有大功率运行）。" +
                        "点任意一天看那一次峰值的全部参数。",
                    fontSize = 10.5.sp, color = PageSkin.dim, lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp, bottom = 16.dp)
                )
            }
        }
    }
}

/** 压差工况小标签：动态（有大功率运行）/ 静态（没有大功率运行）；功率未知就不画 */
@Composable
private fun DeltaKindTag(dynamic: Boolean?) {
    val text: String
    val tint: Color
    when (dynamic) {
        true -> { text = "动态"; tint = Color(0xFFB26A00) }
        false -> { text = "静态"; tint = Color(0xFF6B7A89) }
        else -> return
    }
    Text(
        text, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = tint,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

// 压差工况数值的统一格式（列表卡与详情页共用，避免两处写法不一样）
private fun deltaPowerText(w: Double): String {
    val r = Math.round(w)
    return if (r == 0L) "0 W" else "$r W"
}
private fun deltaAmpText(a: Double): String =
    if (Math.abs(a) < 0.05) "0.0 A" else String.format(Locale.US, "%.1f A", a)

/**
 * 压差详情（alpha88）：某一天峰值的全部记录参数。
 * 数值全部来自峰值那一帧的真实读数；旧记录（alpha87 及以前）没有采的字段显示 --，不补。
 */
@Composable
private fun DeltaDetail(d: com.yibiaotong.cluster.data.track.DeltaDay, onBack: () -> Unit) {
    @Composable
    fun roundBtn(onClick: () -> Unit, content: @Composable () -> Unit) {
        Box(
            Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color(0x99FFFFFF))
                .border(1.dp, Color(0xCCFFFFFF), androidx.compose.foundation.shape.CircleShape)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) { content() }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            roundBtn(onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回",
                    tint = PageSkin.btnText, modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                "压差详情 · " + SimpleDateFormat("MM月dd日 HH:mm:ss", Locale.US).format(Date(d.ts)),
                fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f)
            )
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GroupCard(
                "压差", listOf(
                    "峰值压差" to "${d.mv} mV",
                    "工况" to when (d.dynamic) {
                        true -> "动态压差（当时有大功率运行）"
                        false -> "静态压差（当时没有大功率运行）"
                        null -> "--（这一帧没有功率读数）"
                    },
                    "判定依据" to (d.powerW?.let {
                        "当时瞬时功率 ${deltaPowerText(it)}（|功率| ${if (d.dynamic == true) "≥" else "<"} " +
                            "${com.yibiaotong.cluster.data.track.DeltaStore.DYNAMIC_POWER_MIN_W.toInt()} W）"
                    } ?: "--"),
                    "日期" to d.day,
                    "时刻" to SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(d.ts))
                )
            )
            GroupCard(
                "最高 / 最低单体", listOf(
                    "最高单体" to if (d.maxMv > 0) "#${d.maxIdx} · ${d.maxMv} mV" else "--",
                    "最低单体" to if (d.minMv > 0) "#${d.minIdx} · ${d.minMv} mV" else "--",
                    "单体串数" to (d.cellCount?.let { "$it 串" } ?: "--")
                )
            )
            GroupCard(
                "当时工况", listOf(
                    "瞬时功率" to (d.powerW?.let {
                        deltaPowerText(it) + (d.powerSrc?.let { s -> "（$s）" } ?: "")
                    } ?: "--"),
                    "电流" to (d.ampA?.let { deltaAmpText(it) } ?: "--"),
                    "总电压" to (d.voltV?.let { String.format(Locale.US, "%.1f V", it) } ?: "--"),
                    "SOC" to (d.soc?.let { "$it%" } ?: "--"),
                    "车速" to (d.speedKmh?.let { String.format(Locale.US, "%.1f km/h", it) } ?: "--"),
                    "电池温度" to if (d.tempMaxC != null || d.tempMinC != null)
                        "最高 ${d.tempMaxC?.let { "$it ℃" } ?: "--"} · 最低 ${d.tempMinC?.let { "$it ℃" } ?: "--"}"
                    else "--"
                )
            )
            Text(
                "以上都是出现这个压差峰值那一帧的真实读数（同一时刻），没有读数就显示 --，不补数。" +
                    "alpha87 及以前记下的旧条目没有采「当时工况」，只显示压差与单体。",
                fontSize = 11.sp, color = PageSkin.dim, lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun RideTab(
    vm: DashViewModel,
    t: Telemetry,
    session: DashViewModel.Session,
    active: TrackMeta?,
    autoRec: Boolean
) {
    // 1 秒一跳的时钟只放在「本次骑行」这一页里：以前挂在 HistoryScreen 上，切到「历史记录」后还在
    // 每秒重组整棵树（记录一多就白白掉帧）。
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val ctx = LocalContext.current
    // 起点/终点只在 track id 变化时读一次文件，别每秒读；读盘放 IO 线程，不在组合期卡主线程
    val pts by produceState(initialValue = emptyList<TrackPoint>(), active?.id) {
        val id = active?.id
        value = if (id == null) emptyList() else withContext(Dispatchers.IO) { vm.loadTrackPoints(id) }
    }
    val a = active
    val distKm = a?.distanceKm ?: t.tripKm.toDouble()
    val maxSp = a?.maxSpeedKmh ?: session.maxSpeedKmh
    val avgSp = a?.avgSpeedKmh
        ?: if (session.speedSamples > 0) (session.speedSum / session.speedSamples).toFloat() else null
    val secs = ((now - (a?.startedAt ?: session.startedAt)) / 1000L).coerceAtLeast(0L)
    val pointCount = a?.points ?: 0
    val startP = pts.firstOrNull()
    // 终点优先用实时定位（一直在动），没有就退回最后落盘的那个点
    val endText = t.lastLat?.let { la -> t.lastLon?.let { lo -> String.format(Locale.US, "%.5f,%.5f", la, lo) } }
        ?: pts.lastOrNull()?.let { String.format(Locale.US, "%.5f,%.5f", it.lat, it.lon) }
        ?: "--"

    var navText by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Text(
            if (a != null) (if (a.mode == TrackMode.MANUAL) "正在记录 · 手动" else "正在记录 · 自动")
            else "本次骑行（自打开 App 起累计）",
            fontSize = 12.sp,
            color = if (a != null) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(PageSkin.cardBrush)
                .border(1.dp, PageSkin.cardStroke, RoundedCornerShape(18.dp))
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Text("本次里程", fontSize = 13.sp, color = PageSkin.dim)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    String.format(Locale.US, "%.2f", distKm),
                    fontSize = 52.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "km", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatBox("最高时速", maxSp?.let { String.format(Locale.US, "%.1f", it) } ?: "--", "km/h", Modifier.weight(1f))
                StatBox("平均时速", avgSp?.let { String.format(Locale.US, "%.1f", it) } ?: "--", "km/h", Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatBox("记录时长", durText(secs), "", Modifier.weight(1f))
                StatBox("轨迹点", "$pointCount", "个", Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            // 起点 / 终点各占一行：以前挤在同一个 Row 里，坐标一长在窄屏上会把「终点」两字顶出卡片
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("起点 ", fontSize = 11.sp, color = PageSkin.dim)
                Text(
                    startP?.let { String.format(Locale.US, "%.5f,%.5f", it.lat, it.lon) } ?: "--",
                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("终点 ", fontSize = 11.sp, color = PageSkin.dim)
                Text(endText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(PageSkin.cardBrush)
                .border(1.dp, PageSkin.cardStroke, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("自动记录里程", fontSize = 14.sp)
                Text(
                    "在动（≥5km/h 或位移 ≥30m）自动开记，停车 90 秒且走出 100m 自动收尾。",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = autoRec, onCheckedChange = { vm.setAutoRecord(it) })
        }

        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(PageSkin.cardBrush)
                .border(1.dp, PageSkin.cardStroke, RoundedCornerShape(18.dp))
                .padding(14.dp)
        ) {
            Text("高德导航", fontSize = 13.sp, color = PageSkin.dim)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = navText,
                    onValueChange = { navText = it },
                    singleLine = true,
                    placeholder = { Text("纬度,经度 如 23.12800,113.34000", fontSize = 12.sp) },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { goAmap(vm, ctx, navText, t, bike = true) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) { Text("骑行", fontSize = 13.sp, color = Color(0xFFFFFFFF)) }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(onClick = { goAmap(vm, ctx, navText, t, bike = false) }) {
                    Text("驾车", fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "留空就用当前定位当终点。跳转需要机子里装了高德地图，没装会提示。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (active == null) {
            OutlinedButton(onClick = { vm.startManualTrack() }, modifier = Modifier.fillMaxWidth()) {
                Text("手动开始记录")
            }
        } else {
            OutlinedButton(onClick = { vm.stopTrack() }, modifier = Modifier.fillMaxWidth()) {
                Text("结束并保存")
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun StatBox(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Column(
        modifier.background(Color(0x99FFFFFF), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    unit, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 历史记录卡

@Composable
private fun RecordCard(m: TrackMeta, onOpen: () -> Unit, onDelete: () -> Unit) {
    val dayFmt = remember { SimpleDateFormat("MM月dd日", Locale.CHINA) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
    var confirm by remember(m.id) { mutableStateOf(false) }

    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(PageSkin.cardBrush)
            .border(1.dp, PageSkin.cardStroke, shape)
            .clickable { onOpen() }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dayFmt.format(Date(m.startedAt)), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "${timeFmt.format(Date(m.startedAt))} → ${timeFmt.format(Date(m.endedAt))}" +
                        if (m.mode == TrackMode.AUTO) "  · 自动" else "  · 手动",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (confirm) Color(0x33D7263D) else Color(0x80FFFFFF))
                    .clickable { if (confirm) onDelete() else confirm = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = if (confirm) "确认删除" else "删除",
                    tint = if (confirm) Color(0xFFD7263D) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(String.format(Locale.US, "%.2f", m.distanceKm), fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(4.dp))
            Text(
                "km", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            Spacer(Modifier.weight(1f))
            MiniStat("时长", durText(m.secs))
            Spacer(Modifier.width(12.dp))
            MiniStat("均速", m.avgSpeedKmh?.let { String.format(Locale.US, "%.1f", it) } ?: "--")
            Spacer(Modifier.width(12.dp))
            MiniStat("最高", m.maxSpeedKmh?.let { String.format(Locale.US, "%.1f", it) } ?: "--")
            Spacer(Modifier.width(12.dp))
            MiniStat("轨迹点", "${m.points}")
        }
        if (confirm) {
            Spacer(Modifier.height(6.dp))
            Text("再点一次 × 确认删除这一段（不可恢复）", fontSize = 11.sp, color = Color(0xFFD7263D))
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = { onOpen() },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)
            ) { Text("轨迹 ›", fontSize = 12.sp) }
            Spacer(Modifier.weight(1f))
            Text(
                m.energyWh?.let { String.format(Locale.US, "电耗 %.1f Wh", it) } ?: "电耗 --",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column {
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

// ------------------------------------------------------------------ 轨迹详情

@Composable
private fun TrackDetail(vm: DashViewModel, meta: TrackMeta, onBack: () -> Unit) {
    var points by remember(meta.id) { mutableStateOf<List<TrackPoint>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(meta.id) { points = withContext(Dispatchers.IO) { vm.loadTrackPoints(meta.id) } }

    // 头部与设置二级页同一套：34dp 圆形返回钮 + 20sp/800 标题；右侧删除钮同款圆形
    @Composable
    fun roundBtn(onClick: () -> Unit, content: @Composable () -> Unit) {
        Box(
            Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color(0x99FFFFFF))
                .border(1.dp, Color(0xCCFFFFFF), androidx.compose.foundation.shape.CircleShape)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) { content() }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            roundBtn(onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回",
                    tint = PageSkin.btnText, modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                SimpleDateFormat("MM月dd日 HH:mm", Locale.US).format(Date(meta.startedAt)),
                fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            roundBtn({
                if (confirmDelete) {
                    vm.deleteTrack(meta.id); onBack()
                } else confirmDelete = true
            }) {
                Icon(
                    Icons.Filled.Close, contentDescription = "删除",
                    tint = if (confirmDelete) Color(0xFFD7263D) else PageSkin.btnText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (confirmDelete) {
            Text(
                "再点一次 × 确认删除这一段（不可恢复）",
                fontSize = 12.sp, color = Color(0xFFD7263D),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val pts = points
            when {
                pts == null -> Text(
                    "读取轨迹中…", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                pts.size < 2 -> Text(
                    "这段只有 ${pts.size} 个定位点，画不出轨迹（可能刚开就断了）。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> TrackMap(pts, Modifier.fillMaxWidth().aspectRatio(1.7f).clip(RoundedCornerShape(16.dp)))
            }
            GroupCard(
                "里程与速度", listOf(
                    "行驶里程" to String.format(Locale.US, "%.2f km", meta.distanceKm),
                    "行驶时长" to durText(meta.secs),
                    "最高车速" to (meta.maxSpeedKmh?.let { String.format(Locale.US, "%.1f km/h", it) } ?: "--"),
                    "平均车速" to (meta.avgSpeedKmh?.let { String.format(Locale.US, "%.1f km/h", it) } ?: "--"),
                    "轨迹点" to "${meta.points} 个"
                )
            )
            GroupCard(
                "电耗与电压", listOf(
                    "累计电耗" to (meta.energyWh?.let { String.format(Locale.US, "%.1f Wh", it) } ?: "--"),
                    "百公里电耗" to (meta.whPerKm?.let { String.format(Locale.US, "%.1f Wh/km", it) } ?: "--"),
                    "最低电压" to (meta.voltMin?.let { String.format(Locale.US, "%.2f V", it) } ?: "--"),
                    "最高电压" to (meta.voltMax?.let { String.format(Locale.US, "%.2f V", it) } ?: "--")
                )
            )
            Text(
                "电耗按电池算：∫(保护板总压 × 保护板电流)·dt（放电为正、回充为负，即净耗电），只在保护板电压与电流同时有值的时刻计入；拿不到就是 --。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ------------------------------------------------------------------ 高德跳转 / 格式化

private fun parseLatLon(s: String): Pair<Double, Double>? {
    val parts = s.trim().split(',', '，', ' ').map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size < 2) return null
    val la = parts[0].toDoubleOrNull() ?: return null
    val lo = parts[1].toDoubleOrNull() ?: return null
    if (la < -90 || la > 90 || lo < -180 || lo > 180) return null
    return la to lo
}

/** 唤起高德：先试 amapuri 路径规划（区分骑行 t=3 / 驾车 t=0），再退 androidamap；都没装就提示。
 *  坐标是 GPS 的 WGS-84，高德要 GCJ-02，必须先用 wgs2gcj 换算（1.0 openAmapByMode0 同一做法），
 *  否则终点会整体偏几百米。 */
private fun goAmap(vm: DashViewModel, ctx: Context, text: String, t: Telemetry, bike: Boolean) {
    val p = parseLatLon(text)
    val la0 = p?.first ?: t.lastLat
    val lo0 = p?.second ?: t.lastLon
    if (la0 == null || lo0 == null) {
        vm.showToastPublic("还没有定位，先填终点坐标")
        return
    }
    val (la, lo) = wgs2gcj(la0, lo0)
    val dlat = String.format(Locale.US, "%.6f", la)
    val dlon = String.format(Locale.US, "%.6f", lo)
    val mode = if (bike) 3 else 0
    val candidates = listOf(
        "amapuri://route/plan/?sourceApplication=yibiaotong&dlat=$dlat&dlon=$dlon&dname=终点&dev=0&t=$mode",
        "androidamap://route?sourceApplication=yibiaotong&dlat=$dlat&dlon=$dlon&dname=终点&dev=0&t=$mode",
        "androidamap://navi?sourceApplication=yibiaotong&lat=$dlat&lon=$dlon&dev=0&style=2"
    )
    for (u in candidates) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: Exception) {
            // 换下一种 scheme
        }
    }
    vm.showToastPublic("没找到高德地图，装好后再点一次", 6_000L)
}

/** 时长文案：不足 1 小时「17分」，满 1 小时「1时05分」（分钟补齐两位，别出现「1时5分」这种歪写法） */
private fun durText(sec: Long): String {
    val s = sec.coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    return if (h > 0) "${h}时${m.toString().padStart(2, '0')}分" else "${m}分"
}

// ------------------------------------------------------------------ 地图

/** 底图源：高德（国内可达，GCJ-02 坐标）优先；OSM 只作兜底（海外可达、WGS-84） */
private enum class TileSource(val key: String, val label: String) {
    AMAP("amap", "© 高德地图"),
    OSM("osm", "© OpenStreetMap")
}

private object TileCache {
    private val mem = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()
    private fun k(src: TileSource, z: Int, x: Int, y: Int) = "${src.key}/$z/$x/$y"

    fun peek(src: TileSource, z: Int, x: Int, y: Int): ImageBitmap? = mem[k(src, z, x, y)]

    private const val AMAP_UA = "Mozilla/5.0 (Linux; Android) yibiaotong-cluster/2.0"
    private const val OSM_UA = "yibiaotong-cluster/2.0 (Android dashboard)"

    private fun fetchOne(urlStr: String, ua: String): ByteArray? = runCatching {
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", ua)
        c.connectTimeout = 3500
        c.readTimeout = 3500
        if (c.responseCode != 200) null else c.inputStream.use { it.readBytes() }
    }.getOrNull()

    /**
     * 高德有 webrd01~04 四台瓦片机：**四台同时问**，谁先回来用谁。
     * 之前是一台一台串行试（每台 5s 超时 × 4 = 一张最多卡 20 秒），断网时整屏要等好几分钟才转「无瓦片」。
     */
    private suspend fun fetchAmap(z: Int, x: Int, y: Int): ByteArray? = kotlinx.coroutines.coroutineScope {
        val jobs = listOf("webrd01", "webrd02", "webrd03", "webrd04").map { host ->
            async(Dispatchers.IO) {
                fetchOne(
                    "https://$host.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=$x&y=$y&z=$z",
                    AMAP_UA
                )?.takeIf { it.size > 512 }
            }
        }
        jobs.awaitAll().firstOrNull { it != null }
    }

    private suspend fun fetchOsm(z: Int, x: Int, y: Int): ByteArray? =
        withContext(Dispatchers.IO) {
            fetchOne("https://tile.openstreetmap.org/$z/$x/$y.png", OSM_UA)
        }

    suspend fun load(ctx: Context, src: TileSource, z: Int, x: Int, y: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        mem[k(src, z, x, y)]?.let { return@withContext it }
        val f = File(ctx.cacheDir, "tiles/${src.key}/${z}_${x}_${y}.png")
        val bytes = if (f.exists()) runCatching { f.readBytes() }.getOrNull() else {
            val b = when (src) {
                TileSource.AMAP -> fetchAmap(z, x, y)
                TileSource.OSM -> fetchOsm(z, x, y)
            }
            if (b != null) runCatching {
                f.parentFile?.mkdirs()
                f.writeBytes(b)
            }
            b
        }
        val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
        bmp?.also { mem[k(src, z, x, y)] = it }
    }
}

/**
 * WGS-84 → GCJ-02（高德等国内底图用的火星坐标）。
 * 标准公开算法，用于把 GPS 轨迹对齐到高德瓦片上；不改变轨迹本身的记录。
 */
private fun wgs2gcj(lat: Double, lon: Double): Pair<Double, Double> {
    val a = 6378245.0
    val ee = 0.00669342162296594323
    fun tLat(x: Double, y: Double): Double {
        var r = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x))
        r += (20.0 * sin(6.0 * x * Math.PI) + 20.0 * sin(2.0 * x * Math.PI)) * 2.0 / 3.0
        r += (20.0 * sin(y * Math.PI) + 40.0 * sin(y / 3.0 * Math.PI)) * 2.0 / 3.0
        r += (160.0 * sin(y / 12.0 * Math.PI) + 320 * sin(y * Math.PI / 30.0)) * 2.0 / 3.0
        return r
    }
    fun tLon(x: Double, y: Double): Double {
        var r = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x))
        r += (20.0 * sin(6.0 * x * Math.PI) + 20.0 * sin(2.0 * x * Math.PI)) * 2.0 / 3.0
        r += (20.0 * sin(x * Math.PI) + 40.0 * sin(x / 3.0 * Math.PI)) * 2.0 / 3.0
        r += (150.0 * sin(x / 12.0 * Math.PI) + 300.0 * sin(x / 30.0 * Math.PI)) * 2.0 / 3.0
        return r
    }
    val dLat = tLat(lon - 105.0, lat - 35.0)
    val dLon = tLon(lon - 105.0, lat - 35.0)
    val radLat = lat / 180.0 * Math.PI
    var magic = sin(radLat)
    magic = 1 - ee * magic * magic
    val sq = Math.sqrt(magic)
    val dLat2 = (dLat * 180.0) / ((a * (1 - ee)) / (magic * sq) * Math.PI)
    val dLon2 = (dLon * 180.0) / (a / sq * cos(radLat) * Math.PI)
    return (lat + dLat2) to (lon + dLon2)
}

/** 画图用的坐标点（已按底图坐标系换算过） */
private data class Gpt(val lat: Double, val lon: Double)

private fun lon2tileX(lon: Double, z: Int): Double = (lon + 180.0) / 360.0 * (1 shl z)

private fun lat2tileY(lat: Double, z: Int): Double {
    val r = Math.toRadians(lat)
    return (1.0 - ln(tan(r) + 1.0 / cos(r)) / Math.PI) / 2.0 * (1 shl z)
}

/**
 * 轨迹地图：OSM 瓦片 + 折线 + 起终点。
 * 有瓦片时右下角标 © OpenStreetMap；拿不到就画网格折线并写明「无瓦片」，不假装是地图。
 */
@Composable
private fun TrackMap(points: List<TrackPoint>, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var src by remember(points) { mutableStateOf(TileSource.AMAP) }
    // 高德瓦片是 GCJ-02，得把 GPS 的 WGS-84 换算过去，否则折线会整体偏几百米
    val pts = remember(points, src) {
        if (src == TileSource.OSM) points.map { Gpt(it.lat, it.lon) }
        else points.map { val (a, b) = wgs2gcj(it.lat, it.lon); Gpt(a, b) }
    }
    BoxWithConstraints(modifier.background(Color(0xFFE6EDF7))) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val minLat = pts.minOf { it.lat }
        val maxLat = pts.maxOf { it.lat }
        val minLon = pts.minOf { it.lon }
        val maxLon = pts.maxOf { it.lon }

        val zoom = remember(pts, wPx, hPx) {
            var chosen = 4
            for (z in 17 downTo 4) {
                val xs = pts.map { lon2tileX(it.lon, z) * 256 }
                val ys = pts.map { lat2tileY(it.lat, z) * 256 }
                if (xs.max() - xs.min() <= wPx * 0.80f && ys.max() - ys.min() <= hPx * 0.80f) {
                    chosen = z
                    break
                }
            }
            chosen
        }
        val originX = lon2tileX((minLon + maxLon) / 2, zoom) * 256 - wPx / 2.0
        val originY = lat2tileY((minLat + maxLat) / 2, zoom) * 256 - hPx / 2.0

        var tilesReady by remember(zoom, pts, src) { mutableStateOf(0) }

        LaunchedEffect(zoom, pts, src, wPx, hPx) {
            val n = 1 shl zoom
            val x0 = floor(originX / 256).toInt()
            val x1 = ceil((originX + wPx) / 256).toInt() + 1
            val y0 = floor(originY / 256).toInt()
            val y1 = ceil((originY + hPx) / 256).toInt() + 1
            // 要用的瓦片全部并行拉（每块 3.5s 超时），断网也最多等一个超时周期
            val coords = ArrayList<Pair<Int, Int>>()
            for (tx in x0..x1) for (ty in y0..y1) {
                if (ty < 0 || ty >= n) continue
                coords.add((((tx % n) + n) % n) to ty)
            }
            val loaded = kotlinx.coroutines.coroutineScope {
                coords.map { (wx, ty) ->
                    async { if (TileCache.load(ctx, src, zoom, wx, ty) != null) 1 else 0 }
                }.awaitAll().sum()
            }
            tilesReady = loaded
            // 高德一张都没下来（比如没网/被拦），退回 OSM 再试一次
            if (loaded == 0 && src == TileSource.AMAP) src = TileSource.OSM
        }

        Canvas(Modifier.fillMaxSize()) {
            val n = 1 shl zoom
            val x0 = floor(originX / 256).toInt()
            val x1 = ceil((originX + wPx) / 256).toInt() + 1
            val y0 = floor(originY / 256).toInt()
            val y1 = ceil((originY + hPx) / 256).toInt() + 1
            for (tx in x0..x1) for (ty in y0..y1) {
                if (ty < 0 || ty >= n) continue
                val wx = ((tx % n) + n) % n
                val bmp = TileCache.peek(src, zoom, wx, ty) ?: continue
                drawImage(
                    image = bmp,
                    dstOffset = IntOffset((tx * 256 - originX).toInt(), (ty * 256 - originY).toInt()),
                    dstSize = IntSize(257, 257)
                )
            }
            if (tilesReady == 0) {
                val step = 40f
                var gx = 0f
                while (gx < size.width) {
                    drawLine(Color(0x14000000), Offset(gx, 0f), Offset(gx, size.height), 1f)
                    gx += step
                }
                var gy = 0f
                while (gy < size.height) {
                    drawLine(Color(0x14000000), Offset(0f, gy), Offset(size.width, gy), 1f)
                    gy += step
                }
            }

            val path = Path()
            pts.forEachIndexed { i, p ->
                val px = (lon2tileX(p.lon, zoom) * 256 - originX).toFloat()
                val py = (lat2tileY(p.lat, zoom) * 256 - originY).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, Color(0x332B4A6B), style = Stroke(width = 7f, cap = StrokeCap.Round))
            drawPath(path, Color(0xFFD95A00), style = Stroke(width = 4f, cap = StrokeCap.Round))

            fun mark(p: Gpt, color: Color) {
                val px = (lon2tileX(p.lon, zoom) * 256 - originX).toFloat()
                val py = (lat2tileY(p.lat, zoom) * 256 - originY).toFloat()
                drawCircle(Color(0xFFFFFFFF), radius = 8f, center = Offset(px, py))
                drawCircle(color, radius = 5f, center = Offset(px, py))
            }
            mark(pts.first(), Color(0xFF12732F))
            mark(pts.last(), Color(0xFFBE2018))

            val metersPerPx = 156543.03392 * cos(Math.toRadians((minLat + maxLat) / 2)) / (1 shl zoom)
            val barPx = (pickBar((metersPerPx * size.width * 0.25f).toFloat()) / metersPerPx)
                .toFloat().coerceAtMost(size.width * 0.6f)
            val by = size.height - 18f
            drawLine(Color(0xCC22303C), Offset(14f, by), Offset(14f + barPx, by), 3f)
        }
        Text(
            if (tilesReady > 0) src.label else "无瓦片（网络不通）· 仅折线",
            fontSize = 10.sp, color = Color(0xFF22303C),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 3.dp)
        )
    }
}

private fun pickBar(meters: Float): Float = when {
    meters >= 5000 -> 5000f
    meters >= 2000 -> 2000f
    meters >= 1000 -> 1000f
    meters >= 500 -> 500f
    meters >= 200 -> 200f
    meters >= 100 -> 100f
    meters >= 50 -> 50f
    else -> 20f
}
