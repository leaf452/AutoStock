package com.yg.autostock;

import java.util.*;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Fulfill.Stage;

final class AnvilRun {
    private enum Phase { OPEN, RESULT, CONFIRM, PLACE, VERIFY, XP }
    private final Fulfill f;
    private Phase phase;
    private P site,broken;
    private final Set<P> failed=new HashSet<>();
    private String spare="";
    private int wait,source,count;
    private ItemStack input=ItemStack.EMPTY;
    private boolean installing;
    private final ExperienceRun xp;
    AnvilRun(Fulfill f) {this.f=f;xp=new ExperienceRun(f,this);}
    void reset() {installing=false;phase=null;wait=0;attempts=0;used=false;}
    void resume() {wait=0;f.cargo.check();}
    boolean detached() {
        if (phase!=Phase.CONFIRM) return false;
        // A broken anvil closes its menu before the normal confirmation tick.
        f.resetAccess();f.delay=6;return true;
    }
    boolean afterRescan() {
        failed.clear();
        if ((phase==Phase.RESULT || phase==Phase.CONFIRM) && support(site)) broken=site;
        if (phase==Phase.XP) return xp.afterRescan();
        if (!installing) return false;
        if (phase==Phase.VERIFY) return true;
        if (f.cargo.indexOf(spare)>=0) {
            f.take.clear();f.fetch.reset();return taken();
        }
        return false;
    }
    private boolean live(P p) {
        return f.level.hasChunkAt(p.pos()) && f.level.getBlockState(p.pos()).getBlock() instanceof AnvilBlock;
    }
    private boolean support(P p) {
        var pos=p.pos();
        return f.level.hasChunkAt(pos) && f.level.getBlockState(pos).isAir() &&
                f.level.getBlockState(pos.below()).isFaceSturdy(f.level,pos.below(),Direction.UP);
    }
    private boolean free() {return f.mc.player.isCreative();}
    private boolean enough(int cost) {return free() || f.mc.player.experienceLevel>=cost;}
    static boolean validName(String name) {
        return !name.isBlank() && name.length()<=AnvilMenu.MAX_NAME_LENGTH &&
                name.chars().noneMatch(c->c<32 || c==127 || c==167);
    }
    boolean preflight(String item) {
        String name=ContainerList.name(item);
        if (!validName(name))
            return missing(item,"原版铁砧无法使用该名称");
        if (!enough(1) && !xp.available()) return missing(item,xp.issue());
        var candidates=f.wh.anvils.stream().filter(p->!failed.contains(p))
                .sorted(Comparator.comparingDouble(p->p.dist(f.mc.player.position()))).toList();
        site=candidates.stream().filter(this::live).findFirst().orElse(null);
        if (site!=null) return true;
        if (f.wh.anvils.isEmpty()) return missing(item,"未登记铁砧");
        for (var p:candidates) {
            if (!f.level.hasChunkAt(p.pos())) {site=p;return true;}
            if (support(p)) {
                broken=p;
                if (repair()) return false;
            }
        }
        return missing(item,"铁砧不可用或无备用铁砧");
    }
    private boolean missing(String item,String reason) {
        f.order.issues.put(item,reason);return false;
    }
    boolean repair() {
        if (broken==null || installing) return false;
        P p=broken;broken=null;
        if (live(p)) return false;
        if (failed.contains(p) || !support(p)) return false;
        for (String id:List.of("minecraft:anvil","minecraft:chipped_anvil","minecraft:damaged_anvil")) {
            var shelf=f.looseSource(id,false);
            if (shelf==null || f.wh.excluded(shelf.node()) || f.blocked.containsKey(id) ||
                    shelf.missing() || !shelf.warning().isEmpty() || shelf.quantity()<=0) continue;
            if (f.cargo.room(Catalog.stack(id))<1) continue;
            site=p;spare=id;installing=true;
            f.take.put(id,1);f.product=id;f.amount=1;f.stage=Stage.TAKE;
            f.status="领取备用铁砧";return true;
        }
        failed.add(p);
        f.order.notes.add("铁砧损坏 · "+p+" · 没有可取的备用铁砧");
        return false;
    }
    boolean taken() {
        if (!installing) return false;
        f.stage=Stage.ANVIL;phase=Phase.PLACE;wait=0;
        return true;
    }
    void start() {
        f.stage=Stage.ANVIL;phase=Phase.OPEN;wait=0;
    }
    private boolean withdraw() {
        if (f.menu!=null) {
            var in=f.menu.getSlot(0).getItem();
            if (!in.isEmpty()) {
                int destination=Slots.playerSlot(f.menu,source);
                if (!ItemStack.matches(in,input) || Slots.capacity(f.menu.getSlot(destination),in)<in.getCount()) {
                    f.pause("改名输入槽异常，请核对后强行继续");return false;
                }
                f.cargo.move(f.mc,f.menu,0,destination,in.getCount(),false);
            }
            f.close();
        }
        return true;
    }
    void skip(String reason) {
        if (!withdraw()) return;
        if (installing) {
            failed.add(site);
            f.order.notes.add("铁砧补放失败 · "+site+" · "+reason);
        } else {
            missing(f.product,reason);
            int made=Math.min(f.amount,f.cargo.loose().getOrDefault(f.product,0));
            if (made>0) Rules.add(f.ready,f.product,made);
            f.amount-=made;
        }
        // A failed rename is not a surplus delivery. Keep the returned input with the player.
        String raw=ContainerList.base(f.product);
        int retained=f.cargo.retain(raw,installing && used?0:f.amount);
        if (retained>0) f.order.notes.add("留在背包 · "+Catalog.label(raw)+" × "+retained+" · "+reason);
        f.craftedBatch=false;f.replan();
    }
    void run() {
        f.status=installing?"补放铁砧 · "+site:"铁砧改名 · "+Catalog.label(f.product);
        switch(phase) {
            case XP -> xp.run();
            case PLACE -> place();
            case VERIFY -> verify();
            case OPEN -> open();
            case RESULT -> result();
            case CONFIRM -> confirm();
        }
    }
    private void open() {
        var state=f.open(new Node(site,null),Mode.ANVIL);
        if (state==Task.Access.WAIT) return;
        if (state==Task.Access.FAILED) {
            if (support(site)) broken=site;else failed.add(site);
            f.replan();return;
        }
        if (!(f.menu instanceof AnvilMenu menu) || !menu.getSlot(0).getItem().isEmpty()
                || !menu.getSlot(1).getItem().isEmpty() || !menu.getSlot(2).getItem().isEmpty()) {
            f.pause("铁砧已有其他物品，未操作");return;
        }
        source=f.cargo.indexOf(ContainerList.base(f.product));
        if (source<0) {f.pause("找不到本单待改名物品");return;}
        int left=f.amount-f.cargo.loose().getOrDefault(f.product,0);
        count=Math.min(left,f.cargo.owned(source));
        input=f.cargo.inv.getItem(source).copyWithCount(count);
        if (count<=0) {f.close();f.advance();return;}
        f.cargo.move(f.mc,menu,Slots.playerSlot(menu,source),0,count,false);
        String name=ContainerList.name(f.product);
        menu.setItemName(name);
        f.mc.player.connection.send(new ServerboundRenameItemPacket(name));
        phase=Phase.RESULT;wait=0;f.delay=5;
    }
    private void result() {
        var m=(AnvilMenu)f.menu;
        if (!ItemStack.matches(input,m.getSlot(0).getItem()) || !m.getSlot(1).getItem().isEmpty()) {
            f.pause("铁砧输入发生变化");return;
        }
        var out=m.getSlot(2).getItem();
        if (out.isEmpty() || !ContainerList.key(out).equals(f.product) || out.getCount()!=count || m.getCost()<=0) {
            if (++wait>80) skip("铁砧未返回对应名称或数量");
            return;
        }
        if (!enough(m.getCost())) {
            int cost=m.getCost();
            if (!xp.available()) {skip(xp.issue()+" · 需要 "+cost+" 级");return;}
            if (withdraw()) {phase=Phase.XP;xp.start(cost);}
            return;
        }
        if (!m.getSlot(2).mayPickup(f.mc.player)) {skip("铁砧不允许取出");return;}
        int dest=f.cargo.destination(m,out,count);
        if (dest<0) dest=Slots.destination(m,out,true,-1);
        if (dest<0 || Slots.capacity(m.getSlot(dest),out)<count) {
            f.pause("没有足够的空间接收改名物品");return;
        }
        f.cargo.move(f.mc,m,2,dest,count,true);
        phase=Phase.CONFIRM;wait=0;f.delay=5;
    }
    private void confirm() {
        if (f.menu!=null && (!f.menu.getSlot(0).getItem().isEmpty() || !f.menu.getSlot(2).getItem().isEmpty()) ||
                f.cargo.loose().getOrDefault(f.product,0)<count) {
            if (++wait>60) f.pause("改名结果尚未确认，未重复取出");return;
        }
        f.order.notes.add("已改名 · "+Catalog.label(f.product)+" × "+count);
        f.close();
        if (support(site)) broken=site;
        if (f.cargo.loose().getOrDefault(f.product,0)<f.amount && !live(site)) {
            f.replan();return;
        }
        f.advance();
    }

