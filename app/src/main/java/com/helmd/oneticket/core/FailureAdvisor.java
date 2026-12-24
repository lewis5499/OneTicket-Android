package com.helmd.oneticket.core;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 把任务状态和日志整理成用户能直接看懂的结果、原因和下一步。 */
public final class FailureAdvisor {
    public static final class Advice {
        public final String headline;
        public final String detail;
        public final String logSummary;
        public final int progressPercent;
        public final String progressText;
        public final int errors;
        public final int warnings;

        Advice(String headline, String detail, String logSummary, int progressPercent, String progressText, int errors, int warnings) {
            this.headline = headline;
            this.detail = detail;
            this.logSummary = logSummary;
            this.progressPercent = progressPercent;
            this.progressText = progressText;
            this.errors = errors;
            this.warnings = warnings;
        }
    }

    private static final Pattern LINE_PREFIX = Pattern.compile("^\\d{2}:\\d{2}:\\d{2}\\.\\d{3}\\s+\\[[A-Z]+\\]\\s*");

    private FailureAdvisor() {}

    private static int[] countIssues(List<String> logs, String[] lastIssueOut) {
        int errors = 0, warns = 0;
        String lastIssue = "";
        if (logs != null) {
            int from = 0;
            for (int i = logs.size() - 1; i >= 0; i--) {
                String candidate = logs.get(i);
                if (candidate != null && (candidate.contains("[SYSTEM] 任务启动") || candidate.contains("[SYSTEM] OneTicket 已启动"))) {
                    from = i;
                    break;
                }
            }
            for (int i = from; i < logs.size(); i++) {
                String line = logs.get(i);
                if (line == null) continue;
                if (line.contains("[ERROR]")) { errors++; lastIssue = strip(line); }
                else if (line.contains("[WARN]")) { warns++; lastIssue = strip(line); }
            }
        }
        lastIssueOut[0] = lastIssue;
        return new int[]{errors, warns};
    }

    public static String logSummary(List<String> logs) {
        String[] last = {""};
        int[] c = countIssues(logs, last);
        if (c[0] == 0 && c[1] == 0) return "没有异常记录。";
        String summary = "错误 " + c[0] + " 条，警告 " + c[1] + " 条";
        if (!last[0].isEmpty()) summary += "。最近：" + shorten(last[0], 64);
        return summary;
    }

    public static Advice analyze(TaskSnapshot s, List<String> logs) {
        if (s == null) s = new TaskSnapshot();
        String[] last = {""};
        int[] counts = countIssues(logs, last);
        int errors = counts[0], warns = counts[1];
        String logSummary = errors == 0 && warns == 0 ? "没有异常记录。"
                : "错误 " + errors + " 条，警告 " + warns + " 条" + (last[0].isEmpty() ? "" : "。最近：" + shorten(last[0], 64));

        String status = s.status == null ? TaskSnapshot.IDLE : s.status;
        String msg = s.message == null ? "" : s.message.trim();
        int percent = progressPercent(s);
        String progressText = progressText(s, percent);
        String headline, detail;

        if (TaskSnapshot.IDLE.equals(status)) {
            headline = "还没开始";
            detail = msg.isEmpty() ? "先在“配置”里填好信息，再点“一键开始”。" : msg;
        } else if (TaskSnapshot.WAITING.equals(status)) {
            headline = "等待开售";
            detail = msg.isEmpty() ? "任务已准备好，到开售时间会自动开始。" : msg;
        } else if (TaskSnapshot.RUNNING.equals(status)) {
            headline = msg.isEmpty() ? "正在处理" : msg;
            detail = "monitor".equals(s.mode) ? "正在查询余票，发现可购时会通知你。" : "任务正在运行。遇到验证或异常会停下来并提示。";
        } else if (Outcome.READY.equals(status)) {
            headline = "已就绪，请本人提交";
            detail = msg.isEmpty() ? "请在当前确认页核对后手动提交。" : msg;
        } else if (Outcome.SUCCEEDED.equals(status)) {
            headline = "订单已创建";
            detail = "请尽快到官方订单页完成支付。工具不会自动付款。";
        } else if (Outcome.SUBMITTED.equals(status)) {
            headline = "已点击提交，请核对订单";
            detail = "这不代表订单已经创建。请尽快到大麦订单页确认并支付，工具不会付款。";
        } else if (Outcome.FOUND.equals(status)) {
            headline = "发现余票";
            detail = "请立即打开官方页面确认并购买，余票可能很快变化。";
        } else if (TaskSnapshot.COMPLETED.equals(status)) {
            headline = "监控结束";
            detail = msg.isEmpty() ? "没有发现可购买的余票。" : msg;
        } else if (Outcome.STOPPED.equals(status)) {
            headline = "任务已停止";
            detail = "如已提交订单，请到官方订单页确认状态。";
        } else {
            String[] classified = classifyTerminal(msg);
            headline = classified[0];
            detail = classified[1];
        }
        return new Advice(headline, detail, logSummary, percent, progressText, errors, warns);
    }

