package com.yg.autostock;

import java.util.*;
import net.minecraft.world.item.ItemStack;
import static com.yg.autostock.Planner.*;

/** Rehearse withdrawals and each grid load against copies of the 36 actual player slots. */
final class BatchSpace {
    private final List<ItemStack> live;
    private final ItemStack[] floor;
    private final int hand;
    private final Map<String,ItemStack> icons=new HashMap<>();
    private final List<ItemStack> bag=new ArrayList<>(36);
    BatchSpace(List<ItemStack> live,ItemStack[] floor,int hand) {
        this.live=live;this.floor=floor;this.hand=hand;
    }
    private ItemStack item(String id) {return icons.computeIfAbsent(id,Catalog::stack);}

    // Compare two real withdrawal/grid rehearsals. Removing a completed stack
    // must not also free a private stack sharing that slot or loose inputs.
    BatchSpace afterDelivery(Map<String,Integer> ready,java.util.function.Function<ItemStack,String> key) {
        var left=new HashMap<>(ready);
        var freed=new ArrayList<ItemStack>(live);
        for (int i=0;i<live.size() && !left.isEmpty();i++) {
            var stack=live.get(i);
            if (stack.isEmpty() || Catalog.box(stack)) continue;
            String id=key.apply(stack);
            int remove=Math.min(left.getOrDefault(id,0),Cargo.delta(floor[i],stack));
            if (remove<=0) continue;
            Rules.add(left,id,-remove);
            freed.set(i,stack.copyWithCount(stack.getCount()-remove));
        }
        return new BatchSpace(freed,floor,hand);
    }

    // null means that even a single complete operation cannot fit. A zero-sized plan
    // still carries the planner's reason for a missing material or unavailable recipe.
    Batch largest(Planner planner,String target,int need,Map<String,Integer> loose) {
        return largest(planner,target,need,loose,false);
    }
    Batch largest(Planner planner,String target,int need,Map<String,Integer> loose,boolean craftTarget) {
        ItemStack output=item(target);
        int capacity=-output.getMaxStackSize();
        for (var protectedStack:floor) capacity+=Slots.room(protectedStack,output);
        int high=Math.min(need,Math.max(1,capacity));
        Batch attempt=planner.plan(target,high,loose,craftTarget);
        if (attempt.produced()==0) return attempt;
        Batch full=schedule(attempt,loose);
        if (full!=null) return full;
        high=attempt.produced()-1;
        int low=1;
        Batch best=null;
        while (low<=high) {
            int n=(low+high)>>>1;
            attempt=planner.plan(target,n,loose,craftTarget);
            Batch candidate=attempt.produced()==0?null:schedule(attempt,loose);
            if (candidate!=null) {
                best=candidate;
                low=n+1;
            } else high=n-1;
        }
        return best;
    }

    static int gridLimit(Make make) {
        int times=make.times();
        for (String id:make.inputs()) if (!id.isEmpty()) {
            var stack=Catalog.stack(id);
            if (stack.getItem().getCraftingRemainder()!=null) return 1;
            times=Math.min(times,stack.getMaxStackSize());
        }
        return times;
    }

    private boolean collect(Batch plan) {
        bag.clear();
        for (var stack:live) bag.add(stack.copy());
        for (var entry:plan.take().entrySet())
            if (!put(item(entry.getKey()),entry.getValue(),false)) return false;
        return true;
    }
    boolean fits(Batch plan) {return collect(plan) && plan.make().stream().allMatch(this::run);}
    // Model the next station batch with its predecessor's intermediate items still in the bag.
    List<ItemStack> afterPacking(Batch plan,String id) {
        if (!fits(plan) || !consume(id,plan.produced())) return null;
        return bag.stream().map(ItemStack::copy).toList();
    }
    private boolean run(Make make) {
        int limit=gridLimit(make);
        for (int left=make.times();left>0;left-=limit) {
            int count=Math.min(limit,left);
            for (String id:make.inputs()) if (!id.isEmpty() && !consume(id,count)) return false;
            if (!put(item(make.recipe().result()),make.recipe().yield()*count,true)) return false;
            for (String id:make.inputs()) if (!id.isEmpty()) {
                var remainder=item(id).getItem().getCraftingRemainder();
                if (remainder!=null && !put(remainder.create(),remainder.count()*count,false)) return false;
            }
        }
        return true;
    }

