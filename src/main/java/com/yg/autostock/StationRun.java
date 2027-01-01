package com.yg.autostock;

import java.util.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Fulfill.Stage;
import static com.yg.autostock.Rules.add;

/** The station owns its input feeds and output receipts until all submitted cases are accounted for. */
final class StationRun {
    private enum Phase { PLAN, INSPECT, EMPTY, FEED, BATCH, DRAW, PACKING, PARKED, OUTPUT, COLLECT }
    private final Fulfill f;
    private final Station site;
    private final StationOutput result=new StationOutput();
    private final Map<String,Lane> lanes=new LinkedHashMap<>();
    private final Map<String,Integer> draw=new LinkedHashMap<>();
    private final Set<String> largeOrders=new HashSet<>();
    private StationPlan plan;
    private Phase phase;
    private int since=-1;
    private boolean finished;
    private String opened="";
    private static final class Lane {
        final int number;
        final Node chest;
        final P box;
        final Deque<List<ItemStack>> expected=new ArrayDeque<>();
        int toFetch,units;
        Lane(int number,Station site,int cases) {
            this.number=number;chest=number==1?site.input1:site.input2;
            box=number==1?site.box1:site.box2;toFetch=cases;
        }
    }
    StationRun(Fulfill f) {this.f=f;site=f.wh.station;}
    boolean parked() {return phase==Phase.PARKED;}
    boolean active() {return phase!=null && !parked();}
    boolean continuing(String id) {return largeOrders.contains(id);}
    boolean start(String id,int need,Map<String,Integer> loose) {
        var planner=f.planner(Map.of(),true);
        plan=new StationPlan(id,need,planner,f.cargo.inventory(),f.cargo.original,f.cargo.hand,loose);
        largeOrders.add(id);
        finished=false;change(Phase.PLAN);
        return true;
    }
    void beginPacking() {
        plan=null;finished=false;change(Phase.INSPECT);
    }
    boolean preparePacking() {
        if (parked()) phase=Phase.PACKING;
        return !active() || positioned();
    }
    private void change(Phase next) {
        phase=next;f.stage=Stage.STATION;since=-1;opened="";
    }
    void resume() {since=-1;}
    void skipParcel(int inv) {
        result.carried.remove(inv);
        f.cargo.sealed.clear(inv);
    }
    void skip() {
        f.order.skipped.add("合成站中断，现场物品请人工核对"+location());
        if (plan!=null) f.order.issues.put(plan.item,"已跳过本次合成站作业");
        phase=null;plan=null;lanes.clear();draw.clear();result.reset();
    }
    void interrupted() {
        // A replacement plan cannot forget what is already in a hopper.
        if (f.menu!=null) f.close();else f.resetAccess();
        f.fetch.reset();
        f.pause("合成站取料中断 · "+f.primaryFailure.getOrDefault(f.product,"请核对原料数量，补货后继续"));
    }
    String location() {
        if (phase==null) return "";
        var text=new StringBuilder("\n合成站工作位 ").append(site.stand).append(" · 成品箱 ").append(site.output.p());
        lanes.forEach((id,lane)->text.append("\n").append(lane.number).append(" 号 · ").append(Catalog.label(id))
                .append(" · 已投未取 ").append(lane.units));
        if (!f.freight.load().isEmpty()) text.append("\n背包待投盒 ").append(f.freight.load().size());
        if (phase==Phase.OUTPUT) text.append("\n已提交出盒 · 只核对 3 号箱，不重复触发");
        return text.toString();
    }
    boolean positioned() {
        if (!f.betweenMenus()) return true;
        f.error="";
        if (f.atStand(site.stand)) return true;
        f.status="前往合成站工作位 · "+site.stand;
        if (!f.error.isEmpty()) f.pause(f.error);
        return false;
    }
    private boolean open(Node n,Mode mode) {
        var access=f.open(n,mode);
        if (access==Task.Access.FAILED) f.pause("合成站 · "+f.error+" · "+n.p());
        return access==Task.Access.READY;
    }
    private boolean timedOut(String why) {
        if (since<0) since=f.tick;
        if (f.tick-since<f.db.cfg.stationWaitTicks) return false;
        if (f.menu!=null) f.close();
        else if (!f.betweenMenus()) return false;
        f.pause(why+"，请检查机器后继续");return true;
    }
    void run() {
        if (phase==Phase.PLAN) {schedule();return;}
        if (phase==Phase.BATCH) {batch();return;}
        if (!positioned()) return;
        switch (phase) {
            case INSPECT -> inspect();
            case EMPTY -> emptyOutput();
            case FEED -> feed();
            case DRAW -> draw();
            case OUTPUT -> verify();
            case COLLECT -> collect();
            default -> throw new IllegalStateException("合成站阶段有误");
        }
    }
    private void schedule() {
        f.status="计算合成站用料 · "+Catalog.label(plan.item)+" × "+plan.produced;
        if (plan.next()) return;
        if (!plan.issue.isEmpty() && inspect(plan.shortfalls())) return;
        if (plan.batches.isEmpty()) {
            f.order.issues.put(plan.item,plan.issue.isEmpty()?"合成站原料不足":plan.issue);
            finish();return;
        }
        var feeds=StationPlan.feeds(plan.materials,id->!f.caseSources(id).isEmpty());
        for (var entry:plan.materials.entrySet()) {
            var id=entry.getKey();
            int rest=entry.getValue()-feeds.getOrDefault(id,0)*Freight.unit(id);
            if (rest>0) {
                int verified=f.verified(id);
                if (verified<rest && inspect(List.of(id))) return;
                if (verified<rest || f.blocked.containsKey(id)) {
                    f.order.issues.put(plan.item,Catalog.label(id)+" · 需散料 "+rest+" 个 · "+
                            f.blocked.getOrDefault(id,"已核实 "+verified+" 个，库存不足"));
                    finish();return;
                }
            }
        }
        feeds.forEach((id,n)->lanes.put(id,new Lane(lanes.size()+1,site,n)));
        f.order.notes.add("合成站 · "+Catalog.label(plan.item)+" × "+plan.produced+
                " · 需料 "+Order.describe(plan.materials)+" · 投盒数 "+Order.describe(feeds));
        change(Phase.INSPECT);
        supply();
    }
    // No lane or output has been reserved yet. Rebuild the dry run from
    // observed quantities before committing anything to a hopper.
    private boolean inspect(Collection<String> ids) {
        if (!f.recheck(plan.item,ids)) return false;
        phase=f.ship.loaded()?Phase.PARKED:null;plan=null;
        return true;
    }
    // Top up before a batch crosses the last case in a lane.
    private boolean supply() {
        var request=new LinkedHashMap<String,Integer>();
        lanes.forEach((id,lane)->{
            if (lane.toFetch>0 && (lane.units==0 || lane.units<plan.batches.getFirst().take().getOrDefault(id,0))) {
                int boxes=Math.min(27-lane.expected.size(),lane.toFetch);
                if (boxes>0) request.put(id,boxes);
            }
        });
        if (request.isEmpty()) return false;
        if (f.cargo.free()<2) {f.pause("请为合成站满盒留出周转空位");return true;}
        f.freight.supply(request);
        return true;
    }
    void arrive() {
        change(phase==Phase.INSPECT?Phase.INSPECT:Phase.FEED);
    }
    private void inspect() {
        f.status="核对合成站 3 号箱 · "+site.output.p();
        if (!open(site.output,Mode.STORE)) return;
        var now=Slots.container(f.menu);
        if (f.ship.loaded()) result.check(now);
        else result.begin(now);
        f.close();
        if (!result.space()) {f.pause("合成站 3 号箱已满，请腾出空位");return;}
        if (!f.level.getBlockState(site.note.pos()).is(Blocks.NOTE_BLOCK)) {f.pause("合成站音符盒已变化");return;}
        if (plan==null) {phase=Phase.PACKING;f.stage=Stage.LOAD;return;}
        for (var tool:plan.batches.stream().flatMap(b->b.make().stream()).map(m->m.recipe().tool()).distinct().toList()) {
            boolean table=tool==Planner.Tool.TABLE;
            var at=table?site.table:site.cutter;
            if (!f.correct(new Node(at,null),table?Mode.TABLE:Mode.CUTTER) || f.walk.hit(new Node(at,null))==null) {
                f.pause("工作位无法使用"+(table?"工作台":"切石机")+" · "+at);return;
            }
        }
        change(Phase.EMPTY);
    }
    private void emptyOutput() {
        f.status=f.ship.loaded()?"复核合成站 3 号续装盒":"检查合成站 3 号空盒";
        if (timedOut("3 号位未就绪，未投入原料")) return;
        if (f.betweenMenus() && !(f.level.getBlockState(site.box3.pos()).getBlock() instanceof ShulkerBoxBlock)) return;
        if (!open(new Node(site.box3,null),Mode.MACHINE)) return;
        var contents=Slots.container(f.menu);
        boolean valid=f.ship.loaded()?Slots.sameStacks(f.ship.manifest,contents):
                contents.stream().allMatch(ItemStack::isEmpty);
        f.close();
        if (!valid) {f.pause("合成站 3 号盒内物品与装盒记录不符，未投入原料");return;}
        change(Phase.FEED);
    }
    private void feed() {
        if (f.freight.load().isEmpty()) {change(Phase.BATCH);return;}
        var entry=f.freight.load().entrySet().iterator().next();
        int inv=entry.getKey();String id=entry.getValue();
        var lane=lanes.get(id);
        var box=f.cargo.inv.getItem(inv);
        if (!id.equals(Slots.fullCase(box)) || lane.toFetch<=0) {f.pause("合成站待投满盒不符");return;}
        f.status="向 "+lane.number+" 号箱投放 · "+Catalog.label(id);
        if (!open(lane.chest,Mode.STORE)) return;
        if (!opened.equals(id)) {
            var present=Slots.container(f.menu).stream().filter(s->!s.isEmpty()).toList();
            if (present.size()>lane.expected.size() || present.stream().anyMatch(s->!id.equals(Slots.fullCase(s))) ||
                    lane.units==0 && !f.level.getBlockState(lane.box.pos()).isAir()) {
                f.close();
                if (!timedOut(lane.number+" 号原料箱或盒位有未核实的物品")) f.delay=10;
                return;
            }
            opened=id;since=-1;
        }
        int dst=Slots.destination(f.menu,box,false,-1);
        if (dst<0) {timedOut(lane.number+" 号投料箱没有空位");return;}
        var stacks=Slots.contents(box);
        f.cargo.feed(f.mc,f.menu,inv,dst);
        f.freight.handed(inv);
        lane.expected.add(stacks);lane.toFetch--;lane.units+=Freight.unit(id);
        if (!id.equals(f.freight.load().values().stream().findFirst().orElse(""))) f.close();
        f.delay=Math.max(f.delay,2);
        f.checkpoint();
    }
    private void batch() {
        if (supply()) return;
        var batch=plan.batches.removeFirst();
        f.product=plan.item;f.amount=batch.produced();
        f.make.addAll(batch.make());f.craftedBatch=true;
        batch.take().forEach((id,n)->{
            var lane=lanes.get(id);
            int use=lane==null?0:Math.min(n,lane.units);
            add(draw,id,use);
            add(f.take,id,n-use);
        });
        f.advance();
    }
    boolean afterWithdrawal() {
        if (draw.isEmpty()) return false;
        change(Phase.DRAW);return true;
    }
    private void draw() {
        String id=draw.keySet().iterator().next();
        var lane=lanes.get(id);
        f.status="合成站 "+lane.number+" 号取料 · "+Catalog.label(id)+" × "+draw.get(id);
        if (timedOut(lane.number+" 号位未补出本单原料盒")) return;
        if (f.betweenMenus() && !(f.level.getBlockState(lane.box.pos()).getBlock() instanceof ShulkerBoxBlock)) return;
        if (!open(new Node(lane.box,null),Mode.MACHINE)) return;
        var stacks=Slots.container(f.menu);
        if (!Slots.sameStacks(stacks,lane.expected.getFirst())) {
            if (stacks.stream().allMatch(ItemStack::isEmpty)) {f.close();f.delay=6;return;}
            f.pause(lane.number+" 号原料盒明细变化，未取用");return;
        }
        for (int i=0;i<stacks.size();i++) {
            var item=stacks.get(i);
            if (item.isEmpty()) continue;
            int dest=f.cargo.destination(f.menu,item,1);
            if (dest<0) {f.pause("合成站取料空间不足");return;}
            int n=Math.min(draw.get(id),Math.min(item.getCount(),Slots.capacity(f.menu.getSlot(dest),item)));
            f.cargo.move(f.mc,f.menu,i,dest,n,false);
            lane.units-=n;add(draw,id,-n);
            since=-1;
            var now=Slots.container(f.menu);
            lane.expected.removeFirst();
            boolean empty=now.stream().allMatch(ItemStack::isEmpty);
            if (!empty) lane.expected.addFirst(now);
            f.delay=2;
            if (empty || !draw.containsKey(id)) f.close();
            if (draw.isEmpty()) f.advance();
            return;
        }
    }

