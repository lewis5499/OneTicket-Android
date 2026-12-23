# OneTicket 一键抢票助手（Android）

把 `damaihelper`、`ticket-purchase`、`tickets` 三个项目的有效逻辑拆解后，重写成一个**原生 Android 单应用**：不依赖电脑、Appium、Node、Chrome 或 Tauri，安装即可配置；首页只有一个主按钮 **“一键开始”**，并实时显示 **抢票进度、失败/受阻原因、下一步建议和日志分析**。

- 应用名：**OneTicket 抢票助手**（`com.helmd.oneticket`）
- 版本：`1.2.0`
- 兼容范围：`minSdk 23`（Android 6.0）→ `targetSdk 35`（Android 15），在 Android 16 / API 36 模拟器实测
- 最终安装包：[dist/OneTicket-v1.2.0.apk](dist/OneTicket-v1.2.0.apk)（4.78 MB，已签名，可直接侧载）
- 哈希与签名：见 [dist/SHA256SUMS.txt](dist/SHA256SUMS.txt)

> 合规边界：仅用于**本人账号**的辅助选票/监控；不绕过验证码、排队、限购、实名或风控；遇到这些情况立即停止并交还人工；不自动付款。接口可能变化，任何工具都不能保证真实开抢一定成功。

---

## 1. 一眼看懂：装好之后怎么用

### 推荐路径 A：大麦 App 抢票（主路径，适配手机端专属票）

1. 安装 [OneTicket-v1.2.0.apk](dist/OneTicket-v1.2.0.apk)。
2. 打开 **工具** → **无障碍设置** → 开启 **“OneTicket 大麦自动选票”**。
3. 在真实大麦 App 中登录，手动打开目标演出详情页，确认场次/日期与票档位置。
4. 回到 OneTicket → **配置**（默认通道就是“大麦 App 抢票”）：
   - 填 **观演人姓名**（逗号或换行分隔，必须与大麦 App 内实名观演人一致，顺序即张数）。
   - 填 **票档序号**（从 0 开始，表示票档页里第几个可点击票档）；若页面能看到价格文字，填 **票档文字** 更稳，会优先按文字匹配。
   - 可选填 **场次/日期文字**（票档页有场次选择时使用）。
   - **自动提交订单** 默认开启：会自动选票、选观演人并点击**一次**“提交订单”；关闭则选好票档、张数、观演人后停在提交前，由你手动提交。
5. 回 **开抢** → 点 **一键开始**。工具会自动拉起大麦；如果不在演出详情页会等待并提示，进入后开始操作。
6. 首页实时显示进度、当前步骤和结果；完成后状态为 **“已提交，请核对”**（不等于订单已创建），请立即到官方订单页核对并支付。

### 推荐路径 B：B 站会员购（接口抢票 / 余票监控）

1. **配置** → 通道选 **B站会员购** → 任务类型选 **接口抢票**（或 **余票监控**）。
2. 从已登录的 B 站网页请求头复制完整 Cookie（需含 `SESSDATA`、`bili_jct`，建议含 `buvid3`）填入 **账号凭证**。
3. 粘贴官方活动链接或编号 → 点 **加载活动与票档**。工具会解析场次/票档、**按你的偏好/预算/限购自动推荐首选票档**，同时自动加载观演人与地址。
4. 选择/确认观演人（数量必须与购买张数一致）、联系人、电话；配送票选择收货地址。
5. 回 **开抢** → **一键开始**：
   - 自动提交开启：复核可售与价格 → 准备订单 → 提交**一次**；返回明确订单号后状态为 **“订单已创建”**，并提供官方订单详情入口。
   - 自动提交关闭：只复核可售并准备订单凭证，**不会提交订单**，停在提交前交还人工。
   - 提交结果不明确（超时/5xx/重定向/矛盾响应）：保留本地待核对标记并停止，**绝不自动重试提交**。

