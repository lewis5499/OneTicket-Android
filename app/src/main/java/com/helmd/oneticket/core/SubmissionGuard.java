package com.helmd.oneticket.core;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Crash-safe single-flight order guard. Before an order-creating POST the marker is fsynced;
 * an ambiguous response keeps the marker and blocks the next submission until the user has
 * checked the official order page and explicitly acknowledged it.
 */
public final class SubmissionGuard {
    private final File dir;
    private static final Object lock = new Object();

    public SubmissionGuard(File dir) {
        this.dir = dir;
        if (!dir.exists()) dir.mkdirs();
    }

    public static final class Pending {
        public final String platform;
        public final String id;
        public final long createdAt;

        Pending(String platform, String id, long createdAt) {
            this.platform = platform;
            this.id = id;
            this.createdAt = createdAt;
        }
    }

    private File fileFor(String platform) {
        File canonical = new File(dir, platform + ".json");
        File legacy = new File(new File(dir, platform), platform + ".json");
        return !canonical.exists() && legacy.exists() ? legacy : canonical;
    }

    public Pending pending(String platform) {
        synchronized (lock) {
            File f = fileFor(platform);
            if (!f.exists()) return null;
            try {
                String raw = readAll(f);
                JSONObject o = new JSONObject(raw);
                String id = o.optString("id", "");
                if (id.isEmpty()) return new Pending(platform, "legacy-marker", f.lastModified());
                return new Pending(platform, id, o.optLong("createdAt", f.lastModified()));
            } catch (Exception e) {
                return new Pending(platform, "unreadable-marker", f.lastModified());
            }
        }
    }

    public String reserve(String platform) throws TicketException {
        synchronized (lock) {
            Pending existing = pending(platform);
            if (existing != null) {
                throw new TicketException(TicketException.Kind.TERMINAL,
                        "上次订单提交结果尚未确认，请先到官方订单页核对并清除待核对标记");
            }
            String id = UUID.randomUUID().toString();
            try {
                JSONObject o = new JSONObject();
                o.put("id", id);
                o.put("platform", platform);
                o.put("createdAt", System.currentTimeMillis());
                writeAtomic(fileFor(platform), o.toString());
            } catch (Exception e) {
                throw new TicketException(TicketException.Kind.TERMINAL, "无法保存提交状态，任务已停止");
            }
            return id;
        }
    }

    /** Clears only when the id matches the current marker. */
    public boolean confirm(String platform, String id) {
        synchronized (lock) {
            Pending p = pending(platform);
            if (p == null) return false;
            if (id == null || !id.equals(p.id)) return false;
            File f = fileFor(platform);
            try {
                // Truncate + fsync before deleting, so an interrupted clear never looks like an in-flight POST.
                try (FileOutputStream out = new FileOutputStream(f, false)) {
                    out.getFD().sync();
                }
                return f.delete() || !f.exists();
            } catch (Exception e) {
                return false;
            }
        }
    }

    public boolean acknowledge(String platform, String expectedId) {
        Pending p = pending(platform);
        if (p == null) return false;
        if (expectedId == null || !expectedId.equals(p.id)) return false;
        return confirm(platform, expectedId);
    }

    private static void writeAtomic(File target, String content) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(tmp, false)) {
            out.write(data);
            out.flush();
            out.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            // Windows can fail rename-over-existing; Android/Linux does not. Keep old marker intact.
            tmp.delete();
            throw new java.io.IOException("atomic rename failed");
        }
    }

    private static String readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
