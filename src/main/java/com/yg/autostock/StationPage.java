package com.yg.autostock;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import static com.yg.autostock.Warehouse.*;

final class StationPage extends Page {
    enum Point {
        STAND("工作位"),INPUT1("1号原料箱"),BOX1("1号补货潜影盒位"),
        INPUT2("2号原料箱"),BOX2("2号补货潜影盒位"),OUTPUT("3号成品箱"),
        BOX3("3号装货潜影盒位"),NOTE("音符盒"),TABLE("工作台"),CUTTER("切石机");

        final String label;
        Point(String label) {this.label=label;}

        boolean container() {return this==INPUT1 || this==INPUT2 || this==OUTPUT;}
        boolean box() {return this==BOX1 || this==BOX2 || this==BOX3;}
        String instruction() {
            if (box()) return "右键现有潜影盒，或右键相邻方块朝向空位的一面";
            return "瞄准"+(container()?"箱子或木桶":label)+"后右键";
        }
        Object get(Station station) {
            return switch (this) {
                case STAND -> station.stand;
                case INPUT1 -> station.input1;
                case INPUT2 -> station.input2;
                case OUTPUT -> station.output;
                case BOX1 -> station.box1;
                case BOX2 -> station.box2;
                case BOX3 -> station.box3;
                case NOTE -> station.note;
                case TABLE -> station.table;
                case CUTTER -> station.cutter;
            };
        }
        void set(Station station,P pos,Node node) {
            switch (this) {
                case STAND -> station.stand=pos;
                case INPUT1 -> station.input1=node;
                case INPUT2 -> station.input2=node;
                case OUTPUT -> station.output=node;
                case BOX1 -> station.box1=pos;
                case BOX2 -> station.box2=pos;
                case BOX3 -> station.box3=pos;
                case NOTE -> station.note=pos;
                case TABLE -> station.table=pos;
                case CUTTER -> station.cutter=pos;
            }
        }
    }

    final ClientLevel level;

