package com.helmd.oneticket.core;

import android.content.Context;
import android.content.SharedPreferences;

/** Draft edits and the active task have independent encrypted records. */
public final class ConfigStore {
    private static final String PREFS = "oneticket_prefs";
    private static final String KEY_CONFIG = "config";

    private ConfigStore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static final String DRAFT = "_draft_v2";
    private static final String PLAN = "_run_v2";
    private static volatile RunPlan active;

    public static TaskConfig load(Context c) {
        String draft = CredentialVault.load(c, DRAFT);
        if (!draft.isEmpty()) return TaskConfig.fromJson(draft);
        String old = prefs(c).getString(KEY_CONFIG, null);
        TaskConfig cfg = TaskConfig.fromJson(old);
        if (old != null) save(c, cfg);
        return cfg;
    }

    public static boolean save(Context c, TaskConfig cfg) {
        cfg.updatedAt = System.currentTimeMillis();
        try {
            CredentialVault.save(c, DRAFT, cfg.toJsonString());
            if (prefs(c).contains(KEY_CONFIG)) prefs(c).edit().remove(KEY_CONFIG).apply();
            return true;
        } catch (Exception e) {
            TaskRepository.INSTANCE.log("ERROR", "无法加密保存配置，请检查系统密钥和存储空间");
            return false;
        }
    }

    public static RunPlan active() { return active; }

    public static synchronized void restore(Context c) {
        if (active != null) return;
        String raw = CredentialVault.load(c, PLAN);
        if (raw.isEmpty()) return;
        try {
            RunPlan plan = RunPlan.decode(raw);
            // A process death after service start must never replay a purchase.
            if (plan.claimed || !plan.scheduled || plan.target < ClockSync.nowMs() - 90_000L)
                throw new IllegalStateException();
            active = plan;
            TaskRepository.INSTANCE.onSnapshot(plan.waiting());
        } catch (Exception interrupted) {
            CredentialVault.removeDurably(c, PLAN);
            TaskRepository.INSTANCE.resetIdle("此前任务中断或已过期。请先检查官方订单，再重新配置");
        }
    }

    public static synchronized RunPlan arm(Context c, TaskConfig cfg, String credential) throws Exception {
        if (active != null) throw new IllegalStateException("已有任务");
        RunPlan plan = RunPlan.create(cfg, credential, ClockSync.nowMs());
        CredentialVault.save(c, PLAN, plan.encode());
        active = plan;
        TaskRepository.INSTANCE.onSnapshot(plan.waiting());
        return plan;
    }

    public static synchronized RunPlan claim(Context c, String id) throws Exception {
        RunPlan plan = active == null ? null : active.claim(id, ClockSync.nowMs());
        if (plan != null) {
            CredentialVault.save(c, PLAN, plan.encode());
            active = plan;
        }
        return plan;
    }

    public static synchronized boolean clear(Context c, String id) {
        if (active == null || !active.id.equals(id)) return false;
        active = null;
        if (!CredentialVault.removeDurably(c, PLAN))
            TaskRepository.INSTANCE.log("WARN", "任务快照清除失败，请检查存储空间");
        return true;
    }

    public static long getLong(Context c, String key, long fallback) {
        return prefs(c).getLong(key, fallback);
    }

    public static void putLong(Context c, String key, long value) {
        prefs(c).edit().putLong(key, value).apply();
    }
}
