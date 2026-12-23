# 真机与真实大麦 App 测试记录（2026-12-23）

## 设备与软件

- 真机：BLD PDA，Android 13（API 33），arm64-v8a / armeabi-v7a，物理屏 1280×800，应用显示 800×1280（density 158）。
- ADB 首次显示 offline，`adb reconnect offline` 后授权成功；测试期间只使用该真机（序列号不在文档中记录）。
- 官方大麦 Android 9.0.41（versionCode 109004100，包名 cn.damai），由用户登录；测试前已征得用户同意，测试账号的个人信息不写入本仓库。
- OneTicket 测试包：debug 构建，安装后通过系统无障碍界面授权“OneTicket 大麦自动选票”。电池优化已允许忽略，精确闹钟允许。

## 已实测通过

1. OneTicket debug 在真机上安装、启动、四页正常显示。
2. 无障碍服务在系统“无障碍 → 已下载的应用”手动开启后成功绑定（`Bound services` 包含 OneTicket 大麦自动选票）。
3. 真机网络校时成功：Bilibili 公共时间，偏差约 -337 至 -686 ms，RTT 约 51–62 ms。
4. 大麦 App 任务启动、等待目标页面、停止均正常；真实大麦前台时日志显示“当前页面不是大麦演出详情/票档页”。当 OneTicket 位于前台时日志显示“未检测到大麦 App 窗口，请打开大麦并进入目标演出详情页”，没有崩溃。
5. 真实大麦页面打开后，工具在真实 9.0.41 上成功识别到详情页并尝试点击“立即购票/立即预订”入口。

## 本轮发现的关键问题

### 1. 自动拉起大麦会把已打开的详情页重置回首页

真实大麦的 launcher 目标是 `cn.damai/.launcher.splash.SplashMainActivity`；通过
`getLaunchIntentForPackage` 拉起时会走 splash 并回到首页，原详情页被结束。
代码已加入“最近 10 分钟内观察到 cn.damai 无障碍事件则跳过自动拉起”的保护
（`DamaiAccessibilityService.isRecentlyActive`，`TaskRunner` 与 `MainActivity` 调用），
在真机上已验证日志出现“大麦刚才已打开，为避免重置页面，这次不会自动切换；请手动切回大麦详情页，工具会自动继续”，且没有把前台切走。

### 2. 真实大麦详情页 CTA 对 AccessibilityService.dispatchGesture 无反应

通过 debug 构建的 `DEBUG_DUMP` 广播导出的真实详情页树（194 个节点）显示：

- `trade_project_detail_purchase_status_bar_container_fl`，bounds `[322,1202,791,1248]`，**clickable=false**，没有子节点文本；
- 树里根本没有“立即购票/立即预订”文本节点（按钮文字由自绘控件绘制）；
- 因此旧逻辑期望的“可点击入口容器/文字按钮”在真实版上不成立。

实测在真机上：

- `DEBUG_TAP 555,1225` 返回 `queued=true`，但详情页没有响应；
- `DEBUG_TAP 1225,725`（按 90° 旋转映射测试）也没有响应；
- 旋转后的短滑动 `DEBUG_SWIPE` 也没有响应；
- 相同的 `DEBUG_TAP 305,1215` 在 OneTicket 自己的底部导航上能成功切页，说明 dispatchGesture 本身工作，但大麦自绘入口不响应无障碍注入的手势；
- 通过 `adb shell input tap 555 1225` 的系统输入注入可以稳定打开真实 NcovSkuActivity 选票页。

结论：在这台真实 Android 13 大麦 9.0.41 上，纯 AccessibilityService 目前无法自动点开详情页购买入口；需要系统级输入注入（如已授权的 Shizuku/root/adb）或人工点一次入口，之后才能继续验证后续自动选票。

### 3. 真实大麦验证页

用户手动点入口后真实出现验证页 `cn.damai/com.alibaba.wireless.security.open.middletier.fc.ui.ContainerActivity`，界面文字为：

- “亲，请拖动下方滑块完成验证”
- “向右滑动验证”

截图见本地测试目录 `real-damai-test/realphone-slider-repro.png`（不在仓库内）。用户手动拖动后通过验证，随后进入真实 NcovSkuActivity / DmOrderActivity。清除大麦 App 数据并重新登录后再次进入入口，风险会话已信任该账号/设备，未再弹出滑块；连续 5 次进出入口也未再触发。因此自动滑动代码尚未在真实滑块上完成实测。

已实现的滑块自动拖动逻辑：

- 在 `AppAutomationCoordinator.tick` 中、调用状态机之前拦截验证页；
- 检测 `nc_1_n1z` 滑块句柄（WebView 无障碍树常见 id）和包含“向右滑动验证/按住滑块/拖动滑块”的轨道节点；
- 计算起点为句柄中心或轨道左侧 11% 处，终点为轨道右边再加少量余量；
- 通过 `DamaiAccessibilityService.swipeGesture` 发出非线性加速-减速-末端停顿的 46 段曲线，带 ±1.4px 垂直抖动，持续 890/1020/1150ms；
- 每次最多尝试 3 次，每次等待 1.75 秒观察页面；成功进入选票页则正常继续；3 次仍不通过则停手并提示“滑块自动验证没有通过，请手动拖动滑块完成验证后再继续”；
- Android 6（无 dispatchGesture）停手提示手动完成；
- 这是 Alibaba NoCaptcha 的简单同向滑动（Baxia），不是图片拼图/点选/短信验证码/人脸识别；后几类仍交还用户。

### 4. 真实大麦当前选票结构超出 v1.2 状态机

真实 9.0.41 的购票流程是：

