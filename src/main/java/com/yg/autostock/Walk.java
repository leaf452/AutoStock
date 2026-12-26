package com.yg.autostock;

import java.util.*;
import baritone.api.*;
import baritone.api.pathing.goals.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.phys.*;
import static com.yg.autostock.Warehouse.*;

/** Baritone moves only. All block interactions are gated by a fresh client ray cast. */
final class Walk {
    private final Minecraft mc;
    private final List<Runnable> restore=new ArrayList<>();
    private final List<Runnable> enforce=new ArrayList<>();
    private boolean taskScope;
    private IBaritone agent;
    private Goal goal;
    private Goal terminal;
    private final Deque<BlockPos> road=new ArrayDeque<>();
    private int age;
    private int turns, offCourse;
    private P dest;
    private final Set<BlockPos> excluded=new HashSet<>();
    private P lastTarget;
    private int repositions;
    private boolean jumpOnly,groundRoute;
    private int groundFailures;
    private P pickupTarget;
    private boolean pursuingDrop;
    private BlockPos pickupStand;
    private Vec3 pickupProgress;
    private int pickupStall;
    private final Set<BlockPos> triedPickup=new HashSet<>();
    void rejectStand(P p) {
        if (!p.equals(lastTarget)) excluded.clear();
        lastTarget=p;
        excluded.add(mc.player.blockPosition().immutable());stop();
    }
    void clearRetries() {
        excluded.clear();lastTarget=null;repositions=groundFailures=0;jumpOnly=groundRoute=false;
        pickupTarget=null;triedPickup.clear();
    }
    Walk(Minecraft mc) { this.mc=mc; }
    private <V> void guard(Settings.Setting<V> setting, V value) {
        V prev=setting.value;
        restore.add(()->{ if (Objects.equals(setting.value,value)) setting.value=prev; });
        enforce.add(()->{ if (!Objects.equals(setting.value,value)) setting.value=value; });
        setting.value=value;
    }
    private IBaritone available() {
        var agent=BaritoneAPI.getProvider().getPrimaryBaritone();
        if (agent.getPathingBehavior().isPathing() || agent.getCustomGoalProcess().isActive()
                || agent.getPathingControlManager().mostRecentInControl().filter(p->p.isActive() && !p.isTemporary()).isPresent())
            throw new IllegalStateException("Baritone 有其他任务，请先停止该任务");
        return agent;
    }
    void beginTask() {
        if (!taskScope) {
            available();
            restrict();
            taskScope=true;
        } else for (Runnable r:enforce) r.run();
    }
    void endTask() {
        taskScope=false;
        stop();
    }
    private void prepare() {
        agent=available();
        if (!taskScope) restrict();
    }
    private void restrict() {
        var cfg=BaritoneAPI.getSettings();
        try {
            guard(cfg.allowBreak,false);guard(cfg.allowBreakAnyway,List.of());guard(cfg.allowPlace,false);
            guard(cfg.allowInventory,false);guard(cfg.allowWaterBucketFall,false);guard(cfg.autoTool,false);
            guard(cfg.allowDownward,false);guard(cfg.walkWhileBreaking,false);
            guard(cfg.allowParkour,false);guard(cfg.allowParkourAscend,false);guard(cfg.allowParkourPlace,false);
            guard(cfg.allowPlaceInFluidsFlow,false);guard(cfg.allowPlaceInFluidsSource,false);
            guard(cfg.assumeWalkOnWater,false);guard(cfg.assumeWalkOnLava,false);
            guard(cfg.allowWalkOnMagmaBlocks,false);guard(cfg.allowOvershootDiagonalDescend,false);
            guard(cfg.maxFallHeightNoWater,Math.min(2,cfg.maxFallHeightNoWater.value));
            guard(cfg.rightClickContainerOnArrival,false);
            guard(cfg.freeLook,true);guard(cfg.allowSprint,true);
        } catch (RuntimeException | LinkageError failure) {
            restoreSettings();throw failure;
        }
    }
    private void restoreSettings() {
        for (Runnable r:restore) r.run();
        restore.clear();enforce.clear();
    }
    void stop() {
        try {
            if (goal!=null && agent!=null && (agent.getCustomGoalProcess().getGoal()==goal ||
                    agent.getPathingBehavior().getGoal()==goal)) {
                agent.getPathingBehavior().cancelEverything();
                agent.getInputOverrideHandler().clearAllKeys();
            }
        } finally {
            if (!taskScope) restoreSettings();
            goal=terminal=null; road.clear(); agent=null; age=0; dest=null;
            turns=offCourse=0;
        }
    }
    boolean active() { return goal!=null; }
    boolean onRoad() {return !road.isEmpty();}
    private void leg() {
        while (onRoad() && road.getFirst().equals(mc.player.blockPosition())) road.removeFirst();
        goal=onRoad()?new GoalBlock(road.getFirst()):terminal;
        age=0;
        agent.getCustomGoalProcess().setGoalAndPath(goal);
    }
    private boolean go(P target, Goal request) {
        boolean preferSoul=AutoStock.db==null || AutoStock.db.cfg.soulRoad;
        if (goal!=null && (!target.equals(dest) || onRoad() && !preferSoul)) stop();
        if (goal==null) {
            if (request==null) return false;
            var stops=preferSoul?SoulRoad.find(mc,target):List.<BlockPos>of();
            prepare();terminal=request;dest=target;road.addAll(stops);
            leg();
            faceRoute((onRoad()?Vec3.atBottomCenterOf(road.getFirst()):target.center()).subtract(mc.player.position()));
        } else if (onRoad()) {
            if (road.getFirst().equals(mc.player.blockPosition())) leg();
            else if (!SoulRoad.open(mc,road.getFirst()) || age>200 ||
                    age>20 && !agent.getPathingBehavior().isPathing() && !agent.getCustomGoalProcess().isActive()) {
                road.clear();leg();
            }
        }
        if (turns<2 && age>=3) {
            var path=agent.getPathingBehavior().getCurrent();
            if (path!=null) {
                var nodes=path.getPath().positions();
                int i=path.getPosition();
                if (i>=0 && i+1<nodes.size()) {
                    var end=nodes.get(Math.min(i+3,nodes.size()-1));
                    faceRoute(Vec3.atBottomCenterOf(end).subtract(Vec3.atBottomCenterOf(nodes.get(i))));
                }
            }
        }
        if (++age>700 || (age>20 && !agent.getPathingBehavior().isPathing() &&
                !agent.getCustomGoalProcess().isActive())) { stop(); return false; }
        return true;
    }
    // At most an initial heading and a correction for a sustained bend per route.
    private void faceRoute(Vec3 direction) {
        if (direction.horizontalDistanceSqr()<.25 || turns>=2) return;
        var player=mc.player;
        float yaw=(float)Math.toDegrees(Math.atan2(-direction.x,direction.z));
        float change=net.minecraft.util.Mth.wrapDegrees(yaw-player.getYRot());
        if (turns>0) {
            if (Math.abs(change)<48) {offCourse=0;return;}
            if (++offCourse<3) return;
        }
        if (Math.abs(change)>6) player.setYRot(player.getYRot()+change);
        if (Math.abs(player.getXRot())>20) player.setXRot(5);
        turns++;offCourse=0;
    }
    boolean near(P p, int radius) {
        return go(p, new GoalNear(p.pos(),radius));
    }
    boolean stand(BlockPos p) {return go(P.of(p),new GoalBlock(p));}
    /** A drop can land on a replacement box, beside a wall or between block centres.
     * Pick a walkable position whose player pickup volume actually touches the entity. */
    boolean collect(P origin,net.minecraft.world.entity.item.ItemEntity drop) {
        boolean visible=drop!=null;
        P target=visible?P.of(drop.blockPosition()):origin;
        AABB item=visible?drop.getBoundingBox():AABB.ofSize(origin.center(),.25,.25,.25);
        var player=mc.player;
        if (!target.equals(pickupTarget) || pursuingDrop!=visible) {
            stop();triedPickup.clear();pickupTarget=target;pursuingDrop=visible;
            pickupStand=null;pickupProgress=null;pickupStall=0;
        }
        if (player.getBoundingBox().inflate(.92,.44,.92).intersects(item)) {
            if (active()) stop();
            return true;
        }
        if (active()) {
            if (pickupProgress==null || player.position().distanceToSqr(pickupProgress)>.04) {
                pickupProgress=player.position();pickupStall=0;
            }
            if (++pickupStall<=28 && go(target,null)) return true;
            if (pickupStand!=null) triedPickup.add(pickupStand);
            stop();
        }
        if (!mc.level.hasChunkAt(target.pos())) return near(target,2);
        pickupStand=null;
        double best=Double.POSITIVE_INFINITY;
        var feet=player.blockPosition();
        for (var raw:BlockPos.betweenClosed(target.pos().offset(-1,-2,-1),target.pos().offset(1,1,1))) {
            var stand=raw.immutable();
            if (stand.equals(feet) || triedPickup.contains(stand) || !mc.level.hasChunkAt(stand)) continue;
            Vec3 center=standingPoint(stand);
            if (center==null) continue;
            var contact=player.getBoundingBox().move(center.subtract(player.position())).inflate(.92,.44,.92);
            // Prefer the drop itself. Stopping beside a chest can leave a foot on its rim.
            if (!contact.intersects(item)) continue;
            double cost=center.distanceToSqr(item.getCenter())+(stand.equals(target.pos())?0:1);
            if (cost<best) {best=cost;pickupStand=stand;}
        }
        if (pickupStand==null) {
            triedPickup.clear();
            return false;
        }
        pickupProgress=player.position();pickupStall=0;
        return go(target,new GoalBlock(pickupStand));
    }
    boolean approach(Node n) {
        if (n.p().equals(dest)) {
            if (go(n.p(),null)) return true;
            if (++repositions>3) return false;
            if (groundRoute) groundFailures++;
            excluded.add(mc.player.blockPosition().immutable());
        }
        if (!n.p().equals(lastTarget)) clearRetries();
        lastTarget=n.p();
        if (!mc.level.hasChunkAt(n.p().pos())) return near(n.p(),3);
        List<Goal> spots=new ArrayList<>(),fallback=new ArrayList<>(),jumps=new ArrayList<>(),raisedJumps=new ArrayList<>();
        var player=mc.player;
        var feet=player.blockPosition();
        boolean here=jumpFromHere(n)!=null;
        for (BlockPos candidate : BlockPos.betweenClosed(n.p().pos().offset(-5,-8,-5),n.p().pos().offset(5,3,5))) {
            if (excluded.contains(candidate) || candidate.equals(feet)) continue;
            if (!mc.level.hasChunkAt(candidate)) continue;
            var base=standingPoint(candidate);
            if (base==null) continue;
            Vec3 stand=base.add(0,player.getEyeHeight(),0);
            if (hit(n,stand)!=null) {
                (candidate.getY()==feet.getY()?spots:fallback).add(new GoalBlock(candidate.immutable()));
            } else if (!here && empty(candidate.above(2)) && jumpHit(n,stand)!=null &&
                    jumpClear(player.getBoundingBox().move(base.subtract(player.position()))))
                (candidate.getY()==feet.getY()?jumps:raisedJumps).add(new GoalBlock(candidate.immutable()));
        }
        // Baritone may jump into a recess just to reach a ledge. Keep the approach
        // on the aisle floor whenever an interaction is possible from there.
        if (spots.isEmpty() && !here && jumps.isEmpty()) spots=fallback;
        if (jumps.isEmpty() && !here && (spots.isEmpty() || groundFailures>=2)) jumps=raisedJumps;
        groundRoute=!spots.isEmpty() && (groundFailures<2 || !here && jumps.isEmpty());
        jumpOnly=!groundRoute;
        if (jumpOnly && here) return true;
        if (jumpOnly) spots=jumps;
        return go(n.p(),spots.isEmpty() ? null : new GoalComposite(spots.toArray(Goal[]::new)));
    }
    private Vec3 standingPoint(BlockPos p) {
        if (!empty(p.above()) || empty(p.below())) return null;
        var state=mc.level.getBlockState(p);
        var shape=state.getCollisionShape(mc.level,p);
        if (shape.isEmpty()) return Vec3.atBottomCenterOf(p);
        return state.getBlock() instanceof CarpetBlock?Vec3.atBottomCenterOf(p).add(0,shape.max(Direction.Axis.Y),0):null;
    }
    private boolean empty(BlockPos p) {
        return mc.level.getBlockState(p).getCollisionShape(mc.level,p).isEmpty();
    }
    BlockHitResult hit(Node node) {
        if (node.p().equals(lastTarget) && excluded.contains(mc.player.blockPosition())) return null;
        double reach=mc.player.blockInteractionRange();
        if (mc.player.pick(reach,1,false) instanceof BlockHitResult actual && actual.getType()==HitResult.Type.BLOCK &&
                node.has(P.of(actual.getBlockPos())) && actual.getLocation().distanceTo(mc.player.getEyePosition())<=reach-.002)
            return actual;
        return hit(node,mc.player.getEyePosition());
    }
    private BlockHitResult jumpHit(Node node,Vec3 eye) {
        if (node.p().y()<eye.y) return null;
        for (double lift:new double[]{1.19,.9,.6,.36}) {
            var ray=hit(node,eye.add(0,lift,0));
            if (ray!=null) return ray;
        }
        return null;
    }
    BlockHitResult jumpHit(Node n) {
        return jumpOnly && n.p().equals(lastTarget)?jumpFromHere(n):null;
    }
    private boolean jumpClear(AABB body) {
        return mc.level.noCollision(mc.player,body.expandTowards(0,1.26,0));
    }
    private BlockHitResult jumpFromHere(Node n) {
        var p=mc.player;
        if (!p.onGround() || p.isPassenger() || p.isInWater() || p.isInLava() ||
                n.p().equals(lastTarget) && excluded.contains(p.blockPosition())) return null;
        var hit=jumpHit(n,p.getEyePosition());
        if (hit==null || !jumpClear(p.getBoundingBox())) return null;
        return hit;
    }
    private BlockHitResult hit(Node n,Vec3 from) {
        var a=hit(n.p(),from);
        return a!=null || n.other()==null ? a : hit(n.other(),from);
    }
    private BlockHitResult hit(P p,Vec3 from) {
        Vec3 center=p.center();
        double reach=mc.player.blockInteractionRange();
        if (center.distanceTo(from)>reach+0.88 || !mc.level.hasChunkAt(p.pos())) return null;
        var state=mc.level.getBlockState(p.pos());
        var shape=state.getShape(mc.level,p.pos());
        if (shape.isEmpty()) return null;
        var bounds=shape.bounds().move(p.pos());
        if (bounds.distanceToSqr(from)>reach*reach) return null;
        // A chest is recessed by 1/16 block. Test points just inside the visible
        // faces of its real outline, including the lowest reachable edge.
        Vec3 mid=bounds.getCenter();
        var inset=bounds.deflate(.004);
        Vec3 closest=new Vec3(Math.clamp(from.x,inset.minX,inset.maxX),Math.clamp(from.y,inset.minY,inset.maxY),
                Math.clamp(from.z,inset.minZ,inset.maxZ));
        BlockHitResult best=null;
        double score=Double.MAX_VALUE;
        for (int i=0;i<15;i++) {
            Vec3 point=switch (i) {
                case 0 -> mid;
                case 1 -> new Vec3(mid.x,mid.y,closest.z);
                case 2 -> new Vec3(closest.x,mid.y,mid.z);
                case 3 -> new Vec3(mid.x,closest.y,mid.z);
                case 4 -> new Vec3(mid.x,closest.y,closest.z);
                case 5 -> new Vec3(closest.x,closest.y,mid.z);
                case 6 -> new Vec3(closest.x,mid.y,closest.z);
                default -> new Vec3(((i-7)&1)==0?inset.minX:inset.maxX,((i-7)&2)==0?inset.minY:inset.maxY,
                        ((i-7)&4)==0?inset.minZ:inset.maxZ);
            };
            var ray=mc.level.clip(new ClipContext(from,point,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,mc.player));
            if (ray.getType()==HitResult.Type.BLOCK && ray.getBlockPos().equals(p.pos())
                    && from.distanceTo(ray.getLocation())<=reach-.012) {
                Vec3 offset=ray.getLocation().subtract(mid);
                var side=ray.getDirection();
                double edge=Math.max(side.getStepX()==0?Math.abs(offset.x):0,Math.max(
                        side.getStepY()==0?Math.abs(offset.y):0,side.getStepZ()==0?Math.abs(offset.z):0));
                if (edge<score) {best=ray;score=edge;}
                if (score<.13) break;
            }
        }
        return best;
    }
    void look(Vec3 at) {
        Vec3 d=at.subtract(mc.player.getEyePosition());
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
    }
}
