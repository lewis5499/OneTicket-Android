package com.helmd.oneticket.automation;

import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskValidator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure, deterministic Damai App purchase state machine. It replaces the blind, fixed-delay
 * coordinate clicking of ticket-purchase-master with verified page detection and explicit
 * human hand-off at every risky or ambiguous boundary.
 *
 * Safety contract:
 *  - never clicks payment / login / verification / registration controls;
 *  - never submits twice;
 *  - if autoSubmit is disabled, stops after selecting viewers, before the submit button;
 *  - if the page shape is not recognised, returns ACTION_REQUIRED instead of guessing.
 */
public final class DamaiFlowEngine {
    public enum DecisionType { CLICK, WAIT, PROGRESS, SUCCEEDED, ACTION_REQUIRED }

    public static final class Decision {
        public final DecisionType type;
        public final String message;
        public final String nodeSignature;
        public final UiNode node;

        private Decision(DecisionType type, String message, String nodeSignature, UiNode node) {
            this.type = type;
            this.message = message == null ? "" : message;
            this.nodeSignature = nodeSignature == null ? "" : nodeSignature;
            this.node = node;
        }

        public static Decision wait(String message) { return new Decision(DecisionType.WAIT, message, "", null); }
        public static Decision progress(String message) { return new Decision(DecisionType.PROGRESS, message, "", null); }
        public static Decision click(UiNode node, String message) { return new Decision(DecisionType.CLICK, message, node.signature(), node); }
        public static Decision succeeded(String message) { return new Decision(DecisionType.SUCCEEDED, message, "", null); }
        public static Decision action(String message) { return new Decision(DecisionType.ACTION_REQUIRED, message, "", null); }

        public boolean terminal() {
            return type == DecisionType.SUCCEEDED || type == DecisionType.ACTION_REQUIRED;
        }
    }

    public static final class Config {
        public int count = 1;
        public boolean autoSubmit = false;
        public int priceIndex = 0;
        public String priceText = "";
        public String dateText = "";
        public boolean autoPick = true;
        public final List<String> viewers = new ArrayList<>();

        public static Config from(TaskConfig task) {
            Config c = new Config();
            c.count = Math.max(1, task.count);
            c.autoSubmit = task.autoSubmit;
            c.priceIndex = task.appPriceIndex;
            c.priceText = task.appPriceText == null ? "" : task.appPriceText.trim();
            c.dateText = task.appDateText == null ? "" : task.appDateText.trim();
            c.autoPick = task.appAutoPick;
            c.viewers.addAll(TaskValidator.appViewers(task.appViewers));
            return c;
        }
    }

    private static final Set<String> ENTRY_LABELS = new HashSet<>(Arrays.asList(
            "立即购买", "立即预订", "立即抢购", "立即购票", "选择票档", "选座购买", "购买"));
    private static final Set<String> BLOCKED_DETAIL_WORDS = new HashSet<>(Arrays.asList(
            "预约", "缺货", "登记", "开抢提醒", "即将开抢", "已结束", "售罄", "暂不可售", "停售", "已下架", "已取消"));
    private static final Set<String> CONFIRM_LABELS = new HashSet<>(Arrays.asList(
            "确定", "确定购买", "确认选择", "选好了", "下一步", "确认"));
    private static final Set<String> SUBMIT_LABELS = new HashSet<>(Arrays.asList(
            "提交订单", "立即提交", "确认提交"));
    private static final List<String> RISK_WORDS = Arrays.asList(
            "验证码", "安全验证", "滑块", "人机验证", "身份验证", "请登录", "登录后购买", "账号登录", "验证身份", "短信验证", "异常检测");
    private static final List<String> PAYMENT_WORDS = Arrays.asList(
            "收银台", "确认支付", "立即支付", "支付订单", "订单提交成功", "提交成功", "去支付");
    private static final String ID_ENTRY = "trade_project_detail_purchase_status_bar_container_fl";
    private static final String ID_PRICE_CONTAINER = "project_detail_perform_price_flowlayout";
    private static final String ID_PERFORM_CONTAINER = "project_detail_perform_flowlayout";
    private static final String ID_COUNTER = "layout_num";
    private static final String ID_PLUS = "img_jia";
    private static final String ID_CONFIRM = "btn_buy_view";
    private static final String ID_CONFIRM_OLD = "btn_buy";
    private static final String ID_BUYER_LIST = "recycler_main";

    private final Config cfg;
    private final long startedAt;

