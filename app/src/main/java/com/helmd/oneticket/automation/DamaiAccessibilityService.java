package com.helmd.oneticket.automation;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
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

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        AppAutomationCoordinator.get().attachService(this);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        if (!TARGET_PACKAGE.equals(event.getPackageName().toString())) return;
        AppAutomationCoordinator.get().onAccessibilityEvent();
    }

    @Override
    public void onInterrupt() {
        // No persistent spoken feedback; the periodic tick checks the active session.
    }

    @Override
    public void onDestroy() {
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
