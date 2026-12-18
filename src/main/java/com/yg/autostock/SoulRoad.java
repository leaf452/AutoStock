package com.yg.autostock;

import java.util.*;
import java.util.function.BiPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.phys.Vec3;
import static com.yg.autostock.Warehouse.*;

final class SoulRoad {
    private record Link(BlockPos at,double cost,int tiles,Link prev) {}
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
        if (start.subtract(end).horizontalDistance()<4) return List.of();
        var tiles=new LinkedHashSet<BlockPos>();
        for (var area:AutoStock.db.world.depot.areas) {
            if (area.mode()!=Mode.ROAD || tiles.size()>=32768) continue;
            area.visit(p->{
                var feet=p.pos().above();
                if (tiles.size()>=32768) return;
                if (open(mc,feet)) tiles.add(feet);
                // Old road selections have a single Y even when the middle rises by one.
                else if (area.a().y()==area.b().y()) {
                    if (open(mc,feet.above())) tiles.add(feet.above());
                    else if (open(mc,feet.below())) tiles.add(feet.below());
                }
            });
        }
        return path(tiles,start,end,(from,to)->{
            if (from.getY()==to.getY()) return true;
            var lower=from.getY()<to.getY()?from:to;
            return mc.level.getBlockState(lower.above(2)).isAir();
        });
    }
    static List<BlockPos> path(Set<BlockPos> tiles,Vec3 start,Vec3 end) {
        return path(tiles,start,end,(from,to)->true);
    }
    // Compare routes using a discount on road tiles and a bounded allowance for joining the road.
    static List<BlockPos> path(Set<BlockPos> tiles,Vec3 start,Vec3 end,BiPredicate<BlockPos,BlockPos> canStep) {
        if (tiles.size()<4) return List.of();
        var best=new HashMap<BlockPos,Link>();
        var queue=new PriorityQueue<Link>(Comparator.comparingDouble(Link::cost));
        double direct=start.subtract(end).horizontalDistance();
        double limit=direct+Math.min(4,direct*.2);
        for (var p:tiles) {
            var offset=start.subtract(Vec3.atBottomCenterOf(p));
            double enter=offset.horizontalDistance();
            if (enter>Math.min(direct,32) || Math.abs(offset.y)>Math.max(1.125,enter*.25)) continue;
            Link node=new Link(p,enter+Math.abs(offset.y)*.75,1,null);
            best.put(p,node);queue.add(node);
        }
        Link last=null;
        while (!queue.isEmpty()) {
            Link cur=queue.poll();
            if (best.get(cur.at)!=cur || cur.cost>=limit) continue;
            var exit=end.subtract(Vec3.atBottomCenterOf(cur.at));
            double full=cur.cost+exit.horizontalDistance()+Math.abs(exit.y)*.75;
            if (cur.tiles>=4 && full<limit) {limit=full;last=cur;}
            for (var d:Direction.Plane.HORIZONTAL) {
                var neighbor=cur.at.relative(d);
                for (int rise=-1;rise<=1;rise++) {
                    var next=neighbor.offset(0,rise,0);
                    if (!tiles.contains(next) || !canStep.test(cur.at,next)) continue;
                    var old=best.get(next);
                    double cost=cur.cost+.45+Math.abs(rise)*.35;
                    if (old==null || old.cost>cost) {
                        Link update=new Link(next,cost,cur.tiles+1,cur);
                        best.put(next,update);queue.add(update);
                    }
                }
            }
        }
        if (last==null) return List.of();
        var points=new ArrayList<BlockPos>();
        for (Link node=last;node!=null;node=node.prev) points.add(node.at);
        Collections.reverse(points);
        var stops=new ArrayList<BlockPos>();
        BlockPos prev=null;
        int lastStop=-1;
        for (int i=0;i<points.size()-1;i++) {
            var direction=points.get(i+1).subtract(points.get(i));
            // Keep each change of grade and regularly anchor long segments to the registered road.
            if (!direction.equals(prev) || direction.getY()!=0 || i-lastStop>=8) {
                stops.add(points.get(i));
                lastStop=i;
            }
            prev=direction;
        }
        stops.add(points.getLast());
        return stops;
    }
}
