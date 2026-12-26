package com.yg.autostock;

import java.util.*;
import net.minecraft.world.item.ItemStack;
import static com.yg.autostock.Planner.*;
import static com.yg.autostock.Rules.add;

/** Plan an ordered sequence of real, bag-sized crafts before committing any cases.
 * Only the sum of the actual withdrawals, never the output count, determines the feeds. */
final class StationPlan {
    final Deque<Batch> batches=new ArrayDeque<>();
    final Map<String,Integer> materials=new LinkedHashMap<>();
    final String item;
    private Planner planner;
    private List<ItemStack> bag;
    private final ItemStack[] floor;
    private final int hand;
    private Map<String,Integer> loose;
    private int remaining;
    int produced;
    String issue="";
    Set<String> shortfalls() {return planner.shortfalls();}
    static boolean large(int need,int unit,int stock,int onHand) {
        return large(need,unit,stock,onHand,4);
    }
    static boolean large(int need,int unit,int stock,int onHand,int boxes) {
        return (long)need-stock-onHand>(long)boxes*unit;
    }
    StationPlan(String item,int need,Planner planner,List<ItemStack> bag,ItemStack[] floor,int hand,
                Map<String,Integer> loose) {
        this.item=item;remaining=need;this.planner=planner;
        this.bag=bag.stream().map(ItemStack::copy).toList();
        this.floor=floor;this.hand=hand;this.loose=loose;
    }
    // One bounded planning step per client tick. Keep long orders in rolling windows.
    boolean next() {
        var space=new BatchSpace(bag,floor,hand);
        var batch=space.largest(planner,item,Math.min(remaining,Freight.unit(item)),loose,true);
        if (batch==null || batch.produced()==0) {
            issue=batch==null?"背包周转空间不足":batch.issue();
            return false;
        }
        var after=space.afterPacking(batch,item);
        if (after==null) {issue="无法预留合成周转格";return false;}
        bag=after;loose=batch.surplus();planner=planner.after(batch.take());
        batch.take().forEach((id,n)->add(materials,id,n));
        batches.add(batch);
        produced+=batch.produced();
        remaining-=batch.produced();
        return remaining>0 && produced<20*Freight.unit(item) && batches.size()<256;
    }
    static Map<String,Integer> feeds(Map<String,Integer> need,Warehouse wh) {
        return feeds(need,id->!wh.registeredCases(id).isEmpty());
    }
    static Map<String,Integer> feeds(Map<String,Integer> need,java.util.function.Predicate<String> hasCases) {
        var boxes=new LinkedHashMap<String,Integer>();
        need.forEach((id,n)->{
            int amount=hasCases.test(id)?n/Freight.unit(id):0;
            if (amount>0) boxes.put(id,amount);
        });
        var result=new LinkedHashMap<String,Integer>();
        boxes.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue().reversed())
                .limit(2).forEach(e->result.put(e.getKey(),e.getValue()));
        return result;
    }
}
