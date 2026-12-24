package com.helmd.oneticket.automation;

import com.helmd.oneticket.core.TicketTarget;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One immutable-in-use snapshot. Only descendants of documented containers are candidates. */
final class PageChoices {
    static final String PRICE = "project_detail_perform_price_flowlayout";
    static final String SESSION = "project_detail_perform_flowlayout";
    static final String ENTRY = "trade_project_detail_purchase_status_bar_container_fl";
    static final Pattern QUANTITY = Pattern.compile("^(?:共|数量[：:]?)?\\s*([0-9]{1,2})\\s*张$");
    static final Pattern PRODUCT = Pattern.compile("^(.+?)\\s*[×xX*]\\s*([0-9]{1,2})\\s*张?$");
    private static final Pattern SMALL_NUMBER = Pattern.compile("[0-9]{1,2}");
    private static final Pattern MONTH = Pattern.compile("^(\\d{4})[年./-](\\d{1,2})月?$");
    final List<UiNode> nodes = new ArrayList<>();

    private final String searchable;
    private final Set<String> exact = new HashSet<>();

    PageChoices(List<UiNode> raw) {
        StringBuilder labels = new StringBuilder();
        if (raw != null) for (UiNode n : raw) {
            if (n == null || !n.visible) continue;
            nodes.add(n);
            String text = n.label();
            if (!text.isEmpty()) {
                exact.add(text);
                labels.append(text).append('\n');
            }
            if (n.desc != null && !n.desc.isEmpty() && !n.desc.equals(text))
                labels.append(n.desc).append('\n');
        }
        searchable = labels.toString();
    }

    UiNode id(String id) {
        for (UiNode n : nodes) if (n.idEndsWith(id)) return n;
        return null;
    }

    boolean text(String text) { return exact.contains(text); }

    boolean has(String... tokens) {
        for (String token : tokens) if (searchable.contains(token)) return true;
        return false;
    }

    UiNode uniqueLabel(String... labels) {
        UiNode match = null;
        for (UiNode n : nodes) for (String s : labels) {
            if (!n.label().equals(s) || !n.hasBounds()) continue;
            if (match != null) return null;
            match = n;
        }
        return match;
    }

    static boolean below(UiNode node, UiNode container) {
        if (node == container) return false;
        if (!container.path.isEmpty() && !node.path.isEmpty())
            return node.path.startsWith(container.path + "/");
        return node.hasBounds() && container.hasBounds() && node.left >= container.left
                && node.right <= container.right && node.top >= container.top && node.bottom <= container.bottom;
    }

    static boolean unavailable(String s) {
        return s.contains("无票") || s.contains("售罄") || s.contains("停售") || s.contains("缺货")
                || s.contains("不可售") || s.contains("已结束") || s.contains("暂不可") || s.contains("已售完")
                || s.contains("预约") || s.contains("登记") || s.contains("不可选") || s.contains("候补");
    }

    static final class Option {
        final UiNode node;
        final List<String> labels = new ArrayList<>();
        boolean enabled, selected;
        Option(UiNode n) {
            node = n;
            enabled = n.enabled;
            add(n);
        }
        void add(UiNode n) {
            String label = n.label();
            if (!label.isEmpty() && !labels.contains(label)) labels.add(label);
            if (unavailable(label) || (n.desc != null && unavailable(n.desc))) enabled = false;
            selected |= n.selected || n.checked;
        }
        boolean matches(String value, boolean price) {
            for (String label : labels) if (TicketTarget.matches(value, label, price)) return true;
            return false;
        }
        long amount() {
            long cents = -1;
            for (String label : labels) {
                long v = TicketTarget.cents(label);
                if (v > 0) {
                    if (cents > 0 && cents != v) return -1;
                    cents = v;
                }
            }
            return cents;
        }
    }

    Option option(UiNode node) {
        Option opt = new Option(node);
        for (UiNode sub : nodes) if (below(sub, node)) opt.add(sub);
        return opt;
    }

