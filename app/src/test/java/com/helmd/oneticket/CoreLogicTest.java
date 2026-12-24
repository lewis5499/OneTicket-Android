package com.helmd.oneticket;

import static org.junit.Assert.*;

import com.helmd.oneticket.core.BiliSignals;
import com.helmd.oneticket.core.BilibiliRules;
import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.MonitorRules;
import com.helmd.oneticket.core.MonitorRules.StockState;
import com.helmd.oneticket.core.Planner;
import com.helmd.oneticket.core.PreferenceClassifier;
import com.helmd.oneticket.core.SelfTest;
import com.helmd.oneticket.core.SubmissionGuard;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskValidator;
import com.helmd.oneticket.core.TicketException;
import com.helmd.oneticket.net.CatalogService;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

public class CoreLogicTest {
    @Test public void clockMathCompensatesRoundTripAndDirection() {
        assertEquals(150, ClockSync.sampleOffset(10_200, 10_000, 100));
        assertEquals(850, ClockSync.delayMs(11_000, 150, 10_000));
        assertEquals(1150, ClockSync.delayMs(11_000, -150, 10_000));
        assertEquals(0, ClockSync.delayMs(9_000, 150, 10_000));
    }

    @Test public void preferenceClassifierIsConservative() {
        assertEquals("saver", PreferenceClassifier.classify("越便宜越好").mode);
        assertEquals("close", PreferenceClassifier.classify("想离舞台近一点").mode);
        assertEquals("middle", PreferenceClassifier.classify("优先看台，要性价比").mode);
        assertNull(PreferenceClassifier.classify("都可以"));
        assertNull(PreferenceClassifier.classify(""));
    }

    @Test public void plannerHonorsBudgetLimitAndExplicitOrder() {
        assertEquals(Arrays.asList(380, 680), Planner.rank(Arrays.asList(380, 680, 880, 380), 2, 1500, "saver", null, 2));
        assertEquals(Arrays.asList(680, 380), Planner.rank(Arrays.asList(380, 680, 880), 2, 1500, "close", null, 2));
        assertEquals(Arrays.asList(680, 480, 380, 880),
                Planner.rankWithOrder(Arrays.asList(380, 680, 880, 480), Arrays.asList(680, 480), 1, 0, "saver", 20));
        try {
            Planner.rank(Arrays.asList(100, 200), 3, 0, "saver", null, 2);
            fail("limit must be enforced");
        } catch (IllegalArgumentException expected) {}
        assertEquals(Arrays.asList(2, 1), Planner.parsePriority("2 1 2"));
    }

    @Test public void selfTestAllPass() {
        String result = SelfTest.run();
        assertTrue(result, result.startsWith("本地自检：") && !result.contains("失败"));
    }

    @Test public void bilibiliOrderRulesRequireUnambiguousSuccess() throws Exception {
        JSONObject success = new JSONObject("{\"errno\":0,\"success\":true,\"data\":{\"orderId\":123456}}");
        assertEquals("123456", BilibiliRules.createdOrder(success));
        assertEquals("123", BilibiliRules.createdOrder(new JSONObject("{\"errno\":0,\"code\":0,\"data\":{\"orderId\":123}}")));
        assertNull(BilibiliRules.createdOrder(new JSONObject("{\"errno\":0,\"code\":1,\"data\":{\"orderId\":123}}")));
        assertNull(BilibiliRules.createdOrder(new JSONObject("{\"errno\":0,\"data\":{\"orderId\":123},\"message\":\"defaultBBR\"}")));
        assertNull(BilibiliRules.createdOrder(new JSONObject("{\"errno\":0,\"data\":{\"orderId\":0}}")));
        assertNull(BilibiliRules.createdOrder(new JSONObject("{\"errno\":100009,\"data\":{\"orderId\":123}}")));
        assertEquals(Integer.valueOf(100009), BilibiliRules.orderCode(new JSONObject("{\"errno\":100009}")));
        assertEquals(Integer.valueOf(100048), BilibiliRules.orderCode(new JSONObject("{\"errno\":100048,\"code\":100048}")));
        assertTrue(BilibiliRules.isTerminal(100048));
        assertTrue(BilibiliRules.requiresReview(new JSONObject("{\"msg\":\"触发风控，请验证\"}")));
        assertTrue(BilibiliRules.unavailable(new JSONObject("{\"clickable\":false}")));
        assertFalse(BilibiliRules.unavailable(new JSONObject("{\"clickable\":true,\"saleFlagNumber\":4}")));
        assertTrue(BilibiliRules.unavailable(new JSONObject("{\"saleFlagNumber\":4}")));
    }

