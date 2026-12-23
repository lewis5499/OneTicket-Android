package com.helmd.oneticket.automation;

/** Android-free snapshot of one accessibility node, used by the pure state machine and its tests. */
public final class UiNode {
    public String resourceId = "";
    public String text = "";
    public String desc = "";
    public String className = "";
    public String ancestors = ""; // "|id1|id2|" form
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
        String s = shortId();
        return s.equals(suffix) || s.endsWith("/" + suffix);
    }

    public boolean underId(String ancestorId) {
        return ancestorId != null && !ancestorId.isEmpty() && ancestors != null
                && ancestors.contains("|" + ancestorId + "|");
    }

    public String label() {
        if (text != null && !text.trim().isEmpty()) return text.trim();
        return desc == null ? "" : desc.trim();
    }

    public String signature() {
        return shortId() + "|" + left + "," + top + "," + right + "," + bottom + "|" + label();
    }
}
