# OneTicket 项目全链路研发材料与总结

> 版本：1.3.0（versionCode 4，feature/auto-slider 分支构建）
> 更新：2026-12-23
> 说明：本文档是研发过程、技术方案、实测证据、问题与边界的汇总。所有“真实平台”结论均来自一台 BLD PDA（Android 13 / API 33，arm64-v8a）上的官方大麦 9.0.41 实测；未实测的内容均明确标注。

## 0. 一页总结

- **产品形态**：原生 Android 单应用（Java），包名 `com.helmd.oneticket`，无 Appium/Node/PC 运行时依赖；安装后可直接在手机上配置与执行。
- **已打通的真实链路**：真实大麦 9.0.41 首页 → 演出详情 → 自绘“立即购票” → 真实 `NcovSkuActivity` 选场次/票档 → 确认 → 真实 `DmOrderActivity` 确认购买页 → 自动勾选观演人。自动提交关闭时停在提交前，已实测；自动提交开启时工具点击一次“立即提交”，真实平台随后弹出动态安全验证，未确认订单创建。
- **关键输入层**：Android 无障碍 `AccessibilityService` 负责读页面；真实大麦自绘购买按钮不响应无障碍手势，因此新增 Shizuku 输入后端，通过 `IShizukuService.newProcess` 以 shell UID 执行 `input tap` / `input swipe`，真机实测可打开真实入口。
- **最高优先级调度**：任务线程 `THREAD_PRIORITY_URGENT_AUDIO(-19)` + Java `MAX_PRIORITY`（拒绝时回退 `DISPLAY(-4)`）、`PARTIAL_WAKE_LOCK`、低延迟 `WifiLock`、`AlarmManager.setAlarmClock()` T-5s 唤醒、T-30s 快速复校时、T-5s 预热、T0 按校准时间触发。
- **性能实测**：模拟器 mock E2E 从 v1.0 基线 897ms 优化到 v1.1 582–767ms（六次平均约 669ms，约 -25%）；v1.2.0 即时 701ms、定时预热 580ms。真机普通在售流程从点击入口到勾选观演人约 2.4 秒（非开售瞬时并发场景）。
- **当前硬缺口**：真实提交后的动态图标计数滑块（如“拖动滑块出现完整的三个枕头后就松开”）尚未通过；该页为 `WVUCWebView`（`com.uc.webkit.bb`），无障碍树只有 WebView 容器、无题目节点，现有基于 `nc_1_n1z` 的滑块逻辑无效；需视觉截图识别 + Shizuku 分段触摸。
- **当前硬缺口 2**：带前置日期日历的多场次演出（如 WTT）尚未完整适配；单场次列表+票档的真实页面已通。
- **当前硬缺口 3**：真实提交被验证拦截时，旧版本会显示“已提交，请核对”，容易误解。v1.3.0 已加入提交后 1.8 秒观察与 `WVUCWebView` 检测，遇到验证时改为“提交后平台要求安全验证，订单结果未确认”；该修正只编译和单测通过，尚未在再次弹出的真实验证上复测。
- **安全/边界**：不自动付款；不伪造验证通过、不伪造订单号；只使用用户授权账号；所有测试中的真实个人信息不写入仓库。

## 1. 需求与演化时间线

| 阶段 | 目标 | 产出 |
|---|---|---|
| v1.0.0 | 将三个开源项目（damaihelper、ticket-purchase、tickets）的抢票/监控思路整合成原生 Android 应用 | 三页 UI、单任务、单次提交、时间校准、失败诊断、凭证加密、AGPL-3.0 |
| v1.1.0 | 提高速度和优先级 | URGENT_AUDIO/DISPLAY 线程、WakeLock/WifiLock、AlarmClock T-5s、T-30s 复校、T-5s 预热、事件驱动 12ms、直接 ACTION_CLICK、B站复核∥prepare |
| v1.2.0 | UI 减负与稳定性 | 四页导航（开抢/配置/帮助/工具）、移除小字注解与自造词、帮助分 8 主题、自然中文状态/自检/日志、UI 仪器测试 4 项、30 项 JVM 单测 |
| v1.3.0（feature） | 真实大麦可用性 | Shizuku 输入层、真实详情页启动保护、真实 `NcovSkuActivity` 场次/票档/确认适配、真实 `DmOrderActivity` 观演人 CheckBox 与“立即提交”适配、提交后验证检测与防误报 |

