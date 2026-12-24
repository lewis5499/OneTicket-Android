package com.helmd.oneticket.core;

import com.helmd.oneticket.automation.DamaiFlowEngine;
import com.helmd.oneticket.automation.UiNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** On-device deterministic self-test. No network, account or Android framework dependency. */
public final class SelfTest {
    private SelfTest() {}

    private static int passed, failed;
    private static final StringBuilder report = new StringBuilder();

    public static synchronized String run() {
        passed = 0;
        failed = 0;
        report.setLength(0);
        try { testClock(); } catch (Throwable t) { fail("时钟计算", t); }
        try { testPreference(); } catch (Throwable t) { fail("偏好识别", t); }
        try { testPlanner(); } catch (Throwable t) { fail("票档排序", t); }
        try { testDetailNormal(); } catch (Throwable t) { fail("详情页→票档页", t); }
        try { testDetailPresale(); } catch (Throwable t) { fail("预约状态拦截", t); }
        try { testSkuFlow(); } catch (Throwable t) { fail("票档/张数/确认流程", t); }
        try { testPriceIndexGuard(); } catch (Throwable t) { fail("票档序号越界保护", t); }
        try { testBuyerStopBeforeSubmit(); } catch (Throwable t) { fail("提交前人工确认", t); }
        try { testBuyerAutoSubmitOnce(); } catch (Throwable t) { fail("自动提交只点一次", t); }
        try { testRiskHandoff(); } catch (Throwable t) { fail("验证码人工接管", t); }
        try { testValidator(); } catch (Throwable t) { fail("配置校验", t); }
        report.insert(0, "本地自检：" + passed + " 项通过" + (failed == 0 ? "" : "，" + failed + " 项失败") + "\n");
        return report.toString();
    }

    private static void check(String name, boolean condition, String detail) {
        if (condition) { passed++; report.append("  ✓ ").append(name).append('\n'); }
        else { failed++; report.append("  ✗ ").append(name).append(" — ").append(detail).append('\n'); }
    }

    private static void fail(String name, Throwable t) {
        failed++;
        report.append("  ✗ ").append(name).append(" — ").append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append('\n');
    }

    private static void testClock() {
        check("校时计算正确", ClockSync.sampleOffset(10200, 10000, 100) == 150, "校时结果应为 150");
        check("定时计算正确", ClockSync.delayMs(11000, 150, 10000) == 850, "等待时间应为 850");
    }

    private static void testPreference() {
        PreferenceClassifier.Result saver = PreferenceClassifier.classify("越便宜越好");
        check("能识别“越便宜越好”", saver != null && "saver".equals(saver.mode), "得到 " + (saver == null ? "null" : saver.mode));
        PreferenceClassifier.Result close = PreferenceClassifier.classify("想离舞台近一点");
        check("能识别“想离舞台近一点”", close != null && "close".equals(close.mode), "得到 " + (close == null ? "null" : close.mode));
        check("说得含糊时不会乱判断", PreferenceClassifier.classify("都可以") == null, "应返回空");
    }

    private static void testPlanner() {
        List<Integer> saver = Planner.rank(Arrays.asList(380, 680, 880), 2, 1500, "saver", new ArrayList<>(), 2);
        check("预算 1500 元、2 张时，880 元的票会被排除", saver.equals(Arrays.asList(380, 680)), "得到 " + saver);
        List<Integer> close = Planner.rank(Arrays.asList(380, 680, 880), 2, 1500, "close", new ArrayList<>(), 2);
        check("价格从高到低排序正确", close.equals(Arrays.asList(680, 380)), "得到 " + close);
        List<Integer> explicit = Planner.rankWithOrder(Arrays.asList(380, 680, 880, 480), Arrays.asList(680, 480), 1, 0, "saver", 20);
        check("按填写的票档顺序优先", explicit.equals(Arrays.asList(680, 480, 380, 880)), "得到 " + explicit);
        boolean limited = false;
        try { Planner.rank(Arrays.asList(100, 200), 3, 0, "saver", null, 2); } catch (IllegalArgumentException e) { limited = true; }
        check("限购数量校验正确", limited, "应提示超出限购");
    }

    private static UiNode node(String id, String text, String cls, boolean clickable, boolean selected, int l, int t, int r, int b) {
        UiNode n = new UiNode();
        n.resourceId = id == null ? "" : "cn.damai:id/" + id;
        n.text = text == null ? "" : text;
        n.className = cls == null ? "" : cls;
        n.clickable = clickable;
        n.selected = selected;
        n.enabled = true;
        n.left = l; n.top = t; n.right = r; n.bottom = b;
        return n;
    }

    private static List<UiNode> detailNodes(String status) {
        List<UiNode> nodes = new ArrayList<>();
        UiNode entry = node("trade_project_detail_purchase_status_bar_container_fl", status, "android.widget.FrameLayout", true, false, 40, 2100, 1040, 2260);
        nodes.add(entry);
        nodes.add(node("tv_left_main_text", status, "android.widget.TextView", false, false, 340, 2140, 740, 2220));
        return nodes;
    }

