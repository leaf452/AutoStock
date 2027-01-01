package com.yg.autostock;

import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

final class ProjectionPage extends Page {
    Path dir;
    String field;
    Blueprint selected;
    boolean containers;
    ContainerList inventory;
    enum View { BROWSE, FILE, PROGRESS, SAVE }
    View view=View.BROWSE;
    final Scroller scroll=new Scroller();
    private final Map<Path,Integer> offsets=new HashMap<>();
    private List<Path> contents=List.of();
    private static final int TOP=83, ROW=19;

    ProjectionPage(Screen parent) {
        super(parent,"投影备货");
        dir=net.minecraft.client.Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize().resolve("schematics");
        field=dir.toString();
    }
    void go(View next) {view=next;page=0;refresh();}
    @Override public void onClose() {
        if (view==View.BROWSE) super.onClose();
        else if (view==View.FILE) go(View.BROWSE);
        else go(View.FILE);
    }
    void choose(Path path) throws IOException {
        Path p=path.toAbsolutePath().normalize();
        offsets.put(dir,scroll.offset);
        if (Files.isDirectory(p)) {
            dir=p;field=dir.toString();scroll.offset=offsets.getOrDefault(dir,0);go(View.BROWSE);
        } else {
            selected=containers?new FileProjection(p,true):Blueprint.open(p);
            if (containers) inventory=((FileProjection)selected).containers();
            dir=p.getParent();field=dir.toString();go(View.FILE);
        }
    }
    @Override public void onFilesDrop(List<Path> paths) {
        if (paths.size()==1) safe(()->choose(paths.getFirst()));
        else warning="一次只选一份投影";
    }
    @Override void build() {
        switch (view) {
            case BROWSE -> browse();
            case FILE -> {
                label(10,39,w-20,selected.path.getFileName().toString(),theme.accent);
                if (containers) {
                    label(10,57,w-20,selected.regions()+" 个区域  ·  "+inventory.inventories()+" 个非空容器",theme.sub);
                    long names=inventory.items().keySet().stream().filter(id->!ContainerList.name(id).isEmpty()).count();
                    label(10,76,w-20,inventory.items().size()+" 个条目  ·  "+names+" 个改名条目  ·  "+
                            inventory.items().values().stream().mapToLong(Integer::longValue).sum()+" 件",theme.text);
                    btn(10,96,w-20,"备货预览",()->{
                        selected.checkFile();
                        Preview.open(this,inventory.items(),Preview.CONTENTS+selected.path.getFileName());
                    }).active=!inventory.items().isEmpty();
                    if (inventory.items().isEmpty()) label(10,125,w-20,"未找到已保存的容器物品",theme.gold);
                    if (inventory.complex()>0) label(10,142,w-20,"含额外组件 "+inventory.complex()+" 格 · 仅匹配物品与名称",theme.gold);
                    if (inventory.unknown()>0) label(10,159,w-20,"未生成战利品 "+inventory.unknown()+" 处",theme.gold);
                    btn(10,b,86,"重选文件",()->go(View.BROWSE));
                    hint="容器实际数量  ·  不追加阈值";
                    break;
                }
                label(10,55,w-20,selected.regions()+" 个区域 · 工地记录 "+selected.records(db).size()+" 份",theme.sub);
                btn(10,75,w-20,"全部材料",()->{
                    selected.checkFile();Preview.open(this,selected.all(),"全部 · "+selected.path.getFileName());
                });
                btn(10,100,w-20,"选区查缺补货",()->{
                    selected.checkFile();
                    AutoStock.selectStock(this);
                }).setTooltip(Tooltip.create(Component.literal("点击后潜行＋右键选第一角，潜行＋左键选对角，然后松开潜行。\n"+
                        "读取容器散货和箱内潜影盒，扣除已有材料后预览实际缺口。确认后开始备货。\n盘点不取走物品，不扣玩家背包。")));
                btn(10,125,w-20,selected instanceof FileProjection?"工地比对需要 Litematica":"在工地比对并保存进度",
                        ()->go(View.SAVE)).active=!(selected instanceof FileProjection);
                label(10,156,w-20,"选区查缺 · 潜行＋右键选第一角，潜行＋左键选对角。",theme.sub);
                label(10,172,w-20,"按投影建筑材料扣除选区库存，不扣玩家背包。",theme.sub);
                if (db.cfg.iceForWater && b>=201) label(10,188,w-20,"已开启冰块替换水桶 · 每桶换一块普通冰",theme.accent);
                btn(10,b,86,"重选文件",()->go(View.BROWSE));
                btn(w-126,b,116,"按工地进度备货",()->go(View.PROGRESS)).active=!selected.records(db).isEmpty();
                hint="每次只处理当前选中的一份投影";
            }
            case PROGRESS -> progress();
            case SAVE -> save();
        }
    }
    private void browse() {
        int half=(w-22)/2;
        for (int i=0;i<2;i++) {
            boolean boxes=i==1;
            int left=9+i*(half+4);
            var tab=btn(left,33,half,(containers==boxes?"§b":"")+(boxes?"投影容器备货":"普通投影备货"),()->{
                if (containers==boxes) return;
                containers=boxes;selected=null;inventory=null;refresh();
            });
            tab.setTooltip(net.minecraft.client.gui.components.Tooltip.create(net.minecraft.network.chat.Component.literal(
                    boxes?"按投影中保存的容器物品实际数量备货，不追加阈值。":"可备齐全部建筑材料、选择两角盘点容器补缺，或使用工地进度。")));
            if (containers==boxes) tile(left,52,half,2,theme.accent);
        }
        input(9,59,w-104,field,"目录或 .litematic 路径",1024,s->field=s);
        btn(w-91,59,39,"打开",()->choose(Path.of(field.strip().replace("\"",""))));
        btn(w-49,59,40,"上级",()->choose(dir.getParent())).active=dir.getParent()!=null;
        contents=List.of();
        if (Files.isDirectory(dir)) try (var files=Files.list(dir)) {
            contents=files.filter(p->Files.isDirectory(p) || p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".litematic"))
                    .sorted(Comparator.<Path>comparingInt(p->Files.isDirectory(p)?0:1).thenComparing(p->p.getFileName().toString(),String.CASE_INSENSITIVE_ORDER)).toList();
        } catch(IOException e) {warning="无法读取目录，请输入其他路径";}
        int count=Math.max(1,(h-19-TOP)/ROW);
        scroll.layout(x+w-15,y+TOP,count*ROW,contents.size(),count);
        if (contents.isEmpty()) label(10,TOP+14,w-20,"这里没有 .litematic，请输入路径或拖入文件。",theme.gold);
        hint=contents.size()+" 项  ·  "+dir;
    }
    private int at(double mx,double my) {
        if (mx<x+8 || mx>=x+w-19 || my<y+TOP || my>=y+TOP+scroll.h) return -1;
        int i=scroll.offset+((int)my-y-TOP)/ROW;
        return i>=contents.size()?-1:i;
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
        if (view==View.BROWSE && e.button()==InputConstants.MOUSE_BUTTON_LEFT) {
            if (scroll.click(e)) return true;
            int i=at(e.x(),e.y());
            if (i>=0) {safe(()->choose(contents.get(i)));return true;}
        }
        return super.mouseClicked(e,twice);
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        return view==View.BROWSE?scroll.wheel(dy):super.mouseScrolled(mx,my,dx,dy);
    }
    @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {
        return view==View.BROWSE && scroll.drag(e) || super.mouseDragged(e,dx,dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent e) {return scroll.release()||super.mouseReleased(e);}
    @Override void paint(GuiGraphicsExtractor g,int mx,int my) {
        if (view!=View.BROWSE) return;
        scroll.paint(g,theme);
        int hover=at(mx,my);
        for (int i=scroll.offset;i<Math.min(contents.size(),scroll.offset+scroll.visible);i++) {
            var path=contents.get(i);
            int t=y+TOP+ROW*(i-scroll.offset),a=x+16;
            boolean folder=Files.isDirectory(path);
            String text=path.getFileName().toString();
            if (!folder) text=text.substring(0,text.length()-".litematic".length());
            g.fill(x+8,t,x+w-19,t+ROW-1,i==hover?theme.hover:i%2==0?theme.tile:theme.dark);
            if (folder) {
                g.fill(a,t+5,a+6,t+12,0xffc09618);
                g.fill(a,t+7,a+12,t+14,0xfff5d62b);
                g.fill(a+1,t+6,a+5,t+8,0xfff5d62b);
            } else {
                g.fill(a,t+3,a+12,t+15,0xff4476e6);g.outline(a,t+3,12,12,0xfff5fbf8);
                g.text(font,"L",a+3,t+5,0xfff5fbf8,false);
            }
            g.text(font,fit(text,w-58),a+18,t+5,theme.text);
            if (i==hover && font.width(text)>w-58) tip(g,mx,my,text);
        }
    }
    private void progress() {
        var records=selected.records(db);
        label(9,36,w-18,"选择本次工地 · "+db.dimension,theme.accent);
        range(records.size(),(b-53)/23);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            var s=records.get(i);
            btn(9,51+i%rows*23,w-19,s.label(),()->{
                selected.checkFile();
                Preview.open(this,s.remaining(),"剩余 · "+s.name()+" · "+s.label());
            });
        }
        if (total==0) label(10,61,"缺少建造进度",theme.gold);
        pager(9,b);
        btn(w-182,b,86,"补充进度",()->go(View.SAVE)).active=!(selected instanceof FileProjection);
        btn(w-92,b,83,"全部材料",()->{selected.checkFile();Preview.open(this,selected.all(),"全部 · "+selected.path.getFileName());});
        hint="进度是保存时的比对结果，施工后请重新比对";
    }
    private void save() {
        var placements=selected.placements();
        label(10,36,w-20,"选择与文件匹配的工地放置 · "+db.dimension,theme.accent);
        range(placements.size(),(b-54)/23);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            var p=placements.get(i);
            btn(9,51+i%rows*23,w-18,p.label(),()->{
                p.compare().save(db,minecraft.level);go(View.PROGRESS);
            });
        }
        if (total==0) {
            label(10,63,"缺少建造进度",theme.gold);
            label(10,81,w-19,"请在工地用 Litematica 启用该文件的对应放置。",theme.sub);
        }
        pager(9,b);
        hint="需完整加载投影涉及的工地区块，未加载的区块不会计为缺料";
    }
}