    private static String[] classifyTerminal(String msg) {
        if (hasAny(msg, "订单结果未确认", "尚未确认", "待核对", "已核对", "订单提交结果")) {
            return new String[]{"订单结果还没确认",
                    "先到官方订单页核对订单和待支付状态，确认后再到“工具”里点“已核对，清除标记”。核对前不会再次提交。"};
        }
        if (hasAny(msg, "排队")) return new String[]{"正在排队", "请保留当前官方页面，等待平台结果，不要重复提交。"};
        if (hasAny(msg, "无障碍服务中断", "无障碍服务未连接"))
            return new String[]{"服务未连接", "请在系统设置里重新启用无障碍服务，确认工具页显示已连接。"};
        if (hasAny(msg, "请登录大麦")) return new String[]{"需要登录", "请在大麦 App 登录后重新打开目标演出。"};
        if (hasAny(msg, "页面未确认", "页面已变化", "按钮含义不明", "控件不支持"))
            return new String[]{"需要本人确认页面", msg};
        if (hasAny(msg, "无障碍")) {
            return new String[]{"无障碍服务未开启",
                    "到“工具”里打开无障碍设置，开启“OneTicket 大麦自动选票”，再重新开始。"};
        }
        if (hasAny(msg, "验证码", "安全验证", "人机", "风控", "访问受限", "滑块", "验证身份", "请验证")) {
            return new String[]{"需要你手动完成验证",
                    "短信验证码、人脸识别、图片拼图等需要你本人完成，处理后再重新开始。工具不会伪造身份信息，也不会自动付款。"};
        }
        if (hasAny(msg, "Cookie", "cookie", "登录", "令牌", "SESSDATA", "_m_h5_tk", "bili_jct")) {
            return new String[]{"登录状态失效或凭证不完整",
                    "重新登录官方网页，复制完整的 Cookie 或 Token 填到“配置”里。大麦网页版需要 _m_h5_tk；哔哩哔哩需要 SESSDATA 和 bili_jct，建议有 buvid3。"};
        }
        if (hasAny(msg, "需要选座", "选座")) {
            return new String[]{"这场需要选座", "请到官方页面手动选座购买。"};
        }
        if (hasAny(msg, "配送", "收货地址")) {
            return new String[]{"还没选收货地址", "在“配置”里点“更换观演人”刷新地址，然后选择收货地址。"};
        }
        if (hasAny(msg, "没有提交订单", "自动提交订单已关闭", "自动提交已关闭", "停止在提交前", "自动提交关闭")) {
            return new String[]{"已停在提交前，还没下单",
                    "请核对票档、数量和观演人后手动提交。想让工具自动提交，可以在“配置”里打开“自动提交订单”。"};
        }
        if (hasAny(msg, "限购", "观演人", "张数", "超出", "实名", "联系人", "联系电话")) {
            return new String[]{"观演人或购买数量不符合要求",
                    "请核对购买数量、限购人数和平台里已添加的观演人。哔哩哔哩购票还需要联系人姓名和手机号。"};
        }
        if (hasAny(msg, "未找到", "未识别", "页面版本", "票档序号", "页面控件", "场次/日期文字", "页面未进入", "未进入票档选择", "购买入口", "提交订单按钮")) {
            return new String[]{"页面和设置对不上",
                    "请先在大麦 App 里手动确认票档顺序，再修改“票档序号”“票档文字”或“场次文字”后重试。页面改版时请直接在官方页面操作。"};
        }
        if (hasAny(msg, "预约", "未开售", "即将开抢", "未开始", "已结束", "停售", "不可直接购买")) {
            return new String[]{"现在还不能买", "请确认官方开售时间；如果只支持预约，请到官方页面预约。"};
        }
        if (hasAny(msg, "库存不足", "不可购买", "售罄", "暂无可售", "停止销售", "不可售", "缺货")) {
            return new String[]{"这个票档现在买不到", "换一个场次或票档；如果还在等回流票，可以改用“余票监控”。"};
        }
        if (hasAny(msg, "最多尝试次数", "连续 5 次", "尝试次数上限")) {
            return new String[]{"已达到重试次数", "检查网络和账号后重新开始；如果只是等余票，建议使用“余票监控”。"};
        }
        if (hasAny(msg, "等待大麦演出详情页超时", "没等到大麦", "未检测到大麦")) {
            return new String[]{"没等到大麦页面", "请确认大麦 App 已安装并登录，停在演出详情页，屏幕保持点亮，然后重新开始。"};
        }
        if (hasAny(msg, "超时", "网络", "连接", "请求失败", "服务器返回 HTTP", "非 JSON")) {
            return new String[]{"网络异常或请求超时", "检查网络后重试。如果之前点过提交订单，请先到官方订单页确认，再清除待核对标记。"};
        }
        return new String[]{"需要你处理", msg.isEmpty() ? "请查看日志后重试。" : msg + " 请根据日志核对后重试。"};
    }