    private Decision terminal;
    private boolean submitClickIssued;
    private boolean priceChosen;
    private long priceChosenAt;
    private boolean confirmClicked;
    private long confirmClickedAt;
    private int entryAttempts;
    private boolean entryClicked;
    private long entryClickedAt;
    private long firstNoTargetAt;
    private long lastNoTargetLogAt;
    private long firstDetailAt;
    private long firstSkuAt;
    private long buyerFirstSeenAt;
    private int qtyClicks;
    private boolean qtyDone;
    private long lastPlusClickAt = Long.MIN_VALUE / 2;
    private final Set<String> clickedViewers = new HashSet<>();
    private String completedSummary = "";

    private String lastTapKey = "";
    private long lastTapAt = Long.MIN_VALUE / 2;
    private boolean realSessionTapped = false;
    private long realSessionTapAt = 0;
    private boolean realTierTapped = false;
    private long realTierTapAt = 0;
    private long realConfirmTapAt = 0;
    private long realOrderFirstSeenAt = 0;
    private long realSubmitClickAt = 0;

    public DamaiFlowEngine(Config cfg, long startedAtMs) {
        this.cfg = cfg;
        this.startedAt = startedAtMs;
    }

    public boolean isTerminal() { return terminal != null; }

    public Decision evaluate(List<UiNode> rawNodes, long now) {
        if (terminal != null) return terminal;
        if (realSubmitClickAt > 0) {
            if (now - realSubmitClickAt < 1800L) return Decision.wait("已点击提交，正在确认页面结果");
            if (hasVerificationWebView(rawNodes == null ? new ArrayList<>() : rawNodes)) {
                return finish(Decision.action("提交后平台要求安全验证，订单结果未确认；请完成验证后到大麦订单页核对"));
            }
            return finish(Decision.succeeded("已发起一次提交订单点击（仅一次）。请立即在大麦官方订单页核对订单状态并完成支付（工具不会自动付款）"));
        }
        if (submitClickIssued) {
            return finish(Decision.succeeded("已发起一次提交订单点击（仅一次）。请立即在大麦官方订单页核对订单状态并完成支付（工具不会自动付款）"));
        }
        List<UiNode> nodes = rawNodes == null ? new ArrayList<>() : rawNodes;
        if (nodes.isEmpty()) {
            return noTarget(now, "未检测到大麦 App 窗口，请打开大麦并进入目标演出详情页");
        }

        if (hasAnyText(nodes, PAYMENT_WORDS)) {
            return finish(Decision.action("页面已到官方订单/支付阶段，请人工核对并完成支付（工具不会自动付款）"));
        }
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            String label = n.label();
            for (String word : RISK_WORDS) {
                if (label.contains(word)) {
                    return finish(Decision.action("检测到登录/验证码/安全验证提示，请人工处理后再重新开始任务"));
                }
            }
        }