    @Test public void biliAvailabilityStrictRules() throws Exception {
        assertEquals(StockState.UNKNOWN, MonitorRules.biliState(new JSONObject("{}"), 1));
        assertEquals(StockState.UNKNOWN, MonitorRules.biliState(new JSONObject("{\"clickable\":true}"), 1));
        assertEquals(StockState.UNKNOWN, MonitorRules.biliState(new JSONObject("{\"num\":-1}"), 1));
        assertEquals(StockState.AVAILABLE, MonitorRules.biliState(new JSONObject("{\"num\":2}"), 1));
        assertEquals(StockState.AVAILABLE, MonitorRules.biliState(new JSONObject("{\"sale_flag\":{\"number\":2}}"), 1));
        assertEquals(StockState.UNAVAILABLE, MonitorRules.biliState(new JSONObject("{\"num\":0,\"saleFlagNumber\":2}"), 1));
        assertEquals(StockState.UNAVAILABLE, MonitorRules.biliState(new JSONObject("{\"num\":2,\"clickable\":false}"), 1));
        assertEquals(StockState.UNAVAILABLE, MonitorRules.biliState(new JSONObject("{\"num\":2,\"saleFlagNumber\":4}"), 1));
        assertEquals(StockState.UNAVAILABLE, MonitorRules.biliState(new JSONObject("{\"num\":2,\"sale_start\":9999999999}"), 1));

        JSONObject camel = new JSONObject("{\"screenList\":[{\"screenId\":1,\"ticketList\":[{\"skuId\":2,\"num\":\"3\"}]}]}");
        JSONObject snake = new JSONObject("{\"screen_list\":[{\"id\":1,\"ticket_list\":[{\"id\":2,\"num\":\"3\"}]}]}");
        assertEquals(StockState.AVAILABLE, MonitorRules.biliAvailability(camel, "1", "2", 1, 0));
        assertEquals(StockState.AVAILABLE, MonitorRules.biliAvailability(snake, "1", "2", 1, 0));
        assertEquals(StockState.UNKNOWN, MonitorRules.biliAvailability(camel, "1", "3", 1, 0));
        assertEquals(StockState.UNKNOWN, MonitorRules.biliAvailability(camel, "3", "2", 1, 0));
    }

    @Test public void damaiAvailabilityRequiresPositiveEvidence() throws Exception {
        JSONObject raw = new JSONObject("{\"perform\":{\"enable\":true,\"skuList\":["
                + "{\"skuId\":1,\"enable\":true,\"salableQuantity\":2},"
                + "{\"skuId\":2,\"enable\":true,\"salableQuantity\":0},"
                + "{\"skuId\":3,\"enable\":true,\"tags\":[{\"tagDesc\":\"售罄\"}]},"
                + "{\"skuId\":4,\"enable\":true}]}}");
        assertEquals(StockState.AVAILABLE, MonitorRules.damaiAvailability(raw, "1"));
        assertEquals(StockState.UNAVAILABLE, MonitorRules.damaiAvailability(raw, "2"));
        assertEquals(StockState.UNAVAILABLE, MonitorRules.damaiAvailability(raw, "3"));
        assertEquals(StockState.UNKNOWN, MonitorRules.damaiAvailability(raw, "4"));
        assertEquals(StockState.UNKNOWN, MonitorRules.damaiAvailability(raw, "999"));
    }

    @Test public void moniorOtherPlatformRulesDoNotFabricateStock() throws Exception {
        assertEquals(StockState.AVAILABLE, MonitorRules.maoyanState(new JSONObject("{\"showStatus\":2,\"remainingStock\":true}")));
        assertEquals(StockState.UNAVAILABLE, MonitorRules.maoyanState(new JSONObject("{\"showStatus\":2,\"remainingStock\":0}")));
        assertEquals(StockState.UNKNOWN, MonitorRules.maoyanState(new JSONObject("{\"showStatus\":1,\"remainingStock\":2}")));
        assertEquals(StockState.UNKNOWN, MonitorRules.maoyanState(new JSONObject("{\"showStatus\":2}")));
        assertEquals(StockState.UNAVAILABLE, MonitorRules.maoyanState(new JSONObject("{\"statusText\":\"售罄\",\"remainingStock\":4}")));

        assertEquals(StockState.UNAVAILABLE, MonitorRules.fenwandaoState(new JSONObject("{\"remainingStock\":5}"), 10L));
        assertEquals(StockState.AVAILABLE, MonitorRules.fenwandaoState(new JSONObject("{\"remainingStock\":5,\"display\":1}"), 0L));
        assertEquals(StockState.UNKNOWN, MonitorRules.fenwandaoState(new JSONObject("{\"remainingStock\":5}"), null));

        JSONObject onSale = new JSONObject("{\"sessionStatus\":\"ON_SALE\",\"sessionSaleTimeCountdown\":0}");
        JSONObject ticket = new JSONObject("{\"canBuyCount\":2,\"saleStarted\":true}");
        assertEquals(StockState.AVAILABLE, MonitorRules.pxqStatus(ticket, onSale).state);
        assertEquals(StockState.UNAVAILABLE, MonitorRules.pxqStatus(new JSONObject("{\"canBuyCount\":0}"), onSale).state);
        assertEquals(StockState.UNAVAILABLE, MonitorRules.pxqStatus(ticket, new JSONObject("{\"sessionStatus\":\"SOLD_OUT\"}")).state);
        assertEquals(StockState.UNAVAILABLE, MonitorRules.pxqStatus(new JSONObject("{\"canBuyCount\":2,\"saleStarted\":false}"), new JSONObject("{\"sessionStatus\":\"ON_SALE\"}")).state);

        JSONObject details = new JSONObject("{\"seatPlans\":[{\"seatPlanId\":\"a\",\"canBuyCount\":99,\"name\":\"x\"},{\"seatPlanId\":\"../bad\"}]}");
        JSONObject inventory = new JSONObject("{\"seatPlans\":[{\"seatPlanId\":\"a\",\"canBuyCount\":0}]}");
        JSONObject merged = MonitorRules.pxqMergeInventory(details, inventory);
        assertEquals(1, merged.getJSONArray("seatPlans").length());
        assertEquals(0, merged.getJSONArray("seatPlans").getJSONObject(0).getInt("canBuyCount"));
    }