    void includeRemainder() {
        if (plan==null || !plan.batches.isEmpty()) return;
        // The final recipe can yield several outputs per click. Include those in the same tail box.
        add(f.ready,plan.item,f.unreserved().getOrDefault(plan.item,0));
    }
    // A partial box remains open for this product across inventory-sized batches.
    void loaded() {
        // Give an unfinished third box back to the order planner. The next
        // stock trip, recipe or planning window can all add to the same box.
        if (plan==null || plan.batches.isEmpty()) finish();
        else if (f.ready.isEmpty() && f.ship.roomFor(Catalog.stack(plan.item))>0) change(Phase.BATCH);
        else f.stage=Stage.EJECT;
    }
    void ejected(ItemStack kind,List<ItemStack> manifest) {
        result.expect(kind,manifest,f.order.boxed);
        f.order.boxed.forEach((id,n)->add(f.order.transit,id,n));
        f.order.boxed=Map.of();
        change(Phase.OUTPUT);
        f.delay=6;
    }
    private void verify() {
        f.status="等待合成站出盒 · 核对 3 号箱";
        if (timedOut("未核实本次出盒，不会再点音符盒")) return;
        if (!open(site.output,Mode.STORE)) return;
        if (!result.verify(Slots.container(f.menu))) {f.close();f.delay=8;return;}
        finished=f.ready.isEmpty() && (plan==null || plan.batches.isEmpty());
        if (finished || !result.space()) {change(Phase.COLLECT);return;}
        f.close();
        proceed();
    }
    private void proceed() {
        if (!f.ready.isEmpty()) f.stage=Stage.LOAD;
        else change(Phase.BATCH);
    }
    private void collect() {
        f.status="合成站取成品盒 · 3 号箱";
        if (!open(site.output,Mode.STORE)) return;
        result.check(Slots.container(f.menu));
        if (!result.pending.isEmpty() && f.cargo.free()>1) {
            int slot=result.pending.keySet().iterator().next();
            ItemStack box=f.menu.getSlot(slot).getItem();
            int dest=f.cargo.destination(f.menu,box,1);
            if (dest<0) {f.pause("合成站成品盒需要空位");return;}
            int inv=f.menu.getSlot(dest).getContainerSlot();
            f.cargo.move(f.mc,f.menu,slot,dest,1,false);
            f.cargo.sealed.set(inv);
            result.picked(slot,inv);
            f.delay=3;f.checkpoint();return;
        }
        if (result.carried.isEmpty()) {f.pause("请为合成站成品盒预留周转空位");return;}
        f.close();deposited();
    }
    void deposited() {
        if (!result.carried.isEmpty()) {
            int inv=result.carried.keySet().iterator().next();
            var parcel=result.carried.remove(inv);
            f.cargo.sealed.clear(inv);
            f.order.boxed=parcel.counts();
            f.order.boxed.forEach((id,n)->add(f.order.transit,id,-n));
            f.ship.acceptStationBox(inv,parcel.kind(),parcel.contents());
        } else if (!result.pending.isEmpty()) change(Phase.COLLECT);
        else if (!finished) proceed();
        else finish();
    }
    private void finish() {
        // Already ejected boxes can stay in the output chest only while
        // this same job owns a partial box and its original chest baseline.
        boolean keep=f.ship.loaded();
        if (lanes.values().stream().anyMatch(l->l.units!=0) || !draw.isEmpty() ||
                !(keep?result.canPark():result.empty()))
            throw new IllegalStateException("合成站尚有已投原料或成品待核对");
        boolean crafted=plan!=null && plan.produced>0;
        phase=keep?Phase.PARKED:null;plan=null;lanes.clear();f.stage=Stage.PLAN;
        if (crafted && !f.unreserved().isEmpty()) f.surplus.stash();
        f.checkpoint();
    }
}
