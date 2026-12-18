package com.yg.autostock;

import java.util.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Rules.*;

/** Read the actual shelf before each transfer. A missing bulk binding is never replaced
 * by a recipe, even when the shortage appears in the middle of a nested ingredient plan. */
final class CollectionRun {
    final Fulfill f;
    Shelf shelf;
    BoxRun box;
    String id;
    enum Phase { OPEN, MOVE, CHECK, REFILL }
    Phase phase=Phase.OPEN;
    long emptySince;
    int remaining=-1;
    boolean observedGone;
    CollectionRun(Fulfill f) { this.f=f; }
    void reset() {shelf=null;phase=Phase.OPEN;emptySince=0;observedGone=false;remaining=-1;}
    void resume() {
        if (box!=null) {box.resume();return;}
        if (phase==Phase.REFILL) emptySince=System.nanoTime();
        if (phase==Phase.MOVE && f.menu!=null && !refreshSupply())
            throw new IllegalStateException("供货物品不符 · "+shelf.node().p());
    }
    boolean lost() {
        f.resetAccess();
        if (box!=null) {f.delay=4;return true;}
        if (shelf==null) return false;
        if (phase==Phase.MOVE && remaining==0 && bulk()) {afterEmpty();return true;}
        if (phase==Phase.MOVE) phase=Phase.CHECK;
        f.delay=3;
        return true;
    }
    private boolean bulk() {return shelf.mode()==Mode.BULK && !shelf.cases();}
    // Hoppers and other players can change the shelf. Only verified transfers count toward the order.
    boolean refreshSupply() {
        if (shelf.mode()==Mode.BULK && !Freight.correctType(f,shelf)) return false;
        var items=Slots.container(f.menu);
        var counts=shelf.cases()?Slots.cases(items):Slots.supply(items,shelf.mode());
        if (counts.size()>1 || !counts.isEmpty() && !counts.containsKey(id)) return false;
        remaining=counts.getOrDefault(id,0);
        if (remaining>0) {emptySince=0;observedGone=false;}
        return true;
    }
    private void fail(String why) {
        String reason=why+" · "+shelf.node().p();
        f.blocked.put(id,reason);
        f.primaryFailure.put(f.product,Catalog.label(id)+" · "+reason);
        f.order.notes.add(Catalog.label(id)+" · "+reason);
        f.replan();
    }
    private void complete() {
        f.take.remove(id); reset();
        if (f.product.isEmpty()) f.replan(); else f.advance();
    }
    void emptyStored() {
        box=null;
        update(remaining,false);
        if (f.take.getOrDefault(id,0)>0 && shelf.cases()) reset();
        else if (f.take.getOrDefault(id,0)>0) phase=Phase.CHECK;
        else complete();
        f.checkpoint();
    }
    private void afterEmpty() {
        if (f.menu!=null) f.close();
        phase=Phase.REFILL;
        if (emptySince==0) emptySince=System.nanoTime();
        f.delay=2;
    }
    void update(int qty, boolean missing) {
        shelf=shelf.update(qty,missing);
        f.wh.set(shelf); f.db.save();
    }
    private void outage() {
        update(0,true);
        f.order.notes.add(Catalog.label(id)+" · 大宗未补盒 · "+shelf.node().p()+" · 重扫后恢复");
        if (f.take.getOrDefault(id,0)>0) fail("大宗未补盒");
        else complete();
    }
    private void refill() {
        var p=shelf.node().p();
        f.status="等待大宗补盒 · "+p;
        if (!f.level.hasChunkAt(p.pos())) {fail("换盒区块未加载");return;}
        long ms=(System.nanoTime()-emptySince)/1_000_000;
        boolean present=f.level.getBlockState(p.pos()).getBlock() instanceof ShulkerBoxBlock;
        if (!present) {
            observedGone=true;
            if (ms>=f.refillMillis) outage();
            return;
        }
        if (!observedGone && ms<Math.min(f.refillMillis,450)) return;
        phase=Phase.OPEN;
    }
    void run() {
        if (box!=null) {box.run();return;}
        if (shelf==null && f.take.isEmpty()) {f.advance();return;}
        if (shelf==null) {
            for (var entry:f.take.entrySet()) {
                var source=Freight.source(f,entry.getKey(),entry.getValue());
                if (source==null) {
                    f.pause("没有可用的散料货位 · "+Catalog.label(entry.getKey())+"，请检查大宗补盒位");return;
                }
                if (shelf==null || source.node().dist(f.mc.player.position())<shelf.node().dist(f.mc.player.position())) {
                    id=entry.getKey();shelf=source;
                }
            }
        }
        if (phase==Phase.REFILL) {refill();return;}
        f.status=(phase==Phase.CHECK?"核对货位 · ":"领取 · ")+Catalog.label(id)+" "+shelf.node().p();
        if (phase==Phase.OPEN || phase==Phase.CHECK) {
            var state=f.open(shelf.node(),shelf.mode());
            if (state==Task.Access.WAIT) return;
            if (state==Task.Access.FAILED) {
                if (phase==Phase.CHECK) {f.pause("已取货，复核失败 · "+f.error+" · "+shelf.node().p());return;}
                if (emptySince!=0 && !f.level.getBlockState(shelf.node().p().pos()).getBlock().equals(net.minecraft.world.level.block.Blocks.AIR)
                        && f.error.contains("未加载")) {fail(f.error);return;}
                if (emptySince!=0 && !(f.level.getBlockState(shelf.node().p().pos()).getBlock() instanceof ShulkerBoxBlock)) {
                    phase=Phase.REFILL;return;
                }
                if (shelf.cases()) {f.wh.warn(shelf.node(),f.error);f.db.save();reset();return;}
                fail(f.error);return;
            }
        }
        if (!refreshSupply()) {
            if (shelf.cases()) {f.wh.warn(shelf.node(),"满盒箱类型或货物变化");f.db.save();f.close();reset();return;}
            if (phase==Phase.MOVE) {f.pause("供货物品不符 · "+shelf.node().p());return;}
            f.wh.warn(shelf.node(),"供货物品不符"); f.db.save();fail("供货物品不符");return;
        }
        int left=f.take.getOrDefault(id,0);
        if (shelf.cases() && (remaining==0 || left<Freight.unit(id))) {
            update(remaining,false);f.close();
            if (left==0) complete(); else reset();
            return;
        }
        if (phase==Phase.CHECK && (left==0 || remaining==0 || f.extras.needsSpace())) {
            update(remaining,false);f.close();
            if (left>0) f.replan(); else complete();
            return;
        }
        if (phase!=Phase.MOVE) {
            if (bulk() && remaining==0) {
                if (emptySince==0) {fail("打开时为空盒，未确认取空");return;}
                f.close();
                if ((System.nanoTime()-emptySince)/1_000_000>=f.refillMillis) outage();
                else {f.delay=5;phase=Phase.REFILL;}
                return;
            }
            update(remaining,false);
            if (left==0) {f.close();complete();return;}
            if (remaining==0) {f.replan();return;}
            phase=Phase.MOVE;
        }
        if (bulk() && remaining==0) {afterEmpty();return;}
        if (left==0 || remaining==0 || f.extras.needsSpace()) {
            f.close(); phase=Phase.CHECK;
            return;
        }
        int boxed=-1;
        for (int i=0;i<f.menu.slots.size();i++) {
            var slot=f.menu.getSlot(i);
            if (slot.container instanceof net.minecraft.world.entity.player.Inventory || slot.getItem().isEmpty()) continue;
            ItemStack src=slot.getItem();
            if (shelf.cases()) {
                if (id.equals(Slots.fullCase(src))) {boxed=i;break;}
                continue;
            }
            if (!bulk() && Catalog.box(src)) {
                if (boxed<0 && Slots.counts(Slots.contents(src)).containsKey(id)) boxed=i;
                continue;
            }
            if (!Catalog.id(src).equals(id)) {fail("货位物品变化");return;}
            int dest=f.cargo.destination(f.menu,src,1);
            if (dest<0) {f.pause("领取 "+Catalog.label(id)+" 时背包周转空间不足");return;}
            int n=Math.min(left,Math.min(src.getCount(),Slots.capacity(f.menu.getSlot(dest),src)));
            f.cargo.move(f.mc,f.menu,i,dest,n,false);
            remaining-=n; add(f.take,id,-n);add(f.order.obtained,id,n);
            if (remaining==0 && bulk()) emptySince=System.nanoTime();
            f.delay=2;
            return;
        }
        if (boxed>=0) {
            if (!f.ready.isEmpty() && f.cargo.free()<3) {
                f.replan();f.deliverReady();return;
            }
            box=new BoxRun(this,boxed);f.checkpoint();return;
        }
        f.pause("槽位发生变化，请复核 "+shelf.node().p());
    }
}
