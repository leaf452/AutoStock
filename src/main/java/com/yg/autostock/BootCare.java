package com.yg.autostock;

import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import static com.yg.autostock.Warehouse.*;

/** Interrupt only between interactions. One empty slot is on loan until the boots are safe. */
final class BootCare {
    static final int BATCH=10;
    private enum Phase { FIND, THROW, COLLECT, RETURN, REMOVE, STORE, VERIFY }
    private final Task f;
    private final Set<P> tried=new HashSet<>();
    private final Set<Node> full=new HashSet<>();
    private final Set<Long> searched=new HashSet<>();
    private Phase phase;
    private Cargo bag;
    private ItemStack boots;
    private Node source,target;
    private int slot,dest,before,left,used,wait,selected;
    private float pitch;
    private boolean aiming,packed;
    private boolean skipped;
    private String reason;

    BootCare(Task f) {this.f=f;}
    boolean active() {return phase!=null;}
    private ItemStack feet() {return f.mc.player.getItemBySlot(EquipmentSlot.FEET);}
    static boolean low(ItemStack s) {
        return low(s,20);
    }
    static boolean low(ItemStack s,int percent) {
        return s.isDamageableItem() && 100L*s.getDamageValue()>=(100L-percent)*s.getMaxDamage() &&
                s.getEnchantments().keySet().stream().anyMatch(h->h.is(Enchantments.SOUL_SPEED));
    }
    static boolean repaired(ItemStack s) {
        return repaired(s,80);
    }
    static boolean repaired(ItemStack s,int percent) {
        return s.isDamageableItem() && 100L*s.getDamageValue()<=(100L-percent)*s.getMaxDamage();
    }
    private boolean atTarget() {return repaired(feet(),f.db.cfg.repairTo);}
    private static boolean mending(ItemStack s) {
        return s.getEnchantments().keySet().stream().anyMatch(h->h.is(Enchantments.MENDING));
    }
    boolean due() {
        var p=f.mc.player;
        return f.db.cfg.autoRepair && !skipped && !p.isCreative() && !p.isUsingItem() && p.onGround() &&
                low(feet(),f.db.cfg.repairAt) &&
                p.inventoryMenu.getCarried().isEmpty();
    }
    void skip() {release();phase=null;skipped=true;}
    void start() {
        bag=new Cargo(f.mc.player.getInventory());
        slot=bag.inv.getFreeSlot();
        if (slot<0) {phase=Phase.FIND;f.pause("灵魂疾行靴子耐久偏低，请留一个空格维护");return;}
        boots=feet().copy();
        source=target=null;tried.clear();full.clear();searched.clear();
        used=left=0;packed=false;phase=Phase.FIND;
        f.status="维护灵魂疾行靴子";
        if (!mending(boots)) retire("没有经验修补");
    }
    void release() {
        if (!aiming) return;
        if (f.mc.player!=null && f.mc.level==f.level) {
            f.mc.player.setXRot(pitch);
            bag.inv.setSelectedSlot(selected);
        }
        aiming=false;
    }
    void resume() {
        if (slot<0) {phase=null;return;}
        bag.check();wait=0;
        if (phase==Phase.STORE) {full.clear();searched.clear();}
    }
    void run() {
        bag.check();
        if (packed || phase==Phase.VERIFY) {
            if (!feet().isEmpty() || packed && !ItemStack.matches(boots,bag.inv.getItem(slot))) {
                f.pause("靴子或装备栏已变化，请核对");return;
            }
        } else if (!ItemStack.matchesIgnoringComponents(boots,feet(),c->c==DataComponents.DAMAGE)) {
            f.pause("灵魂疾行靴子已变化，停止维护");return;
        }
        switch (phase) {
            case FIND -> find();
            case THROW -> launch();
            case COLLECT -> collect();
            case RETURN -> giveBack();
            case REMOVE -> {
                if (!packed && !changeBoots(false)) return;
                phase=Phase.STORE;
            }
            case STORE, VERIFY -> store();
        }
    }
    private boolean changeBoots(boolean equip) {
        var p=f.mc.player;
        var menu=p.inventoryMenu;
        int armor=InventoryMenu.ARMOR_SLOT_END-1;
        var feetSlot=menu.getSlot(armor);
        int temp=Slots.playerSlot(menu,slot);
        if (p.containerMenu!=menu || Inventory.EQUIPMENT_SLOT_MAPPING.get(feetSlot.getContainerSlot())!=EquipmentSlot.FEET ||
                !ItemStack.matches(feetSlot.getItem(),feet()) || !equip && !feetSlot.mayPickup(p)) {
            f.pause("无法安全脱穿灵魂疾行靴子，请检查绑定诅咒或装备栏");return false;
        }
        if (!equip) boots=feet().copy();
        Slots.move(f.mc,menu,equip?temp:armor,equip?armor:temp,1,false);
        packed=!equip;
        bag.expected[slot]=bag.inv.getItem(slot).copy();
        f.delay=4;
        return true;
    }
    private void find() {
        var p=f.mc.player;
        if (source==null) {
            var point=f.wh.bottles.stream().filter(v->!tried.contains(v))
                    .min(Comparator.comparingDouble(v->v.dist(p.position()))).orElse(null);
            if (point==null) {retire("附魔之瓶已用完或没有可用点位");return;}
            source=node(f.level,point);tried.add(point);
            // Avoid wearing the boots out on a long walk to the bottle chest.
            if (!packed && source.dist(p.position())>36 &&
                    p.inventoryMenu.getSlot(InventoryMenu.ARMOR_SLOT_END-1).mayPickup(p)) {
                changeBoots(false);return;
            }
        }
        f.status="修靴子 · 取附魔之瓶 · "+source.p();
        if (packed && source.dist(p.position())<=36) {f.walk.stop();changeBoots(true);return;}
        if (!packed && atTarget() && f.betweenMenus()) {done("灵魂疾行靴子已修好");return;}
        var access=f.open(source,Mode.XP);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {source=null;return;}
        if (packed) {f.close();return;}
        left=ExperienceRun.take(f,bag,slot,f.db.cfg.repairBatch);
        ExperienceRun.refresh(f,source);
        f.close();
        if (left==0) {source=null;return;}
        before=feet().getDamageValue();wait=0;phase=Phase.THROW;
    }
    private void launch() {
        var p=f.mc.player;
        if (atTarget()) {release();phase=Phase.RETURN;return;}
        if (++wait>100) {f.pause("修靴子时无法站稳或投掷，请核对后继续");return;}
        if (!p.onGround() || p.isUsingItem() || p.getDeltaMovement().horizontalDistanceSqr()>.0004) return;
        if (!bag.inv.getItem(slot).is(Items.EXPERIENCE_BOTTLE) || bag.owned(slot)!=left) {
            f.pause("修靴子用的附魔之瓶已变化");return;
        }
        if (!aiming) {
            pitch=p.getXRot();selected=bag.inv.getSelectedSlot();aiming=true;
            // Keep a damaged hand tool from taking the XP and changing the order snapshot.
            if (slot<9) bag.inv.setSelectedSlot(slot);
            else for (int i=0;i<9;i++) if (!mending(bag.inv.getItem(i))) {bag.inv.setSelectedSlot(i);break;}
            p.setXRot(90);return;
        }
        p.setXRot(90);
        f.status="修靴子 · 向脚下投掷附魔之瓶 · 剩 "+left+" 瓶";
        if (!bag.useOne(f.mc,slot,()->f.mc.gameMode.useItem(p,InteractionHand.MAIN_HAND))) {
            f.pause("附魔之瓶未能使用，请核对后继续");return;
        }
        used++;left--;wait=0;f.delay=4;
        if (left==0) phase=Phase.COLLECT;
    }
    private void collect() {
        f.status="等待经验修补 · 已用 "+used+" 瓶";
        if (++wait<32) return;
        if (atTarget()) {done("灵魂疾行靴子已修好");return;}
        if (feet().getDamageValue()<before) {release();phase=Phase.FIND;return;}
        if (wait>=85) retire("投瓶后靴子耐久未增加");
    }
    private void giveBack() {
        f.status="归还修靴子剩余的附魔之瓶 · "+source.p();
        var access=f.open(source,Mode.XP);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {f.pause("无法归还剩余附魔之瓶 · "+source.p());return;}
        var stack=bag.inv.getItem(slot);
        int dst=Slots.destination(f.menu,stack,false,-1);
        if (dst<0) {f.pause("附魔之瓶点没有归还空位 · "+source.p());return;}
        int n=Math.min(left,Slots.capacity(f.menu.getSlot(dst),stack));
        bag.move(f.mc,f.menu,Slots.playerSlot(f.menu,slot),dst,n,false);
        left-=n;f.delay=3;
        if (left==0) {ExperienceRun.refresh(f,source);f.close();done("灵魂疾行靴子已修好");}
    }
    private void retire(String why) {
        release();reason=why;phase=Phase.REMOVE;
        f.status=why+" · 脱下靴子转存";
    }
    private boolean select() {
        if (target!=null) return true;
        var found=f.wh.discover(f.level,f.wh.areas,true);
        target=found.targets.values().stream().map(ScanTarget::node).filter(n->!full.contains(n))
                .min(Comparator.comparingDouble(n->n.dist(f.mc.player.position()))).orElse(null);
        if (target!=null) {f.walk.stop();return true;}
        for (var e:found.unloaded.entrySet()) if (!searched.contains(e.getKey())) {
            if (!f.walk.near(e.getValue(),4)) searched.add(e.getKey());
            return false;
        }
        f.pause("储存区没有可用位置，靴子仍在背包，请腾空后继续");
        return false;
    }
    private void store() {
        if (!select()) return;
        boolean verify=phase==Phase.VERIFY;
        f.status=(verify?"复核靴子 · ":"存放靴子 · ")+target.p();
        var access=f.open(target,Mode.STORE);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {
            if (verify) {f.pause("靴子入库待复核 · "+target.p());return;}
            full.add(target);target=null;return;
        }
        if (verify) {
            if (!ItemStack.matches(boots,f.menu.getSlot(dest).getItem())) {
                f.pause("靴子入库槽位已变化，请核对 · "+target.p());return;
            }
            f.close();done(reason+" · 靴子已存入 "+target.p()+" 第 "+(dest+1)+" 格");return;
        }
        for (int i=0;i<f.menu.slots.size();i++) {
            var s=f.menu.getSlot(i);
            if (s.container instanceof Inventory || !s.getItem().isEmpty() || Slots.capacity(s,boots)<1 ||
                    f instanceof Fulfill order && order.surplus.reserved(target,i)) continue;
            bag.move(f.mc,f.menu,Slots.playerSlot(f.menu,slot),i,1,false);
            packed=false;dest=i;phase=Phase.VERIFY;f.close();return;
        }
        f.close();full.add(target);target=null;
    }
    private void done(String message) {
        release();bag.check();
        if (used>0) message+=" · 使用附魔之瓶 × "+used;
        if (f instanceof Fulfill order) order.order.notes.add(message);
        phase=null;f.resetAccess();f.status=message;f.checkpoint();
        AutoStock.say(message);
    }
}
