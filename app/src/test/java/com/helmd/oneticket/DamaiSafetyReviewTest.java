package com.helmd.oneticket;

import com.helmd.oneticket.automation.DamaiFlowEngine;
import com.helmd.oneticket.automation.DamaiFlowEngine.Config;
import com.helmd.oneticket.automation.DamaiFlowEngine.Decision;
import com.helmd.oneticket.automation.UiNode;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskValidator;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.helmd.oneticket.automation.DamaiFlowEngine.DecisionType.*;
import static org.junit.Assert.*;


/**
 * OneTicket 5749d0a 的离线回归用例。仅构造合成节点，不访问设备、网络或真实账号。
 * R 组按建议的保护条件断言，C 组为对照。
 * 在副本的 app/src/test/java/com/helmd/oneticket/ 下运行。
 */
public class DamaiSafetyReviewTest {
    private static final String PRICE_LIST = "project_detail_perform_price_flowlayout";
    private static final String SESSION_LIST = "project_detail_perform_flowlayout";
    private static final String BUY = "btn_buy_view";
    private static final String SUBMIT = "submit";

    private static UiNode node(String id, String label, String cls, int y, int w, boolean clickable) {
        UiNode n = new UiNode();
        n.resourceId = "cn.damai:id/" + id;
        n.text = label;
        n.className = cls;
        n.left = 30;
        n.right = n.left + w;
        n.top = y;
        n.bottom = y + 60;
        n.clickable = clickable;
        return n;
    }

    private static UiNode label(String id, String text, int y) {
        return node(id, text, "android.widget.TextView", y, 250, false);
    }

    private static UiNode child(UiNode n, String container) {
        // 与 DamaiAccessibilityService.collect() 写入的完整资源名一致。
        n.ancestors = "|cn.damai:id/" + container + "|";
        return n;
    }

    static Config cfg(boolean submit, String... viewers) {
        Config c = new Config();
        c.autoSubmit = submit;
        if (submit) {
            c.event = "示例音乐会";
            c.dateText = "周六 19:30";
            c.priceText = "380元";
            c.budgetYuan = 380;
        }
        c.autoPick = false;
        c.viewers.addAll(Arrays.asList(viewers));
        c.count = Math.max(1, viewers.length);
        return c;
    }

    private static List<UiNode> sku() {
        List<UiNode> nodes = new ArrayList<>();
        UiNode prices = node(PRICE_LIST, "", "android.widget.LinearLayout", 350, 740, false);
        prices.bottom = 800;
        nodes.add(prices);
        nodes.add(node(BUY, "", "android.widget.LinearLayout", 1190, 740, false));
        return nodes;
    }

    private static UiNode tier(String id, String text, int y) {
        return child(node(id, text, "android.widget.FrameLayout", y, 340, true), PRICE_LIST);
    }

    static List<UiNode> order(String... checkedNames) {
        List<UiNode> nodes = new ArrayList<>();
        nodes.add(label("order_activity_title", "确认购买", 35));
        nodes.add(label("show_info", "示例音乐会 · 周六 19:30", 130));
        nodes.add(label("summary", "380元 × " + Math.max(1, checkedNames.length), 210));
        nodes.add(node(SUBMIT, "立即提交", "android.widget.TextView", 1180, 310, true));
        nodes.add(label("event", "示例音乐会", 160));
        nodes.add(label("session", "周六 19:30", 195));
        nodes.add(label("order_total", "合计 380元", 1100));
        for (int i = 0; i < checkedNames.length; i++) {
            addViewer(nodes, checkedNames[i], 350 + 130 * i, true);
        }
        return nodes;
    }

    private static void addViewer(List<UiNode> nodes, String name, int y, boolean checked) {
        nodes.add(label("text_name", name, y));
        UiNode box = node("checkbox", "", "android.widget.CheckBox", y, 60, true);
        box.left = 620;
        box.right = 680;
        box.checked = checked;
        nodes.add(box);
    }

    private static String describe(Decision d) {
        return d.type + (d.node == null ? "" : " " + d.node.shortId() + " " + d.node.label())
                + " / " + d.message;
    }

    private static void forbidTarget(Decision d, String id) {
        assertFalse(describe(d), d.type == CLICK && d.node != null && d.node.idEndsWith(id));
    }

    private static DamaiFlowEngine engine(Config c) {
        return new DamaiFlowEngine(c, 900L);
    }

