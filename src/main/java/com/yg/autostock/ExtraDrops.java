package com.yg.autostock;

import java.util.*;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Fulfill.Stage;

/** A pickup packet and a matching, component-exact inventory increase are both required.
 * Protect those units from recipes and orders until they reach a separate storage slot. */
final class ExtraDrops {
    private final Fulfill f;
    private final Map<ItemStackTemplate,Integer> receipts=new LinkedHashMap<>();
    private final Map<ItemStackTemplate,Integer> atTable=new LinkedHashMap<>();
    private final ItemStack[] marked=new ItemStack[36];
    private final Set<Node> tried=new HashSet<>();
    private final Set<Long> searched=new HashSet<>();
    private final Map<Integer,ItemStack> changed=new LinkedHashMap<>();
    private Node target;
    private boolean running,verify;
    private int lastPickup,waiting;
    ExtraDrops(Fulfill f) {
        this.f=f;Arrays.fill(marked,ItemStack.EMPTY);
    }
    boolean running() {return running;}
    int reservedFood(int slot) {return marked[slot].getCount();}
    boolean pendingAtTable() {return !atTable.isEmpty() || !receipts.isEmpty();}
    CraftBalance includingPickups(CraftBalance expected) {return expected.plus(receipts);}
    void balanced() {
        receipts.forEach((key,n)->atTable.merge(key,n,Integer::sum));
        receipts.clear();
    }
    // A refill mod can move inputs between slots. Wait until the grid is empty
    // and the protected player stacks have been realigned before claiming anything.
    void tableCleared() {
        var cargo=f.cargo;
        for (var e:atTable.entrySet()) {
            int left=e.getValue();
            for (int i=0;i<36 && left>0;i++) {
                var stack=cargo.inv.getItem(i);
                if (stack.isEmpty() || !e.getKey().equals(CraftBalance.key(stack))) continue;
                int n=Math.min(left,cargo.owned(i));
                if (n==0) continue;
                if (f.db.cfg.storeDrops) marked[i]=withPickup(i,stack,n);
                cargo.original[i]=stack.copyWithCount(cargo.original[i].getCount()+n);
                left-=n;
                e.setValue(left);
            }
            if (left>0) throw new IllegalStateException("合成期间拾取物品未能核实");
        }
        atTable.clear();
    }
    private boolean held() {return Arrays.stream(marked).anyMatch(s->!s.isEmpty());}
    boolean needsSpace() {return f.db.cfg.storeDrops && held() && f.cargo.free()<=1;}
    private boolean jobBox(ItemStack s) {
        if (!Catalog.box(s)) return false;
        var borrowed=f.fetch.box;
        if (borrowed!=null && ItemStack.isSameItem(s,borrowed.kind)) return true;
        return f.stage==Stage.PICKUP && ItemStack.isSameItem(s,f.ship.kind);
    }
    void received(ItemStack stack,int count) {
        if (jobBox(stack) || count>stack.getMaxStackSize()) return;
        receipts.merge(CraftBalance.key(stack),count,Integer::sum);
        lastPickup=f.tick;
    }
    private ItemStack withPickup(int i,ItemStack live,int n) {
        if (!marked[i].isEmpty() && !Slots.same(marked[i],live)) throw new IllegalStateException("杂物所在格已变化");
        return live.copyWithCount(marked[i].getCount()+n);
    }
    private boolean observe() {
        var gains=new LinkedHashMap<ItemStackTemplate,Integer>();
        int[] delta=new int[36];
        for (int i=0;i<36;i++) {
            var live=f.cargo.inv.getItem(i);
            var old=f.cargo.expected[i];
            if (ItemStack.matches(live,old) || old.isEmpty() && jobBox(live)) continue;
            int n=Cargo.delta(old,live);
            if (n<=0 || i==f.cargo.boxSlot) return true; // normal integrity checks handle losses or substitutions
            delta[i]=n;
            gains.merge(CraftBalance.key(live),n,Integer::sum);
        }
        if (gains.isEmpty()) {waiting=0;return true;}
        if (!gains.equals(receipts)) {
            if (++waiting<=6) return false; // inventory and pickup packets can straddle ticks
            return true;
        }
        for (int i=0;i<36;i++) if (delta[i]>0) {
            var extra=f.db.cfg.storeDrops?withPickup(i,f.cargo.inv.getItem(i),delta[i]):ItemStack.EMPTY;
            f.cargo.protectPickup(i,delta[i]);
            marked[i]=extra;
        }
        receipts.clear();waiting=0;
        return true;
    }
    private boolean canLeave() {
        if (!f.betweenMenus() || f.fetch.box!=null || f.cargo.boxSlot>=0 || f.mc.player.isUsingItem() ||
                !f.mc.player.inventoryMenu.getCarried().isEmpty()) return false;
        return switch (f.stage) {
            case PLAN, LOAD, EJECT -> true;
            case TAKE -> f.fetch.phase==CollectionRun.Phase.OPEN;
            case CRAFT -> !f.workshop.busy();
            // Let Shipping claim a box that arrived together with the last loose drop.
            case PICKUP -> f.cargo.free()==0 && f.cargo.matchesExpected();
            default -> false;
        };
    }
    boolean beforeStep() {
        if (f.tick-lastPickup>60) receipts.clear();
        if (f.stage==Stage.CRAFT && f.workshop.busy()) return true;
        if (!running && !held() && receipts.isEmpty() && waiting==0 && f.cargo.matchesExpected()) return true;
        if (!observe()) return false;
        if (!f.db.cfg.storeDrops) {
            if (held()) Arrays.fill(marked,ItemStack.EMPTY);
            // Verify any transfer already sent before yielding back to the order.
            if (running && !changed.isEmpty()) verify=true;
        }
        if (!running && held() && canLeave()) {
            f.cargo.check();f.resetAccess();running=true;resume();
        }
        if (!running) return true;
        f.cargo.check();store();return false;
    }
    void resume() {tried.clear();searched.clear();}

