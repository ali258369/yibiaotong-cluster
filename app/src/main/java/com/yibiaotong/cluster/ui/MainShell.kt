package com.yibiaotong.cluster.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.yibiaotong.cluster.data.Telemetry
import com.yibiaotong.cluster.data.ble.BleLog
import com.yibiaotong.cluster.data.ble.BlePairingGate
import com.yibiaotong.cluster.data.cloud.HelloPower
import com.yibiaotong.cluster.data.cloud.SwapCloud
import com.yibiaotong.cluster.ui.theme.SkinOrig
import com.yibiaotong.cluster.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 应用外壳：Material 3 的 NavigationRail / NavigationBar（作为浮层，不挤压仪表背景）。
 *
 * 宽屏（≥ 700dp 且横向）走**侧边栏**，窄屏/竖屏走**低栏**，
 * 四个分区把「看板 / 明细 / 历史 / 设置」分开放，不再全挤在一块画布里。
 */
@Composable
fun ClusterApp(vm: DashViewModel, onRequestPermissions: () -> Unit = {}) {
    val telemetry0 by vm.telemetry.collectAsState()
    val cloudState by SwapCloud.state.collectAsState()
    // 云端数据只挂到 Telemetry 的三个 cloud* 字段上，绝不覆盖蓝牙 BMS 的同名字段（SOC 卡会标「小哈云端」）
    val telemetry = remember(telemetry0, cloudState) {
        val b = cloudState.batteries.firstOrNull { it.batteryNo == cloudState.picked }
        telemetry0.copy(
            cloudSoc = cloudState.snapshot?.soc,
            cloudAt = cloudState.fetchedAt,
            cloudBattery = b?.batteryNo ?: cloudState.picked,
            cloudType = b?.batteryType
        )
    }
    // 有保存的登录态就每 3 分钟自动刷新一次（页面看不看得到都刷，切回 4G 页时数据就是新的）
    LaunchedEffect(cloudState.session?.token) {
        if (cloudState.session == null) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.withContext(Dispatchers.IO) { SwapCloud.refreshBlocking() }
            kotlinx.coroutines.delay(180_000L)
        }
    }
    val scale by vm.uiScale.collectAsState()
    val session by vm.session.collectAsState()
    val toast by vm.toast.collectAsState()
    val insetXLand by vm.insetXLand.collectAsState()
    val insetYLand by vm.insetYLand.collectAsState()
    val insetXPort by vm.insetXPort.collectAsState()
    val insetYPort by vm.insetYPort.collectAsState()
    val insetLeftLand by vm.insetLeftLand.collectAsState()
    val insetRightLand by vm.insetRightLand.collectAsState()
    val insetLeftPort by vm.insetLeftPort.collectAsState()
    val insetRightPort by vm.insetRightPort.collectAsState()
    val respectCutout by vm.respectCutout.collectAsState()
    val themeMode by vm.themeMode.collectAsState()

    val bgLandPath by vm.bgLand.collectAsState()
    val bgPortPath by vm.bgPort.collectAsState()
    val bgDim by vm.bgDim.collectAsState()
    val cardAlpha by vm.cardAlpha.collectAsState()
    val frost by vm.frost.collectAsState()
    val lyric by vm.lyric.collectAsState()
    val weatherFxOn by vm.weatherFx.collectAsState()
    val wxDay by vm.wxDay.collectAsState()
    val accFx by vm.accFx.collectAsState()
    val accFxOn by vm.accFxOn.collectAsState()
    val dashSkin by vm.dashSkin.collectAsState()
    val coverBgOn by vm.coverBg.collectAsState()
    val lyricOn by vm.lyricOn.collectAsState()
    val cover by vm.cover.collectAsState()
    // 横/竖屏各一套：原图给铺底，磨砂版给玻璃卡取块
    val bgLandSet = rememberBackgroundSet(bgLandPath, frost)
    val bgPortSet = rememberBackgroundSet(bgPortPath, frost)
    // 有专辑封面时，卡片要模糊封面那张图（1.0 的 backdrop-filter 语义）
    val coverFrosted = rememberFrosted(cover, frost)

    val cfg = LocalConfiguration.current
    val wide = cfg.screenWidthDp >= 700 && cfg.screenWidthDp > cfg.screenHeightDp * 1.15f
    var dest by remember { mutableStateOf(Dest.Dash) }

    // 底栏/侧栏自动隐藏：只在「仪表」页生效——2 秒停手自动收，点屏幕切换显隐；
    // 其余四页常显、点哪里都不动它，绝不干扰各页自己的操作。
    var navVisible by remember { mutableStateOf(true) }
    var lastTouchAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val autoHideNav = dest == Dest.Dash

    fun touch() {
        lastTouchAt = System.currentTimeMillis()
        navVisible = true
    }

    // 自动隐藏只是「视觉上滑走」：底栏/侧栏仍然占着自己的位置（不折叠布局），
    // 否则每次显隐都会改变内容区尺寸 → 仪表整页重排、卡片跟着跳。
    val navHide by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (navVisible) 0f else 1f,
        animationSpec = tween(220),
        label = "navHide"
    )

    androidx.compose.runtime.LaunchedEffect(autoHideNav) {
        if (!autoHideNav) {
            navVisible = true
            return@LaunchedEffect
        }
        while (true) {
            kotlinx.coroutines.delay(200)
            if (navVisible && System.currentTimeMillis() - lastTouchAt >= NAV_IDLE_MS) navVisible = false
        }
    }
    androidx.compose.runtime.LaunchedEffect(dest) { if (dest == Dest.Dash) touch() }

    // 系统返回 / 侧滑返回：**不再退出到桌面**（车机上退出去就看不到仪表了）。
    // 规则是逐级回退：任意分区 → 仪表；设置二级页 / 轨迹详情这些更深的一层各自注册了
    // 更靠内的 BackHandler（Compose 里后注册者优先），会先把那一层收掉。
    BackHandler(enabled = true) {
        if (dest != Dest.Dash) dest = Dest.Dash
    }

    // 系统异形屏（圆角 / 刘海 / 挖孔 / 前摄空位）：**直接读系统 displayCutout，四边分开用**（见 ui/Cutout.kt）。
    // 以前是「左右取较大值、上下取较大值」再对称加边距——车机常只报一边，结果整幅画面被顶歪；
    // 现在左边只吃左边的量、上边只吃上边的量。设置里的开关只留着「万一某台车机报得离谱」临时关掉用。
    val cutRaw = rememberCutoutInsets()
    val cut = if (respectCutout) cutRaw else CutoutInsets.NONE
    // 当前是哪个方向，就吃哪个方向那一套边距（横屏管横屏、竖屏管竖屏）
    val landscape = cfg.screenWidthDp >= cfg.screenHeightDp
    val insetX = if (landscape) insetXLand else insetXPort
    val insetY = if (landscape) insetYLand else insetYPort
    // 左边距 / 右边距分开（横屏、竖屏各一套）
    val insetL = if (landscape) insetLeftLand else insetLeftPort
    val insetR = if (landscape) insetRightLand else insetRightPort
    // 实际边距 = 系统挖孔 + 滑块值。滑块允许负值（-40~40dp）：负 = 把内容往外扩 / 抵消挖孔多出来的边。
    // 四页的「真边距」可以为负（用 insetPad 允许内容伸到屏幕边甚至屏外）；浮层只能用非负的 pad*。
    val rawL = cut.left + insetL
    val rawR = cut.right + insetR
    val rawT = cut.top + insetY
    val rawB = cut.bottom + insetY
    val padL = maxOf(0f, rawL)
    val padR = maxOf(0f, rawR)
    val padT = maxOf(0f, rawT)
    val padB = maxOf(0f, rawB)
    // 仍在用的对称值：只给「居中对齐的浮层」用（toast / 快捷圆钮 / 底栏），它们不区分左右
    val padX = maxOf(padL, padR)
    val padY = maxOf(padT, padB)

    // 竖屏摄像头空位（dp）。尺子与布局 1 的竖屏版面完全同一把：DashLayout.portrait 的顶栏起点就是
    // `y = 64u`、u = min(宽/720, 高/1568)，屏幕正中那一块从顶到 64u 都不放东西 —— 那就是车机竖起来时
    // 前摄的位置。仪表自己不用这份值（版面里已经留了），其余四页以前只有用户滑块的 insetY（出厂 0），
    // 标题和第一张卡会直接顶进摄像头底下；这里给它们补同一份空位，且只加在顶部、只在竖屏。
    val camTopDp = if (!landscape) 64f * minOf(cfg.screenWidthDp / 720f, cfg.screenHeightDp / 1568f) else 0f

    Surface(color = Color(0xFF05070A), modifier = Modifier.fillMaxSize()) {
        // 安全边距（布局设置里的左右/上下边距）只吃**界面内容**，不吃壁纸：
        // 之前它挂在这个根 Box 上，壁纸跟着一起缩，屏幕最外侧就露出一圈 #05070A 的「灰条」。
        // 现在根节点不内缩，边距分别下发给：仪表内容（edgePadX/Y，背景仍铺满）+ 其余四页 + 侧栏/底栏。
        Box(
            Modifier.fillMaxSize()
                // 最外层先看一遍触摸（Initial 通道，不消费），点一下或滑动都能把底栏叫回来
                .pointerInput(wide, dest) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            // 只有仪表页才接管触摸；其他页面完全不碰 navVisible，也不消费事件
                            if (dest == Dest.Dash && e.changes.any { it.pressed }) {
                                val pos = e.changes.first().position
                                // 点在底栏/侧栏自己身上：保持显示并重新计时，别把正在点的项藏掉
                                val barPx = if (wide) 88.dp.toPx() else 80.dp.toPx()
                                val onBar = if (wide) pos.x <= barPx else pos.y >= size.height - barPx
                                lastTouchAt = System.currentTimeMillis()
                                navVisible = if (onBar) true else !navVisible
                            }
                        }
                    }
                }
        ) {
            // 导航栏实测尺寸（dp）：写死的 80dp 只是首帧兜底，真机上按实际测量值让位
            var barPx by remember { mutableIntStateOf(0) }
            var railPx by remember { mutableIntStateOf(0) }
            val den = LocalDensity.current.density.coerceAtLeast(0.1f)
            val barFullDp = (if (barPx > 0) barPx.toFloat() else NAV_BAR_DP * den) / den
            val railFullDp = (if (railPx > 0) railPx.toFloat() else NAV_RAIL_DP * den) / den

            // 底栏/侧边栏是**浮层**：仪表铺满整屏、底栏滑走时露出仪表本身（不是一条黑边）。
            // 让位量 = 导航实测尺寸 ×（1 - navHide）：
            //  · 导航完整露出（navHide=0）→ 让位量 = 整条宽度/高度，内容一点都不被压；
            //  · 导航收起（navHide=1）→ 让位量 = 0，内容区平滑长到屏幕最底；
            // 中间态按同一条 220ms 曲线连续变化，不会突然跳。
            val barDp = if (wide) 0f else barFullDp * (1f - navHide)
            val railDp = if (wide) railFullDp * (1f - navHide) else 0f

            Box(Modifier.fillMaxSize()) {
                // 非仪表页（连接 / 数据 / 历史 / 设置）的底：浅冷白 → 淡蓝 + 三团光斑。
                // 底栏是液态玻璃，要透出点颜色才像玻璃（纯黑底上玻璃永远是灰的）。
                if (dest != Dest.Dash) IosPageBackdrop(Modifier.fillMaxSize())
                when (dest) {
                    // 仪表是「按图纸画」的表面：锁 fontScale=1，系统字体放大也不会把字撑出卡片。
                    // 它不参与 padding 让位，靠 insetStartDp / insetBottomDp 自己避让，背景才能铺满整屏。
                    Dest.Dash -> androidx.compose.runtime.CompositionLocalProvider(
                        LocalDensity provides androidx.compose.ui.unit.Density(
                            LocalDensity.current.density, 1f
                        )
                    ) {
                        val set = if (landscape) bgLandSet else bgPortSet
                        if (dashSkin == Magi.SKIN) {
                            // 动漫皮肤 MAGI ORG-01：自己一套像素复古版面，不用背景图/磨砂/歌词条（参考图里没有这些）
                            MagiDashScreen(
                                telemetry = telemetry,
                                uiScale = scale,
                                modifier = Modifier.fillMaxSize(),
                                insetStartDp = railDp,
                                insetBottomDp = barDp,
                                edgePadLDp = insetL,
                                edgePadRDp = insetR,
                                edgePadYDp = insetY,
                                cutout = CutoutInsets.NONE,
                                background = set.sharp,
                                bgDim = bgDim,
                                weatherFxOn = weatherFxOn,
                                wxDay = wxDay
                            )
                        } else DashboardScreen(
                                telemetry = telemetry,
                                uiScale = scale,
                                skin = SkinOrig,
                                modifier = Modifier.fillMaxSize(),
                                background = set.sharp,
                                bgDim = bgDim,
                                frosted = set.frosted,
                                frostedCover = coverFrosted,
                                cardAlpha = cardAlpha,
                                lyric = lyric,
                                cover = cover,
                                insetStartDp = railDp,
                                insetBottomDp = barDp,
                                weatherFxOn = weatherFxOn,
                                wxDay = wxDay,
                                themeMode = themeMode,
                                accFx = accFx,
                                accFxOn = accFxOn,
                                edgePadLDp = insetL,
                                edgePadRDp = insetR,
                                edgePadYDp = insetY,
                                cutout = CutoutInsets.NONE
                            )
                    }
                    // 其余四页是列表类页面：静态让位给导航（底栏/侧栏收起时这一条就是页面自己的黑底，看不出来）。
                    // 顶部比其余三边多一份 camTopDp（竖屏摄像头空位，横屏为 0）；用户滑块给的 padY 照旧两边都算，
                    // 与仪表「padY + 64u」同一条公式。
                    else -> Box(
                        Modifier.fillMaxSize()
                            .insetPad(
                                start = rawL.dp, top = (maxOf(cut.top, camTopDp) + insetY).dp,
                                end = rawR.dp, bottom = rawB.dp
                            )
                            .padding(
                                start = if (wide) railFullDp.dp else 0.dp,
                                bottom = if (wide) 0.dp else barFullDp.dp
                            ),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        // 1.0 的 `.tpane > * { width:100%; max-width:900px }`（3915~3916 行）：
                        // 宽屏上其余页面内容居中收在 900dp 内，不再一行字从最左拉到 1500dp 外。
                        // 四页统一套 iOS 浅色色板（白底深字 + iOS 蓝主色）：字色/开关/滑块/输入框全部跟着浅色走。
                        MaterialTheme(colorScheme = IosLightScheme) {
                            // 不显式给 contentColor 的话，不写 color 的 Text 会继承外层深色 Surface 的浅色字 → 白底白字看不见。
                            // 这里用 Surface(Transparent, 深墨) 把 LocalContentColor 压回深色。
                            Surface(color = Color.Transparent, contentColor = IosLightScheme.onSurface) {
                            Box(Modifier.fillMaxHeight().widthIn(max = 900.dp).fillMaxWidth()) {
                                when (dest) {
                                    Dest.Link -> ConnectPage(vm, telemetry, onRequestPermissions, landscape)
                                    Dest.Data -> DataPage(telemetry, landscape)
                                    Dest.History -> HistoryScreen(vm, telemetry, session, landscape)
                                    else -> SettingsPage(
                                        vm = vm, t = telemetry, scale = scale,
                                        landscape = landscape,
                                        insetL = insetL, insetR = insetR, insetY = insetY,
                                        respectCutout = respectCutout,
                                        onInsetL = { if (landscape) vm.setInsetLeftLand(it) else vm.setInsetLeftPort(it) },
                                        onInsetR = { if (landscape) vm.setInsetRightLand(it) else vm.setInsetRightPort(it) },
                                        onInsetY = { if (landscape) vm.setInsetYLand(it) else vm.setInsetYPort(it) },
                                        themeMode = themeMode
                                    )
                                }
                            }
                            }
                        }
                    }
                }

                toast?.let {
                    Text(
                        text = it,
                        color = Color(0xFFB9FFB0),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            // 竖屏顶栏是「设备胶囊 + 时间条 + 三个连接胶囊」，直接贴顶会压住时间；
                            // 且竖屏摄像头空位（camTopDp）也在顶部，toast 一起让到它下面
                            .padding(top = if (landscape) (padY + 6f).dp else (padY + camTopDp + 6f).dp)
                            .background(Color(0xCC101820), RoundedCornerShape(20.dp))
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }

                // 仪表快捷圆钮（主题明暗 / 天气特效 / 音乐背景 / 歌词条 / 加速光效）：
                // 与 Dock 栏**同一套显隐**——点屏幕出现，再点收起，跟导航一起淡出并往下滑；
                // 收起时让位量 barDp 同步归零，整列正好落在 Dock 原位。只挂在仪表页：
                // 其余四页是列表，浮一列按钮上去会压住列表项。
                if (dest == Dest.Dash) {
                    DashQuickBar(
                        themeMode = themeMode,
                        weatherFx = weatherFxOn,
                        coverBg = coverBgOn,
                        lyricOn = lyricOn,
                        accFxOn = accFxOn,
                        onTheme = {
                            val next = cycleTheme(themeMode)
                            vm.setThemeMode(next)
                            vm.showToastPublic(
                                "主题：" + when (next) {
                                    ThemeMode.DAY -> "亮色（固定）"
                                    ThemeMode.NIGHT -> "暗色（固定）"
                                    else -> "自动（白天亮色 / 夜间暗色）"
                                }
                            )
                        },
                        onWeather = {
                            vm.setWeatherFx(!weatherFxOn)
                            vm.showToastPublic(if (!weatherFxOn) "实时天气特效已开" else "实时天气特效已关")
                        },
                        onCoverBg = {
                            vm.setCoverBg(!coverBgOn)
                            vm.showToastPublic(if (!coverBgOn) "音乐背景已开：放歌时专辑封面铺满整屏" else "音乐背景已关：用你自己的背景图")
                        },
                        onLyric = {
                            vm.setLyricOn(!lyricOn)
                            vm.showToastPublic(if (!lyricOn) "歌词条已开" else "歌词条已关")
                        },
                        onAccFx = {
                            vm.setAccFxOn(!accFxOn)
                            vm.showToastPublic(if (!accFxOn) "加速光效已开" else "加速光效已关")
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = (padX + 14f).dp,
                                bottom = (padY + 14f + (if (wide) 0f else barDp)).dp
                            )
                            .graphicsLayer {
                                alpha = 1f - navHide
                                translationY = 26.dp.toPx() * navHide
                            }
                    )
                }

                // 导航浮层：画在内容之上，收起时整条滑出屏幕外并淡出
                // 液态玻璃：宽屏是左侧竖胶囊，窄屏是底部悬浮横胶囊（不是通栏，两端留空）
                if (wide) {
                    LiquidGlassRail(
                        selected = dest,
                        onSelect = { dest = it },
                        onSized = { railPx = it.width },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = padX.dp, top = padY.dp, bottom = padY.dp)
                            .fillMaxHeight()
                            .graphicsLayer {
                                alpha = 1f - navHide
                                translationX = -size.width * navHide
                            }
                    )
                } else {
                    LiquidGlassBar(
                        selected = dest,
                        onSelect = { dest = it },
                        // 实测高度 + 底边留的 10dp：让位量按「真的会压到内容的高度」算，最后一行字不会被玻璃盖住
                        onSized = { barPx = it.height + (10f * den).toInt() },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = padX.dp + 14.dp, end = padX.dp + 14.dp, bottom = padY.dp + 10.dp)
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = 1f - navHide
                                translationY = size.height * navHide
                            }
                    )
                }

                // 崩溃横幅：盖在所有页面之上，进 App 就能看到、一键分享，不用先去设置里找
                CrashBanner(
                    vm,
                    modifier = Modifier.align(Alignment.TopCenter)
                        // 竖屏顶部要避让摄像头空位（与其余四页同一条 camTopDp）
                        .padding(top = (if (landscape) 6f else camTopDp + 6f).dp)
                        .padding(horizontal = 8.dp)
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 崩溃横幅

@Composable
private fun CrashBanner(vm: DashViewModel, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prompt by vm.crashPrompt.collectAsState()
    val p = prompt ?: return
    val files = remember(p.at) { com.yibiaotong.cluster.core.crash.CrashLog.list(ctx) }
    val label = remember(p.at) { files.firstOrNull()?.let { com.yibiaotong.cluster.core.crash.CrashLog.label(it) } ?: "" }
    Row(
        modifier.fillMaxWidth()
            .background(Color(0xF27A1F1F), RoundedCornerShape(14.dp))
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "上次闪退了 · $label",
                color = Color(0xFFFFE8E8), fontSize = 13.sp, fontWeight = FontWeight.SemiBold
            )
            Text(
                "日志已存，点「分享」直接发给我（也可去 下载/智能无线仪表崩溃日志）",
                color = Color(0xFFE8C8C8), fontSize = 11.sp, maxLines = 2
            )
        }
        TextButton(onClick = {
            val uris = files.mapNotNull { com.yibiaotong.cluster.core.crash.CrashLog.uriFor(ctx, it) }
            if (uris.isNotEmpty()) {
                runCatching {
                    ctx.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                type = "text/plain"
                                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                                putExtra(Intent.EXTRA_SUBJECT, "智能无线仪表 崩溃日志")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            },
                            "把崩溃日志发给我"
                        )
                    )
                }
            }
        }) { Text("分享", color = Color(0xFFFFD9D9), fontWeight = FontWeight.SemiBold) }
        TextButton(onClick = { vm.dismissCrashPrompt() }) { Text("知道了", color = Color(0xFFD9B8B8), fontSize = 12.sp) }
    }
}

