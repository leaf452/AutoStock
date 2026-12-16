package com.yg.autostock;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.materials.MaterialCache;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.*;
import fi.dy.masa.litematica.util.PositionUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import static com.yg.autostock.Warehouse.P;

/** Never consult a global material list, inventory count, or block-entity contents. */
final class Projection extends Blueprint {
    final LitematicaSchematic file;
    final Map<BlockState,Map<String,Integer>> cost=new IdentityHashMap<>();
    Projection(Path path) throws IOException {
        super(path);
        file=LitematicaSchematic.createFromFile(this.path.getParent(),this.path.getFileName().toString());
        if (file==null || file.getSubRegionCount()==0) throw new IOException("投影格式无效或没有区域");
        checkFile();
    }
    int regions() {return file.getSubRegionCount();}
    List<Placement> placements() {
        return DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().stream()
                .filter(this::matches).map(p->new Placement(p.getName()+"   "+P.of(p.getOrigin())+"   "+transform(p),
                        (db,level)->save(db,level,p))).toList();
    }
    boolean matches(SchematicPlacement pl) {
        if (pl==null || !pl.isEnabled() || pl.getSchematicFile()==null || pl.getSchematic()==null) return false;
        try { return Files.isSameFile(path,pl.getSchematicFile()); }
        catch (IOException e) {return false;}
    }
    String signature(SchematicPlacement pl) {
        StringBuilder raw=new StringBuilder().append(pl.getOrigin()).append(pl.getRotation()).append(pl.getMirror());
        for (String key : new TreeSet<>(file.getAreaPositions().keySet())) {
            var sub=pl.getRelativeSubRegionPlacement(key);
            if (sub==null || !sub.isEnabled()) throw new IllegalArgumentException("请启用所有子区域再比对 · "+key);
            raw.append('|').append(key).append(sub.getPos()).append(sub.getMirror()).append(sub.getRotation());
        }
        return Data.hash(raw.toString().getBytes(StandardCharsets.UTF_8));
    }
    Snapshot save(Data db, ClientLevel world, SchematicPlacement pl) throws IOException {
        checkFile();
        if (!matches(pl)) throw new IllegalArgumentException("未找到该文件的有效放置");
        String key=signature(pl);
        var counts=count(world,pl);
        var snap=new Snapshot(digest,path.getFileName().toString(),db.dimension,P.of(pl.getOrigin()),
                transform(pl),key,LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),counts);
        db.world.progress.removeIf(s->s.digest().equals(digest) && s.signature().equals(key));
        db.world.progress.addFirst(snap);
        db.save();
        return snap;
    }
    static String transform(SchematicPlacement p) {
        String rot=switch (p.getRotation()) {
            case CLOCKWISE_90 -> "右转90°"; case CLOCKWISE_180 -> "180°";
            case COUNTERCLOCKWISE_90 -> "左转90°"; default -> "0°";
        };
        return rot+switch(p.getMirror()) {
            case LEFT_RIGHT -> " 左右镜像"; case FRONT_BACK -> " 前后镜像"; default -> " 无镜像";
        };
    }
    static Function<BlockPos,BlockPos> mapper(SchematicPlacement pl, SubRegionPlacement sub, BlockPos min,
                                                int dx,int dy,int dz) {
        BlockPos zero = PositionUtils.getTransformedPlacementPosition(BlockPos.ZERO,pl,sub);
        BlockPos end = PositionUtils.getTransformedPlacementPosition(new BlockPos(dx-1,dy-1,dz-1),pl,sub);
        BlockPos offset=min.subtract(PositionUtils.getMinCorner(zero,end));
        return local->offset.offset(PositionUtils.getTransformedPlacementPosition(local,pl,sub));
    }
    private Map<String,Integer> materials(BlockState state) {
        if (state==null || state.isAir()) return Map.of();
        return cost.computeIfAbsent(state,s-> {
            MaterialCache cache=MaterialCache.getInstance();
            Map<String,Integer> out=new LinkedHashMap<>();
            List<ItemStack> stacks=cache.requiresMultipleItems(s) ? cache.getItems(s)
                    : List.of(cache.getRequiredBuildItemForState(s));
            for (var item : stacks) if (!item.isEmpty()) Rules.add(out,Catalog.id(item),item.getCount());
            return out;
        });
    }
    Map<String,Integer> all() { return count(null,null); }
    Map<String,Integer> count(ClientLevel world, SchematicPlacement pl) {
        boolean remaining=pl!=null;
        var boxes=remaining ? pl.getSubRegionBoxes(SubRegionPlacement.RequiredEnabled.ANY) : null;
        Map<String,Integer> result=new TreeMap<>();
        var overlap=file.getSubRegionCount()>1 ? new Long2ObjectOpenHashMap<BlockState>() : null;
        for (String name : new TreeSet<>(file.getAreaPositions().keySet())) {
            var c=file.getSubRegionContainer(name);
            if (c==null) throw new IllegalArgumentException("区域数据缺失 · "+name);
            int sx=Math.abs(c.getSize().getX()),sy=Math.abs(c.getSize().getY()),sz=Math.abs(c.getSize().getZ());
            Function<BlockPos,BlockPos> transform;
            var loaded=remaining ? pl.getSchematic().getSubRegionContainer(name) : null;
            if (remaining) {
                var box=boxes.get(name);
                if (box==null || loaded==null || !loaded.getSize().equals(c.getSize()))
                    throw new IllegalArgumentException("放置与文件不匹配 · "+name);
                transform=mapper(pl,pl.getRelativeSubRegionPlacement(name),
                        PositionUtils.getMinCorner(box.getPos1(),box.getPos2()),sx,sy,sz);
            } else {
                BlockPos size=file.getAreaSize(name);
                BlockPos min=file.getSubRegionPosition(name).offset(Math.min(0,size.getX()+1),
                        Math.min(0,size.getY()+1),Math.min(0,size.getZ()+1));
                transform=min::offset;
            }
            for (int y=0;y<sy;y++) for (int z=0;z<sz;z++) for (int x=0;x<sx;x++) {
                var state=c.get(x,y,z);
                if (remaining && loaded.get(x,y,z)!=state) throw new IllegalArgumentException("放置数据与文件不同，请重载投影");
                if (state==null || state.isAir()) continue;
                BlockPos p=remaining || overlap!=null ? transform.apply(new BlockPos(x,y,z)) : null;
                if (overlap!=null) {
                    var prev=overlap.putIfAbsent(p.asLong(),state);
                    if (prev!=null && prev!=state) throw new IllegalArgumentException("子区域在 "+P.of(p)+" 重叠且方块不一致");
                    if (prev!=null) continue;
                }
                var need=materials(state);
                if (need.isEmpty()) continue;
                if (!remaining) {
                    need.forEach((id,n)->Rules.add(result,id,n));
                    continue;
                }
                if (!world.hasChunkAt(p)) throw new IllegalArgumentException("缺少建造进度 · 区块未加载 "+P.of(p));
                var placed=world.getBlockState(p);
                if (placed==state) continue;
                // Count missing materials, not facing changes or transient redstone power.
                Map<String,Integer> got=placed.getBlock()==state.getBlock()?materials(placed):Map.of();
                need.forEach((id,n)->Rules.add(result,id,Math.max(0,n-got.getOrDefault(id,0))));
            }
        }
        return new LinkedHashMap<>(result);
    }
}
