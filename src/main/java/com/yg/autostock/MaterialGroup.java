package com.yg.autostock;

import java.util.*;
import static com.yg.autostock.Choices.*;
import static com.yg.autostock.Rules.Preference;

/** A group is a view over per-product selections. Only accepted inputs are written. */
final class MaterialGroup extends Entry {
    private static final String WAX="minecraft:honeycomb";
    private static final String WAXED="minecraft:waxed_copper_block";
    private static final String COPPER="minecraft:copper_block";
    private static final String CUT="minecraft:cut_copper";
    private static final List<String> STONE_TYPES=List.of("blackstone","deepslate","tuff","cinnabar","sulfur",
            "end_stone","red_sandstone","sandstone","cobblestone","stone_brick","quartz","purpur","andesite","diorite","granite");
    private static final Map<String,String> LABELS=Map.ofEntries(
            Map.entry("blackstone","黑石制品"),Map.entry("deepslate","深板岩制品"),Map.entry("tuff","凝灰岩制品"),
            Map.entry("end_stone","末地石制品"),Map.entry("stone_brick","石砖制品"),Map.entry("cobblestone","圆石制品"),
            Map.entry("red_sandstone","红砂岩制品"),Map.entry("sandstone","砂岩制品"),Map.entry("quartz","石英制品"),
            Map.entry("purpur","紫珀制品"),Map.entry("andesite","安山岩制品"),Map.entry("diorite","闪长岩制品"),
            Map.entry("granite","花岗岩制品"),Map.entry("sulfur","硫磺制品"),Map.entry("cinnabar","朱砂制品"),
            Map.entry("wooden_tool","木制工具"),Map.entry("stone_tool","石制工具"),
            Map.entry("copper","铜制品（未涂蜡）"),Map.entry("waxed_copper","涂蜡铜制品"));
    final List<Entry> products;
    final Map<String,Map<String,String>> paths;

    private MaterialGroup(String family,List<Entry> products,Map<String,Map<String,String>> paths) {
        super(products.getFirst(),family,List.copyOf(paths.keySet()),products.stream().map(e->e.id).toList());
        this.paths=paths;
        this.products=List.copyOf(products);
    }
    private static String familyOf(Entry e) {
        if (e.grouped() || !e.id.startsWith("minecraft:")) return "";
        String key=e.id.substring(10);
        if (key.matches("(wooden|stone)_(axe|pickaxe|hoe|shovel|sword|spear)"))
            return key.startsWith("wooden_")?"wooden_tool":"stone_tool";
        if (e.category()==Category.METAL && key.contains("copper") && !key.endsWith("_ingot") && !key.endsWith("_torch"))
            return key.startsWith("waxed_")?"waxed_copper":"copper";
        if (e.category()==Category.STONE && !key.startsWith("mossy_"))
            for (String stone:STONE_TYPES) if (key.contains(stone)) return stone;
        return "";
    }
    static void merge(Map<String,Entry> entries) {
        var groups=new LinkedHashMap<String,List<Entry>>();
        for (var e:entries.values()) {
            String key=familyOf(e);
            if (!key.isEmpty()) groups.computeIfAbsent(key,k->new ArrayList<>()).add(e);
        }
        groups.forEach((family,rows)->{
            if (rows.size()<2) return;
            Map<String,Map<String,String>> paths=new LinkedHashMap<>();
            for (var e:rows) {
                if (family.equals("copper") || family.equals("waxed_copper")) {
                    String level=e.id.contains("exposed_")?"exposed_":e.id.contains("weathered_")?"weathered_":
                            e.id.contains("oxidized_")?"oxidized_":"";
                    String block=level.isEmpty()?"copper_block":level+"copper";
                    if (family.equals("waxed_copper")) {
                        String plain=e.id.replace("minecraft:waxed_","minecraft:");
                        for (String option:e.options) {
                            var ingredients=Arrays.asList(option.split("[+]"));
                            if (ingredients.contains("minecraft:waxed_"+block)) add(paths,WAXED,e,option);
                            if (ingredients.contains(WAX) && ingredients.contains(plain)) add(paths,WAX,e,option);
                        }
                    } else {
                        add(paths,COPPER,e,"minecraft:"+block);
                        add(paths,CUT,e,"minecraft:"+level+"cut_copper");
                    }
                } else for (String opt:e.options) add(paths,opt,e,opt);
            }
            // Prefer common inputs. Single-product alternatives stay on the detail page.
            paths.values().removeIf(m->m.size()<2);
            if (paths.isEmpty()) return;
            var sorted=new LinkedHashMap<String,Map<String,String>>();
            paths.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<String,Map<String,String>> p)->p.getValue().size())
                    .reversed()).forEach(pair->sorted.put(pair.getKey(),pair.getValue()));
            var group=new MaterialGroup(family,rows,sorted);
            group.members.forEach(entries::remove);
            entries.put(group.id,group);
        });
    }
    private static void add(Map<String,Map<String,String>> paths,String path,Entry e,String item) {
        if (e.options.contains(item)) paths.computeIfAbsent(path,k->new LinkedHashMap<>()).put(e.id,item);
    }
    @Override Category category() {return products.getFirst().category();}
    @Override String title() {return LABELS.get(family);}
    @Override String label(String option) {
        if (family.equals("waxed_copper")) return option.equals(WAX)?"对应制品涂蜡":"涂蜡铜块加工";
        if (family.equals("copper")) return option.equals(COPPER)?"对应铜块加工":"对应切制铜块加工";
        return Catalog.label(option);
    }
    @Override String mapped(String member,String option) {
        return paths.getOrDefault(option,Map.of()).get(member);
    }
    @Override void choose(Map<String,Preference> cfg,Preference selected) {
        if (selected.ranked()) {super.choose(cfg,selected);return;}
        cfg.remove(groupKey());
        paths.get(selected.item()).forEach((member,id)->cfg.put(member,new Preference(id)));
    }
    @Override void defaults(Map<String,Preference> out) {
        for (var e:products) out.put(e.id,defaultFor(e));
    }
    Preference defaultFor(Entry e) {
        if (PRESETS.containsKey(e.id)) return e.baseline();
        String first=paths.get(preferred).get(e.id);
        return first==null?e.baseline():new Preference(first);
    }
    Preference current(Entry e,Map<String,Preference> cfg) {
        return e.resolve(cfg.get(e.id),defaultFor(e));
    }
    @Override boolean custom(Map<String,Preference> cfg) {
        return products.stream().anyMatch(e->!defaultFor(e).equals(current(e,cfg)));
    }
    String commonMaterial(Map<String,Preference> cfg) {
        for (String option:options) {
            var path=paths.get(option);
            if (path.size()==products.size() && products.stream().allMatch(e->current(e,cfg).item().equals(path.get(e.id))))
                return option;
        }
        return null;
    }
    @Override Preference shared(Map<String,Preference> cfg) {
        if (cfg.containsKey(groupKey())) return groupSetting(cfg);
        var option=commonMaterial(cfg);
        if (option==null) return null;
        return new Preference(option);
    }
}
