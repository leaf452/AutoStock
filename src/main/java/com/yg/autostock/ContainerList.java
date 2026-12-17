package com.yg.autostock;

import java.util.*;
import com.google.gson.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Container inventory is independent of the build material list. */
record ContainerList(Map<String,Integer> items,int inventories,int unknown,int complex) {
    static String key(String id,String name) {return name==null || name.isEmpty()?id:id+"|"+name;}
    static String base(String key) {int i=key.indexOf('|');return i<0?key:key.substring(0,i);}
    static String name(String key) {int i=key.indexOf('|');return i<0?"":key.substring(i+1);}
    static String name(ItemStack s) {
        var component=s.get(DataComponents.CUSTOM_NAME);
        return component==null?"":component.getString();
    }
    static String key(ItemStack s) {return key(Catalog.id(s),name(s));}
    private static String jsonText(JsonElement value) {
        if (value.isJsonPrimitive()) return value.getAsString();
        if (value.isJsonArray()) {
            StringBuilder out=new StringBuilder();
            for (var component:value.getAsJsonArray()) out.append(jsonText(component));
            return out.toString();
        }
        var obj=value.getAsJsonObject();
        return (obj.has("text")?obj.get("text").getAsString():"")+(obj.has("extra")?jsonText(obj.get("extra")):"");
    }
    private static String text(Tag tag) {
        if (tag instanceof CompoundTag c)
            return c.getStringOr("text","")+text(c.get("extra"));
        if (tag instanceof ListTag list) {
            StringBuilder out=new StringBuilder();
            for (var part:list) out.append(text(part));
            return out.toString();
        }
        if (tag==null) return "";
        String raw=tag.asString().orElse("");
        if (raw.startsWith("{") || raw.startsWith("[") || raw.startsWith("\"")) {
            try {
                String value=jsonText(JsonParser.parseString(raw));
                if (!value.isEmpty()) return value;
            } catch (RuntimeException ignored) {}
        }
        return raw;
    }
    static String custom(CompoundTag item) {
        var components=item.getCompoundOrEmpty("components");
        var name=components.get("minecraft:custom_name");
        if (name==null) name=components.get("custom_name");
        if (name==null) name=item.getCompoundOrEmpty("tag").getCompoundOrEmpty("display").get("Name");
        if (name==null) return "";
        var result=text(name);
        if (result.isEmpty()) throw new IllegalArgumentException("不能识别物品名称 · "+item.getStringOr("id",""));
        return result;
    }
    private static BlockPos pos(CompoundTag n) {
        var data=n.getIntArray("pos").orElseGet(()->n.getIntArray("Pos").orElse(null));
        if (data!=null && data.length==3) return new BlockPos(data[0],data[1],data[2]);
        return new BlockPos(n.getInt("x").orElseThrow(),n.getInt("y").orElseThrow(),n.getInt("z").orElseThrow());
    }
    static ContainerList read(CompoundTag regions) {
        var items=new TreeMap<String,Integer>();
        Map<BlockPos,Map<Integer,String>> seen=new HashMap<>();
        int inventories=0,unknown=0,complex=0;
        for (String key:new TreeSet<>(regions.keySet())) {
            var region=regions.getCompoundOrEmpty(key);
            var origin=pos(region.getCompoundOrEmpty("Position"));
            var size=pos(region.getCompoundOrEmpty("Size"));
            var min=origin.offset(Math.min(0,size.getX()+1),Math.min(0,size.getY()+1),Math.min(0,size.getZ()+1));
            var tiles=region.getListOrEmpty(region.contains("TileEntities")?"TileEntities":"BlockEntities");
            for (int i=0;i<tiles.size();i++) {
                var raw=tiles.getCompoundOrEmpty(i);
                var tile=raw.getCompound("TileEntityData").orElse(raw);
                if (tile.contains("LootTable") || tile.contains("loot_table")) {unknown++;continue;}
                String field=tile.contains("Items")?"Items":"items";
                if (!tile.contains(field)) continue;
                var list=tile.getListOrEmpty(field);
                Map<Integer,String> slots=new TreeMap<>();
                Map<String,Integer> counts=new LinkedHashMap<>();
                for (int j=0;j<list.size();j++) {
                    var item=list.getCompoundOrEmpty(j);
                    int slot=item.getIntOr("Slot",item.getIntOr("slot",j));
                    var id=Identifier.tryParse(item.getStringOr("id",""));
                    int count=item.getIntOr("count",item.getIntOr("Count",1));
                    if (count<=0 || item.isEmpty() || id!=null && id.toString().equals("minecraft:air")) continue;
                    if (id==null) throw new IllegalArgumentException("无效物品 · "+key+" 第 "+(slot+1)+" 格");
                    String itemKey=key(id.toString(),custom(item));
                    if (slots.put(slot,count+" "+itemKey)!=null) throw new IllegalArgumentException("容器槽位重复 · "+key);
                    var components=item.getCompoundOrEmpty("components");
                    if (components.keySet().stream().anyMatch(c->!c.equals("minecraft:custom_name") && !c.equals("custom_name")) ||
                            item.getCompoundOrEmpty("tag").keySet().stream().anyMatch(c->!c.equals("display") && !c.equals("RepairCost"))) complex++;
                    Rules.add(counts,itemKey,count);
                }
                var absolute=min.offset(pos(raw));
                var prior=seen.putIfAbsent(absolute,slots);
                if (prior!=null) {
                    if (!prior.equals(slots)) throw new IllegalArgumentException("重叠区域的容器内容不同 · "+absolute.toShortString());
                    continue;
                }
                if (!counts.isEmpty()) inventories++;
                counts.forEach((id,n)->Rules.add(items,id,n));
            }
        }
        return new ContainerList(Collections.unmodifiableMap(items),inventories,unknown,complex);
    }
}
