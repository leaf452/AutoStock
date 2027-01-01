package com.yg.autostock;

import java.nio.file.*;
import java.util.*;
import static com.yg.autostock.Warehouse.*;

final class TransferPage extends Page {
    String field="";
    boolean rules=true;
    boolean backups;
    Transfer.Bundle pending;
    TransferPage(Dashboard parent) {super(parent,"仓库交接  /  导入与导出");}
    private Path directory() {return backups?db.folder.resolve("backups"):Transfer.folder(db);}
    void load(Path path) throws Exception {
        pending=Transfer.read(path,db.dimension);
        field=path.toAbsolutePath().toString();
        refresh();
    }
    @Override public void onFilesDrop(List<Path> paths) {
        if (paths.size()==1) safe(()->load(paths.getFirst()));
    }
    @Override public void onClose() {
        if (pending==null) super.onClose();
        else {pending=null;refresh();}
    }
    private void summary(int t,Warehouse target) {
        label(13,t,w-28,"普通 "+target.stocked().filter(s->s.mode()==Mode.NORMAL).count()+
                "   大宗散料 "+target.stocked().filter(s->s.mode()==Mode.BULK && !s.cases()).count()+
                "   满盒箱 "+target.stocked().filter(Shelf::cases).count()+
                (target.station.complete()?"   合成站已登记":""),theme.text);
        label(13,t+13,w-28,"工作台 "+target.tables.size()+"   切石机 "+target.cutters.size()+
                "   铁砧 "+target.anvils.size()+"   食物点 "+target.food.size()+"   附魔之瓶 "+target.bottles.size()+
                "   储存区 "+target.areas.stream().filter(a->a.mode()==Mode.STORE).count(),theme.sub);
        label(13,t+26,w-28,"手动打包机 "+target.machines.size()+
                "   道路 "+target.areas.stream().filter(a->a.mode()==Mode.ROAD).count(),theme.sub);
    }
    @Override void build() {
        if (pending!=null) {
            label(10,35,w-20,Path.of(field).getFileName().toString(),theme.accent);
            tile(8,51,w-16,56,theme.tile);label(13,56,"当前仓库",theme.sub);summary(69,wh);
            tile(8,111,w-16,56,theme.tile);label(13,116,"导入后",theme.accent);summary(129,pending.warehouse());
            label(10,175,w-20,pending.dimension()+"  ·  "+(pending.settings()==null?"仅仓库":rules?"仓库和备货规则":"保留本机规则"),theme.gold);
            btn(9,b,83,"取消",this::onClose);
            btn(w-148,b,139,"备份并替换当前仓库",()->{
                var backup=Transfer.install(db,pending,rules);
                if (AutoStock.registering()) AutoStock.cancelRegistration();
                AutoStock.lastTicket=null;AutoStock.lastSource="";Stockroom.clear();
                AutoStock.say("已导入仓库 · 原记录备份 "+backup.getFileName());
                show(new Dashboard());
            }).active=!AutoStock.active();
            hint="坐标沿用文件中的原值  ·  "+db.dimension;
            return;
        }
        int step=(w-22)/3;
        btn(8,33,step,rules?"仓库和备货规则":"仅仓库",()->{rules=!rules;refresh();});
        btn(11+step,33,step,"导出文件",()->{
            var path=Transfer.export(db,rules,false);
            field=path.toAbsolutePath().toString();page=0;backups=false;refresh();
            AutoStock.say("已导出 "+path.getFileName());
        }).active=!AutoStock.active();
        btn(14+2*step,33,step,"打开文件夹",()->{
            Files.createDirectories(directory());
            com.mojang.blaze3d.Blaze3D.openPath(directory());
        });
        input(9,58,w-84,field,"交接文件路径 · .json",1024,s->field=s);
        btn(w-71,57,62,"预览导入",()->load(Path.of(field.strip().replace("\"",""))));
        List<Path> files=List.of();
        if (Files.isDirectory(directory())) try (var stream=Files.list(directory())) {
            files=stream.filter(f->Files.isRegularFile(f) && f.toString().endsWith(".json"))
                    .sorted(Comparator.reverseOrder()).toList();
        } catch (java.io.IOException e) {warning="无法读取交接目录";}
        range(files.size(),(b-105)/22);
        label(10,86,(backups?"自动备份":"交接文件")+"  ·  "+files.size(),theme.accent);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            Path file=files.get(i);
            btn(9,102+22*(i%rows),w-18,file.getFileName().toString(),()->load(file));
        }
        pager(9,b);
        btn(w-97,b,88,backups?"交接文件":"自动备份",()->{backups=!backups;page=0;refresh();});
        hint=directory().toAbsolutePath().toString();
    }
}
