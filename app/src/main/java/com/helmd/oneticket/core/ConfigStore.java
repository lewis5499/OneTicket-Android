package com.helmd.oneticket.core;

import android.content.Context;
import android.content.SharedPreferences;

/** Non-secret task configuration store. Cookies/tokens live only in CredentialVault. */
public final class ConfigStore {
    private static final String PREFS = "oneticket_prefs";
    private static final String KEY_CONFIG = "config";

    private ConfigStore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static TaskConfig load(Context c) {
        return TaskConfig.fromJson(prefs(c).getString(KEY_CONFIG, null));
    }

    public static void save(Context c, TaskConfig cfg) {
        cfg.updatedAt = System.currentTimeMillis();
        prefs(c).edit().putString(KEY_CONFIG, cfg.toJsonString()).apply();
    }

    public static long getLong(Context c, String key, long fallback) {
        return prefs(c).getLong(key, fallback);
    }

    public static void putLong(Context c, String key, long value) {
        prefs(c).edit().putLong(key, value).apply();
    }
}