    private boolean used;
    private int attempts;
    private void place() {
        var pos=site.pos();
        if (live(site)) {skip("原位已有铁砧");return;}
        if (f.level.hasChunkAt(pos) && !support(site)) {skip("原位被占用或缺少支撑");return;}
        var floor=new Node(P.of(pos.below()),null);
        var hit=f.aim(floor);
        if (hit==null) {
            if (!f.error.isEmpty()) skip(f.error);
            return;
        }
        if (hit.getDirection()!=Direction.UP || !hit.getBlockPos().equals(pos.below()) ||
                !(f.mc.player.pick(f.mc.player.blockInteractionRange(),1,false) instanceof BlockHitResult ray) ||
                !ray.getBlockPos().equals(pos.below()) || ray.getDirection()!=Direction.UP ||
                f.mc.player.getBoundingBox().intersects(new AABB(pos))) {
            if (++attempts>5) {skip("没有可补放的站位");return;}
            f.walk.rejectStand(floor.p());f.resetAim();return;
        }
        var state=f.level.getBlockState(pos.below());
        if (!support(site) || state.hasBlockEntity() || state.getBlock() instanceof CraftingTableBlock ||
                state.getBlock()==Blocks.NOTE_BLOCK || state.isSignalSource()) {
            skip("铁砧下方不适合右键放置");return;
        }
        int i=f.cargo.indexOf(spare);
        if (i<0) {skip("未找到已领取的铁砧");return;}
        phase=Phase.VERIFY;wait=0;
        used=f.cargo.useOne(f.mc,i,()->f.use(hit));
        f.delay=7;
    }
    private void verify() {
        if (live(site) && f.level.getBlockState(site.pos()).getBlock().asItem()==Catalog.stack(spare).getItem()
                && (used || free())) {
            if (!used) f.cargo.retain(spare,1);
            f.order.notes.add("已补放 · "+Catalog.label(spare)+" · "+site);
            f.replan();return;
        }
        if (++wait>45) skip("未能确认原位补放，未重复使用");
    }
}
