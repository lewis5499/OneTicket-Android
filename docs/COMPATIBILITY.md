# Android 多版本兼容性说明与验证边界

## 1. 构建目标

| 项 | 值 |
|---|---|
| applicationId | `com.helmd.oneticket`（debug 为 `.debug`） |
| versionName / versionCode | `1.2.0` / `3` |
| minSdk | **23**（Android 6.0 Marshmallow） |
| targetSdk | **35**（Android 15） |
| compileSdk | **35** |
| Java | 17 source/target（Android Studio JBR 21 构建） |
| Gradle / AGP | 8.13 / 8.13.2 |
| 依赖 | AppCompat 1.7.1、Material 1.12.0、Core 1.13.0；无 Kotlin 业务代码、无 JNI、无 Rust/Node/WebView |

## 2. API 兼容守卫

| Android 版本 / API | 行为 | 代码/配置位置 |
|---|---|---|
| API 23（6.0） | 最低支持；无通知渠道；`dispatchGesture` 不存在 → 回退 `AccessibilityNodeInfo.ACTION_CLICK`（向上寻找 clickable 父节点） | `DamaiAccessibilityService.tapNode`、`Notifications.ensureChannels`、`TicketTaskService.startForegroundCompat` |
| API 24–25（7.x） | 手势派发 `dispatchGesture`（45ms）；`stopForeground(STOP_FOREGROUND_REMOVE)` | `DamaiAccessibilityService`、`TicketTaskService.finishTask` |
| API 26–28（8–9） | 创建任务/提醒两个通知渠道；通知设置改为应用通知页 | `Notifications`、`MainActivity.openNotificationSettings` |
| API 29–30（10–11） | 显式 `foregroundServiceType=dataSync` 启动；`PowerManager.isIgnoringBatteryOptimizations` 可用 | Manifest、`TicketTaskService.startForegroundCompat`、`MainActivity.openBatterySettings` |
| API 31–32（12–12L） | 精确闹钟检查 `AlarmManager.canScheduleExactAlarms()`；未授权时不崩溃，回退仅前台服务等待，并通过 `ACTION_REQUEST_SCHEDULE_EXACT_ALARM` 引导授权；前台服务通知行为 `FOREGROUND_SERVICE_IMMEDIATE` | `AlarmScheduler`、`MainActivity.openExactAlarmSettings`、`Notifications.buildOngoing` |
| API 33（13） | 运行时请求 `POST_NOTIFICATIONS`；拒绝后任务仍在前台服务运行，仅无系统提醒；工具页显示状态并可再次引导 | `MainActivity.startTaskFromUi`、`openNotificationSettings`、`refreshCompatInfo` |
| API 34（14） | 声明并请求 `FOREGROUND_SERVICE_DATA_SYNC`；使用 `ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC` 启动前台服务 | Manifest、`TicketTaskService.startForegroundCompat` |
| API 35（15） | 目标版本 35；`dataSync` FGS 6 小时系统上限（本应用单次任务通常远小于该值；长时间监控会被系统终止，需用户重新启动） | 平台约束，文档提示 |
| API 36（16） | 模拟器实测运行（本机 AVD `Medium_Phone_API_36.0`）：首启、校时、本地自检、无障碍 E2E、前台服务启停 | 见 `docs/evidence/` 与 `dist/` 截图/日志 |

### 页面结构与控件兼容

- `accessibilityFlags` 显式设置：`flagDefault | flagReportViewIds | flagRetrieveInteractiveWindows | flagIncludeNotImportantViews`；`canPerformGestures="true"`；`canRetrieveWindowContent="true"`；`packageNames="cn.damai"`。
- `flagIncludeNotImportantViews` 等价于原 Appium 的 `ignoreUnimportantViews=false`，在 Android 16 上验证是拿到 `project_detail_perform_price_flowlayout` 等容器及可点击票档 FrameLayout 的关键。
- 未暴露 FrameLayout 时支持带文字叶子节点回退（按中心坐标去重），覆盖不同版本无障碍树裁剪差异。
- Android 6/7 的 `ACTION_CLICK` 回退分支已编译，但未在本机运行验证（无 API 23 镜像，见下）。

### v1.1 调度相关 API 与权限

