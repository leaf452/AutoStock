package com.yg.autostock;

import java.util.*;
import java.nio.file.Files;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.KeyMapping;
import com.mojang.blaze3d.platform.InputConstants;
import static com.yg.autostock.AutoStock.*;
import static com.yg.autostock.Warehouse.*;

final class Dashboard extends Page {
    Dashboard() {this(null);}
    Dashboard(Screen parent) {super(parent,"AutoStock  /  自动备货");}
    @Override int maxHeight() {return 232;}
    @Override int titleWidth() {return w-193;}
    @Override void build() {
        int inner=w-16;
        String state=active()?"已暂停 · "+task.reason:task!=null?task.status:
                "仓库  "+wh.stocked().count()+" 货位   "+wh.machines.size()+" 手动打包机   "+(wh.tables.size()+wh.cutters.size())+" 工作站";
        tile(8,32,inner,33,theme.tile);
        boolean recover=active() && task instanceof Fulfill && task.paused;
        int detailWidth=inner-(recover?165:93);
        label(14,37,detailWidth,state,active()?theme.gold:theme.accent);
        String detail=active()?task.info():lastTicket!=null ? lastSource+" · "+lastTicket.count()+" 件" :
                "按登记按钮选点，完成后开始扫描";
        label(14,51,detailWidth,detail,theme.sub);
        if (recover) button(w-155,38,69,21,"§6强行继续",()->{
            ((Fulfill)task).forceResume();show(null);
        }).setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                net.minecraft.network.chat.Component.literal("跳过卡住的步骤，复点背包后继续其他项目。未核实的货不算入库，本单不重复补发。")));
        button(w-83,38,70,21,active()?"继续任务":lastTicket!=null?"开始备货":"开始",()-> {
            if (active()) {
                task.resume(); show(null);
            } else {
                if (lastTicket==null) show(new ItemPage(this,ItemPage.Kind.CUSTOM));
                else show(new Preview(this,lastTicket,lastSource));
            }
        });
        int t=72;
        int half=(inner-4)/2;
        var projection=button(8,t,half,22,"§b投影备货",()->show(new ProjectionPage(this)));
        projection.active=!active();
        projection.setTooltip(Tooltip.create(Component.literal("按投影建筑材料或容器里保存的物品备货")));
        button(12+half,t,inner-half-4,22,"§a下单",()->show(new ItemPage(this,ItemPage.Kind.CUSTOM))).active=!active();
        t+=31;
        int step=(inner+4)/4;
        label(9,t,"仓库登记",theme.accent);
        label(67,t,w-80,"工作台 "+wh.tables.size()+"   手动打包机 "+wh.machines.size()+
                "   合成站 "+(wh.station.complete()?"已就绪":"未就绪"),theme.sub);
        t+=14;
        int unit=(inner+4)/3;
        var points=List.of(Mode.BULK,Mode.NORMAL,Mode.STORE,Mode.MACHINE,Mode.TABLE);
        for (int i=0;i<points.size();i++) {
            var mode=points.get(i);
            btn(8+i%3*unit,t+i/3*23,i%3==2?inner-2*unit:unit-4,mode.text,()->register(mode)).active=!active();
        }
        btn(8+2*unit,t+23,inner-2*unit,"其他位点",()->show(new OtherPoints(this)))
                .setTooltip(Tooltip.create(Component.literal("切石机、灵魂土道路、合成站、食物点、附魔之瓶和铁砧")));
        label(9,b-15,"仓库管理",theme.accent);
        if (active()) {
            btn(8,b,step-4,"停止任务",()->show(new Confirm(this,"停止后将保留现有物品和记录，请自行核对货物。",()->{
                task.cancel();show(new Dashboard(parent));
            })));
        } else btn(8,b,step-4,"扫描列表",()->show(new Records(this,true)));
        btn(8+step,b,step-4,"登记管理",()->show(new Records(this,false)));
        btn(8+2*step,b,step-4,"仓库记录",()->show(new Stockroom(this)));
        btn(8+3*step,b,inner-3*step,"任务报告",()->{
            String body=result;
            var path=db.folder.resolve("last-order.txt");
            if (body.isEmpty() && Files.isRegularFile(path)) body=Files.readString(path);
            if (body.isBlank()) throw new IllegalArgumentException("暂无任务报告");
            show(new Readout(this,"备货报告",body));
        });
        button(w-178,5,42,18,"设置",()->show(new SettingsPage(this)));
        if (registering()) button(w-119,5,66,18,selectingStock()?"取消选区":"取消登记",()->{cancelRegistration();refresh();});
        else button(w-132,5,79,18,"导入 / 导出",()->show(new TransferPage(this))).active=!active();
        hint=active()?"任务暂停 · "+task.status:db.dimension+"  ·  "+
                wh.areas.stream().filter(a->a.mode().supply()).count()+" 个货区";
    }
}

