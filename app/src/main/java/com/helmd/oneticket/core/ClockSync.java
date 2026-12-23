package com.helmd.oneticket.core;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Monotonic-anchored clock. offset = server time - local time.
 * Three samples from each public endpoint are taken; the lowest-RTT sample wins.
 * Calibration requests never carry account cookies.
 */
public final class ClockSync {
    public static final class Sample {
        public final long offsetMs;
        public final long rttMs;
        public final long uncertaintyMs;
        public final long sampledAt;
        public final String source;

        public Sample(long offsetMs, long rttMs, long uncertaintyMs, long sampledAt, String source) {
            this.offsetMs = offsetMs;
            this.rttMs = rttMs;
            this.uncertaintyMs = uncertaintyMs;
            this.sampledAt = sampledAt;
            this.source = source;
        }
    }

    private static volatile long offsetMs = 0;
    private static volatile Sample lastSample = null;
    private static long anchorEpoch = System.currentTimeMillis();
    private static long anchorNano = System.nanoTime();

    private ClockSync() {}

    public static long sampleOffset(long serverMs, long sentMs, long rttMs) {
        return serverMs - sentMs - rttMs / 2L;
    }

    public static long delayMs(long targetMs, long offsetMs, long localMs) {
        return Math.max(0L, targetMs - offsetMs - localMs);
    }

    /** Local wall clock protected against manual clock jumps within a process. */
    public static synchronized long localNowMs() {
        long elapsed = (System.nanoTime() - anchorNano) / 1_000_000L;
        return anchorEpoch + elapsed;
    }

    public static long nowMs() {
        return localNowMs() + offsetMs;
    }

    public static long offsetMs() {
        return offsetMs;
    }

    public static Sample lastSample() {
        return lastSample;
    }

    /** Network calibration. Safe to call from a worker thread. */
    public static synchronized Sample sync() throws TicketException {
        return syncInternal(3, false);
    }

    /**
     * Deadline-bounded calibration for the last seconds before on-sale: one sample per endpoint
     * with 1.2s connect / 1.5s read timeouts (worst case < 3s), keeping the pre-warm window intact.
     */
    public static synchronized Sample syncFast() throws TicketException {
        return syncInternal(1, true);
    }

    private static Sample syncInternal(int samplesPerEndpoint, boolean fast) throws TicketException {
        String[] urls = {
                "https://api.m.taobao.com/rest/api3.do?api=mtop.common.getTimestamp",
                "https://api.bilibili.com/x/report/click/now"
        };
        long[] scales = {1L, 1000L};
        String[] sources = {"淘宝公共时间", "Bilibili 公共时间"};
        boolean any = false;
        TicketException lastError = null;

        for (int u = 0; u < urls.length; u++) {
            Sample best = null;
            for (int i = 0; i < samplesPerEndpoint; i++) {
                long sent = System.currentTimeMillis();
                long sentNano = System.nanoTime();
                String url = urls[u] + (urls[u].contains("?") ? "&" : "?") + "_=" + sent;
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Cache-Control", "no-cache, no-store");
                try {
                    JSONObject response = fast
                            ? HttpClient.getJson(url, headers, 1200, 1500)
                            : HttpClient.getJson(url, headers);
                    long rtt = Math.max(0L, (System.nanoTime() - sentNano) / 1_000_000L);
                    long raw;
                    if (u == 0) {
                        raw = response.optJSONObject("data") == null ? 0 : response.optJSONObject("data").optLong("t", 0);
                    } else {
                        raw = response.optJSONObject("data") == null ? 0 : response.optJSONObject("data").optLong("now", 0);
                    }
                    long server = raw * scales[u];
                    long offset = sampleOffset(server, sent, rtt);
                    if (server > 1_600_000_000_000L && Math.abs(offset) <= 86_400_000L) {
                        Sample s = new Sample(offset, rtt, rtt / 2L + scales[u], nowMs(), sources[u]);
                        if (best == null || s.rttMs < best.rttMs) best = s;
                    }
                } catch (TicketException e) {
                    lastError = e;
                    if (best == null) break;
                }
            }
            if (best != null) {
                Sample b = best;
                if (b.rttMs <= 20000L) {
                    offsetMs = b.offsetMs;
                    lastSample = b;
                    anchorEpoch = System.currentTimeMillis();
                    anchorNano = System.nanoTime();
                    any = true;
                    break;
                }
            }
        }
        if (!any) {
            if (lastError != null) throw lastError;
            throw new TicketException(TicketException.Kind.TRANSIENT, "公共时间接口暂不可用，已保留原修正值");
        }
        return lastSample;
    }

    public static synchronized void setOffsetForTest(long offset) {
        anchorEpoch = System.currentTimeMillis();
        anchorNano = System.nanoTime();
        offsetMs = offset;
        lastSample = null;
    }

    /** Interruptible wait with a tight final approach for scheduled starts. Returns true if target reached. */
    public static boolean awaitTarget(long targetEpochMs, long startAtMs, long timeoutMs) throws InterruptedException {
        while (true) {
            long now = nowMs();
            long remaining = targetEpochMs - now;
            if (remaining <= 0) return true;
            if (timeoutMs > 0 && now - startAtMs > timeoutMs) return false;
            if (remaining > 200) {
                Thread.sleep(Math.min(200L, remaining - 50L));
            } else if (remaining > 20) {
                Thread.sleep(10L);
            } else if (remaining > 2) {
                Thread.sleep(1L);
            } else {
                Thread.yield();
            }
        }
    }
}
