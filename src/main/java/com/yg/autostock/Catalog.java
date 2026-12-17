package com.yg.autostock;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import com.ibm.icu.text.Transliterator;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.core.registries.*;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.display.*;
import static com.yg.autostock.Planner.*;

final class Catalog {
    record Entry(String id, String name, ItemStack icon, String search,String initials,String pinyin) {
        int rank(String query) {
            if (query.isEmpty()) return 0;
            if (name.equals(query) || id.equals(query) || initials.equals(query) || pinyin.equals(query)) return 0;
            return initials.startsWith(query) || pinyin.startsWith(query) || name.startsWith(query)?1:2;
        }
    }
    private static final class Romanizer {
        static final Transliterator HAN=Transliterator.getInstance("Han-Latin; Latin-ASCII; Lower");
    }
    static Entry entry(String id,String name,String display,ItemStack icon) {
        String latin=Romanizer.HAN.transliterate(name).replace('ü','v');
        StringBuilder first=new StringBuilder(),full=new StringBuilder();
        for (String part:latin.split("[^a-z0-9]+")) if (!part.isEmpty()) {
            first.append(part.charAt(0));full.append(part);
        }
        String search=(name+" "+display+" "+id+" "+first+" "+full+" "+latin).toLowerCase(Locale.ROOT);
        if (name.contains("潜影盒")) search+=" "+name.replace("潜影盒","潜隐盒");
        return new Entry(id,name,icon,search,first.toString(),full.toString());
    }
    static final Map<String, Entry> items = new LinkedHashMap<>();
    private static final Map<String,Integer> creative=new HashMap<>();
    static int creativeIndex(String id) {
        if (creative.isEmpty()) {
            var mc=Minecraft.getInstance();
            CreativeModeTabs.tryRebuildTabContents(mc.level.enabledFeatures(),false,mc.level.registryAccess());
            for (ItemStack stack:CreativeModeTabs.searchTab().getDisplayItems())
                if (!stack.isEmpty()) creative.putIfAbsent(id(stack),creative.size());
        }
        return creative.getOrDefault(id,Integer.MAX_VALUE);
    }
    static String id(ItemStack s) { return s.isEmpty() ? "" : id(s.getItem()); }
    static String id(Item i) { return BuiltInRegistries.ITEM.getKey(i).toString(); }
    static ItemStack stack(String id) {
        if (id.indexOf('|')>=0) {
            var item=stack(ContainerList.base(id));
            if (!item.isEmpty()) item.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                    net.minecraft.network.chat.Component.literal(ContainerList.name(id)));
            return item;
        }
        if (items.containsKey(id)) return items.get(id).icon.copy();
        var loc = Identifier.tryParse(id);
        return loc == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(loc)
                .map(Item::getDefaultInstance).orElse(ItemStack.EMPTY);
    }
    static String label(String id) {
        if (id.indexOf('|')>=0) return label(ContainerList.base(id))+"「"+ContainerList.name(id)+"」";
        if (items.containsKey(id)) return items.get(id).name;
        ItemStack s=stack(id);
        return s.isEmpty() ? id : s.getHoverName().getString();
    }
    static int size(String id) { return Math.max(1,stack(id).getMaxStackSize()); }
    static boolean box(ItemStack s) { return s.getItem() instanceof BlockItem b &&
            b.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock; }
    static void populate(Minecraft mc) {
        items.clear();
        creative.clear();
        ClientLanguage zh = ClientLanguage.loadFrom(mc.getResourceManager(), List.of("zh_cn"), false);
        for (Item item : BuiltInRegistries.ITEM) {
            ItemStack icon = item.getDefaultInstance();
            if (icon.isEmpty() || !icon.isItemEnabled(mc.level.enabledFeatures())) continue;
            String id=id(item), display=icon.getHoverName().getString();
            String name=zh.getOrDefault(item.getDescriptionId(),display);
            items.put(id, entry(id,name,display,icon));
        }
    }

    private static final Map<String,JsonObject> vanilla=new TreeMap<>();
    private static final String PREFIX="data/minecraft/recipe/";
    private static void read(String name, InputStream in) throws IOException {
        try (Reader r=new InputStreamReader(in,StandardCharsets.UTF_8)) {
            JsonObject data=JsonParser.parseReader(r).getAsJsonObject();
            String type=data.get("type").getAsString();
            if (type.equals("minecraft:crafting_shaped") || type.equals("minecraft:crafting_shapeless") ||
                    type.equals("minecraft:crafting_transmute") && data.has("group") &&
                    Set.of("bundle_dye","shulker_box_dye").contains(data.get("group").getAsString()))
                vanilla.put(name, data);
        }
    }
    // The game supplies the files. No game data is bundled in the AutoStock jar.
    static void loadGameRecipes() {
        if (!vanilla.isEmpty()) return;
        try {
            Path path=Path.of(Item.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isDirectory(path)) {
                try (var paths=Files.walk(path.resolve(PREFIX))) {
                    for (var e : paths.filter(p->p.toString().endsWith(".json")).toList())
                        read(e.getFileName().toString(),Files.newInputStream(e));
                }
            } else {
                try (JarFile j=new JarFile(path.toFile())) {
                    var files=j.entries();
                    while (files.hasMoreElements()) {
                        var e=files.nextElement();
                        if (e.getName().startsWith(PREFIX) && e.getName().endsWith(".json"))
                            read(e.getName().substring(PREFIX.length()),j.getInputStream(e));
                    }
                }
            }
        } catch (Exception ex) { AutoStock.LOG.warn("读取原版配方失败，将使用配方书",ex); }
    }
    static final class Book {
        final Map<String,List<Recipe>> recipes = new LinkedHashMap<>();
        private final Set<Object> seen = new HashSet<>();
        private final Map<String,List<String>> tags = new HashMap<>();

        void add(Recipe r) {
            if (r.result().isBlank() || r.yield()<1 || r.slots().stream().allMatch(List::isEmpty)) return;
            Object key=List.of(r.tool(),r.result(),r.yield(),r.slots());
            if (seen.add(key)) recipes.computeIfAbsent(r.result(), k->new ArrayList<>()).add(r);
        }
        private List<String> group(String id) {
            if (!id.startsWith("#")) return stack(id).isEmpty()? List.of() : List.of(id);
            return tags.computeIfAbsent(id,key-> {
                var tag=TagKey.create(Registries.ITEM, Identifier.parse(key.substring(1)));
                List<String> list=new ArrayList<>();
                for (var item : BuiltInRegistries.ITEM.getTagOrEmpty(tag)) list.add(id(item.value()));
                return List.copyOf(list);
            });
        }
        private List<String> group(JsonElement value) {
            if (!value.isJsonArray()) return group(value.getAsString());
            var choices=new LinkedHashSet<String>();
            for (var option:value.getAsJsonArray()) choices.addAll(group(option.getAsString()));
            return List.copyOf(choices);
        }
        void fromFile(String name, JsonObject data) {
            var out=data.getAsJsonObject("result");
            if (out.has("components")) return;
            String id=out.get("id").getAsString();
            int count=out.has("count")?out.get("count").getAsInt():1;
            List<List<String>> slots=new ArrayList<>(Collections.nCopies(9,List.of()));
            if (data.get("type").getAsString().equals("minecraft:crafting_transmute")) {
                var bases=group(data.get("input")).stream().filter(s->!s.equals(id)).toList();
                var dyes=group(data.get("material"));
                if (bases.isEmpty() || dyes.isEmpty()) return;
                slots.set(0,bases);
                slots.set(1,dyes);
            } else if (data.has("pattern")) {
                var rows=data.getAsJsonArray("pattern");
                var key=data.getAsJsonObject("key");
                for (int y=0;y<rows.size();y++) {
                    String str=rows.get(y).getAsString();
                    for (int x=0;x<str.length();x++) {
                        String k=str.substring(x,x+1);
                        if (k.isBlank()) continue;
                        var opts=group(key.get(k));
                        if (opts.isEmpty()) return;
                        slots.set(y*3+x,opts);
                    }
                }
            } else {
                int i=0;
                for (var input : data.getAsJsonArray("ingredients")) {
                    var opts=group(input);
                    if (opts.isEmpty()) return;
                    slots.set(i++,opts);
                }
            }
            add(new Recipe("vanilla/"+name,id,count,Tool.TABLE,List.copyOf(slots)));
        }
        private void fromDisplay(RecipeDisplayEntry e, ContextMap context) {
            var display=e.display();
            List<SlotDisplay> raw;
            int width;
            if (display instanceof ShapedCraftingRecipeDisplay d) { raw=d.ingredients(); width=d.width(); }
            else if (display instanceof ShapelessCraftingRecipeDisplay d) { raw=d.ingredients(); width=3; }
            else return;
            if (raw.size()>9 || width<1 || width>3) return;
            var out=display.result().resolveForFirstStack(context);
            if (out.isEmpty() || !ItemStack.isSameItemSameComponents(out,out.getItem().getDefaultInstance())) return;
            List<List<String>> slots=new ArrayList<>(Collections.nCopies(9,List.of()));
            boolean containerDye=out.is(Items.BUNDLE) || out.getItem() instanceof BundleItem || box(out);
            for (int i=0;i<raw.size();i++) {
                var entry=raw.get(i);
                if (entry instanceof SlotDisplay.Empty) continue;
                var opts=entry.resolveForStacks(context).stream().filter(s->!s.isEmpty() && (!containerDye || !ItemStack.isSameItem(s,out)))
                        .map(Catalog::id).distinct().toList();
                if (opts.isEmpty()) return;
                slots.set((i/width)*3+i%width,opts);
            }
            add(new Recipe("book/"+e.id(),id(out),out.getCount(),Tool.TABLE,List.copyOf(slots)));
        }
        void addCutters(net.minecraft.world.level.Level level) {
            ContextMap context=SlotDisplayContext.fromLevel(level);
            int number=0;
            for (var entry : level.recipeAccess().stonecutterRecipes().entries()) {
                var result=entry.recipe().optionDisplay().resolveForFirstStack(context);
                var input=entry.input().items().map(h->id(h.value())).toList();
                if (!input.isEmpty() && !result.isEmpty())
                    add(new Recipe("cut/"+number++,id(result),result.getCount(),Tool.CUTTER,List.of(input)));
            }
        }
        static Book current(Minecraft mc) {
            Book b=new Book();
            b.addCutters(mc.level);
            ContextMap context=SlotDisplayContext.fromLevel(mc.level);
            for (var collection : mc.player.getRecipeBook().getCollections())
                for (var e : collection.getRecipes()) {
                    try { b.fromDisplay(e,context); }
                    catch (RuntimeException ex) { AutoStock.LOG.debug("跳过特殊配方 {}",e.id(),ex); }
                }
            loadGameRecipes();
            vanilla.forEach((name,data)-> {
                try { b.fromFile(name,data); }
                catch (RuntimeException ex) { AutoStock.LOG.debug("未识别原版配方 {}",name,ex); }
            });
            return b;
        }
    }
}
