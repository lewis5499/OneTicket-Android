# 三个源项目的整合、缺陷修复与重构决策

本文记录对以下三个项目的实际阅读结论、未采用的部分、已移植/重写的逻辑，以及 OneTicket 中对应的修复位置。三个源项目保持只读未修改，所有改动都在 `OneTicket-Android/`。

## 0. 源项目清单

| 源项目 | 技术栈 | 实际能力 |
|---|---|---|
| `damaihelper-main` | Python + Selenium + 静态 HTML/React + 可选 Ollama | 偏好分类、票价排序、定时、Selenium 选票（止于提交前）、演练模式、Web 控制台 |
| `ticket-purchase-master` | Python + Selenium + Appium(UiAutomator2) | 大麦 Web 自动化、大麦 Android App 自动化（旧版含搜索，V2 坐标/索引点击） |
| `tickets-master` | Tauri 1 + Rust + Vue 3 + SQLite | 大麦 H5 与 B站会员购购票/监控、五平台余票监控、校时、代理订阅、微信通知、SQLite 日志 |

---

## 1. `ticket-purchase-master`：大麦 Android App 流程

### 观察到的可用知识

- App 包名 `cn.damai`，启动 Activity `.launcher.splash.SplashMainActivity`（`damai_appium/damai_app_v2.py:30-37`）。
- 购买入口容器资源 ID：`cn.damai:id/trade_project_detail_purchase_status_bar_container_fl`；按钮文字 `tv_left_main_text` 可能为“立即购买/预约抢票/已预约”等（`damai_app_v2.py:166-172`，`damai_app.py:79-95,116-140`）。
- 新版票档文字可能为空串，V2 在 `project_detail_perform_price_flowlayout` 内按 `FrameLayout` clickable 索引选择（`damai_app_v2.py:179-199`）。
- 数量控件 `layout_num`、加号 `img_jia`（`damai_app_v2.py:205-223`）。
- 确认购买 `btn_buy_view`，旧版 `btn_buy`（`damai_app_v2.py:229-233`，`damai_app.py:98-99`）。
- 观演人页 `recycler_main` / 观演人姓名 / `提交订单`（`damai_app.py:101-115`，`damai_app_v2.py:235-249`）。
- 旧版搜索路径 ID：`homepage_header_search_btn`、`header_search_v2_input`、`search_v2_suggest_recycler`、`ll_search_item`（`damai_app.py:53-64`）。

### 发现的设计缺陷/风险

1. **强绑定桌面 Appium/Node/SDK**：不能在手机上独立运行；Appium 版本/驱动/端口/设备名任一不对就失败（`README.md:46-77,127-164`）。
2. **硬编码平台/设备**：`platformVersion: "16"`、`deviceName: "emulator-5554"` 导致换机/换模拟器即出错（`damai_app_v2.py:30-37`）。
3. **激进等待配置本身有稳定性风险**：`waitForIdleTimeout: 0`、`actionAcknowledgmentTimeout: 0`、`keyInjectionDelay: 0`、`WebDriverWait(...,2)` 易在慢页面读到旧树或元素丢失（`damai_app_v2.py:50-66`）；`ignoreUnimportantViews: False` 的方向是对的，我们保留等价行为 `flagIncludeNotImportantViews`。
4. **盲点与假成功**：`run_ticket_grabbing` 只要异常没抛出就 `return True`；`ultra_fast_click` 对提交按钮失败后未校验，`run_with_retry` 仍可当作成功（`damai_app_v2.py:242-280`）。
5. **不校验 UI 状态**：价格索引不检查是否存在/选中，加号盲目点 `len(users)-1` 次；页面没有数字/最大张量时容易多点或少点（`damai_app_v2.py:205-223`）。
6. **异常后的重试代价大**：`run_with_retry` 失败后 `driver.quit()` 并重建 driver，丢掉人工已导航到的详情页/登录态（`damai_app_v2.py:262-280`）。
7. **硬编码短等待**：`ultra_fast_click`、`smart_wait_and_click` 1.5s 轮询，`time.sleep(0.02)` 等；没有对 UI 实际变化的确认。
8. **无法识别预约/登录/验证弹窗**：可能误点、卡住或点到不安全控件。
9. **V2 丢失旧版可选搜索**：README 称“先到搜索列表，移除搜索步骤”，但实际需要人工先打开目标详情页，没有明确状态机说明。
10. **流程覆盖不完整**：README 承认只处理抢票，预约未考虑（`damai_appium/app.md:19,41-42`）。

