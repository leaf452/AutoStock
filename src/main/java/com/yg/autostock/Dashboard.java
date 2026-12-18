package com.yg.autostock;

import java.util.*;
import java.nio.file.Files;
import net.minecraft.client.gui.screens.Screen;
import static com.yg.autostock.AutoStock.*;
import static com.yg.autostock.Warehouse.*;

final class Dashboard extends Page {
    Dashboard() {super(null,"AutoStock  /  自动备货");}
    @Override int maxHeight() {return 268;}
    @Override void build() {
        int g=(w-24)/3, inner=w-16;
        String state=active()?"已暂停 · "+task.reason:task!=null?task.status:
                "仓库  "+wh.stocked().count()+" 货位   "+wh.machines.size()+" 手动打包机   "+(wh.tables.size()+wh.cutters.size())+" 工作站";
        tile(8,32,inner,33,TILE);
        boolean recover=active() && task instanceof Fulfill && task.paused;
        int detailWidth=inner-(recover?165:93);
        label(14,37,detailWidth,state,active()?GOLD:TEAL);
        String detail=active()?task.info():lastTicket!=null ? lastSource+" · "+lastTicket.count()+" 件" :
                "按登记按钮选点，完成后开始扫描";
        label(14,51,detailWidth,detail,SUB);
        if (recover) button(w-155,38,69,21,"§6强行继续",()->{
            ((Fulfill)task).forceResume();show(null);
        }).setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                net.minecraft.network.chat.Component.literal("重新清点背包，扣除已装盒、暂存和已入库的数量")));
        button(w-83,38,70,21,active()?"继续任务":lastTicket!=null?"开始备货":"开始",()-> {
            if (active()) {
                task.resume(); show(null);
            } else {
                if (lastTicket==null) show(new ItemPage(this,ItemPage.Kind.CUSTOM));
                else show(new Preview(this,lastTicket,lastSource));
            }
        });
        int t=72;
        button(8,t,g,22,"§b投影备货",()->show(new ProjectionPage(this))).active=!active();
        button(g+12,t,g,22,"§b投影容器备货",()->show(new ProjectionPage(this,true))).active=!active();
        button(2*g+16,t,g,22,"§a下单",()->show(new ItemPage(this,ItemPage.Kind.CUSTOM))).active=!active();
        t+=26;
        int step=(inner+4)/4;
        btn(8,t,step-4,"合成优先",()->show(new ChoicePage(this))).active=!active();
        btn(8+step,t,step-4,"不合成列表",()->show(new ItemPage(this,ItemPage.Kind.NO_CRAFT))).active=!active();
        btn(8+2*step,t,step-4,"备货阈值",()->show(new TierPage(this))).active=!active();
        btn(8+3*step,t,inner-3*step,"备货忽略物品",()->show(new ItemPage(this,ItemPage.Kind.IGNORE))).active=!active();
        t+=24+(h-230)/3;
        label(9,t,"仓库登记",TEAL);
        label(67,t,w-80,"工作台 "+wh.tables.size()+"   切石机 "+wh.cutters.size()+"   铁砧 "+wh.anvils.size()+
                "   道路 "+wh.areas.stream().filter(a->a.mode()==Mode.ROAD).count()+"   食物点 "+wh.food.size()+
                "   附魔之瓶 "+wh.bottles.size(),SUB);
        t+=13;
        var areas=List.of(Mode.BULK,Mode.NORMAL,Mode.STORE,Mode.ROAD);
        int areaUnit=(inner+4)/(areas.size()+1);
        for (var mode:areas) btn(8+areaUnit*areas.indexOf(mode),t,areaUnit-4,mode.text,()->register(mode)).active=!active();
        btn(8+areaUnit*areas.size(),t,inner-areaUnit*areas.size(),"合成站",()->openStation(this));
        var points=List.of(Mode.MACHINE,Mode.TABLE,Mode.CUTTER,Mode.ANVIL,Mode.FOOD,Mode.XP);
        int unit=(inner+4)/points.size();
        for (var mode:points) btn(8+unit*points.indexOf(mode),t+22,unit-4,mode.text,()->register(mode)).active=!active();
        if (active()) {
            btn(8,b,g,"停止任务",()->show(new Confirm(this,"停止后将保留现有物品和记录，请自行核对货物。",()->{
                task.cancel();show(new Dashboard());
            })));
        } else btn(8,b,g,"扫描列表",()->show(new Records(this,true)));
        btn(g+12,b,g,"仓库记录",()->show(new Stockroom(this)));
        btn(2*g+16,b,g,"任务报告",()->{
            String body=result;
            var path=db.folder.resolve("last-order.txt");
            if (body.isEmpty() && Files.isRegularFile(path)) body=Files.readString(path);
            if (body.isBlank()) throw new IllegalArgumentException("暂无任务报告");
            show(new Readout(this,"备货报告",body));
        });
        if (registering()) button(w-119,5,66,18,"取消登记",()->{cancelRegistration();refresh();});
        else button(w-132,5,79,18,"导入 / 导出",()->show(new TransferPage(this))).active=!active();
        hint=active()?"任务暂停 · "+task.status:db.dimension+"  ·  "+
                wh.areas.stream().filter(a->a.mode().supply()).count()+" 个货区";
    }
}

final class Confirm extends Page {
    final String message;
    final Act yes;
    Confirm(Screen parent,String text,Act yes) {super(parent,"请确认");message=text;this.yes=yes;}
    @Override int maxHeight() {return 122;}
    @Override void build() {
        label(10,46,w-20,message,GOLD);
        btn(10,b,(w-24)/2,"确认",yes);
        btn(14+(w-24)/2,b,(w-24)/2,"取消",this::onClose);
    }
}

