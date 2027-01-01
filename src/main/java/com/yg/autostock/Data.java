package com.yg.autostock;

import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

final class Data {
    static final Gson JSON=new GsonBuilder().enableComplexMapKeySerialization()
            .registerTypeAdapter(Theme.class,(JsonDeserializer<Theme>)(value,type,context)->readTheme(value))
            .disableHtmlEscaping().setPrettyPrinting().create();
    private static Theme readTheme(JsonElement value) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            try {return Theme.valueOf(value.getAsString());}
            catch (IllegalArgumentException ignored) {}
        }
        return Theme.DEFAULT;
    }
    static final class Config {
        Theme theme=Theme.DEFAULT;
        Stockroom.Sort stockSort=Stockroom.Sort.COUNT;
        boolean fastCraft=true;
        Set<String> ignore=Rules.defaultIgnore();
        Set<String> noCraft=new LinkedHashSet<>();
        List<Rules.Tier> tiers=Rules.defaults();
        Map<String,Rules.Preference> choices=new LinkedHashMap<>();
        Map<String,Integer> custom=new LinkedHashMap<>();
        Map<String,Integer> renamed=new LinkedHashMap<>();
        int refillMillis=4000;
        boolean smartRoute=true,autoPack=true,usePickaxe=true,soulRoad=true;
        boolean storeDrops=true,autoEat=true,autoRepair=true,useStation=true;
        boolean eatFromBag=true,iceForWater=false;
        boolean servuxQuery=false,mixedStorage=false,autoUpdateCheck=false;
        int pickaxeReserve=10,stationBoxes=4;
        int highlightSeconds=30;
        int stationWaitTicks=240,machineWaitTicks=120,pickupTicks=300;
        int eatAt=6,repairAt=20,repairTo=80,repairBatch=10;

        private static void check(int n,int min,int max,String name) {
            if (n<min || n>max) throw new IllegalArgumentException(name+"应在 "+min+" 到 "+max+" 之间");
        }
        void validateOptions() {
            check(pickaxeReserve,1,1000,"镐保留耐久");
            check(highlightSeconds,1,600,"点击高亮时长");
            check(stationBoxes,0,1000,"合成站门槛");
            if (refillMillis<100 || refillMillis>600000)
                throw new IllegalArgumentException("大宗补盒等待应在 0.1 到 600 秒之间");
            if (stationWaitTicks<20 || stationWaitTicks>12000 || machineWaitTicks<20 ||
                    machineWaitTicks>12000 || pickupTicks<20 || pickupTicks>12000)
                throw new IllegalArgumentException("机器和捡盒等待应在 1 到 600 秒之间");
            check(eatAt,1,19,"进食饱食度");
            check(repairAt,1,98,"修鞋起始百分比");
            check(repairTo,2,100,"修鞋目标百分比");
            if (repairTo<=repairAt) throw new IllegalArgumentException("修鞋目标耐久必须高于开始修理的耐久");
            check(repairBatch,1,64,"每批附魔之瓶数");
        }
    }
    static final class World {
        int storageVersion;
        Warehouse depot=new Warehouse();
        List<Blueprint.Snapshot> progress=new ArrayList<>();
    }
    final Path base;
    Path folder;
    String dimension="", scope="";
    Config cfg;
    World world;
    Data(Path base) {
        this.base=base;
        cfg=load(base.resolve("settings.json"),Config.class,new Config());
        if (cfg.theme==null) cfg.theme=Theme.DEFAULT;
    }
    static Data open() { return new Data(FabricLoader.getInstance().getConfigDir().resolve("autostock")); }
    static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception e) {throw new IllegalStateException(e);}
    }
    void bind(Minecraft mc) {
        String realm;
        if (mc.getSingleplayerServer()!=null)
            realm="save:"+mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        else if (mc.getCurrentServer()!=null) realm="server:"+mc.getCurrentServer().ip.toLowerCase(Locale.ROOT);
        else realm="connection:"+mc.getConnection().getConnection().getRemoteAddress();
        dimension=mc.level.dimension().identifier().toString();
        scope=hash((realm+"\n"+dimension).getBytes(StandardCharsets.UTF_8)).substring(0,24);
        folder=base.resolve(scope);
        Path file=folder.resolve("warehouse.json");
        world=load(file,World.class,new World());
        if (world.storageVersion<2 && Files.isRegularFile(file)) {
            Path backup=folder.resolve("warehouse.before-1.4.2.json");
            if (!Files.exists(backup)) try {Files.copy(file,backup);}
            catch (IOException ex) {throw new UncheckedIOException("旧仓库无法备份，停止升级",ex);}
        }
        world.storageVersion=2;
        world.depot.migrateScans();
        world.depot.prune();
    }
    static <T> T load(Path file,Class<T> cls,T fallback) {
        if (!Files.isRegularFile(file)) return fallback;
        try (Reader reader=Files.newBufferedReader(file)) {
            return Objects.requireNonNull(JSON.fromJson(reader,cls));
        } catch (Exception ex) { throw new IllegalStateException("文件读取失败，已停止写入 "+file,ex); }
    }
    void settings() { write(base.resolve("settings.json"),cfg); }
    void save() { write(folder.resolve("warehouse.json"),world); }
    static void write(Path path,Object obj) { text(path,JSON.toJson(obj)); }
    static void text(Path path,String body) {
        try {
            Files.createDirectories(path.getParent());
            Path tmp=path.resolveSibling(path.getFileName()+".writing");
            Files.writeString(tmp,body,StandardCharsets.UTF_8);
            try { Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException ex) { Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException ex) {throw new UncheckedIOException("无法保存 "+path.getFileName(),ex);}
    }
}
