package com.yg.autostock;

import java.io.IOException;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import static com.yg.autostock.Warehouse.*;

/** A temporary read-only count. It never registers an area or writes warehouse stock. */
final class ProjectionStock extends Task {
    static final String WATER="minecraft:water_bucket", ICE="minecraft:ice";
    private final Blueprint file;
    private final ProjectionPage parent;
    private final Area area;
    private final Map<String,Integer> required;
    private final Map<String,Integer> stock=new LinkedHashMap<>();
    private final Set<Node> counted=new HashSet<>();
    private final Map<Long,List<P>> chunks=new LinkedHashMap<>();
    private final Set<Node> pending=new LinkedHashSet<>();
    private Node target;
    private int tries;
    private boolean released;

    ProjectionStock(Minecraft mc,Data db,ProjectionPage parent,Area area) {
        super(mc,db);
        this.parent=parent;this.file=parent.selected;this.area=area;
        area.visit(p->{
            long chunk=((long)(p.x()>>4)<<32)|((p.z()>>4)&0xffffffffL);
            chunks.computeIfAbsent(chunk,k->new ArrayList<>()).add(p);
        });
        required=new LinkedHashMap<>(file.all());
        if (required.isEmpty()) throw new IllegalArgumentException("这份投影没有建筑材料");
        status="请松开潜行键 · 即将盘点选区";
    }

    static Map<String,Integer> missing(Map<String,Integer> needs,Map<String,Integer> stock,boolean ice) {
        var left=new LinkedHashMap<String,Integer>();
        needs.forEach((id,n)->Rules.add(left,id,Math.max(0,n-stock.getOrDefault(id,0))));
        if (ice && left.containsKey(WATER)) {
            int extraIce=Math.max(0,stock.getOrDefault(ICE,0)-needs.getOrDefault(ICE,0));
            int buckets=left.remove(WATER);
            Rules.add(left,ICE,Math.max(0,buckets-extraIce));
        }
        return left;
    }
    static Map<String,Integer> contents(List<ItemStack> stacks) {
        var out=new LinkedHashMap<String,Integer>();
        for (ItemStack stack:stacks) {
            if (stack.isEmpty()) continue;
            if (!Catalog.box(stack)) Rules.add(out,Catalog.id(stack),stack.getCount());
            else {
                var inside=Slots.counts(Slots.contents(stack));
                if (inside.isEmpty()) Rules.add(out,Catalog.id(stack),stack.getCount());
                else inside.forEach((id,n)->Rules.add(out,id,Math.multiplyExact(n,stack.getCount())));
            }
        }
        return out;
    }
    @Override String info() {return "选区盘点 · 已读 "+counted.size()+" 个容器 · "+status;}
    @Override boolean canEatNow() {return false;}
    @Override boolean lostMenu() {resetAccess();delay=5;return true;}
    @Override void onResume() {tries=0;}
    private boolean loaded(P p) {
        if (level.hasChunkAt(p.pos())) return true;
        status="前往未加载的选区 · "+p;
        if (!walk.near(p,4)) pause("选区未完整加载 · "+p+"，靠近后继续");
        return false;
    }
    private void discover() {
        var entry=chunks.entrySet().stream().min(Comparator.comparingDouble(e->
                e.getValue().getFirst().dist(mc.player.position()))).orElseThrow();
        var positions=entry.getValue();
        if (!loaded(positions.getFirst())) return;
        for (var p:positions) {
            if (!supported(level.getBlockState(p.pos()).getBlock(),Mode.NORMAL)) continue;
            Node n=node(level,p);
            if (n.other()!=null && (!loaded(n.p()) || !loaded(n.other()))) return;
            if (!intact(level,n)) {pause("选区大箱子连接异常 · "+p);return;}
            if (!counted.contains(n)) pending.add(n);
        }
        chunks.remove(entry.getKey());
        walk.stop();
    }
    @Override void step() {
        if (!released) {
            if (mc.options.keyShift.isDown() || mc.player.isShiftKeyDown() || mc.options.keyAttack.isDown()) return;
            released=true;
        }
        if (target==null) {
            if (pending.isEmpty()) {
                if (chunks.isEmpty()) complete();
                else discover();
                return;
            }
            target=Collections.min(pending,Comparator.comparingDouble(n->n.dist(mc.player.position())));
        }
        status="读取容器 · "+target.p();
        switch (open(target,Mode.NORMAL)) {
            case WAIT -> {}
            case FAILED -> {
                if (++tries<3 && !error.contains("箱盖") && !error.contains("已变化")) {
                    walk.rejectStand(target.p());delay=6;
                } else pause("盘点未完成 · "+target.p()+" · "+error+"，请处理后继续");
            }
            case READY -> {
                var amounts=contents(Slots.container(menu));
                close();
                if (counted.add(target)) amounts.forEach((id,n)->Rules.add(stock,id,n));
                pending.remove(target);target=null;tries=0;
            }
        }
    }
    private void complete() {
        if (counted.isEmpty()) {finish("选区内没有可读取的容器，请重新选择范围");return;}
        try {file.checkFile();}
        catch (IOException e) {finish("盘点已停止 · "+e.getMessage());return;}
        boolean ice=db.cfg.iceForWater && !db.cfg.ignore.contains(WATER);
        var deficit=missing(required,stock,ice);
        String source="选区补缺 · "+file.path.getFileName();
        var requests=deficit.entrySet().stream().map(e->new Rules.Request(e.getKey(),e.getValue())).toList();
        var ticket=Rules.prepare(requests,Catalog::size,db.cfg.ignore,List.of());
        var relevant=new LinkedHashMap<String,Integer>();
        stock.forEach((id,n)->{if (required.containsKey(id) || db.cfg.iceForWater && id.equals(ICE)) relevant.put(id,n);});
        String summary="已盘点 "+counted.size()+" 个容器 · "+area.a()+" 至 "+area.b();
        String detail=summary+"\n投影需求 · "+Order.describe(required)+"\n选区已有 · "+Order.describe(relevant)+
                (ice && required.containsKey(WATER)?"\n水桶缺口使用普通冰替换":"")+
                "\n材料缺口 · "+Order.describe(deficit);
        AutoStock.lastTicket=ticket.lines().isEmpty()?null:ticket;
        AutoStock.lastSource=source;AutoStock.lastComparison=null;
        if (ticket.lines().isEmpty()) {
            String message=deficit.isEmpty()?"材料已齐，无需备货":"缺少的材料均在忽略列表中";
            AutoStock.result=source+"\n"+detail+"\n"+message;
            Data.text(db.folder.resolve("last-order.txt"),AutoStock.result);
            finish(summary+" · "+message);return;
        }
        finish(summary+" · 需补 "+ticket.lines().size()+" 种材料，请确认预览");
        AutoStock.lastComparison=new Preview.Comparison(required,relevant,detail,counted.size(),ice,area);
        mc.gui.setScreen(new Preview(parent,ticket,source));
    }
}
