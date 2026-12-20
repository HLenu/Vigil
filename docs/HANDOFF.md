# Vigil 交接文档（2026-12-20）

本文档总结本轮集成（浅色模式重设计、功能补全、SSH/PTY 终端与命令片段、CI 修复、首页 SQLite 24h 健康条回填及实机验证）的现状、关键边界与后续事项，便于继续维护或交接。

## 1. 当前版本与分支状态

- **仓库**：`HLenu/Vigil`（分支 `main`，包名 `dev.vigil.komari`，`minSdk = 28`，`compileSdk / targetSdk = 36`）
- **版本**：`versionCode = 3`，`versionName = "0.2.0-integrated"`
- **依赖策略**：零 GMS 依赖、`android:allowBackup="false"`、HTTPS/WSS 强制、禁止自动重定向、TOTP 仅内存单次握手（绝不持久化或写入 URL Query/日志）。

## 2. 本轮已完成变更

### 2.1 浅色模式重设计与主题一致性
- 修正浅色模式层级反转问题，补全 `surfaceTonal` 与 Material 3 `surfaceContainer*` 映射（`VigilTokens.kt`、`VigilTheme.kt`）。
- 浅色卡片、顶部栏胶囊、底部悬浮胶囊栏、`QuietBanner`、`QuietChip` 增加发丝边框与轻阴影；统一输入框、复选框及 `DropdownMenu` 容器配色（`QuietComponents.kt`）。
- `MainActivity.kt` 同步窗口 `windowBackground` 至当前 `ThemeMode`（浅/深/OLED），避免冷启动/转场闪色。
- 桌面小组件支持日夜自适应资源（`res/values/colors.xml`、`res/values-night/colors.xml`、`widget_background.xml`、`widget_*.xml`、`Widgets.kt`）。
- 晚高峰报告 PNG 导出（`ReportExport.kt`、`PeakPane.kt`）适配浅色报告卡片与 7 日覆盖条，并统一使用应用内 `languageTag`。

### 2.2 核心功能完善与修复
- **值班首页（`Duty*`）与平板布局**：
  - 新增排序（默认/分组/CPU/流量）、分组折叠、搜索栏切换、`EXPANDED_MULTI` 附加指标行及异常项内联「查看 / 静默 1h」。
  - `>=600dp` 切换 `NavigationRail`，`>=840dp` 启用「值班 | 时间线」双栏布局。
  - **SQLite 24h 健康条回填**：`ArchiveDao` 新增 `allPings(panelId, fromMs)`，`ObservedHealth` 新增 `mergeArchive(...)`（合并 `hourly_load`、`hourly_ping` 与 `derived_events` 中 `OFFLINE`/`PACKET_LOSS`/`HIGH_*` 的 `CRIT`/`WARN` 事件，保持 `CRIT > WARN > NORMAL` 最差值，绝不伪造缺测小时）；`DutyViewModel` 在加载真实面板与 `archive.sync()` 完成后自动回填，并在切换面板时重置内存态。
- **节点详情（`NodeDetail*`）**：
  - 新增 `7d·本机` 归档视图（基于 `ArchiveDao.loads/pings`）、`对比 ›` 跳转至线路页、修复 `koinViewModel` key 漏掉 `focusStartMs/focusEndMs` 问题。
- **告警与隐私**：
  - 自定义 CPU / 内存阈值与夜间免打扰开关及窗口（`UserPreferencesRepository.kt`、`AlertProcessor.kt`、`AlertSettings.kt`）。
  - `hideSensitive` 开关（通知隐藏节点名和地址）、电池优化引导、API 28–32 语言持久化（`AppLocalesMetadataHolderService`）、面板移除时清理 `AlertProcessor` 状态。
- **口令加密备份与恢复（SAF 文件）**：
  - `BackupManager.kt`（`PBKDF2WithHmacSHA256` 210k 迭代 + `AES-256-GCM`，AAD 绑定格式版本，最小 6 位口令，2 MB 上限）、`BackupCoordinator.kt`、`BackupSection.kt`，支持导出/导入面板配置（可选包含凭据）、流量设置、偏好设置及命令片段（兼容无 `snippets` 字段的旧备份）。