### OneTicket 对应实现与修复

- **设备内 AccessibilityService**：`automation/DamaiAccessibilityService.java` + `automation/AppAutomationCoordinator.java`，无需 Appium/PC。
- **确定性状态机**：`automation/DamaiFlowEngine.java`：
  - 页面识别顺序：支付/提交成功页 → 验证/登录提示 → 购票人页 → 票档页 → 详情页；都不是则等待大麦窗口（180s 超时停手）。
  - 详情页：读取 `tv_left_main_text`/入口容器文字；含“预约、缺货、登记、已结束、售罄”等**直接交还人工**；只在白名单 CTA 上点击；最多 3 次入口尝试，8s 未进入票档页停手。
  - 票档页：优先 `FrameLayout clickable` 按`票档序号`选择；`ticket-purchase V2` 的无文字问题保留；同时支持**票档文字**优先匹配。若系统未暴露 FrameLayout，则按**可点击节点 → 带文字叶子节点（按中心去重）**回退。
  - 张数：若 `layout_num` 内有数字文本，**先读当前张数**再决定是否点加号；超过目标停手；没有数字时才按点击计数并限制 `count-1` 次；每次加号后 280ms 稳定窗防重复累加。
  - 确认：只点 `btn_buy_view`/`btn_buy` 或白名单“确定/确定购买/确认选择/选好了/下一步”，**绝不**把“提交订单/支付/预约”当确认。
  - 观演人：支持精确姓名及唯一“姓名 + 身份证掩码”行匹配（如 `张三 · 身份证 3301********0001`）；避免把包含另一观演人姓名的行误匹配。
  - 提交：`autoSubmit=false` 时在所有观演人选好且提交按钮可用后**停止**并交还人工；`autoSubmit=true` 时发出一次 `CLICK` 决策，**下一拍确认点击已派发后才结束**。`onTapResult(false)` 仅在派发失败时允许重试；一旦派发成功，`submitClickIssued` 终结，不会二次点击。
  - 结果诚实：App 模式最终状态为 **`SUBMITTED`（已发起提交）**，不宣称订单已创建；协调器映射见 `AppAutomationCoordinator.handle`。
  - 无障碍配置：`accessibility_service_config.xml` 含 `flagIncludeNotImportantViews`（对应 Appium `ignoreUnimportantViews=false`）、`canPerformGestures=true`、`packageNames="cn.damai"`。
- **兼容旧系统**：API 24+ 用 `dispatchGesture`；API 23 回退 `ACTION_CLICK`（向上找 clickable 父节点）。
- **安全停手**：`FailureAdvisor` 把原因归为：验证码/登录/预约、票档序号越界、找不到加号、数量超目标、确认点击后页面未变、提交按钮不可用、需要配送/选座等。

---

## 2. `damaihelper`：策略、偏好与安全停手

### 采用的逻辑

- **偏好分类器**（`site/strategy.mjs:3-27`）：三类语料（低价/前排/中档），汉字 unigram+bigram 向量，余弦分数阈值 `<0.26` 或与次优类差 `<0.035` 返回 `null`。
- **票档排序**（`site/strategy.mjs:28-39`）：去重、排序、预算×张数过滤、限购、低价/高价/中间档。
- **显式顺序优先**：`site/strategy.mjs:40-52` 与 `config_manager.py:154-186` 的策略字段。
- **安全默认**：`scripts/live_ticket.py:84-157` 对页面跳转、验证码弹窗、选项状态变化、计数不匹配立即停手；只点击选票类控件，**不提交订单、不付款**（`live_ticket.py:118-157`）。
- **单任务编排**：`scripts/task_runner.py:38-100` 互斥 busy 检查、停止事件、状态存储，启发了 OneTicket 的单功能前台服务、取消令牌与日志流。

