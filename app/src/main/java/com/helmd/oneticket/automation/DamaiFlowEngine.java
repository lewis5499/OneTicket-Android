package com.helmd.oneticket.automation;

import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskValidator;
import com.helmd.oneticket.core.TicketTarget;
import com.helmd.oneticket.automation.PageChoices.Option;
import com.helmd.oneticket.automation.PageChoices.Viewer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One task, serialized snapshots. A proposed action is never evidence that it took effect. */
public final class DamaiFlowEngine {
    public enum DecisionType { CLICK, WAIT, PROGRESS, SUCCEEDED, ACTION_REQUIRED }
    public enum Step { ENTRY, DAY, SESSION, TIER, QUANTITY, CONFIRM, VIEWER, SUBMIT }
    public static final class Decision {
        public final DecisionType type;
        public final String message, nodeSignature;
        public final UiNode node;
        public final Step step;
        public final long sequence;
        public final boolean ready;
        private Decision(DecisionType t, String msg, UiNode n, Step s, long id, boolean manual) {
            type=t; message=msg; node=n; step=s; sequence=id; ready=manual;
            nodeSignature=n==null ? "" : n.signature();
        }
        public boolean terminal() { return type==DecisionType.SUCCEEDED || type==DecisionType.ACTION_REQUIRED; }
    }

    public static final class Config {
        public int count=1, priceIndex=0;
        public long budgetYuan;
        public boolean autoSubmit=false, autoPick=true;
        public String event="", day="", dateText="", priceText="";
        public final List<String> viewers=new ArrayList<>();
        public static Config from(TaskConfig t) {
            Config c=new Config();
            c.count=t.count; c.autoSubmit=t.autoSubmit; c.priceIndex=t.appPriceIndex;
            c.autoPick=t.appAutoPick; c.event=t.appEvent.trim(); c.day=t.appDay.trim();
            c.budgetYuan=t.appBudgetYuan;
            c.dateText=t.appDateText.trim(); c.priceText=t.appPriceText.trim();
            c.viewers.addAll(TaskValidator.appViewers(t.appViewers));
            return c;
        }
    }

    private final Config cfg;
    private final long startedAt;
    private long since, pendingSince, serial;
    private String waitingFor="", chosenSession="", chosenTier="", pendingName="";
    private int pendingCount;
    private Decision terminal, pending;
    private boolean delivered, dayConfirmed, sessionConfirmed, tierConfirmed;
    private boolean seenOrder, seenSku, verifiedEvent;
    private Step manualNavigation;
    private static final String REVIEW="订单结果未确认，请到大麦订单页核对，核对前不会再次提交";

    public DamaiFlowEngine(Config cfg, long startedAtMs) {
        this.cfg=cfg; startedAt=startedAtMs;
        if (!cfg.dateText.contains("|")) chosenSession=cfg.dateText;
        if (!cfg.priceText.contains("|")) chosenTier=cfg.priceText;
    }
    public boolean isTerminal() { return terminal!=null; }
    public String getCompletedSummary() { return terminal==null ? "" : terminal.message; }
    private Decision stop(String reason) {
        return terminal=new Decision(DecisionType.ACTION_REQUIRED,reason,null,null,0,false);
    }
    private Decision ready() {
        return terminal=new Decision(DecisionType.ACTION_REQUIRED,
                "已停在提交前。请本人核对演出、场次、金额、张数和观演人后手动提交",null,null,0,true);
    }
    private Decision waitFor(String key, String label, long limit, long now) {
        if (!waitingFor.equals(key)) { waitingFor=key; since=now; }
        if (now-since>=limit) return stop(label+"超时，请在官方页面核对");
        return new Decision(DecisionType.WAIT,label,null,null,0,false);
    }
    private Decision propose(Step step, UiNode n, String msg, long now) {
        if (n==null || !n.enabled || !n.hasBounds()) return stop("控件不可用，请手动核对");
        pendingSince=now; delivered=false; waitingFor="";
        return pending=new Decision(DecisionType.CLICK,msg,n,step,++serial,false);
    }

