package com.helmd.oneticket.core;

/**
 * Port of tickets-master services/credentials.js biliCredentials() to Android.
 * Values come from this device/app's real display metrics and interaction counters;
 * it produces the ctoken field sent with the official order endpoints.
 */
public final class BiliSignals {
    private static final long openedAt = System.currentTimeMillis();
    private static volatile int touches = 0;
    private static volatile int visibilityChanges = 0;
    private static volatile int scrollX = 0, scrollY = 0;
    private static volatile int innerW = 1080, innerH = 2400;
    private static volatile int outerW = 1080, outerH = 2400;
    private static volatile int screenW = 1080, screenH = 2400;
    private static volatile int availW = 1080, availH = 2300;
    private static volatile double density = 2.75;

    private BiliSignals() {}

    public static void init(int widthPx, int heightPx, int densityDpi, int usableHeightPx) {
        innerW = outerW = screenW = Math.max(1, widthPx);
        innerH = outerH = screenH = Math.max(1, heightPx);
        availW = Math.max(1, widthPx);
        availH = Math.max(1, usableHeightPx > 0 ? usableHeightPx : heightPx);
        density = Math.max(1.0, densityDpi / 160.0);
    }

    public static void onTouch() { if (touches < 255) touches++; }
    public static void onVisibilityChange() { if (visibilityChanges < 255) visibilityChanges++; }
    public static void setScroll(int x, int y) { scrollX = x; scrollY = y; }
    public static int touches() { return touches; }
    public static int visibilityChanges() { return visibilityChanges; }

    public static String ctoken(long projectId) {
        long elapsed = Math.min(65535L, Math.max(0L, (System.currentTimeMillis() - openedAt) / 1000L));
        String detailUrl = "https://mall.bilibili.com/neul-next/ticket-renovation/detail.html?id=" + projectId;
        int[] dimensions = new int[]{
                scrollX, scrollY, innerW, innerH, outerW, outerH, 0, 0, screenW, screenH,
                availW, 1, HttpClient.USER_AGENT.length(), detailUrl.length(),
                (int) Math.round(10.0 * density), (int) (System.currentTimeMillis() % 256)
        };
        int[] fields = new int[16];
        fields[0] = dimension(dimensions, 1);
        fields[1] = touches;
        fields[2] = dimension(dimensions, 2);
        fields[3] = visibilityChanges;
        fields[4] = dimension(dimensions, 3);
        fields[5] = dimension(dimensions, 4);
        fields[6] = 0;
        fields[7] = dimension(dimensions, 5);
        fields[8] = (int) (elapsed >> 8);
        fields[9] = (int) (elapsed & 255);
        fields[10] = (int) (elapsed >> 8);
        fields[11] = (int) (elapsed & 255);
        fields[12] = dimension(dimensions, 6);
        fields[13] = dimension(dimensions, 7);
        fields[14] = dimension(dimensions, 8);
        fields[15] = dimension(dimensions, 9);
        byte[] bytes = new byte[32];
        for (int i = 0; i < 16; i++) {
            bytes[i * 2] = (byte) (fields[i] & 0xff);
            bytes[i * 2 + 1] = 0;
        }
        return base64(bytes);
    }

    private static int dimension(int[] d, int n) {
        return (d[n % 16] + d[(n * 3) % 16] + 17 * n) & 255;
    }

    private static String base64(byte[] data) {
        final char[] table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i += 3) {
            int b0 = data[i] & 0xff;
            int b1 = i + 1 < data.length ? data[i + 1] & 0xff : 0;
            int b2 = i + 2 < data.length ? data[i + 2] & 0xff : 0;
            sb.append(table[b0 >> 2]);
            sb.append(table[((b0 & 3) << 4) | (b1 >> 4)]);
            sb.append(i + 1 < data.length ? table[((b1 & 15) << 2) | (b2 >> 6)] : '=');
            sb.append(i + 2 < data.length ? table[b2 & 63] : '=');
        }
        return sb.toString();
    }
}