    @Test public void validatorCatchesMissingBuyersAndAppCountMismatch() {
        TaskConfig c = new TaskConfig();
        c.platform = "bilibili"; c.mode = "purchase";
        c.projectId = "123"; c.screenId = "456"; c.skuId = "789"; c.priceCents = 68000; c.count = 1; c.buyers = "[]";
        c.contactName = "测试"; c.contactPhone = "13800000000";
        String err = TaskValidator.validate(c, "SESSDATA=x; bili_jct=y");
        assertNotNull(err);
        assertTrue(err.contains("观演人"));

        TaskConfig app = new TaskConfig();
        app.platform = "damai_app"; app.mode = "purchase"; app.appViewers = "张三,李四"; app.count = 1;
        err = TaskValidator.validate(app, "");
        assertNotNull(err);
        assertTrue(err.contains("一致"));
    }

    @Test public void configRoundTripAndDefaults() {
        TaskConfig def = new TaskConfig();
        assertEquals("damai_app", def.platform);
        assertFalse(def.autoSubmit);
        TaskConfig c = new TaskConfig();
        c.platform = "bilibili"; c.mode = "monitor"; c.projectId = "123"; c.screenId = "4"; c.skuId = "5"; c.count = 3;
        c.buyers = "[{\"id\":\"a\"}]"; c.autoSubmit = false; c.budgetYuan = 1500;
        TaskConfig back = TaskConfig.fromJson(c.toJsonString());
        assertEquals("bilibili", back.platform);
        assertEquals("monitor", back.mode);
        assertEquals("123", back.projectId);
        assertFalse(back.autoSubmit);
        assertEquals(1500, back.budgetYuan);
    }

    @Test public void submissionGuardBlocksAmbiguousResubmission() throws Exception {
        File dir = Files.createTempDirectory("oneticket-guard-test").toFile();
        try {
            SubmissionGuard guard = new SubmissionGuard(dir);
            assertNull(guard.pending("bilibili"));
            String id = guard.reserve("bilibili");
            assertNotNull(guard.pending("bilibili"));
            try { guard.reserve("bilibili"); fail("second submission must be blocked"); }
            catch (TicketException expected) { assertEquals(TicketException.Kind.TERMINAL, expected.kind); }
            assertFalse(guard.acknowledge("bilibili", "wrong-id"));
            assertTrue(guard.acknowledge("bilibili", id));
            assertNull(guard.pending("bilibili"));
            String next = guard.reserve("bilibili");
            assertTrue(guard.confirm("bilibili", next));
            assertNull(guard.pending("bilibili"));
        } finally {
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) f.delete();
            dir.delete();
        }
    }

    @Test public void projectIdParsingRejectsCredentialUrlsAndWrongHosts() {
        assertEquals("720545258599", CatalogService.parseProjectId("dm", "https://m.damai.cn/damai/detail/item.html?itemId=720545258599"));
        assertEquals("12345", CatalogService.parseProjectId("bilibili", "https://show.bilibili.com/platform/detail.html?id=12345"));
        assertEquals("9988", CatalogService.parseProjectId("maoyan", "https://show.maoyan.com/qqw/#/detail/9988"));
        assertEquals("show_ab-1", CatalogService.parseProjectId("piaoxingqiu", "https://m.piaoxingqiu.com/content/show_ab-1"));
        assertEquals("", CatalogService.parseProjectId("dm", "https://m.damai.cn.evil.test/item?itemId=1"));
        assertEquals("", CatalogService.parseProjectId("dm", "https://user:pass@m.damai.cn/item?itemId=1"));
        assertEquals("", CatalogService.parseProjectId("dm", "http://m.damai.cn/item?itemId=1"));
        assertEquals("", CatalogService.parseProjectId("dm", "0"));
    }

    @Test public void bilibiliSignalTokenHasValidBase64Format() {
        BiliSignals.init(1080, 2400, 420, 2200);
        String token = BiliSignals.ctoken(123456L);
        assertNotNull(token);
        assertEquals(44, token.length());
        assertTrue(token.endsWith("="));
        // This field contains wall-clock data. Calls in adjacent milliseconds may differ.
        assertTrue(token.matches("[A-Za-z0-9+/]{43}="));
        assertTrue(BiliSignals.ctoken(123456L).matches("[A-Za-z0-9+/]{43}="));
    }
}
