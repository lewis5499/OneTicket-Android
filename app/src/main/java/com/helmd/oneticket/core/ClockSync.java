package com.helmd.oneticket.core;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.*;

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

    public interface Ticker { long readMs(); }
    private static volatile Ticker ticker = () -> System.nanoTime() / 1_000_000L;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OneTicket-clock");
        t.setDaemon(true);
        return t;
    });
    private static final class Anchor {
        final long epoch, elapsed, offset;
        final Sample sample;
        Anchor(long offset, Sample sample) {
            this.epoch = System.currentTimeMillis();
            this.elapsed = elapsedMs();
            this.offset = offset;
            this.sample = sample;
        }
    }
    private static volatile Anchor anchor = new Anchor(0, null);

    /** Set once at application startup. Android elapsedRealtime includes device sleep. */
    public static void init(Ticker clock) {
        ticker = clock;
        anchor = new Anchor(0, null);
    }
    public static long elapsedMs() { return ticker.readMs(); }

    private ClockSync() {}

    public static long sampleOffset(long serverMs, long sentMs, long rttMs) {
        return serverMs - sentMs - rttMs / 2L;
    }

    public static long delayMs(long targetMs, long offsetMs, long localMs) {
        return Math.max(0L, targetMs - offsetMs - localMs);
    }

    /** Local wall clock protected against manual clock jumps within a process. */
    public static long localNowMs() {
        Anchor a = anchor;
        return a.epoch + (elapsedMs() - a.elapsed);
    }

    public static long nowMs() {
        Anchor a = anchor;
        return a.epoch + (elapsedMs() - a.elapsed) + a.offset;
    }

    public static long offsetMs() { return anchor.offset; }
    public static Sample lastSample() { return anchor.sample; }
    public static Sample sync() throws TicketException { return calibrate(false, 6500L); }
    public static Sample syncFast() throws TicketException { return calibrate(true, 1800L); }

    // Only the waiting caller can publish a result. A blocked DNS lookup or a late response
    // cannot move the task clock after the deadline or after cancellation.
    private static Sample calibrate(boolean fast, long timeout) throws TicketException {
        Future<Sample> request = worker.submit(() -> syncInternal(fast ? 1 : 3, fast));
        try {
            Sample s = request.get(timeout, TimeUnit.MILLISECONDS);
            if (s.uncertaintyMs > 500L)
                throw new TicketException(TicketException.Kind.TRANSIENT, "时间源精度不足，保留原修正值");
            anchor = new Anchor(s.offsetMs, s);
            return s;
        } catch (ExecutionException | TimeoutException | InterruptedException e) {
            request.cancel(true);
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new TicketException(TicketException.Kind.TRANSIENT, "校时未完成，已保留原修正值");
        }
    }

    private static Sample syncInternal(int samplesPerEndpoint, boolean fast) throws TicketException {
        String[] urls = {
                "https://api.m.taobao.com/rest/api3.do?api=mtop.common.getTimestamp",
                "https://api.bilibili.com/x/report/click/now"
        };
        long[] scales = {1L, 1000L};
        String[] sources = {"淘宝公共时间", "Bilibili 公共时间"};
        TicketException lastError = null;

        for (int u = 0; u < urls.length; u++) {
            Sample best = null;
            for (int i = 0; i < samplesPerEndpoint; i++) {
                if (Thread.currentThread().isInterrupted()) throw new TicketException(TicketException.Kind.TRANSIENT, "校时已取消");
                long sent = System.currentTimeMillis();
                long sentElapsed = elapsedMs();
                String url = urls[u] + (urls[u].contains("?") ? "&" : "?") + "_=" + sent;
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Cache-Control", "no-cache, no-store");
                try {
                    JSONObject response = fast
                            ? HttpClient.getJson(url, headers, 1200, 1500)
                            : HttpClient.getJson(url, headers);
                    long rtt = Math.max(0L, elapsedMs() - sentElapsed);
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
            if (best != null) return best;
        }
        if (lastError != null) throw lastError;
        throw new TicketException(TicketException.Kind.TRANSIENT, "公共时间接口暂不可用，已保留原修正值");
    }

    public static void setOffsetForTest(long offset) { anchor = new Anchor(offset, null); }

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