### 发现的问题/改进点

1. 依赖 PC Chrome/Selenium，且默认需要手动装 Selenium（`README.md:24-36`）；Android 无法直接复用。
2. `live_ticket.py:106` 每次点击后固定 `stop.wait(.35)`，多次点击累计延迟至少 1.4–2 秒；OneTicket 用页面事件/周期轮询，无固定 350ms 等待。
3. `price_of` 对带小数/元起/折后等复杂价格较保守（`live_ticket.py:55-60`）；OneTicket 票档价格由平台结构化字段（元×100/分）解析，UI 显示按分，避免文本正则误读。
4. `choose_tier` 只要求唯一同价票档检查（`live_ticket.py:78-82`）；OneTicket 在推荐时显式处理重复价格去重、数量限购、0 预算=不限、`rates` 1–8 个与正整数校验，并保留 `Planner.rankWithOrder`。
5. 原项目对显式价格顺序与偏好模式的关系没有完全统一；OneTicket 明确“**显式价格顺序优先，其余票档按低价优先补齐**”。
6. 原项目无失败原因/日志分析面板；OneTicket 新增 `FailureAdvisor`（8 个 JVM 测试覆盖）并在首页/工具页实时显示。
7. 模型推理：原项目把 Ollama 放在可选点击推荐环节，开抢路径不调用模型；OneTicket 完全离线，不依赖 Ollama，偏好识别仅本地确定性向量计算。

### OneTicket 对应代码

- `core/PreferenceClassifier.java`（语料、向量、阈值一致移植）
- `core/Planner.java`（预算/限购/显式顺序，额外张数 1–20、价格 1–99999 合法性校验）
- `net/CatalogService.recommendTicketIndex`（仅对未禁用/可售票档推荐；监控模式包含售罄票档供监控选择）
- `core/FailureAdvisor.java`（全任务诊断与日志摘要）

---

## 3. `tickets`：协议、校时、退避、订单保护与五平台监控

### 采用/移植的逻辑

- **大麦 H5 签名**：取 Cookie `_m_h5_tk` 下划线前 token；`sign = md5(token + "&" + t + "&12574478&" + data)`；GET query 固定参数与 `mtop.damai.cn/h5/{api}/{version}/`（`src-tauri/src/dm.rs:13-86`）。
  - `getdetail` 1.2、`subpage.getdetail` 2.0、`customerlist.get` 2.0（`dm.rs:125-185`）。
- **B站接口**：新 `mall-search-items/items_detail/info` 失败/无场次时回退 `show.bilibili.com/api/ticket/project/getV2`；`infoByDate`、`buyer/list`、`addr/list`、`order/prepare`、`order/createV2`、`getPayParam`（`bilibili.rs:67-209,438-594`）。
- **B站订单保护**（`bilibili_guard.rs:61-146`）：提交前写待核对标记，成功/明确拒绝才清，结果未知保留并阻断下次提交；`acknowledge` 需匹配标记 ID。
- **校时**：淘宝 `mtop.common.getTimestamp`、B站 `/x/report/click/now`；各 3 次采样取最低 RTT；`offset = server − local − RTT/2`；`delay = target − offset − local`（`clock.rs:22-100`）。
- **监控规则**：B站 `bili_state`/`bili_availability`、大麦 `damai_availability`、猫眼/纷玩岛/票星球规则（`monitor.rs:67-256`，`ticket_platforms.rs:156-281,548-632`）；poll 连续 5 次失败停止、指数退避封顶（`monitor.rs:258-314`）。
- **HTTP 安全**：redirect policy none（防重放）、订单/监控独立 client、超时、请求头布局（`http.rs:40-95`；测试 `http.rs:180-226`）。
- **校时格式、订单动作 URL、错误码提示**：`bilibili.rs:22-42,329-436`。

