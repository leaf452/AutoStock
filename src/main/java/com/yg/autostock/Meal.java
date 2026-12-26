package com.yg.autostock;

import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import static com.yg.autostock.Warehouse.*;

/** Keep the player's lunch and any food borrowed from a supply point separate from the order. */
final class Meal {
    enum Phase { FIND, EAT, SETTLE, RETURN, RESTORE }
    private final Task f;
    private Phase phase;
    private final Set<P> tried=new HashSet<>();
    private Node source;
    private int previous,hot,swap=-1,sourceSlot,wait,before,count,rest;
    private int total,settle,ate,borrowed;
    private boolean fromBag;
    private ItemStack food=ItemStack.EMPTY,original=ItemStack.EMPTY,remainder=ItemStack.EMPTY;
    private boolean pressing;
    Meal(Task task) {f=task;}
    boolean active() {return phase!=null;}
    void skipMeal() {
        release();
        if (phase!=Phase.FIND) {
            var inv=f.mc.player.getInventory();
            if (swap>=0 && f.mc.player.containerMenu==f.mc.player.inventoryMenu && ItemStack.matches(original,inv.getItem(swap)))
                swap();
            inv.setSelectedSlot(previous);
        }
        phase=null;swap=-1;rest=f.tick+600;
    }
    boolean using() {return pressing;}
    private int hunger() {return f.mc.player.getFoodData().getFoodLevel();}
    boolean due() {
        var p=f.mc.player;
        return f.db.cfg.autoEat && !p.isCreative() && !p.isUsingItem() && p.onGround() &&
                hunger()<=f.db.cfg.eatAt && f.tick>=rest &&
                (bagSlot()>=0 || !f.wh.food.isEmpty() && p.getInventory().getFreeSlot()>=0);
    }
    void start() {
        tried.clear();source=null;phase=Phase.FIND;
        int slot=bagSlot();
        if (slot<0) {f.status="前往食物点";return;}
        var inv=f.mc.player.getInventory();
        var stack=inv.getItem(slot);
        prepare(slot,stack,personal(slot),true);
        f.status="使用背包食物";
    }
    void release() {
        if (!pressing) return;
        pressing=false;
        f.mc.options.keyUse.setDown(false);
        var p=f.mc.player;
        if (p!=null && f.mc.level==f.level && p.isUsingItem() && f.mc.gameMode!=null)
            f.mc.gameMode.releaseUsingItem(p);
    }
    void run() {
        switch (phase) {
            case FIND -> find();
            case EAT -> eat();
            case SETTLE -> settle();
            case RETURN -> giveBack();
            case RESTORE -> finish();
        }
    }
    private void skip() {
        if (f.menu!=null) f.close();
        tried.add(source.p());source=null;
    }
    static int nutrition(ItemStack s) {
        var data=s.get(DataComponents.FOOD);
        var use=s.get(DataComponents.CONSUMABLE);
        if (data==null || use==null || !use.onConsumeEffects().isEmpty() ||
                s.has(DataComponents.SUSPICIOUS_STEW_EFFECTS)) return 0;
        return data.nutrition();
    }
    private int personal(int slot) {
        var inv=f.mc.player.getInventory();
        if (!(f instanceof Fulfill order)) return inv.getItem(slot).getCount();
        var bag=order.cargo;
        if (bag.sealed.get(slot) || slot==bag.boxSlot || !ItemStack.matches(inv.getItem(slot),bag.expected[slot])) return 0;
        return Math.max(0,bag.original[slot].getCount()-order.extras.reservedFood(slot));
    }
    private int bagSlot() {
        if (!f.db.cfg.eatFromBag) return -1;
        var inv=f.mc.player.getInventory();
        int best=0,slot=-1;
        for (int i=0;i<36;i++) {
            var food=inv.getItem(i);
            int n=nutrition(food);
            if (n<=best || personal(i)==0 || food.has(DataComponents.CUSTOM_NAME)) continue;
            if (food.has(DataComponents.USE_REMAINDER) && food.getCount()>1) continue;
            best=n;slot=i;
        }
        return slot;
    }
    private void prepare(int slot,ItemStack stack,int available,boolean bag) {
        var inv=f.mc.player.getInventory();
        previous=inv.getSelectedSlot();
        hot=slot<9?slot:previous;
        swap=slot<9?-1:slot;
        original=inv.getItem(hot).copy();
        var rem=stack.get(DataComponents.USE_REMAINDER);
        remainder=rem==null?ItemStack.EMPTY:rem.convertInto().create();
        count=rem!=null?1:Math.min(available,Math.max(1,Math.ceilDiv(20-hunger(),nutrition(stack))));
        food=stack.copyWithCount(count);
        fromBag=bag;ate=0;borrowed=bag?0:count;
        if (swap>=0) swap();
        if (!bag) Slots.move(f.mc,f.menu,sourceSlot,Slots.playerSlot(f.menu,hot),count,false);
        phase=Phase.EAT;wait=0;before=hunger();total=quantity();
    }
    private int quantity() {
        int n=0;
        for (int i=0;i<36;i++) {
            var stack=f.mc.player.getInventory().getItem(i);
            if (Slots.same(stack,food)) n+=stack.getCount();
        }
        return n;
    }
    private void find() {
        if (source==null) {
            P next=f.wh.food.stream().filter(p->!tried.contains(p)).min(Comparator.comparingDouble(p->p.dist(f.mc.player.position()))).orElse(null);
            if (next==null) {
                AutoStock.say("食物点没有可用食物或无法到达，稍后重试");
                rest=f.tick+600;phase=null;return;
            }
            source=node(f.level,next);
        }
        f.status="取食物 · "+source.p();
        var access=f.open(source,Mode.FOOD);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {skip();return;}
        int best=0;
        sourceSlot=-1;
        for (int i=0;i<f.menu.slots.size();i++) {
            var s=f.menu.getSlot(i);
            if (s.container==f.mc.player.getInventory() || !s.mayPickup(f.mc.player)) continue;
            int n=nutrition(s.getItem());
            if (n>best) {best=n;sourceSlot=i;}
        }
        if (sourceSlot<0) {skip();return;}
        var inv=f.mc.player.getInventory();
        int empty=inv.getFreeSlot();
        if (empty<0) {f.close();phase=null;return;}
        var stack=f.menu.getSlot(sourceSlot).getItem();
        prepare(empty,stack,stack.getCount(),false);
        f.close();
    }
    private void swap() {
        var menu=f.mc.player.containerMenu;
        f.mc.gameMode.handleContainerInput(menu.containerId,Slots.playerSlot(menu,swap),hot,ContainerInput.SWAP,f.mc.player);
    }
    private void eat() {
        var mc=f.mc;
        var p=mc.player;
        var inv=p.getInventory();
        ItemStack held=inv.getItem(hot);
        f.status="进食 · 饱食度 "+hunger()+"/20";
        if (++wait>160) {wait=0;f.pause("进食超时，请核对食物和手持物");return;}
        if (hunger()>before || quantity()<total || !Slots.same(held,food) || hunger()>=20) {
            release();
            phase=Phase.SETTLE;settle=0;return;
        }
        inv.setSelectedSlot(hot);
        if (p.isUsingItem()) return;
        if (pressing && wait%10!=0) return;
        pressing=true;
        mc.options.keyUse.setDown(true);
        mc.gameMode.useItem(p,InteractionHand.MAIN_HAND);
    }
    // A refill may arrive before, after, or in the same packet as the bite.
    // Give the food and inventory updates time to converge, then count a bite
    // by hunger/total change instead of trusting the selected slot's count.
    private void settle() {
        if (++settle<6) return;
        var held=f.mc.player.getInventory().getItem(hot);
        int now=quantity();
        if (hunger()<=before && settle<25) return;
        if (hunger()>before || now<total) {
            ate++;count--;
            if (!fromBag) borrowed--;
        }
        if (count>0 && hunger()<20 && Slots.same(held,food) && f.db.cfg.autoEat) {
            phase=Phase.EAT;wait=0;before=hunger();total=now;return;
        }
        if (!fromBag && (borrowed>0 || !remainder.isEmpty() && ItemStack.matches(held,remainder))) {
            phase=Phase.RETURN;
        } else phase=Phase.RESTORE;
    }
    private void giveBack() {
        f.status="归还餐具与剩余食物 · "+source.p();
        var access=f.open(source,Mode.FOOD);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {f.pause("无法归还餐具 · "+source.p());return;}
        var held=f.mc.player.getInventory().getItem(hot);
        boolean returningFood=Slots.same(held,food);
        int left=returningFood?borrowed:ItemStack.matches(held,remainder)?remainder.getCount():0;
        if (left>0) {
            int dst=Slots.destination(f.menu,held,false,-1);
            if (dst<0) {f.pause("食物容器没有空位");return;}
            int n=Math.min(left,Math.min(held.getCount(),Slots.capacity(f.menu.getSlot(dst),held)));
            Slots.move(f.mc,f.menu,Slots.playerSlot(f.menu,hot),dst,n,false);
            if (returningFood) borrowed-=n;
            else remainder=ItemStack.EMPTY;
            f.delay=3;return;
        }
        if (borrowed>0) {f.pause("未找到借出的剩余食物，请核对食物点");return;}
        f.close();phase=Phase.RESTORE;
    }
    private void finish() {
        release();
        var inv=f.mc.player.getInventory();
        if (swap>=0) {
            var parked=inv.getItem(swap);
            if (!ItemStack.matches(original,parked) && !(nutrition(original)>0 && (parked.isEmpty() || nutrition(parked)>0))) {
                f.pause("临时快捷栏已变化，请检查");return;
            }
            swap();swap=-1;
        }
        inv.setSelectedSlot(previous);
        if (f instanceof Fulfill order) order.cargo.afterMeal(food,remainder,fromBag?ate:0);
        phase=null;f.delay=4;
        if (ate>0 && f.db.cfg.autoEat && hunger()<20 && !f.mc.player.isCreative() &&
                (bagSlot()>=0 || !f.wh.food.isEmpty() && inv.getFreeSlot()>=0 && (!fromBag || hunger()<=f.db.cfg.eatAt))) start();
        else rest=f.tick+20;
    }
}
