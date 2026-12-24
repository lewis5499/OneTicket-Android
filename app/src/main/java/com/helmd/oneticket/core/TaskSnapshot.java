package com.helmd.oneticket.core;

public final class TaskSnapshot {
    public static final String IDLE = "IDLE";
    public static final String WAITING = "WAITING";
    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String FOUND = "FOUND";
    public static final String COMPLETED = "COMPLETED";
    public static final String ACTION_REQUIRED = "ACTION_REQUIRED";
    public static final String FAILED = "FAILED";
    public static final String STOPPED = "STOPPED";

    public String taskId = "";
    public String platform = "";
    public String mode = "";
    public String title = "还没开始";
    public String status = IDLE;
    public String message = "先在“配置”里填好信息，再点“一键开始”。";
    public int attempt = 0;
    public int maxAttempts = 0;
    public String orderUrl = "";
    public long updatedAt = 0;

    public TaskSnapshot copy() {
        TaskSnapshot s = new TaskSnapshot();
        s.taskId = taskId;
        s.platform = platform;
        s.mode = mode;
        s.title = title;
        s.status = status;
        s.message = message;
        s.attempt = attempt;
        s.maxAttempts = maxAttempts;
        s.orderUrl = orderUrl;
        s.updatedAt = updatedAt;
        return s;
    }

    public boolean active() {
        return RUNNING.equals(status) || WAITING.equals(status);
    }

    public String statusLabel() {
        switch (status == null ? "" : status) {
            case IDLE: return "还没开始";
            case WAITING: return "等待开售";
            case RUNNING: return "monitor".equals(mode) ? "正在监控" : "正在抢票";
            case SUCCEEDED: return "订单已创建";
            case SUBMITTED: return "已提交，请核对";
            case FOUND: return "发现余票";
            case COMPLETED: return "监控结束";
            case Outcome.READY: return "已就绪，请本人提交";
            case ACTION_REQUIRED: return "需要你处理";
            case FAILED: return "任务失败";
            case STOPPED: return "已停止";
            default: return status;
        }
    }
}