### 推荐路径 C：大麦 H5 / 猫眼 / 纷玩岛 / 票星球 余票监控

1. 选择对应监控通道（大麦 H5 仅用于解析与监控；购票请走路径 A）。
2. 填 Cookie 或 Token → 粘贴活动链接/编号 → **加载活动与票档** → 选场次与票档。
3. 设置查询间隔（默认 30 秒，5–3600 秒）、最多查询次数（0 不限）及可选结束时间。
4. **一键开始**；首次确认有票后发送高优先级通知并停止查询。连续 5 次查询失败会停止并提示原因。

---

## 2. 界面：少解释，把说明放进“帮助”

底部导航四页，页面只留操作必需的信息，说明性文字统一放进“帮助”：

| 页面 | 内容 |
|---|---|
| **开抢** | 顶部只显示当前状态、一句结果或下一步、进度、一键开始/停止。下方按需显示“当前进度”或“结果与建议”；空闲时不显示诊断卡片。再下方是任务设置和最近 8 行运行日志。 |
| **配置** | 购买渠道、门票信息、选票偏好、时间与提交四块；只显示当前平台需要的字段，不再有缩写术语和逐项小字说明。 |
| **帮助** | 8 个分组：大麦 App 抢票、票档序号怎么填、哔哩哔哩购票、自动提交和付款、什么情况会停下、定时和后台运行、账号和隐私、兼容性和自检。 |
| **工具** | 时间校准、运行环境与权限入口、待核对订单（仅在有记录时出现）、日志分析、本地自检、全部日志。 |

- 文案改成日常中文：如“一键开始”“查询场次和票档”“价格从低到高”“已提交，请核对”；不再出现“通道 / 接口抢票 / 事件驱动 / 复校时 / 最高优先级唤醒”等词。
- `FailureAdvisor` 把结束状态整理成“发生了什么 + 下一步怎么做”，例如“订单结果还没确认 → 先到官方订单页核对……”“已停在提交前，还没下单 → 核对后手动提交”。
- 首页日志只显示最近 8 行；日志有异常时首页只提示条数，详细统计和最近一条问题在“工具 → 日志分析”，全部日志也在工具页。
- 本地自检的 21 项都用自然中文描述，例如“校时计算正确”“能按序号选择第二个票档”“关闭自动提交时，会在提交前停下”。

截图（v1.2.0，本机 Android 16 模拟器实测）：

| 首页（空闲） | 配置页 | 帮助页 |
|---|---|---|
| ![首页](dist/screen-release-home.png) | ![配置](dist/screen-config-top.png) | ![帮助](dist/screen-help-top.png) |
| **工具页自检** | **定时预热后自动提交** | **帮助页（续）** |
| ![自检](dist/screen-release-selftest.png) | ![定时提交](dist/screen-scheduled-success.png) | ![帮助续](dist/screen-help-bottom.png) |

---

## 3. 三个项目如何被整合与修复

详见 [docs/SOURCE-INTEGRATION-ANALYSIS.md](docs/SOURCE-INTEGRATION-ANALYSIS.md)。摘要：

