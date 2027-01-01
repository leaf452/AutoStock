package com.yg.autostock;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class OptionsPage extends Page {
    private sealed interface Option permits Toggle,Amount {}

    private record Toggle(String name,String tip,Predicate<Data.Config> read,BiConsumer<Data.Config,Boolean> write)
            implements Option {}

    private record Amount(String name,String tip,String unit,int min,int max,int perUnit,
                          ToIntFunction<Data.Config> read,ObjIntConsumer<Data.Config> write) implements Option {
        String format(int value) {
            return BigDecimal.valueOf(value).divide(BigDecimal.valueOf(perUnit)).stripTrailingZeros().toPlainString();
        }
        int parse(String text) {
            int value;
            try {
                String s=text.strip();
                if (!s.matches(perUnit==1?"[0-9]+":"(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)"))
                    throw new NumberFormatException();
                value=new BigDecimal(s).multiply(BigDecimal.valueOf(perUnit)).intValueExact();
            } catch (NumberFormatException | ArithmeticException ex) {
                String detail=perUnit==1?"请填写整数":"请填写秒数，最小单位 "+format(1)+" 秒";
                throw new IllegalArgumentException(name+" · "+detail);
            }
            if (value<min || value>max) throw new IllegalArgumentException(name+" · "+bounds());
            return value;
        }
        String bounds() {return "范围 "+format(min)+"–"+format(max)+" "+unit;}
    }

    enum Group {
        TRANSPORT("取货与行走","取货路线、挖盒工具、灵魂土道路、背包清理和位置高亮。",
                List.of(
                        new Toggle("顺路取货","按当前坐标、货位和下一处工作点安排顺序，减少折返。关闭后按清单走，同批原料就近取。",
                                c->c.smartRoute,(c,v)->c.smartRoute=v),
                        new Toggle("用镐挖盒","回收普通区借出的原料盒时选最快的自带镐，用完归位。无合适镐时空手挖。",
                                c->c.usePickaxe,(c,v)->c.usePickaxe=v),
                        new Toggle("灵魂土道路","赶路优先走已登记且通畅的灵魂土道路。关闭后使用普通寻路。",
                                c->c.soulRoad,(c,v)->c.soulRoad=v),
                        new Toggle("杂物入库","把途中捡到的杂物转存到储存区。关闭后留在背包，仍不算作订单物品。",
                                c->c.storeDrops,(c,v)->c.storeDrops=v),
                        new Amount("镐保留耐久","剩余耐久小于或等于这个值时，跳过该镐。","点",1,1000,1,
                                c->c.pickaxeReserve,(c,v)->c.pickaxeReserve=v),
                        new Amount("点击高亮时长","点击货位、登记位置或合成站点位后保留高亮的时长。","秒",1,600,1,
                                c->c.highlightSeconds,(c,v)->c.highlightSeconds=v),
                        new Toggle("冰块替换水桶","普通投影每缺一个水桶就取一块普通冰。投影容器、指定订单和合成原料不变。",
                                c->c.iceForWater,(c,v)->c.iceForWater=v))),
        PACKING("打包与等待","智能装盒、合成站门槛以及大宗供货和机器等待时间。",
                List.of(
                        new Toggle("打包机暂存","能让下一批做得更多时，先将本单已备好的货放进打包机。关闭后仍会正常装盒交付。",
                                c->c.autoPack,(c,v)->c.autoPack=v),
                        new Toggle("大单使用合成站","超过下方门槛时，允许使用整盒投料。关闭后仍可使用站内工作台、切石机和打包位。",
                                c->c.useStation,(c,v)->c.useStation=v),
                        new Amount("合成站门槛","单种成品预计制作的盒数严格超过此值时，才自动使用合成站。","盒",0,1000,1,
                                c->c.stationBoxes,(c,v)->c.stationBoxes=v),
                        new Amount("大宗补盒等待","大宗潜影盒或满盒箱取空后，等新货的最长时间。","秒",100,600000,1000,
                                c->c.refillMillis,(c,v)->c.refillMillis=v),
                        new Amount("合成站机器等待","等待合成站换原料盒、补空盒或送出成品的最长时间。","秒",20,12000,20,
                                c->c.stationWaitTicks,(c,v)->c.stationWaitTicks=v),
                        new Amount("打包机补空盒等待","等待手动打包机补充空盒的时长。","秒",20,12000,20,
                                c->c.machineWaitTicks,(c,v)->c.machineWaitTicks=v),
                        new Amount("成品捡盒等待","机器出货后，用来拾取成品盒的等待时长。","秒",20,12000,20,
                                c->c.pickupTicks,(c,v)->c.pickupTicks=v))),
        MAINTENANCE("补给与维护","自动进食和灵魂疾行靴子的修理设置。",
                List.of(
                        new Toggle("自动进食","饱食度达到进食条件时，按下方设置自动补充饱食度。",
                                c->c.autoEat,(c,v)->c.autoEat=v),
                        new Toggle("背包优先进食","先吃背包里自带的普通食物。没有合适食物时再前往已登记的食物点。",
                                c->c.eatFromBag,(c,v)->c.eatFromBag=v),
                        new Toggle("自动修靴子","低耐久灵魂疾行靴使用附魔之瓶修理。没有经验修补、缺瓶或耐久不涨时脱下存入储存区。",
                                c->c.autoRepair,(c,v)->c.autoRepair=v),
                        new Amount("进食触发值","饱食度小于或等于此值时开始进食。满值为 20，界面上每格对应 2 点。","点",1,19,1,
                                c->c.eatAt,(c,v)->c.eatAt=v),
                        new Amount("修理触发耐久","靴子的剩余耐久降到此百分比时触发修理。","%",1,98,1,
                                c->c.repairAt,(c,v)->c.repairAt=v),
                        new Amount("修理目标耐久","修到此剩余耐久百分比后结束，必须高于修理触发耐久。","%",2,100,1,
                                c->c.repairTo,(c,v)->c.repairTo=v),
                        new Amount("修理每批用量","修靴子时每批取用的附魔之瓶数量。","瓶",1,64,1,
                                c->c.repairBatch,(c,v)->c.repairBatch=v)));

        final String title,tip;
        private final Section section;

        Group(String title,String tip,List<Option> options) {
            this.title=title;this.tip=tip;section=new Section(title,tip,options);
        }
    }

    static final Section WAREHOUSE=new Section("仓库与扫描","设置扫描方式和普通区混合存储。任务期间仅可查看。",
            List.of(
                    new Toggle("Servux 远程查询","扫描普通和大宗货区，备货时复查相关普通箱。需要投影模组开启实体数据同步和服务器支持 Servux。查询失败时走过去开箱，取货仍按实际库存。",
                            c->c.servuxQuery,(c,v)->c.servuxQuery=v),
                    new Toggle("允许普通物品混放","允许一箱多物、一物多箱和盒内混装。开启后重扫普通货区。优先大宗散料，断供后就近从普通箱补足。",
                            c->c.mixedStorage,(c,v)->c.mixedStorage=v)));

    static final class Section {
        final String title,tip;
        private final List<Option> options;
        private final List<Toggle> toggles;
        private final List<Amount> amounts;

        private Section(String title,String tip,List<Option> options) {
            this.title=title;this.tip=tip;this.options=options;
            toggles=options.stream().filter(Toggle.class::isInstance).map(Toggle.class::cast).toList();
            amounts=options.stream().filter(Amount.class::isInstance).map(Amount.class::cast).toList();
        }

        void copy(Data.Config src,Data.Config dst) {
            for (var item:toggles) item.write.accept(dst,item.read.test(src));
            for (var item:amounts) item.write.accept(dst,item.read.applyAsInt(src));
        }
    }

    private final Section group;
    private final Map<Toggle,Boolean> switches=new LinkedHashMap<>();
    private final Map<Amount,String> values=new LinkedHashMap<>();

    OptionsPage(Screen parent,Group group) {this(parent,group.section);}

    OptionsPage(Screen parent,Section group) {
        super(parent,"自动化设置  /  "+group.title);
        this.group=group;
        loadDraft(db.cfg);
    }

    private void loadDraft(Data.Config source) {
        for (var item:group.toggles) switches.put(item,item.read.test(source));
        for (var item:group.amounts) values.put(item,item.format(item.read.applyAsInt(source)));
    }

    private Data.Config checkedDraft() {
        var draft=new Data.Config();
        for (var item:group.toggles) item.write.accept(draft,switches.get(item));
        for (var item:group.amounts) item.write.accept(draft,item.parse(values.get(item)));
        draft.validateOptions();
        return draft;
    }

    private void updateWarning() {
        warning="";
        try {checkedDraft();}
        catch (IllegalArgumentException ex) {warning=ex.getMessage();}
    }

    private void save() {
        if (locked()) throw new IllegalStateException("任务期间不能更改仓库与扫描设置");
        var draft=checkedDraft();
        var previous=new Data.Config();
        group.copy(db.cfg,previous);
        group.copy(draft,db.cfg);
        try {
            db.cfg.validateOptions();
            db.settings();
        } catch (RuntimeException ex) {
            group.copy(previous,db.cfg);
            throw ex;
        }
        onClose();
    }

    private boolean locked() {return group==WAREHOUSE && AutoStock.active();}

    @Override int maxHeight() {return 230;}

    @Override void build() {
        range(group.options.size(),(b-32)/22);
        int end=Math.min(total,(page+1)*rows);
        for (int i=page*rows;i<end;i++) {
            int t=32+i%rows*22;
            tile(8,t,w-16,20,theme.tile);
            var option=group.options.get(i);
            if (option instanceof Toggle item) {
                boolean selected=switches.get(item);
                label(15,t+6,item.name,theme.text);
                var control=btn(w-90,t,79,selected?"§a已开启":"已关闭",()->{
                    switches.put(item,!selected);
                    refresh();
                });
                control.setTooltip(Tooltip.create(Component.literal(item.tip)));
                control.active=!locked();
                rowTip(t,item.tip);
            } else if (option instanceof Amount item) {
                label(15,t+6,item.name,theme.text);
                input(w-114,t+1,68,values.get(item),item.name,16,v->{
                    values.put(item,v);
                    updateWarning();
                }).setTooltip(Tooltip.create(Component.literal(item.tip+" "+item.bounds())));
                label(w-39,t+6,item.unit,theme.sub);
                rowTip(t,item.tip+" "+item.bounds());
            }
        }
        if (group==WAREHOUSE && b>112) {
            boolean connected=minecraft.level!=null && new ServuxQuery(minecraft.level).available();
            label(13,87,w-26,minecraft.level==null?"进入世界后检测 Servux 连接":
                    connected?"Servux 已连接 · 服务器未返回库存时会自动开箱":"Servux 未连接 · 将沿用开箱查询",connected?theme.accent:theme.sub);
            label(13,102,w-26,"开启混放后请扫描普通货区，重新配对箱内物品。",theme.sub);
        }
        if (pages()>1) pager(8,b);
        var reset=btn(w-152,b,73,"恢复默认",()->{
            loadDraft(new Data.Config());
            refresh();
        });
        reset.setTooltip(Tooltip.create(Component.literal("恢复本组的默认值，点击保存后生效。")));
        reset.active=!locked();
        btn(w-74,b,66,"保存",this::save).active=!locked();
        hint=locked()?"任务期间仅可查看":"悬停查看说明 · 点击保存后生效";
        updateWarning();
    }

    private void rowTip(int t,String message) {
        var lines=new ArrayList<String>();
        String remaining=message;
        while (!remaining.isEmpty()) {
            String line=font.plainSubstrByWidth(remaining,Math.min(250,w-20));
            if (line.isEmpty()) break;
            lines.add(line);
            remaining=remaining.substring(line.length()).stripLeading();
        }
        String[] tooltip=lines.toArray(String[]::new);
        draws.add((g,mx,my)->{
            if (over(mx,my,8,t,w-123,20)) tip(g,mx,my,tooltip);
        });
    }
}
