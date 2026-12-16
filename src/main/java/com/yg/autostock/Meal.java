package com.yg.autostock;

import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import static com.yg.autostock.Warehouse.*;

/** Use a temporary, otherwise empty slot. The order never owns the meal. */
final class Meal {
    enum Phase { FIND, EAT, RETURN }
    private final Task f;
    private Phase phase;
    private final Set<P> tried=new HashSet<>();
    private Node source;
    private int previous,hot,swap=-1,sourceSlot,wait,before,count,rest;
    private ItemStack food=ItemStack.EMPTY,original=ItemStack.EMPTY,remainder=ItemStack.EMPTY;
    private boolean pressing;
    Meal(Task task) {f=task;}
    boolean active() {return phase!=null;}
    boolean using() {return pressing;}
    private int hunger() {return f.mc.player.getFoodData().getFoodLevel();}
    boolean due() {
        var p=f.mc.player;
        return !f.wh.food.isEmpty() && !p.isCreative() && !p.isUsingItem() && p.onGround() &&
                p.getInventory().getFreeSlot()>=0 && hunger()<=6 && f.tick>=rest;
    }
    void start() {
        tried.clear();source=null;phase=Phase.FIND;
        f.status="前往食物点";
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
            case RETURN -> giveBack();
        }
    }
    private void skip() {
        if (f.menu!=null) f.close();
        tried.add(source.p());source=null;
    }
    private static int nutrition(ItemStack s) {
        var data=s.get(DataComponents.FOOD);
        var use=s.get(DataComponents.CONSUMABLE);
        if (data==null || use==null || !use.onConsumeEffects().isEmpty() ||
                s.has(DataComponents.SUSPICIOUS_STEW_EFFECTS)) return 0;
        return data.nutrition();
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
        previous=inv.getSelectedSlot();
        hot=empty<9?empty:previous;
        swap=empty<9?-1:empty;
        original=inv.getItem(hot).copy();
        var stack=f.menu.getSlot(sourceSlot).getItem();
        var rem=stack.get(DataComponents.USE_REMAINDER);
        remainder=rem==null?ItemStack.EMPTY:rem.convertInto().create();
        count=rem!=null?1:Math.min(stack.getCount(),Math.max(1,Math.ceilDiv(20-hunger(),best)));
        food=stack.copyWithCount(count);
        if (swap>=0) swap();
        Slots.move(f.mc,f.menu,sourceSlot,Slots.playerSlot(f.menu,hot),count,false);
        phase=Phase.EAT;wait=0;before=hunger();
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
        if (held.getCount()<count && (held.isEmpty() || Slots.same(held,food)) ||
                !remainder.isEmpty() && ItemStack.matches(held,remainder)) {
            release();
            if (hunger()<=before && wait<65) return;
            count=Slots.same(held,food)?held.getCount():0;
            before=hunger();wait=0;
            if (count==0 || hunger()>=20) {
                if (held.isEmpty()) {finish();return;}
                phase=Phase.RETURN;return;
            }
            f.delay=2;return;
        }
        if (held.getCount()!=count || !Slots.same(held,food)) {f.pause("食物所在快捷栏已变化");return;}
        if (hunger()>=20) {release();phase=Phase.RETURN;return;}
        inv.setSelectedSlot(hot);
        if (p.isUsingItem()) return;
        if (pressing && wait%10!=0) return;
        pressing=true;
        mc.options.keyUse.setDown(true);
        mc.gameMode.useItem(p,InteractionHand.MAIN_HAND);
    }
    private void giveBack() {
        f.status="归还餐具与剩余食物 · "+source.p();
        var access=f.open(source,Mode.FOOD);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {f.pause("无法归还餐具 · "+source.p());return;}
        var held=f.mc.player.getInventory().getItem(hot);
        if (!held.isEmpty()) {
            if (!Slots.same(held,food) && !ItemStack.matches(held,remainder)) {f.pause("待归还的食物或餐具发生变化");return;}
            int dst=Slots.destination(f.menu,held,false,-1);
            if (dst<0) {f.pause("食物容器没有空位");return;}
            int n=Math.min(held.getCount(),Slots.capacity(f.menu.getSlot(dst),held));
            Slots.move(f.mc,f.menu,Slots.playerSlot(f.menu,hot),dst,n,false);
            f.delay=3;return;
        }
        f.close();finish();
    }
    private void finish() {
        release();
        var inv=f.mc.player.getInventory();
        if (swap>=0) {
            if (!ItemStack.matches(original,inv.getItem(swap)) || !inv.getItem(hot).isEmpty()) {
                f.pause("临时快捷栏已变化，请检查");return;
            }
            swap();
        }
        inv.setSelectedSlot(previous);
        phase=null;swap=-1;f.delay=4;
        if (hunger()<20 && !f.mc.player.isCreative()) start();
        else rest=f.tick+20;
    }
}
