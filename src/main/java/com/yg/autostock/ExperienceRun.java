package com.yg.autostock;

import java.util.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import static com.yg.autostock.Warehouse.*;

/** Take only the bottles used for this batch, isolated from personal and order stacks. */
final class ExperienceRun {
    static final int BATCH=5;
    private enum Phase { FIND, THROW, COLLECT }
    private final Fulfill f;
    private final AnvilRun anvil;
    private final Set<P> tried=new HashSet<>();
    private Phase phase;
    private Node source;
    private int cost,slot,amount,left,wait,before,stable;
    private float pitch,progress;
    private String failure="";
    private ItemStack batch=ItemStack.EMPTY;
    private boolean replan;
    ExperienceRun(Fulfill f,AnvilRun anvil) {this.f=f;this.anvil=anvil;}
    boolean available() {return !f.wh.bottles.isEmpty() && failure.isEmpty();}
    String issue() {return failure.isEmpty()?"改名经验不足 · 未登记附魔之瓶":failure;}
    void start(int cost) {
        this.cost=cost;source=null;tried.clear();phase=Phase.FIND;left=0;wait=0;replan=false;
    }
    boolean afterRescan() {
        failure="";
        if (phase==Phase.COLLECT) {replan=true;return true;}
        if (phase!=Phase.THROW || left<=0) return false;
        for (int i=0;i<36;i++) if (Slots.same(f.cargo.inv.getItem(i),batch) && f.cargo.owned(i)==left) {
            slot=i;wait=0;replan=true;return true;
        }
        int kept=f.cargo.retain(f.cargo.key(batch),left);
        f.order.notes.add("复点后附魔之瓶数量变化 · 留在背包 × "+kept);
        f.mc.player.setXRot(pitch);
        left=0;
        failure="附魔之瓶发生变化，停止继续领取";
        return false;
    }
    private void failed(String reason) {
        failure="改名经验不足 · "+reason;
        if (f.menu!=null) f.close();
        if (left>0) {
            f.mc.player.setXRot(pitch);
            f.cargo.retain(f.cargo.key(batch),left);
            f.order.notes.add("附魔之瓶留在背包 × "+left);
            left=0;
        }
        anvil.skip(failure);
    }
    void run() {
        switch (phase) {
            case FIND -> find();
            case THROW -> launch();
            case COLLECT -> collect();
        }
    }
    private void find() {
        var p=f.mc.player;
        if (source==null) {
            if (p.experienceLevel>=cost) {anvil.start();return;}
            var point=f.wh.bottles.stream().filter(v->!tried.contains(v))
                    .min(Comparator.comparingDouble(v->v.dist(p.position()))).orElse(null);
            if (point==null) {failed("附魔之瓶已用完或无法到达");return;}
            tried.add(point);
            source=node(f.level,point);
        }
        f.status="取附魔之瓶 · "+source.p();
        var state=f.open(source,Mode.XP);
        if (state==Task.Access.WAIT) return;
        if (state==Task.Access.FAILED) {source=null;return;}
        if (p.experienceLevel>=cost) {f.close();anvil.start();return;}
        slot=f.cargo.inv.getFreeSlot();
        if (slot<0) {failed("背包没有临时空位");return;}
        amount=take(f,f.cargo,slot,BATCH);
        refresh(f,source);
        f.close();
        if (amount==0) {source=null;return;}
        before=p.experienceLevel;progress=p.experienceProgress;pitch=p.getXRot();
        batch=f.cargo.inv.getItem(slot).copy();
        left=amount;wait=0;phase=Phase.THROW;
    }
    static int take(Task f,Cargo bag,int slot,int limit) {
        int amount=0;
        int target=Slots.playerSlot(f.menu,slot);
        for (int i=0;i<f.menu.slots.size() && amount<limit;i++) {
            var s=f.menu.getSlot(i);
            ItemStack stack=s.getItem();
            if (s.container==bag.inv || !stack.is(Items.EXPERIENCE_BOTTLE) || !s.mayPickup(f.mc.player)) continue;
            int n=Math.min(limit-amount,Math.min(stack.getCount(),Slots.capacity(f.menu.getSlot(target),stack)));
            if (n<=0) continue;
            bag.move(f.mc,f.menu,i,target,n,false);amount+=n;
        }
        return amount;
    }
    static void refresh(Task f,Node source) {
        var shelf=f.wh.shelves.get(source.p());
        if (shelf!=null && shelf.node().equals(source) && shelf.mode()==Mode.NORMAL && f.db.cfg.mixedStorage) {
            f.wh.observe(source,Slots.supply(Slots.container(f.menu),Mode.NORMAL));
            f.db.save();
        } else if (shelf!=null && shelf.node().equals(source) && shelf.item().equals("minecraft:experience_bottle") &&
                f.wh.allowed(shelf,false)) {
            var remaining=Slots.supply(Slots.container(f.menu),shelf.mode());
            if (remaining.isEmpty() || remaining.size()==1 && remaining.containsKey(shelf.item()))
                f.wh.set(shelf.update(remaining.getOrDefault(shelf.item(),0),false));
            else f.wh.warn(source,"附魔之瓶点物品变化");
            f.db.save();
        }
    }
    private void launch() {
        var p=f.mc.player;
        f.status="向脚下投掷附魔之瓶 · "+(amount-left)+"/"+amount;
        if (++wait>80) {failed("脚下站位不稳或无法使用");return;}
        if (!p.onGround() || p.isUsingItem() || p.getDeltaMovement().horizontalDistanceSqr()>.0004) return;
        if (!f.cargo.inv.getItem(slot).is(Items.EXPERIENCE_BOTTLE) || f.cargo.owned(slot)!=left) {
            f.pause("待使用的附魔之瓶发生变化");return;
        }
        p.setXRot(90);
        if (wait==1) return;
        if (!f.cargo.useOne(f.mc,slot,()->f.mc.gameMode.useItem(p,InteractionHand.MAIN_HAND))) {
            failed("附魔之瓶未能使用");return;
        }
        left--;f.delay=4;
        if (left==0) {
            phase=Phase.COLLECT;wait=stable=0;
            f.order.notes.add("已使用附魔之瓶 × "+amount+" · "+source.p());
        }
    }
    private void collect() {
        var p=f.mc.player;
        f.status="等待拾取经验 · "+p.experienceLevel+"/"+cost+" 级";
        if (++wait==1) p.setXRot(pitch);
        if (replan) {if (wait>=40) f.replan();return;}
        if (p.experienceLevel>=cost && wait>=15) {anvil.start();return;}
        if (wait<48) return;
        if (p.experienceLevel>before || p.experienceLevel==before && p.experienceProgress>progress) {
            if (++stable>=8) start(cost);
        } else if (wait>=85) failed("未获得经验，已停止继续投掷");
    }
}
