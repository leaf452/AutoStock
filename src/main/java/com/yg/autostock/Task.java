package com.yg.autostock;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.BlockHitResult;
import static com.yg.autostock.Warehouse.*;

abstract class Task {
    enum Access { WAIT, READY, FAILED }
    final Minecraft mc;
    final ClientLevel level;
    final Data db;
    final Warehouse wh;
    final Walk walk;
    boolean paused,finished;
    String status="准备中", reason="", error="";
    int delay, tick;
    private int waiting;
    private long serial;
    private Node pending;
    private MenuType<?> wanted;
    private P facing;
    private int stable,aimTicks;
    private net.minecraft.world.phys.Vec3 lastEye;
    private BlockHitResult lastAim;
    private Node jumping;
    private int jumps,airTicks,settle;
    private boolean landing;
    private int landedTicks;
    private Node nearTarget;
    private int nearTicks;
    AbstractContainerMenu menu;
    final Meal meal;
    final BootCare boots;
    Task(Minecraft mc,Data db) {
        this.mc=mc; this.db=db; level=mc.level; wh=db.world.depot;
        walk=new Walk(mc);
        meal=new Meal(this);
        boots=new BootCare(this);
    }
    abstract void step();
    void checkpoint() {}
    void onResume() {}
    void onEnd() {}
    boolean canEatNow() {return true;}
    boolean canRepairNow() {return canEatNow();}
    boolean beforeStep() {return true;}
    boolean betweenMenus() {return pending==null && menu==null;}
    P fixedStand(Node n) {return null;}
    boolean atStand(P p) {
        if (!mc.player.blockPosition().equals(p.pos())) {
            if (!walk.stand(p.pos())) error="无法到达合成站工作位 · "+p;
            return false;
        }
        if (walk.active()) {walk.stop();resetAim();}
        return mc.player.onGround() && mc.player.getDeltaMovement().horizontalDistanceSqr()<.0004;
    }
    void beforeMeal() {}
    String info() {return status;}
    boolean ownsScreen() {
        return (menu!=null || pending!=null) && mc.gui.screen() instanceof AbstractContainerScreen<?> sc &&
                sc.getMenu()==mc.player.containerMenu && mc.player.containerMenu!=mc.player.inventoryMenu;
    }
    void run() {
        if (finished || paused || mc.isPaused()) return;
        walk.beginTask();
        if (mc.level!=level || mc.player==null || !mc.player.isAlive() || mc.player.isSpectator()) {
            pause("玩家状态或世界已改变"); return;
        }
        if (mc.gui.screen()!=null && !ownsScreen()) {
            pause("其他界面已打开"); return;
        }
        if (menu!=null && mc.player.containerMenu!=menu) {
            if (boots.active()) {resetAccess();pause("维护靴子时容器已关闭，请核对后继续");return;}
            if (meal.active()) {resetAccess();pause("食物容器已关闭，请核对后继续");return;}
            if (!lostMenu()) { pause("容器已关闭，请核对 "+position());return; }
        }
        if (pending==null && menu==null && mc.player.containerMenu!=mc.player.inventoryMenu) {
            pause("出现了其他容器，请检查");return;
        }
        if (++tick%16==1) mc.player.sendOverlayMessage(Component.literal("§b备货 §f"+info()));
        if (delay>0) {delay--; return;}
        if (landing && jumping==null && pending==null && menu==null) {
            if (!mc.player.onGround() && !mc.player.isInWater() && ++landedTicks<35) return;
            landing=false;
        }
        if (meal.active()) {meal.run();return;}
        if (boots.active()) {boots.run();return;}
        if (!beforeStep()) return;
        if (betweenMenus() && canRepairNow() && boots.due()) {
            beforeMeal();resetAccess();boots.start();return;
        }
        if (pending==null && menu==null && canEatNow() && meal.due()) {
            beforeMeal();walk.stop();resetAccess();meal.start();return;
        }
        step();
    }
    String position() {return pending==null ? "" : pending.p().toString();}
    boolean lostMenu() {return false;}
    void pause(String why) {
        if (finished) return;
        paused=true; reason=why;
        boots.release();
        meal.release();
        walk.endTask();
        checkpoint();
        if (mc.player!=null) mc.player.sendSystemMessage(Component.literal("§e[自动备货] 已暂停 · "+why));
    }
    void resume() {
        if (!paused || finished) return;
        if (mc.level!=level || mc.player==null || !mc.player.isAlive() || mc.player.isSpectator())
            throw new IllegalStateException("世界或玩家状态不符");
        if (!mc.player.containerMenu.getCarried().isEmpty()) throw new IllegalStateException("请先处理光标上的物品");
        if (menu!=null && menu!=mc.player.containerMenu) {
            if (boots.active()) resetAccess();
            else if (!lostMenu()) throw new IllegalStateException("上次操作未核实，请检查 "+position());
        }
        if (boots.active()) boots.resume();
        else if (!meal.active()) onResume();
        walk.beginTask();
        paused=false; reason=""; resetAim();
    }
    void finish(String summary) {
        boots.release();
        meal.release();
        walk.endTask();
        status=summary; finished=true; paused=false;
        onEnd();
        if (mc.player!=null) mc.player.sendSystemMessage(Component.literal("§b[自动备货] §f"+summary));
    }
    void cancel() {
        if (menu!=null && mc.player!=null && mc.player.containerMenu==menu && menu.getCarried().isEmpty()) close();
        finish("任务已停止 · 请按记录核对货物");
    }
    void stopWorld() { boots.release();meal.release();walk.endTask(); paused=true; reason="已离开世界，请核对物品"; checkpoint(); }
    void resetAccess() {
        nearTarget=null;nearTicks=0;
        menu=null; pending=null; wanted=null; waiting=0; resetAim(); walk.stop();walk.clearRetries();
    }
    void close() {
        if (menu!=null && mc.player.containerMenu==menu) {
            if (!menu.getCarried().isEmpty()) throw new IllegalStateException("光标上有物品，暂不关箱");
            mc.player.closeContainer();
        }
        resetAccess();
        delay=Math.max(4,delay);
    }
    static MenuType<?> expected(Block b, Node n) {
        if (b instanceof ChestBlock || b instanceof BarrelBlock)
            return n.other()==null ? MenuType.GENERIC_9x3 : MenuType.GENERIC_9x6;
        if (b instanceof ShulkerBoxBlock) return MenuType.SHULKER_BOX;
        if (b instanceof HopperBlock) return MenuType.HOPPER;
        if (b instanceof DispenserBlock) return MenuType.GENERIC_3x3;
        if (b==Blocks.CRAFTING_TABLE) return MenuType.CRAFTING;
        if (b==Blocks.STONECUTTER) return MenuType.STONECUTTER;
        if (b instanceof AnvilBlock) return MenuType.ANVIL;
        return null;
    }
    boolean correct(Node n,Mode mode) {
        if (!intact(level,n)) return false;
        var b=level.getBlockState(n.p().pos()).getBlock();
        return switch (mode) {
            case MACHINE -> b instanceof ShulkerBoxBlock;
            case TABLE -> b==Blocks.CRAFTING_TABLE;
            case CUTTER -> b==Blocks.STONECUTTER;
            case ANVIL -> b instanceof AnvilBlock;
            default -> supported(b,mode);
        };
    }
    private Access failed(String why) { error=why; resetAccess(); return Access.FAILED; }