- **其他修复**：
  - WS 实时推送忽略瞬态空 `statusMap`，节流 `60s` 持久化快照到 Room。
  - 通知深链延迟至 `startResolved && (!prefs.appLock || gate.granted)` 后再执行。
  - 线路页失败后允许重进重试；流量页增加排序芯片；`MonitorAnalytics`/`DutySummaryLogic`/`DutySingleNodeView` 统一使用 `Locale.US`。

### 2.3 SSH / PTY 终端与命令片段（Komari 1.6.x 双通道协议）
- **协议对齐**：基于 `komari-monitor/komari` 主分支（`web/api/terminal/*.go`、`AuthSensitive.go`）实现：
  - 端点：`wss://{host}:{port}{basePath}/api/admin/client/{uuid}/terminal`（强制 HTTPS/WSS，严格编码单路径段）。
  - 双通道：`Frame.Binary` 收发原始 UTF-8 PTY I/O；`Frame.Text` 解析 JSON 控制帧（`assigned`/`ready`/`abort`/`terminate`/`heartbeat`/`meta`，未知 `type` 忽略，非 JSON 回退旧版文本输出）。
  - 2FA 与重连：`X-2FA-Code` 仅在新建会话握手头中传递；`abort`/断线后 5 分钟内携带 `request_id` 自动重连且不重发 2FA。
  - **实机修复（Ktor 3.4.1 / OkHttp）**：握手失败抛出 `WebSocketException`（消息形如 `Handshake exception, expected status code 101 but was 401`，`cause = null`），已扩展 `KomariTerminalService.parseHandshakeStatus(...)` 同时匹配 `ProtocolException` 与 `WebSocketException`（最多遍历 4 层 `cause` 链），密码模式遇到 401 正确弹出 2FA 输入框；同时消除 `sendInput`/`resize` 收尾竞争窗口的 `IllegalStateException`。
- **纯 Kotlin VT100/ANSI 缓冲**：`VtTerminalBuffer.kt`（644 行，支持跨帧流式 UTF-8 解码、Unicode 15.0 East Asian Width 宽字符、备用屏 `?1049h/l`、滚动区、SGR 16/256/真彩与 `hidden`、OSC/DCS 限长防 OOM、DSR/DA 应答、pending autowrap 与不可变快照）。
- **按键编码与交互 UI**：`TerminalKeyEncoder.kt`、`TerminalContract.kt`、`TerminalViewModel.kt`、`TerminalScreen.kt`（JetBrains Mono、浅/深/OLED 配色、动态 `cols×rows`、中文 IME 桥接、扩展按键栏、2FA 弹窗）、`SnippetSheet.kt`（6 条内置诊断命令 + 自定义 CRUD）、`TerminalDemoShell.kt`（仅演示模式使用的本地模拟 Shell）。
- **Room v4 迁移**：新增 `command_snippets` 表与 `SnippetDao`，`VigilDatabase` 升至 `version = 4`（`AutoMigration(3 → 4)`），已导出 `app/schemas/dev.vigil.komari.data.local.VigilDatabase/4.json`。
- **入口接线**：`NodeDetailScreen` 底部启用 `⌘ 终端` / `≡ 片段`；`DutyScreen` 单机右上角终端按钮与 `DutyMultiNodeView` 长按菜单「打开终端」已打通。

### 2.4 GitHub Actions CI 修复（原 run `50581631273`）
1. `settings.gradle.kts` 移除未使用的 `org.gradle.toolchains.foojay-resolver-convention:1.0.0`（Runner 解析失败；CI 已由 `setup-java` 提供 JDK 21）。
2. `VigilUiScreenshotTest.kt` 改为仅在 `-Pscreenshot`（`roborazzi.test.record=true`）时读取磁盘 PNG 校验像素，修复 CI 未传 `-Pscreenshot` 时的 `NullPointerException`（且避免 `captureToImage()` 在 Robolectric `GraphicsMode.NATIVE` 下触发 `forceRedraw` 超时）。
3. `app/src/main/res/values/strings.xml` 为 `alert_criteria` 添加 `formatted="false"`，消除 `mergeDebugResources` 警告。