    List<Option> options(String parent) {
        LinkedHashMap<String,Option> out = new LinkedHashMap<>();
        String fullParent = "|cn.damai:id/" + parent + "|";
        String shortParent = "|" + parent + "|";
        for (int pass=0; pass<2 && out.isEmpty(); pass++) {
            for (UiNode n : nodes) {
                if (!n.hasBounds() || n.ancestors==null || !(n.ancestors.contains(fullParent)
                        || n.ancestors.contains(shortParent))) continue;
                if (pass==0 && !n.clickable && !n.selected && !n.checked) continue;
                if (pass==0 && !n.clickable && !n.enabled) continue;
                if (pass==1 && (n.label().isEmpty() || !n.enabled || unavailable(n.label())
                        || (PRICE.equals(parent) && TicketTarget.cents(n.label())<=0))) continue;
                String key = n.left+","+n.top+","+n.right+","+n.bottom;
                if (out.containsKey(key)) continue;
                boolean nested=false;
                for (Option old : out.values()) if (below(n,old.node)) {nested=true;break;}
                if (!nested) out.put(key,option(n));
            }
        }
        List<Option> options = new ArrayList<>(out.values());
        java.util.Collections.sort(options, (a, b) -> {
            int byRow = Integer.compare(a.node.top, b.node.top);
            return byRow != 0 ? byRow : Integer.compare(a.node.left, b.node.left);
        });
        return options;
    }

    /** null means absent, conflicting, disabled, or ambiguous. Never silently change categories. */
    static Option choose(List<Option> items, String choices, boolean price, int position) {
        if (!choices.isEmpty()) {
            for (String part : choices.split("\\|")) {
                Option found = null;
                for (Option opt : items) {
                    if (!opt.enabled || !opt.matches(part,price)) continue;
                    if (found != null) return null;
                    found = opt;
                }
                if (found != null) return found;
            }
            return null;
        }
        if (position >= 0) {
            if (position >= items.size()) return null;
            Option selected = items.get(position);
            return selected.enabled ? selected : null;
        }
        Option only=null, selected=null;
        int count=0;
        for (Option opt : items) {
            if (opt.enabled) { only=opt;count++; }
            if (opt.selected) {
                if (!opt.enabled || selected!=null) return null;
                selected=opt;
            }
        }
        return selected!=null ? selected : count==1 ? only : null;
    }

    Option calendarDay(String day) {
        if (!TicketTarget.validDay(day)) return null;
        int year=Integer.parseInt(day.substring(0,4)), month=Integer.parseInt(day.substring(5,7));
        int dom=Integer.parseInt(day.substring(8));
        boolean foundMonth=false;
        for (UiNode n : nodes) if (n.idEndsWith("tv_date")) {
            Matcher m=MONTH.matcher(n.label());
            if (!m.matches()) continue;
            if (Integer.parseInt(m.group(1))!=year || Integer.parseInt(m.group(2))!=month) return null;
            foundMonth=true;
        }
        if (!foundMonth) return null;
        Option result=null;
        for (UiNode n : nodes) {
            if (!n.idEndsWith("layout_day") || !n.clickable || !n.hasBounds()) continue;
            Option dayCell=option(n);
            if (!dayCell.enabled || !(dayCell.matches(String.valueOf(dom),false)
                    || dayCell.matches(day.substring(8),false))) continue;
            if (result!=null) return null;
            result=dayCell;
        }
        return result;
    }

    Integer quantity() {
        Integer count=null;
        for (UiNode n : nodes) {
            String l=n.label();
            if (l.isEmpty()) continue;
            Integer v=null;
            if (l.endsWith("张")) {
                Matcher m=QUANTITY.matcher(l);
                if (m.matches()) v=Integer.parseInt(m.group(1));
            } else if (l.length()<=2 && Character.isDigit(l.charAt(0))
                    && (n.idEndsWith("tv_num") || n.underId("layout_num"))
                    && SMALL_NUMBER.matcher(l).matches()) v=Integer.parseInt(l);
            if (v!=null) {
                if (count!=null && !count.equals(v)) return -1;
                count=v;
            }
        }
        return count;
    }

