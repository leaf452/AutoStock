package com.yg.autostock;

import java.util.*;
import java.nio.file.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Rules.*;
import static com.yg.autostock.Planner.*;

/** Each branch is driven by one client tick. No sleeps on the render thread. */
final class Fulfill extends Task {
    enum Stage { PLAN, FREIGHT, STATION, TAKE, CRAFT, ANVIL, STASH, RETRIEVE, LOAD, EJECT, PICKUP, STORE, VERIFY }
    Stage stage=Stage.PLAN;
    final Order order;
    final Cargo cargo;
    final Catalog.Book book;
    final Map<String,Preference> pref;
    final Set<String> noCraft;
    final Map<String,String> blocked=new LinkedHashMap<>();
    final Map<String,String> primaryFailure=new LinkedHashMap<>();
    final Set<String> disabled=new HashSet<>();
    final Set<P> failedStations=new HashSet<>();
    final Map<String,Integer> ready=new LinkedHashMap<>();
    final Shipping ship;
    final Freight freight;
    final StationRun line;
    final CollectionRun fetch;
    final Workshop workshop;
    final AnvilRun anvil;
    final Surplus surplus;
    final ExtraDrops extras;
    boolean craftedBatch;
    private boolean rescanRequested;
    private List<ItemStack> observedBag=List.of();
    private int stableBag;
    final int refillMillis;
    final Map<String,Integer> take=new LinkedHashMap<>();
    final Deque<Make> make=new ArrayDeque<>();
    String product="";
    int amount;
    boolean closing;
    private Map<String,Integer> lastLoose=Map.of();
    final Path reportPath;

