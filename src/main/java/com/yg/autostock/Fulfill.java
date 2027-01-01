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
    final Set<P> checked=new HashSet<>();
    final Map<P,String> failedSources=new LinkedHashMap<>();
    final Set<String> disabled=new HashSet<>();
    final Set<P> failedStations=new HashSet<>();
    final Map<String,Integer> ready=new LinkedHashMap<>();
    private List<String> pickupOrder;
    Area countedArea;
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
    private boolean stoppedInStep;
    private enum Recovery { RECOUNT, AUXILIARY, BOX, DELIVERY, PACK, STATION, SURPLUS, ITEM }
    private Recovery recovery=Recovery.RECOUNT;
    private List<ItemStack> observedBag=List.of();
    private int stableBag;
    final Map<String,Integer> take=new LinkedHashMap<>();
    final Deque<Make> make=new ArrayDeque<>();
    String product="";
    int amount;
    boolean closing;
    private Map<String,Integer> lastLoose=Map.of();
    final Path reportPath;

    Fulfill(Minecraft mc,Data data,Ticket ticket,String source,Catalog.Book book) {
        super(mc,data);
        db.cfg.validateOptions();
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
    @Override void run() {
        if (paused || finished) return;
        // A manual pause with a populated crafting grid may only need a recount.
        // A failed operation must not be submitted again by force-resume.
        stoppedInStep=true;
        super.run();
        stoppedInStep=paused;
    }
    @Override boolean beforeStep() {
        if (fetch.box!=null) fetch.box.syncWear();
        return rescanRequested || extras.beforeStep();
    }
    @Override boolean canEatNow() {
        return !rescanRequested && fetch.box==null && cargo.boxSlot<0 && (stage==Stage.PLAN ||
                stage==Stage.TAKE && fetch.phase==CollectionRun.Phase.OPEN ||
                stage==Stage.LOAD || stage==Stage.CRAFT && !workshop.confirming());
    }
    @Override void beforeMeal() {cargo.check();}
    @Override boolean canRepairNow() {
        return !rescanRequested && (stage==Stage.FREIGHT || canEatNow() && (stage!=Stage.CRAFT || !workshop.busy()));
    }
    private boolean retrieving() {return fetch.box!=null && fetch.box.phase==BoxRun.Phase.PICKUP;}
    @Override void pause(String why) {
        fetch.cancelQuery();
        if (fetch.box!=null) fetch.box.stop();
        super.pause(why);
    }
    @Override void stopWorld() {
        fetch.cancelQuery();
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
        fetch.cancelQuery();
        if (fetch.box!=null) fetch.box.stop();
        checkpoint(); db.save();
        if (order.toStore()>0 && (!order.issues.isEmpty() || !order.skipped.isEmpty()) && mc.player!=null && mc.level==level) {
            if (!order.issues.isEmpty()) {
                var first=order.issues.entrySet().iterator().next();
                AutoStock.say("§e"+Catalog.label(first.getKey())+" · "+Order.reason(first.getValue()));
            }
            if (mc.gui.screen()==null && mc.player.containerMenu==mc.player.inventoryMenu)
                mc.gui.setScreen(new Readout(new Dashboard(),"备货未完成  /  "+order.summary(),AutoStock.result));
        }
    }
    @Override void onResume() {
        pickupOrder=null;
        if (rescanRequested) return;
        freight.resume();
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
        if (active!=mc.player.inventoryMenu) mc.player.closeContainer();
        if (!rescanRequested) {
            recovery=recovery();
            if (recovery!=Recovery.RECOUNT && !extras.running()) order.skipped.add(status+" · "+reason);
            if (boots.active()) boots.skip();
            else if (meal.active()) meal.skipMeal();
            else if (extras.running()) extras.skip();
        }
        resetAccess();stableBag=0;observedBag=List.of();
        walk.beginTask();
        rescanRequested=true;paused=false;reason="";
        delay=6;status="等待背包同步";
    }
    private Recovery recovery() {
        if (boots.active() || meal.active() || extras.running()) return Recovery.AUXILIARY;
        if (stage==Stage.STORE || stage==Stage.VERIFY || freight.collectingDirect()) return Recovery.DELIVERY;
        if (line.active() || freight.busy()) return Recovery.STATION;
        if (fetch.box!=null) return Recovery.BOX;
        if (stage==Stage.LOAD || stage==Stage.EJECT || stage==Stage.PICKUP ||
                stoppedInStep && stage==Stage.PLAN && !ready.isEmpty())
            return line.parked()?Recovery.STATION:Recovery.PACK;
        if (stage==Stage.STASH || stage==Stage.RETRIEVE) return Recovery.SURPLUS;
        if (stoppedInStep && !product.isEmpty()) return Recovery.ITEM;
        return Recovery.RECOUNT;
    }
    private void skipStep(Recovery action) {
        if (action==Recovery.SURPLUS) surplus.skip();
        if (fetch.box!=null && (action==Recovery.BOX || action==Recovery.STATION)) {
            var box=fetch.box;
            box.stop();
            order.skipped.add(box.location()+" · 请人工核对原料盒");
            cargo.inv.setSelectedSlot(box.oldHand);
            cargo.reservedHotbar=cargo.reservedStorage=-1;
            ship.skipStorage();
            fetch.box=null;
            if (take.getOrDefault(fetch.id,0)>0) blocked.put(fetch.id,"已跳过原料盒操作");
        }
        if (action==Recovery.STATION) {
            if (line.active() || line.parked()) line.skip();
            freight.skip();
            if (!order.transit.isEmpty()) order.skipGoods("在途整盒",order.transit);
            order.transit.clear();cargo.sealed.clear();
        }
        if (action==Recovery.DELIVERY) {
            if (freight.collectingDirect()) freight.skipSource();
            // Other parcels from the same trip may also have disappeared.
            // Keep only verified ones in the queue for the next deposit.
            for (int i=cargo.sealed.nextSetBit(0);i>=0;i=cargo.sealed.nextSetBit(i+1)) {
                if (ItemStack.matches(cargo.inv.getItem(i),cargo.expected[i])) continue;
                var goods=cargo.manifest(Slots.contents(cargo.expected[i]));
                if (line.active()) line.skipParcel(i);
                else freight.handed(i);
                goods.forEach((id,n)->add(order.transit,id,-n));
                order.skipGoods("背包第 "+(i+1)+" 格的在途盒有变化",goods);
            }
        }
        if (action==Recovery.PACK || action==Recovery.DELIVERY || action==Recovery.STATION) ship.skipBox();
        if (action==Recovery.ITEM && order.ticket.lines().containsKey(product))
            order.issues.put(product,"已跳过受阻步骤，未补发");
        if (action!=Recovery.RECOUNT && action!=Recovery.AUXILIARY) cargo.boxSlot=-1;
    }
    private void rescan() {
        var live=cargo.inventory();
        if (!Slots.sameStacks(observedBag,live)) {
            observedBag=live.stream().map(ItemStack::copy).toList();
            stableBag=0;return;
        }
        if (++stableBag<4) return;
        var action=recovery;
        if (action==Recovery.AUXILIARY) {
            // Maintenance and drop storage interrupt a different, still valid job.
            ship.rescan();
            cargo.rescan(Map.of());
            rescanRequested=false;observedBag=List.of();recovery=Recovery.RECOUNT;
            status="已跳过临时操作 · 继续备货";
            checkpoint();return;
        }
        skipStep(action);
        Map<String,Integer> claim=new LinkedHashMap<>();
        for (String id:order.ticket.lines().keySet()) {
            if (order.issues.containsKey(id)) continue;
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
        cargo.rescan(claim);
        if (action==Recovery.PACK && (stage==Stage.LOAD || stage==Stage.PLAN) || action==Recovery.STATION) {
            ready.forEach(cargo::retain);
            if (!ready.isEmpty()) order.skipGoods("跳过待装盒物品",ready);
        }
        if (action==Recovery.SURPLUS && stage==Stage.STASH) {
            cargo.loose().forEach((id,n)->cargo.retain(id,Math.max(0,n-ready.getOrDefault(id,0))));
        }
        var available=cargo.loose();
        ready.clear();
        for (var e:available.entrySet()) if (order.ticket.lines().containsKey(e.getKey())) {
            int n=Math.min(e.getValue(),order.need(e.getKey(),Map.of()));
            if (n>0) ready.put(e.getKey(),n);
        }
        order.notes.add("强行继续 · 背包复点 "+Order.describe(available)+" · 已入库 "+Order.describe(order.stored)+
                " · 暂存 "+Order.describe(order.staged)+" · 已装盒 "+Order.describe(order.boxed));
        status="背包复点完成 · 重新计算缺口";
        rescanRequested=false;observedBag=List.of();closing=false;recovery=Recovery.RECOUNT;
        surplus.resume();
        surplus.cancelReuse();
        if (action==Recovery.DELIVERY) {
            if (line.active()) {line.deposited();checkpoint();return;}
            if (freight.busy()) {freight.deposited();checkpoint();return;}
        }
        if (action==Recovery.RECOUNT && anvil.afterRescan()) {checkpoint();return;}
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
                pickupOrder=null;
                if (line.preparePacking()) ship.load();
            }
            case EJECT -> {if (line.preparePacking()) ship.eject();}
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
    // Materials already credited to the build cannot double as new supply.
    boolean counted(Shelf s) {return countedArea!=null && s.node().in(countedArea);}
    private boolean eligible(Shelf s) {
        return !counted(s) && !wh.excluded(s.node()) && wh.allowed(s,db.cfg.mixedStorage)
                && (s.mode()!=Mode.NORMAL || wh.ordinary(s.node()));
    }
    private boolean usable(Shelf s) {
        return !failedSources.containsKey(s.node().p()) && !s.missing() && s.warning().isEmpty() &&
                (s.mode()==Mode.BULK || s.quantity()>0);
    }
    // Rechecks include registered zeroes, but never probe a container unrelated to this material.
    Shelf looseSource(String id,boolean inspect) {
        if (blocked.containsKey(id)) return null;
        Shelf best=null;
        for (var s:wh.candidates(id)) {
            if (!eligible(s) || failedSources.containsKey(s.node().p())) continue;
            boolean visited=checked.contains(s.node().p());
            if (inspect?visited:!usable(s) && (visited || s.mode()!=Mode.BULK)) continue;
            if (s.mode()==Mode.BULK) return s;
            if (best==null || s.node().dist(mc.player.position())<best.node().dist(mc.player.position())) best=s;
        }
        return best;
    }
    boolean hasBulkPriority(String id) {
        var s=wh.bulkSource(id);
        return s!=null && eligible(s) && !failedSources.containsKey(s.node().p()) &&
                (usable(s) || !checked.contains(s.node().p()));
    }
    int verified(String id) {
        long n=0;
        for (var s:wh.candidates(id)) if (eligible(s) && checked.contains(s.node().p()) && usable(s)) {
            if (s.mode()==Mode.BULK) return Integer.MAX_VALUE;
            n+=s.quantity();
        }
        return (int)Math.min(Integer.MAX_VALUE,n);
    }
    private Source supply(String id,List<Shelf> shelves) {
        long total=0;
        boolean bound=false,bulk=false;
        String why="";
        for (var s:shelves) {
            if (!eligible(s)) continue;
            bound=true;
            if (s.mode()==Mode.BULK) bulk=true;
            if (!usable(s)) {
                var error=failedSources.getOrDefault(s.node().p(),s.missing()?"大宗未补盒":s.warning());
                if (!error.isBlank()) why=error+" · "+s.node().p();
                continue;
            }
            if (s.mode()==Mode.BULK) return new Source(s.quantity(),true,blocked.getOrDefault(id,""));
            total+=s.quantity();
        }
        if (!bound) return null;
        return new Source((int)Math.min(Integer.MAX_VALUE,total),bulk && total==0,
                blocked.getOrDefault(id,total>0?"":why));
    }
    List<Shelf> caseSources(String id) {
        return wh.registeredCases(id).stream().filter(s->!counted(s)).toList();
    }
    Planner planner(Map<String,Integer> spare) {
        return planner(spare,false);
    }
    Planner planner(Map<String,Integer> spare,boolean cases) {
        var tools=EnumSet.noneOf(Tool.class);
        for (var tool : Tool.values()) if (!stations(tool).isEmpty()) tools.add(tool);
        Map<String,Source> map=new LinkedHashMap<>();
        wh.sources().forEach((id,shelves)->{
            var source=supply(id,shelves);
            if (source!=null) map.put(id,source);
        });
        if (cases) for (var s:wh.shelves.values()) {
            if (s.cases() && s.mode()==Mode.BULK && !s.item().isBlank() && !wh.excluded(s.node()) && !counted(s))
                map.put(s.item(),new Source(s.quantity(),true,""));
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
    // Reopen only a registered source that actually blocked this recipe.
    // Replan after one visit so a newly viable alternative stops the search.
    boolean recheck(String item,Collection<String> materials) {
        for (String id:materials) {
            var source=looseSource(id,true);
            if (source==null || checked.contains(source.node().p()) || blocked.containsKey(id)) continue;
            product=item;
            fetch.inspect(source);
            stage=Stage.TAKE;
            return true;
        }
        return false;
    }
    void replan() {
        pickupOrder=null;
        if (line.active()) {line.interrupted();return;}
        anvil.reset();
        if (menu!=null) close(); else resetAccess();
        take.clear(); make.clear(); fetch.reset(); workshop.reset();
        stage=Stage.PLAN; product=""; amount=0;
        checkpoint();
    }
    void deliverReady() {
        if (ship.hasRoomForCargo()) {
            if (!ship.loaded() && !line.active() && (wh.machines.isEmpty() || shareStationBox())) line.beginPacking();
            else stage=Stage.LOAD;
        }
        else if (ship.loaded()) stage=Stage.EJECT;
        else pause("余料无法装入当前盒，请检查物品");
    }
    private boolean stationOrder(String item,int need,int unit,Planner planner,Map<String,Integer> available) {
        int stock=Preview.CUSTOM.equals(order.source)?0:planner.usable(item);
        return line.continuing(item) || StationPlan.large(need,unit,stock,
                available.getOrDefault(item,0),db.cfg.stationBoxes);
    }
    // Choose the machine before the first item goes in. A partial manual box
    // cannot be moved onto the station when a later line starts crafting.
    private boolean shareStationBox() {
        if (closing || !db.cfg.useStation || !wh.station.complete()) return false;
        var planner=planner(surplus.available());
        var available=unreserved();
        for (String item:order.ticket.lines().keySet()) {
            if (order.issues.containsKey(item) || !item.equals(ContainerList.base(item))) continue;
            int need=order.need(item,ready);
            if (need>0 && stationOrder(item,need,Freight.unit(item),planner,available) &&
                    ship.roomAfterReady(item,Catalog.stack(item))>0) return true;
        }
        return false;
    }
    private List<P> packers() {
        if (ship.machine!=null) return List.of(ship.machine.box());
        var boxes=wh.machines.stream().filter(m->!ship.skipped.contains(m)).map(Machine::box).toList();
        return boxes.isEmpty() && wh.station.complete()?List.of(wh.station.stand):boxes;
    }
    // After projection freight, reorder only independent loose-stock lines.
    // Keep a stable route and the user's submitted order in the report.
    private Collection<String> itemsForTrip(Planner planner) {
        var items=order.ticket.lines().keySet();
        if (!db.cfg.smartRoute || Preview.CUSTOM.equals(order.source) || items.size()<2) return items;
        if (pickupOrder!=null) return pickupOrder;
        var stops=new LinkedHashMap<String,P>();
        for (String id:items) {
            if (order.issues.containsKey(id)) continue;
            int need=order.need(id,ready);
            if (need<=0 || planner.usable(id)<need || need>=Freight.unit(id) && !caseSources(id).isEmpty()) continue;
            var s=looseSource(id,false);
            if (s!=null) stops.put(id,s.node().p());
        }
        // Do not move a finite stock order across a recipe that could need
        // that same item. Re-evaluate the next run after a special operation.
        var pending=items.stream().filter(id->!order.issues.containsKey(id) && order.need(id,ready)>0).toList();
        pickupOrder=PickupRoute.runs(pending,stops,P.of(mc.player.blockPosition()),packers());
        return pickupOrder;
    }
    private void routeMaterials() {
        if (!db.cfg.smartRoute || take.size()<2) return;
        var stops=new LinkedHashMap<String,P>();
        for (var id:take.keySet()) {
            var s=looseSource(id,false);
            if (s==null || wh.excluded(s.node())) return;
            stops.put(id,s.node().p());
        }
        var end=line.active()?List.of(wh.station.stand):!make.isEmpty()?stations(make.getFirst().recipe().tool()):
                cargo.named.contains(product)?wh.anvils:packers();
        var path=PickupRoute.order(stops,P.of(mc.player.blockPosition()),end);
        var counts=new HashMap<>(take);
        take.clear();
        for (var id:path) take.put(id,counts.get(id));
    }
    private void plan() {
        status="核对库存与配方";
        if (anvil.repair()) return;
        if (ready.isEmpty() && !ship.loaded() && freight.startProjectionTrip()) {pickupOrder=null;return;}
        if (ship.full()) {stage=Stage.EJECT;return;}
        boolean canLoad=!ready.isEmpty() && ship.hasRoomForCargo();
        if (canLoad && (closing || surplus.stacks()>=27)) {
            deliverReady();return;
        }
        if (ready.isEmpty() && surplus.flush(false)) return;
        var available=unreserved();
        var spare=surplus.available();
        var planner=planner(spare);
        var space=new BatchSpace(cargo.inventory(),cargo.original,cargo.hand);
        for (String item:itemsForTrip(planner)) {
            if (order.issues.containsKey(item)) continue;
            int need=order.need(item,ready);
            if (need==0) continue;
            var icon=Catalog.stack(item);
            if (icon.isEmpty() || !icon.getItem().canFitInsideContainerItems()) {
                order.issues.put(item,"该物品无法装入潜影盒");continue;
            }
            boolean plain=item.equals(ContainerList.base(item));
            boolean craftTarget=Preview.CUSTOM.equals(order.source) && plain;
            int unit=27*icon.getMaxStackSize();
            boolean whole=plain && !craftTarget && need>=unit && !caseSources(item).isEmpty();
            boolean station=plain && db.cfg.useStation && wh.station.complete() &&
                    stationOrder(item,need,unit,planner,available);
            // A handoff cannot displace an open box. Station jobs may share
            // their own verified third box, never a manual packer's box.
            if (station && !whole && !craftTarget && planner.usable(item)>0) {
                need=Math.min(need,planner.usable(item));
            } else if (whole || station) {
                if (!ready.isEmpty() || ship.loaded() && (whole || !line.parked() || ship.roomFor(icon)==0)) continue;
                pickupOrder=null;
                if (whole) {freight.direct(item,need);return;}
                if (!craftTarget && recheck(item,List.of(item))) return;
                if (line.start(item,need,available)) return;
            }
            if (ship.roomFor(icon)==0) continue;
            if (!ready.isEmpty()) {
                // Retain finished goods in the bag while planning another independent item.
                // A rename can split a stack and needs its own anvil/XP working space.
                if (cargo.named.contains(item)) continue;
                int room=ship.roomAfterReady(item,icon);
                if (room<=0) continue;
                boolean requiresCraft=craftTarget || (long)planner.usable(item)+available.getOrDefault(item,0)<need;
                if (!db.cfg.autoPack || !requiresCraft) need=Math.min(need,room);
            }
            String raw=ContainerList.base(item);
            if (!raw.equals(item)) {
                pickupOrder=null;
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
            if (db.cfg.autoPack && canLoad &&
                    (b==null || b.produced()>0 && b.produced()<need && !b.make().isEmpty())) {
                var clear=space.afterDelivery(ready,cargo::key);
                var next=clear.largest(planner,raw,need,available,craftTarget);
                if (next!=null && !next.make().isEmpty() && next.produced()>(b==null?0:b.produced())) {
                    status="打包机暂存 · 为"+Catalog.label(item)+"腾出背包";
                    order.notes.add(status+" · 可制作 "+(b==null?0:b.produced())+" → "+next.produced());
                    deliverReady();return;
                }
            }
            if (b==null) {
                if (!ready.isEmpty() || ship.loaded()) continue;
                product=item;pause("背包周转空间不足 · "+Catalog.label(item)+"，请检查背包");return;
            }
            if (b.produced()==0) {
                if (recheck(item,planner.shortfalls())) return;
                String msg=b.issue().isBlank()?"没有可用库存或材料":b.issue();
                if (msg.contains("没有可用工作站")) {
                    boolean needsTable=book.recipes.getOrDefault(raw,List.of()).stream().anyMatch(r->r.tool()==Tool.TABLE);
                    if (needsTable && wh.tables.isEmpty()) msg="缺少工作台 · 在首页选「工作台」后右键登记";
                    else if (!needsTable && wh.cutters.isEmpty()) msg="缺少切石机 · 在首页选「切石机」后右键登记";
                }
                msg=Order.reason(msg);
                var detail=primaryFailure.get(item);
                if (detail!=null && !msg.contains(detail) && msg.contains("缺少同种原料")) msg+=" · "+detail;
                order.issues.put(item,msg);
                status=Catalog.label(item)+" · "+msg;
                continue;
            }
            if (surplus.reuse(b.take(),spare)) return;
            product=item; amount=b.produced(); take.putAll(b.take()); make.addAll(b.make());
            craftedBatch=!make.isEmpty();
            if (craftedBatch) pickupOrder=null;
            advance();return;
        }
        if (canLoad) {deliverReady();return;}
        // No as-yet unallocated target fits. Collect remaining task materials only at the end.
        boolean pending=order.ticket.lines().keySet().stream().anyMatch(k->!order.issues.containsKey(k) && order.need(k,ready)>0);
        if (!pending) {
            closing=true;
            ready.clear(); ready.putAll(cargo.loose());
            if (!ready.isEmpty() && ship.hasRoomForCargo()) {deliverReady();return;}
            if (surplus.flush(true)) return;
        }
        if (ship.loaded()) {stage=Stage.EJECT;return;}
        if (!ready.isEmpty()) {pause("余料无法装入当前盒，请检查物品");return;}
        if (pending) {pause("当前没有可用的装盒空间");return;}
        finish(order.summary());
    }
    void advance() {
        if (!take.isEmpty()) {
            if (stage!=Stage.TAKE) routeMaterials();
            stage=Stage.TAKE;return;
        }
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