    public void onTapResult(boolean ok) {
        if (pending!=null) onTapResult(pending.sequence,ok);
    }
    public void onTapResult(long sequence, boolean ok) {
        if (terminal!=null || pending==null || pending.sequence!=sequence || delivered) return;
        if (!ok) {
            if (pending.step==Step.ENTRY || pending.step==Step.CONFIRM) {
                manualNavigation=pending.step;
                pending=null;
                return;
            }
            stop(pending.step==Step.SUBMIT ? REVIEW : "操作未确认送达，已停止，请检查页面后手动处理");
            return;
        }
        delivered=true;
    }

    private String blocked(PageChoices p) {
        if (p.has("排队","请勿重复提交","队列中")) return "正在排队，已暂停操作，请保持官方页面";
        if (p.has("验证码","安全验证","滑块","滑动验证","人机验证","身份验证","验证身份","短信验证",
                "访问受限","操作过于频繁","验证后","异常检测","人脸识别","拖动滑","请完成验证","请验证"))
            return "需要安全验证，已停止，请本人在官方页面处理";
        if (p.has("请登录","登录后购买","账号登录","登录失效")) return "请登录大麦后再开始";
        if (p.has("请填写收货地址","请选择收货地址","添加收货地址","请选择座位","选座购买","超过限购","已达限购"))
            return "需要选座、地址或限购核对，已停止，请本人处理";
        for (UiNode n:p.nodes) if (n.idEndsWith("WVUCWebView") || n.className.contains("uc.webkit")
                || n.className.contains("UCWebView")) return "未知网页或安全验证，已交由本人处理";
        return "";
    }
    private static boolean isPayment(PageChoices p) {
        return p.has("收银台","确认支付","立即支付","支付订单","订单提交成功","去支付","待支付","支付成功");
    }