### 发现的缺陷/风险与修复

| 源项目问题 | 位置 | OneTicket 修复 |
|---|---|---|
| Cookie/Token/微信凭证明文存储（localStorage/SQLite/`binding.json`） | README:82-86,115 | `CredentialVault`：Android Keystore 不可导出 AES-256-GCM + 随机 IV；`allowBackup=false`、备份/迁移规则排除；凭证不写入配置 JSON/日志/Intent；工具页可一键清除待核对标记但不泄露凭证 |
| 浏览器 `ctoken` 依赖窗口宽高/滚动/触摸等，不能直接跑 Android | `src/services/credentials.js:44-55` | `BiliSignals` 用本机真实 `DisplayMetrics`、密度、触摸/可见性计数生成同格式 32 字节 Base64 ctoken |
| UA 每请求随机（`ua_generator`） | `http.rs:6-8,117-128` | 固定一致 Android Chrome UA，避免同一任务 `device_id`/指纹抖动与额外生成成本 |
| B站 `prepared` 在明确 100009 重试时仍沿用旧 token/ptoken | `bilibili.rs:482-592` | `BilibiliBuyEngine` 仅在 `100009` 且无风控提示时确认标记、清空 `prepared`，下轮重新 prepare；其余未知响应保留标记并停手 |
| 结果判定边界多，容易出现“success=true 但无 orderId” | `bilibili.rs:304-365,401-436` | `BilibiliRules` 严格：`orderCode==0` 且 `success!=false` 且非 review 且 `orderId/order_id` 为纯数字非全零；矛盾响应一律 unknown → `CHECK_ORDER` 停手 |
| 订单保护仅 B站且桌面应用；重定向 POST 风险 | `bilibili_guard.rs` | `SubmissionGuard` Android 文件 fsync + 原子替换；HTTP 层 `setInstanceFollowRedirects(false)`，3xx 一律中止；工具页核对/清除流程；UI 启动前双重检查 |
| 桌面 Tauri/Rust 无法直接用于 Android | 整体架构 | 规则纯 Java 重写（无 JNI/Rust 交叉编译/WebView 依赖）；同一套校时/排序/校验在单进程内执行 |
| 原 README 显示监控首查可无需登录但源码 `http::client` 实际要求 Cookie；各平台登录要求文档不够清晰 | README:56-67 vs `http.rs:40-43` | 配置页按通道动态显示凭证标签/帮助：B站购票/监控需 Cookie；猫眼/纷玩岛需 Token；票星球可选；大麦 H5 需 `_m_h5_tk` |
| `poll` 取消失眠/长期等待在桌面 tokio select；Android 需可中断 | `monitor.rs:258-314` | 全任务 `TaskControl.cancel()` + interrupt；`ctx.sleep` 每 100ms 检查取消；前台服务通知栏停止；App 流程无条件取消 |
| 桌面 local time 直接用于等待，系统时间被改动时风险 | `clock.rs:5-8,28-33` | `ClockSync` 单调锚点（`nanoTime`）维护 epoch；定时最后 200ms 细化到 1ms 循环逼近；签名/等待共用校准后时间 |
| 大麦 H5 下单需页面注入的 Baxia `bx-ua/bx-umidtoken` | `services/credentials.js:21-42`，`dm.rs:317-360` | **不伪造**；大麦 H5 仅解析+监控；真实购票走原生大麦 App 无障碍路径。B站 `ctoken` 属官方前端字段，已按本机信号实现并保留全部风控/人工验证停手 |

---

## 4. 跨项目架构整合