// ------------------------------------------------------------------ 连接页（扫描区 + 选择区）

@Composable
private fun ConnectPage(vm: DashViewModel, t: Telemetry, onRequestPermissions: () -> Unit, landscape: Boolean) {
    val found by vm.found.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val boundCtrl by vm.boundCtrl.collectAsState()
    val boundBms by vm.boundBms.collectAsState()
    val autoCtrl by vm.autoCtrl.collectAsState()
    val autoBms by vm.autoBms.collectAsState()
    var q by remember { mutableStateOf("") }
    // 未命名设备（广播里没名字、连上也读不到名的那种）默认折起来：
    // 十几台「未命名设备」会把真正那台淹掉；折叠不等于藏死，点一行就能摊开
    var showUnnamed by remember { mutableStateOf(false) }
    var noteOpen by remember { mutableStateOf(false) }
    var listOpen by remember { mutableStateOf(false) }
    val titleSp = if (landscape) 30 else 26

    // 搜索：按名称或 MAC 过滤（设备多的时候不用一条条翻）
    val hit = remember(found, q) {
        val k = q.trim()
        if (k.isEmpty()) found
        else found.filter {
            (it.name ?: "").contains(k, ignoreCase = true) ||
                it.address.contains(k, ignoreCase = true) ||
                it.services.any { s -> s.contains(k, ignoreCase = true) }
        }
    }
    // 同一 MAC 出现多行（中继器克隆地址、广播名不同）时，每行都打「同 MAC ×N」标签，
    // 与 1.0 真源 b211 一样，避免误以为扫到的是同一台
    val sameMac = remember(found) {
        found.groupingBy { it.address.uppercase() }.eachCount()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageHead("连接", "蓝牙 BMS · 凌博控制器", titleSp)

        // 1.0 的 .conn-grid：横屏两列（1fr 1fr）、竖屏上下叠成一列
        if (landscape) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.weight(1f)) {
                    MergedLinkCard(
                        bmsAddr = boundBms, bmsName = t.bmsName, bmsReady = t.bmsReady, bmsAuto = autoBms,
                        ctrlAddr = boundCtrl, ctrlName = t.ctrlName, ctrlReady = t.ctrlReady, ctrlAuto = autoCtrl,
                        onBmsConnect = { vm.connectBms() }, onBmsDisconnect = { vm.disconnectBms() },
                        onBmsForget = vm::forgetBms,
                        onCtrlConnect = { vm.connectController() }, onCtrlDisconnect = { vm.disconnectController() },
                        onCtrlForget = vm::forgetController
                    )
                }
                // 横屏右边这里原先是独立的连接日志卡，现已并进左边的蓝牙链路卡
                Box(Modifier.weight(1f)) {
                    GCard {
                        Text("蓝牙扫描", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "扫描在下面「蓝牙扫描 · 搜索设备」里；电池、控制器、连接日志现在都在左边同一张卡里。",
                            fontSize = 11.5.sp, color = PageSkin.dim, lineHeight = 18.sp
                        )
                    }
                }
            }
        } else {
            MergedLinkCard(
                bmsAddr = boundBms, bmsName = t.bmsName, bmsReady = t.bmsReady, bmsAuto = autoBms,
                ctrlAddr = boundCtrl, ctrlName = t.ctrlName, ctrlReady = t.ctrlReady, ctrlAuto = autoCtrl,
                onBmsConnect = { vm.connectBms() }, onBmsDisconnect = { vm.disconnectBms() },
                onBmsForget = vm::forgetBms,
                onCtrlConnect = { vm.connectController() }, onCtrlDisconnect = { vm.disconnectController() },
                onCtrlForget = vm::forgetController
            )
        }

        // 1.0 的 .conn-note：默认收成一行，点了才展开（否则连接页光说明就占半屏）
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .clickable { noteOpen = !noteOpen }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("蓝牙连接说明", fontSize = 12.sp, color = PageSkin.dim, modifier = Modifier.weight(1f))
                Text(
                    if (noteOpen) "收起" else "展开", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (noteOpen) {
                Text(
                    "蓝牙连接由系统 BLE 完成：先授权附近设备，再点连接。BMS 自动匹配设备上的「可写 / 可通知」特征对（如 FF00 下的 FF01 通知、FF02 写），控制器走 0x22 读 FOC。" +
                        "状态全部来自设备回帧：收到帧才叫「已连接」，蓝牙连上但还没回帧只显示「蓝牙已连上，等待数据…」。",
                    fontSize = 12.sp, color = PageSkin.dim, lineHeight = 19.sp
                )
            }
        }

        // ---- 蓝牙扫描（照 1.0 b207 的 .conn-scan 卡） ----
        GCard {
            Text("蓝牙扫描 · 搜索设备", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    scanning -> "正在扫描…（20 秒后自动停）"
                    found.isNotEmpty() -> "扫描结束，共 ${found.size} 台；点行尾的「控制器」或「电池」绑定并直连"
                    else -> "未开始扫描"
                },
                fontSize = 12.sp,
                color = if (scanning) MaterialTheme.colorScheme.primary else PageSkin.dim
            )
            Spacer(Modifier.height(10.dp))
            // 四个动作两行两列摆齐（以前横着滚，窄屏上「清空列表」要划一下才看得到）
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniBtn(
                    if (scanning) "正在扫描…" else "开始扫描（20 秒）",
                    Modifier.weight(1f), primary = true, enabled = !scanning, height = 40.dp, fontSize = 12
                ) { vm.startScan() }
                MiniBtn("停止", Modifier.weight(1f), enabled = scanning, height = 40.dp, fontSize = 12) { vm.stopScan() }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniBtn("按已绑定直连", Modifier.weight(1f), height = 40.dp, fontSize = 12) { vm.connectController(); vm.connectBms() }
                MiniBtn("清空列表", Modifier.weight(1f), enabled = found.isNotEmpty(), height = 40.dp, fontSize = 12) { vm.clearScan() }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                placeholder = { Text("搜索：设备名 / MAC，支持模糊", fontSize = 13.sp) },
                singleLine = true,
                trailingIcon = {
                    if (q.isNotEmpty()) {
                        TextButton(onClick = { q = "" }) { Text("清空", fontSize = 12.sp) }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "扫描结果（${found.size}）" + (if (q.isNotBlank()) "　匹配 ${hit.size} 台" else ""),
                    fontSize = 12.sp, color = PageSkin.dim, modifier = Modifier.weight(1f)
                )
                if (found.isNotEmpty()) {
                    Text("已绑定置顶", fontSize = 11.sp, color = PageSkin.dim)
                }
            }
            Spacer(Modifier.height(4.dp))
            if (hit.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (q.isNotBlank()) "没有匹配的设备，换个关键词"
                        else if (scanning) "正在搜索附近的 BMS 与控制器…"
                        else "点「开始扫描」搜索附近的 BMS 与控制器",
                        fontSize = 12.sp, color = PageSkin.dim
                    )
                }
            } else {
                fun isBound(f: com.yibiaotong.cluster.data.ble.BleLink.Found) =
                    f.address.equals(boundBms, ignoreCase = true) ||
                        f.address.equals(boundCtrl, ignoreCase = true)
                val named = hit.filter { !it.name.isNullOrBlank() }.sortedBy { if (isBound(it)) 0 else 1 }
                val unnamed = hit.filter { it.name.isNullOrBlank() }.sortedBy { if (isBound(it)) 0 else 1 }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    named.take(if (listOpen) 60 else 8).forEach { f ->
                        DeviceRow(
                            name = f.name ?: "未命名设备",
                            address = f.address,
                            rssi = f.rssi,
                            services = f.services,
                            sameMac = sameMac[f.address.uppercase()] ?: 1,
                            bound = isBound(f),
                            onAsCtrl = { vm.bindController(f.address) },
                            onAsBms = { vm.bindBms(f.address) }
                        )
                    }
                    // 命名设备多于 8 台时给一行「展开全部」，默认不把整屏铺满
                    if (named.size > 8) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .clickable { listOpen = !listOpen }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (listOpen) "收起（共 ${named.size} 台）" else "还有 ${named.size - 8} 台 · 展开全部",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (unnamed.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(PageSkin.fill)
                                .border(1.dp, PageSkin.cardStroke, RoundedCornerShape(12.dp))
                                .clickable { showUnnamed = !showUnnamed }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "未命名设备 ${unnamed.size} 台",
                                fontSize = 12.sp, color = PageSkin.dim,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                if (showUnnamed) "收起" else "展开",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (showUnnamed) {
                            unnamed.take(60).forEach { f ->
                                DeviceRow(
                                    name = "未命名设备",
                                    address = f.address,
                                    rssi = f.rssi,
                                    services = f.services,
                                    sameMac = sameMac[f.address.uppercase()] ?: 1,
                                    bound = isBound(f),
                                    onAsCtrl = { vm.bindController(f.address) },
                                    onAsBms = { vm.bindBms(f.address) }
                                )
                            }
                        }
                    }
                }
            }
        }

        GpsPermCard(vm, t, onRequestPermissions)
        Spacer(Modifier.height(16.dp))
    }
}

