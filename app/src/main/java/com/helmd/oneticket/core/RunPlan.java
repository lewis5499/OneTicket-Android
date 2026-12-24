package com.helmd.oneticket.core;

import org.json.JSONObject;

import java.util.UUID;

/** Immutable inputs of a single user-initiated run. Persist only through CredentialVault. */
public final class RunPlan {
    public static final String EXTRA_ID = "plan_id";
    public static final long LEAD_MS = 40_000L;
    public final String id;
    public final long target;
    public final boolean scheduled, claimed;
    private final String config;
    private final String credential;

    private RunPlan(String id, String config, String credential, boolean scheduled, boolean claimed) {
        this.id = id;
        this.config = config;
        this.credential = credential;
        this.target = task().startAt;
        this.scheduled = scheduled;
        this.claimed = claimed;
    }

    public static RunPlan create(TaskConfig cfg, String credential, long now) {
        return new RunPlan(UUID.randomUUID().toString(), cfg.toJsonString(),
                cfg.needsCredential() ? credential : "", cfg.startAt - now > LEAD_MS + 1000, false);
    }

    public TaskConfig task() { return TaskConfig.fromJson(config); }
    public String credential() { return credential; }

    public boolean accepts(String incoming, long now) {
        return id.equals(incoming) && !claimed && (target == 0 ||
                (target - now <= LEAD_MS + 2000L && target >= now - 90_000L));
    }

    public RunPlan claim(String incoming, long now) {
        if (!accepts(incoming, now)) return null;
        return new RunPlan(id, config, credential, scheduled, true);
    }

    public TaskSnapshot waiting() {
        TaskConfig cfg = task();
        TaskSnapshot s = new TaskSnapshot();
        s.taskId = id;
        s.platform = cfg.platform;
        s.mode = cfg.mode;
        s.title = cfg.summaryTitle();
        s.status = TaskSnapshot.WAITING;
        s.message = scheduled && !claimed ? "已定时，将在开售前约 40 秒启动服务" : "正在启动任务";
        s.updatedAt = System.currentTimeMillis();
        return s;
    }

    public String encode() throws Exception {
        return new JSONObject().put("id", id).put("task", config).put("credential", credential)
                .put("scheduled", scheduled).put("claimed", claimed).toString();
    }

    public static RunPlan decode(String raw) throws Exception {
        JSONObject obj = new JSONObject(raw);
        String json = obj.getString("task");
        JSONObject settings = new JSONObject(json);
        String id = obj.getString("id");
        if (id.isEmpty() || settings.getInt("schema") != 2 || !settings.has("platform") ||
                !settings.has("mode") || !settings.has("startAt")) throw new IllegalArgumentException();
        return new RunPlan(id, json, obj.getString("credential"), obj.getBoolean("scheduled"), obj.getBoolean("claimed"));
    }
}
