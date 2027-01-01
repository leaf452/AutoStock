package com.yg.autostock;

import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import static com.yg.autostock.Choices.Category;

final class ChoicePage extends Page {
    final Map<String,Choices.Entry> all;
    private final Scroller scroll=new Scroller();
    private final List<Choices.Entry> ordered;
    List<Choices.Entry> results=List.of();
    private Category category=Category.ALL;
    private String query="";
    EditBox search;
    static final int ROW=23,TOP=94;
    ChoicePage(Screen parent) {
        super(parent,"合成优先级  /  多解配方");
        all=Choices.list(AutoStock.recipes().recipes);
        ordered=all.values().stream().sorted(Choices.ORDER).toList();
    }
    @Override void build() {
        search=input(9,33,w-105,query,"成品或原料 · 中文、拼音、首字母或 ID",100,s->{query=s;scroll.offset=0;filter();});
        btn(w-92,33,83,"恢复全部默认",()->show(new Confirm(this,"重置所有自定义选材？",()->{
            db.cfg.choices.clear();db.settings();show(this);
        })));
        var tabs=Category.values();
        int left=9;
        int extra=(w-18-2*(tabs.length-1)-Arrays.stream(tabs).mapToInt(t->font.width(t.title)).sum())/tabs.length;
        for (var tab:tabs) {
            int wide=tab==Category.OTHER?w-9-left:font.width(tab.title)+extra;
            button(left,55,wide,18,tab.title,()->{
                category=tab;scroll.offset=0;refresh();
            }).active=tab!=category;
            if (tab==category) tile(left,73,wide,2,theme.accent);
            left+=wide+2;
        }
        int split=(w-126)/2;
        label(12,80,"成品",theme.sub);label(split+15,80,"首选原料",theme.sub);label(w-114,80,"合成方式",theme.sub);
        filter();
    }
    private boolean match(String id,String key) {
        if (id.indexOf('+')>=0) return Arrays.stream(id.split("[+]")).anyMatch(part->match(part,key));
        var e=Catalog.items.get(id);
        return (e==null?id:e.search()).contains(key);
    }
    private void filter() {
        String key=query.toLowerCase(Locale.ROOT).strip().replace("潜隐盒","潜影盒");
        results=ordered.stream().filter(e->category==Category.ALL || e.category()==category)
                .filter(e->e.title().contains(key) || e.family.equals("tuff") && "泥灰岩制品".startsWith(key) ||
                        e.family.equals("copper") && "未涂蜡铜制品".startsWith(key) ||
                        e.members.stream().anyMatch(id->match(id,key)) ||
                        e instanceof MaterialGroup group && group.products.stream().flatMap(p->p.options.stream()).anyMatch(id->match(id,key)) ||
                        e.options.stream().anyMatch(id->match(id,key)))
                .toList();
        int count=Math.max(1,(h-20-TOP)/ROW);
        scroll.layout(x+w-15,y+TOP,count*ROW,results.size(),count);
        updateCount();
    }
    private void updateCount() {
        hint=category.title+"  ·  "+results.size()+" 项  ·  已自定义 "+results.stream().filter(e->e.custom(db.cfg.choices)).count()+" 项";
    }
    @Override protected void setInitialFocus() {setInitialFocus(search);}
    private void edit(Choices.Entry e) {
        show(new RoutePage(this,e));
    }
    private int at(double mx,double my) {
        if (mx<x+8 || mx>=x+w-19 || my<y+TOP || my>=y+TOP+scroll.h) return -1;
        int i=scroll.offset+((int)my-y-TOP)/ROW;
        return i>=results.size()?-1:i;
    }
    @Override public boolean mouseClicked(MouseButtonEvent ev,boolean twice) {
        if (scroll.click(ev)) return true;
        int hit=at(ev.x(),ev.y());
        if (hit>=0 && ev.button()==InputConstants.MOUSE_BUTTON_LEFT) {
            var e=results.get(hit);
            safe(()-> {
                if (ev.x()<x+w-58) {edit(e);return;}
                e.reset(db.cfg.choices);
                db.settings();
                updateCount();
            });
            return true;
        }
        return super.mouseClicked(ev,twice);
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {return scroll.wheel(dy);}
    @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {return scroll.drag(e)||super.mouseDragged(e,dx,dy);}
    @Override public boolean mouseReleased(MouseButtonEvent e) {return scroll.release()||super.mouseReleased(e);}
    @Override void paint(GuiGraphicsExtractor g,int mx,int my) {
        scroll.paint(g,theme);
        int split=(w-126)/2,hover=at(mx,my);
        if(results.isEmpty()) g.text(font,"没有匹配的多解配方",x+12,y+TOP+8,theme.sub);
        for(int i=scroll.offset;i<Math.min(results.size(),scroll.offset+scroll.visible);i++) {
            var e=results.get(i);var pref=e.shared(db.cfg.choices);
            int top=y+TOP+(i-scroll.offset)*ROW;
            g.fill(x+8,top,x+w-19,top+ROW-1,i==hover?theme.hover:i%2==0?theme.tile:theme.dark);
            g.item(Catalog.stack(e.id),x+10,top+3);
            g.text(font,fit(e.title(),split-24),x+30,top+7,theme.text);
            g.text(font,"›",x+split+6,top+7,theme.sub);
            String material=pref!=null?pref.item():e instanceof MaterialGroup group?group.commonMaterial(db.cfg.choices):null;
            boolean off=material!=null && material.isEmpty();
            if (off) g.text(font,"仅取现货",x+split+14,top+7,theme.red);
            else if (material!=null) {
                g.item(Catalog.stack(Choices.iconId(material)),x+split+14,top+3);
                g.text(font,fit(e.label(material),split-25),x+split+33,top+7,theme.accent);
            } else g.text(font,e instanceof MaterialGroup?"分项设置":"分色设置",x+split+14,top+7,theme.gold);
            String status=off?"不合成":pref==null?"分项设置":
                    pref.blocked().isEmpty()?"自动替换":"禁用 "+pref.blocked().size();
            g.fill(x+w-117,top+2,x+w-61,top+20,off?theme.errorBg:pref==null?theme.warningBg:theme.successBg);
            g.centeredText(font,status,x+w-89,top+7,theme.text);
            boolean custom=e.custom(db.cfg.choices);
            g.centeredText(font,custom?"重置":"默认",x+w-39,top+7,custom?theme.gold:theme.sub);
            if (i==hover) tip(g,mx,my,(e.grouped()?"":e.category().title+" · ")+e.title()+" · "+e.options.size()+" 种候选",
                    (off?"§c仅取现货":pref==null?"§6分别设置":"§b"+e.label(pref.item()))+"  §7"+
                            (e instanceof MaterialGroup?e.members.size()+" 种制品":"默认 "+e.label(e.preferred)),
                    mx<x+w-58?"调整合成顺序":"恢复默认");
        }
    }
}