    void resetAim() {facing=null;lastAim=null;stable=0;aimTicks=0;lastEye=null;jumping=null;jumps=airTicks=settle=0;}
    private BlockHitResult airborne(Node n,BlockHitResult hit) {
        if (++airTicks>35) {error="跳跃视线受阻";return null;}
        if (!mc.player.onGround() && hit!=null) {
            walk.look(hit.getLocation());
            double reach=mc.player.blockInteractionRange();
            if (!mc.player.isShiftKeyDown() && mc.player.pick(reach,1,false) instanceof BlockHitResult actual &&
                    actual.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK &&
                    hit.getBlockPos().equals(actual.getBlockPos()) && mc.player.getEyePosition().distanceTo(actual.getLocation())<=reach-.002)
                return actual;
        }
        return null;
    }
    /** Require the player's real crosshair and a fresh ray from the eye to agree. */
    BlockHitResult aim(Node n) {
        error="";
        P fixed=fixedStand(n);
        if (fixed!=null && !atStand(fixed)) return null;
        if (!n.equals(nearTarget) || n.dist(mc.player.position())>100) {nearTarget=n;nearTicks=0;}
        if (++nearTicks>150) {walk.stop();error="无法找到可点击的站位";return null;}
        BlockHitResult hit=walk.hit(n);
        if (jumping!=null && !jumping.equals(n)) resetAim();
        if (jumping!=null && (!mc.player.onGround() || airTicks<2)) return airborne(n,hit);
        if (hit==null) {
            if (fixed!=null) {error="合成站工作位视线受阻或距离过远 · "+n.p();return null;}
            var high=walk.jumpHit(n);
            if (high!=null) {
                if (walk.active()) {walk.stop();resetAim();}
                if (mc.player.isShiftKeyDown()) {error="请松开潜行键";return null;}
                if (jumps>=2 || ++settle>40) {error="跳跃视线受阻";return null;}
                walk.look(high.getLocation());
                mc.player.setSprinting(false);
                if (settle<3 || mc.player.getDeltaMovement().horizontalDistanceSqr()>.000025) return null;
                jumping=n;airTicks=0;jumps++;
                landing=true;landedTicks=0;
                mc.player.jumpFromGround();
                return null;
            }
            resetAim();
            if (!walk.approach(n)) error="无法到达或视线受阻";
            return null;
        }
        if (walk.active()) {walk.stop(); resetAim();}
        if (!n.p().equals(facing)) {resetAim();facing=n.p();}
        if (++aimTicks>50 && stable<2) {error="视角不稳定";return null;}
        var eye=mc.player.getEyePosition();
        boolean still=lastEye!=null && eye.distanceToSqr(lastEye)<0.0001;
        lastEye=eye;
        boolean aligned=mc.player.pick(mc.player.blockInteractionRange(),1.0f,false) instanceof BlockHitResult actual &&
                actual.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK && hit.getBlockPos().equals(actual.getBlockPos());
        boolean unchanged=lastAim!=null && lastAim.getBlockPos().equals(hit.getBlockPos()) &&
                lastAim.getDirection()==hit.getDirection();
        lastAim=hit;
        walk.look(hit.getLocation());
        if (!still || !aligned || !unchanged) {stable=0;return null;}
        if (++stable<2) return null;
        if (mc.player.isShiftKeyDown()) {error="请松开潜行键"; return null;}
        return hit;
    }
    void use(BlockHitResult hit) {
        var result=mc.gameMode.useItemOn(mc.player,InteractionHand.MAIN_HAND,hit);
        if (result instanceof net.minecraft.world.InteractionResult.Success s &&
                s.swingSource()==net.minecraft.world.InteractionResult.SwingSource.PREDICTED)
            mc.player.swing(InteractionHand.MAIN_HAND,mc.player.getMainHandItem().getInteractAnimation(),false);
        resetAim();
    }
    Access open(Node n,Mode mode) {
        error="";
        if (pending!=null && !pending.equals(n)) throw new IllegalStateException("上一个操作尚未关闭 "+pending.p());
        if (menu!=null) {
            if (mc.player.containerMenu!=menu || !correct(n,mode)) throw new IllegalStateException("正在操作的容器发生变化 "+n.p());
            if (!menu.getCarried().isEmpty()) throw new IllegalStateException("请检查光标上的物品");
            return Access.READY;
        }
        if (pending!=null) {
            var actual=mc.player.containerMenu;
            if (actual!=mc.player.inventoryMenu) {
                if (actual.getType()!=wanted || !correct(n,mode)) {
                    if (actual.getCarried().isEmpty()) mc.player.closeContainer();
                    delay=4;
                    return failed("打开了其他容器");
                }
                if (Slots.synced==actual && Slots.syncSerial>serial && actual.getCarried().isEmpty()) {
                    menu=actual;
                    return Access.READY;
                }
            }
            if (++waiting>100) {
                if (actual!=mc.player.inventoryMenu && actual.getCarried().isEmpty()) mc.player.closeContainer();
                delay=8;
                return failed(actual==mc.player.inventoryMenu ? "无法打开" : "槽位同步超时");
            }
            return Access.WAIT;
        }
        if (level.hasChunkAt(n.p().pos()) && (n.other()==null || level.hasChunkAt(n.other().pos())) && !correct(n,mode))
            return failed("目标方块或大箱子连接已变化");
        var hit=aim(n);
        if (hit==null) return error.isEmpty() ? Access.WAIT : failed(error);
        if (!correct(n,mode)) return failed("目标未加载或已变化");
        var b=level.getBlockState(n.p().pos()).getBlock();
        wanted=expected(b,n);
        if (wanted==null) return failed("不支持此容器");
        if (b instanceof ChestBlock && (ChestBlock.isChestBlockedAt(level,n.p().pos()) ||
                n.other()!=null && ChestBlock.isChestBlockedAt(level,n.other().pos()))) return failed("箱盖被挡住");
        pending=n; waiting=0; serial=Slots.syncSerial;
        use(hit);
        return Access.WAIT;
    }
}
