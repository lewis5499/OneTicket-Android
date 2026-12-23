package com.helmd.oneticket;

import static org.junit.Assert.*;

import com.helmd.oneticket.core.FailureAdvisor;
import com.helmd.oneticket.core.Outcome;
import com.helmd.oneticket.core.TaskSnapshot;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class FailureAdvisorTest {
    private static TaskSnapshot snap(String status, String message) {
        TaskSnapshot s = new TaskSnapshot();
        s.status = status; s.message = message; s.maxAttempts = 60;
        return s;
    }

    @Test public void networkFailureGetsPlainReasonAndNextStep() {
        FailureAdvisor.Advice a = FailureAdvisor.analyze(snap(TaskSnapshot.FAILED, "网络请求失败，请检查网络连接"), null);
        assertEquals(100, a.progressPercent);
        assertTrue(a.headline.contains("网络"));
        assertTrue(a.detail.contains("检查网络"));
        assertTrue(a.progressText.contains("100%"));
    }

    @Test public void ambiguousOrderStopsAndExplainsGuard() {
        FailureAdvisor.Advice a = FailureAdvisor.analyze(snap(Outcome.ACTION_REQUIRED, "订单结果未确认，请先在会员购官方订单页核对，再手动确认已核对"), null);
        assertTrue(a.headline.contains("还没确认"));
        assertTrue(a.detail.contains("官方订单页"));
        assertTrue(a.detail.contains("清除标记"));
    }

    @Test public void verificationIsNeverMisreportedAsNetwork() {
        FailureAdvisor.Advice a = FailureAdvisor.analyze(snap(Outcome.ACTION_REQUIRED, "检测到登录/验证码/安全验证提示，请人工处理后再重新开始任务"), null);
        assertTrue(a.headline.contains("验证"));
        assertTrue(a.detail.contains("需要你本人完成"));
        assertTrue(a.detail.contains("不会伪造身份信息"));
    }

    @Test public void preSubmitStopExplainsManualNextStep() {
        FailureAdvisor.Advice a = FailureAdvisor.analyze(snap(Outcome.ACTION_REQUIRED, "已选好票档与 2 位观演人，已停止在提交前。请核对后手动点击提交订单"), null);
        assertTrue(a.headline.contains("提交前"));
        assertTrue(a.detail.contains("手动提交"));
    }

    @Test public void successTellsUserToPay() {
        FailureAdvisor.Advice a = FailureAdvisor.analyze(snap(Outcome.SUCCEEDED, "订单已创建，请前往会员购完成支付"), null);
        assertTrue(a.headline.contains("订单已创建"));
        assertTrue(a.detail.contains("支付"));
        assertTrue(a.detail.contains("不会自动付款"));
    }

    @Test public void appSubmitIsNotOverstatedAsConfirmedOrder() {
        FailureAdvisor.Advice a = FailureAdvisor.analyze(snap(Outcome.SUBMITTED, "已发起一次提交订单点击（仅一次）"), null);
        assertTrue(a.headline.contains("请核对订单"));
        assertTrue(a.detail.contains("不代表订单已经创建"));
        assertTrue(a.progressText.contains("请核对"));
    }

    @Test public void runningProgressIsDerivedFromCurrentStep() {
        TaskSnapshot s = snap(Outcome.RUNNING, "已选择第 2 个票档（序号 1）");
        FailureAdvisor.Advice a = FailureAdvisor.analyze(s, null);
        assertTrue(a.progressPercent >= 40 && a.progressPercent < 100);
        assertTrue(a.progressText.contains("进度"));
        assertTrue(a.headline.contains("票档"));
    }

    @Test public void logAnalysisCountsErrorsAndWarningsWithoutTimestampNoise() {
        List<String> logs = Arrays.asList(
                "02:30:19.123 [SYSTEM] OneTicket 已启动",
                "02:30:20.000 [WARN] 校时失败，沿用旧修正值",
                "02:30:21.500 [ERROR] 加载活动失败：HTTP 403",
                "02:30:22.000 [INFO] 等待重试");
        String summary = FailureAdvisor.logSummary(logs);
        assertTrue(summary, summary.contains("错误 1 条"));
        assertTrue(summary, summary.contains("警告 1 条"));
        assertTrue(summary, summary.contains("HTTP 403"));
        assertFalse(summary, summary.contains("[ERROR]"));
    }
}
