package com.helmd.oneticket.automation;

/** Android-free snapshot of one accessibility node, used by the pure state machine and its tests. */
public final class UiNode {
    public String resourceId = "";
    public String text = "";
    public String desc = "";
    public String className = "";
    public String ancestors = ""; // "|id1|id2|" form
    public String path = ""; // Captured child indices from root, not screen coordinates.
    public int windowId = -1;
    public int left, top, right, bottom;
    public boolean clickable = false;
    public boolean enabled = true;
    public boolean selected = false;
    public boolean checked = false;
    public boolean visible = true;

    public int centerX() { return (left + right) / 2; }
    public int centerY() { return (top + bottom) / 2; }
    public boolean hasBounds() { return right > left && bottom > top; }

    public String shortId() {
        if (resourceId == null) return "";
        int i = resourceId.indexOf(":id/");
        return i >= 0 ? resourceId.substring(i + 4) : resourceId;
    }

    public boolean idEndsWith(String suffix) {
        if (resourceId == null || suffix == null || !resourceId.endsWith(suffix)) return false;
        int start = resourceId.length() - suffix.length();
        return start == 0 || resourceId.charAt(start - 1) == '/';
    }

    public boolean underId(String ancestorId) {
        if (ancestorId == null || ancestorId.isEmpty() || ancestors == null) return false;
        if (ancestors.contains("|" + ancestorId + "|")) return true;
        if (ancestorId.contains(":id/")) return false;
        return ancestors.contains("|cn.damai:id/" + ancestorId + "|");
    }

    public String label() {
        if (text != null && !text.trim().isEmpty()) return text.trim();
        return desc == null ? "" : desc.trim();
    }

    public boolean sameAs(UiNode n) {
        return n != null && windowId == n.windowId && path.equals(n.path) && resourceId.equals(n.resourceId)
                && text.equals(n.text) && desc.equals(n.desc) && className.equals(n.className)
                && ancestors.equals(n.ancestors) && left == n.left && right == n.right && top == n.top
                && bottom == n.bottom && clickable == n.clickable && enabled == n.enabled
                && selected == n.selected && checked == n.checked && visible == n.visible;
    }

    public String signature() {
        return shortId() + "|" + left + "," + top + "," + right + "," + bottom + "|" + label();
    }
}
