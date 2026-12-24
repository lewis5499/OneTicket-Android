package com.helmd.oneticket.automation;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Collect only the current Damai window. Never log or broadcast its contents. */
public final class DamaiAccessibilityService extends AccessibilityService {
    private static final String TARGET = "cn.damai";
    private static volatile long lastActive = -1;

    public static boolean isRecentlyActive(long ageMs) {
        return lastActive >= 0 && SystemClock.elapsedRealtime() - lastActive <= ageMs;
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        AppAutomationCoordinator.get().attachService(this);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null && TARGET.contentEquals(value(event.getPackageName()))) {
            lastActive = SystemClock.elapsedRealtime();
            AppAutomationCoordinator.get().onAccessibilityEvent();
        }
    }

    @Override public void onInterrupt() {
        AppAutomationCoordinator.get().cancelCurrent();
    }

    @Override public void onDestroy() {
        AppAutomationCoordinator.get().detachService(this);
        super.onDestroy();
    }

    private static String value(CharSequence v) { return v == null ? "" : v.toString(); }

    private static boolean damai(AccessibilityNodeInfo n) {
        return n != null && TARGET.equals(value(n.getPackageName()));
    }

    List<UiNode> captureNodes() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        try {
            if (!damai(root)) return Collections.emptyList();
            List<UiNode> out = new ArrayList<>();
            collect(root, out, "", "0", 0, new Rect());
            return out;
        } catch (RuntimeException stale) {
            // Do not run a decision on a truncated tree or a window that just disappeared.
            return Collections.emptyList();
        } finally {
            recycle(root);
        }
    }

    static UiNode snapshot(AccessibilityNodeInfo node, String ancestors, String path, Rect r) {
        UiNode u = new UiNode();
        u.resourceId = value(node.getViewIdResourceName());
        u.text = value(node.getText());
        u.desc = value(node.getContentDescription());
        u.className = value(node.getClassName());
        u.ancestors = ancestors;
        u.path = path;
        u.windowId = node.getWindowId();
        node.getBoundsInScreen(r);
        u.left = r.left;
        u.top = r.top;
        u.right = r.right;
        u.bottom = r.bottom;
        u.clickable = node.isClickable();
        u.enabled = node.isEnabled();
        u.selected = node.isSelected();
        u.checked = node.isChecked();
        u.visible = node.isVisibleToUser();
        return u;
    }

    private static void collect(AccessibilityNodeInfo node, List<UiNode> out, String ancestors,
                                String path, int depth, Rect r) {
        if (!damai(node) || out.size() >= 1400 || depth > 60) throw new IllegalStateException();
        UiNode u = snapshot(node, ancestors, path, r);
        out.add(u);
        String next = ancestors + (u.resourceId.isEmpty() ? "" : "|" + u.resourceId + "|");
        int children = node.getChildCount();
        for (int i = 0; i < children; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            try {
                collect(child, out, next, path + "/" + i, depth + 1, r);
            } finally {
                recycle(child);
            }
        }
    }

    /** A fresh node at its original path, never screen coordinates. No second input backend. */
    boolean clickVerified(UiNode expected, AppAutomationCoordinator.Session session) {
        AccessibilityNodeInfo node = getRootInActiveWindow();
        try {
            if (!damai(node) || node.getWindowId() != expected.windowId) return false;
            String[] parts = expected.path.split("/");
            for (int i = 1; i < parts.length; i++) {
                AccessibilityNodeInfo next = node.getChild(Integer.parseInt(parts[i]));
                recycle(node);
                node = next;
                if (!damai(node)) return false;
            }
            if (!node.refresh() || !expected.sameAs(snapshot(node, expected.ancestors, expected.path, new Rect())))
                return false;
            return node.isClickable() && node.isVisibleToUser() && node.isEnabled()
                    && session.live(this) && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        } finally {
            recycle(node);
        }
    }

    @SuppressWarnings("deprecation")
    private static void recycle(AccessibilityNodeInfo node) {
        if (node != null) node.recycle();
    }
}