| 来源 | 被采用的核心 | 原设计问题 | OneTicket 的做法 |
|---|---|---|---|
| **damaihelper**（Python/Selenium） | 偏好最近邻分类器 `site/strategy.mjs`；票档预算/限购/显式顺序优先（`Planner`）；默认演练、验证停手、先确定策略再执行 | PC Chrome/Selenium 依赖；每步固定 0.35s 等待；无 Android 端；无失败原因面板；Web 限购/预算边界较薄 | 分类器与排序**纯 Java 重写** + 更严格预算/限购/张数校验；去掉固定延迟；在加载票档时直接推荐首选；失败原因分类展示；保留“不绕过验证”的停手策略 |
| **ticket-purchase-master**（Python/Appium） | 大麦 App 真实页面结构认知：包名 `cn.damai`、购买入口容器 ID、票档序号点击、`layout_num/img_jia`、`btn_buy_view`、观演人选择、`提交订单`；原生点击代替 WebDriver 的思路 | 依赖 PC+Appium；写死 Android 16/设备名；`waitForIdleTimeout=0` 等激进设置可能读到旧 UI；固定 2s 等待；**不读选中状态、不验证张数、不验证提交是否点到**；`run_ticket_grabbing` 未抛异常即返回 True；失败后重建驱动丢掉人工页面状态；提交后重试风险 | **改为设备内 AccessibilityService + 纯 Java 确定性状态机**：页面识别→入口→票档/张数/确认→观演人→提交；已选中不重复点；读数字校验张数；等待 280ms 防 UI 滞后导致重复加号；**只看真实页面变化，不靠固定延迟**；不识别/越界/验证码/预约/登录/支付页全部安全停手；**提交点击只发一次**，只有派发成功后的下一拍才结束，且状态为“已发起提交”而非“订单已创建” |
| **tickets**（Tauri + Rust + Vue） | 五平台解析与可用性规则（大麦/会员购/猫眼/纷玩岛/票星球）；大麦 H5 MD5 签名（`_m_h5_tk`）；B站 `prepare → createV2` 与订单保护；校时（TAOBAO/B站公共时间、最低 RTT）；退避与 5 次失败停止；待核对保护；搜索/加载/通知体验 | 桌面 Tauri 架构不能直接装 Android；凭证明文存在 localStorage/SQLite 与 `binding.json`；`biliCredentials` 依赖浏览器窗口指纹；随机 UA 每请求变化可能造成同一任务指纹不一致；B站 `prepared` 在明确库存不足重试时沿用旧 token/ptoken；`run_ticket_grabbing` 式“无异常即成功”无 | 规则**移植为纯 Java** 在五平台复用；Keystore AES-GCM 加密凭证并排除备份；Android 显示指标生成 ctoken；固定一致 UA；**明确 100009 才清标记并刷新 `prepared`**；网络不确定/重定向/成功标志为真但无订单号 → 保留 fsync 待核对标记并停手；`SubmissionGuard` 泛化保护；单调时钟锚点防系统时钟跳变；单实例单并发任务 |
| 额外新增（原项目都没有） | — | 没有面向手机的一键式体验、兼容性自检、失败原因、日志分析、可验证的自检与真机式模拟夹具 | 原生 Android UI；权限/API 自检（通知、无障碍、精确闹钟、电池、安装大麦）；`FailureAdvisor`；本地自检；`mockdamai` 测试夹具完成真正无障碍端到端验证；前台服务 + 通知/停止；Keystore 凭证库 |

### 不欺骗自己：哪些能力刻意没有做

- **没有伪造大麦 H5 下单所需的 Baxia 设备凭证**（`bx-ua`/`bx-umidtoken` 由官方 H5 风控脚本生成）。原桌面项目通过在浏览器中执行官方脚本拿凭证；Android 上我们**不伪造/不绕过**，大麦购票走原生 App 无障碍流程，H5 只做解析与监控。这是可靠且合规的工程取舍。
- **不绕过验证码/排队/风控**；遇到验证、登录、预约、需要选座、配送缺失等全部停手并给出原因。
- **不自动付款**；订单创建/提交后由你到官方页面核对支付。

---

## 4. v1.1 极速档：最高优先级调度、事件驱动与实测

> v1.2.0 完整保留本节的调度、预热、事件驱动和提交保护逻辑，只重做了界面与文案；本节 582–767ms 是 v1.1 的原始对照数据，v1.2.0 最终实测是即时 **701ms**、定时预热 **580ms**（见第 6 节）。

不宣称“绝对最快”（公网 RTT、平台风控、真实 App 渲染才是主要延迟），但 v1.1 把 **调度优先级、唤醒、预热、点击路径、UI 响应速度** 全部拉满，并用同一模拟夹具做了前后对照：

