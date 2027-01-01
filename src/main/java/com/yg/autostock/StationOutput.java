package com.yg.autostock;

import java.util.*;
import net.minecraft.world.item.ItemStack;

/** Match only a newly occupied slot in the output chest. Never infer ownership by type alone. */
final class StationOutput {
    record Parcel(ItemStack kind,List<ItemStack> contents,Map<String,Integer> counts) {}
    private List<ItemStack> baseline=List.of();
    final Map<Integer,Parcel> pending=new LinkedHashMap<>();
    final Map<Integer,Parcel> carried=new LinkedHashMap<>();
    private Parcel waiting;

    boolean canPark() {return waiting==null && carried.isEmpty();}
    boolean empty() {return canPark() && pending.isEmpty();}
    void reset() {waiting=null;baseline=List.of();pending.clear();carried.clear();}
    boolean space() {return baseline.stream().anyMatch(ItemStack::isEmpty);}
    void begin(List<ItemStack> stacks) {
        if (!empty()) throw new IllegalStateException("上次出盒尚未核实");
        baseline=new ArrayList<>(stacks);
    }
    void expect(ItemStack kind,List<ItemStack> contents,Map<String,Integer> counts) {
        if (waiting!=null || !space() || counts.isEmpty()) throw new IllegalStateException("合成站出盒记录有冲突");
        waiting=new Parcel(kind.copy(),contents.stream().map(ItemStack::copy).toList(),Map.copyOf(counts));
    }
    boolean verify(List<ItemStack> now) {
        if (waiting==null || now.size()!=baseline.size()) throw new IllegalStateException("3 号箱记录已变化");
        int slot=-1;
        for (int i=0;i<now.size();i++) {
            var before=baseline.get(i);var live=now.get(i);
            if (ItemStack.matches(before,live)) continue;
            if (slot>=0 || !before.isEmpty() || live.getCount()!=1 ||
                    !Slots.boxMatches(live,waiting.kind,waiting.contents))
                throw new IllegalStateException("3 号箱有其他变化，未取货 · 第 "+(i+1)+" 格");
            slot=i;
        }
        if (slot<0) return false;
        baseline.set(slot,now.get(slot).copy());pending.put(slot,waiting);waiting=null;
        return true;
    }
    void check(List<ItemStack> now) {
        if (!Slots.sameStacks(baseline,now)) throw new IllegalStateException("3 号箱内容已变化，未继续取货");
    }
    void picked(int slot,int inv) {
        baseline.set(slot,ItemStack.EMPTY);
        carried.put(inv,pending.remove(slot));
    }
}
