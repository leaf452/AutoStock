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
            .disableHtmlEscaping().setPrettyPrinting().create();
    static final class Config {
        Stockroom.Sort stockSort=Stockroom.Sort.COUNT;
        boolean fastCraft=true;
        Set<String> ignore=Rules.defaultIgnore();
        Set<String> noCraft=new LinkedHashSet<>();
        List<Rules.Tier> tiers=Rules.defaults();
        Map<String,Rules.Preference> choices=new LinkedHashMap<>();
        Map<String,Integer> custom=new LinkedHashMap<>();
        Map<String,Integer> renamed=new LinkedHashMap<>();
        int refillMillis=4000;
    }
    static final class World {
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
        world=load(folder.resolve("warehouse.json"),World.class,new World());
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