    static final class Viewer {
        final String name;
        final UiNode target;
        final boolean checked;
        Viewer(String name, UiNode target) {
            this.name=name;
            this.target=target;
            checked=target!=null && (target.checked || target.selected);
        }
    }

    List<Viewer> viewers(List<String> names, boolean real) {
        List<Viewer> rows=new ArrayList<>();
        Set<UiNode> used=new HashSet<>();
        for (UiNode n : nodes) {
            if (!n.hasBounds()) continue;
            if (real || n.idEndsWith("text_name")) {
                if (!n.idEndsWith("text_name")) continue;
                UiNode box=null;
                String parent=n.path.contains("/") ? n.path.substring(0,n.path.lastIndexOf('/')) : "";
                for (UiNode b : nodes) {
                    if (!b.hasBounds() || (!b.idEndsWith("checkbox") && !b.className.endsWith("CheckBox"))) continue;
                    if (!parent.isEmpty() && !b.path.isEmpty() && !b.path.startsWith(parent+"/")) continue;
                    if (b.centerY()<n.top-20 || b.centerY()>n.bottom+20) continue;
                    if (box!=null) return null;
                    box=b;
                }
                if (box!=null && !used.add(box)) return null;
                rows.add(new Viewer(n.label(),box));
            } else {
                String name=n.label().split("\\s*·\\s*身份证",2)[0].trim();
                if (!name.isEmpty() && (names.contains(name) || (n.underId("recycler_main") && (n.checked || n.selected))))
                    rows.add(new Viewer(name,n));
            }
        }
        if (real) for (UiNode b : nodes)
            if ((b.idEndsWith("checkbox") || b.className.endsWith("CheckBox"))
                    && (b.checked || b.selected) && !used.contains(b)) return null;
        return rows;
    }

    /** The automatic path needs a full summary. For manual review enforce supplied limits. */
    boolean verifiesOrder(DamaiFlowEngine.Config c, String session, String tier) {
        if (c.autoSubmit && (c.event.isEmpty() || c.viewers.isEmpty() || c.viewers.size()!=c.count
                || c.budgetYuan<=0 || session.isEmpty() || tier.isEmpty())) return false;
        if (!c.event.isEmpty() && !text(c.event)) return false;
        if (!session.isEmpty() && !text(session)) return false;
        if (!c.day.isEmpty() && !text(c.day)) return false;
        if ((!c.dateText.isEmpty() && session.isEmpty()) || (!c.priceText.isEmpty() && tier.isEmpty())) return false;
        int products=0, totals=0;
        Integer selectedCount=quantity();
        if (selectedCount!=null && selectedCount!=c.count) return false;
        long total=-1, unit=-1;
        for (UiNode n : nodes) {
            String label=n.label();
            if (!c.event.isEmpty() && (n.idEndsWith("event") || n.idEndsWith("project_name"))
                    && !c.event.equals(label)) return false;
            if (!session.isEmpty() && n.idEndsWith("session") && !session.equals(label)) return false;
            if (label.indexOf('×')>=0 || label.indexOf('x')>=0 || label.indexOf('X')>=0 || label.indexOf('*')>=0) {
                Matcher m=PRODUCT.matcher(label);
                if (m.matches()) {
                    if (++products!=1 || Integer.parseInt(m.group(2))!=c.count) return false;
                    if (!tier.isEmpty() && !TicketTarget.matches(tier,m.group(1),true)) return false;
                    unit=TicketTarget.cents(m.group(1));
                }
            }
            if (n.idEndsWith("order_total") || label.startsWith("合计") || label.startsWith("应付")) {
                if (++totals!=1) return false;
                total=TicketTarget.cents(label.replaceFirst("^(合计|应付)[：:]?\\s*",""));
            }
        }
        if (!tier.isEmpty() && products!=1) return false;
        if (c.budgetYuan>0 && (totals!=1 || total<=0 || total>c.budgetYuan*100L)) return false;
        if (unit>0 && totals==1 && total<unit*c.count) return false;
        return !c.autoSubmit || (unit>0 && unit==TicketTarget.cents(tier));
    }
}