    private static List<UiNode> skuNodes(boolean priceSelected, String currentCount, boolean confirmEnabled) {
        List<UiNode> nodes = new ArrayList<>();
        nodes.add(node("project_detail_perform_price_flowlayout", "", "android.widget.LinearLayout", false, false, 30, 900, 1050, 1100));
        for (int i = 0; i < 2; i++) {
            UiNode c = node("price_option_" + i, "", "android.widget.FrameLayout", true, priceSelected && i == 1, 50 + i * 480, 930, 500 + i * 480, 1070);
            c.ancestors = "|cn.damai:id/project_detail_perform_price_flowlayout|";
            nodes.add(c);
        }
        UiNode num = node("layout_num", "", "android.widget.LinearLayout", false, false, 760, 1100, 1040, 1190);
        nodes.add(num);
        UiNode minus = node("img_jian", "", "android.widget.ImageView", true, false, 770, 1120, 830, 1180);
        minus.ancestors = "|cn.damai:id/layout_num|";
        nodes.add(minus);
        UiNode count = node("tv_num", currentCount, "android.widget.TextView", false, false, 860, 1120, 920, 1180);
        count.ancestors = "|cn.damai:id/layout_num|";
        nodes.add(count);
        UiNode plus = node("img_jia", "", "android.widget.ImageView", true, false, 950, 1120, 1020, 1180);
        plus.ancestors = "|cn.damai:id/layout_num|";
        nodes.add(plus);
        UiNode confirm = node("btn_buy_view", "确定", "android.widget.Button", confirmEnabled, false, 40, 2120, 1040, 2250);
        confirm.enabled = confirmEnabled;
        nodes.add(confirm);
        return nodes;
    }

    private static DamaiFlowEngine.Config appConfig(int count, boolean autoSubmit, int priceIndex) {
        DamaiFlowEngine.Config cfg = new DamaiFlowEngine.Config();
        cfg.count = count;
        cfg.autoSubmit = autoSubmit;
        cfg.priceIndex = priceIndex;
        cfg.autoPick = false;
        cfg.viewers.add("张三");
        cfg.viewers.add("李四");
        if (count == 1) cfg.viewers.remove("李四");
        return cfg;
    }

    private static void testDetailNormal() {
        DamaiFlowEngine engine = new DamaiFlowEngine(appConfig(2, false, 1), 0);
        DamaiFlowEngine.Decision d = engine.evaluate(detailNodes("立即购买"), 1000);
        check("详情页能识别“立即购买”并点击", d.type == DamaiFlowEngine.DecisionType.CLICK && d.message.contains("购买入口"), "得到 " + d.type + " / " + d.message);
    }

    private static void testDetailPresale() {
        DamaiFlowEngine engine = new DamaiFlowEngine(appConfig(1, false, 0), 0);
        DamaiFlowEngine.Decision d = engine.evaluate(detailNodes("预约抢票"), 1000);
        check("遇到“预约抢票”会停下，不会乱点", d.type == DamaiFlowEngine.DecisionType.ACTION_REQUIRED, "得到 " + d.type + " / " + d.message);
    }

    private static void testSkuFlow() {
        DamaiFlowEngine engine = new DamaiFlowEngine(appConfig(2, false, 1), 0);
        engine.evaluate(detailNodes("立即购买"), 1000);
        engine.onTapResult(true);
        DamaiFlowEngine.Decision d1 = engine.evaluate(skuNodes(false, "1", true), 1500);
        engine.onTapResult(true);
        check("能按序号选择第二个票档", d1.type == DamaiFlowEngine.DecisionType.CLICK && d1.message.contains("序号 1"), "得到 " + d1.type + " / " + d1.message);
        DamaiFlowEngine.Decision d2 = engine.evaluate(skuNodes(true, "1", true), 1800);
        engine.onTapResult(true);
        check("能读出当前张数并点加号", d2.type == DamaiFlowEngine.DecisionType.CLICK && d2.message.contains("1 → 2"), "得到 " + d2.type + " / " + d2.message);
        DamaiFlowEngine.Decision d3 = engine.evaluate(skuNodes(true, "2", true), 2200);
        check("张数达到后点确认，不会直接提交订单", d3.type == DamaiFlowEngine.DecisionType.CLICK && d3.message.contains("票档与 2 张已确认"), "得到 " + d3.type + " / " + d3.message);
    }

    private static void testPriceIndexGuard() {
        DamaiFlowEngine engine = new DamaiFlowEngine(appConfig(1, false, 5), 0);
        engine.evaluate(detailNodes("立即购买"), 1000);
        engine.onTapResult(true);
        DamaiFlowEngine.Decision d = engine.evaluate(skuNodes(false, "1", true), 1500);
        check("票档序号超出范围时会停下", d.type == DamaiFlowEngine.DecisionType.ACTION_REQUIRED && d.message.contains("超出"), "得到 " + d.type + " / " + d.message);
    }

