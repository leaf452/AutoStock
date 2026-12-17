package com.yg.autostock;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.ClientLevel;
import static com.yg.autostock.Warehouse.P;

/** The browser and saved progress do not depend on Litematica's classes. */
abstract class Blueprint {
    record Snapshot(String digest, String name, String dimension, P origin, String transform,
                    String signature, String when, Map<String,Integer> remaining) {
        String label() { return when+"  "+origin+"  "+transform; }
    }
    interface Compare { void save(Data db,ClientLevel level) throws IOException; }
    record Placement(String label,Compare compare) {}
    final Path path;
    final String digest;
    static Blueprint open(Path p) throws IOException {
        var loader=FabricLoader.getInstance();
        if (loader.isModLoaded("litematica") && loader.isModLoaded("malilib")) return new Projection(p);
        return new FileProjection(p);
    }
    Blueprint(Path path) throws IOException {
        this.path=path.toRealPath();
        if (!Files.isRegularFile(this.path) ||
                !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".litematic"))
            throw new IOException("请选择 .litematic 文件");
        digest=digest(this.path);
    }
    private static String digest(Path file) throws IOException {
        try {
            var hash=java.security.MessageDigest.getInstance("SHA-256");
            try (var in=new java.security.DigestInputStream(Files.newInputStream(file),hash)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (java.security.NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
    void checkFile() throws IOException {
        if (!digest.equals(digest(path))) throw new IOException("文件已修改，请重新选择投影");
    }
    List<Snapshot> records(Data db) {
        return db.world.progress.stream().filter(s->s.digest.equals(digest) && s.dimension.equals(db.dimension)).toList();
    }
    List<Placement> placements() {return List.of();}
    abstract int regions();
    abstract Map<String,Integer> all();
}