## 2. 参考项目与行业调研

### 2.1 三个参考项目

- **damaihelper**（`C:/Users/Administrator/Desktop/抢票助手/damaihelper-main`）
  - `scripts/live_ticket.py`：点击“立即购买/立即预订/选择票档/选座购买”，按日期/场次顺序选择，停在提交前，不处理验证/支付；
  - `scripts/captcha_solver.py`：`solve_captcha` 缺依赖返回 `MOCK_CAPTCHA`，`solve_slider_offset` 只返回 `track_hint` 或 170，没有真实验证码求解；
  - 强项：预算/偏好排序、售罄后备顺序、预演/预热门控。
- **ticket-purchase**（`ticket-purchase-master`）
  - `damai_appium/damai_app_v2.py`：关闭 `waitForIdleTimeout`、`actionAcknowledgmentTimeout`，`mobile: clickGesture`，批量点击 0.01–0.02 秒间隔；
  - `damai/concert.py`：Selenium 轮询与 JS 点击；无自动滑块成品实现。
- **tickets**（`tickets-master`）
  - `src/services/monitoring.js`：最小 5 秒轮询、定时/限次监控；
  - `src/services/runtime.js`：订单状态/日志/账号/通知管理；不是 App 自动抢票器。

### 2.2 行业常见提效与边界

- 合法提效：HTTP RTT/NTP 校时、TLS/HTTP2 预热、预开页面与登录态、复核与准备并行、幂等提交、高精度定时、减少点击间隔与阻塞等待。
- 验证码：公开资料有视觉识别+拟人轨迹、第三方云码（如影刀文章提到的阿里滑块定制指令）、AutoX.js/Appium/Shizuku 等方案；这些方案成功率受题目变化、设备、账号、IP、频次影响，没有公开证据能保证 100% 或长期稳定。
- 风控：平台服务端会记录账号/设备/IP/操作频率，短时间高频进出、反复提交会升级为“操作过于频繁”动态题或账号盾。客户端无法“绕过”服务端判定；不伪造验证通过、不伪造签名/令牌。
- 结论：可靠路线是“一次干净流程 + 可识别验证自动处理 + 不可识别时停手交还人工 + 准确报告未确认”，而不是伪造成功。

## 3. 技术架构

### 3.1 目录与核心类

| 类/文件 | 职责 |
|---|---|
| `MainActivity.java` | 四页原生 UI：开抢、配置、帮助、工具；配置读写、活动查询、日志/自检渲染 |
| `OneTicketApp.java` | 启动通知渠道、任务仓库日志、Shizuku 初始化、ADB 反向桥初始化 |
| `service/TicketTaskService.java` | 前台服务、单实例 CAS、CPU WakeLock、低延迟 WifiLock、任务线程优先级、取消/释放 |
| `engine/TaskRunner.java` | 定时、校时、预热、开抢触发、引擎调度、异常收尾 |
| `engine/BilibiliBuyEngine.java` | B站购票：复核∥prepare Turbo、单次提交、SubmissionGuard |
| `engine/MonitorEngine.java` | 多平台余票监控 |
| `automation/DamaiFlowEngine.java` | 大麦状态机：详情→旧/真实选票页→观演人/真实确认购买页→提交 |
| `automation/AppAutomationCoordinator.java` | 无障碍事件合并 12ms、决策派发、滑块拦截、终止状态 |
| `automation/DamaiAccessibilityService.java` | 页面节点采集、ACTION_CLICK/gesture、调试广播、Shizuku/ADB桥调用 |
| `automation/ShizukuBridge.java` | Shizuku binder/权限请求；`IShizukuService.newProcess` 执行 `input tap/swipe` |
| `automation/InputBridgeServer.java` | 实验性 `adb reverse` 输入桥（当前未打通，保留作 fallback） |
| `core/ClockSync.java` | HTTP RTT 采样、偏差估计、快速校时、等待到目标时刻 |
| `core/HttpClient.java` | keep-alive HTTP、`warm()` 连接预热、超时重载 |
| `core/TaskValidator.java` | 配置合法性、限购/观演人数/凭证/时间校验 |
| `core/FailureAdvisor.java` | 终态原因→自然中文“发生了什么+下一步”，进度百分比与日志摘要 |
| `core/SubmissionGuard.java` | 待核对订单磁盘标记，未知结果防重复提交 |
| `core/SelfTest.java` | 21 项不联网自检（校时、偏好、状态机、风险停手、配置校验） |
| `core/CredentialVault.java` | Android Keystore 加密保存 Cookie/Token；明文网络禁用/无云备份 |
| `core/TaskConfig.java` | 配置模型与自然中文摘要 |
| `util/AlarmScheduler.java` | 精确闹钟 setAlarmClock(T-5s)/回退 setExactAndAllowWhileIdle |
| `util/Notifications.java` | 任务/提醒通知渠道与前台通知 |

