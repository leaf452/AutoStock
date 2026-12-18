package com.yg.autostock;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.ItemContainerContents;

/** Exact transfers. Never shift-click through the player's own stacks and never drop outside. */
final class Slots {
    static AbstractContainerMenu synced;
    static long syncSerial;
    static long slotSerial;
    static int pickupId=-1;
    static boolean same(ItemStack a, ItemStack b) { return ItemStack.isSameItemSameComponents(a,b); }
    static List<ItemStack> container(AbstractContainerMenu menu) {
        List<ItemStack> list=new ArrayList<>();
        for (Slot slot : menu.slots) if (!(slot.container instanceof Inventory)) list.add(slot.getItem().copy());
        return list;
    }
    static Map<String,Integer> counts(List<ItemStack> list) {
        Map<String,Integer> m=new LinkedHashMap<>();
        for (ItemStack s : list) if (!s.isEmpty()) Rules.add(m,Catalog.id(s),s.getCount());
        return m;
    }
    static List<ItemStack> contents(ItemStack box) {
        var copy=net.minecraft.core.NonNullList.withSize(27,ItemStack.EMPTY);
        box.getOrDefault(DataComponents.CONTAINER,ItemContainerContents.EMPTY).copyInto(copy);
        return copy;
    }
    static String fullCase(ItemStack box) {
        if (box.isEmpty() || !Catalog.box(box)) return "";
        return fullCase(contents(box));
    }
    private static String fullCase(List<ItemStack> contents) {
        ItemStack first=contents.getFirst();
        if (first.isEmpty()) return "";
        int max=first.getMaxStackSize();
        for (ItemStack stack:contents)
            if (stack.isEmpty() || stack.getCount()!=max || !same(first,stack)) return "";
        return Catalog.id(first);
    }
    static Map<String,Integer> cases(List<ItemStack> stacks) {
        Map<String,Integer> result=new LinkedHashMap<>();
        for (ItemStack box:stacks) {
            if (box.isEmpty() || !Catalog.box(box)) continue;
            var inside=contents(box);
            String id=fullCase(inside);
            if (!id.isEmpty()) Rules.add(result,id,inside.size()*inside.getFirst().getCount()*box.getCount());
        }
        return result;
    }
    static Map<String,Integer> supply(List<ItemStack> stacks,Warehouse.Mode mode) {
        if (mode!=Warehouse.Mode.NORMAL) return counts(stacks);
        Map<String,Integer> result=new LinkedHashMap<>();
        for (ItemStack stack : stacks) {
            if (stack.isEmpty()) continue;
            if (!Catalog.box(stack)) Rules.add(result,Catalog.id(stack),stack.getCount());
            else {
                var inner=counts(contents(stack));
                inner.forEach((key,n)->Rules.add(result,key,n));
            }
        }
        return result;
    }
    static int playerSlot(AbstractContainerMenu menu,int inv) {
        for (int i=0;i<menu.slots.size();i++) {
            Slot slot=menu.getSlot(i);
            if (slot.container instanceof Inventory && slot.getContainerSlot()==inv) return i;
        }
        throw new IllegalStateException("找不到背包槽位 "+inv);
    }
    static boolean sameStacks(List<ItemStack> a,List<ItemStack> b) {
        return a.size()==b.size() && ItemStack.listMatches(a,b);
    }
    static boolean boxMatches(ItemStack box,ItemStack type,List<ItemStack> manifest) {
        if (box.isEmpty() || !Catalog.box(box) || !ItemStack.isSameItem(box,type)) return false;
        var data=box.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
        return sameStacks(data.nonEmptyItemCopyStream().toList(),manifest.stream().filter(s->!s.isEmpty()).toList());
    }
    static int capacity(Slot slot,ItemStack s) {
        ItemStack now=slot.getItem();
        return slot.mayPlace(s) && (now.isEmpty() || same(now,s)) ?
                Math.max(0,Math.min(s.getMaxStackSize(),slot.getMaxStackSize(s))-now.getCount()):0;
    }
    static int room(ItemStack now, ItemStack s) {
        return now.isEmpty()?s.getMaxStackSize() : same(now,s) ? Math.max(0,s.getMaxStackSize()-now.getCount()) : 0;
    }
    static int destination(AbstractContainerMenu m, ItemStack s, boolean toPlayer, int skip) {
        int free=-1;
        for (int i=0;i<m.slots.size();i++) {
            Slot slot=m.getSlot(i);
            if ((slot.container instanceof Inventory)!=toPlayer) continue;
            if (toPlayer && (slot.getContainerSlot()==skip || slot.getContainerSlot()>=36)) continue;
            if (capacity(slot,s)==0) continue;
            if (!slot.getItem().isEmpty()) return i;
            if (free<0) free=i;
        }
        return free;
    }
    static void click(Minecraft mc, AbstractContainerMenu m,int idx,int button) {
        if (mc.player.containerMenu!=m || idx<0) throw new IllegalStateException("容器已改变");
        mc.gameMode.handleContainerInput(m.containerId,idx,button,ContainerInput.PICKUP,mc.player);
    }
    record Tap(int index, int button) {}
    static List<Tap> taps(int src,int dest,int have,int n,boolean output) {
        if (src<0 || dest<0 || src==dest || n<1 || n>have || output && n!=have)
            throw new IllegalArgumentException("转移数量或槽位错误");
        int half=(have+1)/2;
        int take=(!output && n<=half)?half:have;
        List<Tap> actions=new ArrayList<>();
        actions.add(new Tap(src,take==have?0:1));
        if (take-n<=n) {
            for(int i=n;i<take;i++) actions.add(new Tap(src,1));
            actions.add(new Tap(dest,0));
        } else {
            for(int i=0;i<n;i++) actions.add(new Tap(dest,1));
            actions.add(new Tap(src,0));
        }
        return actions;
    }
    static void move(Minecraft mc, AbstractContainerMenu m, int src, int dst, int n, boolean output) {
        if (!m.getCarried().isEmpty() || src<0 || dst<0) throw new IllegalStateException("请检查光标或背包空位");
        Slot from=m.getSlot(src),to=m.getSlot(dst);
        ItemStack stack=from.getItem().copy();
        int before=to.getItem().getCount();
        if (n<=0 || n>stack.getCount() || n>capacity(to,stack) || !from.mayPickup(mc.player))
            throw new IllegalStateException("数量、组件或槽位权限不符");
        var ops=taps(src,dst,stack.getCount(),n,output);
        for (int i=0;i<ops.size();i++) {
            Tap t=ops.get(i);
            click(mc,m,t.index,t.button);
            if (i==0 && (m.getCarried().isEmpty() || !same(m.getCarried(),stack)))
                throw new IllegalStateException("拾取槽位未按预期完成");
        }
        if (!m.getCarried().isEmpty() || !same(stack,to.getItem()) || to.getItem().getCount()!=before+n
                || (!output && from.getItem().getCount()!=stack.getCount()-n))
            throw new IllegalStateException("转移结果不确定，请核对光标和槽位");
    }
}