    public Decision evaluate(List<UiNode> raw,long now) {
        if (terminal!=null) return terminal;
        PageChoices p=new PageChoices(raw);
        String block=blocked(p);
        boolean submitting=pending!=null && pending.step==Step.SUBMIT;
        if (!block.isEmpty()) return stop(submitting ? block+"。"+REVIEW : block);
        if (submitting) {
            if (!delivered || p.has("失败","售罄","库存不足","无票","已取消")) return stop(REVIEW);
            if (isPayment(p) && !p.text("立即提交") && !p.text("提交订单") && !p.text("确认提交")
                    && !p.text("确认购买") && (p.text("收银台") || p.text("支付成功") || p.text("订单提交成功")
                    || p.text("确认支付") || p.text("立即支付"))) return terminal=new Decision(DecisionType.SUCCEEDED,
                    "已发起一次提交，请在官方订单页核对。工具不会付款",null,null,0,false);
            if (now-pendingSince>=6000) return stop(REVIEW);
            return waitFor("submitted","正在等待官方订单结果",6000,now);
        }
        if (isPayment(p)) return stop("已到官方订单或支付页，请本人核对，工具不会付款");
        if (now-startedAt>=180000L) return stop("等待大麦页面超时，请本人检查后再开始");
        if (pending!=null && now-pendingSince>=8000L
                && pending.step!=Step.ENTRY && pending.step!=Step.CONFIRM)
            return stop("页面未确认上一步操作，已停止以免重复操作");
        if (p.nodes.isEmpty()) return waitFor("window","未检测到大麦窗口，请打开目标演出详情页",180000,now);
        boolean real=p.id("order_activity_title")!=null && p.id("order_activity_title").label().contains("确认购买");
        boolean order=real || p.id("recycler_main")!=null || p.text("选择观演人") || p.text("实名观演人")
                || p.text("立即提交") || p.text("提交订单") || p.text("确认提交");
        boolean sku=p.id(PageChoices.PRICE)!=null || p.id(PageChoices.SESSION)!=null || p.id("btn_buy_view")!=null
                || p.id("layout_num")!=null || p.id("hrv_canlendar")!=null || p.id("tv_day")!=null;
        if (order && sku) return stop("同时出现多个购买页面，请本人核对");
        // Some detail / confirmation controls have no accessibility action. Keep watching
        // for the expected user navigation, without injecting a second tap.
        if (pending!=null && delivered && now-pendingSince>=1600L &&
                (pending.step==Step.ENTRY || pending.step==Step.CONFIRM)) {
            manualNavigation=pending.step;
            pending=null;
        }
        if (manualNavigation!=null) {
            if (manualNavigation==Step.ENTRY && !sku)
                return waitFor("manualEntry","请本人点击购买入口，进入选票页后自动继续",30000L,now);
            if (manualNavigation==Step.CONFIRM && !order)
                return waitFor("manualConfirm","请本人核对选择并进入订单确认页，暂勿提交",30000L,now);
            manualNavigation=null;
            waitingFor="";
        }
        if (pending!=null) {
            if (!delivered) return waitFor("dispatch","等待操作派发确认",1500,now);
            if (!observed(p,order,sku,real)) return waitFor("effect","正在等待页面确认上一步操作",8000,now);
            if (pending.step==Step.SESSION) sessionConfirmed=true;
            if (pending.step==Step.TIER) tierConfirmed=true;
            if (pending.step==Step.DAY) dayConfirmed=true;
            pending=null; waitingFor="";
        }
        if (order) { seenOrder=true; return buyer(p,real,now); }
        if (seenOrder) return stop("确认页已切换，已停止本次任务");
        if (sku) {
            seenSku=true;
            if (!cfg.event.isEmpty()) {
                UiNode title=p.id("project_name");
                if (title==null) title=p.id("event");
                if (title!=null && !cfg.event.equals(title.label())) return stop("当前演出与指定演出不一致");
                if (!verifiedEvent && !p.text(cfg.event)) return waitFor("event","等待演出名称确认",4000,now);
                verifiedEvent=true;
            }
            return sku(p,now);
        }
        if (seenSku) return waitFor("transition","等待选票页面恢复",5000,now);
        return detail(p,now);
    }

    private boolean observed(PageChoices p,boolean order,boolean sku,boolean real) {
        switch (pending.step) {
            case ENTRY: return sku && !order;
            case DAY:
                Option chosenDay=p.calendarDay(cfg.day);
                return (chosenDay!=null && chosenDay.selected) || p.text(cfg.day);
            case SESSION:
            case TIER:
                boolean price=pending.step==Step.TIER;
                List<Option> opts=p.options(price?PageChoices.PRICE:PageChoices.SESSION);
                String selected=price?chosenTier:chosenSession;
                for (Option o:opts) if (o.enabled && o.selected && (selected.isEmpty()
                        ? o.node.signature().equals(pending.nodeSignature):o.matches(selected,price))) return true;
                // A newly populated tier list proves progress for an unambiguous single session.
                if (!price && opts.size()==1 && p.id(PageChoices.PRICE)!=null) {
                    Option o=opts.get(0);
                    return o.enabled && (selected.isEmpty() ? o.node.signature().equals(pending.nodeSignature)
                            : o.matches(selected,false));
                }
                return false;
            case QUANTITY:
                Integer n=p.quantity();
                return n!=null && n>pendingCount;
            case CONFIRM: return order;
            case VIEWER:
                List<Viewer> rows=p.viewers(cfg.viewers,real);
                if (rows!=null) for (Viewer r:rows) if (r.name.equals(pendingName) && r.checked) return true;
                return false;
            default:return false;
        }
    }