### 3.2 调度与低延迟原理

1. **线程优先级**：任务线程请求 Linux `THREAD_PRIORITY_URGENT_AUDIO(-19)` + Java `Thread.MAX_PRIORITY`；OEM 拒绝时捕获并回退 `THREAD_PRIORITY_DISPLAY(-4)`，日志记录最终结果。
2. **电源/网络**：任务期间 `PARTIAL_WAKE_LOCK("OneTicket:TaskCpu")` + `WifiLock`（API 29+ `WIFI_MODE_FULL_LOW_LATENCY`，旧版 `WIFI_MODE_FULL_HIGH_PERF`）；完成/停止/销毁统一释放；`dumpsys` 已验证。
3. **定时唤醒**：精确闹钟可用时 `setAlarmClock()` 在开售前 5 秒唤醒；不可用时回退 `setExactAndAllowWhileIdle`/`setExact`；只有点击“一键开始”才布防，保存配置不自动开始。
4. **时间校准**：普通 `ClockSync.sync()` 多次采样取优；距开售 ≤10s 用 `syncFast()`（每源一次、连接 1.2s/读 1.5s）；≤2.2s 不阻塞直接开抢；T-30s 再快速校时。
5. **预热**：T-5s 时 B站/大麦 H5 用 `HttpClient.warm()` 建立 TLS keep-alive；App 模式尝试切到大麦；真实大麦 launcher 是 SplashMainActivity 会重置页面，因此检测到最近 cn.damai 事件时跳过自动拉起，改为提示手动切回详情页（已真机日志验证）。
6. **App 自动化热路径**：事件驱动 12ms 合并；可点击节点直接 ACTION_CLICK，文字节点 30ms 手势；最小点击间隔 16ms；冷却从 v1.0 的 600–1600ms 收紧为入口 600ms、票档 350ms、加号 200ms、确认 500ms、观演人 80ms。
7. **B站 Turbo**：独立辅助线程并行 `preflightOutcome()` 与 `client.prepare()`，`Future.get()` 等两者，都通过才进入 createV2；典型热路径 3 RTT→2 RTT；复核失败/异常不提交。

### 3.3 状态机与提交保护

- 旧版/mock 路径：详情“立即购买”入口 → 可点击标题/票档容器 → 数量加号 → 确认 → 观演人 → 提交前停手/单次提交；只点一次，未知结果不重复提交。
- 真实大麦 9.x 路径（v1.3.0）：
  - `ProjectDetailActivity`：`trade_project_detail_purchase_status_bar_container_fl` 为 clickable=false 的自绘按钮，无障碍树无“立即购票”文字；通过 Shizuku `input tap` 点入口中心。
  - `NcovSkuActivity`：`project_detail_perform_flowlayout` 的 clickable ViewGroup 为场次；`project_detail_perform_price_flowlayout` 下的 clickable FrameLayout 为票档（按 top/left 排序匹配 `appPriceIndex`）；`btn_buy_view` 是无文字 LinearLayout 自绘确认按钮。有前置日期日历时（WTT）暂未适配。
  - `DmOrderActivity`：`order_activity_title` = “确认购买”；`text_name` 行与同水平 `checkbox`（CheckBox，`checked`）关联；`立即提交` 为 TextView；自动勾选每个配置的观演人，然后：自动提交关闭→停手提示；开启→只点一次立即提交。
