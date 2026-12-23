package com.helmd.oneticket.automation;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;

/**
 * Optional Shizuku input backend. When Shizuku is running and the user grants OneTicket
 * permission, commands are executed with shell UID through Shizuku's IShizukuService.newProcess.
 * This reaches real Damai's self-drawn buttons that ignore accessibility gesture injection.
 * On devices without Shizuku (or API < 24) every method safely returns false.
 */
public final class ShizukuBridge {
    private static final String TAG = "OneTicketShizuku";
    private static final int REQUEST_CODE = 9101;
    private static final AtomicBoolean initialized = new AtomicBoolean(false);
    private static volatile IShizukuService service;

    private ShizukuBridge() {}

    public static void init(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        if (!initialized.compareAndSet(false, true)) return;
        try {
            Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
                Log.i(TAG, "permission result=" + grantResult);
            });
            Shizuku.addBinderReceivedListenerSticky(() -> {
                Log.i(TAG, "Shizuku binder received");
                service = null;
                ensurePermission();
            });
            Shizuku.addBinderDeadListener(() -> {
                Log.i(TAG, "Shizuku binder dead");
                service = null;
            });
        } catch (Throwable t) {
            Log.w(TAG, "init failed: " + t.getClass().getSimpleName());
        }
    }

    public static boolean isAvailable() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }

    public static boolean hasPermission() {
        if (!isAvailable()) return false;
        try { return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; } catch (Throwable t) { return false; }
    }

    /** Shows the Shizuku permission dialog when the app is in the foreground. */
    public static void ensurePermission() {
        if (!isAvailable()) return;
        try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQUEST_CODE);
            }
        } catch (Throwable t) {
            Log.w(TAG, "requestPermission failed: " + t.getClass().getSimpleName());
        }
    }

    private static IShizukuService service() throws Exception {
        if (!hasPermission()) return null;
        IShizukuService s = service;
        if (s == null) {
            s = IShizukuService.Stub.asInterface(new ShizukuBinderWrapper(Shizuku.getBinder()));
            service = s;
        }
        return s;
    }

    public static boolean runShell(String command, int timeoutMs) {
        IRemoteProcess process = null;
        try {
            IShizukuService s = service();
            if (s == null) return false;
            process = s.newProcess(new String[]{"sh", "-c", command}, null, null);
            boolean done = process.waitForTimeout(timeoutMs, "MILLISECONDS");
            if (!done) {
                try { process.destroy(); } catch (Throwable ignored) {}
                return false;
            }
            return process.exitValue() == 0;
        } catch (Throwable t) {
            Log.w(TAG, "runShell failed: " + t.getClass().getSimpleName());
            service = null;
            if (process != null) { try { process.destroy(); } catch (Throwable ignored) {} }
            return false;
        }
    }

    public static boolean tap(int x, int y) {
        return runShell("input tap " + x + " " + y, 2000);
    }

    public static boolean swipe(int x1, int y1, int x2, int y2, int durationMs) {
        return runShell("input swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + Math.max(200, durationMs), 3000);
    }
}
