package com.yg.autostock;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.phys.Vec3;
import static com.yg.autostock.Warehouse.*;

final class SoulRoad {
    private record Link(BlockPos at,double cost,Link prev) {}
    static P surface(Minecraft mc,P clicked) {
        var pos=clicked.pos();
        if (mc.level.getBlockState(pos).getBlock() instanceof CarpetBlock) pos=pos.below();
        if (!mc.level.getBlockState(pos).is(Blocks.SOUL_SOIL))
            throw new IllegalArgumentException("请选灵魂土或其上方的地毯");
        return P.of(pos);
    }
    static boolean open(Minecraft mc,BlockPos feet) {
        var w=mc.level;
        if (!w.hasChunkAt(feet) || !w.getBlockState(feet.below()).is(Blocks.SOUL_SOIL)) return false;
        var cover=w.getBlockState(feet);
        return (cover.isAir() || cover.getBlock() instanceof CarpetBlock) && w.getBlockState(feet.above()).isAir();
    }
    static List<BlockPos> find(Minecraft mc,P target) {
        if (AutoStock.db==null || AutoStock.db.world==null) return List.of();
        var start=mc.player.position();
        var end=target.center();
        double length=start.subtract(end).horizontalDistance();
        if (length<8) return List.of();
        int floor=mc.player.blockPosition().getY()-1;
        var tiles=new LinkedHashSet<BlockPos>();
        for (var area:AutoStock.db.world.depot.areas) {
            if (area.mode()!=Mode.ROAD || floor!=area.a().y() || tiles.size()>=32768) continue;
            area.visit(p->{
                var feet=p.pos().above();
                if (open(mc,feet)) tiles.add(feet);
            });
        }
        return path(tiles,start,end);
    }
    // Start from any plausible entry, pay a lower movement cost on connected road tiles.
    static List<BlockPos> path(Set<BlockPos> tiles,Vec3 start,Vec3 end) {
        if (tiles.size()<4) return List.of();
        var best=new HashMap<BlockPos,Link>();
        var queue=new PriorityQueue<Link>(Comparator.comparingDouble(Link::cost));
        double limit=start.subtract(end).horizontalDistance()-.6;
        for (var p:tiles) {
            double enter=start.subtract(Vec3.atBottomCenterOf(p)).horizontalDistance();
            if (enter>Math.min(limit,32)) continue;
            Link node=new Link(p,enter,null);
            best.put(p,node);queue.add(node);
        }
        Link last=null;
        while (!queue.isEmpty()) {
            Link cur=queue.poll();
            if (best.get(cur.at)!=cur || cur.cost>=limit) continue;
            double full=cur.cost+end.subtract(Vec3.atBottomCenterOf(cur.at)).horizontalDistance();
            if (full<limit) {limit=full;last=cur;}
            for (var d:Direction.Plane.HORIZONTAL) {
                var next=cur.at.relative(d);
                if (!tiles.contains(next)) continue;
                var old=best.get(next);
                if (old==null || old.cost>cur.cost+.65) {
                    Link update=new Link(next,cur.cost+.65,cur);
                    best.put(next,update);queue.add(update);
                }
            }
        }
        if (last==null) return List.of();
        var points=new ArrayList<BlockPos>();
        for (Link node=last;node!=null;node=node.prev) points.add(node.at);
        Collections.reverse(points);
        if (points.size()<4) return List.of();
        var stops=new ArrayList<BlockPos>();
        BlockPos prev=null;
        for (int i=0;i<points.size()-1;i++) {
            var direction=points.get(i+1).subtract(points.get(i));
            if (!direction.equals(prev)) stops.add(points.get(i));
            prev=direction;
        }
        stops.add(points.getLast());
        return stops;
    }
}