- 真实提交后观察：v1.3.0 在点击真实“立即提交”后等待 1.8 秒；若节点出现 `WVUCWebView`/`uc.webkit` 验证 WebView，则输出 `ACTION_REQUIRED("提交后平台要求安全验证，订单结果未确认…")`，不再报“已提交”；否则才输出“已发起一次提交订单点击，请核对官方订单页”。该修正尚待在真实滑块场景复测。
- 订单结果永不夸大为“已创建”：只有拿到明确订单号（B站）或官方成功页才可标成功；App 自动提交成功也仅标“已提交，请核对”。

## 4. 真机适配与验证过程（关键证据）

真机：BLD PDA，Android 13 / API 33，arm64-v8a / armeabi-v7a，物理 1280×800，应用显示 800×1280；大麦 9.0.41（versionCode 109004100）由用户安装登录。

1. **ADB**：首次 `offline`，`adb reconnect offline` 后授权成功。
2. **无障碍**：OneTicket debug 安装后在系统“无障碍 → 已下载的应用”开启；`dumpsys accessibility` Bound services 包含 OneTicket 大麦自动选票；secure setting 授权方式在部分时刻被系统重置，因此 UI 手动授权更稳。
3. **自动拉起 bug**：真实大麦 launcher → Splash → 首页，会结束此前详情页；v1.3.0 检测最近 10 分钟 cn.damai 事件则跳过自动拉起；真机日志确认。
4. **真实详情页 CTA 不响应无障碍手势**：`DEBUG_TAP 555,1225` 在 OneTicket 自己应用上可切换底部导航，但大麦详情不响应；旋转坐标/短滑动也失败；`adb shell input tap` 可打开 `NcovSkuActivity`。因此改用 Shizuku。
5. **Shizuku**：安装官方 13.6.0，启动命令为 `/data/app/.../lib/arm64/libshizuku.so`（adb shell 启动，服务 13.5）；应用声明 `ShizukuProvider` + `moe.shizuku.manager.permission.API_V23`；权限对话框点“始终允许”；日志 `Shizuku binder received`、`DEBUG_TAP ... shizuku=true`；真实入口成功打开。
6. **真实选票节点**：DEBUG_DUMP 导出 100 节点；见 3.3 的 ID；第一次实测 realSku 适配因子节点 `underId` 不成立失败，改为按几何识别后成功。
7. **真实订单页节点**：uiautomator 确认 `checkbox` checked=false；第一次停手误称“观演人已预选”；改为读取 checked 并自动点击 CheckBox 后，真机截图显示橙色对勾，OneTicket 日志“已勾选观演人”并停手。
8. **真实自动提交**：开启 autoSubmit 后，从首页人工导航触发；日志 `14:03:29.862 正在提交订单（仅点击一次）`；随后真实页出现动态验证“操作过于频繁 / 拖动滑块出现完整的三个枕头后就松开”。工具旧状态误报“已提交，请核对”，实际被验证拦截，未确认订单创建；v1.3.0 已加检测逻辑但未复测。
9. **真实滑块实测**：用 `adb shell input swipe 267 735 560 735 650` 拖到底，真实返回“滑动位置不对哦，请再试一次”。该页面是 `WVUCWebView`（com.uc.webkit.bb），无障碍树只有 WebView 容器节点，没有 DOM 文本/id；现有基于 `nc_1_n1z` 的滑块处理器无效。
10. **网络校时**：真机 B站公共时间，偏差约 -337 至 -686 ms，RTT 约 51–62 ms。

## 5. 验证结果汇总