final class Readout extends Page {
    String text;
    Readout(Screen p,String title,String text) {super(p,title);this.text=text;}
    @Override void build() {
        List<String> parts=new ArrayList<>();
        for (String line : text.split("\\R")) {
            while (font.width(line)>w-24) {
                String s=font.plainSubstrByWidth(line,w-24);
                parts.add(s);line=line.substring(s.length());
            }
            parts.add(line);
        }
        range(parts.size(),(b-36)/13);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            String s=parts.get(i);
            label(10,35+13*(i%rows),s,s.contains("失败") || s.contains("冲突") || s.contains("缺 ") ? GOLD:
                    s.startsWith("第 ") || s.contains("成功")?TEAL:WHITE);
        }
        pager(8,b);hint="滚轮翻页 · 按 Esc 返回";
        btn(w-93,b,85,"复制全文",()->{minecraft.keyboardHandler.setClipboard(text);hint="已复制";});
    }
}

final class Records extends Page {
    static final int SUCCESS=0xff87ec9b, PARTIAL=0xffffad55;
    final boolean scanning;
    record Row(String title,Act remove,Area area){}
    List<Row> list;
    Records(Screen p,boolean scanning) {super(p,scanning?"扫描列表":"登记管理");this.scanning=scanning;}
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent e,boolean twice) {
        if (e.button()==com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            int row=(int)e.y()-y-33;
            int i=page*rows+row/22;
            if (row>=0 && row<rows*22 && row%22<20 && i<list.size()) {
                Area a=list.get(i).area();
                if (a!=null && e.x()>=x+8 && e.x()<x+w-(!scanning && a.mode().supply()?99:52)) {
                    Stockroom.highlight(a);
                    show(null);say("§e已高亮 30 秒 · "+a);
                    return true;
                }
            }
        }
        return super.mouseClicked(e,twice);
    }
    @Override void build() {
        list=new ArrayList<>();
        for (var a:wh.areas) if (!scanning || a.mode().supply()) list.add(new Row(a.toString(),()->wh.areas.remove(a),a));
        if (!scanning) {
            for (var m:wh.machines) list.add(new Row("手动打包机 "+m.box()+"  →  音符盒 "+m.note(),()->wh.machines.remove(m),null));
            for (var mode: List.of(Mode.TABLE,Mode.CUTTER,Mode.ANVIL,Mode.FOOD,Mode.XP)) for (var p:wh.stations(mode))
                list.add(new Row(mode.text+"  "+p,()->wh.stations(mode).remove(p),null));
            var section=parent instanceof Stockroom shelf?shelf.section:Mode.NORMAL;
            for (var s:Stockroom.sorted(wh,db.cfg.stockSort,section,false,"")) list.add(new Row(Catalog.label(s.item())+"  "+s.node().p()+"  "+s.status(),
                    ()->wh.shelves.remove(s.node().p()),null));
        }
        range(list.size(),(b-38)/22);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            var r=list.get(i);
            int t=33+i%rows*22;
            boolean scan=r.area!=null && r.area.mode().supply();
            ScanMark mark=scan?wh.scanMarks.get(r.area):null;
            int color=mark==null?WHITE:mark.green()?SUCCESS:PARTIAL;
            int right=w-(scan&&!scanning?99:52);
            tile(8,t,w-16,20,mark==null?(i%2==0?TILE:DARK):mark.green()?0xff163d32:0xff463121);
            if (mark!=null) {
                tile(8,t,3,20,color);
                label(right-41,t+6,mark.label(),color);
                draws.add((g,mx,my)->{
                    if (over(mx,my,right-45,t,44,20)) tip(g,mx,my,mark.detail());
                });
            }
            label(14,t+6,right-18-(mark==null?0:44),r.title,color);
            if (r.area!=null) draws.add((g,mx,my)->{
                if (over(mx,my,8,t,right-8,20)) {
                    g.outline(x+8,y+t,right-8,20,TEAL);
                    tip(g,mx,my,r.title,(mark==null?"":mark.detail()+" · ")+"高亮选区");
                }
            });
            if (scan) btn(w-(scanning?52:99),t,44,"扫描",()->start(new Scan(minecraft,db,List.of(r.area),false))).active=!active();
            if (!scanning) btn(w-52,t,44,"删除",()->show(new Confirm(this,"删除 "+r.title,()->{
                r.remove.run();wh.prune();db.save();show(this);
            }))).active=!active();
        }
        if (total==0) label(12,43,"尚无记录，请先在首页登记"+(scanning?"供货区":""),SUB);
        pager(8,b);
        int step=(w-106)/3;
        btn(99,b,step-3,"全部扫描",()->{
            var regions=wh.areas.stream().filter(a->a.mode().supply()).toList();
            if (regions.isEmpty()) throw new IllegalArgumentException("请先登记供货区域");
            start(new Scan(minecraft,db,regions,false));
        }).active=!active();
        btn(99+step,b,step-3,"重试失败",()->start(new Scan(minecraft,db,List.of(),true))).active=!active()&&!wh.retry.isEmpty();
        btn(99+2*step,b,step-3,"扫描结果",()->show(new Readout(this,"扫描结果",String.join("\n",wh.lastScan)))).active=!wh.lastScan.isEmpty();
        long ok=wh.scanMarks.values().stream().filter(ScanMark::green).count();
        long partial=wh.scanMarks.size()-ok;
        long unscanned=wh.areas.stream().filter(a->a.mode().supply()&&!wh.scanMarks.containsKey(a)).count();
        hint="§a全部成功 "+ok+"   §6部分成功 / 待处理 "+partial+"   §f未扫描 "+unscanned;
    }
}
