package com.yg.autostock;

import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.gizmos.*;
import net.minecraft.world.phys.AABB;
import static com.yg.autostock.Warehouse.*;

final class Stockroom extends Page {
    enum Sort {
        COUNT("数量"), CREATIVE("创造栏"), ID("ID");
        final String title;
        Sort(String title) {this.title=title;}
    }
    static Node mark;
    static Area region;
    private static long until;
    private static String name;
    static void clear() {mark=null;region=null;}
    static void highlight(Area area) {
        mark=null;region=area;until=System.nanoTime()+30_000_000_000L;
    }
    static void highlight(Node node,String label) {
        region=null;mark=node; name=label; until=System.nanoTime()+30_000_000_000L;
    }
    static void draw(Minecraft mc) {
        if (mark==null && region==null) return;
        if (System.nanoTime()>=until) {clear();return;}
        try (var source=mc.collectPerTickGizmos()) {
            if (region!=null) {
                var bounds=new AABB(region.a().pos()).minmax(new AABB(region.b().pos()));
                Gizmos.cuboid(bounds.inflate(.02),GizmoStyle.strokeAndFill(0xff5cffe1,3f,0x225cffe1)).setAlwaysOnTop();
                for (P p:List.of(region.a(),region.b()))
                    Gizmos.cuboid(new AABB(p.pos()).inflate(.035),GizmoStyle.strokeAndFill(0xffffde61,3f,0x45f6cd47)).setAlwaysOnTop();
                Gizmos.billboardTextOverBlock(region.mode().text+" · "+(int)bounds.getXsize()+" × "+
                        (int)bounds.getYsize()+" × "+(int)bounds.getZsize(),region.a().pos(),0,0xff86ffe9,0.025f).setAlwaysOnTop();
                return;
            }
            for (P p:mark.other()==null ? List.of(mark.p()) : List.of(mark.p(),mark.other())) {
                Gizmos.cuboid(new AABB(p.pos()).inflate(0.015),
                        GizmoStyle.strokeAndFill(0xffffde61,3.25f,0x45f6cd47)).setAlwaysOnTop();
            }
            int d=(int)Math.round(Math.sqrt(mark.dist(mc.player.position())));
            Gizmos.billboardTextOverBlock(name+"  "+d+" m",mark.p().pos(),0,0xffffed95,0.025f).setAlwaysOnTop();
        }
    }
    private final Scroller scroll=new Scroller();
    List<Shelf> entries=List.of();
    String query="";
    Mode section=Mode.NORMAL;
    boolean warningsOnly;
    int cols,visible,left;
    static final int SIDE=23,TOP=83;
    EditBox search;
    Stockroom(Screen parent) {super(parent,"仓库记录  /  物品");}
    @Override int maxHeight() {return 348;}
    @Override void build() {
        cols=Math.max(1,(w-32)/SIDE);visible=Math.max(1,(b-TOP-5)/SIDE);
        left=(w-10-cols*SIDE)/2;
        int tab=(w-22)/2;
        for (var mode:List.of(Mode.NORMAL,Mode.BULK)) {
            int start=mode==Mode.NORMAL?9:13+tab;
            String title=mode==Mode.BULK?"大宗物品":"普通物品  "+wh.stocked().filter(s->s.mode()==mode).count();
            btn(start,32,tab,title,()->{
                section=mode;scroll.offset=0;refresh();
            }).active=mode!=section;
            if (mode==section) tile(start,51,tab,2,TEAL);
        }
        search=input(9,57,w-94,query,"中文、拼音、首字母、ID 或坐标",96,s->{query=s;scroll.offset=0;filter();});
        btn(w-81,57,72,warningsOnly?"§6仅异常":"全部状态",()->{
            warningsOnly=!warningsOnly;scroll.offset=0;refresh();
        });
        btn(w-85,b,76,"扫描结果",()->show(new Readout(this,"扫描结果",String.join("\n",wh.lastScan)))).active=!wh.lastScan.isEmpty();
        btn(w-166,b,76,"扫描列表",()->show(new Records(this,true))).active=!AutoStock.active();
        for (var sort:Sort.values()) {
            int width=Math.min(51,(w-182)/3);
            int start=8+sort.ordinal()*(width+2);
            btn(start,b,width,sort.title,()->{
                db.cfg.stockSort=sort;scroll.offset=0;db.settings();refresh();
            }).active=sort!=db.cfg.stockSort;
            if (sort==db.cfg.stockSort) tile(start,b+19,width,2,TEAL);
        }
        filter();
    }
    @Override protected void setInitialFocus() {setInitialFocus(search);}
    private static boolean warning(Shelf s) {
        return s.missing() || !s.warning().isBlank();
    }
    void filter() {
        String key=query.strip().toLowerCase(Locale.ROOT);
        entries=sorted(wh,db.cfg.stockSort,section,warningsOnly,key);
        scroll.layout(x+w-15,y+TOP,visible*SIDE,Math.ceilDiv(entries.size(),cols),visible);
        hint=section==Mode.BULK?"§b蓝标 散料潜影盒   §6金标 满盒箱":"普通物品  ·  "+entries.size()+" 个货位  ·  异常 "+
                entries.stream().filter(Stockroom::warning).count();
    }
    static List<Shelf> sorted(Warehouse wh,Sort sort,Mode section,boolean warningsOnly,String key) {
        Comparator<Shelf> order=switch(sort) {
            case COUNT -> Comparator.comparingInt(Shelf::quantity).reversed();
            case CREATIVE -> Comparator.comparingInt(s->Catalog.creativeIndex(s.item()));
            case ID -> Comparator.comparing(Shelf::item);
        };
        return wh.shelves.values().stream().filter(s->s.mode()==section && !wh.excluded(s.node()))
                .filter(s->warningsOnly?warning(s):s.cases() || (s.quantity()>0 && !s.missing())).filter(s->{
                    if (key.isEmpty()) return true;
                    var e=Catalog.items.get(s.item());
                    return ((e==null?s.item():e.search())+" "+s.node().p()+" "+s.status()).contains(key);
                }).sorted(order.thenComparing(Shelf::item)).toList();
    }
    static String quantity(int n) {
        if(n<1000) return Integer.toString(n);
        if(n<10000 && n%1000>=100) return (n/1000)+"."+(n/100%10)+"k";
        return n<1000000 ? n/1000+"k" : n/1000000+"M";
    }
    int at(double mx,double my) {
        double dx=mx-x-left,dy=my-y-TOP;
        if(dx<0 || dy<0 || dx>=cols*SIDE || dy>=visible*SIDE) return -1;
        int i=(scroll.offset+(int)dy/SIDE)*cols+(int)dx/SIDE;
        return i>=entries.size()?-1:i;
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
        if (scroll.click(e)) return true;
        int i=at(e.x(),e.y());
        if(i>=0 && e.button()==InputConstants.MOUSE_BUTTON_RIGHT && !AutoStock.active()) {
            Shelf shelf=entries.get(i);
            show(new Confirm(this,"移除货位记录？ "+Catalog.label(shelf.item())+" · "+shelf.node().p(),()->{
                if (AutoStock.active()) throw new IllegalStateException("任务中不能移除货位");
                wh.shelves.remove(shelf.node().p(),shelf);
                db.save();show(this);
            }));
            return true;
        }
        if(i>=0 && e.button()==InputConstants.MOUSE_BUTTON_LEFT) {
            Shelf shelf=entries.get(i);
            String label=Catalog.label(shelf.item());
            highlight(shelf.node(),label);show(null);
            AutoStock.say("§e"+label+"  "+shelf.node().p()+" · 已高亮 30 秒");
            return true;
        }
        return super.mouseClicked(e,twice);
    }
    @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {return scroll.drag(e)||super.mouseDragged(e,dx,dy);}
    @Override public boolean mouseReleased(MouseButtonEvent e) {return scroll.release()||super.mouseReleased(e);}
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {return scroll.wheel(dy);}
    @Override void paint(GuiGraphicsExtractor g,int mx,int my) {
        scroll.paint(g);
        int hovered=at(mx,my);
        for(int i=0;i<cols*visible;i++) {
            int j=scroll.offset*cols+i;
            if (j>=entries.size()) break;
            int a=x+left+i%cols*SIDE,t=y+TOP+i/cols*SIDE;
            g.fill(a,t,a+SIDE,t+SIDE,0xff464b4f);
            g.fill(a+1,t+1,a+SIDE,t+SIDE,0xffbfc2c3);
            g.fill(a+1,t+1,a+SIDE-1,t+SIDE-1,j==hovered?0xffc7dbce:0xff787c7d);
            var shelf=entries.get(j);String id=shelf.item();
            g.item(Catalog.items.containsKey(id)?Catalog.items.get(id).icon():Catalog.stack(id),a+3,t+2);
            boolean bulk=shelf.mode()==Mode.BULK;
            if (bulk) g.fill(a+2,t+2,a+7,t+4,shelf.cases()?0xfff8cf84:0xff72ffe0);
            if (!bulk) {
                String num=quantity(shelf.quantity());
                g.text(font,num,a+22-font.width(num),t+13,WHITE);
            }
            if (warning(shelf)) {
                g.fill(a+16,t+2,a+21,t+11,0xff8a3327);
                g.text(font,"!",a+17,t+3,0xffffdfaa);
            }
            if (j==hovered) {
                String label=Catalog.label(id);
                String state=bulk?(shelf.cases()?"满盒箱":"散料潜影盒"):"普通 · "+shelf.quantity()+" 件";
                if (warning(shelf)) state+=" · "+shelf.status();
                tip(g,mx,my,label,"§7"+id,"§b"+state,"§e"+shelf.node().p(),
                        AutoStock.active()?"左键高亮容器":"左键高亮容器 · 右键移除记录");
            }
        }
        if (entries.isEmpty()) g.centeredText(font,"暂无匹配的货位",x+w/2,y+TOP+20,SUB);
    }
}