- 新增普通权限：`WAKE_LOCK`、`ACCESS_WIFI_STATE`、`CHANGE_WIFI_STATE`（均非运行时危险权限，安装即授予）。
- 任务运行期间：`PowerManager.PARTIAL_WAKE_LOCK` + `WifiManager.WifiLock`（API 29+ `WIFI_MODE_FULL_LOW_LATENCY`；旧版 `WIFI_MODE_FULL_HIGH_PERF`），在完成/停止/销毁时释放，最长持锁 6 小时。
- 工作线程：请求 `Process.THREAD_PRIORITY_URGENT_AUDIO(-19)` + Java `MAX_PRIORITY`；系统/OEM 拒绝时捕获并回退 `THREAD_PRIORITY_DISPLAY(-4)`。
- 定时备份：仅在用户点“一键开始”时布防；API 31+ 需精确闹钟权限，授权后 `setAlarmClock()` 于 T-5s 唤醒，未授权时仅前台服务等待（不会崩溃）。Android 12 以下无需精确闹钟授权，支持 `setExactAndAllowWhileIdle` 或 `setExact`。
- 应用级后台启动大麦可能被 Android 10+ 限制；预热失败只记录 WARN，不阻断后续在用户手动保持大麦详情页时正常工作。
- Android 15 的 `dataSync` 前台服务 6 小时上限与厂商后台策略仍然适用。

## 3. 权限与兼容性自检（应用内“工具”页）