final class OtherPoints extends Page {
    OtherPoints(Screen parent) {super(parent,"其他位点");}
    @Override int maxHeight() {return 201;}
    @Override void build() {
        point(0,Mode.CUTTER,"右键切石机，登记石材切割和加工的位置。");
        point(1,Mode.ROAD,"潜行右键选择第一角，潜行左键选择第二角。赶路时优先走选区内的灵魂土，支持一格高低差。");
        point(2,null,"设置工作位、两路原料、成品出口和加工设备。启用条件可在「打包与等待」调整。");
        point(3,Mode.FOOD,"右键存放食物的容器。扫描和备货时按「补给与维护」中的设置自动进食。");
        point(4,Mode.XP,"右键存放附魔之瓶的容器。改名缺经验时每批取 5 瓶，修靴子每批用量可在「补给与维护」调整。");
        point(5,Mode.ANVIL,"右键登记铁砧，用于改名备货。铁砧损坏后会尝试用仓库现货补放。");
        hint=active()?"任务期间仅可查看":"悬停查看用途和登记方法 · 已登记位置可在登记管理中高亮";
    }
    private void point(int i,Mode mode,String tip) {
        int half=(w-20)/2,left=8+i%2*(half+4),top=33+i/2*49;
        tile(left,top,half,45,theme.tile);
        String count=mode==null?Arrays.stream(StationPage.Point.values()).filter(p->p.get(wh.station)!=null).count()+" / 10":
                mode==Mode.ROAD?wh.areas.stream().filter(a->a.mode()==mode).count()+" 段":wh.stations(mode).size()+" 处";
        var control=btn(left+4,top+4,half-8,mode==null?"合成站":mode.text,()->{
            if (mode==null) openStation(this);else register(mode);
        });
        control.active=mode==null || !active();
        control.setTooltip(Tooltip.create(Component.literal(tip)));
        label(left+8,top+29,half-16,"已登记  "+count,count.startsWith("0 ")?theme.sub:theme.accent);
    }
}