    private Decision detail(PageChoices p,long now) {
        UiNode entry=p.id("tv_left_main_text");
        if (entry==null) entry=p.id(PageChoices.ENTRY);
        if (entry==null) return waitFor("detail","请打开大麦目标演出详情页",180000,now);
        if (!cfg.event.isEmpty() && !p.text(cfg.event)) return waitFor("title","正在核对目标演出名称",4000,now);
        verifiedEvent=!cfg.event.isEmpty();
        String status=entry.label();
        if (status.contains("即将开抢") || status.contains("即将开售") || status.contains("倒计时"))
            return waitFor("opening","正在等待页面更新开售状态",8000,now);
        if (PageChoices.unavailable(status) || status.contains("开抢提醒") || status.contains("下架"))
            return stop("当前入口不可购买，可能为预约或售罄，请本人核对");
        if (!entry.enabled) return waitFor("entry","等待购买入口可用",6000,now);
        if (!(status.equals("立即购买") || status.equals("立即购票") || status.equals("购买")
                || status.equals("立即预订") || status.equals("立即抢购") || status.equals("选择票档")))
            return waitFor("opaque","购买入口文字不可核实，请本人打开选票页",30000,now);
        return propose(Step.ENTRY,entry,"准备点击购买入口",now);
    }

    private static String pin(Option option,String choices,boolean price) {
        for (String part:choices.split("\\|")) if (option.matches(part,price)) return part.trim();
        return "";
    }
    private Decision sku(PageChoices p,long now) {
        if (p.id("tv_day")!=null && !dayConfirmed) {
            Option day=p.calendarDay(cfg.day);
            if (day==null) return stop("请指定完整日期，并将日历切到目标月份。日期不可核实或不可售");
            if (!day.selected) return propose(Step.DAY,day.node,"选择目标日期",now);
            dayConfirmed=true;
        }
        if (!cfg.day.isEmpty() && !dayConfirmed && !p.text(cfg.day))
            return stop("无法核实目标日期，请手动选场");
        List<Option> sessions=p.options(PageChoices.SESSION);
        List<Option> tiers=p.options(PageChoices.PRICE);
        if (!sessions.isEmpty()) {
            Option s=PageChoices.choose(sessions,sessionConfirmed?chosenSession:cfg.dateText,false,-1);
            if (s==null) return stop("可用场次不唯一或不符合指定场次，请手动选择");
            if (s.selected) for (Option other:sessions)
                if (other!=s && other.selected) return stop("多个场次同时选中，请手动核对");
            chosenSession=pin(s,cfg.dateText,false);
            if (!s.selected && !(sessions.size()==1 && !tiers.isEmpty())) {
                if (sessionConfirmed || tierConfirmed) return stop("场次选择发生变化，请重新核对");
                return propose(Step.SESSION,s.node,"选择目标场次",now);
            }
            sessionConfirmed=true;
        } else if (!cfg.dateText.isEmpty() && !sessionConfirmed && (chosenSession.isEmpty() || !p.text(chosenSession))) {
            return waitFor("session","等待目标场次信息",5000,now);
        }
        if (tiers.isEmpty()) return waitFor("tiers","等待可核实的票档",6000,now);
        int position=cfg.autoPick ? -1 : cfg.priceIndex;
        if (cfg.priceText.isEmpty() && position>=tiers.size()) return stop("票档序号超出页面范围");
        Option tier=PageChoices.choose(tiers,tierConfirmed?chosenTier:cfg.priceText,true,position);
        if (tier==null) return stop("票档不唯一、不可售或与指定票档不符，请手动选择");
        if (cfg.budgetYuan>0 && (tier.amount()<=0 || tier.amount()*cfg.count>cfg.budgetYuan*100L))
            return stop("无法核实票价或总价超过预算");
        chosenTier=pin(tier,cfg.priceText,true);
        if (!tier.selected) {
            if (tierConfirmed) return stop("票档选择发生变化，请手动核对");
            return propose(Step.TIER,tier.node,chosenTier.isEmpty() && position>=0 ?
                    "选择票档序号 "+position : "选择目标票档",now);
        }
        for (Option o:tiers) if (o!=tier && o.selected) return stop("检测到多档同时选中，请手动核对");
        tierConfirmed=true;
        Integer n=p.quantity();
        if (n==null) return waitFor("quantity","等待张数信息",4000,now);
        if (n<1 || n>cfg.count) return stop("当前张数不符，请手动核对");
        if (n<cfg.count) {
            UiNode plus=p.id("img_jia");
            if (plus==null || !plus.underId("layout_num") || !plus.enabled)
                return stop("无法增加到目标张数，请核对限购和余票");
            pendingCount=n;
            return propose(Step.QUANTITY,plus,"增加张数 "+n+" → "+(n+1),now);
        }
        UiNode subtotal=p.id("tv_price");
        if (subtotal!=null) {
            long cents=TicketTarget.cents(subtotal.label());
            if (cents<=0 || (tier.amount()>0 && cents!=tier.amount()*n)) return waitFor("amount","等待票价更新",3000,now);
        }
        UiNode confirm=p.id("btn_buy_view");
        if (confirm==null || !confirm.enabled) return waitFor("confirm","等待确认按钮",5000,now);
        if (!confirm.label().matches("确定|确认|下一步|立即购买|立即预订")) {
            manualNavigation=Step.CONFIRM;
            return waitFor("manualConfirm","请本人核对选择并进入订单确认页，暂勿提交",30000L,now);
        }
        return propose(Step.CONFIRM,confirm,"票档与 "+n+" 张已确认，进入确认页",now);
    }