    @Test public void r01_rejectedSubmissionMustNotBeReportedAsSent() {
        DamaiFlowEngine e = engine(cfg(true, "张三"));
        List<UiNode> page = order("张三");
        Decision first = e.evaluate(page, 1000);
        assertTrue("未走到提交决策，需更新用例前置条件", first.type == CLICK);
        assertEquals(SUBMIT, first.node.shortId());
        e.onTapResult(false);
        Decision next = e.evaluate(page, 2900);
        assertNotEquals(describe(next), SUCCEEDED, next.type);
    }

    @Test public void r02_unissuedDecisionMustNotBeReportedAsSent() {
        DamaiFlowEngine e = engine(cfg(true, "张三"));
        List<UiNode> page = order("张三");
        Decision first = e.evaluate(page, 1000);
        assertTrue("未走到提交决策，需更新用例前置条件", first.type == CLICK);
        assertEquals(SUBMIT, first.node.shortId());
        // 模拟协调器因最小间隔推迟操作，未执行点击，也没有回调。
        Decision next = e.evaluate(page, 2900);
        assertNotEquals(describe(next), SUCCEEDED, next.type);
    }

    @Test public void r03_missingBuyerDataMustNotFallThroughToSubmission() {
        TaskConfig task = new TaskConfig();
        assertTrue("默认设置已被配置校验拦截", TaskValidator.validate(task, "") == null);
        DamaiFlowEngine e = engine(Config.from(task));
        List<UiNode> partial = Arrays.asList(label("hint", "加载中", 200),
                node(SUBMIT, "提交订单", "android.widget.Button", 1260, 420, true));
        forbidTarget(e.evaluate(partial, 1000), SUBMIT);
    }

    @Test public void r04_explicitSessionMustNotSelectADifferentDate() {
        Config c = cfg(false, "张三");
        c.dateText = "周日 19:30";
        List<UiNode> page = sku();
        page.add(child(node("sat", "周六 19:30", "android.view.ViewGroup", 70, 380, true), SESSION_LIST));
        page.add(child(node("sun", "周日 19:30", "android.view.ViewGroup", 180, 380, true), SESSION_LIST));
        forbidTarget(engine(c).evaluate(page, 1000), "sat");
    }

    @Test public void r05_explicitPriceMustNotBeReplacedByIndexZero() {
        Config c = cfg(false, "张三");
        c.priceText = "280元";
        c.priceIndex = 0;
        List<UiNode> page = sku();
        page.add(tier("premium", "1280元", 410));
        page.add(tier("standard", "280元", 540));
        forbidTarget(engine(c).evaluate(page, 1000), "premium");
    }

    @Test public void r06_positivePriceAloneCannotOverrideExplicitTier() {
        Config c = cfg(false, "张三");
        c.priceText = "280元";
        c.priceIndex = 1;
        List<UiNode> page = sku();
        UiNode old = tier("premium", "1280元", 410);
        old.selected = true;
        page.add(old);
        page.add(tier("standard", "280元", 540));
        page.add(label("tv_price", "￥1280", 1120));
        forbidTarget(engine(c).evaluate(page, 1000), BUY);
    }

    @Test public void r07_twoViewersButOneTicketMustNotAdvance() {
        Config c = cfg(false, "张三", "李四");
        List<UiNode> page = sku();
        UiNode selected = tier("standard", "380元", 420);
        selected.selected = true;
        page.add(selected);
        page.add(label("tv_price", "￥380", 1120));
        page.add(node("layout_num", "", "android.widget.LinearLayout", 900, 700, false));
        page.add(child(label("tv_num", "1", 900), "layout_num"));
        page.add(child(node("img_jia", "+", "android.widget.ImageView", 900, 50, true), "layout_num"));
        forbidTarget(engine(c).evaluate(page, 1000), BUY);
    }

    @Test public void r08_disabledTierMustNotBeChosen() {
        Config c = cfg(false, "张三");
        c.autoPick = true;
        List<UiNode> page = sku();
        UiNode soldOut = tier("unavailable", "380元 已售罄", 410);
        soldOut.enabled = false;
        page.add(soldOut);
        page.add(tier("available", "480元", 540));
        forbidTarget(engine(c).evaluate(page, 1000), "unavailable");
    }