    private static List<UiNode> buyerNodes(boolean zhSelected, boolean liSelected, boolean enabled) {
        List<UiNode> nodes = new ArrayList<>();
        nodes.add(node("recycler_main", "", "androidx.recyclerview.widget.RecyclerView", false, false, 20, 400, 1060, 1800));
        UiNode a = node("tv_viewer", "张三", "android.widget.TextView", false, zhSelected, 120, 500, 600, 580);
        nodes.add(a);
        UiNode b = node("tv_viewer", "李四", "android.widget.TextView", false, liSelected, 120, 650, 600, 730);
        nodes.add(b);
        UiNode submit = node("btn_submit", "提交订单", "android.widget.Button", enabled, false, 40, 2120, 1040, 2250);
        submit.enabled = enabled;
        nodes.add(submit);
        return nodes;
    }

    private static void testBuyerStopBeforeSubmit() {
        DamaiFlowEngine engine = new DamaiFlowEngine(appConfig(2, false, 1), 0);
        engine.evaluate(detailNodes("立即购买"), 1000);
        engine.onTapResult(true);
        engine.evaluate(skuNodes(true, "2", true), 1600);
        engine.onTapResult(true);
        DamaiFlowEngine.Decision click1 = engine.evaluate(buyerNodes(false, false, true), 2400);
        engine.onTapResult(true);
        DamaiFlowEngine.Decision click2 = engine.evaluate(buyerNodes(true, false, true), 2700);
        engine.onTapResult(true);
        check("能依次选择两位观演人", click1.type == DamaiFlowEngine.DecisionType.CLICK && click2.type == DamaiFlowEngine.DecisionType.CLICK, "得到 " + click1.type + " / " + click2.type);
        DamaiFlowEngine.Decision stop = engine.evaluate(buyerNodes(true, true, true), 3100);
        check("关闭自动提交时，会在提交前停下", stop.type == DamaiFlowEngine.DecisionType.ACTION_REQUIRED && stop.ready, "得到 " + stop.type + " / " + stop.message);
    }

    private static void testBuyerAutoSubmitOnce() {
        DamaiFlowEngine.Config config = appConfig(1, true, 0);
        config.event = "示例";
        config.dateText = "周六";
        config.priceText = "380元";
        config.budgetYuan = 380;
        List<UiNode> order = new ArrayList<>();
        String[] fields = {"order_activity_title","event","session","summary","order_total","text_name","checkbox","submit"};
        String[] values = {"确认购买","示例","周六","380元 × 1","合计 380元","张三","","立即提交"};
        for (int i = 0; i < fields.length; i++) {
            int y = (i == 6 ? 5 : i)*100;
            order.add(node(fields[i], values[i], "android.widget.TextView", i >= 6, i == 6, 20,y,500,y+60));
        }
        DamaiFlowEngine engine = new DamaiFlowEngine(config, 0);
        DamaiFlowEngine.Decision submit = engine.evaluate(order, 100);
        engine.onTapResult(submit.sequence, true);
        DamaiFlowEngine.Decision wait = engine.evaluate(order, 200);
        order.clear();
        order.add(node("pay", "收银台","android.widget.TextView",false,false,10,10,200,100));
        DamaiFlowEngine.Decision done = engine.evaluate(order, 500);
        check("开启自动提交时，只点击一次并等待新页面确认", submit.step == DamaiFlowEngine.Step.SUBMIT
                        && wait.type == DamaiFlowEngine.DecisionType.WAIT && done.type == DamaiFlowEngine.DecisionType.SUCCEEDED,
                "得到 " + submit.type + " / " + done.type);
    }

    private static void testRiskHandoff() {
        DamaiFlowEngine engine = new DamaiFlowEngine(appConfig(1, false, 0), 0);
        List<UiNode> nodes = detailNodes("立即购买");
        nodes.add(node("dialog_text", "请完成安全验证", "android.widget.TextView", false, false, 100, 800, 980, 900));
        DamaiFlowEngine.Decision d = engine.evaluate(nodes, 1000);
        check("遇到安全验证时会停下", d.type == DamaiFlowEngine.DecisionType.ACTION_REQUIRED && d.message.contains("本人"), "得到 " + d.type + " / " + d.message);
    }

    private static void testValidator() {
        TaskConfig c = new TaskConfig();
        c.platform = "bilibili";
        c.mode = "purchase";
        c.projectId = "123";
        c.screenId = "456";
        c.skuId = "789";
        c.priceCents = 68000;
        c.count = 1;
        c.buyers = "[]";
        String err = TaskValidator.validate(c, "SESSDATA=x; bili_jct=y");
        check("哔哩哔哩购票缺少观演人时会提示", err != null && err.contains("观演人"), "得到 " + err);
        c.platform = "damai_app";
        c.mode = "purchase";
        c.appViewers = "张三,李四";
        c.count = 1;
        err = TaskValidator.validate(c, "");
        check("大麦 App 的观演人数必须和购买张数一致", err != null && err.contains("一致"), "得到 " + err);
    }
}
