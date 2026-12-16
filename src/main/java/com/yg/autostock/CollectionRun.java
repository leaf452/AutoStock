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
    int expected=-1;
    boolean observedGone;
    CollectionRun(Fulfill f) { this.f=f; }
    void reset() {shelf=null;phase=Phase.OPEN;emptySince=0;observedGone=false;expected=-1;}
    void resume() {
        if (box!=null) {box.resume();return;}
        if (phase==Phase.REFILL) emptySince=System.nanoTime();
        if (phase==Phase.MOVE && f.menu!=null && !consistent())
            throw new IllegalStateException("请核对供货容器 "+shelf.node().p());
    }
    boolean lost() {
        f.resetAccess();
        if (box!=null) {f.delay=4;return true;}
        if (shelf==null) return false;
        if (phase==Phase.MOVE && expected==0 && bulk()) {afterEmpty();return true;}
        if (phase==Phase.MOVE) phase=Phase.CHECK;
        f.delay=3;
        return true;
    }
    private boolean bulk() {return shelf.mode()==Mode.BULK;}
    boolean consistent() {
        var counts=Slots.supply(Slots.container(f.menu),shelf.mode());
        return counts.size()<=1 && (counts.isEmpty() || counts.containsKey(id)) && counts.getOrDefault(id,0)==expected;
    }
    private void fail(String why) {
        String reason=why+" · "+shelf.node().p();
        f.blocked.put(id,reason);
        f.primaryFailure.put(f.product,Catalog.label(id)+" · "+reason);
        f.order.notes.add(Catalog.label(id)+" · "+reason);
        f.replan();
    }
    private void complete() {
        f.take.remove(id); reset(); f.advance();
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
        if (shelf==null) {
            id=Collections.min(f.take.keySet(), Comparator.comparingDouble(k->f.wh.byItem(k).node().dist(f.mc.player.position())));
            shelf=f.wh.byItem(id);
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
                fail(f.error);return;
            }
            var counts=Slots.supply(Slots.container(f.menu),shelf.mode());
            if (counts.size()>1 || !counts.isEmpty() && !counts.containsKey(id)) {
                f.wh.warn(shelf.node(),"供货物品不符"); f.db.save();fail("供货物品不符");return;
            }
            int live=counts.getOrDefault(id,0);
            if (phase==Phase.CHECK) {
                if (live!=expected) {
                    f.order.notes.add("货位复核数量变化 · "+shelf.node().p()+" · 现有 "+live);
                    if (live>expected) { f.pause("取货后数量不符，请核对 "+shelf.node().p());return; }
                }
                update(live,false);f.close();
                if (f.take.getOrDefault(id,0)>0) f.replan(); else complete();
                return;
            }
            if (bulk() && live==0) {
                if (emptySince==0) {fail("打开时为空盒，未确认取空");return;}
                f.close();
                if ((System.nanoTime()-emptySince)/1_000_000>=f.refillMillis) outage();
                else {f.delay=5;phase=Phase.REFILL;}
                return;
            }
            update(live,false); expected=live;
            emptySince=0;observedGone=false;
            if (f.take.getOrDefault(id,0)==0) {f.close();complete();return;}
            if (live==0) {f.replan();return;}
            phase=Phase.MOVE;
        }
        if (!consistent()) {
            f.pause("供货容器在取料时发生变化 · "+shelf.node().p()); return;
        }
        int left=f.take.getOrDefault(id,0);
        if (bulk() && expected==0) {afterEmpty();return;}
        if (left==0 || expected==0) {
            f.close(); phase=Phase.CHECK;
            return;
        }
        int boxed=-1;
        for (int i=0;i<f.menu.slots.size();i++) {
            var slot=f.menu.getSlot(i);
            if (slot.container instanceof net.minecraft.world.entity.player.Inventory || slot.getItem().isEmpty()) continue;
            ItemStack src=slot.getItem();
            if (!bulk() && Catalog.box(src)) {
                if (boxed<0 && Slots.counts(Slots.contents(src)).containsKey(id)) boxed=i;
                continue;
            }
            if (!Catalog.id(src).equals(id)) {fail("货位物品变化");return;}
            int dest=f.cargo.destination(f.menu,src,1);
            if (dest<0) {f.pause("领取 "+Catalog.label(id)+" 时背包周转空间不足");return;}
            int n=Math.min(left,Math.min(src.getCount(),Slots.capacity(f.menu.getSlot(dest),src)));
            f.cargo.move(f.mc,f.menu,i,dest,n,false);
            expected-=n; add(f.take,id,-n);add(f.order.obtained,id,n);
            if (expected==0 && bulk()) emptySince=System.nanoTime();
            f.delay=2;
            return;
        }
        if (boxed>=0) {box=new BoxRun(this,boxed);f.checkpoint();return;}
        f.pause("槽位发生变化，请复核 "+shelf.node().p());
    }
}
