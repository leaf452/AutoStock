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
    private static int highlightSeconds() {return Math.clamp(AutoStock.db.cfg.highlightSeconds,1,600);}
    static String highlightDuration() {return highlightSeconds()+" 秒";}
    static void highlight(Area area) {
        mark=null;region=area;until=System.nanoTime()+highlightSeconds()*1_000_000_000L;
    }
    static void highlight(Node node,String label) {
        region=null;mark=node; name=label; until=System.nanoTime()+highlightSeconds()*1_000_000_000L;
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
    private List<Row> records=List.of();
    private record Row(Shelf summary,List<Shelf> locations) {}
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
            if (mode==section) tile(start,51,tab,2,theme.accent);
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
            if (sort==db.cfg.stockSort) tile(start,b+19,width,2,theme.accent);
        }
        filter();
    }
    @Override protected void setInitialFocus() {setInitialFocus(search);}
    private static boolean warning(Shelf s) {
        return s.missing() || !s.warning().isBlank();
    }
    void filter() {
        String key=query.strip().toLowerCase(Locale.ROOT);
        records=rows(wh,db.cfg.stockSort,section,warningsOnly,key,db.cfg.mixedStorage);
        entries=records.stream().map(Row::summary).toList();
        scroll.layout(x+w-15,y+TOP,visible*SIDE,Math.ceilDiv(entries.size(),cols),visible);
        long locations=records.stream().flatMap(r->r.locations().stream()).map(Shelf::node).distinct().count();
        long anomalies=entries.stream().filter(Stockroom::warning).count();
        hint=section==Mode.BULK?"§b蓝标 散料潜影盒   §6金标 满盒箱":"普通物品  ·  "+entries.size()+" 种  ·  "+locations+
                " 个货位  ·  异常 "+anomalies+(db.cfg.mixedStorage?"":"  ·  混放已关闭");
    }
    static List<Shelf> sorted(Warehouse wh,Sort sort,Mode section,boolean warningsOnly,String key) {
        return rows(wh,sort,section,warningsOnly,key,false).stream().map(Row::summary).toList();
    }
    private static List<Row> rows(Warehouse wh,Sort sort,Mode section,boolean warningsOnly,String key,boolean mixed) {
        Comparator<Shelf> order=switch(sort) {
            case COUNT -> Comparator.comparingInt(Shelf::quantity).reversed();
            case CREATIVE -> Comparator.comparingInt(s->Catalog.creativeIndex(s.item()));
            case ID -> Comparator.comparing(Shelf::item);
        };
        List<Row> rows=new ArrayList<>();
        if (section==Mode.NORMAL) {
            for (var sources:wh.sources().values()) {
                List<Shelf> locations=sources.stream().filter(s->s.mode()==Mode.NORMAL).toList();
                if (locations.isEmpty()) continue;
                Shelf first=locations.getFirst();
                boolean conflict=locations.stream().anyMatch(s->!wh.allowed(s,mixed));
                boolean problem=locations.stream().anyMatch(Stockroom::warning);
                long count=locations.stream().filter(s->!s.missing()).mapToLong(Shelf::quantity).sum();
                if (warningsOnly ? !conflict && !problem : count<=0 && !conflict) continue;
                String message=conflict?"混放已关闭，货位冲突":problem?"部分货位异常":"";
                Shelf summary=new Shelf(first.node(),Mode.NORMAL,first.item(),(int)Math.min(Integer.MAX_VALUE,count),
                        locations.stream().allMatch(Shelf::missing),message,false);
                if (matches(key,summary,locations)) rows.add(new Row(summary,locations));
            }
        } else {
            for (Shelf shelf:wh.shelves.values()) {
                if (shelf.mode()!=section || wh.excluded(shelf.node())) continue;
                if (warningsOnly ? !warning(shelf) : !shelf.cases() && (shelf.quantity()<=0 || shelf.missing())) continue;
                var locations=List.of(shelf);
                if (matches(key,shelf,locations)) rows.add(new Row(shelf,locations));
            }
        }
        rows.sort(Comparator.comparing(Row::summary,order.thenComparing(Shelf::item)));
        return rows;
    }
    private static boolean matches(String key,Shelf summary,List<Shelf> locations) {
        if (key.isEmpty()) return true;
        var item=Catalog.items.get(summary.item());
        if (((item==null?summary.item():item.search())+" "+summary.item()+" "+summary.status()).contains(key)) return true;
        return locations.stream().anyMatch(s->(coordinates(s.node())+" "+s.status()).contains(key));
    }
    private static String coordinates(Node node) {
        return node.p()+(node.other()==null?"":" / "+node.other());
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
        if(i>=0 && e.button()==InputConstants.MOUSE_BUTTON_RIGHT) {
            Row row=records.get(i);
            if (row.locations().size()>1) {
                show(new Locations(this,row.summary().item()));
                return true;
            }
            if (!AutoStock.active()) {
                confirmRemoval(this,row.locations().getFirst());
                return true;
            }
        }
        if(i>=0 && e.button()==InputConstants.MOUSE_BUTTON_LEFT) {
            List<Shelf> locations=records.get(i).locations();
            var player=minecraft.player;
            Shelf nearest=player==null?locations.getFirst():locations.stream().min(
                    Comparator.<Shelf,Boolean>comparing(s->s.missing() || s.quantity()<=0)
                            .thenComparingDouble(s->s.node().dist(player.position()))).orElseThrow();
            showLocation(nearest);
            return true;
        }
        return super.mouseClicked(e,twice);
    }
    private void showLocation(Shelf shelf) {
        String label=Catalog.label(shelf.item());
        highlight(shelf.node(),label);show(null);
        AutoStock.say("§e"+label+"  "+shelf.node().p()+" · 已高亮 "+highlightDuration());
    }
    private void confirmRemoval(Page back,Shelf shelf) {
        show(new Confirm(back,"移除货位记录？ "+Catalog.label(shelf.item())+" · "+shelf.node().p(),()->{
            if (AutoStock.active()) throw new IllegalStateException("任务中不能移除货位");
            wh.forget(shelf.node(),shelf.item());
            db.save();show(back);
        }));
    }
    private String locationState(Shelf shelf) {
        String state=shelf.quantity()+" 件";
        if (warning(shelf)) state+=" · "+shelf.status();
        var physical=wh.shelves.get(shelf.node().p());
        if (physical!=null && !wh.allowed(shelf,db.cfg.mixedStorage)) {
            boolean mixed=physical.additional()!=null;
            boolean multiple=wh.candidates(shelf.item()).size()>1;
            state+=" · "+(mixed && multiple?"箱内混放、同物多处":mixed?"箱内混放":"同物多处")+"，取料跳过";
        }
        return state;
    }

    private final class Locations extends Page {
        private final String id;

        Locations(Screen parent,String id) {super(parent,"普通物品货位  /  "+Catalog.label(id));this.id=id;}

        @Override void build() {
            List<Shelf> locations=wh.normalSources(id);
            range(locations.size(),(b-44)/24);
            label(10,33,w-20,locations.size()+" 个货位  ·  "+id,theme.sub);
            for (int i=0;i<rows && page*rows+i<total;i++) {
                Shelf shelf=locations.get(page*rows+i);
                int top=47+i*24;
                label(10,top+5,w-120,coordinates(shelf.node())+"   "+locationState(shelf),
                        warning(shelf) || !wh.allowed(shelf,db.cfg.mixedStorage)?theme.gold:theme.text);
                btn(w-105,top,46,"高亮",()->showLocation(shelf));
                btn(w-55,top,46,"移除",()->confirmRemoval(this,shelf)).active=!AutoStock.active();
            }
            if (total==0) label(10,51,"没有剩余货位",theme.sub);
            if (pages()>1) pager(w-97,b);
        }
    }
    @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {return scroll.drag(e)||super.mouseDragged(e,dx,dy);}
    @Override public boolean mouseReleased(MouseButtonEvent e) {return scroll.release()||super.mouseReleased(e);}
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {return scroll.wheel(dy);}
    @Override void paint(GuiGraphicsExtractor g,int mx,int my) {
        scroll.paint(g,theme);
        int hovered=at(mx,my);
        for(int i=0;i<cols*visible;i++) {
            int j=scroll.offset*cols+i;
            if (j>=entries.size()) break;
            int a=x+left+i%cols*SIDE,t=y+TOP+i/cols*SIDE;
            g.fill(a,t,a+SIDE,t+SIDE,theme.dark);
            g.fill(a+1,t+1,a+SIDE,t+SIDE,theme.border);
            g.fill(a+1,t+1,a+SIDE-1,t+SIDE-1,j==hovered?theme.hover:theme.tile);
            var row=records.get(j);var shelf=row.summary();String id=shelf.item();
            g.item(Catalog.items.containsKey(id)?Catalog.items.get(id).icon():Catalog.stack(id),a+3,t+2);
            boolean bulk=shelf.mode()==Mode.BULK;
            if (bulk) g.fill(a+2,t+2,a+7,t+4,shelf.cases()?0xfff8cf84:0xff72c9ff);
            if (!bulk) {
                String num=quantity(shelf.quantity());
                g.text(font,num,a+22-font.width(num),t+13,theme.text);
                if (row.locations().size()>1) g.text(font,quantity(row.locations().size()),a+1,t+2,theme.accent);
            }
            if (warning(shelf)) {
                g.fill(a+16,t+2,a+21,t+11,theme.errorBg);
                g.text(font,"!",a+17,t+3,theme.red);
            }
            if (j==hovered) {
                String label=Catalog.label(id);
                String state=bulk?(shelf.cases()?"满盒箱":"散料潜影盒"):"普通 · "+shelf.quantity()+" 件 · "+row.locations().size()+" 个货位";
                if (warning(shelf)) state+=" · "+shelf.status();
                List<String> tipLines=new ArrayList<>(List.of(label,"§7"+id,"§b"+state));
                for (Shelf location:row.locations().stream().limit(5).toList()) {
                    String text="§e"+coordinates(location.node());
                    tipLines.add(bulk?text:text+" · "+locationState(location));
                }
                if (row.locations().size()>5) tipLines.add("§7另有 "+(row.locations().size()-5)+" 个货位");
                tipLines.add((bulk?"左键高亮 ":"左键高亮最近有货位置 ")+highlightDuration()+
                        (row.locations().size()>1?" · 右键查看货位":AutoStock.active()?"":" · 右键移除记录"));
                tip(g,mx,my,tipLines.toArray(String[]::new));
            }
        }
        if (entries.isEmpty()) g.centeredText(font,"暂无匹配的货位",x+w/2,y+TOP+20,theme.sub);
    }
}
