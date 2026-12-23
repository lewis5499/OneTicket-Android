package com.helmd.oneticket.core;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Small, dependency-free HTTPS client tuned for Android's pooled HttpURLConnection.
 * Redirects are never followed automatically: credentials must not be replayed to a new origin,
 * and an order POST must never be silently re-submitted by the HTTP stack.
 */
public final class HttpClient {
    public static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";
    public static final int CONNECT_TIMEOUT_MS = 5000;
    public static final int READ_TIMEOUT_MS = 15000;

    private HttpClient() {}

    public static final class Response {
        public final int status;
        public final String body;

        Response(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    public static Response request(String method, String url, Map<String, String> headers, String body)
            throws TicketException {
        return requestWithTimeouts(method, url, headers, body, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
    }

    static Response requestWithTimeouts(String method, String url, Map<String, String> headers, String body,
                                        int connectTimeoutMs, int readTimeoutMs) throws TicketException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            if ("POST".equals(method)) {
                conn.setDoOutput(true);
                byte[] payload = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(payload);
                    out.flush();
                }
            }
            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = stream == null ? "" : readAll(stream);
            if (status >= 300 && status < 400) {
                throw new TicketException(TicketException.Kind.HTTP, "服务器返回重定向（HTTP " + status + "），已拒绝跟随");
            }
            if (status == 401 || status == 403) {
                throw new TicketException(TicketException.Kind.AUTH, "登录状态失效或访问受限，请在官方页面检查账号");
            }
            if (status == 412 || status == 429) {
                throw new TicketException(TicketException.Kind.RISK, "请求受限，请稍后重试或在官方页面完成验证");
            }
            if (status < 200 || status >= 300) {
                throw new TicketException(TicketException.Kind.HTTP, "服务器返回 HTTP " + status);
            }
            return new Response(status, text);
        } catch (TicketException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new TicketException(TicketException.Kind.TRANSIENT, "请求超时，请检查网络连接", e);
        } catch (IOException e) {
            throw new TicketException(TicketException.Kind.TRANSIENT, "网络请求失败，请检查网络连接", e);
        } finally {
            // Do not call disconnect(): Android's HttpURLConnection pools keep-alive sockets and
            // a fully drained stream is already reusable. disconnect() can tear the pooled socket down.
        }
    }

    public static JSONObject getJson(String url, Map<String, String> headers) throws TicketException {
        Response r = request("GET", url, headers, null);
        try {
            return new JSONObject(r.body);
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.RISK, "服务器返回了非 JSON 数据，可能触发了验证页面");
        }
    }

    /** Deadline-aware read used by the pre-strike fast clock sync. */
    public static JSONObject getJson(String url, Map<String, String> headers, int connectTimeoutMs, int readTimeoutMs)
            throws TicketException {
        Response r = requestWithTimeouts("GET", url, headers, null, connectTimeoutMs, readTimeoutMs);
        try {
            return new JSONObject(r.body);
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.RISK, "服务器返回了非 JSON 数据，可能触发了验证页面");
        }
    }

    public static JSONObject postJson(String url, Map<String, String> headers, String body) throws TicketException {
        Map<String, String> h = new LinkedHashMap<>();
        if (headers != null) h.putAll(headers);
        h.put("Content-Type", "application/json; charset=utf-8");
        Response r = request("POST", url, h, body);
        try {
            return new JSONObject(r.body);
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.RISK, "服务器返回了非 JSON 数据，可能触发了验证页面");
        }
    }

    public static JSONObject postForm(String url, Map<String, String> headers, Map<String, String> form)
            throws TicketException {
        Map<String, String> h = new LinkedHashMap<>();
        if (headers != null) h.putAll(headers);
        h.put("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
        Response r = request("POST", url, h, encodeForm(form));
        try {
            return new JSONObject(r.body);
        } catch (Exception e) {
            throw new TicketException(TicketException.Kind.RISK, "服务器返回了非 JSON 数据，可能触发了验证页面");
        }
    }

    /**
     * Best-effort connection warm-up shortly before the on-sale instant. Establishes the
     * TCP/TLS connection and drains a small response into Android's keep-alive pool so the
     * first real request at T0 does not pay handshake latency. Never throws and never logs
     * credentials; failures are harmless.
     */
    public static boolean warm(String url, Map<String, String> headers) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(1800);
            conn.setReadTimeout(1800);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());
            }
            int status = conn.getResponseCode();
            InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in != null) {
                try (InputStream input = in) {
                    byte[] buf = new byte[2048];
                    // Drain to the end so Android's HttpURLConnection returns the socket to its pool.
                    while (input.read(buf) != -1) { /* discard */ }
                }
            }
            return status < 500;
        } catch (Exception e) {
            return false;
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    public static String enc(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return "";
        }
    }

    public static String encodeForm(Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        return sb.toString();
    }

    public static String query(Map<String, String> params) {
        return encodeForm(new LinkedHashMap<>(params));
    }
}