### 4.1 本轮新增/重做的极限优化

1. **最高线程优先级**：任务工作线程请求 `Process.THREAD_PRIORITY_URGENT_AUDIO`（Linux nice `-19`，应用可请求的最高档）+ Java `Thread.MAX_PRIORITY`；部分 OEM 拒绝时自动回退 `THREAD_PRIORITY_DISPLAY(-4)`，并在日志里写明实际生效档位。B站并行复核线程同样提升优先级。
2. **最高电源/网络优先级**：任务启动即申请 `PARTIAL_WAKE_LOCK`（`OneTicket:TaskCpu`，任务期间保持 CPU 唤醒，最长 6 小时）与低延迟 `WifiLock`（API 29+ 用 `WIFI_MODE_FULL_LOW_LATENCY`，旧版用 `WIFI_MODE_FULL_HIGH_PERF`），结束/停止/销毁时释放。已用 `adb shell dumpsys power` / `dumpsys wifi` 实测确认存在。
3. **最高优先级定时唤醒**：授权精确闹钟后使用 `AlarmManager.setAlarmClock()`（Doze/App Standby 均豁免，系统会提前唤醒），并在 **T-5 秒** 触发备用启动；未授权时回退 `setExactAndAllowWhileIdle`，再不行由前台服务等待。**只有点“一键开始”才会布防闹钟**；仅保存配置绝不自动开跑。
4. **事件驱动无障碍热路径**：无障碍事件到达后仅合并 `12 ms` 即拉取下一次决策（旧版固定 110 ms 轮询）；点击后的事件通常直接把下一拍提前到约 12 ms；周期 tick 只作 140 ms/45 ms 兜底。可点击节点优先 `ACTION_CLICK` 直调（省去手势注入），文字标签才用 30 ms 手势；`Rect` 复用减少每拍分配。
5. **动作冷却整体收紧**（仍保留安全边界）：入口 600 ms、票档 350 ms、加号稳定窗 200 ms、确认 500 ms、观演人 80 ms、最小点击间隔 16 ms；提交仍只点击一次，确认点击后 4.5 s 页面不变即停手。
6. **开售前两阶段预热（定时任务）**：
   - **T-30 秒**：执行有界快速复校时（每源 1 次、连接 1.2s/读取 1.5s，最坏 <3 秒），纠正设备时钟漂移；
   - **T-5 秒**：B站/大麦 H5 建立 HTTPS keep-alive 连接；大麦 App 任务把大麦现有任务切到前台（**移除 `RESET_TASK_IF_NEEDED`，保留已打开的详情页，不会把人踢回首页**）；
   - **T0**：按服务器校准时间触发；若任务在距离开售 <2.2 秒才启动，跳过阻塞式校时直接开抢。
   - 定时任务不再在点击开始时立刻拉走大麦页面；只由 T-5 秒预热负责。
7. **B站接口 Turbo 并行**：T0 起不再串行 `复核详情 → prepare → create`（3 个 RTT），而是 **复核详情 ∥ prepare** 并行执行，两者都通过后才发 `createV2`（2 个 RTT 等效）。任何一项复核失败都不会提交；待核对保护、风控停手、刷新 `prepared` 规则完全保留。
8. **其余结构与安全设计保持**：原生 Android 无 Appium/Node/Chrome/Tauri；单线程任务执行 + 单实例前台服务；连接池 HTTP、禁止重定向、固定 UA、禁用明文流量；Keystore AES-256-GCM 凭证；B站成功必须有合法订单号，未知结果保留 fsync 标记停手；五平台监控退避/5 次失败停手；偏好推荐在加载阶段完成、开抢路径零模型调用。

### 4.2 模拟夹具实测（Android 16 / API 36，同一 `mockdamai` 流程）

“7 次点击”指入口 → 票档 1 → 加号 → 确认 → Alice → Bob → 提交；从入口点击到提交点击计时。

