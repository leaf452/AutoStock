package com.yg.autostock;

import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import static com.yg.autostock.Rules.*;

final class ItemPage extends Page {
    enum Kind {
        CUSTOM("下单"), RENAME("下单"), IGNORE("备货忽略物品"), NO_CRAFT("不合成列表"), PICK("选择预览物品"), ADD("添加备货物品");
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
    final Set<String> justAdded=new HashSet<>();
    ItemPage(Screen parent,Kind kind) {
        super(parent,kind.title);this.kind=kind;
        if (ordering()) (kind==Kind.RENAME?db.cfg.renamed:db.cfg.custom).forEach((id,v)->edits.put(id,v.toString()));
    }
    private boolean ordering() {return kind==Kind.CUSTOM || kind==Kind.RENAME;}
    void save() {
        if (ordering()) {
            Map<String,Integer> copy=new LinkedHashMap<>();
            edits.forEach((id,s)->copy.put(id,number(s,false)));
            if (kind==Kind.RENAME) db.cfg.renamed=copy;
            else db.cfg.custom=copy;
        }
        db.settings();
    }
    @Override public void onClose() {
        safe(()-> {save(); super.onClose();});
    }
    @Override void build() {
        split=kind==Kind.CUSTOM?Math.min(w-108,Math.max(285,w*3/5)):w/2;
        cols=Math.max(1,(w-split-15)/22);iconRows=Math.max(1,(b-62)/22);
        tile(7,32,split-11,b-35,theme.tile);
        tile(split+1,32,w-split-8,b-35,theme.dark);
        List<String> keys=switch(kind) {
            case CUSTOM, RENAME -> new ArrayList<>(edits.keySet());
            case IGNORE -> new ArrayList<>(db.cfg.ignore);
            case NO_CRAFT -> new ArrayList<>(db.cfg.noCraft);
            case PICK, ADD -> new ArrayList<>();
        };
        String heading=switch(kind) {
            case CUSTOM, RENAME -> ""; case IGNORE -> "已忽略 · 点右侧添加";
            case NO_CRAFT -> "仅取现货 · "+keys.size()+" 种";
            case PICK -> "选择物品预览阈值";
            case ADD -> "本次备货";
        };
        if (ordering()) {
            int tab=(split-18)/2;
            for (Kind mode:List.of(Kind.CUSTOM,Kind.RENAME)) {
                int pos=mode==Kind.CUSTOM?10:12+tab;
                button(pos,33,tab,18,(mode==kind?"§b":"")+(mode==Kind.CUSTOM?"普通下单":"改名下单"),()->{
                    if (mode!=kind) {save();show(new ItemPage(parent,mode));}
                });
                if (mode==kind) tile(pos,51,tab,2,theme.accent);
            }
        } else label(12,39,split-21,heading,theme.accent);
        boolean stacked=kind==Kind.CUSTOM && split<265;
        int rowHeight=stacked?43:22;
        range(keys.size(),(b-58)/rowHeight);
        if (keys.isEmpty()) label(12,64,split-20,kind==Kind.PICK?"在右侧搜索并点击物品":"暂无条目",theme.sub);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            String id=keys.get(i);
            int t=55+rowHeight*(i%rows);
            icon(11,t+1,id);
            if (kind==Kind.CUSTOM) {
                int controls=stacked?11:split-185;
                label(31,t+5,(stacked?split-28:controls)-34,Catalog.label(id),theme.text);
                quantity(controls,stacked?t+20:t,stacked?split-21:154,id,edits.get(id),
                        ()->justAdded.contains(id),s->{justAdded.remove(id);edits.put(id,s);});
            } else if (kind==Kind.RENAME) {
                button(30,t,split-61,19,Catalog.label(id)+" × "+edits.get(id),()->show(new RenameEntry(this,id,true)));
            } else label(31,t+5,split-65,Catalog.label(id),theme.text);
            btn(split-28,t,19,"×",()->{
                if (ordering()) {edits.remove(id);justAdded.remove(id);}
                else if (kind==Kind.IGNORE) db.cfg.ignore.remove(id);
                else if (kind==Kind.NO_CRAFT) db.cfg.noCraft.remove(id);
                save();refresh();
            });
        }
        if (kind!=Kind.PICK && kind!=Kind.ADD) pager(8,b);
        if (ordering()) {
            btn(99,b,split-103,"预览",()->{
                save();
                if (edits.isEmpty()) throw new IllegalArgumentException("请先从右边添加物品");
                if (kind==Kind.RENAME) Preview.open(this,db.cfg.renamed,Preview.RENAME);
                else Preview.open(this,db.cfg.custom,Preview.CUSTOM);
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
        boolean makeToOrder=kind==Kind.CUSTOM || (kind==Kind.ADD && parent instanceof Preview preview &&
                Preview.CUSTOM.equals(preview.source));
        if (makeToOrder) {
            var recipes=AutoStock.recipes().recipes;
            pool=Catalog.items.values().stream().filter(e->recipes.containsKey(e.id()) &&
                    e.icon().getItem().canFitInsideContainerItems() && !db.cfg.noCraft.contains(e.id()) &&
                    !db.cfg.ignore.contains(e.id())).toList();
        } else if (kind==Kind.ADD || kind==Kind.RENAME) pool=Catalog.items.values().stream().filter(e->
                e.icon().getItem().canFitInsideContainerItems() && !db.cfg.ignore.contains(e.id())).toList();
        else pool=new ArrayList<>(Catalog.items.values());
        filter();
        hint=switch(kind) {
            case CUSTOM -> "成品现场合成或切石 · 缺料计入缺口";
            case RENAME -> "铁砧 "+wh.anvils.size()+"  ·  附魔之瓶点 "+wh.bottles.size()+"  ·  "+edits.size()+" 项";
            case IGNORE -> "仅过滤备货目标，配方所需原料仍可领取";
            case NO_CRAFT -> "普通下单不接这些成品 · 作原料时只取现货";
            case PICK -> "搜索后点图标返回";
            case ADD -> makeToOrder?"普通下单  ·  仅添加可现场制作的成品":"本次预览  ·  按实际数量";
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
            case ADD -> {((Preview)parent).append(id);show(parent);return;}
            case PICK -> {((TierPage)parent).preview=id;show(parent);return;}
            case RENAME -> {show(new RenameEntry(this,id,false));return;}
            case CUSTOM -> {
                int n=edits.containsKey(id)?number(edits.get(id),false):0;
                if (n==0) justAdded.add(id);else justAdded.remove(id);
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
                    || kind==Kind.RENAME && edits.keySet().stream().anyMatch(k->ContainerList.base(k).equals(e.id()))
                    || kind==Kind.NO_CRAFT && db.cfg.noCraft.contains(e.id());
            g.fill(a,t,a+21,t+21,index==hit ? theme.hover : selected ? theme.selected : theme.tile);
            g.item(e.icon(),a+3,t+3);
            if (index==hit) tip(g,mx,my,e.name(),"§7"+e.id());
        }
        g.centeredText(font,(gridPage+1)+" / "+gridPages(),x+(w+split)/2,y+b+6,theme.sub);
        if (filtered.isEmpty()) g.text(font,"没有符合条件的物品",x+split+9,y+66,theme.sub);
    }
}

final class Preview extends Page {
    static final String CUSTOM="自定义清单", RENAME="改名下单", CONTENTS="容器 · ";
    final Ticket ticket;
    final String source;
    final LinkedHashMap<String,String> amounts=new LinkedHashMap<>();
    final Set<String> plain=new LinkedHashSet<>();
    final Set<String> hidden=new HashSet<>();
    final boolean contents;
    record Comparison(Map<String,Integer> needs,Map<String,Integer> stock,String detail,int containers,boolean ice,Warehouse.Area area) {}
    final Comparison comparison;
    static void open(Screen parent, Map<String,Integer> map,String source) {
        var cfg=AutoStock.db.cfg;
        if (cfg.iceForWater && !cfg.ignore.contains(ProjectionStock.WATER) && parent instanceof ProjectionPage page && !page.containers &&
                !source.startsWith(CONTENTS))
            map=ProjectionStock.missing(map,Map.of(),true);
        var requests=map.entrySet().stream().map(e->new Request(e.getKey(),e.getValue())).toList();
        var ticket=prepare(requests,Catalog::size,cfg.ignore,CUSTOM.equals(source) || RENAME.equals(source) ||
                source.startsWith(CONTENTS)?List.of():cfg.tiers);
        AutoStock.lastTicket=ticket;AutoStock.lastSource=source;AutoStock.lastComparison=null;
        net.minecraft.client.Minecraft.getInstance().gui.setScreen(new Preview(parent,ticket,source));
    }
    Preview(Screen parent,Ticket ticket,String source) {
        super(parent,(source.startsWith("选区补缺 · ")?"缺口预览  /  ":"备货预览  /  ")+source);this.ticket=ticket;this.source=source;
        contents=source.startsWith(CONTENTS);
        comparison=ticket==AutoStock.lastTicket && source.startsWith("选区补缺 · ")?AutoStock.lastComparison:null;
        ticket.lines().forEach((k,v)->amounts.put(k,Integer.toString(v.target())));
    }
    void append(String id) {
        int old=amounts.containsKey(id)?number(amounts.get(id),true):0;
        amounts.put(id,Integer.toString(Math.addExact(old,1)));
        page=new ArrayList<>(amounts.keySet()).indexOf(id)/rows;
    }
    Ticket edited() {
        var out=new LinkedHashMap<String,Line>();
        var ignore=new LinkedHashMap<>(ticket.ignored());
        var unrenamed=new HashSet<String>();
        hidden.forEach(ignore::remove);
        amounts.forEach((id,value)->{
            int n=number(value,true);
            if (n==0) return;
            String key=plain.contains(id)?ContainerList.base(id):id;
            if (RENAME.equals(source) && !key.equals(id)) unrenamed.add(id);
            var original=ticket.lines().get(id);
            var prev=out.get(key);
            int total=Math.addExact(prev==null?0:prev.target(),n);
            int base=Math.addExact(prev==null?0:prev.original(),original==null?n:original.original());
            if (prev==null && original!=null && original.target()==n) out.put(key,original);
            else out.put(key,new Line(base,total-base,total,"手动调整"));
        });
        for (String id:ticket.unrenamed()) if (out.containsKey(ContainerList.base(id))) unrenamed.add(id);
        return new Ticket(Collections.unmodifiableMap(out),Collections.unmodifiableMap(ignore),Set.copyOf(unrenamed));
    }
    private void remember() {
        AutoStock.lastTicket=edited();AutoStock.lastSource=source;AutoStock.lastComparison=comparison;
    }
    @Override public void onClose() {safe(()->{remember();super.onClose();});}
    @Override void build() {
        List<String> ids=new ArrayList<>(amounts.keySet());
        for (var id:ticket.ignored().keySet()) if (!hidden.contains(id)) ids.add(id);
        boolean named=amounts.keySet().stream().anyMatch(id->!ContainerList.name(id).isEmpty());
        int amountX=w-103,rawX=amountX-46,modeX=rawX-(named?60:0);
        boolean counted=comparison!=null;
        int haveX=modeX-46;
        label(12,37,"物品",theme.sub);
        if (counted) label(haveX,37,"已有",theme.sub);
        label(rawX,37,counted?"缺口":"原始",theme.sub);label(amountX,37,"目标",theme.accent);
        if (named) label(modeX,37,"名称",theme.sub);
        range(ids.size(),(b-68)/22);
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            String id=ids.get(i);var line=ticket.lines().get(id);
            int t=50+(i%rows)*22;
            tile(8,t,w-16,21,i%2==0?theme.tile:theme.dark);
            boolean noCraft=db.cfg.noCraft.contains(ContainerList.base(id));
            String restriction=noCraft?(CUSTOM.equals(source)?"§6[禁合成] §f":"§6[现货] §f"):"";
            boolean enabled=amounts.containsKey(id);
            icon(10,t+2,id);
            label(30,t+6,(counted?haveX:modeX)-34,restriction+Catalog.label(id),enabled?theme.text:theme.sub);
            if (counted) {
                int have=comparison.stock().getOrDefault(id,0);
                label(haveX,t+6,43,String.valueOf(have),theme.sub);
                int needed=comparison.needs().getOrDefault(id,0);
                draws.add((g,mx,my)->{
                    if (!over(mx,my,8,t,rawX-9,20)) return;
                    if (id.equals(ProjectionStock.ICE) && comparison.ice() && comparison.needs().containsKey(ProjectionStock.WATER))
                        tip(g,mx,my,"普通冰需求 "+needed+" · 已有 "+have,
                                "水桶需求 "+comparison.needs().get(ProjectionStock.WATER)+" · 已有 "+
                                comparison.stock().getOrDefault(ProjectionStock.WATER,0),"每缺一个水桶用一块普通冰补齐");
                    else tip(g,mx,my,Catalog.label(id),"投影需要 "+needed+" · 选区已有 "+have);
                });
            }
            if (enabled) {
                label(rawX,t+6,43,line==null?"新增":String.valueOf(line.original()),theme.sub);
                if (!ContainerList.name(id).isEmpty()) button(modeX,t+1,54,18,plain.contains(id)?"不改名":"§b改名",()->{
                    if (!plain.add(id)) plain.remove(id);
                    refresh();
                });
                input(amountX,t+1,66,amounts.get(id),"数量",10,s->amounts.put(id,s));
            } else {
                label(rawX,t+6,42,""+ticket.ignored().get(id),theme.sub);
                label(amountX,t+6,"已忽略",theme.gold);
            }
            button(w-33,t+1,22,18,"×",()->{amounts.remove(id);plain.remove(id);hidden.add(id);refresh();});
        }
        if (total==0) label(12,56,"暂无物品",theme.accent);
        pager(8,b);
        int room=w-202;
        btn(99,b,Math.min(72,named?(room-4)/2:room),"添加物品",()->show(new ItemPage(this,ItemPage.Kind.ADD)));
        if (named) {
            boolean allPlain=amounts.keySet().stream().filter(k->!ContainerList.name(k).isEmpty()).allMatch(plain::contains);
            int left=103+Math.min(72,(room-4)/2);
            btn(left,b,Math.min(95,w-left-99),allPlain?"全部改名":"全部不改名",()->{
                plain.clear();
                if (!allPlain) for (String id:amounts.keySet()) if (!ContainerList.name(id).isEmpty()) plain.add(id);
                refresh();
            });
        }
        btn(w-95,b,86,"§a开始备货",()->{
            remember();
            var next=new Fulfill(minecraft,db,AutoStock.lastTicket,source,AutoStock.recipes());
            if (comparison!=null) {
                next.countedArea=comparison.area();
                next.order.notes.add(comparison.detail());next.checkpoint();
            }
            AutoStock.start(next);
        }).active=!amounts.isEmpty()&&!AutoStock.active();
        hint=(counted?"已读 "+comparison.containers()+" 个容器 · 按实际缺口备货 · ":"")+"已忽略 "+(ids.size()-amounts.size())+" 种";
        if (!amounts.isEmpty()) {
            List<String> missing=new ArrayList<>();
            boolean stationReady=wh.station.complete();
            if (!stationReady && wh.machines.isEmpty()) missing.add("手动打包机");
            if (wh.areas.stream().noneMatch(a->a.mode()==Warehouse.Mode.STORE)) missing.add("储存区");
            boolean needTable=false,needCut=false;
            var recipes=AutoStock.recipes().recipes;
            if (named && wh.anvils.isEmpty() && amounts.keySet().stream().anyMatch(k->!plain.contains(k) && k.contains("|"))) missing.add("铁砧");
            for (var entry:amounts.entrySet()) {
                if (stationReady || needTable && needCut) break;
                String id=ContainerList.base(entry.getKey());
                if (db.cfg.noCraft.contains(id)) continue;
                var s=wh.bulkSource(id);
                int target;
                try {target=number(entry.getValue(),true);} catch (IllegalArgumentException ex) {continue;}
                boolean available=s!=null && !s.missing() && s.warning().isBlank();
                int loose=id.equals(entry.getKey()) && !wh.cases(id).isEmpty()?target%Freight.unit(id):target;
                boolean enoughStock=loose==0 || available || wh.normalCount(id,db.cfg.mixedStorage)>=loose;
                if (CUSTOM.equals(source)?target==0:enoughStock) continue;
                var r=recipes.getOrDefault(id,List.of());
                if (r.isEmpty()) continue;
                boolean table=r.stream().anyMatch(v->v.tool()==Planner.Tool.TABLE);
                boolean cut=r.stream().anyMatch(v->v.tool()==Planner.Tool.CUTTER);
                if ((table&&!wh.tables.isEmpty()) || (cut&&!wh.cutters.isEmpty())) continue;
                if (table) needTable=true;else if (cut) needCut=true;
            }
            if (needTable) missing.add("工作台");
            if (needCut) missing.add("切石机");
            if (!missing.isEmpty()) label(10,b-14,w-20,"尚未登记 · "+String.join("、",missing),theme.gold);
            else if (wh.stocked().findAny().isEmpty()) label(10,b-14,w-20,"尚无库存记录 · 请先扫描供货区",theme.gold);
        }
    }
    @Override void paint(GuiGraphicsExtractor g,int mx,int my) {
        long total=0;
        for (var n:amounts.values()) {
            try {total+=number(n,true);} catch (IllegalArgumentException ex) {hint="数量必须是非负整数";return;}
        }
        hint=amounts.size()+" 项  ·  "+total+" 件  ·  已忽略 "+(ticket.ignored().size()-hidden.stream().filter(ticket.ignored()::containsKey).count())+
                " 项"+(contents?"  ·  容器实际数量":"");
    }
}