## 3. 验证记录

### 3.1 自动化测试与构建
- 命令：
  ```powershell
  $env:JAVA_HOME = 'C:\Program Files\Zulu\zulu-21'
  $env:ANDROID_HOME = 'C:\AndroidDev\sdk'
  $env:ANDROID_SDK_ROOT = 'C:\AndroidDev\sdk'
  .\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug -PvigilUiTests=true --no-daemon --console=plain
  ```
- 结果：**`BUILD SUCCESSFUL`（73s）**，`total=141 failures=0 errors=0 suites=28`，`lintDebug` 0 错误。
- APK 校验（build-tools `36.0.0`）：签名有效，`dev.vigil.komari`，`minSdkVersion:'28'`，`application-debuggable`，启动入口 `MainActivity`。
- 新增/扩充测试：`VtTerminalBufferTest`（21）、`KomariTerminalProtocolTest`（16）、`TerminalKeyEncoderTest`（3）、`BackupManagerTest`（含 `snippets` 兼容）、`ArchiveDatabaseTest`（v1→v4 与 `SnippetDao`）、`RoutesStateTest`（SQLite 回填与最差状态保留）、`WidgetLayoutTest`（日夜配色）、`VigilUiScreenshotTest`（浅色线路/流量/平板双栏/深浅终端）。

### 3.2 实机验证（OPPO PGEM10 · Android 17 / API 37 · 1440×3168 · 640dpi）
- `adb install -r -t` 原地覆盖升级成功，Room v3 → v4 无损迁移，热启动正常，无崩溃/ANR。
- 真实 3 节点面板验证：
  - **首页 SQLite 回填生效**：冷启动（`am force-stop` 后重开）从原先 `23 格缺测` 变为 **`3/3 台在线 · 1 格缺测`**（23 格由 Room 归档回填，真实丢包时段呈红色，`-24h` 真实缺口保留斜纹）。
  - **节点详情 / `7d·本机` / 线路 / 流量 / 命令片段抽屉**：布局清晰无重叠、无异常。
  - **真实终端 2FA 握手**：修复 `WebSocketException` 解析后，准确识别 HTTP `401` 并弹出 `需要两步验证 (2FA)` 输入框。

## 4. 已知边界与待办

1. **真实远端 PTY 端到端交互**：实机已验证到 `401 → 2FA 弹窗`，尚未输入真实 TOTP 验证建连后的 `assigned`/`ready`/命令输入/调整窗口/重连/中文 IME。
2. **后台调度与多机型**：需在小米/ColorOS 等设备上长期验证 WorkManager 15 分钟告警与 6 小时归档的耗电与延迟。
3. **30s 与 5m 陈旧判定差异**：`DutyScreen`/`DutyViewModel` 30s 标缓存，`DutySummaryLogic.STALE_THRESHOLD_MS` 为 5 分钟，后续可统一口径。
4. **规划中功能**：节点与 Ping 任务增删改管理、扫码迁移（CameraX + 二维码）、远程即时推送（UnifiedPush / ntfy）、多面板/单节点独立告警阈值覆盖、`TrafficSetting.trafficLimitType` 覆盖、演示模式详情与首页 PIN/静默同步、部分远端错误文案英文提取。
5. **未跟踪临时说明**：注意本地 `app/build/outputs/screenshots/` 不入库（已在 `.gitignore`）。

## 5. 常用命令

```powershell
# 默认构建与 CI 等价模拟测试（含 Room v1→v4 与 lint）
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug -PvigilUiTests=true --no-daemon --console=plain

# 重新生成 Roborazzi 截图并执行像素断言
.\gradlew.bat :app:testDebugUnitTest -PvigilUiTests=true -Pscreenshot --tests "dev.vigil.komari.VigilUiScreenshotTest" --no-daemon --console=plain
```

```bash
# APK 签名与 manifest 校验（Linux / Git Bash）
bash tools/verify-debug-apk.sh app/build/outputs/apk/debug/app-debug.apk
```