| 项目 | 结果 | 证据 |
|---|---|---|
| JVM 单测 | 30 / 30 通过（CoreLogic 13、DamaiFlowEngine 9、FailureAdvisor 8） | `docs/evidence/unit-tests.txt` |
| Android UI 仪器测试（API36 模拟器） | 4 / 4 | `docs/evidence/android-ui-tests.txt` |
| Release 自检（历史 v1.2.0） | 21 项通过 | `docs/evidence/`、截图 |
| Mock 大麦 E2E v1.2.0 | 即时 701ms；定时预热 580ms | `docs/evidence/e2e-v1.2-*.txt` |
| 真机真实大麦 pre-submit | 详情→入口→场次→票档→确认→确认页→勾选观演人，约 2.4s | `docs/REAL-DEVICE-TEST-2026-12-23.md`、本地 `real-damai-test/` |
| 真机真实自动提交 | 点击一次“立即提交”后触发动态验证；未确认订单 | 同上 |
| 动态图标计数滑块 | **未通过**（拖到底失败；CV未实现） | 同上 |
| WTT 日期日历 | **未适配** | 同上 |

## 6. 构建、打包与发布

- 工具链：Windows、Android Studio JBR 21、Android SDK（build-tools 36.0.0）、Gradle 8.13 / AGP 8.13.2；`minSdk 23`（Shizuku API 要求 24，通过 `tools:overrideLibrary="rikka.shizuku.api"` 保持最小版本；API23 上所有 Shizuku 调用 `SDK_INT<24` 直接返回 false），`targetSdk 35`。
- 依赖：AppCompat 1.7.1、Material 1.12.0、Core 1.13.0、Shizuku API/Provider 13.1.5（运行时需另装 Shizuku 13.6.0）；无 JNI/无其他 native 库。
- 构建命令：`.\scripts\build.cmd -Offline -Publish`（会覆盖 dist 下 v1.3.0 APK 与 SHA256SUMS）；普通构建 `.\scripts\build.cmd -Offline` 不修改 dist 快照。
- 单测：`.\scripts\test.cmd`（复制到 ASCII 临时目录规避中文路径 argfile 问题）。
- 仪器测试：`.\gradlew.bat :app:connectedDebugAndroidTest --console=plain`（需模拟器/真机、首次需联网拉 AndroidX Test）。
- 本次交付包：`release/OneTicket-v1.3.0-Package/`，包含 release APK、Shizuku APK、Windows 启动 Shizuku 的 ADB 工具/脚本、简洁使用教程、SHA256SUMS。

## 7. 已知问题、风险与后续路线

1. **动态视觉滑块未过**：`WVUCWebView` 无 DOM；必须实现截图识别目标图标完整数量 + Shizuku 分段 `DOWN/MOVE/UP`，按题自适应；当前 v1.3.0 仅修正结果误报，不能声称过滑块。
2. **OneTicket 真实“抢到票”未成功**：因验证拦截，未取得真实订单；mock 的单次提交不等于真实平台通过风控。
3. **真实提交最终点击**：只在被验证拦截的尝试中执行；本次未产生已确认订单；v1.3.0 误报修正在真实页面未复测。
4. **WTT 类前置日历**：日期 `tv_day`/`top_tag` 选择逻辑未实现。
5. **Shizuku 重启失效**：非 root 设备需重新通过 USB/无线调试启动；没有 Shizuku 时无法点开该真机上的自绘入口。
6. **延迟**：每次点击仍新建 `input` 进程；常驻 shell 可进一步降延迟；真实开售排队/库存由服务端决定。
7. **账号风控**：测试期间高频反复进出导致“操作过于频繁”；正式使用时避免短时高频重试；遇到验证停手或人工完成。
8. **Android 6–11 运行未验证**：仅编译、静态守卫和 API36 模拟器/API33 真机实测；Shizuku 在 API<24 自动禁用。

## 8. 复现与调试

- 调试广播（仅 debug build 注册，且只有可调试包生效）：
  - `adb shell am broadcast -a com.helmd.oneticket.DEBUG_DUMP -p com.helmd.oneticket.debug` → `adb logcat -d -s OneTicketDump:I` 查看当前窗口扁平节点（id/text/class/bounds/click/checked）。
  - `DEBUG_TAP --ei x X --ei y Y`：优先 Shizuku，其次 ADB 桥，再次无障碍手势；日志含 `shizuku=`/`bridge=`/`gestureQueued=`。