/**
 * 电池与控制器合并成一张卡：两行各自一条链路（点 + 名称 + 状态 + MAC + 连接/断开/解除）。
 * 合并的理由是这两个链路本来就是一套动作，分开占两块屏不如上下两行看得清。
 */
@Composable
private fun MergedLinkCard(
    bmsAddr: String?, bmsName: String?, bmsReady: Boolean, bmsAuto: Boolean,
    ctrlAddr: String?, ctrlName: String?, ctrlReady: Boolean, ctrlAuto: Boolean,
    onBmsConnect: () -> Unit, onBmsDisconnect: () -> Unit, onBmsForget: () -> Unit,
    onCtrlConnect: () -> Unit, onCtrlDisconnect: () -> Unit, onCtrlForget: () -> Unit
) {
    GCard {
        Text(
            "蓝牙链路", fontSize = 15.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(10.dp))
        LinkRow(
            "电池 BMS", bmsAddr, bmsName, bmsReady, bmsAuto,
            onBmsConnect, onBmsDisconnect, onBmsForget
        )
        HorizontalDivider(
            Modifier.padding(vertical = 10.dp),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
        LinkRow(
            "控制器", ctrlAddr, ctrlName, ctrlReady, ctrlAuto,
            onCtrlConnect, onCtrlDisconnect, onCtrlForget
        )
        HorizontalDivider(
            Modifier.padding(vertical = 10.dp),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
        // 配对弹窗拦截的实时状态（只在安卓 11 及以下显示）：主人截图就能看出拦截有没有在跑、
        // 收到几次、有没有被系统挡住——不用先点「开始记录」再导出日志。
        if (BlePairingGate.supported()) {
            val ps by BlePairingGate.status.collectAsState()
            Text(BlePairingGate.statusLine(ps), fontSize = 11.sp, color = PageSkin.dim)
            Spacer(Modifier.height(8.dp))
        }
        // 第三段：连接日志。三条链路（电池 / 控制器 / 日志）在同一块玻璃里，页面也短一截
        BleLogSection()
    }
}

/** 合并卡里的一行链路 */
@Composable
private fun LinkRow(
    title: String,
    boundAddr: String?,
    linkName: String?,
    ready: Boolean,
    autoSearching: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onForget: () -> Unit
) {
    val stateText = when {
        ready -> "已连接" + (linkName?.let { " · $it" } ?: "")
        linkName != null -> "蓝牙已连上，等待数据…"
        autoSearching -> "正在自动搜索已绑定设备…"
        else -> "未连接"
    }
    val dotColor = when {
        ready -> PageSkin.dotOn
        linkName != null || autoSearching -> Color(0xFFE08A00)
        else -> PageSkin.dotOff
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusDot(dotColor, on = ready || linkName != null)
        Spacer(Modifier.width(9.dp))
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.weight(1f))
        if (boundAddr != null) {
            Text(
                "解除绑定", fontSize = 12.sp, color = PageSkin.dim,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onForget() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    Text(
        stateText, fontSize = 12.sp,
        color = when {
            ready -> MaterialTheme.colorScheme.primary
            linkName != null || autoSearching -> Color(0xFFB26A00)
            else -> PageSkin.dim
        }
    )
    Spacer(Modifier.height(2.dp))
    Text(
        if (boundAddr != null) "已绑定 $boundAddr" else "未绑定（会按名字自动扫）",
        fontSize = 11.sp, color = PageSkin.dim
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MiniBtn(
            if (autoSearching && linkName == null) "搜索中…（点一下重置）" else "连接",
            Modifier.weight(1f), primary = true, height = 36.dp, fontSize = 13
        ) { onConnect() }
        MiniBtn(
            "断开", Modifier.weight(1f), enabled = ready || linkName != null,
            height = 36.dp, fontSize = 13
        ) { onDisconnect() }
    }
}

/**
 * 连接日志卡：记录蓝牙链路的真实过程，可暂停、可清空、可导出成 txt 再发给豆包。
 * 记的是「实际发生了什么」——状态码原值、选中的 GATT 服务与特征、每帧原始字节，不做任何推断。
 */
/**
 * 连接日志（原来是一张独立卡片，主人要求「控制器和蓝牙合并到一个框里」后改成蓝牙链路卡里的一段）：
 * 默认只占一行状态 + 三个按钮，日志区 132dp（点「展开」变 320dp），不再让连接页被日志撑长。
 */
@Composable
private fun BleLogSection() {
    val ctx = LocalContext.current
    val ver by BleLog.version.collectAsState()
    var recording by remember { mutableStateOf(BleLog.enabled) }
    var expand by remember { mutableStateOf(false) }
    val lines = remember(ver, expand) { BleLog.snapshot(if (expand) 300 else 12) }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "连接日志", fontSize = 14.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.weight(1f))
            Text(
                (if (recording) "记录中" else "未记录") + " · ${BleLog.count()} 行",
                fontSize = 11.sp, color = if (recording) Color(0xFF12803A) else PageSkin.dim
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniBtn(
                if (recording) "停止记录" else "开始记录",
                Modifier.weight(1f), primary = recording, height = 34.dp, fontSize = 12
            ) {
                if (recording) {
                    BleLog.add("LOG", "停止记录")
                    recording = false
                    BleLog.enabled = false
                } else {
                    recording = true
                    BleLog.enabled = true
                    BleLog.add("LOG", "开始记录")
                }
            }
            MiniBtn("导出并复制", Modifier.weight(1f), height = 34.dp, fontSize = 12) {
                try {
                    val f = BleLog.export(ctx)
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("仪表连接日志", f.readText()))
                    Toast.makeText(
                        ctx, "已复制到剪贴板（${BleLog.count()} 行），直接粘贴发我就行", Toast.LENGTH_SHORT
                    ).show()
                } catch (e: Exception) {
                    Toast.makeText(ctx, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            MiniBtn("清空", Modifier.weight(1f), height = 34.dp, fontSize = 12) {
                BleLog.clear()
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.fillMaxWidth()
                .height(if (expand) 320.dp else 132.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xB3F1F6FD))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
        ) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (lines.isEmpty()) {
                    Text(
                        if (recording) "已开始记录：现在去点「连接」，这里会逐行出现实际发生的事"
                        else "未记录：先点「开始记录」再去连蓝牙，才会开始记",
                        fontSize = 10.sp, color = PageSkin.dim
                    )
                } else {
                    lines.forEach { l ->
                        Text(
                            l, fontSize = 9.5.sp, color = Color(0xFF0F7A34),
                            fontFamily = FontFamily.Monospace, lineHeight = 13.sp
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "默认不记录，点「开始记录」才记；点「导出并复制」会把日志复制到剪贴板，直接粘贴发我就行。",
                fontSize = 10.5.sp, color = PageSkin.dim, lineHeight = 16.sp,
                modifier = Modifier.weight(1f)
            )
            Text(
                if (expand) "收起" else "展开",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { expand = !expand }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

/** 定位与权限：状态全部来自系统真实查询，不做假提示 */
@Composable
private fun GpsPermCard(vm: DashViewModel, t: Telemetry, onRequestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    val tick by vm.permVersion.collectAsState()
    val granted = remember(tick) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }
    val providerOn = remember(tick) {
        try {
            (ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
                ?.isProviderEnabled(LocationManager.GPS_PROVIDER) ?: false
        } catch (_: Exception) {
            false
        }
    }
    // 默认只留一行摘要，权限/开关都没问题就折叠着；一旦缺权限或定位开关关着自动展开（不让问题被藏起来）
    var open by remember { mutableStateOf(false) }
    val autoOpen = !granted || !providerOn
    GCard(padH = 16.dp, padV = 14.dp) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("定位与权限", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    !granted -> "未授权"
                    !providerOn -> "定位开关已关"
                    else -> "正常"
                },
                fontSize = 11.5.sp,
                color = if (autoOpen) MaterialTheme.colorScheme.error else PageSkin.dim
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (open || autoOpen) "收起" else "展开",
                fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(8.dp))
        if (open || autoOpen) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Text("定位权限", fontSize = 13.sp, color = PageSkin.dimSoft, modifier = Modifier.weight(1f))
            Text(
                if (granted) "已授予" else "未授予",
                fontSize = 13.sp,
                color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            if (!granted) TextButton(onClick = onRequestPermissions) { Text("申请", fontSize = 12.sp) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Text("系统定位开关", fontSize = 13.sp, color = PageSkin.dimSoft, modifier = Modifier.weight(1f))
            Text(
                if (providerOn) "已打开" else "已关闭",
                fontSize = 13.sp,
                color = if (providerOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            TextButton(onClick = {
                try { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } catch (_: Exception) {}
            }) { Text("去打开", fontSize = 12.sp) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Text("卫星状态", fontSize = 13.sp, color = PageSkin.dimSoft, modifier = Modifier.weight(1f))
            val txt = when {
                !granted -> "无权限，未启动"
                !providerOn -> "定位开关关闭"
                t.gpsReady -> "已定位"
                else -> "已启动，搜星中"
            }
            Text(txt, fontSize = 13.sp, color = PageSkin.value)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "时速来源在「设置 → 速度与轮径」里选：霍尔＝控制器转速 × 周长（不需要 GPS 就能算车速和里程）；" +
                "GPS＝卫星实测速度、按两次定位的时间差积分里程（dt 上限 5 秒）。轨迹点始终来自 GPS。",
            fontSize = 11.sp, color = PageSkin.dim, lineHeight = 18.sp
        )
        }
    }
}

@Composable
private fun DeviceRow(
    name: String,
    address: String,
    rssi: Int,
    services: List<String>,
    sameMac: Int = 1,
    /** 这台就是当前绑定的 BMS 或控制器（列表里置顶并打标，几十台里一眼能找到） */
    bound: Boolean = false,
    onAsCtrl: () -> Unit,
    onAsBms: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PageSkin.fill)
            .border(1.dp, PageSkin.hair, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 设备名不截断：名字长就折成两行（蚂蚁的 ANT@BLE24CBUB-5583、未命名的 MAC 串都在这一档），
                // 只有超过两行才裁掉多余部分 —— 原来 maxLines=1 直接省略成「ANT-BLE24…」，认不出是哪台
                Text(
                    name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 17.sp,
                    maxLines = 2, overflow = TextOverflow.Clip, softWrap = true,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (bound) {
                    Text("　已绑定", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                }
                if (sameMac > 1) {
                    Text(
                        "　同 MAC ×$sameMac",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text("$address　$rssi dBm", fontSize = 11.sp, color = PageSkin.dim)
            if (services.isNotEmpty()) {
                Text(
                    "服务 " + services.joinToString(" / "),
                    fontSize = 10.sp, color = PageSkin.dim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        MiniBtn("控制器", height = 34.dp, fontSize = 12, onClick = onAsCtrl)
        Spacer(Modifier.width(6.dp))
        MiniBtn("电池", height = 34.dp, fontSize = 12, onClick = onAsBms)
    }
}

// ------------------------------------------------------------------ 数据明细页

@Composable
private fun DataPage(t: Telemetry, landscape: Boolean) {
    val titleSp = if (landscape) 30 else 26

    // 顶部四块大数字（1.0 的 .data-grid / .dcell：电池电压、电池电流、SOC、控制器温度）
    // 全部直取 Telemetry，没有就是 "--"（dcell 里只放纯数字，单位单独画小字）
    val num1: (Double?) -> String = { v -> v?.let { String.format(Locale.US, "%.1f", it) } ?: "--" }
    val tiles = listOf(
        Triple("电池电压", num1(t.voltV), "V"),
        Triple("电池电流", num1(t.ampA?.let { if (Math.abs(it) < 0.05) 0.0 else it }), "A"),
        Triple("SOC", t.soc?.toString() ?: "--", "%"),
        Triple("控制器温度", t.ecuTempC?.toString() ?: "--", "℃")
    )

    // 明细按「电池 / 控制器 / 行程与链路」三张卡分组（以前 30 多条挤在一张长卡里，找一行要翻半天）
    val battRows: List<Pair<String, String>> = listOf(
        "单体最高" to (if (t.cells.isEmpty()) "--" else String.format(Locale.US, "%.3f V", t.cellMax)),
        "单体最低" to (if (t.cells.isEmpty()) "--" else String.format(Locale.US, "%.3f V", t.cellMin)),
        "单体压差" to (t.deltaMv?.let { "$it mV" } ?: "--"),
        "串数" to (if (t.cells.isEmpty()) "--" else "${t.cells.size} 串"),
        "剩余容量" to (t.remainAh?.let { String.format(Locale.US, "%.1f Ah", it) } ?: "--"),
        "BMS 协议" to (t.bmsProto ?: "--"),
        "电池类型" to (t.chem ?: "--"),
        "额定容量（板报）" to (t.packTotalAh?.let { String.format(Locale.US, "%.1f Ah", it) } ?: "--"),
        "SOH（板报）" to (t.soh?.let { "$it %" } ?: "--"),
        "循环次数" to (t.cycles?.let { "$it 次" } ?: "--"),
        "均衡" to when {
            t.balState == null && t.balanceBits == null -> "--"
            t.balState == 4 || (t.balanceBits ?: 0L) != 0L -> "均衡中"
            else -> "未均衡"
        },
        "电池温度" to (if (t.bmsTemps.isEmpty()) "--" else t.bmsTemps.joinToString(" / ") + " ℃"),
        "充 / 放 MOS" to "${mos(t.chargeMos)} / ${mos(t.dischargeMos)}",
        // 小哈换电云端：只报电量百分比 + 编号 + 型号 + 数据多旧（接口不返回电压/电流/单体/温度）
        "小哈云端（4G）" to (
            if (t.cloudSoc == null) "--（未登录或没读到）"
            else "${t.cloudSoc}%（batteryLife）· ${t.cloudBattery ?: "--"} · ${t.cloudType ?: "--"} · ${cloudAgeText(t.cloudAt)}"
            )
    )
    val ctrlRows: List<Pair<String, String>> = listOf(
        "控制器自报电压" to (t.ctrlVoltV?.let { String.format(Locale.US, "%.1f V", it) } ?: "--"),
        "电机温度" to (t.motorTempC?.let { "$it ℃" } ?: "--"),
        "转速" to (t.rpm?.let { "$it RPM" } ?: "--"),
        "实时功率" to (t.powerW?.let { String.format(Locale.US, "%.0f W", it) } ?: "--"),
        "控制器电流" to (t.ctrlAmpA?.let { String.format(Locale.US, "%.1f A", it) } ?: "--"),
        "档位" to (t.gearIndex?.toString() ?: "--"),
        "功能位（P/定速/刹车/EBS/倒车/陡坡）" to listOf(
            t.parkOn, t.cruiseOn, t.brakeOn, t.ebsOn, t.revOn, t.hdcOn
        ).joinToString(" ") { b -> if (b == null) "--" else if (b) "1" else "0" },
        "折算车速（转速×周长）" to (t.hallKmhSigned?.let { String.format(Locale.US, "%.1f km/h", it) } ?: "--"),
        "故障位图" to (t.faultBits?.let { "0x" + it.toString(16).padStart(8, '0') } ?: "--"),
        "状态字 1 / 2" to (
            (t.stateWord1?.let { "0x" + it.toString(16).padStart(4, '0') } ?: "--") + " / " +
                (t.stateWord2?.let { "0x" + it.toString(16).padStart(2, '0') } ?: "--")
            )
    )
    val tripRows: List<Pair<String, String>> = listOf(
        "续航" to (t.rangeKm?.let { String.format(Locale.US, "%.0f km", it) } ?: "--"),
        "长线能耗" to (t.energyWhPerKm?.takeIf { it > 2f && it < 200f }?.let { String.format(Locale.US, "%.1f Wh/km", it) } ?: "--"),
        "本次里程" to String.format(Locale.US, "%.2f km", t.tripKm),
        "GPS" to (if (t.gpsReady) "已定位" else "未定位"),
        "帧计数 CTRL / BMS" to "${t.ctrlFrames} / ${t.bmsFrames}",
        "控制器链路" to when {
            t.ctrlReady -> "在线${t.ctrlName?.let { " $it" } ?: ""}"
            t.ctrlName != null -> "等待数据"
            else -> "未连接"
        },
        "电池链路" to when {
            t.bmsReady -> "在线${t.bmsName?.let { " $it" } ?: ""}"
            t.bmsName != null -> "等待数据"
            t.cloudSoc != null -> "云端在线（小哈换电）"
            else -> "未连接"
        }
    )

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageHead("数据", "实时读数 · 未收到的项显示 --", titleSp)

        // ---- 四块大数字：横屏 4 列（1.0 .data-grid repeat(4,1fr)）、竖屏 2 列（.data-grid 1fr 1fr） ----
        val tileCols = if (landscape) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(tileCols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (label, value, unit) ->
                        DataTile(label, value, unit, Modifier.weight(1f))
                    }
                    repeat(tileCols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        // ---- 明细分三组：横屏两列、竖屏一列 ----
        val rowCols = if (landscape) 2 else 1
        DataSection("电池", battRows, rowCols)
        DataSection("控制器", ctrlRows, rowCols)
        DataSection("行程与链路", tripRows, rowCols)
        Text(
            "全部字段来自控制器 0x62 帧与 BMS 各协议上报帧；读不到就是 --，不补数、不估算。",
            fontSize = 11.sp, color = PageSkin.dim
        )
        Spacer(Modifier.height(4.dp))
    }
}

/** 数据页的一组明细卡：小标题左侧一条细色带 + 组内两列明细 */
@Composable
private fun DataSection(title: String, rows: List<Pair<String, String>>, cols: Int) {
    Column(
        Modifier.fillMaxWidth()
            .clip(PageSkin.cardShape)
            .background(PageSkin.cardBrush)
            .border(1.dp, PageSkin.cardStroke, PageSkin.cardShape)
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(3.dp).height(13.dp).clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
            Spacer(Modifier.width(7.dp))
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.weight(1f))
            Text("${rows.size} 项", fontSize = 11.sp, color = PageSkin.dim)
        }
        Spacer(Modifier.height(4.dp))
        rows.chunked(cols).forEach { group ->
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                group.forEach { (k, v) -> DRow(k, v, Modifier.weight(1f)) }
                repeat(cols - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private fun mos(b: Boolean?): String = when (b) {
    true -> "通"
    false -> "断"
    null -> "--"
}

@Composable
internal fun GroupCard(title: String, rows: List<Pair<String, String>>) {
    Column(
        Modifier.fillMaxWidth()
            .clip(PageSkin.cardShape)
            .background(PageSkin.cardBrush)
            .border(1.dp, PageSkin.cardStroke, PageSkin.cardShape)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(title, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text(v, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ------------------------------------------------------------------ 设置（列表入口 -> 二级页）

private enum class SetSub(val title: String, val desc: String) {
    Layout("布局设置", "界面缩放、横竖屏边距"),
    Speed("速度与轮径", "码表时速来源（霍尔 / GPS）、轮毂周长"),
    Appearance("外观设置", "选择仪表布局样式"),
    Demo("功能演示", "用合成数据把全部动效走一遍（不写历史）"),
    Connect("连接", "控制器 / 电池保护板的连接状态与操作"),
    Hud("悬浮窗", "离开仪表时在桌面 / 导航上浮出车况竖条（1.0 的悬浮窗）"),
    Cloud4G("4G 云端（小哈）", "手机号 + 短信验证码登录，读云端电池数据"),
    Crash("崩溃日志", "闪退记录 · 7 天自动清理，可复制发我"),
    About("关于", "包信息与版本")
}

@Composable
private fun SettingsPage(
    vm: DashViewModel,
    t: Telemetry,
    scale: Float,
    landscape: Boolean,
    insetL: Float,
    insetR: Float,
    insetY: Float,
    respectCutout: Boolean,
    onInsetL: (Float) -> Unit,
    onInsetR: (Float) -> Unit,
    onInsetY: (Float) -> Unit,
    themeMode: String
) {
    var sub by remember { mutableStateOf<SetSub?>(null) }
    // 侧滑 / 返回键：先收二级页回到设置根（比外壳那层后注册，优先命中）
    BackHandler(enabled = sub != null) { sub = null }
    val spdSrc by vm.spdSrc.collectAsState()
    val wheelMm by vm.wheelMm.collectAsState()
    val speedSummary = (if (spdSrc == "hall") "霍尔（转速×周长）" else "GPS 实测") + " · 周长 ${wheelMm}mm"
    val demoOn by vm.demoMode.collectAsState()
    when (val cur = sub) {
        null -> SettingsRoot(
            t, scale, landscape, insetL, insetR, insetY, themeMode, speedSummary, demoOn,
            onTheme = { vm.setThemeMode(it) }
        ) { sub = it }
        SetSub.Speed -> SetSubPage(cur.title, onBack = { sub = null }) { SpeedSettings(vm, t) }
        SetSub.Layout -> SetSubPage(cur.title, onBack = { sub = null }) {
            LayoutSettings(vm, scale, landscape, insetL, insetR, insetY, respectCutout, onInsetL, onInsetR, onInsetY)
        }
        SetSub.Appearance -> SetSubPage(cur.title, onBack = { sub = null }) {
            AppearanceSettings(vm)
        }
        SetSub.Demo -> SetSubPage(cur.title, onBack = { sub = null }) { DemoSettings(vm) }
        SetSub.Connect -> SetSubPage(cur.title, onBack = { sub = null }) { ConnectSettings(vm, t) }
        SetSub.Hud -> SetSubPage(cur.title, onBack = { sub = null }) { HudSettings(vm) }
        SetSub.Cloud4G -> SetSubPage(cur.title, onBack = { sub = null }) { Cloud4GSettings() }
        SetSub.Crash -> SetSubPage(cur.title, onBack = { sub = null }) { CrashLogScreen() }
        SetSub.About -> SetSubPage(cur.title, onBack = { sub = null }) { AboutSettings() }
    }
}

@Composable
private fun SettingsRoot(
    t: Telemetry,
    scale: Float,
    landscape: Boolean,
    insetL: Float,
    insetR: Float,
    insetY: Float,
    themeMode: String,
    speedSummary: String,
    demoOn: Boolean,
    onTheme: (String) -> Unit,
    onOpen: (SetSub) -> Unit
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val verName = remember(ctx) {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "--"
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PageHead("设置", "智能无线仪表 · $verName", if (landscape) 30 else 26)
        // 主题快捷切换：跟手机「智能深色模式」一样，自动之外随时能手动压一手。
        // 放根页最上面，不用进二级页翻；三个胶囊就是三种模式，当前那个高亮（不画假控件，点了立刻生效）。
        Column(
            Modifier.fillMaxWidth()
                .background(PageSkin.fill, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("主题", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(
                    ThemeMode.AUTO to "自动（昼夜）",
                    ThemeMode.DAY to "亮色",
                    ThemeMode.NIGHT to "暗色"
                ).forEach { (id, name) ->
                    val on = themeMode == id
                    Text(
                        text = name,
                        fontSize = 12.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onTheme(id) }
                            .background(
                                if (on) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                            )
                            .padding(vertical = 9.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
        // 横屏两列铺开（8 个入口一屏看全，不用滚）；竖屏保持一列
        val cols = if (landscape) 2 else 1
        val items = SetSub.entries
        val summaries = items.associateWith { item ->
            when (item) {
                SetSub.Layout -> "缩放 ${(scale * 100).toInt()}% · " +
                    (if (landscape) "横屏" else "竖屏") + "边距 左 ${insetL.toInt()} / 右 ${insetR.toInt()} / 上下 ${insetY.toInt()} dp"
                SetSub.Speed -> speedSummary
                SetSub.Appearance -> "主题 " + ThemeMode.label(themeMode) + " · 加速光效 · 背景 · 歌词 · 天气"
                SetSub.Demo -> if (demoOn) "已开启 · 界面是演示数据，不写历史" else "关闭 · 用真实设备数据"
                SetSub.Connect -> buildString {
                    append("控制器 " + when {
                        t.ctrlReady -> "在线"
                        t.ctrlName != null -> "连接中"
                        else -> "未连接"
                    })
                    append(" · ")
                    append("电池 " + when {
                        t.bmsReady -> "在线"
                        t.bmsName != null -> "连接中"
                        else -> "未连接"
                    })
                }
                SetSub.Hud -> {
                    val run = com.yibiaotong.cluster.service.HudOverlay.running
                    val can = com.yibiaotong.cluster.service.HudOverlay.canDraw(ctx)
                    when {
                        run -> "运行中"
                        !can -> "缺「显示在其他应用上层」权限"
                        else -> if (ctx.let { com.yibiaotong.cluster.data.settings.SettingsStore(it).hudAuto }) "后台自动：开（离开仪表时浮出）" else "后台自动：关"
                    }
                }
                SetSub.Cloud4G -> "小哈换电（哈啰）4G 云端 · 手机号验证码登录"
                SetSub.Crash -> {
                    val n = com.yibiaotong.cluster.core.crash.CrashLog.list(ctx).size
                    if (n == 0) "没有崩溃记录" else "最近 ${n} 条（7 天后自动清）"
                }
                SetSub.About -> "智能无线仪表 · $verName"
            }
        }
        items.toList().chunked(cols).forEach { group ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                group.forEach { item ->
                    EntryRow(item.title, summaries[item] ?: item.desc, Modifier.weight(1f)) { onOpen(item) }
                }
                repeat(cols - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * 4G 云端（小哈换电 / 哈啰）设置页。
 *
 * 走的是第三方 4G 云端接口（`data/cloud/HelloPower.kt`）：
 * 手机号 + 短信验证码登录 → switchpower.user.getReceiveBatteryInfoV3（自动取电池编号）→
 * switchpower.user.getBindBatteryDetail。和蓝牙那条链路完全独立，互不影响。
 * 所有网络调用都在 IO 线程（主线程会抛 NetworkOnMainThreadException）；任何失败只显示接口原话，不编。
 */
/**
 * 悬浮窗（1.0 HudOverlay 的移植）：开关、后台自动、上层权限、当前真实状态。
 * 状态全部读真值（[com.yibiaotong.cluster.service.HudOverlay.running] / canDrawOverlays），不写死文案。
 */
@Composable
private fun HudSettings(vm: DashViewModel) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val auto by vm.hudAuto.collectAsState()
    val t by vm.telemetry.collectAsState()
    var running by remember { mutableStateOf(com.yibiaotong.cluster.service.HudOverlay.running) }
    var can by remember { mutableStateOf(com.yibiaotong.cluster.service.HudOverlay.canDraw(ctx)) }
    // 服务运行状态是进程里的静态量、权限可能刚在系统设置里授过：每半秒对一次真值
    LaunchedEffect(Unit) {
        while (true) {
            running = com.yibiaotong.cluster.service.HudOverlay.running
            can = com.yibiaotong.cluster.service.HudOverlay.canDraw(ctx)
            kotlinx.coroutines.delay(500L)
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .background(PageSkin.fill, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("离开仪表时自动浮出", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "按 Home 或切去高德导航时，把车况竖条浮在桌面上；回到仪表自动收起。" +
                            "只有控制器与电池两条链路都就绪才会弹（不弹全是 -- 的空窗），任一条断了立刻收掉。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = auto, onCheckedChange = { vm.setHudAuto(it) })
            }
            Text(
                when {
                    running -> "状态：运行中（桌面上可拖动 / 双指缩放 / 双击换档 / 单击折叠）"
                    !can -> "状态：缺「显示在其他应用上层」权限，点下面按钮去授"
                    else -> "状态：未开启"
                },
                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MiniBtn(
                if (running) "关悬浮窗" else "开悬浮窗",
                Modifier.weight(1f),
                primary = !running,
                enabled = running || can
            ) {
                if (running) com.yibiaotong.cluster.service.HudOverlay.stop(ctx)
                else {
                    val r = com.yibiaotong.cluster.service.HudOverlay.start(ctx)
                    vm.showToastPublic(
                        when (r) {
                            "ok" -> "悬浮窗已开"
                            "noperm" -> "先授予「显示在其他应用上层」权限"
                            else -> "开悬浮窗失败：$r"
                        }
                    )
                }
            }
            MiniBtn(
                if (can) "上层权限已授" else "去授上层权限",
                Modifier.weight(1f),
                primary = !can,
                enabled = !can
            ) { com.yibiaotong.cluster.service.HudOverlay.askPermission(ctx) }
        }

        Text(
            "竖条内容：● 车辆（绿=两条链路都就绪，黄=只连上一条，灰=都没连）→ 功率 / 电流 / 电量 / 续航 / 控温 / 电池温" +
                " → 7 个功能格（驻车/行驶档、定速、刹车、陡坡、档位、倒车、回收），与主仪表同一份数据；" +
                "读不到一律 --。没有时速（看导航就行）。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "明暗跟着仪表的昼夜主题走（白天白底黑字 / 夜间黑底白字）；点数：当前 " +
                (if (t.ctrlReady && t.bmsReady) "两条链路都就绪"
                else if (t.ctrlReady || t.bmsReady) "只连上一条"
                else "都未就绪（自动模式下不会弹）"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "手动点「开悬浮窗」不受链路限制（与 1.0 一致，没连上就显示 --）；但已就绪的链路一旦掉线，悬浮窗会立刻自动收掉。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Cloud4GSettings() {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    // 登录态与缓存都在 SwapCloud（落 SharedPreferences）：退出这个页面、杀进程、重启 App 回来都还在，
    // 不需要重新收验证码，进页面先用缓存秒显再后台刷新。
    val cloud by SwapCloud.state.collectAsState()
    val session = cloud.session
    val swap = cloud.batteries
    val picked = cloud.picked
    val snap = cloud.snapshot
    val rawText = cloud.raw
    var mobile by remember { mutableStateOf(cloud.session?.mobile ?: "") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember {
        mutableStateOf(
            if (cloud.session == null) "这条链路不经过蓝牙：登录后直接读小哈换电服务器上你名下的电池（电池编号自动获取，不用手填）。"
            else "已保存登录状态：进这个页面会自动刷新，退出再进来不用重新收验证码。"
        )
    }
    // 列表为空时自动跑的候选查询结果（诊断用，原样显示服务端回答）
    var probes by remember { mutableStateOf<List<HelloPower.Probe>>(emptyList()) }

    fun say(t: String) { msg = t }

    fun applyList(ls: List<HelloPower.SwapBattery>, loggedIn: Boolean) {
        SwapCloud.saveResult(ls, HelloPower.lastRaw)
        val head = if (loggedIn) "登录成功" else "已刷新"
        if (ls.isEmpty()) {
            say("$head，但这个账号下没有换电电池")
        } else {
            say("$head，读到 ${ls.size} 块换电电池（已保存，退出再进来仍然在）")
        }
    }

    // 进页面自动拉一次：有保存的登录态就直接用，一天没登录过期也没关系，服务端会回 103，界面上提示重新登录
    LaunchedEffect(Unit) {
        if (cloud.session != null && !busy) {
            busy = true
            val err = withContext(Dispatchers.IO) { SwapCloud.refreshBlocking() }
            busy = false
            say(err ?: "已用保存的登录态刷新：读到 ${SwapCloud.state.value.batteries.size} 块换电电池")
        }
    }

    // 整页可滚
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GCard {
            Text(
                "4G 云端 · 小哈换电", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(msg, fontSize = 11.5.sp, color = PageSkin.dim, lineHeight = 18.sp)
            if (cloud.sessionDead) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "服务端返回 103：这条会话已失效，需要重新收验证码登录（电池缓存还在，没删）。",
                    fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error, lineHeight = 18.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = mobile,
                    onValueChange = { v -> mobile = v.filter { it.isDigit() }.take(11) },
                    placeholder = { Text("手机号（小哈账号）", fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.weight(1f)
                )
                MiniBtn(
                    if (busy) "请稍候…" else "发验证码",
                    Modifier.width(96.dp), primary = true, height = 52.dp, fontSize = 12,
                    enabled = mobile.length == 11 && !busy
                ) {
                    busy = true
                    say("正在发短信…")
                    scope.launch {
                        val r = runCatching { withContext(Dispatchers.IO) { HelloPower.sendCode(mobile) } }
                        busy = false
                        say(
                            r.fold(
                                { "验证码已发送，请查收短信（有效期以短信为准）" },
                                { "发送失败：${it.message}" }
                            )
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> code = v.filter { it.isDigit() }.take(8) },
                    placeholder = { Text("短信验证码", fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                MiniBtn(
                    "登录", Modifier.width(96.dp), primary = true, height = 52.dp, fontSize = 12,
                    enabled = mobile.length == 11 && code.isNotEmpty() && !busy
                ) {
                    busy = true
                    say("正在登录…")
                    scope.launch {
                        // 登录与读列表分两步报错：以后失败一看就知道卡在哪一步
                        val lr = runCatching { withContext(Dispatchers.IO) { HelloPower.login(mobile, code) } }
                        val s = lr.getOrNull()
                        if (s == null) {
                            busy = false
                            say("登录失败：${lr.exceptionOrNull()?.message}")
                            return@launch
                        }
                        SwapCloud.saveSession(s)
                        say("登录成功，正在读小哈换电电池…")
                        val br = runCatching { withContext(Dispatchers.IO) { HelloPower.swapList(s) } }
                        busy = false
                        br.fold(
                            { ls ->
                                applyList(ls, true)
                                if (ls.isEmpty()) {
                                    val pr = runCatching { withContext(Dispatchers.IO) { HelloPower.probeSwap(s) } }
                                    probes = pr.getOrDefault(emptyList())
                                    say(
                                        if (probes.any { it.count > 0 }) "V3 返回 0 块，有候选查询返回了数组，见下方探测结果"
                                        else "登录成功，但 V3 返回 0 块（候选查询也没返回数组，见下方原始返回）"
                                    )
                                }
                            },
                            { say("登录成功，但读换电电池失败：${it.message}") }
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            MiniBtn(
                "读换电电池", Modifier.fillMaxWidth(), height = 38.dp, fontSize = 12,
                enabled = session != null && !busy
            ) {
                val s = session ?: return@MiniBtn
                busy = true
                say("正在读小哈换电电池…")
                scope.launch {
                    val r = runCatching { withContext(Dispatchers.IO) { HelloPower.swapList(s) } }
                    busy = false
                    r.fold(
                        { ls ->
                            applyList(ls, false)
                            if (ls.isEmpty()) {
                                say("读到 0 块换电电池，正在自动核对几个候选查询…")
                                val pr = runCatching { withContext(Dispatchers.IO) { HelloPower.probeSwap(s) } }
                                probes = pr.getOrDefault(emptyList())
                                say(
                                    if (probes.any { it.count > 0 }) "V3 返回 0 块，有候选查询返回了数组，见下方探测结果"
                                    else "读到 0 块换电电池（候选查询也没返回数组，见下方原始返回）"
                                )
                            }
                        },
                        { say("读取失败：${it.message}") }
                    )
                }
            }
        }

        if (swap.isNotEmpty()) {
            GCard {
                Text(
                    "我的换电电池（${swap.size}）", fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "来自 switchpower.user.getReceiveBatteryInfoV3 + getBindBatteryDetail；字段名与哈啰 App 6.91.0 的 BatteryBean / BatteryStatusBean 一致，数值原样显示。",
                    fontSize = 11.sp, color = PageSkin.dim, lineHeight = 16.sp
                )
                Spacer(Modifier.height(8.dp))
                swap.forEach { b ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(PageSkin.fill)
                            .clickable {
                                SwapCloud.pick(b.batteryNo)
                                say("已选中 ${b.batteryNo}")
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                b.batteryNo + (b.batteryType?.let { " · $it" } ?: ""),
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "电量 ${b.batteryLife?.let { "$it%" } ?: "--"}（batteryLife）· level=${b.level ?: "--"}" +
                                    (b.electricity?.let { " · electricity=$it" } ?: "") +
                                    (b.reasonCodeText?.let { " · $it" } ?: ""),
                                fontSize = 11.sp, color = PageSkin.dim
                            )
                        }
                        Text(
                            if (picked == b.batteryNo) "已选中" else "查看",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }

        snap?.let { d ->
            GCard {
                Text(
                    "云端实时数据", fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                @Composable
                fun Row2(k: String, v: String) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(k, fontSize = 12.sp, color = PageSkin.dim, modifier = Modifier.weight(1f))
                        Text(v, fontSize = 12.sp, color = PageSkin.value)
                    }
                }
                val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA) }
                // 电量百分比：getBindBatteryDetail 的 bindBatteries[].batteryLife 就是百分数（真机 83 → 83%）
                Row2("电量 SOC", d.soc?.let { "$it %（${d.socFrom}）" } ?: "--")
                Row2("电池型号", d.batteryType ?: "--")
                Row2("level 原值", d.level?.toString() ?: "--")
                Row2("上报时间", d.reportTime?.let { fmt.format(Date(it)) } ?: "--")
                Row2("状态说明", d.reasonCodeText ?: "--")
                Row2("总电压 / 电流", "-- / --（换电接口不返回）")
                Row2("单体 / 温度 / 循环", "--（换电接口不返回）")
                Row2(
                    "上次更新",
                    if (cloud.fetchedAt <= 0L) "--" else fmt.format(Date(cloud.fetchedAt))
                )
                Row2(
                    "登录状态",
                    when {
                        cloud.session == null -> "未登录"
                        cloud.sessionDead -> "已失效，需要重新登录"
                        else -> "已保存（${cloud.session?.mobile ?: ""}）"
                    }
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiniBtn("立即刷新", Modifier.weight(1f), height = 38.dp, fontSize = 12, enabled = cloud.session != null && !busy) {
                        busy = true
                        say("正在刷新…")
                        scope.launch {
                            val err = withContext(Dispatchers.IO) { SwapCloud.refreshBlocking() }
                            busy = false
                            say(err ?: "已刷新：读到 ${SwapCloud.state.value.batteries.size} 块换电电池")
                        }
                    }
                    MiniBtn("退出登录", Modifier.weight(1f), height = 38.dp, fontSize = 12) {
                        SwapCloud.clear()
                        code = ""
                        say("已退出登录，缓存的登录态和电池数据都清掉了")
                    }
                }
            }
        }

        // 有保存的登录态但这次还没读到（比如刚进页面、网络还没回来）也要给一行，别让用户以为登录丢了
        if (snap == null && cloud.session != null) {
            GCard {
                Text(
                    "登录态已保存", fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "已保存 ${cloud.session?.mobile ?: ""} 的登录信息，正在用这条会话读电池；" +
                        (if (cloud.fetchedAt > 0L) "上次成功读取：${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(cloud.fetchedAt))}" else "还没有成功读到过数据"),
                    fontSize = 11.5.sp, color = PageSkin.dim, lineHeight = 18.sp
                )
            }
        }

        if (probes.isNotEmpty()) {
            GCard {
                Text(
                    "接口探测（列表为空时自动跑）", fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "同一登录会话依次问了下面几个换电 action，全部是服务端原话，没做任何加工。",
                    fontSize = 11.sp, color = PageSkin.dim, lineHeight = 16.sp
                )
                Spacer(Modifier.height(8.dp))
                probes.forEach { pr ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        Text(
                            "${pr.label} · code=${pr.code} · ${pr.count} 条",
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            color = if (pr.count > 0) MaterialTheme.colorScheme.primary else PageSkin.value
                        )
                        Text(pr.head.ifEmpty { "--" }, fontSize = 10.sp, color = PageSkin.dim, lineHeight = 14.sp)
                    }
                }
            }
        }

        // 请求的原文（已解密）：列表为空时靠它看清服务端到底返回了什么，不猜结构
        if (rawText.isNotEmpty()) {
            GCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "接口的原始返回", fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f)
                    )
                    MiniBtn("复制", Modifier.width(64.dp), height = 34.dp, fontSize = 11) {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("小哈返回", rawText))
                        say("原文已复制到剪贴板")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(rawText.take(2000), fontSize = 10.sp, color = PageSkin.dim, lineHeight = 15.sp)
            }
        }
    }
}

/** 1.0 的 `.set-card`：13×18 内边距、17dp 圆角、b 15.5px/700 + i 11.5px 单行省略 + 右侧箭头 */
@Composable
private fun EntryRow(title: String, summary: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(17.dp)
    Row(
        modifier
            .clip(shape)
            .background(PageSkin.cardBrush)
            .border(1.dp, PageSkin.cardStroke, shape)
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title, fontSize = 15.5.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(3.dp))
            Text(
                summary, fontSize = 12.sp, color = PageSkin.dim,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
            tint = PageSkin.dim, modifier = Modifier.size(20.dp)
        )
    }
}

/** 1.0 的 `.set-subhead`：34dp 圆钮（←）+ 20px/800 标题 */
@Composable
private fun SetSubPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Color(0x99FFFFFF))
                    .border(1.dp, PageSkin.strokeStrong, CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回",
                    tint = PageSkin.btnText, modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
        }
        content()
    }
}

/**
 * 速度与轮径：1.0「② 标定与参数」里的时速来源 + 轮毂尺寸两块，逐值照搬。
 *  - 时速来源：霍尔＝控制器 0x62 帧转速 × 周长；GPS＝本机卫星实测；控制器没报就给 --（不推算）
 *  - 轮毂：7 套预制（10寸 3.00-10 / 90/90-10 / 3.50-10、12寸 90/90-12 / 120/70-12、13寸 130/60-13、14寸 2.75-14）+ 自定义周长
 */
@Composable
private fun SpeedSettings(vm: DashViewModel, t: Telemetry) {
    val src by vm.spdSrc.collectAsState()
    val mm by vm.wheelMm.collectAsState()
    var text by remember { mutableStateOf(mm.toString()) }
    var err by remember { mutableStateOf<String?>(null) }
    // 点了预设或换了档，输入框跟着走
    androidx.compose.runtime.LaunchedEffect(mm) { text = mm.toString(); err = null }
    val hit = com.yibiaotong.cluster.data.settings.Wheels.match(mm)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionCard {
            Text("码表时速来源", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "霍尔＝控制器 0x62 帧的转速 × 轮周长（车上的霍尔测速经控制器上报）；" +
                    "GPS＝本机卫星实测。两档都只显示真实读数，没数据就是 --。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (src == "hall") Button(onClick = { vm.setSpdSrc("hall") }) { Text("霍尔") }
                else OutlinedButton(onClick = { vm.setSpdSrc("hall") }) { Text("霍尔") }
                if (src == "gps") Button(onClick = { vm.setSpdSrc("gps") }) { Text("GPS") }
                else OutlinedButton(onClick = { vm.setSpdSrc("gps") }) { Text("GPS") }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    src == "hall" && !t.ctrlReady -> "当前：霍尔（控制器未连接 → 车速显示 --）"
                    src == "hall" -> "当前：霍尔（控制器在线，转速 × 周长）"
                    !t.gpsReady -> "当前：GPS（未定位 → 车速显示 --）"
                    else -> "当前：GPS 实测"
                },
                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
            )
        }
        SectionCard {
            Text("轮毂尺寸", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "外径 = 轮圈寸数 × 25.4 + 2 × 胎侧高，周长 = 外径 × π；只是把公开轮胎规格换算成周长，" +
                    "不是实测值。实测更准就直接填自定义周长（400~3000mm）。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            // 预设改成两列铺开（以前要横着划才看得到后面的 13/14 寸）
            val presets = com.yibiaotong.cluster.data.settings.Wheels.presets
            val btnPad = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                presets.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { p ->
                            val on = p.id == hit?.id
                            val label = p.label + " · " + p.circumMm + "mm"
                            val m = Modifier.weight(1f)
                            val txt: @Composable () -> Unit = {
                                Text(label, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (on) Button(onClick = { vm.setWheelMm(p.circumMm) }, modifier = m, contentPadding = btnPad) { txt() }
                            else OutlinedButton(onClick = { vm.setWheelMm(p.circumMm) }, modifier = m, contentPadding = btnPad) { txt() }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { s -> text = s.filter { it.isDigit() }.take(4) },
                    label = { Text("周长 mm", fontSize = 12.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(150.dp)
                )
                Button(onClick = {
                    val v = text.toIntOrNull()
                    if (v == null || v < 400 || v > 3000) err = "周长要在 400~3000mm"
                    else { err = null; vm.setWheelMm(v) }
                }) { Text("保存") }
            }
            err?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "当前周长 ${mm}mm（" + (hit?.label ?: "自定义") + "）· 折合直径 " +
                    String.format(java.util.Locale.US, "%.0f", mm / Math.PI) +
                    "mm（官方控制器 App 的 Wheel Dimension 填的就是直径）",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val rpm = t.rpm
            Text(
                if (rpm == null) "按当前转速折算：-- RPM（控制器没报转速）"
                else "按当前转速折算：" + rpm + " RPM → " +
                    String.format(java.util.Locale.US, "%.1f", com.yibiaotong.cluster.data.settings.Wheels.speedKmh(Math.abs(rpm), mm)) + " km/h",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // 轮毂电机＝直驱，转速就是轮速，传动比 1:1；这里把两路真值并排摆出来，方便对周长
            // 和车速同一个可信上限：折算超过 120km/h 判转速异常，不给数（--）
            val hallNow = rpm?.let { com.yibiaotong.cluster.data.settings.Wheels.speedKmh(Math.abs(it), mm).toFloat() }?.takeIf { it <= 120f }
            val gpsNow = t.gpsSpeedKmh
            Text(
                "对照（都是真实读数）：霍尔 " + (hallNow?.let { String.format(java.util.Locale.US, "%.1f", it) + " km/h" } ?: "--") +
                    " ／ GPS " + (gpsNow?.let { String.format(java.util.Locale.US, "%.1f", it) + " km/h" } ?: "--"),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
            )
            if (hallNow != null && gpsNow != null && gpsNow >= 5f) {
                val pct = (hallNow / gpsNow - 1f) * 100f
                Text(
                    "霍尔比 GPS " + String.format(java.util.Locale.US, "%+.1f", pct) + "%" +
                        if (kotlin.math.abs(pct) >= 5f)
                            "：差了 5% 以上，周长大概要改成 " + Math.round(mm * gpsNow / hallNow) + " mm"
                        else "：在 5% 以内，周长基本对得上",
                    fontSize = 12.sp,
                    color = if (kotlin.math.abs(pct) >= 5f) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(
            "这两项只影响码表与本次里程：霍尔档的里程按折算车速积分，GPS 档按卫星速度积分；" +
                "轨迹点始终来自 GPS 定位，换档不改轨迹。",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LayoutSettings(
    vm: DashViewModel,
    scale: Float,
    landscape: Boolean,
    insetL: Float,
    insetR: Float,
    insetY: Float,
    respectCutout: Boolean,
    onInsetL: (Float) -> Unit,
    onInsetR: (Float) -> Unit,
    onInsetY: (Float) -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("界面缩放", fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("${(scale * 100).toInt()} %", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Slider(value = scale, onValueChange = { vm.setUiScale(it) }, valueRange = 0.75f..1.5f, steps = 0)
            Text(
                "无级可调 0.75~1.50 倍，只缩放字号、不改几何；几何随分辨率自动换算。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SectionCard {
            Text(
                if (landscape) "当前横屏：下面两调的是「整个 App」在横屏下的边距"
                else "当前竖屏：下面两调的是「整个 App」在竖屏下的边距",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (landscape) "横屏 · 左边距" else "竖屏 · 左边距", fontSize = 14.sp,
                    modifier = Modifier.weight(1f))
                Text("${insetL.toInt()} dp", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Slider(value = insetL, onValueChange = onInsetL, valueRange = -40f..40f, steps = 0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (landscape) "横屏 · 右边距" else "竖屏 · 右边距", fontSize = 14.sp,
                    modifier = Modifier.weight(1f))
                Text("${insetR.toInt()} dp", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Slider(value = insetR, onValueChange = onInsetR, valueRange = -40f..40f, steps = 0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (landscape) "横屏 · 上下边距" else "竖屏 · 上下边距", fontSize = 14.sp,
                    modifier = Modifier.weight(1f))
                Text("${insetY.toInt()} dp", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Slider(value = insetY, onValueChange = onInsetY, valueRange = -40f..40f, steps = 0)
            Text(
                "整个 App 一起内缩（侧边栏、低栏、五个页面都在里面），左、右各调各的，上下同值；横屏与竖屏各存一套。" +
                    "范围 −40~40 dp：负值 = 往外扩（浮层最小到 0，页面内容可以伸到屏幕边）。" +
                    "仪表页（原始 / 动漫两套皮肤）不再吃系统挖孔，只按这里的滑块留边——上边距沿用版面自带的摄像头留白，跟 alpha101 一样。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SectionCard {
            // 「自动适配屏幕」开关已删：它只写 store.autoFit、全工程没有任何读取方，是个点了不生效的假控件。
            // 几何本身一直是按画布尺寸自动换算的（DashLayout.solve），不需要这个开关。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("计入系统挖孔", fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = respectCutout, onCheckedChange = { vm.setRespectCutout(it) })
            }
            Text(
                "很多车机只上报一侧挖孔，打开会额外加边；默认关闭，只按上面的滑块留边。" +
                    "只影响连接/数据/历史/设置四页——仪表页版面自己已经留了摄像头空位，打开也不会再加（同 alpha101）。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AppearanceSettings(vm: DashViewModel) {
    val quickCoverBg by vm.coverBg.collectAsState()
    val quickLyricOn by vm.lyricOn.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 常用开关放最前面：这两个是放歌时最常来回切的，以前埋在「歌词」分组里要滚很久才看得到
        Surface(
            color = PageSkin.fill,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("音乐背景", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "放歌时把专辑封面铺满整屏；关掉就始终用你自己的背景图。",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = quickCoverBg, onCheckedChange = { vm.setCoverBg(it) })
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("歌词条", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "读系统正在播放的歌，一句一句亮起来；授权在下面「歌词」分组里。",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = quickLyricOn, onCheckedChange = { vm.setLyricOn(it) })
                }
            }
        }
        DashSkinSection(vm)
        ThemeModeSection(vm)
        AccFxSection(vm)
        BackgroundSection(vm)
        LyricSection(vm)
        WeatherSection(vm)
    }
}

/**
 * 仪表皮肤：原始（九号风黑玻璃）/ 动漫 MAGI ORG-01（复古街机像素风）。
 * 选「动漫」时仪表页整页换成 MagiDashScreen；其余四页（连接/数据/历史/设置）不变。
 */
@Composable
private fun DashSkinSection(vm: DashViewModel) {
    val cur by vm.dashSkin.collectAsState()
    Column(
        Modifier.fillMaxWidth()
            .background(PageSkin.fill, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("仪表皮肤", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "只换仪表页；连接/数据/历史/设置四页不变。",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val items = listOf(
            Triple("orig", "原始（九号风）", "默认。码表环 + 卡片式三列版面，支持亮/暗昼夜主题、加速光效、实时天气特效。"),
            Triple(Magi.SKIN, "动漫 MAGI ORG-01（像素复古）", "复刻主人给的街机像素参考图：橙红 CRT 扫描线、电机转速条、车速大数字、右侧明日香立绘；底部一排换成我们车真实有的电池电压/母线电流/实时功率/控制器温度/电机温度/电耗（读不到画 --）。")
        )
        items.forEach { (id, title, desc) ->
            val selected = cur == id
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { vm.setDashSkin(id) }
                    .background(
                        if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        if (selected) "当前" else "选用", fontSize = 12.sp,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    desc, fontSize = 11.sp,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * 加速光效：总开关 + 四款款式任选（设置 › 外观设置 里，排在布局皮肤下面）。
 * 款式只是「画法」不同，门限都照 1.0：26 km/h 以下、P 档不亮，急加速时拉满。
 */
@Composable
private fun AccFxSection(vm: DashViewModel) {
    val on by vm.accFxOn.collectAsState()
    val cur by vm.accFx.collectAsState()
    Column(
        Modifier.fillMaxWidth()
            .background(PageSkin.fill, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("加速光效", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "车速过 26 km/h 开始亮、急加速（弹射）拉满；车速越高脉冲越快，加速度越大光刺越长。" +
                        "关掉开关就完全不开光效。",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = on, onCheckedChange = { vm.setAccFxOn(it) })
        }
        if (!on) {
            Text("已关闭：仪表不画任何加速光效", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val items = listOf(
            Triple("nova", "脉冲光环", "默认。中心辉光 + 五层脉冲柔光环（45 km/h 以上才外扩）+ 切向拖影 + 弧上刻度点亮 + 沿表盘扫光 + 弹射爆闪。原先那圈径向细光线（星芒）已整块删除。"),
            Triple("aurora", "极光流带", "青绿→紫→暖金的螺旋光带绕着表盘飘转，车速越快带子越粗、飘得越快；加速度大时更宽更亮。")
        )
        items.forEach { (id, title, desc) ->
            val selected = cur == id
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = on) { vm.setAccFx(id) }
                    .background(
                        if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (on) 1f else 0.45f)
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        if (selected) "当前" else "选用", fontSize = 12.sp,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    desc, fontSize = 11.sp,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * 主题：亮色 / 暗色 / 自动（自动 = 白天亮色、夜间暗色，白天雨雪雾也走暗色）。
 *
 * 判定与仪表是**同一个纯函数**（[ThemeMode.wantLight]），这里把此刻的判定依据原样写出来，
 * 不写死结论 —— 白天/夜间、天气码都是真数据，改设置或过一会儿刷新就能看到它跟着变。
 */
@Composable
private fun ThemeModeSection(vm: DashViewModel) {
    val mode by vm.themeMode.collectAsState()
    val wxDay by vm.wxDay.collectAsState()
    val t by vm.telemetry.collectAsState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(20_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("主题（亮色 / 暗色）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "仪表只有一套版面，亮色与暗色是同一份布局代码的两套配色：" +
                "自动模式下白天行车用偏亮的白底配色、夜间行车自动换回暗底配色。",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SkinOption(
            id = ThemeMode.AUTO, title = "自动", tag = "白天亮 / 夜间暗",
            desc = "按当天日出日落判昼夜：日出后 50 分钟～日落前 50 分钟算白天，用亮色；其余时间用暗色。" +
                "白天遇到雨、雪、雾（WMO 45 以上）也走暗色，怕亮屏在灰雨天更晃眼；天气没取到就只按昼夜走。",
            selected = mode == ThemeMode.AUTO, onClick = { vm.setThemeMode(it) }
        )
        SkinOption(
            id = ThemeMode.DAY, title = "亮色", tag = "白天配色",
            desc = "一直用白底深墨、橙绿深一档的日间配色，不看时间也不看天气。",
            selected = mode == ThemeMode.DAY, onClick = { vm.setThemeMode(it) }
        )
        SkinOption(
            id = ThemeMode.NIGHT, title = "暗色", tag = "原始黑玻璃",
            desc = "一直用原始那套黑玻璃 + 荧光配色，夜间或隧道里最不刺眼。",
            selected = mode == ThemeMode.NIGHT, onClick = { vm.setThemeMode(it) }
        )
        Text(
            if (mode == ThemeMode.AUTO)
                "现在：" + ThemeMode.explain(nowMs, wxDay.sunriseMs, wxDay.sunsetMs, t.weatherCode)
            else "已固定为「" + ThemeMode.label(mode) + "」，不随昼夜切换。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
        )
        // 原始依据（alpha95）：把判定用到的三个真值原样列出来，切换早/晚时能直接看出是哪一条卡住的。
        if (mode == ThemeMode.AUTO) {
            val fmt = remember { java.text.SimpleDateFormat("HH:mm", java.util.Locale.US) }
            val hasSun = wxDay.sunriseMs > 0L && wxDay.sunsetMs > wxDay.sunriseMs
            val sunTxt = if (hasSun) fmt.format(java.util.Date(wxDay.sunriseMs)) + " / " + fmt.format(java.util.Date(wxDay.sunsetMs))
            else "未取到 → 按 06:00 / 18:30 粗判"
            val wTxt = t.weatherCode?.let { c -> "$c" + (t.weatherLabel?.let { "（$it）" } ?: "") } ?: "未取到"
            Text(
                "判定依据：现在 " + fmt.format(java.util.Date(nowMs)) +
                    " · 日出/日落 " + sunTxt +
                    " · 天气码 " + wTxt +
                    " · 白天线 = 日出+50 分 ～ 日落−50 分；天气码 0~3 才算好天气",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 功能演示：开关 + 这一轮会演什么 + 当前真实状态（开着就直说「演示数据」）
 */
@Composable
private fun DemoSettings(vm: DashViewModel) {
    val on by vm.demoMode.collectAsState()
    val t by vm.telemetry.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .background(PageSkin.fill, RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("功能演示", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "没有接控制器/电池时，用合成数据把仪表跑起来看动效：车速、功率、单体柱、左右灯条、超速硬闪、" +
                            "急加速涟漪、SOC 下降都能看到。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = on, onCheckedChange = { vm.setDemoMode(it) })
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (on) {
                    val v = t.speedKmh
                    "正在演示：" + (if (v != null) "${v.toInt()} km/h" else "--") +
                        " · 顶栏设备胶囊写着「演示数据·非真实」"
                } else {
                    "已关闭：界面读的是真实设备数据（没连上就一律 --）"
                },
                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
            )
        }
        Text("演示内容", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(
            com.yibiaotong.cluster.data.DemoTelemetry.describe(),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text("边界说明", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "· 演示数据只在界面上替换，不进「历史」、不进本次会话统计（均速/最高速/里程都还是真实累计）；\n" +
                "· 关掉开关立即回到真实数据，不留任何演示痕迹（除了你手动开的这个开关本身）；\n" +
                "· 演示里的电量 78%→69%、单体 4.09~4.10V 都是假的，只为看图形，别当电池状态。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 实时天气特效：1.0「⑥ 实时天气特效（按定位处的真实天气画，可关）」的独立开关。
 * 开关只写 settings.weatherFx；仪表两套布局都读它，关掉就一格不画。
 */
@Composable
private fun WeatherSection(vm: DashViewModel) {
    val on by vm.weatherFx.collectAsState()
    val t by vm.telemetry.collectAsState()
    Column(
        Modifier.fillMaxWidth()
            .background(PageSkin.fill, RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("天气特效", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "按定位处的真实天气画：晴天光晕 / 云层 / 雾 / 雾凇 / 雨丝 / 落雪 / 雪粒 / 雷雨闪电…（WMO 天气码）。" +
                        "没定位、没天气数据、或码不在清单里就一格不画，绝不编造。",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = on, onCheckedChange = { vm.setWeatherFx(it) })
        }
        Spacer(Modifier.height(8.dp))
        val wd by vm.wxDay.collectAsState()
        val wxNow = System.currentTimeMillis()
        Text(
            weatherFxStateText(
                on, t.weatherCode, t.weatherTempC, t.weatherLabel,
                dayPhaseOf(wxNow, wd.sunriseMs, wd.sunsetMs)
            ) + if (wd.sunriseMs > 0 && wd.sunsetMs > 0) "（今日日出 " +
                java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(wd.sunriseMs)) +
                " · 日落 " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(wd.sunsetMs)) + "）"
            else "（还没拿到今日日出日落，按本地钟点粗分时段）",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
        )
    }
}

/** 歌词：开关 + 通知使用权授权入口 + 当前真实状态（歌名/来源/未授权原因） */
@Composable
private fun LyricSection(vm: DashViewModel) {
    val ctx = LocalContext.current
    val on by vm.lyricOn.collectAsState()
    val st by vm.lyric.collectAsState()
    // 从系统设置页回来时马上重查授权，不然要等轮询
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(life) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) vm.refreshLyricPermission()
        }
        life.lifecycle.addObserver(obs)
        onDispose { life.lifecycle.removeObserver(obs) }
    }
    Column(
        Modifier.fillMaxWidth()
            .background(PageSkin.fill, RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("歌词条", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "读系统正在播放的歌（MediaSession），按时间轴一句一句擦亮；当前一句实白、下一句淡显。",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = on, onCheckedChange = { vm.setLyricOn(it) })
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (st.permission) "通知使用权已授权" else "通知使用权未授权",
                    fontSize = 14.sp,
                    color = if (st.permission) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error
                )
                Text(
                    "安卓只允许拿到「通知使用权」的 App 读正在播放的歌名与进度；本 App 不读、不上传任何通知内容。",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = {
                    runCatching {
                        ctx.startActivity(
                            android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)
            ) { Text(if (st.permission) "去管理" else "去授权", fontSize = 12.sp) }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when (st.status) {
                com.yibiaotong.cluster.data.lyrics.LyricsController.Status.Off -> "歌词：已关闭"
                com.yibiaotong.cluster.data.lyrics.LyricsController.Status.NoPermission -> "歌词：等授权"
                com.yibiaotong.cluster.data.lyrics.LyricsController.Status.Idle -> "歌词：当前没有在放的歌"
                com.yibiaotong.cluster.data.lyrics.LyricsController.Status.Searching -> "歌词：正在找「${st.title ?: ""}」"
                com.yibiaotong.cluster.data.lyrics.LyricsController.Status.NoLyric -> "歌词：${st.title ?: ""} 没找到同步歌词"
                com.yibiaotong.cluster.data.lyrics.LyricsController.Status.Ready ->
                    "歌词：${st.title ?: ""}${st.artist?.let { a -> if (a.isBlank()) "" else " - $a" } ?: ""}" +
                        "（${st.source ?: "?"}，${st.lines.size} 句）"
            },
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 背景图：横屏、竖屏各存一张，互不覆盖；暗化滑块决定底图压得多暗 */
@Composable
private fun BackgroundSection(vm: DashViewModel) {
    val bgLand by vm.bgLand.collectAsState()
    val bgPort by vm.bgPort.collectAsState()
    val dim by vm.bgDim.collectAsState()
    val alpha by vm.cardAlpha.collectAsState()
    val frost by vm.frost.collectAsState()
    var targetLand by remember { mutableStateOf(true) }
    val picker = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) vm.setBackground(targetLand, uri) }

    Column(
        Modifier.fillMaxWidth()
            .background(PageSkin.fill, RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Text("背景图（横屏 / 竖屏分开设）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        BgRow(
            "横屏背景", bgLand,
            onPick = {
                targetLand = true
                picker.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                )
            },
            onClear = { vm.clearBackground(true) }
        )
        Spacer(Modifier.height(8.dp))
        BgRow(
            "竖屏背景", bgPort,
            onPick = {
                targetLand = false
                picker.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                )
            },
            onClear = { vm.clearBackground(false) }
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("背景暗化", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("${(dim * 100).toInt()} %", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(value = dim, onValueChange = { vm.setBgDim(it) }, valueRange = 0f..0.92f, steps = 0)
        Text(
            "底图按 cover 铺满不变形，暗化越高压得越沉，数字更清楚；图标、卡片仍在最上层。",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = PageSkin.hair)
        Spacer(Modifier.height(12.dp))
        Text("磨砂卡片", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))

        // 1.0 的滑块是 8~100 步长 2；这里按用户要求下限放开到 0%（0~100，步长 2）
        val cardPct = (alpha * 100f).roundToInt().coerceIn(0, 100)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("卡片底不透明度", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("$cardPct %", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = cardPct.toFloat(),
            onValueChange = { vm.setCardAlpha(it.roundToInt().toFloat() / 100f) },
            valueRange = 0f..100f,
            steps = 49
        )
        Text(
            "卡片底不透明度：0%~100%，步长 2，出厂 86%（1.0 原版下限是 8%，这里放开到 0%）。" +
                "0% 时卡片底完全透明，只剩 1px 描边和磨砂底图（磨砂强度为 0 就是清晰原图）。" +
                "上限仍按 clamp(…, 0.97)，所以 100% 实际画的是 97%。" +
                "卡片、右列明细、左上设备胶囊、BMS/CTRL/GPS 三枚状态胶囊用的是同一个数，一起变。",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(10.dp))
        // 1.0 的 <input id="cardBlur" min="0" max="30" step="1" value="16">：单位 px，显示纯数字
        val blurPx = (frost * 30f).roundToInt().coerceIn(0, 30)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("磨砂强度", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("$blurPx", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = blurPx.toFloat(),
            onValueChange = { vm.setFrost(it.roundToInt().toFloat() / 30f) },
            valueRange = 0f..30f,
            steps = 29
        )
        Text(
            "照 1.0 的「磨砂强度」：0~30px，步长 1，出厂 16（1.0 写进 --glassBlur）。" +
                "0 时卡片里透出的是清晰原图，30 时只剩色块；磨砂只压卡片内的底图，不动机位外的整幅背景。",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun BgRow(label: String, path: String?, onPick: () -> Unit, onClear: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp)
            Text(
                if (path == null) "未设置（用默认暗色渐变）" else "已设置",
                fontSize = 11.sp,
                color = if (path == null) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary
            )
        }
        OutlinedButton(onClick = onPick, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
            Text(if (path == null) "选择图片" else "更换", fontSize = 12.sp)
        }
        if (path != null) {
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                Text("清除", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SkinOption(id: String, title: String, tag: String, desc: String, selected: Boolean, onClick: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick(id) }
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                tag, fontSize = 11.sp,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (selected) "当前" else "切换", fontSize = 12.sp,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            desc, fontSize = 12.sp,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ConnectSettings(vm: DashViewModel, t: Telemetry) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionCard {
            StatusRow("控制器 凌博 LB260-YXT", t.ctrlReady, t.ctrlName)
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = PageSkin.hair)
            StatusRow("电池 BMS（协议自动识别）", t.bmsReady, t.bmsName)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { vm.connectController() }, modifier = Modifier.weight(1f)) { Text("连控制器") }
                Button(onClick = { vm.connectBms() }, modifier = Modifier.weight(1f)) { Text("连电池") }
            }
        }
        // 电池额定容量（1.0 的 userCapAh：保护板不上报容量时手填，续航 = 剩余容量 × 总压 ÷ 能耗率）
        val cap by vm.capAh.collectAsState()
        var capText by remember { mutableStateOf(if (cap > 0f) cap.toString() else "") }
        SectionCard {
            Text("电池额定容量（手填）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "保护板没有上报额定容量时，续航与剩余容量都算不出来（显示 --）。" +
                    "手填后：剩余容量 = 额定容量 × SOC，续航 = 剩余容量 × 当前总压 ÷ 能耗率。只存本机，不猜不改。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = capText,
                    onValueChange = { s -> capText = s.filter { it.isDigit() || it == '.' }.take(6) },
                    label = { Text("额定容量 Ah", fontSize = 12.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(150.dp)
                )
                Button(onClick = { vm.setCapAh(capText.toFloatOrNull() ?: 0f) }) { Text("保存") }
                OutlinedButton(onClick = { capText = ""; vm.setCapAh(0f) }) { Text("清空") }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (cap > 0f) "当前：${cap} Ah（手动设定 · 只存本机）" else "当前：未设（保护板未上报 → 续航/剩余容量显示 --）",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun AboutSettings() {
    val ctx = LocalContext.current
    val ver = remember {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull() ?: "--"
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GroupCard("包信息", listOf(
            "应用名" to "智能无线仪表",
            "包名" to ctx.packageName,
            "版本" to ver,
            "最低系统" to "Android 9 (API 28)",
            "界面框架" to "Jetpack Compose + Material 3"
        ))
    }
}

/** 二级页里的分组卡：与连接/数据页同一套 1.0 玻璃卡（.gcard） */
@Composable
private fun SectionCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(PageSkin.cardShape)
            .background(PageSkin.cardBrush)
            .border(1.dp, PageSkin.cardStroke, PageSkin.cardShape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        content = content
    )
}

/** 链路三档文案（与连接页 LinkCard 同一套口径）：收到帧才叫在线；只连上蓝牙算「等待数据」 */
private fun linkStateText(ready: Boolean, linkName: String?): String = when {
    ready -> "在线" + (linkName?.let { " · $it" } ?: "")
    linkName != null -> "已连蓝牙，等待数据…"
    else -> "未连接"
}

@Composable
private fun StatusRow(name: String, ready: Boolean, detail: String?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(
            linkStateText(ready, detail),
            fontSize = 12.sp,
            color = when {
                ready -> MaterialTheme.colorScheme.primary
                detail != null -> Color(0xFFB26A00)
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

// ------------------------------------------------------------------ 小工具

/** 底栏/侧栏无操作多久自动隐藏（毫秒） */
private const val NAV_IDLE_MS = 2_000L   // 底栏/侧栏停手 2 秒自动收起

/** 底栏（NavigationBar）与侧边栏（NavigationRail）的占位高度/宽度，dp：仪表要按它避让 */
private const val NAV_BAR_DP = 80f
private const val NAV_RAIL_DP = 80f
