package com.yg.autostock;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Rules.add;

/** Verify every slot throughout the loan, including unrelated contents of mixed boxes. */
final class BoxRun {
    enum Phase { SITE, PLACE, OPEN, TAKE, VERIFY, MINE, PICKUP, RETURN, CONFIRM, STORE_EMPTY, VERIFY_EMPTY }
    final Fulfill f;
    final CollectionRun fetch;
    final Node source;
    final int originalSlot;
    final ItemStack kind;
    final int oldHand;
    List<ItemStack> manifest;
    Phase phase=Phase.SITE;
    P site;
    private final BoxSites sites;
    private BoxSites.Spot plan;
    private boolean sneaking;
    private int attempts,settle;
    private int time, aimed;
    private int temporary=-1,hot;
    private int pickFrom=-1,pickHand=-1;
    private ItemStack beforeMining=ItemStack.EMPTY;
    private boolean started;
    private boolean breaking;
    boolean breaking(BlockPos pos) {return breaking && site!=null && site.pos().equals(pos);}
    private net.minecraft.world.level.block.entity.BlockEntity instance;
    private ItemStack returned=ItemStack.EMPTY;
    private BoxPickup pickup;
    private String blocked="";
    static boolean canBorrow(Shelf source) {
        return source!=null && source.mode()==Mode.NORMAL && !source.cases();
    }
    BoxRun(CollectionRun fetch,int slot) {
        if (!canBorrow(fetch.shelf)) throw new IllegalStateException("仅允许借出普通货区的原料盒");
        this.fetch=fetch;f=fetch.f;
        source=fetch.shelf.node();originalSlot=slot;
        kind=f.menu.getSlot(slot).getItem().copy();
        manifest=Slots.contents(kind);
        var counts=Slots.counts(manifest);
        if (!counts.containsKey(fetch.id) || counts.size()!=1 && !fetch.mixed())
            throw new IllegalStateException("原料盒与供货记录不符");
        if (f.mc.player.isCreative()) throw new IllegalStateException("自动拆盒需要生存模式，以免创造模式破坏空盒");
        oldHand=f.cargo.inv.getSelectedSlot();
        int slotInBag=f.cargo.hand>=0 && f.cargo.inv.getItem(f.cargo.hand).isEmpty()?f.cargo.hand:f.cargo.inv.getFreeSlot();
        if (slotInBag<0 || f.cargo.free()<2) throw new IllegalStateException("拆盒至少需要两个空背包格");
        sites=new BoxSites(f);
        plan=sites.find();
        if (plan==null) throw new IllegalStateException("附近未找到可用箱顶或空地，原料盒仍在原箱 · "+source.p());
        site=plan.box();
        f.cargo.move(f.mc,f.menu,slot,Slots.playerSlot(f.menu,slotInBag),1,false);
        f.cargo.boxSlot=slotInBag;
        hot=slotInBag;
        f.close();
    }
    String location() {
        return "原料盒 · "+source.p()+" 第 "+(originalSlot+1)+" 格"+(site==null?"":" · 临时位置 "+site);
    }
    private void releaseSneak() {
        if (!sneaking) return;
        var key=f.mc.options.keyShift;
        key.setDown(false);
        if (key.isDown()) key.setDown(true); // Toggle sneak switches on the next press.
        sneaking=false;
    }
    private void returnUnused() {
        releaseSneak();f.resetAccess();
        if (!ItemStack.matches(f.cargo.inv.getItem(hot),kind)) {
            f.pause("未能确认手中的原料盒，请核对 · "+location());return;
        }
        int slot=temporary>=0?temporary:hot;
        restore();f.cargo.boxSlot=slot;
        returned=kind.copy();
        blocked="未能到达可用箱顶或空地";
        transition(Phase.RETURN);
    }
    private void retrySite() {
        releaseSneak();f.resetAccess();
        sites.reject(plan);
        if (++attempts>=10) {returnUnused();return;}
        var next=sites.find();
        if (next==null) {returnUnused();return;}
        plan=next;site=plan.box();aimed=settle=0;
        f.delay=3;
    }
    private void transferHand(int a,int hotSlot) {
        var m=f.mc.player.inventoryMenu;
        if (m!=f.mc.player.containerMenu || !m.getCarried().isEmpty())
            throw new IllegalStateException("请先关闭容器并清空光标");
        f.mc.gameMode.handleContainerInput(m.containerId,Slots.playerSlot(m,a),hotSlot,ContainerInput.SWAP,f.mc.player);
        var prev=f.cargo.expected[a];f.cargo.expected[a]=f.cargo.expected[hotSlot];f.cargo.expected[hotSlot]=prev;
        var base=f.cargo.original[a];f.cargo.original[a]=f.cargo.original[hotSlot];f.cargo.original[hotSlot]=base;
        if (f.cargo.boxSlot==a) f.cargo.boxSlot=hotSlot;
        else if (f.cargo.boxSlot==hotSlot) f.cargo.boxSlot=a;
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
        putPickBack();
        f.cargo.inv.setSelectedSlot(oldHand);
        if (temporary>=0) {
            transferHand(temporary,hot);
            f.cargo.reservedHotbar=-1;f.cargo.reservedStorage=-1;
            temporary=-1;
        }
    }
    private static int wear(ItemStack tool) {
        var component=tool.get(DataComponents.TOOL);
        return component==null?1:component.damagePerBlock();
    }
    static int bestPick(List<ItemStack> bag,ItemStack[] original,BlockState block,int reserve) {
        int best=-1,health=0;
        double fastest=1;
        for (int i=0;i<bag.size();i++) {
            var pick=bag.get(i);
            if (pick.isEmpty() || !pick.is(ItemTags.PICKAXES) || pick.getCount()!=1 ||
                    !ItemStack.matches(original[i],pick)) continue;
            int left=pick.isDamageableItem()?pick.getMaxDamage()-pick.getDamageValue():Integer.MAX_VALUE;
            if (left<=reserve || left<=wear(pick)) continue;
            double speed=pick.getDestroySpeed(block);
            if (speed<=1) continue;
            for (var e:pick.getEnchantments().entrySet()) if (e.getKey().is(Enchantments.EFFICIENCY))
                speed+=1.0+e.getIntValue()*e.getIntValue();
            if (speed>fastest || speed==fastest && left>health) {
                best=i;health=left;fastest=speed;
            }
        }
        return best;
    }
    private boolean selectPick() {
        if (!f.db.cfg.usePickaxe) return false;
        int slot=bestPick(f.cargo.inventory(),f.cargo.original,f.level.getBlockState(site.pos()),f.db.cfg.pickaxeReserve);
        if (slot<0) return false;
        pickFrom=slot;pickHand=slot<9?slot:hot;
        beforeMining=f.cargo.inv.getItem(slot).copy();
        if (slot>=9) transferHand(slot,hot);
        f.cargo.inv.setSelectedSlot(pickHand);
        return true;
    }
    // The server decides durability loss (including Unbreaking). Only one
    // block's wear on this exact private pick is allowed through the ledger.
    void syncWear() {
        if (pickHand<0 || !started && phase!=Phase.PICKUP) return;
        var current=f.cargo.inv.getItem(pickHand);
        if (ItemStack.matches(current,f.cargo.expected[pickHand]) ||
                !ItemStack.matches(beforeMining,f.cargo.expected[pickHand]) ||
                !ItemStack.matchesIgnoringComponents(beforeMining,current,c->c==DataComponents.DAMAGE)) return;
        int delta=current.getDamageValue()-beforeMining.getDamageValue();
        if (delta<=0 || delta>wear(beforeMining)) return;
        f.cargo.expected[pickHand]=current.copy();
        f.cargo.original[pickHand]=current.copy();
    }
    private void putPickBack() {
        if (pickHand<0) return;
        if (pickFrom>=9) transferHand(pickFrom,pickHand);
        f.cargo.inv.setSelectedSlot(oldHand);
        beforeMining=ItemStack.EMPTY;pickFrom=pickHand=-1;
    }
    boolean mining() {return phase==Phase.MINE && started && !f.paused && !f.finished;}
    void stop() {
        releaseSneak();
        syncWear();
        if (started) {
            if (f.mc.gameMode!=null) f.mc.gameMode.stopDestroyBlock();
            started=false;
        }
        if (pickHand>=0 && f.mc.level==f.level && f.mc.player!=null &&
                f.mc.player.containerMenu==f.mc.player.inventoryMenu && f.mc.player.containerMenu.getCarried().isEmpty() &&
                f.cargo.matchesExpected()) putPickBack();
        if (phase==Phase.MINE || phase==Phase.SITE) f.cargo.inv.setSelectedSlot(oldHand);
    }
    void resume() {
        time=0;aimed=0;settle=0;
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
            case STORE_EMPTY,VERIFY_EMPTY -> "空原料盒送往储存区";
        };
        if (++time>800) {
            if (phase==Phase.SITE) returnUnused();
            else f.pause("拆盒等待超时 · "+location());
            return;
        }
        switch (phase) {
            case SITE -> place();
            case PLACE -> confirmPlace();
            case OPEN,TAKE,VERIFY -> take();
            case MINE -> mine();
            case PICKUP -> pickup();
            case RETURN,CONFIRM -> restoreBox();
            case STORE_EMPTY,VERIFY_EMPTY -> f.ship.store(this);
        }
    }
    private void place() {
        var player=f.mc.player;
        if (plan.stand()!=null && !player.blockPosition().equals(plan.stand())) {
            f.status="前往放盒位置 · "+site;
            if (++settle>230 || !f.walk.stand(plan.stand())) retrySite();
            return;
        }
        if (f.walk.active()) {f.walk.stop();settle=0;}
        if (++settle>45 || !sites.valid(plan)) {retrySite();return;}
        if (!player.onGround() || player.getDeltaMovement().horizontalDistanceSqr()>.0004) return;
        prepareHand();
        f.cargo.inv.setSelectedSlot(hot);
        if (!ItemStack.matches(f.cargo.inv.getItem(hot),kind)) throw new IllegalStateException("待放盒不符");
        if (plan.sneak()) {
            var key=f.mc.options.keyShift;
            if (!sneaking && !key.isDown()) {key.setDown(true);sneaking=true;return;}
            if (!player.isShiftKeyDown() || !player.getLastSentInput().shift()) return;
        } else if (player.isShiftKeyDown()) return;
        var hit=sites.hit(site);
        if (hit==null) {retrySite();return;}
        f.walk.look(hit.getLocation());
        if (++aimed<3) return;
        var ray=player.pick(player.blockInteractionRange(),1,false);
        if (!(ray instanceof BlockHitResult actual) || actual.getType()!=HitResult.Type.BLOCK ||
                !actual.getBlockPos().equals(hit.getBlockPos()) || actual.getDirection()!=Direction.UP) return;
        transition(Phase.PLACE);
        try {f.use(actual);} finally {releaseSneak();}
        if (f.cargo.inv.getItem(hot).isEmpty()) f.cargo.expected[hot]=ItemStack.EMPTY;
        f.delay=5;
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
        for (int i=0;i<now.size();i++) {
            var item=now.get(i);
            if (item.isEmpty()) continue;
            String key=Catalog.id(item);
            boolean primary=key.equals(fetch.id);
            if (!primary && !fetch.mixed()) {f.pause("原料盒混入其他物品");return;}
            int wanted=primary?left:fetch.alsoWanted(item);
            if (wanted==0 || !primary && left>0 && Slots.counts(now).containsKey(fetch.id)) continue;
            int dest=f.cargo.destination(f.menu,item,1);
            if (dest<0) {
                if (!primary) continue;
                if (!f.extras.needsSpace()) blocked="背包周转空间不足";
                break;
            }
            int n=Math.min(wanted,Math.min(item.getCount(),Slots.capacity(f.menu.getSlot(dest),item)));
            f.cargo.move(f.mc,f.menu,i,dest,n,false);
            fetch.received(key,n);
            manifest=Slots.container(f.menu);f.delay=2;return;
        }
        f.close();transition(Phase.VERIFY);
    }
    private void mine() {
        if (started && f.level.getBlockState(site.pos()).isAir()) {
            mined();return;
        }
        if (f.mc.player.isCreative() || !valid() || pickHand!=hot && !f.cargo.inv.getItem(hot).isEmpty()) {
            f.pause("原料盒或手持状态变化，已停止挖掘 · "+location());return;
        }
        if (!started && pickHand<0 && selectPick()) return;
        f.cargo.inv.setSelectedSlot(pickHand>=0?pickHand:hot);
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
        if (f.level.getBlockState(site.pos()).isAir()) mined();
    }
    private void mined() {
        started=false;
        f.cargo.inv.setSelectedSlot(oldHand);
        // Keep the swap until the server has sent the pickup and tool wear.
        // The dropped box may arrive in the pick's original inventory slot.
        transition(Phase.PICKUP);
    }
    private void pickup() {
        int inv=f.cargo.pickup(kind,manifest);
        if (inv>=0) {
            f.walk.stop();returned=f.cargo.inv.getItem(inv).copy();
            restore();
            transition(manifest.stream().allMatch(ItemStack::isEmpty)?Phase.STORE_EMPTY:Phase.RETURN);
            if (pickup!=null && pickup.unexpectedPickup()) f.pause("原料盒来源变化，归还前请核对 · "+location());
            return;
        }
        if (pickup==null) {f.pause("无法确认原料盒的挖掘记录 · "+location());return;}
        pickup.follow("原料盒");
        if (!f.paused && time>180) f.pause("尚未捡回原料盒 · "+location());
    }
    boolean matchesEmpty(ItemStack stack) {
        return ItemStack.matches(stack,returned) && Slots.boxMatches(stack,kind,manifest) &&
                manifest.stream().allMatch(ItemStack::isEmpty);
    }
    void verifyEmpty() {transition(Phase.VERIFY_EMPTY);}
    private void restoreBox() {
        var a=f.open(source,fetch.shelf.mode());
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
        if (!ItemStack.matches(current,returned) || !fetch.refreshSupply()) {
            f.pause("原料盒归位待核对 · "+location());return;
        }
        f.order.notes.add("原料盒已归位 · "+source.p()+" · 第 "+(originalSlot+1)+" 格 · 余量 "+
                Slots.counts(manifest).getOrDefault(fetch.id,0));
        fetch.box=null;
        fetch.update(fetch.remaining,false);
        if (!blocked.isBlank()) {f.close();f.pause(blocked+"，原料盒已归位");fetch.phase=CollectionRun.Phase.CHECK;return;}
        fetch.phase=CollectionRun.Phase.MOVE;
        f.checkpoint();
    }
}
