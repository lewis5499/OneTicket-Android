package com.helmd.oneticket;

import static org.junit.Assert.*;

import com.helmd.oneticket.automation.DamaiFlowEngine;
import com.helmd.oneticket.automation.DamaiFlowEngine.Config;
import com.helmd.oneticket.automation.DamaiFlowEngine.Decision;
import com.helmd.oneticket.automation.DamaiFlowEngine.DecisionType;
import com.helmd.oneticket.automation.DamaiFlowEngine.Step;
import com.helmd.oneticket.automation.UiNode;
import com.helmd.oneticket.core.*;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class ReliabilityTest {
    private static UiNode n(String id, String text, int y) {
        UiNode n = new UiNode();
        n.resourceId = "cn.damai:id/" + id;
        n.text = text;
        n.top = y;
        n.bottom = y + 50;
        n.right = 350;
        return n;
    }

    @Test public void oldConfigRequiresFreshConsent() {
        assertFalse(TaskConfig.fromJson("{\"autoSubmit\":true}").autoSubmit);
        assertFalse(new TaskConfig().autoSubmit);
        TaskConfig c = new TaskConfig();
        c.autoSubmit = true;
        assertNotNull(TaskValidator.validate(c, ""));
        c.appEvent = "音乐会";
        c.appPriceText = "380元 | 480元";
        c.appDateText = "周六 19:30";
        c.appBudgetYuan = 500;
        c.appViewers = "甲";
        assertNull(TaskValidator.validate(TaskConfig.fromJson(c.toJsonString()), ""));
        c.appViewers = "甲,甲";
        assertNotNull(TaskValidator.validate(c, ""));
        assertFalse(c.summaryDetail().contains("甲"));
    }

    @Test public void scheduledRunCannotFollowDraftOrReplayAlarm() throws Exception {
        TaskConfig c = new TaskConfig();
        long t = 1_800_000_000_000L;
        c.startAt = t;
        c.appEvent = "演出甲";
        RunPlan p = RunPlan.create(c, "unused", t - 3600_000L);
        c.startAt += 55_000L;
        c.appEvent = "演出乙";
        RunPlan restored = RunPlan.decode(p.encode());
        assertEquals(t, restored.target);
        assertEquals("演出甲", restored.task().appEvent);
        assertEquals("", restored.credential());
        assertTrue(restored.scheduled);
        assertFalse(restored.accepts("other", t));
        assertFalse(restored.accepts(p.id, t - 60_000L));
        assertFalse(restored.accepts(p.id, t + 90_001L));
        RunPlan consumed = restored.claim(p.id, t - RunPlan.LEAD_MS);
        assertNotNull(consumed);
        assertNull(RunPlan.decode(consumed.encode()).claim(p.id, t));
        assertEquals(t, consumed.task().startAt);
    }

    @Test public void snapshotsOfMutableApiCredentialsStayIsolated() throws Exception {
        TaskConfig c = new TaskConfig();
        c.platform = "bilibili";
        RunPlan p = RunPlan.create(c, "test-credential", 1L);
        assertFalse(p.scheduled);
        assertNotNull(p.claim(p.id, 20));
        assertEquals("test-credential", RunPlan.decode(p.encode()).credential());
        assertFalse(p.task().toJsonString().contains("test-credential"));
    }

    @Test public void monotonicClockIncludesSimulatedDeepSleep() {
        AtomicLong ms = new AtomicLong(20);
        try {
            ClockSync.init(ms::get);
            long before = ClockSync.nowMs();
            ms.addAndGet(3_600_000L);
            assertEquals(3_600_000L, ClockSync.nowMs() - before);
        } finally { ClockSync.init(() -> System.nanoTime()/1_000_000L); }
    }

    @Test public void monitoringRetriesOnlyTransient() {
        for (TicketException.Kind k : TicketException.Kind.values())
            assertEquals(k == TicketException.Kind.TRANSIENT, MonitorRules.canRetry(k));
    }

    @Test public void nestedLegacyAndCanonicalGuardAreVisible() throws Exception {
        File dir = File.createTempFile("ot-guard", ".tmp");
        assertTrue(dir.delete());
        assertTrue(dir.mkdir());
        File old = new File(dir, "bilibili");
        SubmissionGuard root = new SubmissionGuard(dir);
        String marker = new SubmissionGuard(old).reserve("bilibili");
        assertEquals(marker, root.pending("bilibili").id);
        assertFalse(root.acknowledge("bilibili", "other"));
        assertTrue(root.acknowledge("bilibili", marker));
        assertTrue(old.delete());
        marker = root.reserve("damai_app");
        try {
            new SubmissionGuard(dir).reserve("damai_app");
            fail("second reservation");
        } catch (TicketException expected) { assertEquals(TicketException.Kind.TERMINAL, expected.kind); }
        assertTrue(root.acknowledge("damai_app", marker));
        assertTrue(dir.delete());
    }

    @Test public void manualReadyHasItsOwnAdvice() {
        TaskSnapshot s = new TaskSnapshot();
        s.status = Outcome.READY;
        s.message = "观演人已选择，请本人确认";
        FailureAdvisor.Advice a = FailureAdvisor.analyze(s, Collections.emptyList());
        assertTrue(a.headline.contains("本人提交"));
        assertEquals(s.message, a.detail);
        assertFalse(s.active());
    }

    @Test public void orderEvidenceMustBeCompleteAndWithinCap() {
        for (String id : new String[]{"session","event","summary","order_total","text_name","checkbox"}) {
            List<UiNode> page = DamaiSafetyReviewTest.order("张三");
            page.removeIf(v -> v.idEndsWith(id));
            Config c = DamaiSafetyReviewTest.cfg(true, "张三");
            assertNotEquals(id, Step.SUBMIT, new DamaiFlowEngine(c, 0).evaluate(page, 1).step);
        }
        Config c = DamaiSafetyReviewTest.cfg(true, "张三");
        c.budgetYuan = 379;
        assertNotEquals(Step.SUBMIT, new DamaiFlowEngine(c, 0).evaluate(DamaiSafetyReviewTest.order("张三"), 1).step);
    }

    @Test public void staleAndUnknownSubmissionOutcomesAreNeverRetried() {
        Config c = DamaiSafetyReviewTest.cfg(true, "张三");
        List<UiNode> page = DamaiSafetyReviewTest.order("张三");
        DamaiFlowEngine e = new DamaiFlowEngine(c, 0);
        Decision submit = e.evaluate(page, 1);
        assertEquals(Step.SUBMIT, submit.step);
        e.onTapResult(submit.sequence, true);
        assertEquals(DecisionType.WAIT, e.evaluate(page, 500).type);
        assertEquals(DecisionType.ACTION_REQUIRED, e.evaluate(page, 6001).type);
        assertEquals(DecisionType.ACTION_REQUIRED, e.evaluate(page, 8000).type);
    }

    @Test public void exactAmountAndUniqueDescendantSelection() {
        assertFalse(TicketTarget.matches("280元", "1280元", true));
        assertEquals(28000L, TicketTarget.cents("看台 ￥280.00"));
        assertFalse(TicketTarget.matches("280元", "280元起", true));
        assertEquals(-1L, TicketTarget.cents("￥280 / ￥680"));
        Config c = new Config();
        c.priceText = "680元|280元";
        List<UiNode> page = new ArrayList<>();
        String id = "project_detail_perform_price_flowlayout";
        page.add(n(id, "", 1));
        for (int i = 0; i < 2; i++) {
            UiNode parent = n("tier" + i, "", 100 + 100 * i);
            parent.clickable = true;
            parent.path = "0/" + i;
            parent.ancestors = "|cn.damai:id/" + id + "|";
            UiNode label = n("label", i == 0 ? "280元" : "680元", parent.top);
            label.path = parent.path + "/0";
            page.add(parent);
            page.add(label);
        }
        Decision choice = new DamaiFlowEngine(c, 0).evaluate(page, 1);
        assertEquals(Step.TIER, choice.step);
        assertSame(page.get(3), choice.node);
        page.get(3).enabled = false;
        assertSame(page.get(1), new DamaiFlowEngine(c, 0).evaluate(page, 1).node);
        page.get(1).enabled = false;
        assertNull(new DamaiFlowEngine(c, 0).evaluate(page, 1).node);
    }

    @Test public void calendarRequiresExplicitYearMonthAndUniqueAvailableDay() {
        assertFalse(TicketTarget.validDay("2027-02-29"));
        assertTrue(TicketTarget.validDay("2028-02-29"));
        Config c = new Config();
        c.day = "2028-02-29";
        List<UiNode> page = new ArrayList<>();
        page.add(n("tv_date", "2028年2月", 10));
        UiNode day = n("layout_day", "", 100);
        day.clickable = true;
        page.add(day);
        page.add(n("tv_day", "29", 100));
        assertSame(day, new DamaiFlowEngine(c, 0).evaluate(page, 1).node);
        c.day = "2028-03-29";
        assertNull(new DamaiFlowEngine(c, 0).evaluate(page, 1).node);
    }

    @Test public void staleNodeFromAnotherWindowCannotMatch() {
        UiNode a = n("submit", "立即提交", 50);
        UiNode b = n("submit", "立即提交", 50);
        assertTrue(a.sameAs(b));
        b.windowId = 2;
        assertFalse(a.sameAs(b));
        a.windowId = 2;
        a.path = "0/1";
        assertFalse(a.sameAs(b));
    }

    @Test public void selfTestPasses() {
        String report = SelfTest.run();
        assertTrue(report, report.startsWith("本地自检：21 项通过\n"));
    }

    @Test public void redactUserDataAndDoNotInjectNewLogLines() {
        String safe = TaskRepository.redact("示例 13900000000\nCookie: SESSDATA=sample");
        assertFalse(safe.contains("139"));
        assertFalse(safe.contains("sample"));
        assertFalse(safe.contains("\n"));
    }

    @Test public void paymentWordsInSameOrderWindowAreNotConfirmation() {
        Config c = DamaiSafetyReviewTest.cfg(true, "张三");
        List<UiNode> page = DamaiSafetyReviewTest.order("张三");
        DamaiFlowEngine e = new DamaiFlowEngine(c, 0);
        Decision submit = e.evaluate(page, 1);
        assertEquals(Step.SUBMIT, submit.step);
        e.onTapResult(submit.sequence, true);
        page.add(n("footer", "收银台", 10));
        assertEquals(DecisionType.WAIT, e.evaluate(page, 100).type);
        assertEquals(DecisionType.ACTION_REQUIRED, e.evaluate(page, 9000).type);
    }

    @Test public void extraCheckedBoxOrConflictingMetadataPreventsSubmit() {
        for (String id : new String[]{"event","session","order_total","quantity","other"}) {
            List<UiNode> page = DamaiSafetyReviewTest.order("张三");
            UiNode extra = n(id, "2张", 780);
            if (id.equals("other")) {
                extra.className = "android.widget.CheckBox";
                extra.checked = true;
            }
            page.add(extra);
            DamaiFlowEngine e = new DamaiFlowEngine(DamaiSafetyReviewTest.cfg(true, "张三"), 0);
            assertNotEquals(id, Step.SUBMIT, e.evaluate(page, 1).step);
        }
    }

    @Test public void manualModeDoesNotClaimReadyForWrongTier() {
        Config c = DamaiSafetyReviewTest.cfg(false, "张三");
        c.priceText = "680元";
        Decision result = new DamaiFlowEngine(c, 0).evaluate(DamaiSafetyReviewTest.order("张三"), 100);
        assertFalse(result.ready);
        assertNull(result.node);
    }

    @Test public void explicitTargetDoesNotClickDifferentShow() {
        Config c = DamaiSafetyReviewTest.cfg(false, "张三");
        c.event = "甲";
        List<UiNode> detail = new ArrayList<>();
        detail.add(n("tv_left_main_text", "立即购买", 800));
        detail.add(n("event", "乙", 10));
        DamaiFlowEngine engine = new DamaiFlowEngine(c, 0);
        assertEquals(DecisionType.WAIT, engine.evaluate(detail, 10).type);
        assertEquals(DecisionType.ACTION_REQUIRED, engine.evaluate(detail, 5000).type);
    }
}