1. `ProjectDetailActivity`：底部自绘“立即预订/立即购票”；
2. `NcovSkuActivity`：先选日期（`tv_day`、`top_tag`：预售/无票）→ 选场次（如 S1/S2）→ 选票档（如 D 188元…VIP 788元）→ 确定；
3. `DmOrderActivity`：实名观演人列表、联系方式、支付方式、底部“立即提交”。

当前 `DamaiFlowEngine` 只支持 mock 的“票价容器 `project_detail_perform_price_flowlayout` + 加号 + 确定 → 观演人 → 提交订单”结构，不能直接处理真实的日期/场次两步选择，也未覆盖真实订单页的观演人勾选控件；因此即使人工点开入口，自动全流程还需要按真实节点继续适配。本轮未修改状态机以匹配真实日历结构，以免在未验证情况下误点。

## 三个参考项目的实际做法与行业情况

- `damaihelper`：`scripts/live_ticket.py` 仅点击“立即购买/立即预订/选择票档/选座购买”，然后按日期/场次顺序选择、停在提交前；`scripts/captcha_solver.py` 的 `solve_captcha` 在缺依赖时返回 `MOCK_CAPTCHA`，`solve_slider_offset` 只是返回 `track_hint` 或 170 的占位函数，没有真实验证码求解；README 明确登录、验证、订单确认和付款由用户完成。它的优势是预演/规划、售罄后备顺序、预热门控。
- `ticket-purchase`：`damai_appium/damai_app_v2.py` 关闭 `waitForIdleTimeout`/动作确认等待，`ultra_fast_click` 使用 `mobile: clickGesture`，批量点击间隔 0.01–0.02s；`damai/concert.py` 是 Selenium 轮询与 JS 点击；没有看到自动滑块的实现，主要靠快速点击与提前打开页面。
- `tickets`：偏余票监控/订单状态/通知与账号管理（`monitoring.js` 最小 5 秒轮询、`runtime.js` 订单状态），不是验证码求解或 App 抢票器。
- 行业常见做法：在合规前提下优先使用官方 H5/小程序/API，提前建立 TLS/HTTP2 连接、校准服务器时间（NTP/HTTP RTT 补偿）、在开售前预热页面和登录态、把串行请求改成并行复核+准备（幂等、只提交一次）、用高精度计时器等待开抢时刻；对风控验证码通常保留人工接管或由平台合法 SDK/验证码服务签发令牌，不会在客户端伪造滑块偏移/签名；多账号并发、绕过验证码容易触发风控、封号和违反平台规则，不属于稳定可长期使用的方案。浏览器/App 端无论怎么优化，都无法消除服务端排队、库存原子扣减和风控延迟。

## 当前验证状态

- JVM 单测：30/30 通过（C 盘源码工作区）。
- 自动滑块代码：编译通过、已装入真机 debug；真实滑块复现失败（风险会话已信任），**尚未完成真机滑块实测**。
- 真机自动打开入口：受限于大麦自绘按钮不响应 dispatchGesture，需要额外输入注入方案或人工点击。
- 本记录只针对上述真机、账号与大麦 9.0.41；不代表其他机型/其他版本。

## 追加：ADB 输入桥（WIP）
- 已实现应用端 reverse TCP 桥（InputBridgeServer，端口 18946）和 PC 伴生脚本 scripts/adb_input_bridge.py；token 通过应用外部文件目录交换，避免 logcat 被清空后失联。
- 但真机联调发现连接在握手后很快被关闭，DEBUG_TAP 在发送时读到 bridge 未连接，未能成功把 tap 命令送到 PC；因此 ADB 输入桥尚不可用，未通过真实点击验证。
- 根因待继续排查（adb reverse 连接稳定性 / 应用端连接生命周期 / 脚本收发）。真实大麦入口仍需人工点击或修复该桥。

## 真机成功实测（2026-12-23 13:53-13:55）
- 安装并启动 Shizuku 13.6（服务版本 13.5，通过其内置 libshizuku.so 由 adb shell 启动）；OneTicket debug 已在清单声明 ShizukuProvider 和 moe.shizuku.manager.permission.API_V23，并在真机上授权 Shizuku（始终允许）。
- ShizukuBridge 使用 IShizukuService.newProcess 以 shell UID 执行 input tap/input swipe；真机 DEBUG_TAP 日志 `shizuku=true`，成功点开真实大麦详情页底部自绘“立即购票”按钮（之前无障碍手势与 adb reverse 桥均不能）。
- 已按真实 NcovSkuActivity 实测节点补全状态机：`project_detail_perform_flowlayout` 的场次项（clickable ViewGroup）、`project_detail_perform_price_flowlayout` 的票档项（clickable FrameLayout，按上/左几何排序）、`btn_buy_view`（无文字 LinearLayout）确认按钮。
- 已按真实 DmOrderActivity 实测节点补全观演人勾选：`text_name` 行与同一水平范围的 `checkbox`（CheckBox，checked 属性），逐位勾选配置的观演人；`立即提交`（TextView clickable）为提交按钮。自动提交关闭时在提交前停手并提示。
- 端到端真机结果（自动提交关闭，未下单、未付款）：从真实大麦首页→Livehouse→永彬北京站详情→立即购票→真实 NcovSku 选择场次/第1票档→确定→真实 DmOrder 确认购买页，自动勾选了观演人（截图显示橙色对勾），OneTicket 显示“已进入真实确认购买页，已勾选观演人…；自动提交订单已关闭，请核对后手动点击‘立即提交’”。日志见本地 real-damai-test/real-run3*.png/.xml。
- 自动提交开启时的真实“立即提交”点击未执行（避免产生真实待支付订单）；只在 mock 流程验证过单次提交。真实滑块仍未复测（风控会话已信任），但 Shizuku 的 input swipe 已接入滑动优先路径。
- 单测：30/30 通过；debug APK 构建成功。
