package com.yg.autostock;

import java.util.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;

/** A workbench preview is not an owned stack. Only the inputs and the player bag count. */
final class CraftBalance {
    private final Map<ItemStackTemplate,Integer> counts=new HashMap<>();
    static ItemStackTemplate key(ItemStack stack) {
        return ItemStackTemplate.fromNonEmptyStack(stack,1);
    }
    CraftBalance(Collection<ItemStack> inventory, Collection<ItemStack> grid) {
        for (var s:inventory) add(s,s.getCount());
        for (var s:grid) add(s,s.getCount());
    }
    private void add(ItemStack s,int n) {
        if (!s.isEmpty() && n!=0) counts.merge(key(s),n,Integer::sum);
    }
    boolean same(CraftBalance other) {return counts.equals(other.counts);}
    CraftBalance plus(Map<ItemStackTemplate,Integer> picked) {
        if (picked.isEmpty()) return this;
        var result=new CraftBalance(List.of(),List.of());
        result.counts.putAll(counts);
        picked.forEach((key,n)->result.counts.merge(key,n,Integer::sum));
        return result;
    }
    int count(ItemStack s) {return counts.getOrDefault(key(s),0);}
    /** Returns -1 until *all* changes correspond to the same integral number of crafts. */
    int applications(CraftBalance now,List<ItemStack> inputs,ItemStack output,int limit) {
        int gain=now.count(output)-count(output);
        int n=gain/output.getCount();
        if (gain<0 || gain%output.getCount()!=0 || n>limit) return -1;
        if (n==0) return same(now)?0:-1;
        var expected=new HashMap<>(counts);
        for (var s:inputs) if (!s.isEmpty()) {
            if (expected.merge(key(s),-n,Integer::sum)<0) return -1;
            var rem=s.getItem().getCraftingRemainder();
            if (rem!=null) expected.merge(rem.withCount(1),n*rem.count(),Integer::sum);
        }
        expected.merge(key(output),gain,Integer::sum);
        expected.values().removeIf(v->v==0);
        return expected.equals(now.counts)?n:-1;
    }
    /** Keep the original stacks protected even after a sort, merge or split. */
    static ItemStack[] protect(ItemStack[] original,List<ItemStack> live) {
        return protect(original,live,false);
    }
    static ItemStack[] protect(ItemStack[] original,List<ItemStack> live,boolean acceptMissing) {
        var left=new CraftBalance(Arrays.asList(original),List.of()).counts;
        var floor=new ItemStack[original.length];
        Arrays.fill(floor,ItemStack.EMPTY);
        for (int pass=0;pass<2;pass++) for (int i=0;i<original.length;i++) {
            var stack=live.get(i);
            if (stack.isEmpty() || pass==0 && !Slots.same(original[i],stack)) continue;
            var key=key(stack);
            int n=left.getOrDefault(key,0);
            int keep=Math.min(n, (pass==0?Math.min(original[i].getCount(),stack.getCount()):stack.getCount())-floor[i].getCount());
            if (keep<=0) continue;
            floor[i]=stack.copyWithCount(floor[i].getCount()+keep);
            if (n==keep) left.remove(key); else left.put(key,n-keep);
        }
        return acceptMissing || left.isEmpty()?floor:null;
    }
}