- 通知权限状态
- 无障碍服务是否开启（读取 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`）
- 大麦 App 是否安装（`PackageManager.getLaunchIntentForPackage("cn.damai")`，Manifest `<queries>` 适配 API 30+ 包可见性）
- 精确闹钟是否允许（API 31+）
- 是否忽略电池优化（API 23+）
- 系统版本/API 级别、通知、无障碍、大麦 App 是否安装、闹钟权限、电池优化状态

按钮行为：
- 无障碍设置 → `Settings.ACTION_ACCESSIBILITY_SETTINGS`
- 通知权限 → API 33+ 请求权限/应用通知设置（API 26+ `ACTION_APP_NOTIFICATION_SETTINGS`，低版本回退应用详情）
- 闹钟权限 → API 31+ `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`；低版本提示无需设置
- 电池优化 → 已忽略时打开电池优化列表；未忽略时请求 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，失败回退列表
- 应用信息 → `ACTION_APPLICATION_DETAILS_SETTINGS`
- 打开大麦 App → 启动 `cn.damai` launcher intent；未安装时 Toast 提示

## 4. 本机实际验证记录

环境：Windows，Android Studio JBR 21.0.9，Android SDK（platforms 33/34/35，build-tools 36.0.0，emulator AVD `Medium_Phone_API_36.0`，Android 16 / API 36，x86_64，启用 Play Store 镜像）。

已执行：
1. `:app:assembleRelease`、`:app:assembleDebug`、`:mockdamai:assembleDebug` → `BUILD SUCCESSFUL`（见 `docs/evidence/build-final.log`）。
2. `apksigner verify --verbose`：v1/v2 验签通过；`aapt2 dump badging`：`minSdkVersion:'23'`、`targetSdkVersion:'35'`、`package name='com.helmd.oneticket' versionCode='3' versionName='1.2.0'`。
3. Release APK 安装并启动；首启截图 [screen-release-home.png](../dist/screen-release-home.png)；工具页本地自检 **21 通过 / 0 失败**（[screen-release-selftest.png](../dist/screen-release-selftest.png)）。
4. Android UI 仪器测试（`.\gradlew.bat :app:connectedDebugAndroidTest --console=plain`，Android 16 / API 36 模拟器）：**4 通过 / 0 失败**，覆盖四页切换、配置保存与 Activity 重建恢复、六个渠道表单切换、连续 5 轮快速切页、重复运行本地自检（[android-ui-tests.txt](evidence/android-ui-tests.txt)、[android-ui-tests.log](evidence/android-ui-tests.log)）。
5. Debug APK 与 `mockdamai` 夹具端到端（v1.2.0 最终构建）：
   - 即时任务：入口→票档序号 1→加号(1→2)→确认→Alice→Bob→**提交一次**→ Mock 成功页；**701 ms**（[e2e-v1.2-immediate-701ms.txt](evidence/e2e-v1.2-immediate-701ms.txt)）。
   - 定时预热任务：目标北京时间 `11:31:06.000`（本地 03:31:06），Mock 大麦在本地 `03:31:00.953` 被切到前台（约 T-5s），`03:31:05.790` 点击入口，`03:31:06.370` 点击提交，7 次点击 **580 ms**；`dumpsys` 同时确认 WakeLock / WifiLock / AlarmClock（[e2e-v1.2-scheduled-580ms.txt](evidence/e2e-v1.2-scheduled-580ms.txt)、[scheduled-priority-dumpsys.txt](evidence/scheduled-priority-dumpsys.txt)）。
   - v1.1 历史对照：事件驱动 + ACTION_CLICK 快路径：
   - 自动提交开：入口→票档序号 1→加号(1→2)→确认→Alice→Bob→**提交一次**→ Mock 成功页；六次测得 582–767ms、平均约 669ms（v1.0 基线 897ms）。证据：[608ms](evidence/e2e-mock-success-optimized-608ms.txt)、[718ms](evidence/e2e-mock-success-optimized-718ms.txt)、[767ms](evidence/e2e-mock-success-optimized-767ms.txt)、[scheduled 582ms](evidence/e2e-mock-scheduled-optimized.txt)。
   - 自动提交关：到 Bob 选中为止，**无 `CLICK=submit`**（[e2e-mock-handoff-optimized.txt](evidence/e2e-mock-handoff-optimized.txt)）。
6. 真实网络校时：模拟器连接公共接口成功，返回 B站公共时间，RTT 34ms、修正值 -352ms（界面实测截图/日志）。
7. 前台服务：`dumpsys activity services com.helmd.oneticket.debug` 显示 `isForeground=true foregroundId=2001 types=0x00000001`；点击停止后服务结束。
8. 最高优先级调度资源（定时等待中 `dumpsys`）：`PARTIAL_WAKE_LOCK 'OneTicket:TaskCpu'`、`WifiLock{OneTicket:LowLatency type=4}`、`AlarmManager` 的 `SCHEDULE_FIRE` 精确闹钟均存在；v1.2.0 定时复测再次确认（[scheduled-priority-dumpsys.txt](evidence/scheduled-priority-dumpsys.txt)）。
9. v1.1 历史定时预热记录：目标本地时间 `03:01:38.000`，Mock 大麦在 `03:01:33.280` 被切到前台预热，`03:01:38.118` 首次点击入口，`38.700` 点击提交（[e2e-mock-scheduled-optimized.txt](evidence/e2e-mock-scheduled-optimized.txt)）。
10. 手动 `adb shell cmd appops` 授权、手动 `settings put secure enabled_accessibility_services` 只用于自动化测试；正常用户从工具页系统界面授权，二者等价写入同一系统设置。

## 5. 未完成的运行验证与原因（如实记录）

- **API 23–30 真机/模拟器运行未验证**：本机初始仅有 `system-images;android-36;google_apis_playstore;x86_64`。尝试通过 `sdkmanager` 安装 `system-images;android-23;default;x86_64` 两次，均下载后解压阶段报：
  `Warning: An error occurred while preparing SDK package Intel x86_64 Atom System Image: Error on ZipFile unknown archive.`
  产物 `system.img` 不存在，因此无法启动 Android 6 模拟器。没有用其他版本冒充实测。
- **真实大麦 App 页面未验证**：测试环境未安装真实大麦 App 并登录真实账号；用 `mockdamai` 夹具（相同包名、资源 ID、页面文字与交互结构）验证了真实 AccessibilityService 的节点采集、手势派发和状态机推进。真实大麦的页面改版可能导致“不识别→安全停手”，不等于能自动完成。
- **真实 B站下单未验证**：需要用户真实 Cookie、有效项目/场次/票档与开售状态；只完成了规则移植、响应解析/保护/失败诊断的单测，不能声称已成功下过真实订单。
- **猫眼/纷玩岛/票星球真实接口未联调**：规则按 tickets-master 源码逐条移植并用合成 JSON 单测覆盖，真实 Token 请求未跑。
- **厂商系统后台策略**：未在 MIUI/ColorOS/OriginOS 等 OEM 真机测试；需用户自行允许电池优化忽略/自启动以提升长定时存活率。
- **Android 15 `dataSync` 前台服务 6 小时限制**：属于系统策略，未做越过该限制的持久化/自动恢复（应用被系统结束后不会自动恢复正在等待的任务；精确闹钟仅在已授权且进程未运行时作为备用唤醒，系统强杀/重启后不保证）。

## 6. 旧机使用建议

1. 使用 Release 版安装包（`dist/OneTicket-v1.2.0.apk`），不要安装 `mockdamai-test-fixture.apk` 到真实手机。
2. 首次打开进“工具”页查看“运行环境”，逐项按需开启通知、无障碍、忽略电池优化；Android 12+ 若要用长定时建议允许闹钟权限。
3. 先运行“本地自检”，必须显示“21 项通过”。
4. App 抢票前先人工在大麦打开一次目标演出详情页/票档页核对：票档序号从 0 开始数（第一个可点击票档为 0），确认场次文字与观演人姓名。
5. 若真实页面结构与夹具不同，工具会给出“页面控件与当前配置不匹配/未识别到票档选项/找不到……”等具体原因并停手，**不要反复重试触发风控**，请据原因调整或手动操作。
