package com.helmd.oneticket.automation;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Scoped to cn.damai. It only reads the active window tree while a user-started OneTicket
 * session is active, and dispatches a tap only when the deterministic engine asks for it.
 */
public class DamaiAccessibilityService extends AccessibilityService {
    private static final String TARGET_PACKAGE = "cn.damai";
    /** Last time any real Damai UI event was observed; used to avoid relaunching its splash (which resets to home). */
    private static volatile long lastDamaiEventAt = -1L;
    private static volatile String lastDamaiClassName = "";
    private BroadcastReceiver debugReceiver;

    public static boolean isRecentlyActive(long maxAgeMs) {
        long t = lastDamaiEventAt;
        return t >= 0 && SystemClock.elapsedRealtime() - t <= maxAgeMs;
    }

    public static String lastClassName() {
        return lastDamaiClassName;
    }

    public static void clearRecentActivity() {
        lastDamaiEventAt = -1L;
        lastDamaiClassName = "";
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        registerDebugReceiver();
        AppAutomationCoordinator.get().attachService(this);
    }

    /** Debug builds only: adb broadcasts for inspecting real Damai trees and testing gesture coordinates. */
    private void registerDebugReceiver() {
        try {
            if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
            if (debugReceiver != null) unregisterReceiver(debugReceiver);
            debugReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    String action = intent == null ? "" : intent.getAction();
                    if ("com.helmd.oneticket.DEBUG_DUMP".equals(action)) {
                        dumpNodesToLog();
                    } else if ("com.helmd.oneticket.DEBUG_TAP".equals(action)) {
                        int x = intent.getIntExtra("x", -1), y = intent.getIntExtra("y", -1);
                        boolean shizukuOk = x >= 0 && y >= 0 && ShizukuBridge.tap(x, y);
                        boolean ok = !shizukuOk && x >= 0 && y >= 0 && InputBridgeServer.get().tap(x, y);
                        boolean queued = false;
                        if (!ok && x >= 0 && y >= 0) {
                            Path p = new Path(); p.moveTo(x, y);
                            GestureDescription.StrokeDescription s = new GestureDescription.StrokeDescription(p, 0, 30);
                            queued = dispatchGesture(new GestureDescription.Builder().addStroke(s).build(), null, null);
                        }
                        Log.i("OneTicketDump", "DEBUG_TAP " + x + "," + y + " shizuku=" + shizukuOk + " bridge=" + ok + " gestureQueued=" + queued);
                    } else if ("com.helmd.oneticket.DEBUG_SWIPE".equals(action)) {
                        boolean ok = swipeGesture(intent.getIntExtra("x1", 0), intent.getIntExtra("y1", 0),
                                intent.getIntExtra("x2", 0), intent.getIntExtra("y2", 0), intent.getIntExtra("duration", 900));
                        Log.i("OneTicketDump", "DEBUG_SWIPE queued=" + ok);
                    }
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction("com.helmd.oneticket.DEBUG_DUMP");
            filter.addAction("com.helmd.oneticket.DEBUG_TAP");
            filter.addAction("com.helmd.oneticket.DEBUG_SWIPE");
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(debugReceiver, filter, Context.RECEIVER_EXPORTED);
            else registerReceiver(debugReceiver, filter);
        } catch (Exception ignored) {}
    }

    private void dumpNodesToLog() {
        List<UiNode> nodes = captureNodes();
        Log.i("OneTicketDump", "BEGIN nodes=" + nodes.size());
        for (UiNode n : nodes) {
            Log.i("OneTicketDump", n.shortId() + " | " + n.label().replace('\n', ' ') + " | " + n.className
                    + " | " + n.left + "," + n.top + "," + n.right + "," + n.bottom
                    + " | click=" + n.clickable + " vis=" + n.visible + " enabled=" + n.enabled + " sel=" + n.selected);
        }
        Log.i("OneTicketDump", "END");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        if (!TARGET_PACKAGE.equals(event.getPackageName().toString())) return;
        lastDamaiEventAt = SystemClock.elapsedRealtime();
        CharSequence cls = event.getClassName();
        if (cls != null) lastDamaiClassName = cls.toString();
        AppAutomationCoordinator.get().onAccessibilityEvent();
    }