```
┌──────────────────────── OneTicket Android App ────────────────────────┐
│ MainActivity（开抢 / 配置 / 工具）                                    │
│   │ TaskRepository（快照 + 500 条环形日志）                            │
│   │ FailureAdvisor（原因/下一步/进度/日志计数）                        │
│   ▼                                                                    │
│ TicketTaskService（单实例前台服务，FOREGROUND_SERVICE_TYPE_DATA_SYNC）│
│   │ TaskRunner：校验 → 校时 → 定时等待 → 分派                           │
│   ├── Damai App 路径：AppAutomationCoordinator ⇄ AccessibilityService  │
│   │      └─ DamaiFlowEngine（纯 Java 状态机，可 JVM 单测）              │
│   ├── B站接口抢票：BilibiliClient + BilibiliRules + SubmissionGuard     │
│   └── 余票监控：MonitorEngine → 五平台客户端 → MonitorRules              │
│                                                                        │
│ 共用：ClockSync、HttpClient、CredentialVault、ConfigStore、Planner、    │
│       PreferenceClassifier、Notifications、AlarmScheduler              │
└────────────────────────────────────────────────────────────────────────┘
```

### 关键正确性不变量

1. **同一时刻只有一个活动任务**：`TicketTaskService.running` CAS + `TaskControl` 单次 `finish`；重复 ACTION_START 忽略并记录日志。
2. **提交只能一次**：App 状态机 `submitClickIssued`；B站 `SubmissionGuard`；未知响应永不重试；明确拒绝才清标记。
3. **不把不确定当成功**：B站必须拿到合法订单号才 `SUCCEEDED`；App 提交只报 `SUBMITTED`（待核对）。
4. **不裸奔凭证**：凭证只在内存中传给对应 client，不进入 TaskConfig、TaskSnapshot、日志、通知文本。
5. **不绕过平台规则**：验证码/安全验证/登录/预约/选座/配送缺失/限购等全部走明确原因 + 人工动作。

---

## 5. 性能设计对照

| 维度 | 源项目做法 | OneTicket 做法 | 效果 |
|---|---|---|---|
| 运行架构 | Python+Selenium；Python+Appium；Tauri 桌面 | 原生 Android + AccessibilityService + Java 网络 | 去掉 PC/驱动/浏览器整条链路；APK 4.78MB |
| 等待 | WebDriverWait 1.5–5s、`time.sleep` 0.02–0.35s、显式等待 | 110ms 状态机节拍，动作冷却 220–1600ms（按动作风险），无固定多秒等待 | Mock E2E 7 次点击约 897ms（模拟器） |
| 轮询/刷新 | 每步重新查找元素/驱动 | 一次遍历当前窗口树 → 纯内存判定 → 单次手势 | 每拍最多 1400 节点，O(n) 简单匹配 |
| 校时 | 顺序请求 3 次×2 源，wall clock | 同样低 RTT 策略 + 单调锚点 + 毫秒级逼近 | 模拟器实测 RTT 34ms |
| 重试 | Appium 失败后重建 driver | 页面级安全重试，仅明确可重试错误，指数退避，用户可随时取消 | 不丢登录态/不重复提交 |
| 凭证 | 明文 | Keystore AES-GCM | 同等易用性下更安全 |
| 观测 | 控制台/SQLite/前端任务卡 | 首页大状态 + 数值进度 + 诊断原因 + 日志分析 + 全部日志复制 | 用户无需读懂堆栈即可行动 |
| 测试 | 部分单测/模拟页 | 30 JVM 单测 + 4 个 Android UI 仪器测试 + 21 应用内断言 + 模拟夹具无障碍端到端（开/关自动提交两条路径） | 关键自动化经过真实 Android 无障碍派发验证 |

---

## 6. v1.1 二次审查：把速度与优先级拉到应用层上限

首版正确性审查后，v1.1 又对全链路逐层复核，发现并修复了以下剩余瓶颈/竞态：

1. **110ms 固定轮询 + 35ms 最小点击间隔是最大应用侧延迟**（每步平均多等 55ms，7 步约 385ms 潜在浪费）。
   - 修复：`AppAutomationCoordinator` 改为事件驱动热路径：`onAccessibilityEvent` 合并 12ms 即触发下一次判定，点击后不再固定等 110ms，只保留 140ms 兜底；最小点击间隔降至 16ms；UI 无事件时 45ms/140ms/220ms 分级兜底。
   - 点击延迟：可点击节点直接用 `ACTION_CLICK`（避免手势注入管线），文字节点用 30ms 手势；采集时复用一个 `Rect` 减少分配。
   - 实测：同一 mock E2E 从 897ms 降到 582–767ms（平均约 669ms，约 -25%）；定时预热场景 582ms。