    Fulfill(Minecraft mc,Data data,Ticket ticket,String source,Catalog.Book book) {
        super(mc,data);
        if (ticket.lines().isEmpty()) throw new IllegalArgumentException("没有需要备货的物品");
        if ((wh.machines.isEmpty() && !wh.station.complete()) || wh.areas.stream().noneMatch(a->a.mode()==Mode.STORE))
            throw new IllegalArgumentException("请登记储存区，并设置手动打包机或完整合成站");
        if (mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty())
            throw new IllegalArgumentException("请先关闭容器并清空光标");
        cargo=new Cargo(mc.player.getInventory());
        cargo.named=ticket.lines().keySet().stream().filter(k->k.indexOf('|')>=0).collect(java.util.stream.Collectors.toSet());
        if (cargo.free()<2) throw new IllegalArgumentException("请至少留出一个周转格和一个捡盒空位");
        order=new Order(ticket,source);
        reportPath=db.folder.resolve("reports").resolve(order.stamp+".txt");
        this.book=book;
        pref=Choices.effective(book,db.cfg.choices);
        noCraft=Set.copyOf(db.cfg.noCraft);
        refillMillis=Math.max(100,db.cfg.refillMillis);
        ship=new Shipping(this);
        freight=new Freight(this);
        line=new StationRun(this);
        fetch=new CollectionRun(this);
        workshop=new Workshop(this);
        anvil=new AnvilRun(this);
        surplus=new Surplus(this);
        extras=new ExtraDrops(this);
        checkpoint();
    }
    @Override String info() {return status+" · 待入库 "+order.toStore();}
    @Override boolean beforeStep() {return rescanRequested || extras.beforeStep();}
    @Override boolean canEatNow() {
        return !rescanRequested && fetch.box==null && cargo.boxSlot<0 && (stage==Stage.PLAN ||
                stage==Stage.TAKE && fetch.phase==CollectionRun.Phase.OPEN ||
                stage==Stage.LOAD || stage==Stage.CRAFT && !workshop.confirming());
    }
    @Override void beforeMeal() {cargo.check();}
    private boolean retrieving() {return fetch.box!=null && fetch.box.phase==BoxRun.Phase.PICKUP;}
    @Override void pause(String why) {
        if (fetch.box!=null) fetch.box.stop();
        super.pause(why);
    }
    @Override void stopWorld() {
        if (fetch.box!=null) fetch.box.stop();
        super.stopWorld();
    }
    @Override void checkpoint() {
        try { lastLoose=cargo.loose(); } catch (RuntimeException ignored) { }
        String text=order.report(finished ? status : paused ? "暂停 · "+reason : "进行中",lastLoose,
                status+" "+position()+" "+ship.location()+" "+(fetch.box==null?"":fetch.box.location())+" "+db.dimension+
                surplus.location()+line.location());
        AutoStock.result=text;
        Data.text(reportPath,text);
        Data.text(db.folder.resolve("last-order.txt"),text);
    }
    @Override void onEnd() {
        checkpoint(); db.save();
        if (order.toStore()>0 && !order.issues.isEmpty() && mc.player!=null && mc.level==level) {
            var first=order.issues.entrySet().iterator().next();
            AutoStock.say("§e"+Catalog.label(first.getKey())+" · "+first.getValue());
            if (mc.gui.screen()==null && mc.player.containerMenu==mc.player.inventoryMenu)
                mc.gui.setScreen(new Readout(new Dashboard(),"备货未完成  /  "+order.summary(),AutoStock.result));
        }
    }
    @Override void onResume() {
        if (rescanRequested) return;
        line.resume();
        if (extras.running()) {cargo.check();extras.resume();return;}
        if (stage==Stage.ANVIL) {anvil.resume();return;}
        if (stage==Stage.CRAFT) workshop.resume();
        else if (stage!=Stage.PICKUP && !retrieving()) cargo.check();
        if (stage==Stage.LOAD || stage==Stage.VERIFY || stage==Stage.STORE) ship.check();
        if (stage==Stage.STASH || stage==Stage.RETRIEVE) surplus.resume();
        ship.resume(); fetch.resume();
    }
    void forceResume() {
        if (!paused || finished || mc.level!=level || mc.player==null || !mc.player.isAlive() || mc.player.isSpectator())
            throw new IllegalStateException("当前没有可复点的暂停任务");
        var active=mc.player.containerMenu;
        if (!active.getCarried().isEmpty()) throw new IllegalStateException("请先清空光标，避免物品掉落");
        if (active!=mc.player.inventoryMenu && !ownsScreen()) throw new IllegalStateException("请先关闭其他容器");
        if (line.active() || freight.busy()) {
            // An outstanding input or pulse is bound to a physical box. Keep its exact receipt.
            cargo.check();
            resume();return;
        }
        if (meal.active()) {
            rescanRequested=true;resume();return;
        }
        if (active!=mc.player.inventoryMenu) mc.player.closeContainer();
        resetAccess();stableBag=0;observedBag=List.of();
        walk.beginTask();
        rescanRequested=true;paused=false;reason="";
        delay=6;status="等待背包同步";
    }
    private void rescan() {
        var live=cargo.inventory();
        if (!Slots.sameStacks(observedBag,live)) {
            observedBag=live.stream().map(ItemStack::copy).toList();
            stableBag=0;return;
        }
        if (++stableBag<4) return;
        Map<String,Integer> claim=new LinkedHashMap<>();
        for (String id:order.ticket.lines().keySet()) {
            int need=order.need(id,Map.of());
            if (need>0) {
                claim.put(id,need);
                if (cargo.named.contains(id)) claim.merge(ContainerList.base(id),need,Math::max);
            }
        }
        take.forEach((k,n)->claim.merge(k,n,Math::max));
        for (var step:make) {
            step.totals().forEach((k,n)->claim.merge(k,n,Math::max));
            claim.merge(step.recipe().result(),step.times()*step.recipe().yield(),Math::max);
        }
        extras.rescan();
        ship.rescan();
        cargo.rescan(claim);
        var available=cargo.loose();
        ready.clear();
        for (var e:available.entrySet()) if (order.ticket.lines().containsKey(e.getKey())) {
            int n=Math.min(e.getValue(),order.need(e.getKey(),Map.of()));
            if (n>0) ready.put(e.getKey(),n);
        }
        order.issues.clear();blocked.clear();primaryFailure.clear();failedStations.clear();
        order.notes.add("强行继续 · 背包复点 "+Order.describe(available)+" · 已入库 "+Order.describe(order.stored)+
                " · 暂存 "+Order.describe(order.staged)+" · 已装盒 "+Order.describe(order.boxed));
        status="背包复点完成 · 重新计算缺口";
        rescanRequested=false;observedBag=List.of();closing=false;
        surplus.resume();
        surplus.cancelReuse();
        if (fetch.box==null && anvil.afterRescan()) {checkpoint();return;}
        if (fetch.box!=null) {
            // Return the borrowed physical box first. Never abandon it at the work site.
            take.clear();make.clear();product="";amount=0;craftedBatch=false;
            fetch.box.resume();checkpoint();return;
        }
        if (stage==Stage.STASH || stage==Stage.RETRIEVE || stage==Stage.PICKUP ||
                stage==Stage.STORE || stage==Stage.VERIFY || stage==Stage.EJECT) {
            checkpoint();return;
        }
        if (stage==Stage.TAKE && fetch.shelf!=null && fetch.remaining>=0) fetch.update(fetch.remaining,false);
        craftedBatch=false;
        replan();
    }
    @Override boolean lostMenu() {
        if (extras.running()) {resetAccess();delay=4;return true;}
        if (stage==Stage.ANVIL) {
            if (anvil.detached()) return true;
            resetAccess();stableBag=0;observedBag=List.of();rescanRequested=true;delay=6;return true;
        }
        if (stage==Stage.TAKE && fetch.lost()) return true;
        if (stage==Stage.FREIGHT || stage==Stage.STATION) {resetAccess();delay=4;return true;}
        if (stage==Stage.CRAFT) return workshop.detached();
        if (stage==Stage.LOAD || stage==Stage.STORE || stage==Stage.VERIFY || stage==Stage.STASH || stage==Stage.RETRIEVE) {
            resetAccess(); delay=3; return true;
        }
        return false;
    }
    @Override void step() {
        if (rescanRequested) {rescan();return;}
        if (stage!=Stage.CRAFT && stage!=Stage.PICKUP && !retrieving()) cargo.check();
        switch(stage) {
            case PLAN -> plan();
            case FREIGHT -> freight.run();
            case STATION -> line.run();
            case TAKE -> fetch.run();
            case CRAFT -> workshop.run();
            case ANVIL -> anvil.run();
            case STASH, RETRIEVE -> surplus.run();
            case LOAD -> {
                if (!line.active() && wh.machines.isEmpty()) line.packing();
                else if (!line.active() || line.positioned()) ship.load();
            }
            case EJECT -> ship.eject();
            case PICKUP -> ship.pickup();
            case STORE, VERIFY -> ship.store();
        }
    }
    List<P> stations(Tool tool) {
        var normal=(tool==Tool.TABLE?wh.tables:wh.cutters).stream().filter(p->!failedStations.contains(p))
                .sorted(Comparator.comparingDouble(p->p.dist(mc.player.position()))).toList();
        P at=tool==Tool.TABLE?wh.station.table:wh.station.cutter;
        if (line.active() || normal.isEmpty() && wh.station.complete() && !failedStations.contains(at)) return List.of(at);
        return normal;
    }
    @Override P fixedStand(Node n) {
        return line.active() && wh.station.contains(n) ? wh.station.stand : null;
    }
    Planner planner(Map<String,Integer> spare) {
        return planner(spare,false);
    }
    Planner planner(Map<String,Integer> spare,boolean cases) {
        var tools=EnumSet.noneOf(Tool.class);
        for (var tool : Tool.values()) if (!stations(tool).isEmpty()) tools.add(tool);
        Map<String,Source> map=new LinkedHashMap<>();
        for (var s:wh.shelves.values()) {
            if (s.cases() || s.item().isEmpty() || wh.excluded(s.node())) continue;
            String reason=s.missing()?"大宗未补盒":s.warning();
            if (!reason.isEmpty()) reason+=" · "+s.node().p();
            map.put(s.item(),new Source(s.quantity(),s.mode()==Mode.BULK,blocked.getOrDefault(s.item(),reason)));
        }
        if (cases) for (var s:wh.shelves.values()) {
            if (!s.cases() || s.quantity()<=0 || s.missing() || !s.warning().isBlank() || wh.excluded(s.node())) continue;
            var current=map.get(s.item());
            if (current==null || !current.blocked().isEmpty()) map.put(s.item(),new Source(s.quantity(),false,""));
            else if (!current.bulk()) map.put(s.item(),new Source(
                    (int)Math.min(Integer.MAX_VALUE,(long)current.count()+s.quantity()),false,""));
        }
        spare.forEach((id,n)->{
            var shelf=map.get(id);
            if (shelf==null || !shelf.blocked().isEmpty()) map.put(id,new Source(n,false,""));
            else if (!shelf.bulk()) map.put(id,new Source(Math.addExact(shelf.count(),n),false,""));
        });
        return new Planner(book.recipes,tools,map,pref,disabled,noCraft);
    }
    Map<String,Integer> unreserved() {
        var available=cargo.loose();
        ready.forEach((k,n)->add(available,k,-n));
        return available;
    }
    void replan() {
        if (line.active()) {line.interrupted();return;}
        anvil.reset();
        if (menu!=null) close(); else resetAccess();
        take.clear(); make.clear(); fetch.reset(); workshop.reset();
        stage=Stage.PLAN; product=""; amount=0;
        checkpoint();
    }
    void deliverReady() {
        if (ship.hasRoomForCargo()) stage=Stage.LOAD;
        else if (ship.loaded()) stage=Stage.EJECT;
        else pause("余料无法装入当前盒，请检查物品");
    }
    private void plan() {
        status="核对库存与配方";
        if (anvil.repair()) return;
        if (!ready.isEmpty() && (closing || !ship.hasRoomForCargo() || surplus.stacks()>=27)) {
            deliverReady();return;
        }
        if (ready.isEmpty() && surplus.flush(false)) return;
        var available=unreserved();
        var spare=surplus.available();
        var planner=planner(spare);
        var space=new BatchSpace(cargo.inventory(),cargo.original,cargo.hand);
        boolean pending=false;
        for (String item:order.ticket.lines().keySet()) {
            if (order.issues.containsKey(item)) continue;
            int need=order.need(item,ready);
            if (need==0) continue;
            var icon=Catalog.stack(item);
            if (icon.isEmpty() || !icon.getItem().canFitInsideContainerItems()) {
                order.issues.put(item,"该物品无法装入潜影盒");continue;
            }
            pending=true;
            boolean plain=item.equals(ContainerList.base(item));
            boolean craftTarget=Preview.CUSTOM.equals(order.source) && plain;
            int unit=27*icon.getMaxStackSize();
            boolean whole=plain && !craftTarget && need>=unit && !wh.cases(item).isEmpty();
            boolean station=plain && wh.station.complete() && (line.continuing(item) || StationPlan.large(need,unit,
                    craftTarget?0:planner.usable(item),available.getOrDefault(item,0)));
            if (whole || station) {
                if (!ready.isEmpty()) {deliverReady();return;}
                if (ship.loaded()) {stage=Stage.EJECT;return;}
                if (whole) {freight.direct(item,need);return;}
                if (!craftTarget && planner.usable(item)>0) need=Math.min(need,planner.usable(item));
                else if (line.start(item,need,available)) return;
            }
            if (ship.roomFor(icon)==0) continue;
            if (!ready.isEmpty()) {
                // Retain finished goods in the bag while planning another independent item.
                // A rename can split a stack and needs its own anvil/XP working space.
                if (cargo.named.contains(item)) continue;
                need=Math.min(need,ship.roomAfterReady(item,icon));
                if (need<=0) continue;
            }
            String raw=ContainerList.base(item);
            if (!raw.equals(item)) {
                if (available.getOrDefault(item,0)>0) {
                    add(ready,item,Math.min(need,available.get(item)));return;
                }
                if (!anvil.preflight(item)) {
                    if (stage!=Stage.PLAN) return;
                    continue;
                }
                need=Math.min(need,icon.getMaxStackSize());
            }
            Batch b=space.largest(planner,raw,need,available,craftTarget);
            if (b==null) {
                if (!ready.isEmpty()) continue;
                if (ship.loaded()) { stage=Stage.EJECT; return; }
                pause("背包周转空间不足 · "+Catalog.label(item)+"，请检查背包");return;
            }
            if (b.produced()==0) {
                String msg=b.issue().isBlank()?"没有可用库存或材料":b.issue();
                if (msg.contains("不合成列表")) {
                    int separator=msg.indexOf(" · ");
                    if (separator>0) msg=Catalog.label(msg.substring(0,separator))+msg.substring(separator);
                }
                if (msg.contains("没有可用工作站")) {
                    boolean needsTable=book.recipes.getOrDefault(raw,List.of()).stream().anyMatch(r->r.tool()==Tool.TABLE);
                    if (needsTable && wh.tables.isEmpty()) msg="缺少工作台 · 在首页选「工作台」后右键登记";
                    else if (!needsTable && wh.cutters.isEmpty()) msg="缺少切石机 · 在首页选「切石机」后右键登记";
                }
                msg=primaryFailure.getOrDefault(item,msg);
                order.issues.put(item,msg); pending=false;
                status=Catalog.label(item)+" · "+msg;
                continue;
            }
            if (surplus.reuse(b.take(),spare)) return;
            product=item; amount=b.produced(); take.putAll(b.take()); make.addAll(b.make());
            craftedBatch=!make.isEmpty();
            advance();return;
        }
        if (!ready.isEmpty()) {deliverReady();return;}
        // No as-yet unallocated target fits. Collect remaining task materials only at the end.
        pending=order.ticket.lines().keySet().stream().anyMatch(k->!order.issues.containsKey(k) && order.need(k,ready)>0);
        if (!pending) {
            closing=true;
            ready.clear(); ready.putAll(cargo.loose());
            if (!ready.isEmpty() && ship.hasRoomForCargo()) {stage=Stage.LOAD;return;}
            if (surplus.flush(true)) return;
        }
        if (ship.loaded()) {stage=Stage.EJECT;return;}
        if (!ready.isEmpty()) {pause("余料无法装入当前盒，请检查物品");return;}
        if (pending) {pause("当前没有可用的装盒空间");return;}
        finish(order.summary());
    }
    void advance() {
        if (!take.isEmpty()) {stage=Stage.TAKE; return;}
        if (line.active() && line.afterWithdrawal()) return;
        if (!make.isEmpty()) {stage=Stage.CRAFT; return;}
        if (anvil.taken()) return;
        if (cargo.named.contains(product) && unreserved().getOrDefault(product,0)<amount) {
            if (unreserved().getOrDefault(ContainerList.base(product),0)+unreserved().getOrDefault(product,0)<amount) {
                pause("待改名物品数量不符 · "+Catalog.label(product));return;
            }
            anvil.start();return;
        }
        if (unreserved().getOrDefault(product,0)<amount) {
            pause("成品核对失败 · "+Catalog.label(product)); return;
        }
        add(ready,product,amount);
        product=""; amount=0;
        if (line.active()) {line.includeRemainder();craftedBatch=false;stage=Stage.LOAD;checkpoint();return;}
        stage=Stage.PLAN;
        if (craftedBatch && !unreserved().isEmpty()) surplus.stash();
        craftedBatch=false;
        checkpoint();
    }
}
