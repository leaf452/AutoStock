package com.yg.autostock;

import java.util.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Fulfill.Stage;
import static com.yg.autostock.Rules.add;

/** Carry intact cases. Neither their shells nor their contents are loose inventory. */
final class Freight {
    private final Fulfill f;
    private final Map<String,Integer> requested=new LinkedHashMap<>();
    private final Map<Integer,String> carried=new LinkedHashMap<>();
    private Shelf shelf;
    private boolean feeding;
    private String direct;
    Freight(Fulfill f) {this.f=f;}
    static int unit(String id) {return 27*Catalog.size(id);}
    static int count(Warehouse wh,String id) {
        return (int)Math.min(Integer.MAX_VALUE,wh.cases(id).stream().mapToLong(Shelf::quantity).sum());
    }
    static boolean correctType(Fulfill f,Shelf s) {
        var block=f.level.getBlockState(s.node().p().pos()).getBlock();
        return s.cases()?block instanceof ChestBlock:block instanceof ShulkerBoxBlock;
    }
    static Shelf nearest(Fulfill f,String id) {
        return f.wh.cases(id).stream().min(Comparator.comparingDouble(s->s.node().dist(f.mc.player.position()))).orElse(null);
    }
    static Shelf source(Fulfill f,String id,int n) {
        if (n>=unit(id)) {
            var s=nearest(f,id);
            if (s!=null) return s;
        }
        var s=f.wh.byItem(id);
        return s!=null && !f.wh.excluded(s.node()) && (f.line.active() ||
                !s.missing() && s.warning().isEmpty())?s:null;
    }
    boolean busy() {return direct!=null || !carried.isEmpty() || f.stage==Stage.FREIGHT;}
    void direct(String id,int amount) {
        direct=id;
        request(Map.of(id,amount/unit(id)),false);
    }
    void supply(Map<String,Integer> cases) {request(cases,true);}
    private void request(Map<String,Integer> cases,boolean station) {
        if (!carried.isEmpty()) throw new IllegalStateException("仍有未交接的满盒");
        feeding=station;
        requested.clear();requested.putAll(cases);
        shelf=null;f.stage=Stage.FREIGHT;
    }
    Map<Integer,String> load() {return Collections.unmodifiableMap(carried);}
    void handed(int inv) {
        if (carried.remove(inv)==null) throw new IllegalStateException("找不到本单满盒");
        f.cargo.sealed.clear(inv);
    }
    private void releaseShelf(String warning) {
        if (f.menu!=null) f.close();else f.resetAccess();
        if (!warning.isEmpty()) {
            f.wh.warn(shelf.node(),warning);
            f.order.notes.add("跳过满盒箱 · "+shelf.node().p()+" · "+warning);
        }
        shelf=null;
        f.db.save();
    }
    void run() {
        if (requested.isEmpty() || f.cargo.free()<=1) {
            if (carried.isEmpty() && !requested.isEmpty()) {
                f.pause("请为大宗满盒和周转各留一个空格");return;
            }
            if (shelf!=null) releaseShelf("");
            requested.clear();
            if (feeding) f.line.arrive();
            else deposited();
            return;
        }
        String id=requested.keySet().iterator().next();
        if (shelf==null) {
            shelf=nearest(f,id);
            if (shelf==null) {requested.remove(id);return;}
        }
        f.status="领取大宗满盒 · "+Catalog.label(id)+" · "+shelf.node().p();
        var access=f.open(shelf.node(),Mode.BULK);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED || !correctType(f,shelf)) {
            releaseShelf(access==Task.Access.FAILED?f.error:"满盒箱已更换");return;
        }
        var items=Slots.container(f.menu);
        var counts=Slots.cases(items);
        if (counts.size()>1 || !counts.isEmpty() && !counts.containsKey(id)) {
            releaseShelf("满盒箱内货物有变化");return;
        }
        int available=counts.getOrDefault(id,0);
        if (available==0) {f.wh.set(shelf.update(0,false));releaseShelf("");return;}
        for (int i=0;i<items.size();i++) {
            ItemStack box=items.get(i);
            if (!id.equals(Slots.fullCase(box))) continue;
            int n=unit(id);
            if (box.getCount()!=1 || !f.cargo.manifest(Slots.contents(box)).equals(Map.of(id,n))) {
                releaseShelf("满盒数量或堆叠上限不符");return;
            }
            int dest=f.cargo.destination(f.menu,box,1);
            if (dest<0) {f.pause("请为大宗满盒腾出周转空位");return;}
            int inv=f.menu.getSlot(dest).getContainerSlot();
            f.cargo.move(f.mc,f.menu,i,dest,1,false);
            f.cargo.sealed.set(inv);carried.put(inv,id);
            add(requested,id,-1);add(f.order.obtained,id,n);
            if (!feeding) add(f.order.transit,id,n);
            shelf=shelf.update(available-n,false);f.wh.set(shelf);
            if (!requested.containsKey(id) || available==n) releaseShelf("");
            f.delay=Math.max(f.delay,3);f.checkpoint();return;
        }
        releaseShelf("找不到完整纯盒");
    }
    void deposited() {
        if (carried.isEmpty()) {direct=null;f.stage=Stage.PLAN;return;}
        var entry=carried.entrySet().iterator().next();
        int i=entry.getKey();
        var box=f.cargo.inv.getItem(i);
        if (!direct.equals(entry.getValue()) || !direct.equals(Slots.fullCase(box)))
            throw new IllegalStateException("整盒直送 · 本单货物不符");
        handed(i);add(f.order.transit,direct,-unit(direct));
        f.ship.acceptCase(i);
    }
}