2. **动作冷却过于保守**：入口 1600ms、票档 700ms、加号 280ms、确认 1200ms、观演人 220ms。复核确认在事件驱动下有 UI 事件/兜底双重保障，调整为 600/350/200/500/80ms；确认后 4.5s 无页面变化仍停手，提交仍只一次。`SelfTest`/`DamaiFlowEngineTest` 全部通过。
3. **定时任务 T0 之前没有任何预热，且 T0 才拉起大麦**：
   - 修复：T-30s 有界快速复校时（每源 1 次、1.2s 连接/1.5s 读取，最坏 <3s）；T-5s 网络 keep-alive 预热（B站/大麦 H5）或切大麦到前台（App 模式），T0 直接开抢。
   - 修复了 `startTaskFromUi` 在定时模式下也立刻拉起大麦的问题：只在立即任务时拉起；定时任务交给 T-5s 预热。
   - 修复了 `launchDamai` 带 `FLAG_ACTIVITY_RESET_TASK_IF_NEEDED` 可能把大麦任务重置回首页的问题：移除该 flag、用 `NEW_TASK|SINGLE_TOP` 恢复当前页面。
   - 近距离开抢时初始校时可能挤占开抢时刻：只剩 <10s 时用有界 `ClockSync.syncFast()`，<2.2s 时跳过阻塞式校时直接开抢。
4. **精确闹钟只用 `setExactAndAllowWhileIdle`，且保存配置会意外布防**：
   - 修复：精确闹钟授权后改用 `setAlarmClock`，并提前 5s 唤醒预热；未授权回退旧 API。
   - 修复：保存配置不再布防/取消闹钟，只有“一键开始”才布防，结束/停止统一取消；避免只保存配置就半夜自动抢票的意外行为。
   - 修复：精确闹钟备份唤醒与已运行任务相撞时原会记录 `WARN` 污染日志分析，改为 INFO “任务已在运行，忽略重复启动或定时备份唤醒”。
5. **没有最高优先级保障**：
   - 任务工作线程请求 `THREAD_PRIORITY_URGENT_AUDIO(-19)` + Java MAX；失败回退 `DISPLAY(-4)` 并记录日志。
   - 任务期间持有 `PARTIAL_WAKE_LOCK` + 低延迟 `WifiLock`（API 29+ LOW_LATENCY / 旧版 HIGH_PERF），结束/停止/销毁释放；已用 `dumpsys` 验证。
6. **B站 T0 路径 3 个串行 RTT（详情复核 → prepare → create）**：
   - 修复：并行执行“详情复核”和“prepare”，两者都成功后才进入 `createV2`；典型热路径降到 2 个 RTT（`max(复核,prepare)+create`）。复核失败依然不提交；`prepared` 只在明确 100009 后刷新；未知响应继续由 `SubmissionGuard` 阻断；辅助线程提升线程优先级并在取消/结束 `shutdownNow`。
7. **发现并修复首版 App 自动提交的致命缺陷（二次审查重大收获）**：
   - 首版 `handleBuyer` 在 autoSubmit=true 时直接返回 `SUCCEEDED`，协调器从未真正对“提交订单”派发点击；单测只断言了 `SUCCEEDED` 未断言先有 `CLICK`，因此漏过。
   - v1.1 修复：`handleBuyer` 先返回一次 `CLICK(submit)`，`onTapResult(true)` 后下一拍才 `SUCCEEDED`；`onTapResult(false)` 只在手势未派发时允许重试；App 结束状态映射为 `SUBMITTED`（已发起提交，不冒充订单已创建）。新增单测与 mock E2E 均确认出现唯一一次 `CLICK=submit` 并进入成功页；autoSubmit=false 时无 `CLICK=submit`。