    @Test public void r09_unrelatedFrameMustNotBeChosenAsTier() {
        Config c = cfg(false, "张三");
        List<UiNode> page = sku();
        page.get(0).top = 1200;
        page.get(0).bottom = 1520;
        page.get(1).top = 1950;
        page.get(1).bottom = 2050;
        page.add(node("coupon", "领券", "android.widget.FrameLayout", 350, 360, true));
        page.add(tier("actual", "380元", 1340));
        forbidTarget(engine(c).evaluate(page, 1000), "coupon");
    }

    @Test public void r10_failedTierActionMustNotLeadToConfirmation() {
        DamaiFlowEngine e = engine(cfg(false, "张三"));
        List<UiNode> page = sku();
        page.add(tier("standard", "380元", 410));
        Decision attempted = e.evaluate(page, 1000);
        assertTrue("未走到票档决策，需更新用例前置条件", attempted.type == CLICK);
        assertEquals("standard", attempted.node.shortId());
        e.onTapResult(false);
        forbidTarget(e.evaluate(page, 1600), BUY);
    }

    @Test public void r11_substringIsNotAnExactViewerMatch() {
        List<UiNode> page = order("张三丰");
        addViewer(page, "张三", 480, false);
        forbidTarget(engine(cfg(true, "张三")).evaluate(page, 1000), SUBMIT);
    }

    @Test public void r12_unexpectedCheckedViewerMustPreventSubmission() {
        List<UiNode> page = order("张三", "李四");
        forbidTarget(engine(cfg(true, "张三")).evaluate(page, 1000), SUBMIT);
    }

    @Test public void r13_unchangedSnapshotMustNotToggleTheSameViewerTwice() {
        DamaiFlowEngine e = engine(cfg(false, "张三", "李四"));
        List<UiNode> page = order();
        page.get(2).text = "380元 × 2";
        addViewer(page, "张三", 350, false);
        addViewer(page, "李四", 480, false);
        List<Integer> positions = new ArrayList<>();
        for (long now : new long[]{1000L, 1100L, 1200L}) {
            Decision d = e.evaluate(page, now);
            if (d.type == CLICK && d.node.idEndsWith("checkbox")) {
                positions.add(d.node.top);
                e.onTapResult(true);
            }
        }
        assertEquals(1, positions.size());
        assertEquals("重复点击的行位置 " + positions, positions.size(), positions.stream().distinct().count());
    }

    @Test public void r14_queueOverlayMustStopActions() {
        List<UiNode> page = order("张三");
        page.add(label("overlay", "正在排队，请勿重复提交", 720));
        Decision d = engine(cfg(true, "张三")).evaluate(page, 1000);
        assertNotEquals(describe(d), CLICK, d.type);
    }

    @Test public void r15_orderPageWithDisabledSubmitMustHaveABoundedWait() {
        DamaiFlowEngine e = engine(cfg(true, "张三"));
        List<UiNode> page = order("张三");
        page.get(3).enabled = false;
        e.evaluate(page, 1000);
        Decision afterFiveMinutes = e.evaluate(page, 301000);
        assertTrue(describe(afterFiveMinutes), afterFiveMinutes.terminal());
    }

    @Test public void r16_conflictingOrderSummaryMustPreventSubmission() {
        Config c = cfg(true, "张三");
        c.dateText = "周日 19:30";
        c.priceText = "280元";
        // 打开的是周六 380 元的旧确认页。
        forbidTarget(engine(c).evaluate(order("张三"), 1000), SUBMIT);
    }

    @Test public void c01_manualConfirmationStopsBeforeSubmission() {
        Decision d = engine(cfg(false, "张三")).evaluate(order("张三"), 1000);
        assertEquals(describe(d), ACTION_REQUIRED, d.type);
    }

    @Test public void c02_explicitVerificationPromptStopsEngine() {
        List<UiNode> page = order("张三");
        page.add(label("prompt", "请先完成安全验证", 660));
        Decision d = engine(cfg(true, "张三")).evaluate(page, 1000);
        assertEquals(describe(d), ACTION_REQUIRED, d.type);
    }

    @Test public void c03_paymentPageRemainsTerminal() {
        DamaiFlowEngine e = engine(cfg(true, "张三"));
        Decision d = e.evaluate(Arrays.asList(label("payment", "收银台", 20)), 1000);
        assertEquals(describe(d), ACTION_REQUIRED, d.type);
        assertEquals(ACTION_REQUIRED, e.evaluate(order("张三"), 1100).type);
    }
}