final class SettingsPage extends Page {
    boolean listening;
    SettingsPage(Screen parent) {super(parent,"AutoStock  /  设置");}
    @Override int maxHeight() {return 264;}
    @Override int titleWidth() {return w-137;}
    private void bind(InputConstants.Key key) {
        home.setKey(key);
        KeyMapping.resetMapping();
        minecraft.options.save();
        listening=false;refresh();
    }
    @Override public boolean keyPressed(KeyEvent e) {
        if (!listening) return super.keyPressed(e);
        if (e.key()==InputConstants.KEY_ESCAPE) {listening=false;refresh();}
        else bind(InputConstants.getKey(e));
        return true;
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
        if (!listening) return super.mouseClicked(e,twice);
        bind(InputConstants.Type.MOUSE.getOrCreate(e.button()));return true;
    }
    private void fastCraft(int top) {
        boolean enabled=db.cfg.fastCraft;
        tile(8,top,w-16,30,theme.tile);
        label(16,top+5,"快速合成",theme.text);
        btn(w-86,top+1,70,enabled?"§a已开启":"已关闭",()->{
            db.cfg.fastCraft=!enabled;
            try {db.settings();}
            catch (RuntimeException ex) {db.cfg.fastCraft=enabled;throw ex;}
            refresh();
        });
        label(16,top+19,w-32,enabled?"沿用其他模组补进的材料，同一配方连续合成。":"每组合成后清空合成格，再放入下一组材料。",theme.sub);
    }
    private void shortcut(int top) {
        tile(8,top,w-16,30,theme.tile);
        label(16,top+5,"打开主界面",theme.text);
        String key=home.isUnbound()?"未绑定":home.getTranslatedKeyMessage().getString();
        int keyWidth=Math.min(110,(w-90)/2);
        btn(w-69-keyWidth,top+1,keyWidth,listening?"§e请按键…":key,()->{listening=true;refresh();});
        btn(w-65,top+1,49,"清除",()->bind(InputConstants.UNKNOWN)).active=!listening && !home.isUnbound();
        var conflict=Arrays.stream(minecraft.options.keyMappings).filter(k->k!=home && !home.isUnbound() && k.same(home)).findFirst();
        String help=listening?"按键盘或鼠标键绑定 · Esc 取消":conflict.isPresent()?
                "按键冲突 · "+Component.translatable(conflict.get().getName()).getString():"点击按键修改 · 与游戏控制设置同步";
        label(16,top+19,w-32,help,listening || conflict.isPresent()?theme.gold:theme.sub);
    }
    private void automation(int top) {
        label(9,top+1,"自动化设置",theme.accent);
        int step=(w-12)/3;
        var groups=List.of(OptionsPage.Group.TRANSPORT,OptionsPage.Group.PACKING,OptionsPage.Group.MAINTENANCE);
        for (int i=0;i<groups.size();i++) {
            var group=groups.get(i);
            btn(8+i*step,top+12,step-4,group.title,()->show(new OptionsPage(this,group)))
                    .setTooltip(Tooltip.create(Component.literal(group.tip)));
        }
    }
    @Override void build() {
        button(w-119,5,66,18,"界面风格",()->show(new ThemePage(this)));
        range(6,(b-31)/32);
        int half=(w-20)/2;
        boolean edit=!active() && minecraft.level!=null;
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            int top=31+i%rows*32;
            switch (i) {
                case 0 -> fastCraft(top);
                case 1 -> shortcut(top);
                case 2 -> automation(top);
                case 3 -> {
                    var group=OptionsPage.WAREHOUSE;
                    btn(8,top+5,half,group.title,()->show(new OptionsPage(this,group)))
                            .setTooltip(Tooltip.create(Component.literal(group.tip)));
                    btn(12+half,top+5,half,"版本与更新",()->show(new UpdatePage(this)));
                }
                case 4 -> {
                    label(9,top+1,"备货规则",theme.accent);
                    btn(8,top+12,half,"合成优先级",()->show(new ChoicePage(this))).active=edit;
                    btn(12+half,top+12,half,"不合成列表",()->show(new ItemPage(this,ItemPage.Kind.NO_CRAFT))).active=edit;
                }
                case 5 -> {
                    btn(8,top+5,half,"备货阈值",()->show(new TierPage(this))).active=edit;
                    btn(12+half,top+5,half,"备货忽略物品",()->show(new ItemPage(this,ItemPage.Kind.IGNORE))).active=edit;
                }
            }
        }
        if (pages()>1) pager(8,b);
        hint=minecraft.level==null?"进入世界后可打开备货首页、修改备货规则":!edit?"任务期间不能修改备货规则":"快速合成和快捷键修改后自动保存";
    }
}

