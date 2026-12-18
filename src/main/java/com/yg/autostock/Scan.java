package com.yg.autostock;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.ChestBlock;
import static com.yg.autostock.Warehouse.*;

final class Scan extends Task {
    private final List<Area> areas;
    private final Map<P,ScanTarget> queue=new LinkedHashMap<>();
    private final Map<Long,P> unloaded=new LinkedHashMap<>();
    private final Map<Long,Set<Area>> unavailable=new HashMap<>();
    private final Map<Area,ScanMark> current=new LinkedHashMap<>();
    private final Set<Long> visited=new HashSet<>();
    private final Set<P> done=new HashSet<>();
    private final Map<P,ScanTarget> failed=new LinkedHashMap<>();
    private final List<String> lines=new ArrayList<>();
    private ScanTarget target;
    private int good, empty, conflict, bad;
    private int retries;
    Scan(Minecraft mc,Data db,List<Area> regions,boolean retry) {
        super(mc,db);
        areas=List.copyOf(regions);
        for (var t:wh.retry) if (!wh.excluded(t.node())) failed.put(t.node().p(),t);
        if (retry) {
            queue.putAll(failed);
        } else discover();
        status="正在寻找容器";
    }
    private ScanMark mark(Area area) {
        return current.computeIfAbsent(area,key->new ScanMark());
    }
    private void updateMarks(ScanTarget item,boolean success) {
        var node=item.node();
        for (var a:areas) if (a.mode()==item.mode() && node.in(a)) {
            var m=mark(a);
            if (!success) m.problems.add(node.p());
        }
        // A successful retry repairs the original region without clearing any other failures.
        wh.scanMarks.forEach((a,m)->{
            if (a.mode()!=item.mode() || !node.in(a) || current.containsKey(a)) return;
            if (success) m.problems.remove(node.p()); else m.problems.add(node.p());
        });
    }
    private void discover() {
        var f=wh.discover(level,areas,false);
        f.targets.forEach((p,t)->{if(!done.contains(p))queue.put(p,t);});
        f.unloaded.forEach((key,p)->{if(!visited.contains(key)) unloaded.put(key,p);});
        f.unavailable.forEach((k,v)->unavailable.computeIfAbsent(k,key->new LinkedHashSet<>()).addAll(v));
        f.problems.forEach((p,s)->{
            for (var a:f.affected.get(p)) mark(a).problems.add(p);
            queue.remove(p);failed.remove(p);
            var old=wh.shelves.get(p);
            if (old!=null && old.cases()) wh.warn(old.node(),s);
            if (done.add(p)) { conflict++;lines.add("冲突 · "+p+" · "+s); }
        });
        for (Shelf old : wh.shelves.values()) {
            if (!done.contains(old.node().p()) && areas.stream().anyMatch(a->a.mode()==old.mode() && old.node().in(a))
                    && level.hasChunkAt(old.node().p().pos()) && !wh.excluded(old.node()))
                queue.putIfAbsent(old.node().p(),new ScanTarget(old.node(),old.mode()));
        }
    }
    @Override boolean lostMenu() {
        resetAccess();
        if (target!=null) record("失败 · 扫描被中断");
        return true;
    }
    private void record(String msg) {
        var n=target.node();
        boolean success=msg.startsWith("成功") || msg.startsWith("空箱");
        updateMarks(target,success);
        if (success) failed.remove(n.p());
        if (msg.startsWith("成功")) good++;
        else if (msg.startsWith("空箱")) empty++;
        else {
            if (msg.startsWith("冲突")) conflict++; else { bad++; wh.warn(n,msg); }
            failed.put(n.p(),target);
        }
        done.add(n.p());
        retries=0;
        if (!msg.startsWith("空箱")) lines.add(n.p()+" · "+msg);
        target=null;
        checkpoint();
    }
    @Override void checkpoint() {
        wh.scanMarks.putAll(current);
        wh.lastScan=new ArrayList<>(lines); wh.retry=new ArrayList<>(failed.values());
        db.save();
    }
    @Override void onEnd() { lines.addFirst(status);checkpoint(); }
    @Override String info() {
        return "扫描 "+done.size()+"/"+(done.size()+queue.size()+(target==null?0:1))+"  "+status;
    }
    @Override void step() {
        if (target==null && !queue.isEmpty()) {
            target=Collections.min(queue.values(),Comparator.comparingDouble(t->t.node().dist(mc.player.position())));
            queue.remove(target.node().p());
        }
        if (target==null) {
            if (!unloaded.isEmpty()) {
                var entry=unloaded.entrySet().iterator().next();
                P p=entry.getValue();
                status="前往未加载货区 "+p;
                if (!level.hasChunkAt(p.pos()) && walk.near(p,4)) return;
                walk.stop();visited.add(entry.getKey());unloaded.remove(entry.getKey());
                if (!level.hasChunkAt(p.pos())) {
                    for (var a:unavailable.getOrDefault(entry.getKey(),Set.of())) mark(a).unloaded=true;
                    lines.add("失败 · 区块无法加载 "+p); bad++;
                }
                else discover();
                return;
            }
            for (var a:areas) mark(a).finished=true;
            failed.values().removeIf(t-> !done.contains(t.node().p()) && areas.stream().anyMatch(a->
                    t.mode()==a.mode() && t.node().in(a) && !mark(a).unloaded));
            finish("扫描完成 · 成功 "+good+"  空箱 "+empty+"  冲突 "+conflict+"  失败 "+bad);
            return;
        }
        var n=target.node();
        if (wh.excluded(n)) {failed.remove(n.p());target=null; return;}
        status="核对 "+n.p();
        switch (open(n,target.mode())) {
            case WAIT -> {}
            case FAILED -> {
                if (retries++<2 && !error.contains("箱盖") && !error.contains("已变化")) {
                    if (retries==2 || error.contains("视线") || error.contains("视角")) {
                        walk.rejectStand(n.p());
                    }
                    status="重新对准 "+n.p()+" · "+retries+"/2";delay=8;
                } else record("失败 · "+error);
            }
            case READY -> {
                var stacks=Slots.container(menu);
                boolean cases=target.mode()==Mode.BULK && level.getBlockState(n.p().pos()).getBlock() instanceof ChestBlock;
                Map<String,Integer> counts=cases?Slots.cases(stacks):Slots.supply(stacks,target.mode());
                String result=wh.record(target,counts,cases);
                close(); record(result);
            }
        }
    }
}
