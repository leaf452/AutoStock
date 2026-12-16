package com.yg.autostock;

import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import static com.yg.autostock.Rules.*;

final class ItemPage extends Page {
    enum Kind {
        CUSTOM("下单"), IGNORE("备货忽略物品"), NO_CRAFT("不合成列表"), PICK("选择预览物品");
        final String title;
        Kind(String title){this.title=title;}
    }
    final Kind kind;
    int split,cols,iconRows,gridPage;
    String query="";
    EditBox search;
    List<Catalog.Entry> pool=List.of(), filtered=List.of();
    Button prev,next;
    final Map<String,String> edits=new LinkedHashMap<>();
    ItemPage(Screen parent,Kind kind) {
        super(parent,kind.title);this.kind=kind;
        db.cfg.custom.forEach((id,v)->edits.put(id,v.toString()));
    }
    void save() {
        if (kind==Kind.CUSTOM) {
            Map<String,Integer> copy=new LinkedHashMap<>();
            edits.forEach((id,s)->copy.put(id,number(s,false)));
            db.cfg.custom=copy;
        }
        db.settings();
    }
    @Override public void onClose() {
        safe(()-> {save(); super.onClose();});
    }
    @Override void build() {
        split=w/2;
        cols=Math.max(1,(w-split-15)/22);iconRows=Math.max(1,(b-62)/22);
        tile(7,32,split-11,b-35,TILE);
        tile(split+1,32,w-split-8,b-35,DARK);
        List<String> keys=switch(kind) {
            case CUSTOM -> new ArrayList<>(edits.keySet());
            case IGNORE -> new ArrayList<>(db.cfg.ignore);
            case NO_CRAFT -> new ArrayList<>(db.cfg.noCraft);
            case PICK -> new ArrayList<>();
        };
        String heading=switch(kind) {
            case CUSTOM -> "成品 × 数量"; case IGNORE -> "已忽略 · 点右侧添加";
            case NO_CRAFT -> "仅取现货 · "+keys.size()+" 种";
            case PICK -> "选择物品预览阈值";
        };
        label(12,39,split-21,heading,TEAL);
        range(keys.size(),(b-58)/22);
        if (keys.isEmpty()) label(12,64,split-20,kind==Kind.PICK?"在右侧搜索并点击物品":"暂无条目",SUB);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            String id=keys.get(i);
            int t=55+22*(i%rows);
            icon(11,t+1,id);
            if (kind==Kind.CUSTOM) {
                label(31,t+5,split-116,Catalog.label(id),WHITE);
                input(split-80,t,49,edits.get(id),"数量",10,s->edits.put(id,s));
            } else label(31,t+5,split-65,Catalog.label(id),WHITE);
            btn(split-28,t,19,"×",()->{
                if (kind==Kind.CUSTOM) edits.remove(id);
                else if (kind==Kind.IGNORE) db.cfg.ignore.remove(id);
                else if (kind==Kind.NO_CRAFT) db.cfg.noCraft.remove(id);
                save();refresh();
            });
        }
        if (kind!=Kind.PICK) pager(8,b);
        if (kind==Kind.CUSTOM) {
            btn(99,b,split-103,"预览",()->{
                save();
                if (edits.isEmpty()) throw new IllegalArgumentException("请先从右边添加物品");
                Preview.open(this,db.cfg.custom,Preview.CUSTOM);
            });
        } else if (kind==Kind.IGNORE) {
            btn(99,b,split-103,"默认",()->show(new Confirm(this,"恢复默认忽略所有潜影盒，清空自定义忽略项？",()->{
                db.cfg.ignore=defaultIgnore();save();show(this);
            })));
        } else if (kind==Kind.NO_CRAFT) {
            btn(99,b,split-103,"清空",()->show(new Confirm(this,"清空不合成列表，允许再次合成这些物品？",()->{
                db.cfg.noCraft.clear();save();show(this);
            }))).active=!db.cfg.noCraft.isEmpty();
        }
        search=input(split+5,35,w-split-15,query,"中文、拼音、首字母或 ID",100,s->{query=s;gridPage=0;filter();});
        prev=btn(split+4,b,21,"‹",()->change(-1));
        next=btn(w-30,b,21,"›",()->change(1));
        if (kind==Kind.CUSTOM) {
            var recipes=AutoStock.recipes().recipes;
            pool=Catalog.items.values().stream().filter(e->recipes.containsKey(e.id()) &&
                    e.icon().getItem().canFitInsideContainerItems() && !db.cfg.noCraft.contains(e.id()) &&
                    !db.cfg.ignore.contains(e.id())).toList();
        } else pool=new ArrayList<>(Catalog.items.values());
        filter();
        hint=switch(kind) {
            case CUSTOM -> "仅显示可合成或切石的成品 · 按填写数量备货";
            case IGNORE -> "仅过滤备货目标，配方所需原料仍可领取";
            case NO_CRAFT -> "成品和中间材料均只取现货，缺货时不合成、不切石";
            case PICK -> "搜索后点图标返回";
        };
    }
    private void filter() {
        String key=query.strip().toLowerCase(Locale.ROOT);
        filtered=pool.stream().filter(e->e.search().contains(key)).sorted(Comparator.comparingInt(e->e.rank(key))).toList();
        change(0);
    }
    private int gridPages() {return Math.max(1,Math.ceilDiv(filtered.size(),cols*iconRows));}
    private void change(int delta) {
        gridPage=Math.clamp(gridPage+delta,0,gridPages()-1);
        prev.active=gridPage>0;next.active=gridPage<gridPages()-1;
    }
    private int hover(double mx,double my) {
        int a=(int)mx-x-split-5,t=(int)my-y-59;
        if (a<0 || t<0 || a>=cols*22 || t>=iconRows*22) return -1;
        return gridPage*cols*iconRows+(t/22)*cols+a/22;
    }
    @Override protected void setInitialFocus() {if (search!=null) setInitialFocus(search);}
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        if (mx>=x+split) {change(dy>0?-1:1);return true;}
        return super.mouseScrolled(mx,my,dx,dy);
    }
    private void pick(String id) {
        switch(kind) {
            case PICK -> {((TierPage)parent).preview=id;show(parent);return;}
            case CUSTOM -> {
                int n=edits.containsKey(id)?number(edits.get(id),false):0;
                edits.put(id,Integer.toString(Math.addExact(n,1)));
                page=new ArrayList<>(edits.keySet()).indexOf(id)/rows;
            }
            case IGNORE, NO_CRAFT -> {
                Set<String> list=kind==Kind.IGNORE?db.cfg.ignore:db.cfg.noCraft;
                if (!list.add(id)) list.remove(id);
                else page=(list.size()-1)/rows;
            }
        }
        save();refresh();
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
        int hit=hover(e.x(),e.y());
        if (hit>=0 && hit<filtered.size() && e.button()==com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            safe(()->pick(filtered.get(hit).id()));return true;
        }
        return super.mouseClicked(e,twice);
    }
    @Override void paint(GuiGraphicsExtractor g,int mx,int my) {
        int hit=hover(mx,my);
        for (int i=0;i<cols*iconRows;i++) {
            int index=gridPage*cols*iconRows+i;
            if (index>=filtered.size()) break;
            var e=filtered.get(index);
            int a=x+split+5+(i%cols)*22,t=y+59+(i/cols)*22;
            boolean selected=kind==Kind.IGNORE && db.cfg.ignore.contains(e.id()) || kind==Kind.CUSTOM && edits.containsKey(e.id())
                    || kind==Kind.NO_CRAFT && db.cfg.noCraft.contains(e.id());
            g.fill(a,t,a+21,t+21,index==hit ? 0xff45776d : selected ? 0xff235f54 : TILE);
            g.item(e.icon(),a+3,t+3);
            if (index==hit) tip(g,mx,my,e.name(),"§7"+e.id());
        }
        g.centeredText(font,(gridPage+1)+" / "+gridPages(),x+(w+split)/2,y+b+6,SUB);
        if (filtered.isEmpty()) g.text(font,"没有符合条件的物品",x+split+9,y+66,SUB);
    }
}