final class Confirm extends Page {
    final String message;
    final Act yes;
    Confirm(Screen parent,String text,Act yes) {super(parent,"请确认");message=text;this.yes=yes;}
    @Override int maxHeight() {return 122;}
    @Override void build() {
        label(10,46,w-20,message,theme.gold);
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
            label(10,35+13*(i%rows),s,s.contains("失败") || s.contains("冲突") || s.contains("缺 ") ? theme.gold:
                    s.startsWith("第 ") || s.contains("成功")?theme.accent:theme.text);
        }
        pager(8,b);hint="滚轮翻页 · 按 Esc 返回";
        btn(w-93,b,85,"复制全文",()->{minecraft.keyboardHandler.setClipboard(text);hint="已复制";});
    }
}

final class Records extends Page {
    final boolean scanning;
    record Row(String title,Act remove,Area area,Node point){}
    List<Row> list;
    Records(Screen p,boolean scanning) {super(p,scanning?"扫描列表":"登记管理");this.scanning=scanning;}
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent e,boolean twice) {
        if (e.button()==com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            int row=(int)e.y()-y-33;
            int i=page*rows+row/22;
            if (row>=0 && row<rows*22 && row%22<20 && i<list.size()) {
                var r=list.get(i);
                if (e.x()>=x+8 && e.x()<x+w-(scanning?99:52)) {
                    if (r.area!=null) Stockroom.highlight(r.area);
                    else Stockroom.highlight(r.point,r.title);
                    show(null);say("§e已高亮 "+Stockroom.highlightDuration()+" · "+r.title);
                    return true;
                }
            }
        }
        return super.mouseClicked(e,twice);
    }
    @Override void build() {
        list=new ArrayList<>();
        for (var a:wh.areas) if (scanning==a.mode().supply()) list.add(new Row(a.toString(),()->wh.areas.remove(a),a,null));
        if (!scanning) {
            for (var m:wh.machines) list.add(new Row("手动打包机 "+m.box()+"  →  音符盒 "+m.note(),()->wh.machines.remove(m),null,new Node(m.box(),m.note())));
            for (var mode: List.of(Mode.TABLE,Mode.CUTTER,Mode.ANVIL,Mode.FOOD,Mode.XP)) for (var p:wh.stations(mode))
                list.add(new Row(mode.text+"  "+p,()->wh.stations(mode).remove(p),null,Warehouse.node(minecraft.level,p)));
        }
        range(list.size(),(b-38)/22);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            var r=list.get(i);
            int t=33+i%rows*22;
            ScanMark mark=scanning?wh.scanMarks.get(r.area):null;
            int color=mark==null?theme.text:mark.green()?theme.success:theme.gold;
            int right=w-(scanning?99:52);
            tile(8,t,w-16,20,mark==null?(i%2==0?theme.tile:theme.dark):mark.green()?theme.successBg:theme.warningBg);
            if (mark!=null) {
                tile(8,t,3,20,color);
                label(right-41,t+6,mark.label(),color);
                draws.add((g,mx,my)->{
                    if (over(mx,my,right-45,t,44,20)) tip(g,mx,my,mark.detail());
                });
            }
            label(14,t+6,right-18-(mark==null?0:44),r.title,color);
            draws.add((g,mx,my)->{
                if (over(mx,my,8,t,right-8,20)) {
                    g.outline(x+8,y+t,right-8,20,theme.accent);
                    tip(g,mx,my,r.title,(mark==null?"":mark.detail()+" · ")+(r.area==null?"高亮点位 ":"高亮选区 ")+Stockroom.highlightDuration());
                }
            });
            if (scanning) btn(w-99,t,44,"扫描",()->start(new Scan(minecraft,db,List.of(r.area),false))).active=!active();
            btn(w-52,t,44,"删除",()->show(new Confirm(this,"删除 "+r.title,()->{
                r.remove.run();wh.prune();db.save();show(this);
            }))).active=!active();
        }
        if (total==0) label(12,43,"尚无记录，请先在首页登记"+(scanning?"供货区":""),theme.sub);
        pager(8,b);
        if (!scanning) {
            hint="点击名称或坐标高亮 · 普通和大宗货区在扫描列表中管理";
            return;
        }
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