    StationPage(Screen parent) {
        super(parent,"合成站登记");
        level=Minecraft.getInstance().level;
    }

    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent e,boolean twice) {
        int row=(int)e.y()-y-50;
        int i=page*rows+row/21;
        if (e.button()==com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && current() &&
                row>=0 && row<rows*21 && row%21<20 && i<total && e.x()>=x+8 && e.x()<x+w-109) {
            Point point=Point.values()[i];
            Object value=point.get(wh.station);
            if (value!=null) {
                Stockroom.highlight(value instanceof Node n?n:new Node((P)value,null),point.label);
                show(null);AutoStock.say("§e已高亮 "+Stockroom.highlightDuration()+" · "+point.label);
                return true;
            }
        }
        return super.mouseClicked(e,twice);
    }

    @Override void build() {
        if (!current()) {
            label(10,34,w-20,"当前仓库已改变，请重新打开首页",theme.gold);
            return;
        }
        var points=Point.values();
        var station=wh.station;
        int count=0;
        for (var point:points) if (point.get(station)!=null) count++;
        String mode=!db.cfg.useStation?"大单自动投料已关闭":db.cfg.stationBoxes==0?"需要合成时自动使用":
                "同一成品需制作超过 "+db.cfg.stationBoxes+" 盒时自动使用";
        label(10,34,w-20,(station.complete()?"已登记":"已登记 "+count+" / "+points.length)+" · "+mode,theme.accent);
        range(points.length,(b-50)/21);
        boolean editing=!AutoStock.active();
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            Point point=points[i];
            Object value=point.get(station);
            int y=50+21*(i%rows);
            String location=value==null?"未登记":value instanceof Node n ?
                    n.p()+(n.other()==null?"":" / "+n.other()) : value.toString();
            label(10,y+5,w-123,point.label+" · "+location,value==null?theme.sub:theme.text);
            if (value!=null) draws.add((g,mx,my)->{
                if (over(mx,my,8,y,w-117,20)) {
                    g.outline(x+8,this.y+y,w-117,20,theme.accent);
                    tip(g,mx,my,point.label+" · "+location,"高亮点位 "+Stockroom.highlightDuration());
                }
            });
            btn(w-109,y,58,point==Point.STAND?"记录脚下":value==null?"选点":"重选",()->choose(point)).active=editing;
            btn(w-47,y,39,"删除",()->show(new Confirm(this,"删除"+point.label+"的登记？",()->{
                change(point,null,null);
                show(this);
            }))).active=editing && value!=null;
        }
        if (pages()>1) pager(10,b);
        hint=editing?"工作位记录当前脚部格，其余点位在世界中右键选择":"任务运行期间可查看点位";
    }

    @Override public void onClose() {
        show(current()?parent:null);
    }

    boolean current() {
        return level!=null && level==Minecraft.getInstance().level && AutoStock.boundTo(level) &&
                AutoStock.db==db && db.world!=null && db.world.depot==wh;
    }

    private void checkEditing() {
        if (!current()) throw new IllegalArgumentException("当前仓库已改变，请重新打开首页");
        if (AutoStock.active()) throw new IllegalArgumentException("任务期间不能更改登记");
    }

    private void choose(Point point) {
        checkEditing();
        if (point==Point.STAND) {
            var player=Minecraft.getInstance().player;
            if (player==null) throw new IllegalArgumentException("请先进入世界");
            change(point,P.of(player.blockPosition()),null);
            refresh();
        } else AutoStock.register(this,point);
    }

    void select(Point point,Minecraft mc) {
        checkEditing();
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK)
            throw new IllegalArgumentException("请瞄准方块");
        var pos=hit.getBlockPos();
        Block block=level.getBlockState(pos).getBlock();
        if (point.container()) {
            if (!(block instanceof ChestBlock || block instanceof BarrelBlock))
                throw new IllegalArgumentException("请选择箱子或木桶");
            var node=Warehouse.node(level,P.of(pos));
            if (!intact(level,node)) throw new IllegalArgumentException("箱子未加载或连接异常");
            change(point,null,node);
            return;
        }
        if (point.box()) {
            if (!(block instanceof ShulkerBoxBlock)) {
                pos=pos.relative(hit.getDirection());
                if (!level.hasChunkAt(pos) || !level.isInWorldBounds(pos) || !level.getBlockState(pos).isAir())
                    throw new IllegalArgumentException("请选择潜影盒，或瞄准方块朝向空气的一面");
            }
        } else if (block!=switch (point) {
            case NOTE -> Blocks.NOTE_BLOCK;
            case TABLE -> Blocks.CRAFTING_TABLE;
            case CUTTER -> Blocks.STONECUTTER;
            default -> throw new IllegalArgumentException("请使用记录脚下");
        }) throw new IllegalArgumentException("请选择"+point.label);
        change(point,P.of(pos),null);
    }

    private void change(Point point,P pos,Node node) {
        checkEditing();
        var previous=wh.station;
        var next=previous.copy();
        point.set(next,pos,node);
        next.validate();
        if (wh.machines.stream().anyMatch(m->next.contains(new Node(m.box(),m.note()))) ||
                wh.food.stream().anyMatch(p->next.contains(new Node(p,null))) ||
                wh.bottles.stream().anyMatch(p->next.contains(new Node(p,null))))
            throw new IllegalArgumentException("点位与手动打包机或补给点重叠，请先解除旧登记");
        var shelves=new java.util.LinkedHashMap<>(wh.shelves);
        var retry=new java.util.ArrayList<>(wh.retry);
        var report=new java.util.ArrayList<>(wh.lastScan);
        var scans=new java.util.LinkedHashMap<>(wh.scanMarks);
        wh.station=next;
        try {
            wh.prune();
            db.save();
        } catch (RuntimeException ex) {
            wh.station=previous;
            wh.shelves=shelves;
            wh.retry=retry;
            wh.lastScan=report;
            wh.scanMarks=scans;
            throw ex;
        }
    }
}
