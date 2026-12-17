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
    final Fulfill f;
    Machine machine;
    final Set<Machine> skipped=new HashSet<>();
    final Set<P> full=new HashSet<>();
    final Set<Long> searched=new HashSet<>();
    List<ItemStack> manifest=List.of();
    ItemStack kind=ItemStack.EMPTY, deposited=ItemStack.EMPTY;
    private boolean verifyLoad, pressed, nextBox;
    private int wait, storeSlot=-1;
    private BoxPickup pickup;
    private Node store;
    Shipping(Fulfill f) {this.f=f;}
    String location() {
        return (machine==null?"":"装盒 "+machine.box()+" · 音符盒 "+machine.note()+
                (pressed?" · 已触发":""))+(store==null?"":" · 入库 "+store.p());
    }
    boolean loaded() {return !f.order.boxed.isEmpty();}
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
    boolean hasRoomForCargo() {
        for (int i=0;i<36;i++) {
            var s=f.cargo.inv.getItem(i);
            if (f.cargo.owned(i)>0 && f.ready.getOrDefault(f.cargo.key(s),0)>0 && roomFor(s)>0) return true;
        }
        return false;
    }
    void resume() {
        wait=0;
        if (f.stage==Stage.STORE && store==null) {full.clear();searched.clear();}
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
        if (machine!=null) return true;
        machine=f.wh.machines.stream().filter(m->!skipped.contains(m))
                .min(Comparator.comparingDouble(m->m.box().dist(f.mc.player.position()))).orElse(null);
        if (machine==null) {f.pause("没有可用的空盒，请检查打包机");return false;}
        return true;
    }
    private void unavailable(String why) {
        if (f.menu!=null) f.close();
        if (loaded() || nextBox) {f.pause(why+" · "+machine.box());return;}
        f.order.notes.add("跳过打包机 "+machine.box()+" · "+why);
        skipped.add(machine); machine=null;
    }
    void load() {
        if (!select()) return;
        P p=machine.box();
        f.status=(verifyLoad?"复核装盒 · ":"混装 · ")+p;
        if (nextBox && f.level.hasChunkAt(p.pos()) && !(f.level.getBlockState(p.pos()).getBlock() instanceof ShulkerBoxBlock)) {
            if (++wait>120) f.pause("打包机未补空盒 · "+p+"，不会重复触发");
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
            if (!Slots.counts(stacks).isEmpty()) {unavailable("盒内已有其他物品");return;}
            manifest=stacks;
            kind=new ItemStack(f.level.getBlockState(p.pos()).getBlock().asItem());
            wait=0; nextBox=false;
        } else check();
        if (verifyLoad) {
            verifyLoad=false;f.close();
            f.stage=Stage.PLAN;f.checkpoint();return;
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
                f.delay=2;
                return;
            }
        }
        if (!loaded()) {f.pause("本单物品无法装入空盒 · "+p);return;}
        f.close();verifyLoad=true;
    }
    void eject() {
        if (pressed) {f.stage=Stage.PICKUP;return;}
        if (machine==null || !loaded()) throw new IllegalStateException("没有可推出的装货盒");
        var note=machine.note();
        f.status="空手触发音符盒 · "+note;
        if (f.cargo.free()<1) {f.pause("请留出一个捡盒空位");return;}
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
        if (!pressed) throw new IllegalStateException("未确认打包机触发状态");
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
        if (!f.paused && ++wait>300) f.pause("尚未确认捡盒 · "+machine.box()+"，请检查出盒位置，继续时不会再次触发");
    }
    private boolean findStorage() {
        if (store!=null) return true;
        var found=f.wh.discover(f.level,f.wh.areas,true);
        store=found.targets.values().stream().map(ScanTarget::node).filter(n->!full.contains(n.p()))
                .min(Comparator.comparingDouble(n->n.dist(f.mc.player.position()))).orElse(null);
        if (store!=null) {f.walk.stop();return true;}
        for (var entry:found.unloaded.entrySet()) if (!searched.contains(entry.getKey())) {
            f.status="前往存储区 · "+entry.getValue();
            if (!f.walk.near(entry.getValue(),4)) searched.add(entry.getKey());
            return false;
        }
        f.pause("存储区已满或不可用，盒子已保留，请腾空后继续");
        return false;
    }
    private void nextStorage(String cause) {
        f.order.notes.add("换存储容器 · "+store.p()+" · "+cause);
        full.add(store.p()); store=null;
        if (f.menu!=null) f.close();
    }
    void store() {
        if (!findStorage()) return;
        boolean verifying=f.stage==Stage.VERIFY;
        f.status=(verifying?"复核入库 · ":"已捡待存 · ")+store.p();
        var access=f.open(store,Mode.STORE);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {
            if (verifying) f.pause("入库待核实，未重复放盒 · "+store.p()+" · "+f.error);
            else nextStorage(f.error);
            return;
        }
        if (verifying) {
            check();
            f.cargo.check();
            f.order.deposit(store.p(),storeSlot);
            f.surplus.afterDeposit();
            f.close();
            store=null;storeSlot=-1;
            full.clear();searched.clear();wait=0;
            kind=ItemStack.EMPTY;deposited=ItemStack.EMPTY;
            manifest=List.of();pressed=false;nextBox=true;pickup=null;
            f.stage=Stage.PLAN; f.checkpoint();return;
        }
        int inv=f.cargo.boxSlot;
        if (inv<0 || !Slots.boxMatches(f.cargo.inv.getItem(inv),kind,manifest))
            throw new IllegalStateException("未找到本单已捡盒，请检查背包");
        deposited=f.cargo.inv.getItem(inv).copy();
        storeSlot=Slots.destination(f.menu,deposited,false,-1);
        if (storeSlot<0) {nextStorage("已满");return;}
        int src=Slots.playerSlot(f.menu,inv);
        f.cargo.move(f.mc,f.menu,src,storeSlot,1,false);
        if (!f.cargo.inv.getItem(inv).isEmpty() || !ItemStack.matches(f.menu.getSlot(storeSlot).getItem(),deposited))
            throw new IllegalStateException("入库结果需要核对 · "+store.p());
        f.cargo.boxSlot=-1;
        f.stage=Stage.VERIFY;
        f.close();
        f.checkpoint();
    }
}
