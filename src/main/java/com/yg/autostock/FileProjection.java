package com.yg.autostock;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** Read modern .litematic palettes and packed indices without loading block entities. */
final class FileProjection extends Blueprint {
    private final CompoundTag regions;
    FileProjection(Path path) throws IOException {this(path,false);}
    FileProjection(Path path,boolean inventoryOnly) throws IOException {
        super(path);
        var budget=NbtAccounter.create(256L*1024*1024);
        CompoundTag tag;
        if (inventoryOnly) {
            var collector=new net.minecraft.nbt.visitors.CollectToTag() {
                @Override public EntryResult visitEntry(TagType<?> type,String name) {
                    // Root compound / Regions / arbitrary region name.
                    if (depth()==1 && !name.equals("Regions")) return EntryResult.SKIP;
                    if (depth()==3 && !name.equals("Position") && !name.equals("Size") &&
                            !name.equals("TileEntities") && !name.equals("BlockEntities")) return EntryResult.SKIP;
                    return super.visitEntry(type,name);
                }
            };
            NbtIo.parseCompressed(this.path,collector,budget);
            if (!(collector.getResult() instanceof CompoundTag root)) throw new IOException("投影数据有误");
            tag=root;
        } else tag=NbtIo.readCompressed(this.path,budget);
        regions=tag.getCompoundOrEmpty("Regions");
        if (regions.isEmpty()) throw new IOException("投影没有区域");
        checkFile();
    }
    int regions() {return regions.size();}
    ContainerList containers() {return ContainerList.read(regions);}
    private static BlockPos xyz(CompoundTag v) {
        return new BlockPos(v.getInt("x").orElseThrow(),v.getInt("y").orElseThrow(),v.getInt("z").orElseThrow());
    }
    static int index(long[] packed,int bits,int i) {
        long offset=(long)i*bits;
        int start=(int)(offset>>>6),shift=(int)(offset&63);
        long v=packed[start]>>>shift;
        if (shift+bits>64) v|=packed[start+1]<<(64-shift);
        return (int)(v&((1L<<bits)-1));
    }
    static void add(Map<String,Integer> result,BlockState s) {
        if (s.isAir() || s.getValueOrElse(DOUBLE_BLOCK_HALF,DoubleBlockHalf.LOWER)==DoubleBlockHalf.UPPER ||
                s.getValueOrElse(BED_PART,BedPart.FOOT)==BedPart.HEAD) return;
        Item item=s.getBlock().asItem();
        if (s.getBlock() instanceof FlowerPotBlock pot && pot.getPotted()!=Blocks.AIR) {
            Rules.add(result,Catalog.id(Items.FLOWER_POT),1);
            item=pot.getPotted().asItem();
        }
        if (s.is(Blocks.WATER) || s.is(Blocks.LAVA)) {
            if (!s.getFluidState().isSource()) return;
            item=s.is(Blocks.WATER)?Items.WATER_BUCKET:Items.LAVA_BUCKET;
        }
        if (item==Items.AIR) {
            if (s.is(Blocks.PISTON_HEAD) || s.is(Blocks.MOVING_PISTON) || s.is(Blocks.FIRE) || s.is(Blocks.NETHER_PORTAL)) return;
            throw new IllegalArgumentException("此方块请用 Litematica 统计 · "+BuiltInRegistries.BLOCK.getKey(s.getBlock()));
        }
        int count=s.getValueOrElse(SLAB_TYPE,SlabType.BOTTOM)==SlabType.DOUBLE?2:1;
        for (var key:List.of(LAYERS,CANDLES,PICKLES,EGGS)) if (s.hasProperty(key)) count=s.getValue(key);
        Rules.add(result,Catalog.id(item),count);
    }
    Map<String,Integer> all() {
        var out=new TreeMap<String,Integer>();
        var seen=regions()>1?new Long2ObjectOpenHashMap<BlockState>():null;
        for (String name:new TreeSet<>(regions.keySet())) {
            var r=regions.getCompoundOrEmpty(name);
            var size=xyz(r.getCompoundOrEmpty("Size"));
            var min=xyz(r.getCompoundOrEmpty("Position")).offset(Math.min(0,size.getX()+1),
                    Math.min(0,size.getY()+1),Math.min(0,size.getZ()+1));
            int sx=Math.absExact(size.getX()),sy=Math.absExact(size.getY()),sz=Math.absExact(size.getZ());
            int length=Math.multiplyExact(Math.multiplyExact(sx,sz),sy);
            var palette=new ArrayList<BlockState>();
            var entries=r.getListOrEmpty("BlockStatePalette");
            for (int i=0;i<entries.size();i++) {
                var block=entries.getCompoundOrEmpty(i);
                var id=Identifier.tryParse(block.getStringOr("Name",block.getStringOr("id","")));
                if (id==null || !BuiltInRegistries.BLOCK.containsKey(id))
                    throw new IllegalArgumentException("未知投影方块 · "+block);
                var normalized=new CompoundTag();
                normalized.putString("id",id.toString());
                normalized.put("properties",block.getCompound("Properties").orElseGet(()->block.getCompoundOrEmpty("properties")));
                var state=NbtUtils.readBlockState(BuiltInRegistries.BLOCK,normalized);
                if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(id))
                    throw new IllegalArgumentException("投影方块无法解析 · "+id);
                palette.add(state);
            }
            int bits=Math.max(2,Integer.SIZE-Integer.numberOfLeadingZeros(palette.size()-1));
            long[] packed=r.getLongArray("BlockStates").orElseThrow();
            if (palette.isEmpty() || length<=0 || packed.length!=Math.ceilDiv((long)length*bits,64))
                throw new IllegalArgumentException("投影区域数据不完整 · "+name);
            for (int i=0;i<length;i++) {
                var state=palette.get(index(packed,bits,i));
                if (state.isAir()) continue;
                if (seen!=null) {
                    var pos=min.offset(i%sx,i/sx/sz,i/sx%sz);
                    var existing=seen.putIfAbsent(pos.asLong(),state);
                    if (existing==state) continue;
                    if (existing!=null) throw new IllegalArgumentException("投影子区域方块冲突 · "+pos);
                }
                add(out,state);
            }
        }
        return out;
    }
}
