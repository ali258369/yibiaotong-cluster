package com.yibiaotong.cluster

import android.Manifest
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yibiaotong.cluster.core.layout.ScreenPolicy
import com.yibiaotong.cluster.ui.ClusterApp
import com.yibiaotong.cluster.ui.DashViewModel
import com.yibiaotong.cluster.ui.theme.ClusterTheme

/**
 * 唯一 Activity：只做三件事 —— 权限、屏幕方向策略、把状态交给 Compose 外壳。
 *
 * 界面结构改由 [ClusterApp] 负责（Material 3：宽屏侧边栏、窄屏低栏，四分区）。
 * 方向策略：**不锁方向**，任何屏幕横过来走横屏版面、竖过来走竖屏版面（含 4:3）。
 */
class MainActivity : ComponentActivity() {

    private var vm: DashViewModel? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // 关键：权限是弹窗之后才到手的，这里必须把结果交回仓库去启动 GPS / 扫描
        vm?.onPermissionResult()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyImmersive()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyScreenPolicy()

        setContent {
            ClusterTheme {
                val model: DashViewModel = viewModel()
                vm = model
                ClusterApp(model, onRequestPermissions = { permissionLauncher.launch(neededPermissions()) })
            }
        }
        requestPermissionsIfNeeded()
    }

    private fun neededPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
    } else {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }

    private fun requestPermissionsIfNeeded() {
        // 已全部授权就别再走一遍 requestPermissions（有些 ROM 每次都会闪一下系统弹窗）
        val missing = neededPermissions().filter {
            androidx.core.content.ContextCompat.checkSelfPermission(this, it) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) return
        permissionLauncher.launch(missing.toTypedArray())
    }

    /**
     * 回到仪表界面就收起悬浮窗（1.0 的 onResume）：它只在离开 App（按 Home / 切去高德）时才该出现。
     * 手动在设置里点「开悬浮窗」时页面已在前台，onStart 早已跑过，不会被立刻收掉。
     */
    override fun onStart() {
        super.onStart()
        if (com.yibiaotong.cluster.service.HudOverlay.running) {
            com.yibiaotong.cluster.service.HudOverlay.stop(this)
        }
    }

    /**
     * 离开仪表（按 Home / 切去高德 / 熄屏不放前台）→ 后台自动开着 + 双链路都 ready + 有上层权限 → 自动浮出
     * （1.0 的 onPause → startHudIfAllowed）。
     */
    override fun onStop() {
        super.onStop()
        if (!isFinishing) {
            val auto = com.yibiaotong.cluster.data.settings.SettingsStore(this).hudAuto
            if (com.yibiaotong.cluster.service.HudOverlay.wantAuto(this, auto)) {
                com.yibiaotong.cluster.service.HudOverlay.start(this)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyScreenPolicy()
        applyImmersive()
        // 用户可能刚在系统设置里给了定位权限：回到前台补启一次 GPS
        vm?.let { v -> v.onPermissionResult() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    /**
     * 沉浸式：进 App 就把**状态栏和系统导航栏一起收掉**，全屏做仪表；
     * 需要时从边缘上滑/下滑可以临时唤出（BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE）。
     */
    private fun applyImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** 方向交给系统：横竖各有版面，不做强制锁定（4:3 竖过来也是竖屏版面） */
    private fun applyScreenPolicy() {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat() / dm.density
        val h = dm.heightPixels.toFloat() / dm.density
        // 值没变就别再写 requestedOrientation：onResume 每次都设一遍在部分 ROM 上会让 Activity 白白抖动重建
        val target = if (ScreenPolicy.lockLandscape(w, h)) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
        if (requestedOrientation != target) requestedOrientation = target
    }
}