| 版本/运行 | 耗时 | 说明/证据 |
|---|---:|---|
| v1.0 基线 | **897 ms** | [e2e-mock-success-baseline-897ms.txt](docs/evidence/e2e-mock-success-baseline-897ms.txt) |
| v1.1 即时 #1 | **608 ms** | [e2e-mock-success-optimized-608ms.txt](docs/evidence/e2e-mock-success-optimized-608ms.txt) |
| v1.1 即时 #2 | **718 ms** | [e2e-mock-success-optimized-718ms.txt](docs/evidence/e2e-mock-success-optimized-718ms.txt) |
| v1.1 即时 #3 | **767 ms** | [e2e-mock-success-optimized-767ms.txt](docs/evidence/e2e-mock-success-optimized-767ms.txt) |
| v1.1 即时追加两次 | **712 ms / 629 ms** | 同机连续运行（冷启动 mock，模拟器调度抖动） |
| v1.1 **定时 + T-5s 预热 + T0 触发** | **582 ms** | [e2e-mock-scheduled-optimized.txt](docs/evidence/e2e-mock-scheduled-optimized.txt) |

- v1.1 六次运行 **582–767 ms，平均约 669 ms**，相比基线 897 ms **平均缩短约 25%**（模拟器测量，真实平台以网络/页面渲染为准）。
- 定时实测：目标本地时间 `03:01:38.000`，Mock 大麦于 `03:01:33.280` 被预热到详情页（T-4.72s）；引擎于 `03:01:38.118` 首次点击入口，`38.700` 点击提交并进入成功页，7 次点击 **582 ms**；全程无重复提交、日志分析 0 错误/0 警告。
- 等待期间 `dumpsys` 实测：`PARTIAL_WAKE_LOCK 'OneTicket:TaskCpu'`、`WifiLock{OneTicket:LowLatency type=4}`、`AlarmManager` 精确 `SCHEDULE_FIRE` 闹钟；证据归档于 [scheduled-priority-dumpsys.txt](docs/evidence/scheduled-priority-dumpsys.txt)。
- 自动提交关闭优化版：到 Bob 选中即停，**无 `CLICK=submit`**，日志见 [e2e-mock-handoff-optimized.txt](docs/evidence/e2e-mock-handoff-optimized.txt)，截图见 [screen-e2e-handoff.png](dist/screen-e2e-handoff.png)。
- 注：模拟器的系统时间与公共时间存在约 0.1–0.35 秒偏移，因此触发遵循**校准后的服务器时间**，日志本地时间戳会随校准偏移略有前后差。

---

## 5. Android 多版本兼容性

完整矩阵与 API 守卫见 [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md)。核心：

- `minSdk 23` / `compileSdk 35` / `targetSdk 35`；**Android 6.0 到 Android 15 安装**；Android 16（API 36）模拟器实际运行验证。
- API 23：无 `dispatchGesture` → 自动回退 `AccessibilityNodeInfo.ACTION_CLICK`（爬到可点击父节点）；无通知渠道 → 兼容构建；WakeLock 用旧版 `WIFI_MODE_FULL_HIGH_PERF`。
- API 24+：可点击节点优先直接 `ACTION_CLICK`；文字节点用 30ms `dispatchGesture`。
- API 29+：低延迟 WiFi 锁切换为 `WIFI_MODE_FULL_LOW_LATENCY`；`FOREGROUND_SERVICE_TYPE_DATA_SYNC`。
- API 26+：通知渠道；API 29+：`FOREGROUND_SERVICE_TYPE_DATA_SYNC`；API 31+：精确闹钟权限检测与引导（失败时仍由前台服务等待）；API 33+：运行时通知权限；API 34+：`FOREGROUND_SERVICE_DATA_SYNC` 权限与 `dataSync` 类型；API 35：`dataSync` 6 小时限制已知。
- 页面前台服务、停止操作、无障碍配置均为显式 `cn.damai` 范围；未申请悬浮窗/读取全部应用等敏感权限。
- **如实说明**：本机只有 API 36 的模拟器镜像；尝试安装 Android 6 x86_64 镜像两次均因仓库返回 `Error on ZipFile unknown archive` 失败（见 `docs/COMPATIBILITY.md`），因此 **API 23–30 未做真机/模拟器运行验证**，只做了构建、静态 API 守卫审查与单测；请在目标旧机上做一次“权限自检 + 本地自检”再实际使用。

