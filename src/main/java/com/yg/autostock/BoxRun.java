package com.yg.autostock;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Rules.add;

/** Borrow one single-material box, then return that same physical box to its exact slot. */
final class BoxRun {
    enum Phase { SITE, PLACE, OPEN, TAKE, VERIFY, MINE, PICKUP, RETURN, CONFIRM }
    final Fulfill f;
    final CollectionRun fetch;
    final Node source;
    final int originalSlot;
    final ItemStack kind;
    final int oldHand;
    List<ItemStack> manifest;
    Phase phase=Phase.SITE;
    P site;
    private int time, aimed;
    private int temporary=-1,hot;
    private boolean started;
    private boolean breaking;
    boolean breaking(BlockPos pos) {return breaking && site!=null && site.pos().equals(pos);}
    private net.minecraft.world.level.block.entity.BlockEntity instance;
    private ItemStack returned=ItemStack.EMPTY;
    private BoxPickup pickup;
    private String blocked="";
    BoxRun(CollectionRun fetch,int slot) {
        this.fetch=fetch;f=fetch.f;
        source=fetch.shelf.node();originalSlot=slot;
        kind=f.menu.getSlot(slot).getItem().copy();
        manifest=Slots.contents(kind);
        var counts=Slots.counts(manifest);
        if (counts.size()!=1 || !counts.containsKey(fetch.id)) throw new IllegalStateException("仅允许借出单一物品的原料盒");
        if (f.mc.player.isCreative()) throw new IllegalStateException("自动拆盒需要生存模式，以免创造模式破坏空盒");
        oldHand=f.cargo.inv.getSelectedSlot();
        int slotInBag=f.cargo.hand>=0 && f.cargo.inv.getItem(f.cargo.hand).isEmpty()?f.cargo.hand:f.cargo.inv.getFreeSlot();
        if (slotInBag<0 || f.cargo.free()<2) throw new IllegalStateException("拆盒至少需要两个空背包格");
        if (findSite()==null) throw new IllegalStateException("原料箱附近没有可放盒的实心地面，请留出一格地面和上方两格空气");
        f.cargo.move(f.mc,f.menu,slot,Slots.playerSlot(f.menu,slotInBag),1,false);
        f.cargo.boxSlot=slotInBag;
        hot=slotInBag;
        f.close();
    }
    String location() {
        return "原料盒 · "+source.p()+" 第 "+(originalSlot+1)+" 格"+(site==null?"":" · 临时位置 "+site);
    }
    private boolean clear(P pos) {
        var p=pos.pos();
        var floor=f.level.getBlockState(p.below());
        if (!f.level.hasChunkAt(p) || !f.level.getBlockState(p).isAir() || !f.level.getBlockState(p.above()).isAir()
                || !floor.isFaceSturdy(f.level,p.below(),Direction.UP) || !floor.isSolidRender()
                || f.level.getBlockEntity(p.below())!=null || floor.getBlock() instanceof CraftingTableBlock
                || floor.getBlock()==Blocks.NOTE_BLOCK || floor.isSignalSource()
                || !f.level.noCollision(new AABB(p).expandTowards(0,0.55,0))
                || !f.level.getEntities(f.mc.player,new AABB(p).inflate(.1)).isEmpty()
                || f.mc.player.getBoundingBox().intersects(new AABB(p).inflate(.12))) return false;
        if (f.wh.areas.stream().anyMatch(a->a.contains(pos)) ||
                f.wh.machines.stream().anyMatch(m->m.box().equals(pos)||m.note().equals(pos))) return false;
        for (var dir: Direction.values()) {
            Block neighbor=f.level.getBlockState(p.relative(dir)).getBlock();
            if (neighbor instanceof HopperBlock || neighbor==Blocks.PISTON || neighbor==Blocks.STICKY_PISTON ||
                    neighbor instanceof ObserverBlock || neighbor instanceof DispenserBlock) return false;
        }
        return true;
    }
    private BlockHitResult top(P pos) {
        var from=f.mc.player.getEyePosition();var to=Vec3.atBottomCenterOf(pos.pos()).add(0,-0.01,0);
        if (from.distanceTo(to)>f.mc.player.blockInteractionRange()-0.12) return null;
        var hit=f.level.clip(new net.minecraft.world.level.ClipContext(from,to,
                net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,f.mc.player));
        return hit.getType()==HitResult.Type.BLOCK && hit.getDirection()==Direction.UP &&
                hit.getBlockPos().equals(pos.pos().below()) ? hit : null;
    }
    private P findSite() {
        var p=f.mc.player.blockPosition();
        List<P> candidates=new ArrayList<>();
        for (var raw:BlockPos.betweenClosed(p.offset(-3,-1,-3),p.offset(3,0,3))) {
            P pos=P.of(raw);
            if (pos.dist(f.mc.player.position())<.95 || !clear(pos) || top(pos)==null) continue;
            candidates.add(pos);
        }
        return candidates.stream().min(Comparator.comparingDouble(a->a.dist(f.mc.player.position()))).orElse(null);
    }
    private void transferHand(int a,int hotSlot) {
        var m=f.mc.player.inventoryMenu;
        if (m!=f.mc.player.containerMenu || !m.getCarried().isEmpty())
            throw new IllegalStateException("请先关闭容器并清空光标");
        f.mc.gameMode.handleContainerInput(m.containerId,Slots.playerSlot(m,a),hotSlot,ContainerInput.SWAP,f.mc.player);
        var prev=f.cargo.expected[a];f.cargo.expected[a]=f.cargo.expected[hotSlot];f.cargo.expected[hotSlot]=prev;
        var base=f.cargo.original[a];f.cargo.original[a]=f.cargo.original[hotSlot];f.cargo.original[hotSlot]=base;
        f.cargo.check();
    }
    private void prepareHand() {
        if (temporary>=0 || hot<9) return;
        temporary=hot;hot=oldHand;
        f.cargo.reservedHotbar=hot;f.cargo.reservedStorage=temporary;
        transferHand(temporary,hot);
        f.cargo.boxSlot=hot;
    }
    private void restore() {
        f.cargo.inv.setSelectedSlot(oldHand);
        if (temporary>=0) {
            transferHand(temporary,hot);
            f.cargo.reservedHotbar=-1;f.cargo.reservedStorage=-1;
            temporary=-1;
        }
    }
    boolean mining() {return phase==Phase.MINE && started && !f.paused && !f.finished;}
    void stop() {
        if (started) {
            if (f.mc.gameMode!=null) f.mc.gameMode.stopDestroyBlock();
            started=false;
        }
        if (phase==Phase.MINE || phase==Phase.SITE) f.cargo.inv.setSelectedSlot(oldHand);
    }
    void resume() {
        time=0;aimed=0;
        if (phase==Phase.MINE && f.level.getBlockState(site.pos()).isAir()) phase=Phase.PICKUP;
        else if (phase==Phase.MINE) phase=Phase.VERIFY;
    }
    private void transition(Phase to) {
        phase=to;time=0;aimed=0; f.resetAim(); f.checkpoint();
    }
    void run() {
        f.status=switch(phase) {
            case SITE,PLACE -> "放置原料盒";
            case TAKE,OPEN -> "盒内取料 · "+Catalog.label(fetch.id);
            case VERIFY -> "核对余料";
            case MINE -> "收回原料盒";
            case PICKUP -> "拾取原料盒";
            case RETURN,CONFIRM -> "归还原料盒 · "+source.p()+" #"+(originalSlot+1);
        };
        if (++time>800) {f.pause("拆盒等待超时 · "+location());return;}
        switch (phase) {
            case SITE -> place();
            case PLACE -> confirmPlace();
            case OPEN,TAKE,VERIFY -> take();
            case MINE -> mine();
            case PICKUP -> pickup();
            case RETURN,CONFIRM -> restoreBox();
        }
    }
    private void place() {
        if (site==null || !clear(site) || top(site)==null) {
            site=findSite(); aimed=0;
            if (site==null) {f.pause("找不到安全放盒位置 · "+location());return;}
        }
        prepareHand();
        f.cargo.inv.setSelectedSlot(hot);
        if (!ItemStack.matches(f.cargo.inv.getItem(hot),kind)) throw new IllegalStateException("待放盒不符");
        var hit=top(site);
        f.walk.look(hit.getLocation());
        if (++aimed<3 || f.mc.player.isShiftKeyDown()) return;
        var ray=f.mc.player.pick(f.mc.player.blockInteractionRange(),1,false);
        if (!(ray instanceof BlockHitResult actual) || !actual.getBlockPos().equals(hit.getBlockPos()) ||
                actual.getDirection()!=Direction.UP || !clear(site)) return;
        transition(Phase.PLACE);
        f.use(hit);
        if (f.cargo.inv.getItem(hot).isEmpty()) f.cargo.expected[hot]=ItemStack.EMPTY;
        f.delay=4;
    }
    private void confirmPlace() {
        var state=f.level.getBlockState(site.pos());
        if (state.getBlock().asItem()!=kind.getItem() || !f.cargo.inv.getItem(hot).isEmpty()) {
            if (time>50) f.pause("无法确认放盒，未重复放置 · "+location());
            return;
        }
        if (!(f.level.getBlockEntity(site.pos()) instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity entity)) return;
        instance=entity;
        f.cargo.expected[hot]=ItemStack.EMPTY;f.cargo.boxSlot=-1;
        f.cargo.inv.setSelectedSlot(oldHand);
        transition(Phase.OPEN);
    }
    private boolean valid() {
        return site!=null && instance!=null && f.level.getBlockEntity(site.pos())==instance &&
            !instance.isRemoved() && f.level.getBlockState(site.pos()).getBlock().asItem()==kind.getItem();
    }
    private void take() {
        if (!valid()) {f.pause("放置的盒子已变化，已停止 · "+location());return;}
        var state=f.open(new Node(site,null),Mode.MACHINE);
        if (state==Task.Access.WAIT) return;
        if (state==Task.Access.FAILED) {f.pause(f.error+" · "+location());return;}
        var now=Slots.container(f.menu);
        if (!Slots.sameStacks(manifest,now)) {f.pause("原料盒明细不符，未继续操作 · "+location());return;}
        if (phase==Phase.VERIFY) {
            f.close();
            transition(Phase.MINE);f.delay=12;return;
        }
        phase=Phase.TAKE;
        int left=f.take.getOrDefault(fetch.id,0);
        for (int i=0;i<now.size() && left>0;i++) {
            var item=now.get(i);
            if (item.isEmpty()) continue;
            if (!Catalog.id(item).equals(fetch.id)) {f.pause("原料盒混入其他物品");return;}
            int dest=f.cargo.destination(f.menu,item,1);
            if (dest<0) {blocked="背包周转空间不足";break;}
            int n=Math.min(left,Math.min(item.getCount(),Slots.capacity(f.menu.getSlot(dest),item)));
            f.cargo.move(f.mc,f.menu,i,dest,n,false);
            add(f.take,fetch.id,-n);add(f.order.obtained,fetch.id,n);fetch.expected-=n;
            manifest=Slots.container(f.menu);f.delay=2;return;
        }
        f.close();transition(Phase.VERIFY);
    }
    private void mine() {
        if (started && f.level.getBlockState(site.pos()).isAir()) {
            started=false;
            restore();
            transition(Phase.PICKUP);return;
        }
        if (f.mc.player.isCreative() || !valid() || !f.cargo.inv.getItem(hot).isEmpty()) {
            f.pause("原料盒或手持状态变化，已停止挖掘 · "+location());return;
        }
        f.cargo.inv.setSelectedSlot(hot);
        var hit=f.aim(new Node(site,null));
        if (hit==null) {
            if (!f.error.isEmpty()) f.pause(f.error+" · "+location());
            return;
        }
        if (!hit.getBlockPos().equals(site.pos()) || !valid()) return;
        breaking=true;
        try {
            if (!started) {
                if (pickup==null) pickup=new BoxPickup(f,site,kind,manifest,4);
                started=f.mc.gameMode.startDestroyBlock(site.pos(),hit.getDirection());
                if (!started) {f.pause("无法挖掘本次原料盒 · "+location());return;}
            } else f.mc.gameMode.continueDestroyBlock(site.pos(),hit.getDirection());
        } finally {breaking=false;}
        if (time%5==0) f.mc.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND,
                f.mc.player.getMainHandItem().getInteractAnimation(),false);
        if (f.level.getBlockState(site.pos()).isAir()) {
            started=false;
            restore();transition(Phase.PICKUP);
        }
    }
    private void pickup() {
        int inv=f.cargo.pickup(kind,manifest);
        if (inv>=0) {
            f.walk.stop();returned=f.cargo.inv.getItem(inv).copy();transition(Phase.RETURN);
            if (pickup!=null && pickup.unexpectedPickup()) f.pause("原料盒来源变化，归还前请核对 · "+location());
            return;
        }
        if (pickup==null) {f.pause("无法确认原料盒的挖掘记录 · "+location());return;}
        pickup.follow("原料盒");
        if (!f.paused && time>180) f.pause("尚未捡回原料盒 · "+location());
    }
    private void restoreBox() {
        var a=f.open(source,Mode.NORMAL);
        if (a==Task.Access.WAIT) return;
        if (a==Task.Access.FAILED) {f.pause("无法重新打开原箱 · "+location());return;}
        var current=f.menu.getSlot(originalSlot).getItem();
        if (phase==Phase.RETURN) {
            int inv=f.cargo.boxSlot;
            if (!current.isEmpty() || inv<0 || !ItemStack.matches(f.cargo.inv.getItem(inv),returned)) {
                f.pause("原槽被占用或原料盒已改变 · "+location());return;
            }
            f.cargo.move(f.mc,f.menu,Slots.playerSlot(f.menu,inv),originalSlot,1,false);
            f.cargo.boxSlot=-1; f.close(); transition(Phase.CONFIRM);return;
        }
        if (!ItemStack.matches(current,returned) || !fetch.consistent()) {
            f.pause("原料盒归位待核对 · "+location());return;
        }
        f.order.notes.add("原料盒已归位 · "+source.p()+" · 第 "+(originalSlot+1)+" 格 · 余量 "+
                Slots.counts(manifest).getOrDefault(fetch.id,0));
        fetch.box=null;
        fetch.update(fetch.expected,false);
        if (!blocked.isBlank()) {f.close();f.pause(blocked+"，原料盒已归位");fetch.phase=CollectionRun.Phase.CHECK;return;}
        fetch.phase=CollectionRun.Phase.MOVE;
        f.checkpoint();
    }
}
