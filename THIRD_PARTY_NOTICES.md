# Third-Party Notices

OneTicket is a new Android implementation that ports/adapts algorithms, protocol rules and design ideas from three existing projects in the parent workspace. It does not bundle their Python, Rust, Vue or Node source trees, but several rules and constants are deliberately derived from them. Review the notices below before redistributing.

## 1. damaihelper

- Upstream path in workspace: `../damaihelper-main/damaihelper-main/`
- License: **GNU Affero General Public License v3.0** (see its `LICENSE`).
- Derived portions:
  - Preference nearest-neighbour classifier corpus, unigram/bigram vectorisation, score/margin thresholds from `site/strategy.mjs` → `app/src/main/java/com/helmd/oneticket/core/PreferenceClassifier.java`.
  - Price ranking rules (saver / close / middle, budget, purchase limit, explicit order) from `site/strategy.mjs` and `config/strategy` semantics → `core/Planner.java`.
  - Safety-handoff approach (stop before final order submission, never bypass verification) and scheduling/dry-run concepts from `scripts/live_ticket.py`, `scripts/task_runner.py`.
- Because AGPL-3.0 is a strong copyleft license, this project includes the AGPL-3.0 text as `LICENSE` and should be treated as AGPL-3.0-compatible when distributed. If you publish a modified APK to users, AGPL §6 requires offering the corresponding source to those users; host the source or provide a written offer as required by that license. This notice is not legal advice.

## 2. tickets

- Upstream path in workspace: `../tickets-master/tickets-master/`
- License: **MIT License**, Copyright (c) 2023 shiyutim (see its `LICENSE`).
- Derived portions:
  - Damai H5 request signing parameter layout and md5 formula; read endpoints for project/tickets/buyers; monitoring payloads from `src-tauri/src/dm.rs`.
  - Bilibili project/screens/buyers/addresses/prepare/createV2 flow, error-code handling, `createdOrder` validation and `SubmissionGuard` semantics from `src-tauri/src/bilibili.rs`, `bilibili_guard.rs`, `services/credentials.js`.
  - Clock calibration formula, endpoint URLs, 3-sample/min-RTT approach from `src-tauri/src/clock.rs`.
  - Stock-availability state rules for Bilibili/Damai from `monitor.rs` and Maoyan/Fenwandao/Piaoxingqiu from `ticket_platforms.rs`.
  - HTTP no-redirect policy and credential/header placement from `http.rs`.
- Our Java implementations add Android-specific changes (Keystore vault, monotonic clock anchor, fsync file guard, fixed UA, Android ctoken signals, clearer classification). MIT requires retaining copyright and permission notice in copies/substantial portions; this notice and the upstream MIT copyright constitute that attribution. If you redistribute, include the upstream MIT license text as well.

## 3. ticket-purchase-master

- Upstream path in workspace: `../ticket-purchase-master/ticket-purchase-master/`
- License: no explicit LICENSE file was found in the copy; README states the project is for learning/research and not for commercial use.
- Derived portions:
  - Knowledge of Damai Android package/activity, resource IDs, price-index workaround for empty ticket text, viewer/submit workflow from `damai_appium/damai_app.py` and `damai_app_v2.py`.
  - The automation logic was rewritten from scratch as an Android `AccessibilityService` + pure Java state machine; no Python Appium code is bundled.
- Because there is no explicit permissive license, do not copy source code from that project into a commercial distribution without permission from its author. The IDs and observable UI text are interface facts, but the project's licensing should be reviewed by you before public/commercial distribution.

## 4. Platform names and endpoints

Damai/大麦, Bilibili/哔哩哔哩会员购, 猫眼, 纷玩岛, 票星球 and their names, endpoints, page IDs, product data and trademarks belong to their respective owners. OneTicket is an independent utility and is not affiliated with, endorsed by, or sponsored by any ticketing platform.

Endpoints and page structures can change without notice. Use this project only with your own accounts and in compliance with applicable platform terms and local law.