---

## 6. 验证证据（本机实际执行）

| 验证 | 结果 | 证据 |
|---|---|---|
| JVM 单测（CoreLogic 13 / DamaiFlowEngine 9 / FailureAdvisor 8） | **30 通过，0 失败** | [docs/evidence/unit-tests.txt](docs/evidence/unit-tests.txt) |
| 应用内本地自检（release APK，模拟器） | **21 通过，0 失败** | [dist/screen-release-selftest.png](dist/screen-release-selftest.png) |
| Android UI 仪器测试（模拟器 API 36，`connectedDebugAndroidTest`） | **4 通过，0 失败**：四页切换、配置保存与重建恢复、六个渠道表单切换、快速切页与重复自检 | [docs/evidence/android-ui-tests.txt](docs/evidence/android-ui-tests.txt)、[android-ui-tests.log](docs/evidence/android-ui-tests.log) |
| v1.2.0 Mock 大麦即时端到端 | 入口→票档1→加号→确认→Alice→Bob→**提交一次**→成功页；**701 ms** | [e2e-v1.2-immediate-701ms.txt](docs/evidence/e2e-v1.2-immediate-701ms.txt) |
| v1.2.0 Mock 大麦定时 + 预热 | T-5s 预热（03:31:00.953）；入口 03:31:05.790 → 提交 03:31:06.370，7 次点击 **580 ms**；仅一次提交 | [e2e-v1.2-scheduled-580ms.txt](docs/evidence/e2e-v1.2-scheduled-580ms.txt)、[scheduled-priority-dumpsys.txt](docs/evidence/scheduled-priority-dumpsys.txt)、[screen-scheduled-success.png](dist/screen-scheduled-success.png) |
| Mock 大麦端到端 v1.1（自动提交开） | 入口→票档1→加号→确认→Alice→Bob→**提交一次**→成功页；六次 582–767ms，平均约 669ms（基线 897ms） | [e2e-mock-success-optimized-608ms.txt](docs/evidence/e2e-mock-success-optimized-608ms.txt)、[e2e-mock-success-optimized-767ms.txt](docs/evidence/e2e-mock-success-optimized-767ms.txt)、[dist/screen-e2e-success.png](dist/screen-e2e-success.png) |
| Mock 大麦 v1.1 定时 + 预热 | T-5s 切大麦前台预热；T0 触发后 7 次点击 **582ms**；无重复提交 | [e2e-mock-scheduled-optimized.txt](docs/evidence/e2e-mock-scheduled-optimized.txt)、[scheduled-priority-dumpsys.txt](docs/evidence/scheduled-priority-dumpsys.txt)、[screen-scheduled-success.png](dist/screen-scheduled-success.png) |
| Mock 大麦 v1.1（自动提交关） | 到选择完 Bob 为止，**无 CLICK=submit**，停手交还人工 | [e2e-mock-handoff-optimized.txt](docs/evidence/e2e-mock-handoff-optimized.txt)、[dist/screen-e2e-handoff.png](dist/screen-e2e-handoff.png) |
| 高优先级调度资源（定时等待中） | `PARTIAL_WAKE_LOCK OneTicket:TaskCpu`、`WifiLock OneTicket:LowLatency type=4`、`AlarmClock SCHEDULE_FIRE` 均实测存在 | [docs/evidence/scheduled-priority-dumpsys.txt](docs/evidence/scheduled-priority-dumpsys.txt) |
| 真实公共时间校时（模拟器联网） | 来源 Bilibili 公共时间，RTT 34ms，修正值 -352ms，误差约 ±1017ms | 见本 README 第 4 节 / 运行日志 |
| 前台服务 | `isForeground=true foregroundId=2001 types=0x1`，停止按钮后服务结束 | adb `dumpsys activity services` 实测 |
| Release APK 签名/清单 | v1+v2 验签通过；`com.helmd.oneticket`、1.2.0（versionCode 3）、`minSdk 23`、`targetSdk 35`；4,778,508 字节 | [dist/SHA256SUMS.txt](dist/SHA256SUMS.txt)、[apk-badging.txt](docs/evidence/apk-badging.txt)、`apksigner verify` |
| Release 首启与自检 | 安装、首启无崩溃；自检 21/0 | [dist/screen-release-home.png](dist/screen-release-home.png)、[dist/screen-release-selftest.png](dist/screen-release-selftest.png) |

