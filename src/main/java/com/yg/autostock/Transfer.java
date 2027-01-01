package com.yg.autostock;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.yg.autostock.Warehouse.*;

final class Transfer {
    static final String FORMAT="autostock/2";
    static final long LIMIT=32L*1024*1024;
    record Bundle(String format,String dimension,String created,Warehouse warehouse,Data.Config settings) {}
    private static String time() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
    }
    private static Data.Config portable(Data.Config source) {
        var copy=Data.JSON.fromJson(Data.JSON.toJson(source),Data.Config.class);
        copy.custom.clear();copy.renamed.clear();
        return copy;
    }
    static Path folder(Data db) {return db.base.resolve("exports");}
    static Path export(Data db,boolean rules,boolean backup) throws IOException {
        String stamp=time();
        var dir=backup?db.folder.resolve("backups"):folder(db);
        var path=dir.resolve((backup?"backup-":"autostock-")+stamp+".json");
        var snapshot=new Bundle(FORMAT,db.dimension,stamp,db.world.depot,rules?portable(db.cfg):null);
        String json=Data.JSON.toJson(snapshot);
        if (json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>LIMIT)
            throw new IOException("交接文件超过 32 MiB");
        Files.createDirectories(dir);
        Files.writeString(path,json,StandardOpenOption.CREATE_NEW);
        return path;
    }
    private static void require(boolean condition,String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
    private static void point(P p) {
        require(p!=null && Math.abs((long)p.x())<=30000000 && Math.abs((long)p.z())<=30000000 &&
                p.y()>=-2048 && p.y()<=2047,"坐标越界");
    }
    private static void node(Node n) {
        point(n.p());
        if (n.other()!=null) {
            point(n.other());
            require(n.other().y()==n.p().y() && n.p().pos().distManhattan(n.other().pos())==1,"大箱子坐标无效");
        }
    }
    static Bundle read(Path file,String dimension) throws IOException {
        require(Files.isRegularFile(file) && file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")
                && Files.size(file)<=LIMIT,"请选择不超过 32 MiB 的交接 JSON");
        try (Reader in=Files.newBufferedReader(file)) {
            var bundle=Data.JSON.fromJson(in,Bundle.class);
            require(bundle!=null && (FORMAT.equals(bundle.format()) || "autostock/1".equals(bundle.format())) &&
                    bundle.warehouse()!=null,"不是支持的 AutoStock 交接文件");
            require(dimension.equals(bundle.dimension()),"维度不匹配，请前往 "+bundle.dimension());
            var wh=bundle.warehouse();
            require(wh.station!=null,"合成站记录无效");
            wh.station.validate();
            require(wh.areas.size()<=4096 && wh.shelves.size()<=100000,"货区或货位过多");
            var check=new Warehouse();
            check.station=wh.station;
            for (var a:wh.areas) {point(a.a());point(a.b());check.register(a);}
            for (var m:wh.machines) {
                point(m.box());point(m.note());require(!m.box().equals(m.note()),"手动打包机坐标重叠");check.register(m);
            }
            for (Mode m:Mode.values()) if (m.point()) wh.stations(m).forEach(Transfer::point);
            var ids=new HashSet<String>();
            var positions=new HashSet<P>();
            wh.shelves.forEach((p,s)->{
                node(s.node());
                require(positions.add(p) && (s.node().other()==null || positions.add(s.node().other())),
                        "容器坐标重复 · "+p);
                if (s.additional()!=null) {
                    require(FORMAT.equals(bundle.format()) && s.mode()==Mode.NORMAL && !s.additional().containsKey(s.item()),
                            "混放货位无效 · "+p);
                    s.additional().forEach((id,count)->require(!id.isBlank() && count!=null && count>=0,"库存数量无效 · "+p));
                }
                require(p.equals(s.node().p()) && s.mode().supply() && s.quantity()>=0 && s.warning()!=null &&
                        !s.item().isBlank() && (s.cases()?s.mode()==Mode.BULK:
                        s.mode()==Mode.NORMAL && FORMAT.equals(bundle.format()) || ids.add(s.item())) && !wh.excluded(s.node()) &&
                        wh.areas.stream().anyMatch(a->a.mode()==s.mode() && s.node().in(a)),"货位无效或重复 · "+p);
            });
            for (var t:wh.retry) {node(t.node());require(t.mode().supply(),"重试记录类型无效");}
            wh.scanMarks.forEach((area,mark)->{
                require(wh.areas.contains(area) && area.mode().supply(),"无效扫描区域");
                mark.problems.forEach(Transfer::point);
            });
            wh.lastScan.forEach(Objects::requireNonNull);
            var cfg=bundle.settings();
            if (cfg!=null) {
                require(cfg.stockSort!=null,"设置有误");
                cfg.validateOptions();
                cfg.ignore.forEach(Objects::requireNonNull);cfg.noCraft.forEach(Objects::requireNonNull);
                cfg.choices.forEach((k,v)->require(k!=null && !k.isBlank() && v!=null && v.item()!=null,"选材记录有误"));
                for (int size:List.of(16,64)) Rules.validate(cfg.tiers,size);
                cfg.custom=new LinkedHashMap<>();cfg.renamed=new LinkedHashMap<>();
            }
            wh.migrateScans();wh.prune();
            return bundle;
        } catch (IllegalArgumentException ex) {throw ex;}
        catch (RuntimeException | StackOverflowError ex) {throw new IOException("交接文件损坏或格式不完整",ex);}
    }
    static Path install(Data db,Bundle incoming,boolean rules) throws IOException {
        require(!AutoStock.active(),"任务中不能导入");
        require(db.dimension.equals(incoming.dimension()),"当前维度已改变");
        boolean replace=rules && incoming.settings()!=null;
        var backup=export(db,true,true);
        var old=db.world.depot;
        var settings=db.cfg;
        try {
            db.world.depot=incoming.warehouse();
            if (replace) {
                db.cfg=incoming.settings();
                db.cfg.autoUpdateCheck=settings.autoUpdateCheck;
                db.cfg.theme=settings.theme;
                db.cfg.custom=settings.custom;
                db.cfg.renamed=settings.renamed;
                db.settings();
            }
            db.save();
        } catch (RuntimeException ex) {
            db.cfg=settings;db.world.depot=old;
            if (replace) db.settings();
            throw ex;
        }
        return backup;
    }
}
