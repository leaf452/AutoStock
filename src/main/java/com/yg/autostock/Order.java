package com.yg.autostock;

import java.util.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Rules.*;

final class Order {
    private static final Pattern RESOURCE_ID=Pattern.compile(
            "(?<![#A-Za-z0-9_./:-])[a-z0-9_.-]+:[a-z0-9_./-]+(?![A-Za-z0-9_./:-])");
    record Stored(P p,int slot,Map<String,Integer> manifest) {}
    record Progress(int stored,int transit,int missing,int baseShort,int extraShort) {}
    final String stamp=LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
    final Ticket ticket;
    final String source;
    final Map<String,Integer> stored=new LinkedHashMap<>(), crafted=new LinkedHashMap<>(), obtained=new LinkedHashMap<>();
    final Map<String,String> issues=new LinkedHashMap<>();
    final List<Stored> boxes=new ArrayList<>();
    final List<String> notes=new ArrayList<>();
    final List<String> skipped=new ArrayList<>();
    // Skips suppress replacement shipments in this run only. They are still
    // missing in progress(), and never qualify a saved order for deletion.
    private final Map<String,Integer> unverified=new LinkedHashMap<>();
    void skipGoods(String step,Map<String,Integer> goods) {
        skipped.add(step+" · 未计入库 · "+describe(goods));
        goods.forEach((id,n)->{if (ticket.lines().containsKey(id)) add(unverified,id,n);});
    }
    Map<String,Integer> boxed=Map.of();
    // Sealed cases in transit, including verified output still in the station chest.
    final Map<String,Integer> transit=new LinkedHashMap<>();
    final Map<String,Integer> staged=new LinkedHashMap<>();
    Order(Ticket ticket,String source) {this.ticket=ticket;this.source=source;}
    void deposit(P p,int slot) {
        if (boxed.isEmpty()) throw new IllegalStateException("没有可记账的盒子");
        boxes.add(new Stored(p,slot,new LinkedHashMap<>(boxed)));
        boxed.forEach((id,n)->add(stored,id,n));
        boxed=Map.of();
    }
    Ticket clearCompleted(Data db) {
        if (!Preview.CUSTOM.equals(source) && !Preview.RENAME.equals(source)) return ticket;
        var pending=new LinkedHashMap<>(ticket.lines());
        pending.entrySet().removeIf(e->stored.getOrDefault(e.getKey(),0)>=e.getValue().target());
        if (pending.size()==ticket.lines().size()) return ticket;
        var list=Preview.CUSTOM.equals(source)?db.cfg.custom:db.cfg.renamed;
        // Several named rows may share a single plain target after preview edits.
        boolean changed=list.keySet().removeIf(id->{
            String key=ticket.unrenamed().contains(id)?ContainerList.base(id):id;
            return ticket.lines().containsKey(key) && !pending.containsKey(key);
        });
        if (changed) db.settings();
        if (pending.isEmpty()) return null;
        var plain=new HashSet<>(ticket.unrenamed());
        plain.removeIf(id->!pending.containsKey(ContainerList.base(id)));
        return new Ticket(Collections.unmodifiableMap(pending),ticket.ignored(),Set.copyOf(plain));
    }
    Progress progress(String id,Map<String,Integer> loose) {
        Line l=ticket.lines().get(id);
        int in=stored.getOrDefault(id,0);
        int pending=boxed.getOrDefault(id,0)+staged.getOrDefault(id,0)+transit.getOrDefault(id,0)+loose.getOrDefault(id,0);
        int missing=Math.max(0,l.target()-in-pending);
        int base=Math.max(0,Math.min(l.target(),l.original())-in-pending);
        return new Progress(in,pending,missing,base,missing-base);
    }
    int need(String id, Map<String,Integer> ready) {
        return Math.max(0,progress(id,ready).missing-unverified.getOrDefault(id,0));
    }
    long toStore() {
        long total=0;
        for (var e:ticket.lines().entrySet()) total+=Math.max(0,e.getValue().target()-stored.getOrDefault(e.getKey(),0));
        return total;
    }
    String summary() {
        long shortfall=0;
        for (String id : ticket.lines().keySet()) shortfall+=progress(id,Map.of()).missing;
        return "入库 "+boxes.size()+" 盒 · 目标 "+ticket.count()+" 件 · "+(shortfall==0?"已备齐":"仍缺 "+shortfall+" 件");
    }
    static String describe(Map<String,Integer> items) {
        var parts=new StringJoiner("，");
        items.forEach((id,n)->parts.add(Catalog.label(id)+" × "+n));
        return parts.length()==0?"无":parts.toString();
    }
    static String reason(String message) {
        return RESOURCE_ID.matcher(message).replaceAll(match->Matcher.quoteReplacement(Catalog.label(match.group())));
    }
    String report(String state,Map<String,Integer> loose,String place) {
        List<String> lines=new ArrayList<>();
        lines.add("AutoStock · "+source+" · "+stamp);
        lines.add(reason(state)+"  |  "+place);
        lines.add("已入库 "+boxes.size()+" 盒，目标合计 "+ticket.count()+" 件，尚未入库 "+toStore()+" 件");
        lines.add("物品    原始 + 追加 = 目标    入库 / 待入库 / 缺口");
        for (var e : ticket.lines().entrySet()) {
            var l=e.getValue(); String id=e.getKey();
            Progress p=progress(id,loose);
            lines.add(Catalog.label(id)+"    "+l.original()+(l.extra()<0?" - ":" + ")+Math.abs(l.extra())+" = "+l.target()+"    "+
                    p.stored+" / "+p.transit+" / "+p.missing);
            if (p.transit>0) lines.add("  已备未入库 "+p.transit);
            if (p.missing>0) lines.add("  "+(p.baseShort>0?"原始需求缺 "+p.baseShort+
                    (p.extraShort>0?"，追加缺 "+p.extraShort:""):"仅缺额外备料 "+p.extraShort)+" · "+
                    reason(issues.getOrDefault(id,unverified.containsKey(id)?"已跳过未核实的货物":"待处理")));
        }
        lines.add("已忽略 · "+describe(ticket.ignored()));
        if (!skipped.isEmpty()) {
            lines.add("已跳过的操作或需求");
            for (String entry:skipped) lines.add("  "+reason(entry));
        }
        Map<String,Integer> extra=new LinkedHashMap<>(),left=new LinkedHashMap<>();
        var total=sum(sum(stored,boxed),sum(staged,sum(transit,loose)));
        total.forEach((id,n)-> {
            int rest=n-(ticket.lines().containsKey(id)?ticket.lines().get(id).target():0);
            if (rest>0) (crafted.containsKey(id)?extra:left).put(id,rest);
        });
        lines.add("多做的成品 · "+describe(extra));
        lines.add("剩余原料 · "+describe(left));
        lines.add("本单领取 · "+describe(obtained));
        lines.add("本单制作 · "+describe(crafted));
        if (!loose.isEmpty()) lines.add("背包散货 · "+describe(loose));
        if (!staged.isEmpty()) lines.add("储存区暂存 · "+describe(staged));
        if (!boxed.isEmpty()) lines.add("未入库盒 · "+describe(boxed));
        if (!transit.isEmpty()) lines.add("整盒待转存 · "+describe(transit));
        for (int i=0;i<boxes.size();i++) {
            Stored b=boxes.get(i);
            lines.add("第 "+(i+1)+" 盒  ·  "+b.p+"  第 "+(b.slot+1)+" 格");
            lines.add("  "+describe(b.manifest));
        }
        for (String note:notes) lines.add(reason(note));
        return String.join("\n",lines);
    }
}