final class Preview extends Page {
    static final String CUSTOM="自定义清单";
    final Ticket ticket;
    final String source;
    static void open(Screen parent, Map<String,Integer> map,String source) {
        var cfg=AutoStock.db.cfg;
        var requests=map.entrySet().stream().map(e->new Request(e.getKey(),e.getValue())).toList();
        var ticket=prepare(requests,Catalog::size,cfg.ignore,CUSTOM.equals(source)?List.of():cfg.tiers);
        AutoStock.lastTicket=ticket;AutoStock.lastSource=source;
        net.minecraft.client.Minecraft.getInstance().gui.setScreen(new Preview(parent,ticket,source));
    }
    Preview(Screen parent,Ticket ticket,String source) {super(parent,"备货预览  /  "+source);this.ticket=ticket;this.source=source;}
    @Override void build() {
        var ids=new ArrayList<>(ticket.lines().keySet());
        ids.addAll(ticket.ignored().keySet());
        int n=(w-12)/6;
        boolean custom=CUSTOM.equals(source);
        label(13,36,"物品",SUB);
        if (!custom) {label(3*n,36,"原始",SUB);label(4*n,36,"追加",SUB);}
        label(5*n,36,custom?"数量":"目标",TEAL);
        range(ids.size(),(b-68)/20);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            String id=ids.get(i);var line=ticket.lines().get(id);
            int t=50+(i%rows)*20;
            tile(8,t,w-16,19,i%2==0?TILE:DARK);
            boolean stockOnly=line!=null && db.cfg.noCraft.contains(id);
            icon(10,t+1,id);label(30,t+5,3*n-34,(stockOnly?"§6[仅现货] §f":"")+Catalog.label(id),line==null?SUB:WHITE);
            if (line!=null) {
                if (!custom) {
                    label(3*n,t+5,n-3,""+line.original(),WHITE);
                    label(4*n,t+5,n-3,"+"+line.extra(),GOLD);
                }
                label(5*n,t+5,n-3,""+line.target(),TEAL);
            } else {
                label(3*n,t+5,""+ticket.ignored().get(id),SUB);
                label(4*n,t+5,"已忽略",GOLD);
            }
        }
        if (total==0) label(12,56,"没有尚需准备的材料",TEAL);
        pager(8,b);
        label(102,b+5,w-201,ticket.lines().size()+" 种 · "+ticket.count()+" 件",TEAL);
        btn(w-95,b,86,"§a开始备货",()->AutoStock.start(new Fulfill(minecraft,db,ticket,source,AutoStock.recipes())))
                .active=!ticket.lines().isEmpty()&&!AutoStock.active();
        hint=ticket.lines().isEmpty()?"无有效备货目标，不启动寻路或打包":"已忽略 "+ticket.ignored().size()+" 种 · 背包原有物品不抵扣";
        if (!ticket.lines().isEmpty()) {
            List<String> missing=new ArrayList<>();
            if (wh.machines.isEmpty()) missing.add("盒子领取处");
            if (wh.areas.stream().noneMatch(a->a.mode()==Warehouse.Mode.STORE)) missing.add("备货盒子存储区");
            boolean needTable=false,needCut=false;
            var recipes=AutoStock.recipes().recipes;
            for (var e:ticket.lines().entrySet()) {
                if (db.cfg.noCraft.contains(e.getKey())) continue;
                var s=wh.byItem(e.getKey());
                if (s!=null && (s.mode()==Warehouse.Mode.BULK || s.quantity()>=e.getValue().target())) continue;
                var r=recipes.getOrDefault(e.getKey(),List.of());
                if (r.isEmpty()) continue;
                boolean table=r.stream().anyMatch(v->v.tool()==Planner.Tool.TABLE);
                boolean cut=r.stream().anyMatch(v->v.tool()==Planner.Tool.CUTTER);
                if ((table&&!wh.tables.isEmpty()) || (cut&&!wh.cutters.isEmpty())) continue;
                if (table) needTable=true;else if (cut) needCut=true;
            }
            if (needTable) missing.add("工作台");
            if (needCut) missing.add("切石机");
            if (!missing.isEmpty()) label(10,b-14,w-20,"尚未登记 · "+String.join("、",missing),GOLD);
            else if (wh.stocked().findAny().isEmpty()) label(10,b-14,w-20,"尚无库存记录 · 请先扫描供货区",GOLD);
        }
    }
}
