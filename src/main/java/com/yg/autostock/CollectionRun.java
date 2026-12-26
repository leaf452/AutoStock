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
    boolean observedGone,inspecting;
    private final ServuxQuery remote;
    private boolean querying,queried;
    private Map<String,Integer> observed=Map.of();
    CollectionRun(Fulfill f) { this.f=f;remote=f.db.cfg.servuxQuery?new ServuxQuery(f.level):null; }
    void cancelQuery() {
        if (remote!=null) remote.clear();
        querying=false;
    }
    void reset() {
        cancelQuery();queried=false;observed=Map.of();
        shelf=null;phase=Phase.OPEN;emptySince=0;observedGone=false;remaining=-1;inspecting=false;
    }
    void inspect(Shelf source) {
        reset();shelf=source;id=shelf.item();inspecting=true;
    }
    void resume() {
        if (box!=null) {box.resume();return;}
        if (emptySince!=0) emptySince=System.nanoTime();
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
    // Loose withdrawals never borrow a bulk case, even for 27 stacks or more.
    static Shelf looseSource(Warehouse wh,String id,boolean station) {
        var s=wh.byItem(id);
        if (s==null || s.cases() || wh.excluded(s.node())) return null;
        return station || !s.missing() && s.warning().isEmpty()?s:null;
    }
    private boolean bulk() {return shelf.mode()==Mode.BULK;}
    boolean mixed() {return !bulk() && f.db.cfg.mixedStorage;}
    // Only data returned after this request can substitute for a physical recheck.
    // Actual transfers always use a synchronized menu, even if the query reported enough.
    private boolean query() {
        if (remote==null || bulk() || queried || phase!=Phase.OPEN || !f.betweenMenus() ||
                f.checked.contains(shelf.node().p())) return false;
        if (!querying) {
            if (!f.wh.ordinary(shelf.node()) || !remote.offer(shelf.node())) {queried=true;return false;}
            querying=true;
        }
        f.status="Servux 核对 · "+Catalog.label(id)+" · "+shelf.node().p();
        remote.tick();
        var result=remote.poll();
        if (result==null) return true;
        querying=false;queried=true;
        if (!result.node().equals(shelf.node()) || result.stacks()==null ||
                !readCounts(Slots.supply(result.stacks(),Mode.NORMAL))) return false;
        update(remaining,false);
        if (inspecting) {
            f.order.notes.add("Servux 复查货位 · "+Catalog.label(id)+" × "+remaining+" · "+shelf.node().p());
            f.replan();return true;
        }
        if (remaining==0) {nextSource();return true;}
        return false;
    }
    // Hoppers and other players can change the shelf. Only verified transfers count toward the order.
    boolean refreshSupply() {
        if (shelf.cases() || bulk() && !Freight.correctType(f,shelf)) return false;
        return readCounts(Slots.supply(Slots.container(f.menu),shelf.mode()));
    }
    private boolean readCounts(Map<String,Integer> counts) {
        if (!mixed() && (counts.size()>1 || !counts.isEmpty() && !counts.containsKey(id))) return false;
        observed=counts;
        remaining=counts.getOrDefault(id,0);
        if (remaining>0) {emptySince=0;observedGone=false;}
        return true;
    }
    private void fail(String why) {
        f.checked.add(shelf.node().p());
        String reason=why+" · "+shelf.node().p();
        f.failedSources.put(shelf.node().p(),why);
        f.primaryFailure.put(f.product,Catalog.label(id)+" · "+reason);
        f.order.notes.add(Catalog.label(id)+" · "+reason);
        if (inspecting) f.replan();
        else nextSource();
    }
    private void nextSource() {
        if (f.menu!=null) f.close(); else f.resetAccess();
        if (f.looseSource(id,false)!=null || f.looseSource(id,true)!=null) {
            reset();
        } else f.replan();
    }
    private void complete() {
        f.take.remove(id); reset();
        if (f.product.isEmpty()) f.replan(); else f.advance();
    }
    void emptyStored() {
        if (mixed()) {
            // The original snapshot includes every material in the borrowed box.
            var rest=new LinkedHashMap<>(observed);
            Slots.counts(Slots.contents(box.kind)).forEach((key,n)->add(rest,key,-n));
            observed=rest;
        }
        box=null;
        update(remaining,false);
        if (f.take.getOrDefault(id,0)>0) phase=Phase.CHECK;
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
        f.checked.add(shelf.node().p());
        shelf=shelf.update(qty,missing);
        if (mixed()) f.wh.observe(shelf.node(),observed);
        else f.wh.set(shelf);
        f.db.save();
    }
    private void outage() {
        update(0,true);
        if (inspecting || f.take.getOrDefault(id,0)>0) fail("大宗未补盒");
        else {
            f.order.notes.add(Catalog.label(id)+" · 大宗未补盒 · "+shelf.node().p());
            complete();
        }
    }
    private void refill() {
        var p=shelf.node().p();
        f.status="等待大宗补盒 · "+p;
        if (!f.level.hasChunkAt(p.pos())) {fail("换盒区块未加载");return;}
        long ms=(System.nanoTime()-emptySince)/1_000_000;
        boolean present=f.level.getBlockState(p.pos()).getBlock() instanceof ShulkerBoxBlock;
        if (!present) {
            observedGone=true;
            if (ms>=f.db.cfg.refillMillis) outage();
            return;
        }
        if (!observedGone && ms<Math.min(f.db.cfg.refillMillis,450)) return;
        phase=Phase.OPEN;
    }
    void run() {
        if (box!=null) {box.run();return;}
        if (shelf==null && f.take.isEmpty()) {f.advance();return;}
        if (shelf==null) {
            for (var key:f.take.keySet()) {
                var source=f.looseSource(key,false);
                if (source==null) source=f.looseSource(key,true);
                if (source==null) {
                    f.primaryFailure.put(f.product,Catalog.label(key)+" · 已核对全部关联货位，仍缺 "+f.take.get(key)+" 个");
                    f.replan();return;
                }
                if (shelf==null || !f.db.cfg.smartRoute &&
                        source.node().dist(f.mc.player.position())<shelf.node().dist(f.mc.player.position())) {
                    id=key;shelf=source;
                }
            }
        }
        if (phase==Phase.REFILL) {refill();return;}
        if (query()) return;
        f.status=(inspecting || phase==Phase.CHECK?"核对货位 · ":"领取 · ")+Catalog.label(id)+" "+shelf.node().p();
        if (phase==Phase.OPEN || phase==Phase.CHECK) {
            var pos=shelf.node().p().pos();
            if (bulk() && f.betweenMenus() && f.level.hasChunkAt(pos) && f.level.getBlockState(pos).isAir()) {
                afterEmpty();return;
            }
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
        }
        if (!refreshSupply()) {
            if (phase==Phase.MOVE) {f.pause("供货物品不符 · "+shelf.node().p());return;}
            f.wh.warn(shelf.node(),"供货物品不符"); f.db.save();fail("供货物品不符");return;
        }
        int left=f.take.getOrDefault(id,0);
        if (bulk() && remaining==0 && phase!=Phase.MOVE) {
            if (emptySince==0) {afterEmpty();return;}
            f.close();
            if ((System.nanoTime()-emptySince)/1_000_000>=f.db.cfg.refillMillis) outage();
            else {f.delay=5;phase=Phase.REFILL;}
            return;
        }
        if (inspecting) {
            update(remaining,false);
            f.order.notes.add("复查货位 · "+Catalog.label(id)+" × "+remaining+" · "+shelf.node().p());
            f.replan();return;
        }
        if (phase==Phase.CHECK && (left==0 || remaining==0 || f.extras.needsSpace())) {
            update(remaining,false);f.close();
            if (left==0) complete();
            else if (remaining==0) nextSource();
            else f.replan();
            return;
        }
        if (phase!=Phase.MOVE) {
            update(remaining,false);
            if (left==0) {f.close();complete();return;}
            if (remaining==0) {nextSource();return;}
            phase=Phase.MOVE;
        }
        if (bulk() && remaining==0) {afterEmpty();return;}
        if (mixed() && (left==0 || remaining==0) && !f.extras.needsSpace() && takeOther()) return;
        if (left==0 || remaining==0 || f.extras.needsSpace()) {
            f.close(); phase=Phase.CHECK;
            return;
        }
        int boxed=-1;
        for (int i=0;i<f.menu.slots.size();i++) {
            var slot=f.menu.getSlot(i);
            if (slot.container instanceof net.minecraft.world.entity.player.Inventory || slot.getItem().isEmpty()) continue;
            ItemStack src=slot.getItem();
            if (BoxRun.canBorrow(shelf) && Catalog.box(src)) {
                if (boxed<0 && Slots.counts(Slots.contents(src)).containsKey(id)) boxed=i;
                continue;
            }
            if (!Catalog.id(src).equals(id)) {
                if (mixed()) continue;
                fail("货位物品变化");return;
            }
            int dest=f.cargo.destination(f.menu,src,1);
            if (dest<0) {f.pause("领取 "+Catalog.label(id)+" 时背包周转空间不足");return;}
            int n=Math.min(left,Math.min(src.getCount(),Slots.capacity(f.menu.getSlot(dest),src)));
            f.cargo.move(f.mc,f.menu,i,dest,n,false);
            received(id,n);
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
    // Other inputs of this same batch are already reserved by the planner. Direct projection
    // lines may also share a stop, without taking stock reserved for crafting, names or cases.
    int alsoWanted(ItemStack stack) {
        if (!mixed() || stack.isEmpty() || Catalog.box(stack)) return 0;
        String key=Catalog.id(stack);
        if (key.equals(id) || f.hasBulkPriority(key) || f.blocked.containsKey(key)) return 0;
        if (f.take.containsKey(key)) return f.take.get(key);
        if (!f.make.isEmpty() || f.line.active() || !f.product.equals(id) || !f.cargo.named.isEmpty() ||
                Preview.CUSTOM.equals(f.order.source) || Preview.RENAME.equals(f.order.source) ||
                !f.order.ticket.lines().containsKey(key) || f.order.issues.containsKey(key) ||
                !stack.getItem().canFitInsideContainerItems()) return 0;
        // Do not claim a slot that the remaining part of this withdrawal needs.
        int reserve=2;
        for (var entry:f.take.entrySet()) reserve+=Math.ceilDiv(entry.getValue(),Catalog.size(entry.getKey()));
        if (f.cargo.free()<=reserve) return 0;
        int need=f.order.need(key,f.ready)-f.unreserved().getOrDefault(key,0);
        if (need<=0 || need>=Freight.unit(key) && !f.caseSources(key).isEmpty()) return 0;
        return Math.min(need,f.ship.roomAfterReady(key,stack));
    }
    void received(String key,int n) {
        if (f.take.containsKey(key)) add(f.take,key,-n);
        else add(f.ready,key,n);
        add(f.order.obtained,key,n);
        if (key.equals(id)) remaining-=n;
    }
    private boolean takeOther() {
        for (int i=0;i<f.menu.slots.size();i++) {
            var slot=f.menu.getSlot(i);
            if (slot.container instanceof net.minecraft.world.entity.player.Inventory) continue;
            ItemStack src=slot.getItem();
            int wanted=alsoWanted(src);
            if (wanted==0 || !slot.mayPickup(f.mc.player)) continue;
            int dest=f.cargo.destination(f.menu,src,1);
            if (dest<0) continue;
            String key=Catalog.id(src);
            int n=Math.min(wanted,Math.min(src.getCount(),Slots.capacity(f.menu.getSlot(dest),src)));
            f.cargo.move(f.mc,f.menu,i,dest,n,false);
            received(key,n);f.delay=2;return true;
        }
        return false;
    }
}