    private static int progressPercent(TaskSnapshot s) {
        String status = s.status == null ? TaskSnapshot.IDLE : s.status;
        if (TaskSnapshot.IDLE.equals(status)) return 0;
        if (TaskSnapshot.WAITING.equals(status)) return 5;
        if (!TaskSnapshot.RUNNING.equals(status)) return 100;
        String msg = s.message == null ? "" : s.message;
        int p;
        if (hasAny(msg, "校时", "准备", "配置", "已启动")) p = 12;
        else if (hasAny(msg, "复核", "核对", "准备订单", "开始执行", "开始抢票")) p = 25;
        else if (hasAny(msg, "详情页", "窗口", "购买入口")) p = 32;
        else if (hasAny(msg, "票档", "票档选择")) p = 46;
        else if (hasAny(msg, "张数", "加号", "数量")) p = 56;
        else if (hasAny(msg, "确认", "观演人", "观演")) p = 68;
        else if (hasAny(msg, "提交订单", "提交前", "等待下一次尝试", "库存不足")) p = 78;
        else if (hasAny(msg, "订单", "支付")) p = 92;
        else if (hasAny(msg, "查询", "监控", "余票")) p = 35;
        else p = 18;
        if (s.maxAttempts > 0 && s.attempt > 0) {
            int attemptP = 25 + (int) (60.0 * Math.min(s.attempt, s.maxAttempts) / s.maxAttempts);
            if (!hasAny(msg, "观演", "提交", "订单", "支付", "确认票档")) p = Math.max(p, Math.min(85, attemptP));
        }
        return Math.max(8, Math.min(95, p));
    }

    private static String progressText(TaskSnapshot s, int percent) {
        String status = s.status == null ? TaskSnapshot.IDLE : s.status;
        if (TaskSnapshot.IDLE.equals(status)) return "尚未开始";
        String suffix;
        if (TaskSnapshot.WAITING.equals(status)) suffix = "等待开售";
        else if (TaskSnapshot.RUNNING.equals(status)) {
            if (s.maxAttempts > 0) suffix = "第 " + Math.max(1, s.attempt) + " 次，共 " + s.maxAttempts + " 次";
            else if (s.attempt > 0 && "damai_app".equals(s.platform)) suffix = "已派发 " + s.attempt + " 次操作";
            else if (s.attempt > 0) suffix = "已查询 " + s.attempt + " 次";
            else suffix = "进行中";
        } else if (Outcome.SUCCEEDED.equals(status)) suffix = "订单已创建，请尽快支付";
        else if (Outcome.READY.equals(status)) suffix = "等待本人确认";
        else if (Outcome.SUBMITTED.equals(status)) suffix = "已提交，请核对订单";
        else if (Outcome.FOUND.equals(status)) suffix = "发现余票，请尽快购买";
        else if (TaskSnapshot.COMPLETED.equals(status)) suffix = "监控结束";
        else if (Outcome.STOPPED.equals(status)) suffix = "已停止";
        else if (Outcome.FAILED.equals(status)) suffix = "任务失败";
        else suffix = "需要你处理";
        return String.format(Locale.US, "进度 %d%% · %s", percent, suffix);
    }

    private static boolean hasAny(String text, String... needles) {
        if (text == null) return false;
        for (String n : needles) if (text.contains(n)) return true;
        return false;
    }

    private static String strip(String line) {
        return LINE_PREFIX.matcher(line).replaceFirst("").trim();
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
