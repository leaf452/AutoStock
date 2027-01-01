package com.yg.autostock;

import java.util.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Fulfill.Stage;

/** The physical machine and its paired note block stay locked from the first item until
 * the whole box has been deposited. A submitted pulse has no retry transition. */
final class Shipping {
    private enum Delivery { MANUAL, FREIGHT, STATION }
    final Fulfill f;
    Machine machine;
    final Set<Machine> skipped=new HashSet<>();
    final Set<P> full=new HashSet<>();
    final Set<Long> searched=new HashSet<>();
    List<ItemStack> manifest=List.of();
    ItemStack kind=ItemStack.EMPTY, deposited=ItemStack.EMPTY;
    private boolean verifyLoad, pressed, nextBox;
    private int wait, storeSlot=-1;
    private int emptyBoxSince=-1;
    private BoxPickup pickup;
    private Node store;
    private Delivery delivery=Delivery.MANUAL;
    Shipping(Fulfill f) {this.f=f;}
    String location() {
        return (machine==null?"":"装盒 "+machine.box()+" · 音符盒 "+machine.note()+
                (pressed?" · 已触发":""))+(store==null?"":" · 入库 "+store.p());
    }
    boolean loaded() {return !f.order.boxed.isEmpty();}
    boolean full() {
        return manifest.size()==27 && manifest.stream().allMatch(s->!s.isEmpty() && s.getCount()>=s.getMaxStackSize());
    }
    void skipStorage() {
        store=null;storeSlot=-1;deposited=ItemStack.EMPTY;
        full.clear();searched.clear();
    }
    void skipBox() {
        if (loaded()) f.order.skipGoods("成品盒"+(location().isBlank()?"":" "+location()),f.order.boxed);
        f.order.boxed=Map.of();
        skipStorage();
        machine=null;kind=ItemStack.EMPTY;manifest=List.of();pickup=null;
        delivery=Delivery.MANUAL;pressed=nextBox=verifyLoad=false;
        wait=0;emptyBoxSince=-1;skipped.clear();
    }
    void acceptCase(int inv) {
        ItemStack box=ownedBox(inv);
        if (Slots.fullCase(box).isEmpty()) throw new IllegalStateException("货箱领取的盒子已变化");
        if (loaded()) throw new IllegalStateException("已有待入库的装货盒");
        var contents=Slots.contents(box);
        accept(inv,box,contents,Delivery.FREIGHT);
        f.order.boxed=f.cargo.manifest(contents);
        f.checkpoint();
    }
    void acceptStationBox(int inv,ItemStack expectedKind,List<ItemStack> contents) {
        ItemStack box=ownedBox(inv);
        if (!Slots.boxMatches(box,expectedKind,contents) || !loaded() ||
                !f.order.boxed.equals(f.cargo.manifest(contents)))
            throw new IllegalStateException("合成站成品盒与装箱记录不符");
        accept(inv,expectedKind,contents,Delivery.STATION);
        f.checkpoint();
    }
    private ItemStack ownedBox(int inv) {
        f.cargo.check();
        if (inv<0 || inv>=36 || (f.cargo.boxSlot>=0 && f.cargo.boxSlot!=inv) || !f.cargo.original[inv].isEmpty())
            throw new IllegalStateException("无法确认本单盒子的背包槽位");
        ItemStack box=f.cargo.inv.getItem(inv);
        if (box.getCount()!=1 || !Catalog.box(box)) throw new IllegalStateException("背包槽位没有本单盒子");
        return box;
    }
    private void accept(int inv,ItemStack box,List<ItemStack> contents,Delivery source) {
        if (!manifest.isEmpty() || pressed || store!=null || delivery!=Delivery.MANUAL)
            throw new IllegalStateException("尚有另一个盒子待处理");
        kind=box.copy();
        manifest=contents.stream().map(ItemStack::copy).toList();
        delivery=source;
        f.cargo.boxSlot=inv;
        f.stage=Stage.STORE;
    }
    void rescan() {
        verifyLoad=false;
        resume();
        if (f.stage!=Stage.PICKUP) return;
        // A box can arrive while paused. Only claim an additional matching box.
        int slot=-1;
        for (int i=0;i<36;i++) {
            var now=f.cargo.inv.getItem(i);
            if (!Slots.boxMatches(now,kind,manifest) || ItemStack.matches(now,f.cargo.expected[i])) continue;
            if (slot>=0) throw new IllegalStateException("出现多个同样的盒子，请核对成品盒");
            slot=i;
        }
        if (slot>=0) {
            f.cargo.boxSlot=slot;
            f.cargo.expected[slot]=f.cargo.inv.getItem(slot).copy();
            f.stage=Stage.STORE;
        }
    }
    int roomFor(ItemStack stack) {
        if (stack.isEmpty() || !stack.getItem().canFitInsideContainerItems()) return 0;
        if (manifest.isEmpty()) return stack.getMaxStackSize()*27;
        int space=0;
        for (var slot : manifest) space+=Slots.room(slot,stack);
        return space;
    }
    // Each ready type first fills compatible partial stacks, then claims shared empty slots.
    int roomAfterReady(String target,ItemStack stack) {
        return roomAfterReady(manifest,f.ready,target,stack);
    }
    static int roomAfterReady(List<ItemStack> manifest,Map<String,Integer> ready,String target,ItemStack stack) {
        if (stack.isEmpty() || !stack.getItem().canFitInsideContainerItems()) return 0;
        int empty=manifest.isEmpty()?27:0,merge=0;
        for (var slot:manifest) {
            if (slot.isEmpty()) empty++;
            else merge+=Slots.room(slot,stack);
        }
        // Overflow of another product can use the next box. It cannot take
        // space inside a compatible partial stack in this one.
        for (var entry:ready.entrySet()) {
            if (empty==0) break;
            if (entry.getKey().equals(target)) continue;
            var other=Catalog.stack(entry.getKey());
            int count=entry.getValue();
            for (var slot:manifest) if (!slot.isEmpty()) count-=Slots.room(slot,other);
            if (count>0) empty=Math.max(0,empty-Math.ceilDiv(count,other.getMaxStackSize()));
        }
        return Math.max(0,merge+empty*stack.getMaxStackSize()-ready.getOrDefault(target,0));
    }
    boolean hasRoomForCargo() {
        for (int i=0;i<36;i++) {
            var s=f.cargo.inv.getItem(i);
            if (f.cargo.owned(i)>0 && f.ready.getOrDefault(f.cargo.key(s),0)>0 && roomFor(s)>0) return true;
        }
        return false;
    }
    void resume() {
        wait=0;
        emptyBoxSince=-1;
        if (store==null) {full.clear();searched.clear();}
        if (f.stage==Stage.LOAD && !loaded()) skipped.clear();
    }
    void check() {
        if (f.menu==null) return;
        if (f.stage==Stage.LOAD && !manifest.isEmpty() && !Slots.sameStacks(manifest,Slots.container(f.menu)))
            throw new IllegalStateException("机内物品已变化 · "+machine.box());
        if (f.stage==Stage.VERIFY && !ItemStack.matches(f.menu.getSlot(storeSlot).getItem(),deposited))
            throw new IllegalStateException("目标槽位尚未核实 · "+store.p());
    }
    private boolean select() {
        if (f.line.active()) {
            var station=f.wh.station;
            machine=new Machine(station.box3,station.note);
            return true;
        }
        if (machine!=null) return true;
        machine=f.wh.machines.stream().filter(m->!skipped.contains(m) && !f.wh.station.contains(new Node(m.box(),m.note())))
                .min(Comparator.comparingDouble(m->m.box().dist(f.mc.player.position()))).orElse(null);
        if (machine==null) {f.pause("没有可用的空盒，请检查手动打包机");return false;}
        return true;
    }
    private void unavailable(String why) {
        if (f.menu!=null) f.close();
        if (f.line.active() || loaded() || nextBox) {f.pause(why+" · "+machine.box());return;}
        f.order.notes.add("跳过手动打包机 "+machine.box()+" · "+why);
        skipped.add(machine); machine=null;
    }
    void load() {
        if (!select()) return;
        boolean station=f.line.active();
        P p=machine.box();
        f.status=(verifyLoad?"复核装盒 · ":"混装 · ")+p;
        if (station && manifest.isEmpty()) {
            if (emptyBoxSince<0) emptyBoxSince=f.tick;
            if (f.tick-emptyBoxSince>=f.db.cfg.stationWaitTicks && f.betweenMenus()) {
                unavailable("合成站 3 号位未补空盒");return;
            }
        }
        if ((nextBox || (station && manifest.isEmpty())) && f.level.hasChunkAt(p.pos()) &&
                !(f.level.getBlockState(p.pos()).getBlock() instanceof ShulkerBoxBlock)) {
            if (!station && ++wait>f.db.cfg.machineWaitTicks) f.pause("手动打包机未补空盒 · "+p+"，不会重复触发");
            return;
        }
        var access=f.open(new Node(p,null),Mode.MACHINE);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {unavailable(f.error);return;}
        if (!f.level.hasChunkAt(machine.note().pos()) || f.level.getBlockState(machine.note().pos()).getBlock()!=Blocks.NOTE_BLOCK) {
            unavailable("配对音符盒不存在");return;
        }
        var stacks=Slots.container(f.menu);
        if (stacks.size()!=27) {unavailable("不是标准潜影盒");return;}
        if (manifest.isEmpty()) {
            if (!Slots.counts(stacks).isEmpty()) {
                if (!station) unavailable("盒内已有其他物品");
                else f.close();
                return;
            }
            manifest=stacks;
            kind=new ItemStack(f.level.getBlockState(p.pos()).getBlock().asItem());
            wait=0;nextBox=false;emptyBoxSince=-1;
        } else check();
        if (verifyLoad) {
            verifyLoad=false;f.close();
            if (station) f.line.loaded();
            else f.stage=Stage.PLAN;
            f.checkpoint();return;
        }
        // First merge compatible partial stacks, regardless of order; then use empty slots.
        for (int pass=0;pass<2;pass++) {
            for (int i=0;i<36;i++) {
                int own=f.cargo.owned(i);
                if (own<=0) continue;
                ItemStack src=f.cargo.inv.getItem(i);
                String id=f.cargo.key(src);
                int amount=Math.min(own,f.ready.getOrDefault(id,0));
                if (amount<=0) continue;
                int dest=Slots.destination(f.menu,src,false,-1);
                if (dest<0 || pass==0 && f.menu.getSlot(dest).getItem().isEmpty()) continue;
                int n=Math.min(amount,Slots.capacity(f.menu.getSlot(dest),src));
                f.cargo.move(f.mc,f.menu,Slots.playerSlot(f.menu,i),dest,n,false);
                Rules.add(f.ready,id,-n);
                manifest=Slots.container(f.menu);
                f.order.boxed=f.cargo.manifest(manifest);
                if (station && full()) {
                    f.close();
                    stationEjected();
                    f.checkpoint();
                    return;
                }
                f.delay=2;
                return;
            }
        }
        if (!loaded()) {f.pause("本单物品无法装入空盒 · "+p);return;}
        f.close();verifyLoad=true;
    }
    private void stationEjected() {
        var box=kind;
        var contents=manifest;
        kind=ItemStack.EMPTY;manifest=List.of();machine=null;
        pressed=false;nextBox=false;verifyLoad=false;pickup=null;wait=0;emptyBoxSince=-1;
        f.line.ejected(box,contents);
    }
    void eject() {
        if (pressed) {f.stage=Stage.PICKUP;return;}
        if (machine==null || !loaded()) throw new IllegalStateException("没有可推出的装货盒");
        var note=machine.note();
        f.status="空手触发音符盒 · "+note;
        if (f.cargo.free()<1) {f.pause(f.line.active()?"请留出一个周转空位":"请留出一个捡盒空位");return;}
        if (f.level.hasChunkAt(note.pos()) && f.level.getBlockState(note.pos()).getBlock()!=Blocks.NOTE_BLOCK) {
            f.pause("音符盒已变化 · "+note); return;
        }
        var hit=f.aim(new Node(note,null));
        if (hit==null) {
            if (!f.error.isEmpty()) f.pause(f.error+" · "+note);
            return;
        }
        if (f.level.getBlockState(note.pos()).getBlock()!=Blocks.NOTE_BLOCK ||
                !(f.level.getBlockState(machine.box().pos()).getBlock() instanceof ShulkerBoxBlock)) {
            f.pause("触发前机器已变化 · "+machine.box());return;
        }
        f.cargo.emptyHand(f.mc,()->{
            if (f.line.active()) {
                f.status="合成站尾盒已触发 · "+note;
                stationEjected();
                f.checkpoint();
                f.use(hit);
                return;
            }
            // Persist intent first. From here on, even on interruption, only search/verify.
            pickup=new BoxPickup(f,machine.box(),kind,manifest,9);
            pressed=true; f.stage=Stage.PICKUP;wait=0;
            f.status="已触发 · 待捡 "+machine.box();
            f.checkpoint();
            f.use(hit);
        });
    }
    void pickup() {
        f.status="已推出待捡 · "+machine.box();
        if (!pressed) throw new IllegalStateException("未确认手动打包机触发状态");
        int picked=f.cargo.pickup(kind,manifest);
        if (picked>=0) {
            f.walk.stop();
            if (pickup.unexpectedPickup()) {
                f.stage=Stage.STORE;
                f.pause("拾取实体来源有变化，盒内明细相符，请核对第 "+(picked+1)+" 格");return;
            }
            f.stage=Stage.STORE;wait=0;
            f.status="已捡待存 · 背包第 "+(picked+1)+" 格";f.checkpoint();
            return;
        }
        pickup.follow("成品盒");
        if (!f.paused && ++wait>f.db.cfg.pickupTicks) f.pause("尚未确认捡盒 · "+machine.box()+"，请检查出盒位置，继续时不会再次触发");
    }
    private boolean findStorage() {
        if (store!=null) return true;
        var found=f.wh.discover(f.level,f.wh.areas,true);
        store=found.targets.values().stream().map(ScanTarget::node).filter(n->!full.contains(n.p()))
                .min(Comparator.comparingDouble(n->n.dist(f.mc.player.position()))).orElse(null);
        if (store!=null) {f.walk.stop();return true;}
        for (var entry:found.unloaded.entrySet()) if (!searched.contains(entry.getKey())) {
            f.status="前往储存区 · "+entry.getValue();
            if (!f.walk.near(entry.getValue(),4)) searched.add(entry.getKey());
            return false;
        }
        f.pause("储存区已满或不可用，盒子已保留，请腾空后继续");
        return false;
    }
    private void nextStorage(String cause) {
        f.order.notes.add("换储存容器 · "+store.p()+" · "+cause);
        full.add(store.p()); store=null;
        if (f.menu!=null) f.close();
    }
    void store() {store(null);}
    void store(BoxRun empty) {
        if (!findStorage()) return;
        boolean verifying=empty==null?f.stage==Stage.VERIFY:empty.phase==BoxRun.Phase.VERIFY_EMPTY;
        f.status=(verifying?"复核入库 · ":empty==null?"已捡待存 · ":"存放空原料盒 · ")+store.p();
        var access=f.open(store,Mode.STORE);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {
            if (verifying) f.pause("入库待核实，未重复放盒 · "+store.p()+" · "+f.error);
            else nextStorage(f.error);
            return;
        }
        if (verifying) {
            if (!ItemStack.matches(f.menu.getSlot(storeSlot).getItem(),deposited)) {
                f.pause("储存区目标槽位已变化，未重复放盒 · "+store.p());return;
            }
            f.cargo.check();
            if (empty!=null) {
                f.order.notes.add("空原料盒入库 · 来自 "+empty.source.p()+" · "+store.p()+" 第 "+(storeSlot+1)+" 格");
            } else {
                f.order.deposit(store.p(),storeSlot);
                f.surplus.afterDeposit();
            }
            // The freshly re-opened container is already synchronized. Keep
            // it for the next case, still verifying every deposit separately.
            var sameStore=delivery==Delivery.FREIGHT && !f.freight.load().isEmpty()?store:null;
            if (sameStore==null) f.close();
            store=null;storeSlot=-1;
            full.clear();searched.clear();wait=0;
            deposited=ItemStack.EMPTY;
            if (empty!=null) {f.fetch.emptyStored();return;}
            var completed=delivery;
            kind=ItemStack.EMPTY;
            manifest=List.of();pressed=false;nextBox=completed==Delivery.MANUAL;pickup=null;
            delivery=Delivery.MANUAL;
            switch (completed) {
                case MANUAL -> f.stage=Stage.PLAN;
                case FREIGHT -> {f.freight.deposited();store=sameStore;}
                case STATION -> f.line.deposited();
            }
            f.checkpoint();
            var pending=f.order.clearCompleted(f.db);
            if (f.order.source.equals(AutoStock.lastSource)) {
                AutoStock.lastTicket=pending;
                if (pending==null) AutoStock.lastSource="";
            }
            return;
        }
        int inv=f.cargo.boxSlot;
        if (inv<0 || !(empty==null?Slots.boxMatches(f.cargo.inv.getItem(inv),kind,manifest):
                empty.matchesEmpty(f.cargo.inv.getItem(inv))))
            throw new IllegalStateException("未找到本单已捡盒，请检查背包");
        deposited=f.cargo.inv.getItem(inv).copy();
        storeSlot=-1;
        for (int i=0;i<f.menu.slots.size();i++) {
            var slot=f.menu.getSlot(i);
            if (!(slot.container instanceof net.minecraft.world.entity.player.Inventory) && slot.getItem().isEmpty()
                    && !f.surplus.reserved(store,i) && Slots.capacity(slot,deposited)>0) {storeSlot=i;break;}
        }
        if (storeSlot<0) {nextStorage("已满");return;}
        int src=Slots.playerSlot(f.menu,inv);
        f.cargo.move(f.mc,f.menu,src,storeSlot,1,false);
        if (!f.cargo.inv.getItem(inv).isEmpty() || !ItemStack.matches(f.menu.getSlot(storeSlot).getItem(),deposited))
            throw new IllegalStateException("入库结果需要核对 · "+store.p());
        f.cargo.boxSlot=-1;
        if (empty==null) f.stage=Stage.VERIFY;
        else empty.verifyEmpty();
        f.close();
        f.checkpoint();
    }
}
