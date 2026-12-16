package com.yg.autostock;

import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import static com.yg.autostock.Rules.*;

final class TierPage extends Page {
    static final class Edit {
        String floor,extra;
        Unit in,out;
        Edit(Tier t) {floor=""+t.limit();extra=""+t.plus();in=t.in();out=t.out();}
        Tier tier() {return new Tier(number(floor,true),in,number(extra,true),out);}
    }
    List<Edit> edits=new ArrayList<>();
    String preview="minecraft:cobblestone", demand="1729", seconds;
    TierPage(Screen parent) {
        super(parent,"备货阈值  /  大宗补盒");
        for (var t:db.cfg.tiers) edits.add(new Edit(t));
        seconds=java.math.BigDecimal.valueOf(db.cfg.refillMillis,3).stripTrailingZeros().toPlainString();
    }
    List<Tier> tiers() {return edits.stream().map(Edit::tier).toList();}
    private void save() {
        var list=tiers();
        var sizes=new HashSet<Integer>(List.of(16,64));
        Catalog.items.values().forEach(e->sizes.add(e.icon().getMaxStackSize()));
        for (int size:sizes) validate(list,size);
        int ms;
        try {ms=new java.math.BigDecimal(seconds.strip()).movePointRight(3).intValueExact();}
        catch (RuntimeException e) {throw new IllegalArgumentException("补盒时间请填秒数，如 3 或 2.5");}
        if (ms<100 || ms>600000) throw new IllegalArgumentException("补盒时间请设在 0.1 到 600 秒之间");
        db.cfg.refillMillis=ms;db.cfg.tiers=new ArrayList<>(list);db.settings();
        AutoStock.lastTicket=null;
        onClose();
    }
    @Override void build() {
        int q=(w-123)/2;
        label(12,35,"需求严格超过",SUB);label(50+q,35,"追加数量",SUB);
        range(edits.size(),(b-127)/22);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            Edit e=edits.get(i);
            int t=50+i%rows*22;
            input(10,t,q,e.floor,"阈值",10,v->e.floor=v);
            btn(q+13,t,32,e.in.text,()->{e.in=e.in.next();refresh();});
            input(q+50,t,q,e.extra,"追加",10,v->e.extra=v);
            btn(2*q+53,t,32,e.out.text,()->{e.out=e.out.next();refresh();});
            btn(w-30,t,21,"×",()->{edits.remove(e);refresh();});
        }
        label(11,b-77,w-18,"其余数量不追加 · 只取最高命中档 · 不可堆叠免追加",SUB);
        btn(9,b-62,88,Catalog.label(preview),()->show(new ItemPage(this,ItemPage.Kind.PICK)));
        input(102,b-62,66,demand,"预览数量",10,v->demand=v);
        label(176,b-57,"补盒等待",SUB);
        input(227,b-62,w-254,seconds,"秒",8,v->seconds=v);
        label(w-22,b-57,"秒",SUB);
        tile(9,b-38,w-18,30,TILE);
        pager(8,b);
        btn(101,b,57,"新增档",()->{edits.add(new Edit(new Tier(3,Unit.BOX,2,Unit.STACK)));page=(edits.size()-1)/rows;refresh();});
        btn(161,b,70,"恢复默认",()->{edits.clear();defaults().forEach(t->edits.add(new Edit(t)));seconds="3";refresh();});
        btn(w-68,b,60,"保存",this::save);
        hint="点单位在个、组、盒之间切换 · 1 盒 = 27 组";
    }
    @Override void paint(GuiGraphicsExtractor g,int mx,int my) {
        try {
            var line=calculate(number(demand,true),Catalog.size(preview),tiers());
            g.text(font,fit("命中 "+line.tier()+" · 每组 "+Catalog.size(preview),w-30),x+14,y+b-34,SUB);
            g.text(font,fit("追加 "+line.extra()+" · 共备 "+line.target()+" 个",w-30),x+14,y+b-21,TEAL);
        } catch (IllegalArgumentException e) {g.text(font,fit(e.getMessage(),w-29),x+14,y+b-27,RED);}
    }
}
