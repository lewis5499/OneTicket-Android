package com.helmd.oneticket.core;

import java.util.ArrayList;
import java.util.List;

/** Normalised project/screen/tier model shared by all five platforms. */
public final class Catalog {
    private Catalog() {}

    public static final class Project {
        public String id = "";
        public String name = "";
        public String venue = "";
        public String platform = "";
        public boolean requiresDelivery = false;
        public long saleStartMs = 0;
        public final List<String> dates = new ArrayList<>();
        public final List<Screen> screens = new ArrayList<>();
    }

    public static final class Screen {
        public String id = "";
        public String name = "";
        public boolean disabled = false;
        public String disabledReason = "";
        public boolean requiresSeat = false;
        public long deliveryFeeCents = 0;
        public final List<Ticket> tickets = new ArrayList<>();

        @Override public String toString() {
            String status = disabled && !disabledReason.isEmpty() ? "（" + disabledReason + "）" : "";
            return name + status;
        }
    }

    public static final class Ticket {
        public String id = "";
        public String name = "";
        public long priceCents = 0;
        public int limit = 20;
        public boolean disabled = false;
        public String disabledReason = "";
        public long saleStartMs = 0;
        public String signKey = "";

        public String priceText() {
            if (priceCents <= 0) return "价格未知";
            if (priceCents % 100 == 0) return "¥" + (priceCents / 100);
            return String.format(java.util.Locale.US, "¥%.2f", priceCents / 100.0);
        }

        @Override public String toString() {
            String status = disabled && !disabledReason.isEmpty() ? " · " + disabledReason : "";
            return name + " · " + priceText() + status;
        }
    }
}
