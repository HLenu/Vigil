# Vigil

通用 Komari 安卓客户端原型（`dev.vigil.komari`，对应企划案 §6.1 可体验原型）。

完整产品企划案见 [docs/PRODUCT_PLAN.md](docs/PRODUCT_PLAN.md)。

## 当前范围（Prototype v0.1.0-alpha）

- **低噪仪表（Quiet Instrument）视觉体系**：纸白 / 石墨 / OLED 纯黑 / 跟随系统四模式，无动态取色，内置 JetBrains Mono 等宽数字字体，无常驻动画。
- **通用 Canvas 图表组件**：`HealthBar`（24 格健康条 + 斜纹缺测）、`BandChart`（p50 实线 + p10–p90 带状 + 丢包刻度）、`MicroSparkline`（行内微趋势）、`SyncedMetricChart`（节点详情多图同步时间轴拖动与事件区间高亮，缺测不插值）。
- **协议与安全底座**：Komari 1.6.x 能力探测（`/api/version` + `/api/public`）、密码/2FA + API Key + 游客三种认证、Android KeyStore AES-GCM 加密、`SessionCookieInterceptor` 跨主机与认证端点隔离、WS `Origin` 规范化与指数退避重连、Room 离线缓存与多面板会话池。
- **核心页面**：
  - 首次连接 4 步引导（支持剪贴板识别、自动探测、2FA 按需弹出、通知权限说明、内置演示模式入口）
  - 值班首页三种自适应形态（单机仪表 / 多机有异常 / 多机全部正常），支持置顶、1h 维护静默、长按菜单、演示场景切换
  - 节点详情只读版（实时 / 1h / 6h / 24h、同步拖动读数、派生事件高亮、Ping 带状图与健康条、IP 掩码与长按显示）
- **语言与依赖**：默认中文 + 英文（`values-en/`），零 GMS 依赖，`android:allowBackup="false"`。

## 后续里程碑（§6.2 / §6.3，尚未包含）

多面板聚合 UI、本机 90 天滚动归档、后台 WorkManager 通知与小组件、完整线路对比页、月底流量预测页、SSH 终端与片段、节点/Ping 管理、加密备份与扫码迁移。

## 构建与测试（Windows PowerShell）

```powershell
$env:JAVA_HOME = 'C:\Program Files\Zulu\zulu-21'
$env:ANDROID_HOME = 'C:\AndroidDev\sdk'
$env:ANDROID_SDK_ROOT = 'C:\AndroidDev\sdk'
.\gradlew.bat testDebugUnitTest assembleDebug
```

Debug APK 产物位于 `app\build\outputs\apk\debug\app-debug.apk`。
