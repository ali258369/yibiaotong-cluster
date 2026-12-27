# 智能无线仪表 2.0（BikeDash / com.yibiaotong.cluster）

电动车车机仪表 App —— 安卓 9+，Kotlin + Jetpack Compose。把手机/平板当仪表用：蓝牙直连电池保护板与控制器读实时数据，
自带天气特效、歌词条、多主题与「动漫 MAGI」像素复古皮肤，另有一个桌面悬浮窗。

> 个人自用项目开源，不对任何硬件厂商负责；蓝牙协议是抓包/实测整理出来的非官方实现。

## 功能

- **蓝牙 BMS**：蚂蚁 BMS、嘉佰达 JBD 等（按 7E…AA55 / DD A5 帧解析），隔离握手，不干扰控制器指令
- **凌博控制器**：`AA55` 0x62 状态帧 —— 转速、档位、温度、母线电压/电流、故障字
- **测速**：霍尔（转速 × 周长）或 GPS 实测，可切换；里程 / 续航按长线平均功耗计算
- **双皮肤**
  - 原始（九号风）：码表环 + 三列玻璃卡片，支持亮/暗昼夜主题、加速光效
  - 动漫 MAGI ORG-01：街机像素风点阵字体、分段条、天气背景 + CRT 扫描线
- **实时天气特效**：Open-Meteo（`cma_grapes_global`）驱动 —— 晴/阴/雨/雪/雾/雷暴粒子，日出日落分昼夜
- **歌词条**：读取媒体会话（MediaSession），三源 LRC（网易云 / QQ / lrclib）
- **历史与轨迹**：GPS 轨迹、电耗统计、压差曲线
- **布局设置**：界面缩放 0.75~1.50、左/右/上下边距（-40~40 dp）、系统挖孔四边安全区
- **悬浮窗**：离开仪表时在桌面/导航上浮出车况竖条

## 构建

需要 JDK 17、Android SDK（compileSdk 34），Gradle 8.7。

- 用 Android Studio（Ladybug 及以上）直接打开本目录即可（会自动下载 Gradle 并生成 wrapper）；
- 或命令行：`gradle assembleDebug`（本机装好 Gradle 8.7），`local.properties` 里写 `sdk.dir=/path/to/android-sdk`。

```bash
gradle testDebugUnitTest assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

不需要任何第三方服务密钥即可编译运行；与车无关的页面（设置、历史、天气等）可离线使用。

## 目录

```
app/src/main/java/com/yibiaotong/cluster/
  MainActivity.kt            单 Activity，全屏常亮
  ui/                        Compose 界面：仪表、连接、数据、历史、设置、皮肤、天气特效…
  data/ble/                  BLE 连接、配对拦截、日志
  data/protocol/             蚂蚁 BMS / 通用 JBD / 凌博 协议解析
  data/telemetry + track/    实时数据仓库、轨迹与电耗
  data/weather/              天气码修正与提示
  data/lyrics/               歌词抓取与滚动
  data/cloud/                小哈换电 4G 云端（开源版已移除签名参数，默认不可用）
  core/layout/               仪表几何计算（按分辨率自动换算）
  service/                   悬浮窗服务
app/src/test/                单元测试（协议解析、布局、天气码、主题…共 43 条）
```

## 开源版做过哪些处理

- 移除了打包签名密钥（`app/keystore`）与个人构建配置，release 请自备 keystore
- 移除了「小哈换电 4G 云端」接口的第三方签名参数（`PRO_KEY` / `SIGN_SECRET`），保留代码框架；
  填入自己的参数前，4G 云端相关操作会直接提示「开源版未配置云端签名参数」
- 移除了个人开发日志与预览图
- 动漫皮肤的立绘换成了**原创矢量占位图**（`res/drawable/magi_girl.xml`），想换图：删掉这个 xml、放一张同名 PNG 到 `res/drawable-nodpi/` 即可
- 启动图标同样是矢量占位图（`res/drawable/ic_launcher_foreground.xml`）

## 声明

- 本项目与九号、凌博、蚂蚁 BMS、嘉佰达、哈啰等厂商无关，相关协议为实现互操作自行整理，商标归各自所有者
- 仅供个人学习与自用；因使用本软件造成的车辆、电池或设备问题由使用者自行承担
- 采用 MIT 许可证