    @Override
    public void onInterrupt() {
        // No persistent spoken feedback; the periodic tick checks the active session.
    }

    @Override
    public void onDestroy() {
        lastDamaiEventAt = -1L;
        lastDamaiClassName = "";
        if (debugReceiver != null) {
            try { unregisterReceiver(debugReceiver); } catch (Exception ignored) {}
            debugReceiver = null;
        }
        AppAutomationCoordinator.get().detachService(this);
        super.onDestroy();
    }

    /** Returns a flattened snapshot of the current window, or an empty list when Damai is not foreground. */
    public List<UiNode> captureNodes() {
        List<UiNode> out = new ArrayList<>();
        AccessibilityNodeInfo root;
        try {
            root = getRootInActiveWindow();
        } catch (Exception e) {
            return out;
        }
        if (root == null) return out;
        CharSequence pkg = root.getPackageName();
        if (pkg == null || !TARGET_PACKAGE.contentEquals(pkg)) {
            recycle(root);
            return out;
        }
        try {
            collect(root, out, "", 0, new Rect());
        } catch (Exception ignored) {
            // A window can disappear mid-traversal; the next tick reads a fresh tree.
        } finally {
            recycle(root);
        }
        return out;
    }

    private void collect(AccessibilityNodeInfo node, List<UiNode> out, String ancestors, int depth, Rect r) {
        if (node == null || out.size() >= 1400 || depth > 60) return;
        UiNode u = new UiNode();
        CharSequence rid = null;
        try { rid = node.getViewIdResourceName(); } catch (Exception ignored) {}
        u.resourceId = rid == null ? "" : rid.toString();
        CharSequence text = node.getText();
        u.text = text == null ? "" : text.toString();
        CharSequence desc = node.getContentDescription();
        u.desc = desc == null ? "" : desc.toString();
        CharSequence cls = node.getClassName();
        u.className = cls == null ? "" : cls.toString();
        u.ancestors = ancestors;
        r.setEmpty();
        try { node.getBoundsInScreen(r); } catch (Exception ignored) {}
        u.left = r.left;
        u.top = r.top;
        u.right = r.right;
        u.bottom = r.bottom;
        try {
            u.clickable = node.isClickable();
            u.enabled = node.isEnabled();
            u.selected = node.isSelected();
            u.checked = node.isChecked();
            u.visible = node.isVisibleToUser();
        } catch (Exception ignored) {}
        out.add(u);

        String nextAncestors = ancestors + (u.resourceId.isEmpty() ? "" : "|" + u.resourceId + "|");
        int count = 0;
        try { count = node.getChildCount(); } catch (Exception ignored) {}
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try { child = node.getChild(i); } catch (Exception ignored) {}
            if (child == null) continue;
            try {
                CharSequence cp = child.getPackageName();
                if (cp == null || TARGET_PACKAGE.contentEquals(cp)) {
                    collect(child, out, nextAncestors, depth + 1, r);
                }
            } finally {
                recycle(child);
            }
            if (out.size() >= 1400) break;
        }
    }

    /**
     * Fast path: clickable nodes are activated directly with ACTION_CLICK (no gesture-injection
     * latency). Text labels use a 30 ms gesture tap; Android 6 climbs to a clickable ancestor.
     */
    public boolean tapNode(UiNode node) {
        if (node == null || !node.hasBounds()) return false;
        if (ShizukuBridge.tap(node.centerX(), node.centerY())) return true;
        // Real Damai's self-drawn CTA ignores accessibility gesture injection on some devices.
        // When the PC-side ADB companion is connected, use real shell-level input first.
        if (InputBridgeServer.get().isConnected() && InputBridgeServer.get().tap(node.centerX(), node.centerY())) {
            return true;
        }
        if (node.clickable || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            try {
                if (clickBySignature(node.signature())) return true;
            } catch (Exception ignored) {
                // fall through to gesture dispatch
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                Path path = new Path();
                path.moveTo(node.centerX(), node.centerY());
                GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, 30);
                GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
                return dispatchGesture(gesture, null, null);
            } catch (Exception e) {
                // fall through to accessibility action
            }
        }
        return false;
    }

    /**
     * Human-like horizontal drag for the simple "向右滑动验证" challenge.
     * Non-linear progress plus slight vertical jitter; the final sample holds the pointer at the end.
     */
    public boolean swipeGesture(int startX, int startY, int endX, int endY, int durationMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        if (ShizukuBridge.swipe(startX, startY, endX, endY, durationMs)) return true;
        if (InputBridgeServer.get().isConnected()
                && InputBridgeServer.get().swipe(startX, startY, endX, endY, Math.max(300, durationMs))) {
            return true;
        }
        try {
            Path path = new Path();
            path.moveTo(startX, startY);
            int steps = 46;
            float dx = endX - startX;
            float dy = endY - startY;
            for (int i = 1; i <= steps; i++) {
                float t = i / (float) steps;
                float progress = (float) (1.0 - Math.pow(1.0 - Math.min(1.0, t / 0.82), 2.1));
                if (t > 0.82f) progress = 1f;
                float jitter = (t < 0.9f) ? (float) (Math.sin(t * Math.PI * 5.0) * 1.4) : 0f;
                path.lineTo(startX + dx * progress, startY + dy * progress + jitter);
            }
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0, Math.max(300, durationMs));
            GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
            return dispatchGesture(gesture, null, null);
        } catch (Exception e) {
            return false;
        }
    }

    /** API 23 fallback. Kept separate so normal gesture dispatch does not traverse the tree again. */
    private boolean clickBySignature(String signature) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        try {
            return clickRecursive(root, signature);
        } finally {
            recycle(root);
        }
    }

    private boolean clickRecursive(AccessibilityNodeInfo node, String signature) {
        if (node == null) return false;
        UiNode u = new UiNode();
        CharSequence rid = null;
        try { rid = node.getViewIdResourceName(); } catch (Exception ignored) {}
        u.resourceId = rid == null ? "" : rid.toString();
        CharSequence text = node.getText();
        u.text = text == null ? "" : text.toString();
        CharSequence desc = node.getContentDescription();
        u.desc = desc == null ? "" : desc.toString();
        Rect r = new Rect();
        try { node.getBoundsInScreen(r); } catch (Exception ignored) {}
        u.left = r.left; u.top = r.top; u.right = r.right; u.bottom = r.bottom;
        if (signature.equals(u.signature())) {
            AccessibilityNodeInfo cur = node;
            int hops = 0;
            while (cur != null && hops < 6) {
                if (cur.isClickable() && cur.isEnabled()) {
                    boolean ok = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    if (cur != node) recycle(cur);
                    return ok;
                }
                AccessibilityNodeInfo parent = cur.getParent();
                if (cur != node) recycle(cur);
                cur = parent;
                hops++;
            }
            return false;
        }
        int count = 0;
        try { count = node.getChildCount(); } catch (Exception ignored) {}
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try { child = node.getChild(i); } catch (Exception ignored) {}
            if (child == null) continue;
            boolean hit = clickRecursive(child, signature);
            recycle(child);
            if (hit) return true;
        }
        return false;
    }

    private static void recycle(AccessibilityNodeInfo node) {
        if (node == null) return;
        if (Build.VERSION.SDK_INT < 33) {
            try { node.recycle(); } catch (Exception ignored) {}
        }
    }
}