### v1.1 实测摘要（Android 16 / API 36 模拟器）

- v1.0 基线：7 次点击 **897ms**（`e2e-mock-success-baseline-897ms.txt`）。
- v1.1 即时任务六次：**608 / 718 / 767 / 712 / 629ms** 及一次定时 **582ms**，范围 **582–767ms**，平均约 **669ms**（约 -25%）。
- v1.1 定时：T-5s Mock 大麦被切到前台详情页（03:01:33.280 vs 目标 03:01:38.000），T0 首次点击 03:01:38.118，提交 03:01:38.700，7 次点击 582ms；等待期间 `dumpsys` 确认 `PARTIAL_WAKE_LOCK 'OneTicket:TaskCpu'`、`WifiLock{OneTicket:LowLatency type=4}` 和精确闹钟存在。
- v1.1 自动提交关闭：到 Bob 选中即停，无 `CLICK=submit`。
- JVM 单测 30/30、release 应用内自检 21/21。

---

## 7. v1.2 审查：界面减负、自然中文、稳定性与真机式 UI 测试

用户反馈“无用小字太多、AI 味重、自己造词缩句”，要求把备注收进帮助并继续完善功能、保证长期可用。v1.2 的处理如下：

### 7.1 界面与文案

- 底部导航从三页改为四页：**开抢 / 配置 / 帮助 / 工具**。
- 首页去掉副标题、版本徽标、常驻“诊断结论”和解释性结尾句；空闲时只显示主卡片、任务设置、运行日志。任务运行或结束后才出现“当前进度”或“结果与建议”。
- 首页日志只显示最近 8 行；只有日志中确实有 `WARN/ERROR` 时才显示一行“日志里有 N 条异常提示”，详细统计在“工具 → 日志分析”。
- 配置页删除每张卡片的编号、所有字段下的小字说明（凭证说明、App 模式操作说明、自适应规则、时区说明、自动提交说明、隐私说明、预警说明等），只保留字段标题和查询状态。六个渠道芯片改为换行排列，不再被横向裁切。
- 新增帮助页，按 8 个主题分条说明：大麦 App 抢票步骤、票档序号怎么填、哔哩哔哩购票、自动提交和付款、什么情况会停下、定时和后台运行、账号和隐私、兼容性和自检。所有原来散落在表单里的小字说明都迁移或重写到这里。
- 工具页去掉凭证存储和明文网络说明、去掉待核对状态下的长篇解释；待核对卡片只在确实存在未核对标记时显示；本地自检结果默认隐藏，运行后才出现。
- 用户可见文案全部改为日常中文：
  - 渠道名：`大麦网页版`、`哔哩哔哩会员购`，不再用 `大麦 H5`、`B站会员购`；
  - 模式名：`自动抢票 / 余票监控`，不再用“接口抢票 / 无障碍抢票”；
  - 状态：`还没开始 / 正在抢票 / 已提交，请核对 / 需要你处理 / 监控结束`；
  - 操作：`查询场次和票档 / 更换观演人 / 保存配置 / 重新校准`；
  - `FailureAdvisor` 的全部结果标题与下一步建议重写，去掉“原因：”前缀和内部术语；
  - `SelfTest` 的 21 项断言标题改成自然中文（“校时计算正确”“能按序号选择第二个票档”“关闭自动提交时，会在提交前停下”等），报告头改为“本地自检：21 项通过”；
  - `TaskRunner`、`TicketTaskService`、`AppAutomationCoordinator`、`BilibiliBuyEngine` 的运行日志去掉线程优先级常量、锁名、T-30s/T-5s 等内部表达，保留可理解的事实（“已设定开售时间”“开售前 5 秒：提前连接哔哩哔哩购票接口”等）。

### 7.2 本轮逻辑复查修复

