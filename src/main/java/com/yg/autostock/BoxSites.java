package com.yg.autostock;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import static com.yg.autostock.Warehouse.*;

/** A temporary box needs both an upward placement face and a usable standing position. */
final class BoxSites {
    record Spot(P box,BlockPos stand,boolean sneak) {}
    private final Fulfill f;
    private final BlockPos origin;
    private final Set<P> rejected=new HashSet<>();
    private final Set<BlockPos> failedStands=new HashSet<>();
    BoxSites(Fulfill f) {this.f=f;origin=f.mc.player.blockPosition().immutable();}
    private static boolean container(Block b) {
        return b instanceof ChestBlock || b instanceof BarrelBlock || b instanceof EnderChestBlock;
    }
    boolean needsSneak(P site) {return container(f.level.getBlockState(site.pos().below()).getBlock());}
    private boolean machine(P p) {
        return f.wh.station.contains(new Node(p,null)) ||
                f.wh.machines.stream().anyMatch(m->m.box().equals(p) || m.note().equals(p));
    }
    private boolean clear(P site,boolean here) {
        var w=f.level;
        var p=site.pos();
        if (!w.hasChunkAt(p) || !w.getBlockState(p).isAir() || !w.getBlockState(p.above()).isAir()) return false;
        var support=p.below();
        var floor=w.getBlockState(support);
        if (!container(floor.getBlock()) && (!floor.isFaceSturdy(w,support,Direction.UP) ||
                !floor.isCollisionShapeFullBlock(w,support) || floor.hasBlockEntity() || floor.getBlock() instanceof CraftingTableBlock ||
                floor.is(Blocks.NOTE_BLOCK) || floor.isSignalSource())) return false;
        if (machine(site) || machine(P.of(support)) || f.wh.anvils.contains(site)) return false;
        for (var dir:Direction.values()) {
            var b=w.getBlockState(p.relative(dir)).getBlock();
            if (b instanceof HopperBlock || b==Blocks.PISTON || b==Blocks.STICKY_PISTON || b instanceof ObserverBlock ||
                    b instanceof DispenserBlock || b instanceof ShulkerBoxBlock) return false;
        }
        var room=new AABB(p).expandTowards(0,.55,0);
        return (!here || !f.mc.player.getBoundingBox().intersects(room.inflate(.08))) &&
                w.noCollision(f.mc.player,room) && w.getEntities(f.mc.player,room.inflate(.04)).isEmpty();
    }
    boolean valid(Spot s) {return clear(s.box,true) && s.sneak==needsSneak(s.box);}
    private BlockHitResult ray(P site,Vec3 eye) {
        BlockPos base=site.pos().below();
        if (!f.level.hasChunkAt(base)) return null;
        var shape=f.level.getBlockState(base).getShape(f.level,base);
        if (shape.isEmpty()) return null;
        var bounds=shape.bounds().move(base);
        double y=bounds.maxY-.006;
        if (eye.y<=bounds.maxY+.01) return null;
        double reach=f.mc.player.blockInteractionRange()-.06;
        for (double edge:new double[]{.5,.18}) {
            var to=new Vec3(base.getX()+Math.clamp(eye.x-base.getX(),edge,1-edge),y,
                    base.getZ()+Math.clamp(eye.z-base.getZ(),edge,1-edge));
            if (eye.distanceToSqr(to)>reach*reach) continue;
            var hit=f.level.clip(new ClipContext(eye,to,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,f.mc.player));
            if (hit.getType()==HitResult.Type.BLOCK && hit.getDirection()==Direction.UP && hit.getBlockPos().equals(base))
                return hit;
        }
        return null;
    }
    BlockHitResult hit(P site) {return ray(site,f.mc.player.getEyePosition());}
    private double eyeHeight(boolean sneak) {
        return f.mc.player.getEyeHeight(sneak?Pose.CROUCHING:Pose.STANDING);
    }
    private BlockPos stand(P site,boolean sneak) {
        var w=f.level;
        var p=site.pos();
        var here=f.mc.player.blockPosition();
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for (var pos:BlockPos.betweenClosed(p.offset(-3,-1,-3),p.offset(3,1,3))) {
            if (pos.equals(here) || pos.getX()==p.getX() && pos.getZ()==p.getZ() || failedStands.contains(pos) ||
                    !w.hasChunkAt(pos) || !w.getBlockState(pos.above()).isAir()) continue;
            var feet=w.getBlockState(pos);
            if (!feet.isAir() && !(feet.getBlock() instanceof CarpetBlock)) continue;
            var support=pos.below();
            var ground=w.getBlockState(support);
            if (!ground.isFaceSturdy(w,support,Direction.UP) || ground.is(Blocks.MAGMA_BLOCK) ||
                    ground.getBlock() instanceof ShulkerBoxBlock) continue;
            double cost=pos.distSqr(here)+pos.distSqr(p)*.6+Math.abs(here.getY()-pos.getY())*32;
            if (cost>=score) continue;
            Vec3 eye=Vec3.atBottomCenterOf(pos).add(0,eyeHeight(sneak)+(feet.isAir()?0:.0625),0);
            if (ray(site,eye)!=null) {best=pos.immutable();score=cost;}
        }
        return best;
    }

    void reject(Spot s) {
        rejected.add(s.box);
        if (s.stand!=null) failedStands.add(s.stand);
    }
    Spot find() {
        var player=f.mc.player;
        var current=player.position();
        var raised=new ArrayList<P>();
        int previous=-1;
        for (int radius:new int[]{5,10,18,28}) {
            var candidates=new ArrayList<P>();
            for (var raw:BlockPos.betweenClosed(origin.offset(-radius,-2,-radius),origin.offset(radius,3,radius))) {
                if (Math.max(Math.abs(raw.getX()-origin.getX()),Math.abs(raw.getZ()-origin.getZ()))<=previous) continue;
                if (!f.level.hasChunkAt(raw) || !f.level.getBlockState(raw).isAir() ||
                        f.level.getBlockState(raw.below()).isAir()) continue;
                var p=P.of(raw);
                if (!rejected.contains(p)) candidates.add(p);
            }
            previous=radius;
            candidates.sort(Comparator.comparingDouble(p->p.dist(current)));
            var other=new ArrayList<P>();
            Spot ground=null;
            for (var site:candidates) {
                boolean sneak=needsSneak(site);
                if (!sneak && ground!=null) continue;
                if (!clear(site,false)) continue;
                // Ledges above eye level can be wall tops with no safe route up.
                if (site.y()-player.blockPosition().getY()>1) {
                    raised.add(site);continue;
                }
                if (site.dist(current)<30 && !player.getBoundingBox().intersects(new AABB(site.pos()).inflate(.08)) &&
                        ray(site,current.add(0,eyeHeight(sneak),0))!=null) {
                    var result=new Spot(site,null,sneak);
                    if (sneak) return result;
                    ground=result;
                } else other.add(site);
            }
            if (ground!=null) return ground;
            var nearby=reachable(other);
            if (nearby!=null) return nearby;
        }
        return reachable(raised);
    }
    private Spot reachable(List<P> candidates) {
        for (var site:candidates) {
            boolean sneak=needsSneak(site);
            var where=stand(site,sneak);
            if (where!=null) return new Spot(site,where,sneak);
        }
        return null;
    }
}
