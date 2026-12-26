package com.yg.autostock;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;

/** The protected floor includes personal items and verified drops awaiting separate storage. */
final class Cargo {
    final Inventory inv;
    final ItemStack[] original=new ItemStack[36], expected=new ItemStack[36];
    int hand;
    int boxSlot=-1;
    final BitSet sealed=new BitSet(36);
    int reservedHotbar=-1, reservedStorage=-1;
    Set<String> named=Set.of();
    String key(ItemStack stack) {
        if (!named.isEmpty()) {
            var target=ContainerList.key(stack);
            if (named.contains(target)) return target;
        }
        return Catalog.id(stack);
    }
    Map<String,Integer> manifest(List<ItemStack> stacks) {
        Map<String,Integer> out=new LinkedHashMap<>();
        for (ItemStack stack:stacks) if (!stack.isEmpty()) Rules.add(out,key(stack),stack.getCount());
        return out;
    }
    Cargo(Inventory inv) {
        this.inv=inv;
        int empty=-1;
        for (int i=0;i<36;i++) {
            original[i]=inv.getItem(i).copy();
            expected[i]=original[i].copy();
            if (i<9 && original[i].isEmpty()) empty=i;
        }
        hand=empty;
    }
    static int delta(ItemStack base, ItemStack live) {
        if (base.isEmpty()) return live.getCount();
        if (!Slots.same(base,live) || live.getCount()<base.getCount()) return -1;
        return live.getCount()-base.getCount();
    }
    int owned(int i) {
        if (i==boxSlot || sealed.get(i)) return 0;
        int n=delta(original[i],inv.getItem(i));
        if (n<0) throw new IllegalStateException("原有物品发生变化 · 背包第 "+(i+1)+" 格");
        return n;
    }
    boolean matchesExpected() {
        for (int i=0;i<36;i++) if (!ItemStack.matches(inv.getItem(i),expected[i])) return false;
        return true;
    }
    void check() {
        for (int i=0;i<36;i++) if (!ItemStack.matches(inv.getItem(i),expected[i]))
            throw new IllegalStateException("背包第 "+(i+1)+" 格与记录不符，请核对后继续");
    }
    // Refill mods may merge or move food while the player eats. Preserve the
    // exact component-aware order quantities and protect any refilled surplus.
    static ItemStack[] mealFloor(ItemStack[] floor,ItemStack[] expected,List<ItemStack> live,
                                 ItemStack food,ItemStack remainder,int eaten) {
        var ordered=new ItemStack[expected.length];
        Arrays.fill(ordered,ItemStack.EMPTY);
        var change=new HashMap<net.minecraft.world.item.ItemStackTemplate,Integer>();
        for (int i=0;i<ordered.length;i++) {
            var old=expected[i];var now=live.get(i);
            int cargo=delta(floor[i],old);
            if (cargo<0) return null;
            if (cargo>0) ordered[i]=old.copyWithCount(cargo);
            if (ItemStack.matches(old,now)) continue;
            if (!old.isEmpty()) {
                if (Meal.nutrition(old)<=0) return null;
                change.merge(CraftBalance.key(old),-old.getCount(),Integer::sum);
            }
            if (!now.isEmpty()) {
                if (Meal.nutrition(now)<=0 && !Slots.same(now,remainder)) return null;
                change.merge(CraftBalance.key(now),now.getCount(),Integer::sum);
            }
        }
        for (var e:change.entrySet()) {
            int n=e.getValue();
            if (n<0 && (!e.getKey().equals(CraftBalance.key(food)) || -n>eaten)) return null;
            if (n>0 && !remainder.isEmpty() && e.getKey().equals(CraftBalance.key(remainder)) &&
                    n>eaten*remainder.getCount()) return null;
        }
        var keep=CraftBalance.protect(ordered,live);
        if (keep==null) return null;
        for (int i=0;i<keep.length;i++) {
            var stack=live.get(i);
            keep[i]=stack.copyWithCount(stack.getCount()-keep[i].getCount());
        }
        return keep;
    }
    void afterMeal(ItemStack food,ItemStack remainder,int eaten) {
        var live=inventory();
        var floor=mealFloor(original,expected,live,food,remainder,eaten);
        if (floor==null) throw new IllegalStateException("进食后订单数量或其他物品有变化，请核对背包");
        for (int i=0;i<36;i++) {original[i]=floor[i];expected[i]=live.get(i).copy();}
    }
    void protectPickup(int i,int amount) {
        var stack=inv.getItem(i);
        if (i==boxSlot || amount<=0 || delta(expected[i],stack)!=amount || delta(original[i],stack)<amount)
            throw new IllegalStateException("拾取数量有变化，请核对背包");
        original[i]=stack.copyWithCount(original[i].getCount()+amount);
        expected[i]=stack.copy();
    }
    void depositPickup(Minecraft mc,AbstractContainerMenu menu,int i,int dest,int amount) {
        check();
        if (i==boxSlot || amount<=0 || original[i].getCount()<amount || !Slots.same(original[i],inv.getItem(i)))
            throw new IllegalStateException("杂物槽位有变化，未转存");
        Slots.move(mc,menu,Slots.playerSlot(menu,i),dest,amount,false);
        original[i]=original[i].copyWithCount(original[i].getCount()-amount);
        expected[i]=inv.getItem(i).copy();
        check();
    }
    List<ItemStack> inventory() {
        var list=new ArrayList<ItemStack>(36);
        for (int i=0;i<36;i++) list.add(inv.getItem(i));
        return list;
    }
    // Only after the workshop has verified all component-aware totals, including the grid.
    boolean alignWorkshop(List<ItemStack> live) {
        var protectedSlots=CraftBalance.protect(original,live);
        if (protectedSlots==null) return false; // a refill may have borrowed an original stack
        for (int i=0;i<36;i++) {
            original[i]=protectedSlots[i];
            expected[i]=live.get(i).copy();
        }
        return true;
    }
    // Explicit recovery only. Match personal stacks across moved/split slots, then
    // let the order reclaim its own surviving stacks and matching requested items.
    void rescan(Map<String,Integer> allowance) {
        var live=inventory();
        var floor=CraftBalance.protect(original,live,true);
        var owned=new HashMap<net.minecraft.world.item.ItemStackTemplate,Integer>();
        for (int i=0;i<36;i++) {
            var stack=expected[i];
            if (i==boxSlot || stack.isEmpty() || Catalog.box(stack)) continue;
            int n=delta(original[i],stack);
            if (n>0) owned.merge(CraftBalance.key(stack),n,Integer::sum);
        }
        int tracked=boxSlot;
        if (tracked>=0 && !ItemStack.matches(live.get(tracked),expected[tracked])) {
            tracked=-1;
            for (int i=0;i<36;i++) if (floor[i].isEmpty() && ItemStack.matches(live.get(i),expected[boxSlot])) {
                if (tracked>=0) throw new IllegalStateException("找到多个相同的任务盒，请核对");
                tracked=i;
            }
            if (tracked<0) throw new IllegalStateException("背包中没有上次确认的任务盒");
        }
        var left=new HashMap<>(allowance);
        int empty=-1;
        for (int i=0;i<36;i++) {
            ItemStack stack=live.get(i);
            if (i==tracked || sealed.get(i) && ItemStack.matches(stack,expected[i])) {
                floor[i]=ItemStack.EMPTY;continue;
            }
            if (stack.isEmpty()) {if (i<9) empty=i;continue;}
            // A skipped or unidentified box belongs to the player. Its contents
            // must never appear as loose cargo during a later recovery.
            if (Catalog.box(stack)) {floor[i]=stack.copy();continue;}
            int free=stack.getCount()-floor[i].getCount();
            if (free<=0) continue;
            var key=CraftBalance.key(stack);
            String id=key(stack);
            int known=owned.getOrDefault(key,0);
            int claim=(named.contains(id) || Slots.same(stack,Catalog.stack(id)))?left.getOrDefault(id,0):0;
            int keep=Math.min(free,Math.max(known,claim));
            owned.put(key,Math.max(0,known-keep));
            left.put(id,Math.max(0,left.getOrDefault(id,0)-keep));
            floor[i]=keep==stack.getCount()?ItemStack.EMPTY:stack.copyWithCount(stack.getCount()-keep);
        }
        boxSlot=tracked;
        hand=empty;
        for (int i=0;i<36;i++) {
            original[i]=floor[i];expected[i]=live.get(i).copy();
        }
    }
    int pickup(ItemStack kind,List<ItemStack> content) {
        int found=-1;
        for (int i=0;i<36;i++) {
            var live=inv.getItem(i);
            if (!ItemStack.matches(live,expected[i])) {
                if (found<0 && expected[i].isEmpty() && live.getCount()==1 && Slots.boxMatches(live,kind,content)) found=i;
                else throw new IllegalStateException("无法核实背包变化，请检查第 "+(i+1)+" 格");
            }
        }
        if (found>=0) {
            boxSlot=found;
            expected[found]=inv.getItem(found).copy();
        }
        return found;
    }
    int free() {
        int n=0;
        for (int i=0;i<36;i++) if (inv.getItem(i).isEmpty()) n++;
        return n;
    }
    int room(ItemStack s) {
        int total=0;
        for (int i=0;i<36;i++) if (i!=boxSlot) total+=Slots.room(inv.getItem(i),s);
        if (free()>0) total-=s.getMaxStackSize();
        return Math.max(0,total);
    }
    Map<String,Integer> loose() {
        Map<String,Integer> out=new LinkedHashMap<>();
        for (int i=0;i<36;i++) if (owned(i)>0) Rules.add(out,key(inv.getItem(i)),owned(i));
        return out;
    }
    int retain(String id,int n) {
        check();
        int left=n;
        for (int i=0;i<36 && left>0;i++) {
            var stack=inv.getItem(i);
            if (stack.isEmpty() || !key(stack).equals(id)) continue;
            int kept=Math.min(left,owned(i));
            if (kept>0) original[i]=stack.copyWithCount(original[i].getCount()+kept);
            left-=kept;
        }
        return n-left;
    }
    // Borrow a hotbar slot for one use, then restore it even if the action is rejected.
    boolean useOne(Minecraft mc,int slot,Runnable action) {
        check();
        var menu=mc.player.inventoryMenu;
        if (mc.player.containerMenu!=menu || !menu.getCarried().isEmpty() || slot<0 || owned(slot)<1)
            throw new IllegalStateException("待使用的物品或背包已变化");
        int selected=inv.getSelectedSlot(),hot=slot<9?slot:selected;
        int index=Slots.playerSlot(menu,slot);
        var before=inv.getItem(slot).copy();
        if (slot>=9) mc.gameMode.handleContainerInput(menu.containerId,index,hot,ContainerInput.SWAP,mc.player);
        try {
            inv.setSelectedSlot(hot);
            if (!ItemStack.matches(inv.getItem(hot),before)) throw new IllegalStateException("切换手持物失败");
            action.run();
        } finally {
            inv.setSelectedSlot(selected);
            if (slot>=9 && mc.player.containerMenu==menu)
                mc.gameMode.handleContainerInput(menu.containerId,index,hot,ContainerInput.SWAP,mc.player);
        }
        var after=before.copyWithCount(before.getCount()-1);
        boolean used=ItemStack.matches(inv.getItem(slot),after);
        if (used) expected[slot]=after;
        check();
        return used;
    }
    int indexOf(String id) {
        if (!named.isEmpty()) {
            int best=-1;
            for (int i=0;i<36;i++) if (owned(i)>0 && key(inv.getItem(i)).equals(id)) {
                if (original[i].isEmpty()) return i;
                best=i;
            }
            return best;
        }
        return ingredient(inventory(),original,id,boxSlot);
    }
    // Free the smallest job-only stack first. A player's partial stack never frees a slot.
    static int ingredient(List<ItemStack> live,ItemStack[] floor,String id,int skip) {
        int best=-1,smallest=Integer.MAX_VALUE;
        for (int i=0;i<live.size();i++) {
            ItemStack stack=live.get(i);
            if (i==skip || stack.isEmpty() || !Catalog.id(stack).equals(id) || delta(floor[i],stack)<=0) continue;
            int cost=floor[i].isEmpty()?stack.getCount():Integer.MAX_VALUE-1;
            if (cost<smallest) {smallest=cost;best=i;}
        }
        return best;
    }
    int destination(AbstractContainerMenu m,ItemStack s,int min) {
        int available=-1;
        for (int i=0;i<m.slots.size();i++) {
            Slot slot=m.getSlot(i);
            if (!(slot.container instanceof Inventory) || (slot.getContainerSlot()==hand && slot.getItem().isEmpty()) ||
                    slot.getContainerSlot()==reservedHotbar || slot.getContainerSlot()==reservedStorage || slot.getContainerSlot()>=36
                    || Slots.capacity(slot,s)<min) continue;
            if (!slot.getItem().isEmpty()) return i;
            if (available<0) available=i;
        }
        return free()<=1 ? -1 : available;
    }
    void move(Minecraft mc, AbstractContainerMenu menu,int src,int dest,int amount,boolean result) {
        check();
        var from=menu.getSlot(src);
        var to=menu.getSlot(dest);
        if (from.container instanceof Inventory && from.getContainerSlot()!=boxSlot &&
                owned(from.getContainerSlot())<amount) throw new IllegalStateException("转移会动用玩家原有物品");
        Slots.move(mc,menu,src,dest,amount,result);
        for (var slot : List.of(from,to)) if (slot.container instanceof Inventory) {
            int i=slot.getContainerSlot();
            expected[i]=inv.getItem(i).copy();
        }
        check();
    }
    void feed(Minecraft mc,AbstractContainerMenu menu,int invSlot,int dest) {
        if (!sealed.get(invSlot) || !original[invSlot].isEmpty() || boxSlot>=0 ||
                Slots.fullCase(inv.getItem(invSlot)).isEmpty())
            throw new IllegalStateException("待投盒未核实");
        boxSlot=invSlot;
        try {move(mc,menu,Slots.playerSlot(menu,invSlot),dest,1,false);}
        finally {boxSlot=-1;}
    }
    /** Reserve at least one pickup slot, including when the initial hotbar is full. */
    void emptyHand(Minecraft mc,Runnable action) {
        check();
        int prev=inv.getSelectedSlot();
        int empty=hand;
        if (empty<0 || !inv.getItem(empty).isEmpty()) {
            empty=-1;
            for (int i=0;i<9;i++) if (inv.getItem(i).isEmpty()) {empty=i;break;}
        }
        var m=mc.player.inventoryMenu;
        if (mc.player.containerMenu!=m || !m.getCarried().isEmpty() || free()==0)
            throw new IllegalStateException("请留出捡盒空位并关闭容器");
        int temp=-1;
        if (empty<0) {
            temp=Slots.playerSlot(m,inv.getFreeSlot());
            mc.gameMode.handleContainerInput(m.containerId,temp,prev,ContainerInput.SWAP,mc.player);
        } else inv.setSelectedSlot(empty);
        try {
            if (!mc.player.getMainHandItem().isEmpty()) throw new IllegalStateException("未能切换空手");
            action.run();
        } finally {
            inv.setSelectedSlot(prev);
            if (temp>=0) mc.gameMode.handleContainerInput(m.containerId,temp,prev,ContainerInput.SWAP,mc.player);
        }
        check();
    }
}