1. **切换渠道后仍残留上一个平台的演出链接**：`switchPlatform` 清空了 `projectId` 但没清空 `eventInput`，重启后配置页会把旧链接填回来。已同时清空 `eventInput`，并隐藏旧的“已保存”提示。
2. **切换场次查询票档时，票档下拉框仍显示上一场次的票档**：异步查询期间旧列表可被误选并让配置看起来有效。现在切换场次立即清空旧票档并显示“正在查询票档…”，失败时明确显示“票档查询失败，请重试”。
3. **票档顺序输入框变化时不更新“已判断/将按…处理”提示**：已为该输入框补充监听。
4. **本地自检日志前缀重复**：原日志写成“本地自检完成：本地自检：21 项通过”，已改为直接记录报告首行。
5. **大麦页面等待超时此前没有专门说明**：`FailureAdvisor` 现在把“等待大麦演出详情页超时”归类为“没等到大麦页面”，提示确认已登录、停在详情页、保持亮屏。
6. **预热日志断言过满**：Android 10+ 后台启动可能被系统静默拦截而 `startActivity` 不抛异常，日志改为“已尝试把大麦 App 切到前台，请确认…”，不再假定一定成功。
7. **保存配置后的提示残留**：切换渠道后旧的“已保存。”不再留在时间卡片下方。

### 7.3 稳定性与长期运行

- 所有配置修改在保存或页面离开时写入 `SharedPreferences`；Activity 重建后能从配置恢复，并由仪器测试验证。
- 前台服务 `TicketTaskService` 负责任务全生命周期：单实例 CAS、`PARTIAL_WAKE_LOCK`、低延迟 `WifiLock`、前台通知、完成/停止/销毁统一释放资源；日志有内存上限，界面刷新经 `Handler` 投递并检查 Activity 是否已销毁。
- 待核对订单标记是磁盘文件（`order_guard`），不随进程结束丢失；App 进程被系统回收后不会自动恢复正在等待的普通任务，这是 Android 限制，已在帮助和兼容性文档写明。
- 保留 v1.1 的全部保护：单任务、单次提交、`SubmissionGuard`、明确订单号才显示“订单已创建”、验证码/登录/选座/预约/限购/配送等停手条件、不绕过风控、不自动付款。

### 7.4 v1.2 实测

- JVM 单测：**30 通过 / 0 失败**。
- Android UI 仪器测试（`connectedDebugAndroidTest`，API 36 模拟器）：**4 通过 / 0 失败**：
  - `tabsConfigSaveHomeAndSelfTest`：四页切换、App 配置输入并保存、首页摘要更新、帮助页显示、工具页自检 21 项通过；
  - `channelFormsShowCorrectFieldsWithoutCrashing`：哔哩哔哩自动抢票/余票监控、大麦网页版、猫眼、纷玩岛、票星球、大麦 App 六种表单切换；
  - `savedAppConfigSurvivesRecreation`：保存后 Activity 重建，摘要与票档序号仍为输入值；
  - `rapidNavigationAndRepeatedSelfTestDoNotCrash`：连续 5 轮快速切四页、连续两次自检、再次重建，无崩溃。
- Release v1.2.0 安装后首启与自检：**21 项通过**，无 `FATAL EXCEPTION`。
- v1.2.0 Mock 大麦即时端到端：7 次点击 **701 ms**，仅一次 `CLICK=submit`（`docs/evidence/e2e-v1.2-immediate-701ms.txt`）。
- v1.2.0 Mock 大麦定时预热端到端：目标北京时间 11:31:06，Mock 大麦 03:31:00.953 被切到前台，入口 03:31:05.790 → 提交 03:31:06.370，7 次点击 **580 ms**，仅一次提交；等待中 `dumpsys` 再次确认 `OneTicket:TaskCpu`、`OneTicket:LowLatency`、`SCHEDULE_FIRE`（`docs/evidence/e2e-v1.2-scheduled-580ms.txt`、`docs/evidence/scheduled-priority-dumpsys.txt`）。
- 仍未验证：真实大麦/B站账号与真实开售下单；API 23–30 运行验证；OEM 后台策略。以上限制与 v1.1 相同，没有用模拟结果替代真实结果。
