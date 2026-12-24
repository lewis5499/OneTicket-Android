package com.helmd.oneticket;

import static org.junit.Assert.*;

import com.helmd.oneticket.automation.DamaiFlowEngine;
import com.helmd.oneticket.automation.DamaiFlowEngine.Decision;
import com.helmd.oneticket.automation.DamaiFlowEngine.DecisionType;
import com.helmd.oneticket.automation.UiNode;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class DamaiFlowEngineTest {
    private static UiNode n(String id, String text, String cls, boolean clickable, int l, int t, int r, int b) {
        UiNode x = new UiNode();
        x.resourceId = id == null ? "" : "cn.damai:id/" + id;
        x.text = text == null ? "" : text;
        x.className = cls == null ? "" : cls;
        x.clickable = clickable;
        x.enabled = true;
        x.left = l; x.top = t; x.right = r; x.bottom = b;
        return x;
    }

    private static DamaiFlowEngine.Config cfg(int count, boolean autoSubmit, int priceIdx) {
        DamaiFlowEngine.Config c = new DamaiFlowEngine.Config();
        c.count = count; c.autoSubmit = autoSubmit; c.priceIndex = priceIdx; c.autoPick = false;
        c.viewers.add("张三");
        if (count >= 2) c.viewers.add("李四");
        return c;
    }

    private static List<UiNode> detail(String text) {
        List<UiNode> a = new ArrayList<>();
        a.add(n("trade_project_detail_purchase_status_bar_container_fl", text, "android.widget.FrameLayout", true, 40, 2100, 1040, 2260));
        a.add(n("tv_left_main_text", text, "android.widget.TextView", false, 340, 2140, 740, 2220));
        return a;
    }

    private static List<UiNode> sku(boolean selected, String count, boolean confirmEnabled) {
        List<UiNode> a = new ArrayList<>();
        a.add(n("project_detail_perform_price_flowlayout", "", "android.widget.LinearLayout", false, 30, 900, 1050, 1100));
        for (int i = 0; i < 2; i++) {
            UiNode p = n("price_" + i, "", "android.widget.FrameLayout", true, 50 + i * 480, 930, 500 + i * 480, 1070);
            p.ancestors = "|cn.damai:id/project_detail_perform_price_flowlayout|";
            p.selected = selected && i == 1;
            a.add(p);
        }
        UiNode num = n("layout_num", "", "android.widget.LinearLayout", false, 760, 1100, 1040, 1190);
        a.add(num);
        UiNode cnt = n("tv_num", count, "android.widget.TextView", false, 860, 1120, 920, 1180);
        cnt.ancestors = "|cn.damai:id/layout_num|";
        a.add(cnt);
        UiNode plus = n("img_jia", "", "android.widget.ImageView", true, 950, 1120, 1020, 1180);
        plus.ancestors = "|cn.damai:id/layout_num|";
        a.add(plus);
        UiNode ok = n("btn_buy_view", "确定", "android.widget.Button", confirmEnabled, 40, 2120, 1040, 2250);
        ok.enabled = confirmEnabled;
        a.add(ok);
        return a;
    }

    @Test public void clicksEntryThenPriceThenWaitsForStaleQuantityUpdate() {
        DamaiFlowEngine e = new DamaiFlowEngine(cfg(2, false, 1), 0);
        Decision d0 = e.evaluate(detail("立即购买"), 1000);
        e.onTapResult(true);
        assertEquals(DecisionType.CLICK, d0.type);

        Decision d1 = e.evaluate(sku(false, "1", true), 1500);
        e.onTapResult(true);
        assertEquals(DecisionType.CLICK, d1.type);
        assertTrue(d1.message.contains("序号 1"));

        Decision d2 = e.evaluate(sku(true, "1", true), 1800);
        e.onTapResult(true);
        assertEquals(DecisionType.CLICK, d2.type);
        assertTrue(d2.message.contains("1 → 2"));

        // The page still shows the old count 80 ms after the tap: engine must wait, not tap the plus twice.
        Decision stale = e.evaluate(sku(true, "1", true), 1880);
        assertEquals(DecisionType.WAIT, stale.type);

        Decision d3 = e.evaluate(sku(true, "2", true), 2200);
        assertEquals(DecisionType.CLICK, d3.type);
        assertTrue(d3.message.contains("票档与 2 张已确认"));
    }

    @Test public void buyersSelectedInOrderAndAutoSubmitIsOffByDefaultInTestConfig() {
        DamaiFlowEngine e = new DamaiFlowEngine(cfg(2, false, 1), 0);
        e.evaluate(detail("立即购买"), 1000);
        e.onTapResult(true);
        e.evaluate(sku(true, "2", true), 1500);
        e.onTapResult(true);
        List<UiNode> buyer = new ArrayList<>();
        buyer.add(n("recycler_main", "", "androidx.recyclerview.widget.RecyclerView", false, 20, 400, 1060, 1800));
        UiNode a = n("tv_a", "张三", "android.widget.TextView", false, 100, 500, 500, 560); buyer.add(a);
        UiNode b = n("tv_b", "李四", "android.widget.TextView", false, 100, 650, 500, 710); buyer.add(b);
        UiNode submit = n("btn_sub", "提交订单", "android.widget.Button", true, 40, 2120, 1040, 2250); buyer.add(submit);

        Decision c1 = e.evaluate(buyer, 2000);
        assertEquals(DecisionType.CLICK, c1.type);
        assertSame(a, c1.node);
        e.onTapResult(c1.sequence, true);
        a.selected = true;
        Decision c2 = e.evaluate(buyer, 2300);
        assertEquals(DecisionType.CLICK, c2.type);
        assertSame(b, c2.node);
        e.onTapResult(c2.sequence, true);
        b.selected = true;
        Decision stop = e.evaluate(buyer, 2600);
        assertEquals(DecisionType.ACTION_REQUIRED, stop.type);
        assertTrue(stop.ready);
        // Terminal decision is sticky: a late duplicate UI snapshot cannot trigger a submit.
        assertEquals(DecisionType.ACTION_REQUIRED, e.evaluate(buyer, 5000).type);
    }

    @Test public void autoSubmitTrueClicksSubmitExactlyOnce() {
        DamaiFlowEngine e = new DamaiFlowEngine(DamaiSafetyReviewTest.cfg(true, "张三"), 0);
        List<UiNode> buyer = DamaiSafetyReviewTest.order("张三");
        Decision submit = e.evaluate(buyer, 2300);
        assertEquals(DamaiFlowEngine.Step.SUBMIT, submit.step);
        e.onTapResult(submit.sequence, true);
        assertEquals(DecisionType.WAIT, e.evaluate(buyer, 2450).type);
        List<UiNode> payment = new ArrayList<>();
        payment.add(n("pay", "收银台", "android.widget.TextView", false, 40, 20, 1040, 250));
        assertEquals(DecisionType.SUCCEEDED, e.evaluate(payment, 3000).type);
        assertEquals(DecisionType.SUCCEEDED, e.evaluate(buyer, 9000).type);
    }

    @Test public void rejectedSubmissionNeverRetriesOrReportsSuccess() {
        DamaiFlowEngine e = new DamaiFlowEngine(DamaiSafetyReviewTest.cfg(true, "张三"), 0);
        List<UiNode> page = DamaiSafetyReviewTest.order("张三");
        Decision first = e.evaluate(page, 1400);
        assertEquals(DamaiFlowEngine.Step.SUBMIT, first.step);
        e.onTapResult(first.sequence, false);
        assertEquals(DecisionType.ACTION_REQUIRED, e.evaluate(page, 1600).type);
        e.onTapResult(first.sequence, true);
        assertEquals(DecisionType.ACTION_REQUIRED, e.evaluate(page, 5000).type);
    }

    @Test public void verificationAndPresaleAndOutOfRangeStopSafely() {
        DamaiFlowEngine risk = new DamaiFlowEngine(cfg(1, true, 0), 0);
        List<UiNode> nodes = detail("立即购买");
        nodes.add(n("msg", "请完成安全验证", "android.widget.TextView", false, 10, 10, 100, 100));
        Decision d = risk.evaluate(nodes, 100);
        assertEquals(DecisionType.ACTION_REQUIRED, d.type);

        DamaiFlowEngine presale = new DamaiFlowEngine(cfg(1, true, 0), 0);
        assertEquals(DecisionType.ACTION_REQUIRED, presale.evaluate(detail("预约抢票"), 100).type);

        DamaiFlowEngine range = new DamaiFlowEngine(cfg(1, true, 9), 0);
        range.evaluate(detail("立即购买"), 100);
        range.onTapResult(true);
        Decision out = range.evaluate(sku(false, "1", true), 200);
        assertEquals(DecisionType.ACTION_REQUIRED, out.type);
        assertTrue(out.message.contains("超出"));
    }

    @Test public void selectedPriceIsRecognizedWithoutClickingAgain() {
        DamaiFlowEngine e = new DamaiFlowEngine(cfg(1, true, 1), 0);
        e.evaluate(detail("立即购买"), 100);
        e.onTapResult(true);
        Decision d = e.evaluate(sku(true, "1", true), 200);
        // Already selected price + count already 1 -> goes directly to the confirm button.
        assertEquals(DecisionType.CLICK, d.type);
        assertTrue(d.message.contains("票档与 1 张已确认"));
    }

    @Test public void viewerRowWithMaskedIdentityIsMatchedUniquely() {
        DamaiFlowEngine e = new DamaiFlowEngine(cfg(2, false, 1), 0);
        e.evaluate(detail("立即购买"), 100);
        e.onTapResult(true);
        e.evaluate(sku(true, "2", true), 200);
        e.onTapResult(true);
        List<UiNode> buyer = new ArrayList<>();
        buyer.add(n("recycler_main", "", "androidx.recyclerview.widget.RecyclerView", false, 20, 400, 1060, 1800));
        buyer.add(n("tv_row", "张三  ·  身份证 3301********0001", "android.widget.TextView", true, 100, 500, 1000, 580));
        buyer.add(n("tv_row", "李四  ·  身份证 3301********0002", "android.widget.TextView", true, 100, 650, 1000, 730));
        buyer.add(n("btn_sub", "提交订单", "android.widget.Button", true, 40, 2120, 1040, 2250));
        Decision d = e.evaluate(buyer, 1000);
        assertEquals(DecisionType.CLICK, d.type);
        assertSame(buyer.get(1), d.node);
    }

    @Test public void labelledPriceLeavesAreUsedWhenClickableFramesAreNotExposed() {
        DamaiFlowEngine e = new DamaiFlowEngine(cfg(1, false, 1), 0);
        e.evaluate(detail("立即购买"), 100);
        e.onTapResult(true);
        List<UiNode> nodes = new ArrayList<>();
        UiNode box = n("project_detail_perform_price_flowlayout", "", "android.widget.LinearLayout", false, 30, 900, 1050, 1100);
        nodes.add(box);
        UiNode l0 = n("tv_label", "¥480", "android.widget.TextView", false, 50, 930, 500, 1070);
        l0.ancestors = "|cn.damai:id/project_detail_perform_price_flowlayout|";
        UiNode l1 = n("tv_label", "¥680", "android.widget.TextView", false, 530, 930, 1010, 1070);
        l1.ancestors = "|cn.damai:id/project_detail_perform_price_flowlayout|";
        nodes.add(l0); nodes.add(l1);
        nodes.add(n("layout_num", "", "android.widget.LinearLayout", false, 760, 1100, 1040, 1190));
        nodes.add(n("btn_buy_view", "确定", "android.widget.Button", true, 40, 2120, 1040, 2250));
        Decision d = e.evaluate(nodes, 200);
        assertEquals(DecisionType.CLICK, d.type);
        assertTrue(d.message.contains("序号 1"));
        assertEquals("cn.damai:id/tv_label", d.node.resourceId);
        assertEquals("¥680", d.node.text);
    }

    @Test public void exactEntryLabelIsPreferredOverContainerForRealDamai() {
        DamaiFlowEngine e = new DamaiFlowEngine(cfg(1, false, 0), 0);
        Decision d = e.evaluate(detail("立即购买"), 1000);
        assertEquals(DecisionType.CLICK, d.type);
        assertNotNull(d.node);
        assertEquals("立即购买", d.node.label());
        assertTrue(d.node.idEndsWith("tv_left_main_text"));
    }

    @Test public void customEntryCanBeOpenedByUserWithoutAutomaticRetry() {
        DamaiFlowEngine e = new DamaiFlowEngine(cfg(1, false, 1), 0);
        Decision entry = e.evaluate(detail("立即购买"), 100);
        e.onTapResult(entry.sequence, false);
        Decision manual = e.evaluate(detail("立即购买"), 110);
        assertEquals(DecisionType.WAIT, manual.type);
        assertTrue(manual.message.contains("本人点击"));
        List<UiNode> page = sku(true, "1", true);
        page.get(page.size()-1).text = "";
        assertEquals(DecisionType.WAIT, e.evaluate(page, 700).type);
        assertTrue(e.evaluate(page, 800).message.contains("暂勿提交"));
        assertTrue(e.evaluate(DamaiSafetyReviewTest.order("张三"), 1400).ready);
    }

    @Test public void acceptedEntryWithoutEffectDoesNotReceiveDuplicateTap() {
        DamaiFlowEngine e = new DamaiFlowEngine(cfg(1, false, 1), 0);
        Decision first = e.evaluate(detail("立即购买"), 50);
        e.onTapResult(first.sequence, true);
        assertEquals(DecisionType.WAIT, e.evaluate(detail("立即购买"), 2000).type);
        assertEquals(DecisionType.ACTION_REQUIRED, e.evaluate(detail("立即购买"), 35000).type);
    }
}