**未验证/不可声称**：
- 没有真实大麦/B站账号、真实活动票档和真实开售时刻；**未验证真实平台下单成功**，不保证抢到票。
- 大麦 App 流程用结构相同的 `mockdamai` 夹具验证了自动化本身；真实大麦 App 页面/控件 ID 可能随版本变化，工具遇到不识别会安全停手而非盲点。
- B站接口下单/监控网络路径按源码规则实现并通过解析/保护单测，但没有用真实 Cookie 发起真实下单。
- 猫眼/纷玩岛/票星球解析规则移植并通过合成数据单测，未用真实 Token 联调。

---

## 7. 构建、测试与复现

环境：Windows + Android Studio JBR 21（`C:\Program Files\Android\Android Studio\jbr`）+ Android SDK（platforms 33/34/35，build-tools 36.0.0，platform-tools，emulator）。Gradle 8.13 / AGP 8.13.2。

```powershell
# 在项目根目录；已带 Gradle Wrapper
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\scripts\build.cmd -Offline        # 编译 release/debug/mock 到各自 build/outputs，不改动已提交的 dist 快照
.\scripts\build.cmd -Offline -Publish   # 需要重新发布 dist/ 下的 APK 与 SHA256SUMS.txt 时使用
.\scripts\test.cmd                  # 30 个 JVM 单测（自动复制到 ASCII 临时目录绕开 Windows 中文路径 argfile 问题）
.\gradlew.bat :app:connectedDebugAndroidTest --console=plain   # 模拟器上 4 个 UI 仪器测试；首次需联网下载 AndroidX Test 依赖
```

> 仓库不包含 `local.properties`、`.gradle/`、`build/` 和根目录临时日志。首次用 Android Studio 打开项目会自动生成 `local.properties`；命令行构建也可以自行创建它（`sdk.dir=...`）或设置 `ANDROID_SDK_ROOT`。`dist/` 中保留了 v1.2.0 安装包、测试夹具、截图和校验值，作为可下载的发布快照；日常 `scripts\build.cmd` 只写入被忽略的 `build/` 目录，运行 `git status` 应保持干净。APK 每次重新签名后的哈希都会变化，只有准备更新发布包时才使用 `-Publish` 覆盖 `dist/` 并提交。
>
> 为什么测试脚本要复制到 ASCII 路径？Windows 下 Gradle 测试 worker 的 argfile/classpath 对中文工作目录存在编码问题（表现为 `ClassNotFoundException` 但 `.class` 确实已生成）；`app` 的 APK 构建在中文路径下可正常工作。脚本会自动处理，不需要你移动工程。
>
> `android.overridePathCheck=true` 仅用于允许 AGP 在当前中文路径构建；如迁移到纯 ASCII 路径可移除。

### 模拟器复现（可选）