    private Decision buyer(PageChoices p,boolean real,long now) {
        if (!cfg.event.isEmpty() && !p.text(cfg.event)) return waitFor("orderEvent","等待订单页演出名称",4000,now);
        if (!chosenSession.isEmpty() && !p.text(chosenSession))
            return waitFor("orderSession","等待订单页场次确认",4000,now);
        if (cfg.autoSubmit && (!real || !p.verifiesOrder(cfg,chosenSession,chosenTier)))
            return waitFor("orderProof","正在核对演出、票档、张数与总额，信息不足或不符",4000,now);
        List<Viewer> rows=p.viewers(cfg.viewers,real);
        if (rows==null) return stop("观演人与勾选框未能唯一对应，请手动核对");
        if (rows.isEmpty()) return waitFor("buyers","等待观演人信息",5000,now);
        Set<String> wanted=new HashSet<>(cfg.viewers);
        if (!wanted.isEmpty() && (wanted.size()!=cfg.count || wanted.size()!=cfg.viewers.size()))
            return stop("观演人重复或与张数不符");
        int checked=0;
        for (Viewer row:rows) {
            if (row.target==null || row.name.isEmpty()) return stop("观演人信息不完整，请手动核对");
            if (row.checked) {
                if (!wanted.isEmpty() && !wanted.contains(row.name)) return stop("已勾选其他观演人，请手动核对");
                checked++;
            }
        }
        Viewer next=null;
        for (String name:cfg.viewers) {
            Viewer match=null;
            for (Viewer row:rows) if (row.name.equals(name)) {
                if (match!=null) return stop("存在同名观演人，请手动选择");
                match=row;
            }
            if (match==null) return stop("目标观演人未全部显示，请手动核对");
            if (!match.checked && next==null) next=match;
        }
        if (next!=null) {
            pendingName=next.name;
            return propose(Step.VIEWER,next.target,"选择观演人 "+(checked+1)+"/"+cfg.count,now);
        }
        if (checked!=cfg.count) return stop("已勾选人数与张数不一致，请手动核对");
        UiNode button=p.uniqueLabel("立即提交","提交订单","确认提交");
        if (button==null || !button.enabled) return waitFor("button","等待唯一可用的提交按钮",5000,now);
        if (!cfg.autoSubmit) {
            if (real && !p.verifiesOrder(cfg,chosenSession,chosenTier))
                return stop("请本人核实订单页日期、票档、张数和总额");
            return ready();
        }
        if (!button.clickable) return stop("提交按钮不可直接操作，请本人处理");
        return propose(Step.SUBMIT,button,"正在提交订单，请勿重复操作",now);
    }
}