        if (isRealOrderPage(nodes)) {
            resetNoTarget();
            return handleRealOrder(nodes, now);
        }
        boolean buyer = isBuyerPage(nodes);
        boolean sku = !buyer && isSkuPage(nodes);
        boolean detail = !buyer && !sku && isDetailPage(nodes);
        if (buyer) {
            resetNoTarget();
            return handleBuyer(nodes, now);
        }
        if (sku) {
            resetNoTarget();
            return handleSku(nodes, now);
        }
        if (detail) {
            resetNoTarget();
            return handleDetail(nodes, now);
        }
        return noTarget(now, "当前页面不是大麦演出详情/票档页，请打开目标演出详情页");
    }

    private void resetNoTarget() {
        firstNoTargetAt = 0;
        lastNoTargetLogAt = 0;
    }

    private Decision noTarget(long now, String message) {
        if (firstNoTargetAt == 0) firstNoTargetAt = now;
        if (now - firstNoTargetAt > 180_000L) {
            return finish(Decision.action("等待大麦演出详情页超时（180 秒）。请打开目标演出详情页后重新开始任务"));
        }
        if (lastNoTargetLogAt == 0 || now - lastNoTargetLogAt >= 3000L) {
            lastNoTargetLogAt = now;
            return Decision.wait(message);
        }
        return Decision.wait(null);
    }

    private Decision finish(Decision d) {
        terminal = d;
        return d;
    }

    private boolean canTap(String key, long now, long cooldownMs) {
        if (key.equals(lastTapKey) && now - lastTapAt < cooldownMs) return false;
        lastTapKey = key;
        lastTapAt = now;
        return true;
    }

    // ------------------------------------------------------------------ page detection

    private boolean hasAnyText(List<UiNode> nodes, List<String> words) {
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            String label = n.label();
            if (label.isEmpty()) continue;
            for (String w : words) if (label.contains(w)) return true;
        }
        return false;
    }

    private boolean isBuyerPage(List<UiNode> nodes) {
        if (findSubmitButton(nodes) != null) return true;
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            String label = n.label();
            if (label.equals("选择观演人") || label.equals("实名观演人")) return true;
            if (n.idEndsWith(ID_BUYER_LIST)) return true;
        }
        return false;
    }

    private boolean isSkuPage(List<UiNode> nodes) {
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            if (n.idEndsWith(ID_PRICE_CONTAINER) || n.idEndsWith(ID_PERFORM_CONTAINER)
                    || n.idEndsWith(ID_COUNTER) || n.idEndsWith(ID_PLUS)
                    || n.idEndsWith(ID_CONFIRM) || n.idEndsWith(ID_CONFIRM_OLD)) return true;
            if (n.label().contains("购买数量")) return true;
        }
        return false;
    }

    private boolean isRealOrderPage(List<UiNode> nodes) {
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            if (n.idEndsWith("order_activity_title") && n.label().contains("确认购买")) return true;
        }
        return false;
    }

    private boolean hasVerificationWebView(List<UiNode> nodes) {
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            if (n.idEndsWith("WVUCWebView")) return true;
            if (n.className != null && (n.className.contains("uc.webkit") || n.className.contains("UCWebView"))) return true;
        }
        return false;
    }

    private boolean isDetailPage(List<UiNode> nodes) {
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            if (n.idEndsWith(ID_ENTRY) || n.idEndsWith("tv_left_main_text")) return true;
            String label = n.label();
            if (ENTRY_LABELS.contains(label)) return true;
            for (String w : BLOCKED_DETAIL_WORDS) if (label.equals(w) || (label.contains("预约抢票") && w.equals("预约"))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ detail page

    private Decision handleDetail(List<UiNode> nodes, long now) {
        if (firstDetailAt == 0) firstDetailAt = now;
        firstSkuAt = 0;
        String status = "";
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            if (n.idEndsWith("tv_left_main_text")) {
                status = n.label();
                if (!status.isEmpty()) break;
            }
        }
        if (status.isEmpty()) {
            UiNode entry = findEntryContainer(nodes);
            if (entry != null) status = entry.label();
        }
        for (String blocked : BLOCKED_DETAIL_WORDS) {
            if (status.contains(blocked)) {
                return finish(Decision.action("当前购买入口为「" + status + "」，尚未开售/不可直接购买，请人工处理"));
            }
        }

        UiNode cta = findEntryClickable(nodes, status);
        if (cta == null) {
            if (now - firstDetailAt > 4500L) {
                return finish(Decision.action("已识别演出详情页，但未找到可用的购买按钮，请人工检查开售状态"));
            }
            return Decision.wait("正在等待购买按钮出现");
        }
        if (!cta.enabled) {
            if (now - firstDetailAt > 6000L) {
                return finish(Decision.action("购买入口暂不可用（可能未开售或库存不足），请人工核对"));
            }
            return Decision.wait("购买入口暂不可用，继续观察");
        }
        if (entryClicked) {
            long elapsed = now - entryClickedAt;
            if (elapsed < 600L) return Decision.wait(null);
            if (elapsed > 5000L) {
                return finish(Decision.action("点击购买入口后页面未进入票档选择，请人工核对（可能为预约/未开售）"));
            }
            if (entryAttempts >= 3) {
                return finish(Decision.action("多次点击购买入口仍未进入票档选择，请人工处理"));
            }
        }
        if (!canTap("entry", now, 600L)) return Decision.wait(null);
        entryClicked = true;
        entryClickedAt = now;
        entryAttempts++;
        return Decision.click(cta, "已点击购买入口，等待票档选择页");
    }

    private UiNode findEntryContainer(List<UiNode> nodes) {
        for (UiNode n : nodes) {
            if (n.visible && n.idEndsWith(ID_ENTRY) && n.enabled) return n;
        }
        return null;
    }

    private UiNode findEntryClickable(List<UiNode> nodes, String status) {
        // Real Damai exposes the CTA text as a child whose coordinate tap works even when
        // ACTION_CLICK on the outer container does nothing; prefer the exact CTA label first.
        UiNode textCta = null;
        UiNode labelCta = null;
        for (UiNode n : nodes) {
            if (!n.visible || !n.hasBounds()) continue;
            if (ENTRY_LABELS.contains(n.label())) {
                boolean textLike = n.idEndsWith("tv_left_main_text")
                        || (n.className != null && n.className.contains("TextView"));
                if (textLike) {
                    if (n.clickable) return n;
                    if (textCta == null) textCta = n;
                } else if (n.clickable && !n.idEndsWith("trade_project_detail_purchase_status_bar_container_fl")) {
                    if (labelCta == null) labelCta = n;
                }
            }
        }
        if (textCta != null) return textCta;
        if (labelCta != null) return labelCta;
        UiNode entry = findEntryContainer(nodes);
        if (entry != null && entry.clickable && !entry.label().contains("预约")) return entry;
        if (entry != null && !entry.label().contains("预约")) return entry;
        return null;
    }

    // ------------------------------------------------------------------ SKU page

    private Decision handleSku(List<UiNode> nodes, long now) {
        if (hasRealSkuControls(nodes)) return handleRealSku(nodes, now);
        if (firstSkuAt == 0) firstSkuAt = now;
        if (confirmClicked && now - confirmClickedAt > 4500L) {
            return finish(Decision.action("已点击确认票档/数量，但页面未进入观演人选择，请人工核对库存、限购与页面变化"));
        }

        UiNode priceContainer = findFirst(nodes, n -> n.visible && n.idEndsWith(ID_PRICE_CONTAINER));
        UiNode performContainer = findFirst(nodes, n -> n.visible && n.idEndsWith(ID_PERFORM_CONTAINER));

        if (priceContainer == null) {
            if (performContainer != null && !cfg.dateText.isEmpty()) {
                UiNode dateNode = null;
                for (UiNode n : nodes) {
                    if (!n.visible || !n.underId(performContainer.resourceId)) continue;
                    String label = n.label();
                    if (label.isEmpty() || label.equals(cfg.dateText)) {
                        if (label.equals(cfg.dateText)) { dateNode = n; break; }
                    }
                    if (label.contains(cfg.dateText) && label.length() <= 60) { dateNode = n; break; }
                }
                if (dateNode != null) {
                    if (!canTap("session:" + dateNode.signature(), now, 900L)) return Decision.wait(null);
                    return Decision.click(dateNode, "已选择日期/场次：" + dateNode.label());
                }
                if (now - firstSkuAt > 6000L) {
                    return finish(Decision.action("未找到配置的场次/日期文字「" + cfg.dateText + "」，请人工选择场次"));
                }
                return Decision.wait("正在等待场次/日期控件加载");
            }
            if (now - firstSkuAt > 6000L) {
                return finish(Decision.action("票档选择页结构未识别，请人工核对页面版本"));
            }
            return Decision.wait("正在等待票档列表加载");
        }

        // 1) choose price tier
        if (!priceChosen) {
            UiNode target = null;
            String label = "";
            if (!cfg.priceText.isEmpty()) {
                for (UiNode n : nodes) {
                    if (!n.visible || !n.underId(priceContainer.resourceId)) continue;
                    String l = n.label();
                    if (l.contains(cfg.priceText)) { target = n; label = l; break; }
                }
                if (target == null) {
                    return finish(Decision.action("未在当前票档列表中找到价格「" + cfg.priceText + "」，请人工选择票档"));
                }
                if (target.selected || target.checked) {
                    priceChosen = true;
                    priceChosenAt = now;
                } else {
                    if (!canTap("price:" + target.signature(), now, 350L)) return Decision.wait(null);
                    priceChosen = true;
                    priceChosenAt = now;
                    return Decision.click(target, "已点击票档：" + label);
                }
            } else {
                List<UiNode> candidates = priceCandidates(nodes, priceContainer, true);
                if (candidates.isEmpty()) candidates = priceCandidates(nodes, priceContainer, false);
                if (candidates.isEmpty()) {
                    return finish(Decision.action("未识别到票档选项，请人工核对页面版本"));
                }
                boolean anySelected = false;
                for (UiNode c : candidates) if (c.selected || c.checked) { anySelected = true; break; }
                if (anySelected) {
                    priceChosen = true;
                    priceChosenAt = now;
                } else {
                    int idx = cfg.priceIndex;
                    if (idx < 0 || idx >= candidates.size()) {
                        return finish(Decision.action("票档序号 " + idx + " 超出当前页面可点击票档数量（" + candidates.size() + " 个），请更新票档序号后重启任务"));
                    }
                    target = candidates.get(idx);
                    if (target.selected || target.checked) {
                        priceChosen = true;
                        priceChosenAt = now;
                    } else {
                        if (!canTap("price:" + target.signature(), now, 350L)) return Decision.wait(null);
                        priceChosen = true;
                        priceChosenAt = now;
                        return Decision.click(target, "已选择第 " + (idx + 1) + " 个票档（序号 " + idx + "）");
                    }
                }
            }
        }

        // 2) quantity. Verify selected count when the page exposes it; otherwise count plus clicks.
        if (!qtyDone) {
            UiNode numContainer = findFirst(nodes, n -> n.visible && n.idEndsWith(ID_COUNTER));
            UiNode plus = null;
            Integer current = null;
            if (numContainer != null) {
                for (UiNode n : nodes) {
                    if (!n.visible || !n.underId(numContainer.resourceId)) continue;
                    if (n.idEndsWith(ID_PLUS)) plus = n;
                    String l = n.label();
                    if (current == null && l.matches("\\d{1,2}")) current = Integer.parseInt(l);
                }
            }
            if (plus == null) plus = findFirst(nodes, n -> n.visible && n.idEndsWith(ID_PLUS));

            if (current != null) {
                if (current == cfg.count) {
                    qtyDone = true;
                } else if (current > cfg.count) {
                    return finish(Decision.action("当前已选 " + current + " 张，超过目标 " + cfg.count + " 张，请手动调整张数"));
                } else {
                    if (plus == null) return finish(Decision.action("未找到增加张数的加号按钮，请手动选择 " + cfg.count + " 张"));
                    if (now - lastPlusClickAt < 200L) return Decision.wait(null);
                    if (!canTap("qty:" + current, now, 200L)) return Decision.wait(null);
                    lastPlusClickAt = now;
                    return Decision.click(plus, "正在调整张数：" + current + " → " + cfg.count);
                }
            } else if (cfg.count == 1 && (numContainer == null || plus == null)) {
                qtyDone = true;
            } else if (plus != null) {
                if (numContainer == null && cfg.count > 1 && now - firstSkuAt < 500L) return Decision.wait(null);
                if (qtyClicks >= cfg.count - 1) {
                    qtyDone = true;
                } else {
                    if (now - lastPlusClickAt < 200L) return Decision.wait(null);
                    if (!canTap("qty-click:" + qtyClicks, now, 200L)) return Decision.wait(null);
                    qtyClicks++;
                    lastPlusClickAt = now;
                    return Decision.click(plus, "已点击加号 " + qtyClicks + "/" + (cfg.count - 1));
                }
            } else {
                if (now - firstSkuAt > 2500L) {
                    return finish(Decision.action("未识别到购买数量控件，请手动选择 " + cfg.count + " 张"));
                }
                return Decision.wait("正在等待数量控件加载");
            }
        }

        // 3) confirm selection ("确定购买"/btn_buy_view) — never the final "提交订单" button.
        UiNode confirm = findFirst(nodes, n -> n.visible && (n.idEndsWith(ID_CONFIRM) || n.idEndsWith(ID_CONFIRM_OLD)));
        if (confirm == null) {
            for (UiNode n : nodes) {
                if (!n.visible) continue;
                String l = n.label();
                if (CONFIRM_LABELS.contains(l) && !l.contains("提交") && !l.contains("支付") && !l.contains("预约")) {
                    confirm = n;
                    break;
                }
            }
        }
        if (confirm == null) {
            if (now - priceChosenAt > 4000L && now - firstSkuAt > 4000L) {
                return finish(Decision.action("未找到确认票档按钮，请人工核对页面"));
            }
            return Decision.wait("正在等待确认按钮");
        }
        if (!confirm.enabled) {
            if (now - priceChosenAt > 8000L) {
                return finish(Decision.action("确认按钮持续不可用（可能售罄或未满足条件），请人工处理"));
            }
            return Decision.wait("确认按钮暂不可用，继续观察");
        }
        if (confirmClicked) return Decision.wait(null); // guard: the 7s timeout above handles a stuck page
        if (!canTap("confirm", now, 500L)) return Decision.wait(null);
        confirmClicked = true;
        confirmClickedAt = now;
        return Decision.click(confirm, "票档与 " + cfg.count + " 张已确认，等待观演人选择页");
    }

    private List<UiNode> priceCandidates(List<UiNode> nodes, UiNode priceContainer, boolean frameOnly) {
        Map<String, UiNode> unique = new LinkedHashMap<>();
        for (UiNode n : nodes) {
            if (!n.visible || !n.underId(priceContainer.resourceId) || !n.hasBounds()) continue;
            if (frameOnly) {
                if (!n.clickable || n.className == null || !n.className.endsWith("FrameLayout")) continue;
            } else {
                // Fallback 1: any clickable option container; fallback 2 (below): labelled leaves.
                if (!n.clickable && !n.idEndsWith("item_text")) continue;
            }
            String key = n.left + "," + n.top + "," + n.right + "," + n.bottom;
            // A clickable FrameLayout with the same bounds as its text child must be counted once.
            if (!unique.containsKey(key)) unique.put(key, n);
        }
        if (!frameOnly && unique.isEmpty()) {
            // Some Android versions/App builds do not expose the clickable FrameLayout itself.
            // In that case the visible price labels are the tap targets (touch bubbles to the parent).
            for (UiNode n : nodes) {
                if (!n.visible || !n.underId(priceContainer.resourceId) || !n.hasBounds()) continue;
                if (n.label().isEmpty()) continue;
                String key = (n.centerX() / 12) + "," + (n.centerY() / 12);
                if (!unique.containsKey(key)) unique.put(key, n);
            }
        }
        return new ArrayList<>(unique.values());
    }

    // ------------------------------------------------------------------ buyer page

    // ------------------------------------------------------------------ real Damai 9.x checkout

    private boolean hasRealSkuControls(List<UiNode> nodes) {
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            if (n.idEndsWith("id_sku_bottom_bar_container")) return true;
            // Mock/older SKU pages put the text "确定" in btn_buy_view (a Button). Real 9.x uses an
            // unlabelled LinearLayout there, so only that shape selects the real checkout adapter.
            if (n.idEndsWith("btn_buy_view") && n.label().isEmpty()
                    && n.className != null && n.className.contains("LinearLayout")) return true;
        }
        return false;
    }

    /**
     * Real Damai 9.x NcovSkuActivity: a perform list (class="android.view.ViewGroup", clickable),
     * a ticket-tier list (clickable FrameLayouts under project_detail_perform_price_flowlayout),
     * and a self-drawn bottom confirm button (btn_buy_view, not clickable/not labelled).
     */
    private Decision handleRealSku(List<UiNode> nodes, long now) {
        if (firstSkuAt == 0) firstSkuAt = now;
        if (realConfirmTapAt > 0) {
            if (now - realConfirmTapAt < 1300L) return Decision.wait("已点击确认选票，等待进入确认购买页");
            return finish(Decision.action("点击选票确认后页面没有进入确认购买页，请手动核对"));
        }
        if (!realSessionTapped && !realTierTapped && hasSelectedRealPrice(nodes)) {
            // The user already chose a session/tier in Damai before starting; honour that selection.
            realSessionTapped = true;
            realTierTapped = true;
        }
        if (!realSessionTapped) {
            for (UiNode n : nodes) {
                if (!n.visible || !n.clickable || !n.hasBounds()) continue;
                boolean underPerform = n.underId("project_detail_perform_flowlayout");
                boolean topSessionChip = n.bottom <= 300 && n.className != null && n.className.contains("ViewGroup")
                        && (n.right - n.left) > 300;
                if (underPerform || topSessionChip) {
                    realSessionTapped = true;
                    realSessionTapAt = now;
                    return Decision.click(n, "已选择第一个可用场次");
                }
            }
            // No separate session chips on this event: go straight to tier selection.
            realSessionTapped = true;
        }
        if (realSessionTapAt > 0 && now - realSessionTapAt < 350L) return Decision.wait(null);
        if (!realTierTapped) {
            List<UiNode> tiers = new ArrayList<>();
            for (UiNode n : nodes) {
                if (!n.visible || !n.clickable || !n.hasBounds()) continue;
                boolean underPrice = n.underId("project_detail_perform_price_flowlayout");
                int w = n.right - n.left, h = n.bottom - n.top;
                boolean tierButton = n.className != null && n.className.contains("FrameLayout")
                        && n.top >= 280 && n.bottom <= 1100 && w >= 120 && w <= 700 && h >= 30 && h <= 120;
                if (underPrice || tierButton) tiers.add(n);
            }
            if (tiers.isEmpty()) {
                if (now - firstSkuAt > 6000L) {
                    return finish(Decision.action("真实选票页没有找到可点击的票档，请手动核对"));
                }
                return Decision.wait("正在等待真实票档列表加载");
            }
            tiers.sort((a, b) -> a.top != b.top ? Integer.compare(a.top, b.top) : Integer.compare(a.left, b.left));
            int wanted = cfg.autoPick ? 0 : cfg.priceIndex;
            if (wanted >= tiers.size()) {
                return finish(Decision.action("票档序号 " + wanted + " 超出真实页面可选票档数量（" + tiers.size() + " 个）"));
            }
            UiNode target = tiers.get(wanted);
            realTierTapped = true;
            realTierTapAt = now;
            return Decision.click(target, cfg.autoPick ? "自动选择当前可购的第 1 个票档"
                    : "已选择第 " + (wanted + 1) + " 个票档（序号 " + wanted + "）");
        }
        if (realTierTapAt > 0 && now - realTierTapAt < 450L) return Decision.wait(null);
        UiNode buy = null;
        for (UiNode n : nodes) {
            if (n.visible && n.idEndsWith("btn_buy_view") && n.hasBounds()) { buy = n; break; }
        }
        if (buy == null) {
            if (now - firstSkuAt > 6000L) return finish(Decision.action("真实选票页没有找到底部确认按钮，请手动核对"));
            return Decision.wait("正在等待选票确认按钮");
        }
        realConfirmTapAt = now;
        return Decision.click(buy, "已点击确认，等待进入确认购买页");
    }

    private boolean hasSelectedRealPrice(List<UiNode> nodes) {
        for (UiNode n : nodes) {
            if (!n.visible || !n.idEndsWith("tv_price")) continue;
            String digits = n.label().replaceAll("[^0-9.]", "");
            if (digits.isEmpty()) continue;
            try { if (Double.parseDouble(digits) > 0.0) return true; } catch (Exception ignored) {}
        }
        return false;
    }

    private Decision handleRealOrder(List<UiNode> nodes, long now) {
        if (realOrderFirstSeenAt == 0) realOrderFirstSeenAt = now;
        boolean allViewersSelected = true;
        StringBuilder selectedNames = new StringBuilder();
        if (cfg.viewers.isEmpty()) {
            // Auto mode: use exactly the real-name viewers already checked in Damai's order page.
            for (UiNode nameNode : nodes) {
                if (!nameNode.visible || !nameNode.hasBounds() || !nameNode.idEndsWith("text_name")) continue;
                for (UiNode n : nodes) {
                    if (!n.visible || !n.hasBounds()) continue;
                    String cid = n.shortId();
                    if (!cid.equals("checkbox") && !(n.className != null && n.className.contains("CheckBox"))) continue;
                    int cy = n.centerY();
                    if (cy < nameNode.top - 20 || cy > nameNode.bottom + 20) continue;
                    if (n.checked) {
                        if (selectedNames.length() > 0) selectedNames.append("、");
                        selectedNames.append(nameNode.label());
                    }
                    break;
                }
            }
            if (selectedNames.length() == 0) {
                if (now - realOrderFirstSeenAt > 3000L) {
                    return finish(Decision.action("确认购买页没有发现大麦已勾选的实名观演人，请先在大麦选好观演人后再试"));
                }
                return Decision.wait("正在等待大麦已选的实名观演人");
            }
        } else {
            for (String viewer : cfg.viewers) {
                UiNode nameNode = null;
                for (UiNode n : nodes) {
                    if (!n.visible || !n.hasBounds() || !n.idEndsWith("text_name")) continue;
                    if (n.label().equals(viewer) || n.label().contains(viewer)) { nameNode = n; break; }
                }
                if (nameNode == null) {
                    if (now - realOrderFirstSeenAt > 8000L) {
                        return finish(Decision.action("确认购买页没有找到预选观演人「" + viewer + "」，请核对观演人姓名后重新开始"));
                    }
                    return Decision.wait("正在等待确认购买页的观演人信息");
                }
                if (selectedNames.length() > 0) selectedNames.append("、");
                selectedNames.append(viewer);
                UiNode box = null;
                for (UiNode n : nodes) {
                    if (!n.visible || !n.hasBounds()) continue;
                    String cid = n.shortId();
                    if (!cid.equals("checkbox") && !(n.className != null && n.className.contains("CheckBox"))) continue;
                    int cy = n.centerY();
                    if (cy >= nameNode.top - 20 && cy <= nameNode.bottom + 20) { box = n; break; }
                }
                if (box != null && box.checked) continue;
                allViewersSelected = false;
                if (box == null && now - realOrderFirstSeenAt > 8000L) {
                    return finish(Decision.action("确认购买页没有找到观演人「" + viewer + "」的勾选框，请手动核对"));
                }
                if (box != null && canTap("real_viewer:" + viewer, now, 500L)) {
                    return Decision.click(box, "已勾选观演人：" + viewer);
                }
            }
            if (!allViewersSelected) return Decision.wait("正在等待勾选观演人");
        }
        UiNode submit = findSubmitButton(nodes);
        if (submit == null) {
            if (now - realOrderFirstSeenAt > 4000L) {
                return finish(Decision.action("已进入确认购买页，但没有找到“立即提交”按钮，请手动核对"));
            }
            return Decision.wait("已进入确认购买页，等待提交按钮");
        }
        if (!cfg.autoSubmit) {
            String prefix = cfg.viewers.isEmpty() ? "已保留大麦预选的观演人「" : "已勾选观演人「";
            return finish(Decision.action("已进入真实确认购买页，" + prefix + selectedNames + "」；自动提交订单已关闭，请核对后手动点击“立即提交”"));
        }
        if (!submit.enabled) return Decision.wait("确认购买页的“立即提交”暂不可用");
        if (!canTap("real_submit", now, 2000L)) return Decision.wait(null);
        submitClickIssued = true;
        realSubmitClickAt = now;
        return Decision.click(submit, "正在提交订单（仅点击一次）");
    }

    private Decision handleBuyer(List<UiNode> nodes, long now) {
        if (buyerFirstSeenAt == 0) buyerFirstSeenAt = now;

        for (String viewer : cfg.viewers) {
            if (clickedViewers.contains(viewer)) continue;
            UiNode exact = null;
            UiNode partial = null;
            int partialCount = 0;
            for (UiNode n : nodes) {
                if (!n.visible) continue;
                String label = n.label();
                if (label.equals(viewer)) { if (exact == null || n.clickable) exact = n; continue; }
                if (label.contains(viewer) && label.length() <= 80 && !mentionsOtherViewer(label, viewer)) {
                    partialCount++;
                    if (partial == null || (n.clickable && !partial.clickable)) partial = n;
                }
            }
            // Modern rows read "张三 · 身份证 3301********0001". Accept a partial match only
            // when it is unique and does not mention another configured viewer.
            UiNode target = exact != null ? exact : (partialCount == 1 ? partial : null);
            if (target == null) {
                if (now - buyerFirstSeenAt > 6000L) {
                    return finish(Decision.action("未找到观演人「" + viewer + "」，请确认大麦 App 中已添加该实名观演人，然后重新开始"));
                }
                return Decision.wait("正在等待观演人「" + viewer + "」加载");
            }
            if (target.selected || target.checked) {
                clickedViewers.add(viewer);
                continue;
            }
            if (!canTap("viewer:" + viewer, now, 80L)) return Decision.wait(null);
            clickedViewers.add(viewer);
            return Decision.click(target, "已选择观演人：" + viewer);
        }

        UiNode submit = findSubmitButton(nodes);
        if (submit == null) {
            if (now - buyerFirstSeenAt > 3500L) {
                return finish(Decision.action("已选择观演人，但未找到提交订单按钮，请人工核对订单信息后手动提交"));
            }
            return Decision.wait("已选择观演人，等待订单确认按钮");
        }
        if (!submit.enabled) {
            if (now - buyerFirstSeenAt > 8000L) {
                return finish(Decision.action("提交订单按钮持续不可用，可能未满足实名/限购条件，请人工处理"));
            }
            return Decision.wait("提交订单按钮暂不可用，继续观察");
        }
        if (!cfg.autoSubmit) {
            String summary = "已选好票档与 " + cfg.viewers.size() + " 位观演人，已停止在提交前。请核对后手动点击提交订单";
            completedSummary = summary;
            return finish(Decision.action(summary));
        }
        if (!canTap("submit", now, 2000L)) return Decision.wait(null);
        submitClickIssued = true;
        // The tap is dispatched by the coordinator for THIS decision; success is only reported
        // on the following tick, after dispatchGesture accepted the single submit tap.
        return Decision.click(submit, "正在提交订单（仅点击一次）");
    }

    /** Called by the coordinator after dispatchGesture/ACTION_CLICK reports whether the tap was accepted. */
    public void onTapResult(boolean delivered) {
        if (!delivered && submitClickIssued && terminal == null) {
            // The gesture was never queued (for example accessibility was revoked). Allow a later attempt.
            submitClickIssued = false;
            lastTapKey = "";
        }
    }

    private boolean mentionsOtherViewer(String label, String current) {
        for (String other : cfg.viewers) {
            if (!other.equals(current) && !other.isEmpty() && label.contains(other)) return true;
        }
        return false;
    }

    private UiNode findSubmitButton(List<UiNode> nodes) {
        for (UiNode n : nodes) {
            if (!n.visible) continue;
            if (SUBMIT_LABELS.contains(n.label())) return n;
        }
        return null;
    }

    private interface NodePredicate { boolean test(UiNode n); }

    private static UiNode findFirst(List<UiNode> nodes, NodePredicate p) {
        for (UiNode n : nodes) if (p.test(n)) return n;
        return null;
    }

    public String getCompletedSummary() { return completedSummary; }
}