    void skip() {
        var held=f.cargo.manifest(Arrays.asList(marked));
        f.order.skipped.add((verify?"复核杂物":"转存杂物")+(target==null?"":" · "+target.p())+
                (held.isEmpty()?"":" · 待转存 "+Order.describe(held))+" · 未核实的杂物不计入库");
        // The surviving units are already in cargo.original. Keep that floor.
        Arrays.fill(marked,ItemStack.EMPTY);
        running=verify=false;target=null;changed.clear();
        rescan();
    }

    void rescan() {
        receipts.clear();atTable.clear();waiting=0;resume();
        for (int i=0;i<36;i++) {
            if (marked[i].isEmpty()) continue;
            if (!ItemStack.matches(f.cargo.inv.getItem(i),f.cargo.expected[i])) {
                f.order.notes.add("强行继续 · 第 "+(i+1)+" 格有变化，取消该格杂物转存");
                marked[i]=ItemStack.EMPTY;
            }
        }
    }
    private boolean select() {
        if (target!=null) return true;
        var found=f.wh.discover(f.level,f.wh.areas,true);
        target=found.targets.values().stream().map(ScanTarget::node).filter(n->!tried.contains(n))
                .min(Comparator.comparingDouble(n->n.dist(f.mc.player.position()))).orElse(null);
        if (target!=null) {f.walk.stop();return true;}
        for (var entry:found.unloaded.entrySet()) if (!searched.contains(entry.getKey())) {
            f.status="前往储存区 · 转存杂物";
            if (!f.walk.near(entry.getValue(),4)) searched.add(entry.getKey());
            return false;
        }
        f.pause("储存区没有可用杂物槽，物品仍在背包，请腾空后继续");
        return false;
    }
    private int destination(ItemStack stack) {
        int empty=-1;
        for (int i=0;i<f.menu.slots.size();i++) {
            var slot=f.menu.getSlot(i);
            if (slot.container instanceof Inventory || f.surplus.reserved(target,i) || Slots.capacity(slot,stack)<=0)
                continue;
            if (!slot.getItem().isEmpty()) return i;
            if (empty<0) empty=i;
        }
        return empty;
    }
    private void store() {
        if (!held() && changed.isEmpty()) {
            if (f.menu!=null) f.close();
            running=false;target=null;f.resetAccess();return;
        }
        if (!select()) return;
        f.status=(verify?"复核杂物 · ":"转存杂物 · ")+target.p();
        var access=f.open(target,Mode.STORE);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {
            if (!changed.isEmpty()) {f.pause("杂物转存待核对 · "+target.p());return;}
            tried.add(target);target=null;return;
        }
        for (var e:changed.entrySet()) if (!ItemStack.matches(f.menu.getSlot(e.getKey()).getItem(),e.getValue())) {
            f.pause("杂物转存槽位变化，未重复存放 · "+target.p()+" 第 "+(e.getKey()+1)+" 格");return;
        }
        if (verify) {
            f.close();verify=false;changed.clear();target=null;
            if (!held()) running=false;
            f.checkpoint();return;
        }
        for (int i=0;i<36;i++) {
            var stack=marked[i];
            if (stack.isEmpty()) continue;
            int slot=destination(stack);
            if (slot<0) continue;
            if (!Slots.same(stack,f.cargo.inv.getItem(i)) || f.cargo.original[i].getCount()<stack.getCount()) {
                f.pause("背包杂物数量或名称发生变化，未转存");return;
            }
            int n=Math.min(stack.getCount(),Slots.capacity(f.menu.getSlot(slot),stack));
            f.cargo.depositPickup(f.mc,f.menu,i,slot,n);
            changed.put(slot,f.menu.getSlot(slot).getItem().copy());
            marked[i]=stack.copyWithCount(stack.getCount()-n);
            f.order.notes.add("转存杂物 · "+Catalog.label(ContainerList.key(stack))+" × "+n+
                    " · "+target.p()+" 第 "+(slot+1)+" 格");
            f.delay=2;return;
        }
        if (held()) tried.add(target);
        f.close();verify=!changed.isEmpty();
        if (!verify) target=null;
    }
}