- 真机日志：`adb logcat -s OneTicketShizuku:V OneTicketBridge:I OneTicketDump:I`；OneTicket UI“运行日志”保留最近 8 行，工具页全部日志。
- 真实测试凭据/账号/姓名/电话不出现在仓库及交付文档中；真机原始截图/XML 仅在本机 `real-damai-test/`，不应提交。

## 9. 交付检查清单

- [x] 源码与依赖声明（含 Shizuku provider/API/权限）
- [x] v1.3.0 release APK 构建成功（sideload，debug 证书签名；商用时替换签名证书）
- [x] 30 项 JVM 单测通过
- [x] Shizuku 13.6.0 官方 APK + Windows ADB 启动脚本
- [x] 最简使用教程（纯文本 + HTML）
- [x] SHA256SUMS
- [ ] 动态视觉滑块通过真机验证（未完成）
- [ ] 真实订单创建成功（未完成）
- [ ] WTT 日期日历适配（未完成）
- [ ] 真实手机多机型复测（仅一台 BLD PDA 实测）

## 10. v1.3.0 补充功能（2026-12-23 下午）
- **多观演人/大麦预选**：`appViewers` 留空时不再要求手动填姓名，真实确认购买页会读取所有 `text_name` + 同行 `checkbox`，统计并保留大麦已经勾选的实名观演人（支持多位）；如果填写姓名（逗号分隔），逐个匹配并勾选。摘要显示“使用大麦已选的观演人”。
- **自动识别场次和票档**：新增 `appAutoPick`（默认开启）与 UI 开关“自动识别场次和票档”。真实选票页若 `tv_price` 已为大于 0 的价格（用户已在大麦选好票档），跳过场次/票档点击直接确认；否则自动选择第一个可购场次与第一个可购票档。关闭开关后仍按原 `appPriceIndex` 选择。
- **抢票强度默认设置**：时间与提交新增“抢票强度”下拉：默认（平衡）= 最多尝试 60 次、重试间隔 300ms；稳妥 = 20 次 / 1000ms；极速 = 100 次 / 300ms。选择后自动填入下方字段，可继续手动修改；用于接口抢票重试策略。
- **兼容性**：`TaskValidator` 允许 App 模式观演人留空（自动模式）；显式填多位姓名时仍校验人数与购买数量一致。JVM 单测 30/30 通过；release/debug 构建成功；新增 UI/真实多观演人/自动识别/强度选择尚未在真机重新走完验证流程（手机仍处于验证页）。
- **交付包**：更新后的 release APK 4,802,513 字节，SHA256SUMS 与教程已同步；教程补充留空使用大麦预选观演人、自动识别开关、抢票强度说明。

## 11. 内置使用引导（Tutorial 模式）
- 新增独立 `TutorialActivity`：“使用引导”清单，7 项实时状态检查：Shizuku 运行、USB 调试、OneTicket 的 Shizuku 授权、无障碍服务、通知权限、忽略电池优化、精确闹钟权限。
- 每项带当前状态（已完成/待完成/未开启等）与直接跳转按钮：打开 Shizuku、打开开发者选项、请求授权、打开无障碍设置、通知设置、电池优化、闹钟权限；一键直达，不用自己找设置入口。
- 首次安装启动 MainActivity 自动打开一次使用引导（`oneticket_ui.tutorial_seen`）；之后可从“帮助”页顶部“打开使用引导”再次进入。
- 引导底部提供“去配置”“去首页开始”两个按钮，直接切到对应页面；引导文案包含首次使用建议（先关闭自动提交演练）。
- 真机 adb 实测（BLD PDA Android 13）：首次启动进入 `TutorialActivity`，uiautomator 确认 7 项状态与按钮均正常显示；当时 Shizuku/USB 调试/授权/通知/电池优化/闹钟已完成 6 项，无障碍因测试时 force-stop 被系统关闭而正确提示“未开启”。
- 新增 `TutorialActivity.java` 并在 AndroidManifest 注册（exported=false）。