```powershell
adb install -r dist/OneTicket-v1.2.0-debug.apk
# 仅用于测试夹具：会占用 cn.damai 包名，绝不要装到有真实大麦的手机上！
adb install -r dist/mockdamai-test-fixture.apk
adb shell settings put secure enabled_accessibility_services com.helmd.oneticket.debug/com.helmd.oneticket.automation.DamaiAccessibilityService
adb shell settings put secure accessibility_enabled 1
# 注意：安装/force-stop 本应用会清掉无障碍启用状态，请先启动应用再做上面两步。
```

配置两名观演人 `Alice,Bob`、票档序号 `1`，打开“自动提交订单”后回首页点 **一键开始**；`adb logcat -s MockDamai:I` 可观察到与 `docs/evidence/e2e-mock-success-logcat.txt` 相同的点击序列。

---

## 8. 目录结构

```
OneTicket-Android/
├─ app/                        主应用（Java，无 Kotlin 运行依赖）
│  ├─ src/main/java/com/helmd/oneticket/
│  │  ├─ core/                 ClockSync, Planner, PreferenceClassifier, FailureAdvisor,
│  │  │                        SubmissionGuard, CredentialVault, TaskConfig/Validator, BilibiliRules,
│  │  │                        MonitorRules, BiliSignals, SelfTest, TaskControl/Repository
│  │  ├─ net/                  HttpClient, DamaiClient, BilibiliClient,
│  │  │                        MonitorPlatformsClient, CatalogService
│  │  ├─ engine/               TaskRunner, BilibiliBuyEngine, MonitorEngine
│  │  ├─ automation/           UiNode, DamaiFlowEngine（纯状态机）, AppAutomationCoordinator,
│  │  │                        DamaiAccessibilityService
│  │  ├─ service/              TicketTaskService（前台服务）, ScheduleAlarmReceiver
│  │  ├─ util/                 Notifications, AlarmScheduler
│  │  └─ MainActivity.java     四页原生界面与结果/日志绑定
│  └─ src/test/java/...        30 个 JVM 单测
├─ mockdamai/                 仅测试用的假大麦 App（applicationId cn.damai）
├─ dist/                      APK、哈希、截图、抓到的日志证据
├─ docs/                      整合分析、兼容性矩阵、evidence/
├─ scripts/                   build.ps1、test-in-ascii.ps1
├─ THIRD_PARTY_NOTICES.md
└─ README.md
```

---

## 9. 已知边界与后续改进

- 真实大麦 App 页面改版时，票档容器/按钮 ID、文字可能变化；工具会安全停手并提示“页面控件与当前配置不匹配”，不会盲点。需按新版页面调整 `DamaiFlowEngine` 的选择器并更新单测/夹具。
- 大麦 H5 下单未实现（Baxia 凭证问题，上文已说明）；H5 仅解析+监控。
- Android 13+ 若用户拒绝通知权限：任务仍在前台服务运行，但完成/余票通知不会显示；工具页会显示未开启并引导。
- 部分厂商系统（MIUI/ColorOS/OriginOS 等）会额外杀后台；建议在工具页允许“忽略电池优化”，并在系统设置中允许自启动/后台运行。Android 15 的 `dataSync` 前台服务存在 6 小时系统上限。
- 未做多任务并行（坚持单任务 + 单订单提交，优先避免重复下单/风控）；愿票监控一次只跑一个目标。
- 未做支付页检测后的自动跳转（完成/提交后提供官方订单页按钮；不会自动付款）。
- `mockdamai` 测试夹具使用 `cn.damai` 包名，仅限模拟器/测试设备，不要安装到真实手机或发布到应用商店。
- 许可：移植/改写了 AGPL-3.0 项目 `damaihelper`、MIT 项目 `tickets`、无显式许可证项目 `ticket-purchase` 的设计与规则；本工程按 AGPL-3.0 兼容方式提供（根目录 [LICENSE](LICENSE)），分发前请阅读 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 并自行评估 AGPL/MIT 及源项目许可义务。
