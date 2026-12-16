package com.yg.autostock;

import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import static com.yg.autostock.Planner.*;
import static com.yg.autostock.Rules.Preference;

final class Choices {
    static final Map<String,Preference> PRESETS=presets();
    private static Map<String,Preference> presets() {
        try (var reader=new InputStreamReader(Objects.requireNonNull(
                Choices.class.getResourceAsStream("/assets/autostock/choices.json")),StandardCharsets.UTF_8)) {
            var type=new com.google.gson.reflect.TypeToken<Map<String,Preference>>() {};
            return Map.copyOf(Data.JSON.fromJson(reader,type));
        } catch (IOException ex) {throw new UncheckedIOException(ex);}
    }
    static String iconId(String option) {
        int cut=option.indexOf('+');
        return cut<0?option:option.substring(0,cut);
    }
    static String materialNames(String option) {
        var parts=new LinkedHashMap<String,Integer>();
        for (String s:option.split("[+]")) parts.merge(s,1,Integer::sum);
        StringJoiner label=new StringJoiner(" + ");
        parts.forEach((id,n)->label.add(Catalog.label(id)+(n>1?" ×"+n:"")));
        return label.toString();
    }
    static final List<String> COLORS=List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black");
    static String color(String c,String type) {return "minecraft:"+c+"_"+type;}
    private static boolean recolor(String type) {return type.equals("bundle") || type.equals("shulker_box");}
    private static final List<String> DEFAULTS=List.of("minecraft:cobblestone","minecraft:oak_planks",
            "minecraft:oak_log","minecraft:stone","minecraft:coal","minecraft:iron_ingot",
            "minecraft:gold_ingot","minecraft:stick","minecraft:glass");
    enum Category {
        ALL("全部"), COLORS_16("16色"), DYES("染料"), WORK("工作方块"), WOOD("木制品"),
        STONE("石制品"), METAL("金属"), OTHER("其他");
        final String title;
        Category(String title) {this.title=title;}
    }
    private static final List<String> WORK=List.of("crafting_table","crafter","stonecutter","furnace","blast_furnace",
            "smoker","brewing_stand","smithing_table","grindstone","anvil","cartography_table","fletching_table",
            "loom","lectern","composter","barrel","chest","trapped_chest","ender_chest","beehive",
            "enchanting_table","campfire","soul_campfire","cauldron","jukebox","note_block");
    private static final List<String> WOODS=List.of("oak","spruce","birch","jungle","acacia","dark_oak","pale_oak",
            "mangrove","cherry","poplar","bamboo","crimson","warped");
    private static final List<String> FAMILIES=List.of("bundle","shulker_box","wool","wool_slab","wool_stairs",
            "carpet","cushion","bed","harness","stained_glass_pane");
    // More specific names must precede "stone" and "brick".
    private static final List<String> STONES=List.of("cobblestone","deepslate","blackstone","end_stone",
            "red_sandstone","sandstone","granite","andesite","diorite","tuff","basalt","quartz",
            "purpur","prismarine","cinnabar","sulfur","stone","brick");
    static final Comparator<Entry> ORDER=Comparator.comparing(Entry::category)
            .thenComparingInt(Entry::position).thenComparing(e->e.id);
    static class Entry {
        final String id,preferred;
        final List<String> options;
        final List<String> members;
        final String family;
        Entry(String id,List<String> options) {
            this.id=id;
            this.options=options;
            family="";members=List.of(id);
            String wood=id.substring(id.indexOf(':')+1);
            String key=wood.contains("_")?wood.substring(0,wood.lastIndexOf('_')):wood;
            String nativeLog="minecraft:"+key.replace("_planks","")+"_log";
            var preset=PRESETS.get(id);
            boolean configured=preset!=null && options.contains(preset.item());
            preferred=configured?preset.item():options.contains(nativeLog)?nativeLog:
                    DEFAULTS.stream().filter(options::contains).findFirst().orElse(options.getFirst());
        }
        Entry(String type, List<String> options, List<String> members) {
            id=color("red",type);family=type;this.members=members;
            this.options=options;
            var preset=PRESETS.get(id);
            preferred=preset!=null && options.contains(preset.item())?preset.item():options.getFirst();
        }
        Entry(Entry example,String type,List<String> options,List<String> members) {
            id=example.id;family=type;this.members=members;
            this.options=options;preferred=options.getFirst();
        }
        boolean grouped() {return members.size()>1;}
        private String path() {return id.substring(id.indexOf(':')+1);}
        Category category() {
            if (grouped()) return Category.COLORS_16;
            String key=path();
            if (key.endsWith("_dye")) return Category.DYES;
            if (WORK.contains(key)) return Category.WORK;
            if (key.contains("copper") || key.endsWith("_ingot") || key.endsWith("_nugget")) return Category.METAL;
            if (key.startsWith("wooden_") || key.endsWith("_planks") || WOODS.stream().anyMatch(t->key.startsWith(t+"_"))
                    || Set.of("stick","bowl","bookshelf","chiseled_bookshelf","shield").contains(key)) return Category.WOOD;
            if (STONES.stream().anyMatch(key::contains)) return Category.STONE;
            return Category.OTHER;
        }
        private int position() {
            String key=path();
            return switch(category()) {
                case COLORS_16 -> FAMILIES.indexOf(family);
                case DYES -> COLORS.indexOf(key.substring(0,key.length()-4));
                case WORK -> WORK.indexOf(key);
                case WOOD -> key.endsWith("_planks")?WOODS.indexOf(key.substring(0,key.length()-7)):
                        key.equals("stick")?100:key.startsWith("wooden_")?102:101;
                case STONE -> {
                    int i=0;
                    while (i<STONES.size() && !key.contains(STONES.get(i))) i++;
                    yield i;
                }
                case METAL -> key.endsWith("_ingot")?0:1;
                default -> 0;
            };
        }
        String title() {return grouped()?"16色"+Catalog.label(id).replaceFirst("^红色",""):Catalog.label(id);}
        String label(String option) {
            if (!grouped()) return materialNames(option);
            if (recolor(family)) return (option.equals(preferred)?"原色":"")+Catalog.label(option)+"染色";
            if (option.startsWith("minecraft:red_") && !family.equals("wool"))
                return "同色"+Catalog.label(option).replaceFirst("^红色","")+"合成";
            return Catalog.label(option)+"染色";
        }
        Preference baseline() {return new Preference(preferred);}
        void defaults(Map<String,Preference> out) {choose(out,baseline());}
        boolean custom(Map<String,Preference> cfg) {
            return members.stream().anyMatch(k->cfg.containsKey(k) && !cfg.get(k).equals(translate(k,baseline())));
        }
        String groupKey() {return "@group/"+family;}
        void reset(Map<String,Preference> cfg) {
            members.forEach(cfg::remove);
            if (grouped()) cfg.remove(groupKey());
        }
        String mapped(String member,String option) {
            // A finished coloured item cannot be its own dyeing base.
            if ((recolor(family) || family.equals("wool")) && option.equals(member) &&
                    !member.equals("minecraft:white_wool")) return null;
            return translate(member,new Preference(option)).item();
        }
        Preference memberOrder(String member,Preference selection) {
            var order=new LinkedHashSet<String>();
            var blocked=new LinkedHashSet<String>();
            for (String option:selection.order()) {
                String actual=mapped(member,option);
                if (actual==null || !order.add(actual)) continue;
                if (selection.blocked().contains(option)) blocked.add(actual);
            }
            if (order.isEmpty()) return null;
            return new Preference("",List.copyOf(order),blocked);
        }
        Preference groupSetting(Map<String,Preference> cfg) {
            var setting=cfg.get(groupKey());
            if (setting==null) return null;
            for (String member:members) {
                var expected=memberOrder(member,setting);
                if (expected!=null && !expected.equals(cfg.get(member))) return null;
            }
            return setting;
        }
        Preference translate(String member,Preference pref) {
            if (!grouped()) return pref;
            String base=pref.item();
            if (recolor(family)) return new Preference(base.equals(member)?preferred:base);
            if (!family.equals("wool") && base.startsWith("minecraft:red_"))
                base=member.substring(0,member.length()-family.length())+base.substring("minecraft:red_".length());
            if (base.equals(member)) {
                if (family.equals("wool")) base=member.equals("minecraft:white_wool")?"minecraft:string":"minecraft:white_wool";
                else base=options.getFirst().replace("minecraft:red_","minecraft:white_");
            }
            return new Preference(base);
        }
        void choose(Map<String,Preference> cfg,Preference selection) {
            if (selection.ranked() && grouped()) {
                cfg.put(groupKey(),selection);
                for (var member:members) {
                    var order=memberOrder(member,selection);
                    if (order!=null) cfg.put(member,order);
                }
                return;
            }
            if (grouped()) cfg.remove(groupKey());
            for (var member:members) cfg.put(member,translate(member,selection));
        }
        Preference resolve(Preference saved,Preference fallback) {
            if (saved==null) return fallback;
            if (saved.ranked()) return saved.expanded(options);
            if (options.contains(saved.item())) return saved;
            // Older versions stored a single ingredient for a multi-input recipe.
            for (String option:options) if (Arrays.asList(option.split("[+]")).contains(saved.item()))
                return new Preference(option);
            return fallback;
        }
        // A legacy single-colour override remains in effect until the user edits the group.
        Preference shared(Map<String,Preference> custom) {
            var p=custom.get(id);
            if (!grouped()) return resolve(p,baseline());
            if (custom.containsKey(groupKey())) return groupSetting(custom);
            if (!custom(custom)) return baseline();
            if (p!=null) for (String option:options) {
                var candidate=new Preference(option);
                if (members.stream().allMatch(m->translate(m,candidate).equals(custom.get(m)))) return candidate;
            }
            return null;
        }
    }
    static Map<String,Entry> list(Map<String,List<Recipe>> recipes) {
        var entries=new TreeMap<String,Entry>();
        recipes.forEach((id,all)-> {
            LinkedHashSet<String> options=new LinkedHashSet<>();
            // Same item with different shapes (e.g. stone stairs) is a process choice only.
            var sets=new ArrayList<Set<String>>();
            for (var recipe:all) {
                var ingredients=new LinkedHashSet<String>();
                for (var group:recipe.slots()) {
                    ingredients.addAll(group);
                    if (group.size()>1) options.addAll(group);
                }
                if(!ingredients.isEmpty()) sets.add(ingredients);
            }
            if (sets.size()>1) {
                var fixed=new HashSet<>(sets.getFirst());
                sets.forEach(fixed::retainAll);
                for (var set:sets) for (String s:set) if (!fixed.contains(s)) options.add(s);
            }
            if ((id.endsWith("_dye") || id.equals("minecraft:netherite_ingot") ||
                    id.startsWith("minecraft:waxed_") && id.contains("copper")) && all.size()>1 &&
                    all.stream().noneMatch(r->r.route().isEmpty())) {
                options.clear();
                for (var recipe:all) {
                    String route=recipe.route();
                    // Stonecutting and crafting with different counts of one block share a choice.
                    var parts=route.split("[+]");
                    options.add(Arrays.stream(parts).allMatch(parts[0]::equals)?parts[0]:route);
                }
            }
            if (options.size()>1) entries.put(id,new Entry(id,List.copyOf(options)));
        });
        // Detect families from the available recipes. A shared suffix alone is not a recipe.
        var candidates=entries.keySet().stream().filter(k->k.startsWith("minecraft:red_"))
                .map(k->k.substring("minecraft:red_".length())).toList();
        for (String type:candidates) {
            var members=COLORS.stream().map(c->color(c,type)).toList();
            if (!members.stream().allMatch(recipes::containsKey)) continue;
            List<String> options;
            if (type.equals("wool")) options=members;
            else if (recolor(type)) {
                var bases=new ArrayList<String>();
                bases.add("minecraft:"+type);
                bases.addAll(members);
                options=List.copyOf(bases);
            }
            else {
                var red=recipes.get(color("red",type));
                var matching=red.stream().filter(r->!r.allows("minecraft:red_dye"))
                        .flatMap(r->r.slots().stream()).flatMap(List::stream)
                        .filter(s->s.startsWith("minecraft:red_")).distinct().toList();
                if (matching.size()!=1) continue;
                String plain=type.equals("stained_glass_pane")?"minecraft:glass_pane":color("white",type);
                if (red.stream().noneMatch(r->r.allows("minecraft:red_dye") && r.allows(plain))) continue;
                options=List.of(matching.getFirst(),plain);
            }
            var family=new Entry(type,options,members);
            if (!members.stream().allMatch(member->options.stream().allMatch(opt->
                    recipes.get(member).stream().anyMatch(r->r.allows(family.translate(member,new Preference(opt)).item())))))
                continue;
            members.forEach(entries::remove);
            entries.put(family.id,family);
        }
        MaterialGroup.merge(entries);
        return entries;
    }
    static Map<String,Preference> effective(Catalog.Book book,Map<String,Preference> cfg) {
        Map<String,Preference> out=new HashMap<>();
        cfg.forEach((key,value)->{if (!key.startsWith("@group/")) out.put(key,value);});
        for (var e:list(book.recipes).values()) {
            if (e instanceof MaterialGroup group) {
                for (var product:group.products) out.put(product.id,group.current(product,cfg));
            } else if (!e.grouped()) out.put(e.id,e.shared(cfg));
            else {
                e.defaults(out);
                for (String member:e.members) if (cfg.containsKey(member)) out.put(member,cfg.get(member));
            }
        }
        return Map.copyOf(out);
    }
}
