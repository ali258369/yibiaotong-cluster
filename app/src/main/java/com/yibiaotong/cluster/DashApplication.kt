package com.yibiaotong.cluster

import android.app.Application
import android.content.Intent
import android.os.Process
import android.util.Log
import com.yibiaotong.cluster.core.crash.CrashLog
import com.yibiaotong.cluster.data.cloud.SwapCloud
import kotlin.system.exitProcess

/**
 * 全局崩溃兜底：
 *  1. 任何未捕获异常 → 完整堆栈落盘（files/crash/crash-*.txt，7 天自动清、封顶 20 条 / 1MB）；
 *  2. 5 分钟内首次 / 第二次崩溃 → 自动把界面拉回来（看起来像「闪一下又好了」，不是直接退出）；
 *     连续崩 3 次就不再重启，避免死循环，交回系统；
 *  3. 开机顺手清一次过期日志。
 */
class DashApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        installCrashGuard()
        // 小哈换电的登录态与缓存：进程一起来就恢复，退出页面 / 重启 App 都不用重新收验证码
        runCatching { SwapCloud.init(this) }
        // 每次启动清一次：7 天前的、超条数的、超总量的
        runCatching { CrashLog.cleanup(this) }
    }

    private fun installCrashGuard() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, ex ->
            val file = runCatching { CrashLog.record(this, thread, ex) }.getOrNull()
            Log.e("CLUSTER-CRASH", "crash saved=${file?.absolutePath}", ex)
            // 再往「下载」目录丢一份固定文件名的副本：/sdcard/Download/智能无线仪表崩溃日志/crash-latest.txt
            // 它每次都覆盖，所以不会越攒越大；App 一进去就崩、点不到界面时也能用文件管理直接发出来
            if (file != null) runCatching { CrashLog.exportLatestToDownload(this, file) }
            runCatching { CrashLog.cleanup(this) }
            if (runCatching { CrashLog.allowRestart(this) }.getOrDefault(false)) {
                runCatching {
                    startActivity(
                        Intent(this, MainActivity::class.java).apply {
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                            )
                        }
                    )
                }
                // 给系统几百毫秒把新 Activity 排上队，再结束本进程
                runCatching { Thread.sleep(400) }
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } else {
                // 已经连崩多次：不再硬重启，按系统默认流程退出（日志已经存好了）
                prev?.uncaughtException(thread, ex)
            }
        }
    }
}
