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
    private final Set<P> tried=new HashSet<>();
    private List<Shelf> sources=List.of();
    private long emptySince;
    private Shelf shelf;
    private boolean feeding,projectionCleared;
    Freight(Fulfill f) {this.f=f;}
    static int unit(String id) {return 27*Catalog.size(id);}
    static boolean correctType(Fulfill f,Shelf s) {
        var block=f.level.getBlockState(s.node().p().pos()).getBlock();
        return s.cases()?block instanceof ChestBlock:block instanceof ShulkerBoxBlock;
    }
    boolean busy() {return !carried.isEmpty() || f.stage==Stage.FREIGHT;}
    boolean collectingDirect() {return !feeding && f.stage==Stage.FREIGHT;}
    void skip() {
        carried.clear();
        resetRequest();
    }
    void skipSource() {
        // A failure at the next shelf does not invalidate cases already checked into the bag.
        if (!requested.isEmpty()) f.order.issues.put(requested.keySet().iterator().next(),"已跳过大宗满盒领取");
        resetRequest();
    }
    private void resetRequest() {
        requested.clear();shelf=null;sources=List.of();
        tried.clear();emptySince=0;feeding=false;
    }
    static Map<String,Integer> projectionCases(Order order,Map<String,Integer> ready,
                                               java.util.function.Predicate<String> registered) {
        var cases=new LinkedHashMap<String,Integer>();
        if (Preview.CUSTOM.equals(order.source) || Preview.RENAME.equals(order.source)) return cases;
        for (String id:order.ticket.lines().keySet()) {
            if (order.issues.containsKey(id) || !id.equals(ContainerList.base(id))) continue;
            int need=order.need(id,ready);
            if (need<27) continue;
            var icon=Catalog.stack(id);
            if (icon.isEmpty() || !icon.getItem().canFitInsideContainerItems()) continue;
            int count=need/(27*icon.getMaxStackSize());
            if (count>0 && registered.test(id)) cases.put(id,count);
        }
        return cases;
    }
    boolean startProjectionTrip() {
        if (projectionCleared) return false;
        // Recompute after each verified trip, including skips and partial deliveries.
        var cases=projectionCases(f.order,f.ready,id->!f.caseSources(id).isEmpty());
        if (cases.isEmpty()) {projectionCleared=true;return false;}
        request(cases,false);
        return true;
    }
    void direct(String id,int amount) {
        if (Preview.CUSTOM.equals(f.order.source) || !f.order.ticket.lines().containsKey(id) ||
                f.cargo.named.contains(id) || amount<unit(id) || amount>f.order.need(id,f.ready))
            throw new IllegalStateException("仅允许将本单所需的整盒现货直接交付");
        request(Map.of(id,amount/unit(id)),false);
    }
    void supply(Map<String,Integer> cases) {
        if (!f.line.active() || !f.wh.station.complete())
            throw new IllegalStateException("满盒原料只能投到已登记的合成站");
        request(cases,true);
    }
    private void request(Map<String,Integer> cases,boolean station) {
        if (!carried.isEmpty()) throw new IllegalStateException("仍有未交接的满盒");
        feeding=station;
        requested.clear();requested.putAll(cases);
        if (f.db.cfg.smartRoute && requested.size()>1) {
            var points=new LinkedHashMap<String,P>();
            for (String id:cases.keySet()) f.caseSources(id).stream()
                    .min(Comparator.comparingDouble(s->s.node().dist(f.mc.player.position())))
                    .ifPresent(s->points.put(id,s.node().p()));
            if (points.size()==cases.size()) {
                requested.clear();
                var goals=station?List.of(f.wh.station.stand):
                        f.wh.areas.stream().filter(a->a.mode()==Mode.STORE).map(Area::a).toList();
                for (String id:PickupRoute.order(points,P.of(f.mc.player.blockPosition()),goals))
                    requested.put(id,cases.get(id));
            }
        }
        shelf=null;sources=List.of();tried.clear();emptySince=0;f.stage=Stage.FREIGHT;
    }
    Map<Integer,String> load() {return Collections.unmodifiableMap(carried);}
    void handed(int inv) {
        if (carried.remove(inv)==null) throw new IllegalStateException("找不到本单满盒");
        f.cargo.sealed.clear(inv);
    }
    private void releaseShelf(String warning) {
        if (f.menu!=null) f.close();else f.resetAccess();
        tried.add(shelf.node().p());
        emptySince=0;
        if (!warning.isEmpty()) {
            f.wh.warn(shelf.node(),warning);
            f.order.notes.add("跳过满盒箱 · "+shelf.node().p()+" · "+warning);
        }
        shelf=null;
        f.db.save();
    }
    void resume() {if (emptySince!=0) emptySince=System.nanoTime();}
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
            // Keep this trip's bindings for a safe recheck after a pause.
            if (sources.isEmpty() || !sources.getFirst().item().equals(id)) {
                sources=f.caseSources(id);tried.clear();
            }
            shelf=sources.stream().filter(s->!tried.contains(s.node().p()))
                    .min(Comparator.comparingDouble(s->s.node().dist(f.mc.player.position()))).orElse(null);
            if (shelf==null) {
                tried.clear();
                f.pause("大宗满盒暂不可用 · "+Catalog.label(id)+" · 请检查供货后继续");return;
            }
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
        if (available==0) {
            if (emptySince==0) {
                emptySince=System.nanoTime();
                shelf=shelf.update(0,false);f.wh.set(shelf);
            }
            f.status="等待大宗箱补满盒 · "+Catalog.label(id)+" · "+shelf.node().p();
            if ((System.nanoTime()-emptySince)/1_000_000>=f.db.cfg.refillMillis) releaseShelf("");
            else f.delay=3;
            return;
        }
        emptySince=0;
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
            if (!requested.containsKey(id)) releaseShelf("");
            f.delay=Math.max(f.delay,3);f.checkpoint();return;
        }
        releaseShelf("找不到完整纯盒");
    }
    void deposited() {
        if (carried.isEmpty()) {f.stage=Stage.PLAN;return;}
        var entry=carried.entrySet().iterator().next();
        int i=entry.getKey();
        String id=entry.getValue();
        var box=f.cargo.inv.getItem(i);
        if (feeding || !id.equals(Slots.fullCase(box)) || f.order.transit.getOrDefault(id,0)<unit(id))
            throw new IllegalStateException("整盒直送 · 本单货物不符");
        handed(i);add(f.order.transit,id,-unit(id));
        f.ship.acceptCase(i);
    }
}