    private Batch schedule(Batch plan,Map<String,Integer> loose) {
        if (!collect(plan)) return null;
        var steps=plan.make();
        if (steps.stream().allMatch(this::run)) return plan;
        if (steps.size()<2 || steps.stream().anyMatch(m->m.recipe().tool()!=steps.getFirst().recipe().tool())) return null;
        // Only interleave work on one station. Make the inputs for a grid just before consuming them.
        for (int window=gridLimit(steps.getLast());window>0;window/=2) {
            collect(plan);
            var staged=stage(steps,Rules.sum(loose,plan.take()),window);
            if (staged!=null) return new Batch(plan.produced(),plan.take(),staged,plan.surplus(),plan.issue());
        }
        return null;
    }
    private List<Make> stage(List<Make> steps,Map<String,Integer> onHand,int window) {
        var result=new ArrayList<Make>();
        int[] left=steps.stream().mapToInt(Make::times).toArray();
        int[] part=new int[left.length];
        for (int end=left.length-1;end>=0;end--) while (left[end]>0) {
            var demand=new HashMap<String,Integer>();
            for (int i=end;i>=0;i--) {
                var step=steps.get(i);
                String id=step.recipe().result();
                int shortage=Math.max(0,demand.getOrDefault(id,0)-onHand.getOrDefault(id,0));
                int n=Math.min(left[i],i==end?window:Math.ceilDiv(shortage,step.recipe().yield()));
                part[i]=n;
                if (n==0) continue;
                demand.merge(id,-n*step.recipe().yield(),Integer::sum);
                for (String in:step.inputs()) if (!in.isEmpty()) demand.merge(in,n,Integer::sum);
            }
            for (int i=0;i<=end;i++) if (part[i]>0) {
                Make old=steps.get(i);
                Make step=new Make(old.recipe(),old.inputs(),part[i]);
                if (!run(step)) return null;
                for (var amount:step.totals().entrySet()) {
                    if (onHand.getOrDefault(amount.getKey(),0)<amount.getValue()) return null;
                    Rules.add(onHand,amount.getKey(),-amount.getValue());
                }
                Rules.add(onHand,step.recipe().result(),step.recipe().yield()*part[i]);
                result.add(step);
                left[i]-=part[i];
            }
        }
        return result;
    }

    private boolean consume(String id,int count) {
        ItemStack first=null;
        while (count>0) {
            int index=Cargo.ingredient(bag,floor,id,-1);
            if (index<0) return false;
            ItemStack stack=bag.get(index);
            if (first!=null && !Slots.same(first,stack)) return false;
            if (first==null) first=stack.copy();
            int n=Math.min(count,Cargo.delta(floor[index],stack));
            stack.shrink(n);
            count-=n;
        }
        return true;
    }

    // Container transfers merge before using main inventory, then the hotbar.
    // Native quick-move visits the same menu slots in reverse order.
    private boolean put(ItemStack stack,int count,boolean shift) {
        if (stack.isEmpty()) return false;
        for (int pass=0;pass<2;pass++) for (int j=0;j<36;j++) {
            int index=((shift?35-j:j)+9)%36;
            ItemStack slot=bag.get(index);
            if ((pass==0)==slot.isEmpty() || (!shift && index==hand && slot.isEmpty())) continue;
            int n=Math.min(count,Slots.room(slot,stack));
            if (n==0) continue;
            if (slot.isEmpty()) bag.set(index,stack.copyWithCount(n));
            else slot.grow(n);
            count-=n;
            if (count==0) return bag.stream().anyMatch(ItemStack::isEmpty);
        }
        return false;
    }
}
