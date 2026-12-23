package com.helmd.oneticket.automation;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * Loopback client for a PC-side ADB companion (adb reverse).
 * The PC companion runs `adb reverse tcp:18946 tcp:18946` and listens on 127.0.0.1:18946;
 * OneTicket connects to that loopback port and sends tap/swipe requests. The companion executes
 * them as `adb shell input tap|swipe` (shell UID) and returns OK. The app never has shell/root
 * privileges itself. A random per-process token (also written to the app's external files dir,
 * readable by adb shell) authenticates the connection.
 */
public final class InputBridgeServer {
    private static final String TAG = "OneTicketBridge";
    private static final int PORT = 18946;
    private static final InputBridgeServer INSTANCE = new InputBridgeServer();
    public static InputBridgeServer get() { return INSTANCE; }

    private final Object ioLock = new Object();
    private volatile boolean started;
    private volatile Socket client;
    private volatile BufferedReader reader;
    private volatile OutputStream writer;
    private volatile String token = "";

    private InputBridgeServer() {}

    public synchronized void start(Context context) {
        if (started) return;
        started = true;
        token = randomToken();
        try {
            File dir = context.getExternalFilesDir(null);
            if (dir != null) {
                if (!dir.exists()) dir.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(new File(dir, "bridge_token.txt"))) {
                    fos.write(token.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) {}
        Log.i(TAG, "STARTED reverse-port=" + PORT + " token=" + token);
        Thread t = new Thread(this::connectLoop, "OneTicket-InputBridge");
        t.setDaemon(true);
        t.start();
    }

    private void connectLoop() {
        while (true) {
            synchronized (ioLock) {
                if (client == null || client.isClosed() || !client.isConnected()) {
                    Socket s = null;
                    try {
                        s = new Socket();
                        s.connect(new InetSocketAddress("127.0.0.1", PORT), 400);
                        s.setSoTimeout(1500);
                        BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                        OutputStream w = s.getOutputStream();
                        w.write(("HELLO " + token + "\n").getBytes(StandardCharsets.UTF_8));
                        w.flush();
                        client = s;
                        reader = r;
                        writer = w;
                        Log.i(TAG, "PC bridge connected");
                    } catch (Exception e) {
                        if (s != null) { try { s.close(); } catch (Exception ignored) {} }
                    }
                }
            }
            try { Thread.sleep(300); } catch (InterruptedException e) { return; }
        }
    }

    private static String randomToken() {
        byte[] b = new byte[8];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x));
        return sb.toString();
    }

    public boolean isConnected() {
        Socket c = client;
        return c != null && c.isConnected() && !c.isClosed();
    }

    public boolean tap(int x, int y) {
        return send("tap " + x + " " + y);
    }

    public boolean swipe(int x1, int y1, int x2, int y2, int durationMs) {
        return send("swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + durationMs);
    }

    private boolean send(String command) {
        synchronized (ioLock) {
            if (client == null || writer == null || reader == null || client.isClosed()) return false;
            try {
                writer.write((command + "\n").getBytes(StandardCharsets.UTF_8));
                writer.flush();
                String reply = reader.readLine();
                if ("OK".equals(reply)) return true;
                if (reply == null) closeLocked();
                return false;
            } catch (Exception e) {
                closeLocked();
                return false;
            }
        }
    }

    private void closeLocked() {
        try { if (client != null) client.close(); } catch (Exception ignored) {}
        client = null;
        reader = null;
        writer = null;
    }
}
