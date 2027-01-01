package com.yg.autostock;

import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.network.chat.Component;
import static com.yg.autostock.Rules.*;
import static com.yg.autostock.Planner.*;
import static com.yg.autostock.Warehouse.*;

public final class Check {
    static int n=0;
    static void eq(Object a,Object b) {
        n++;
        if (!Objects.equals(a,b)) throw new AssertionError("case "+n+" expected "+b+" got "+a);
    }
    static void bad(Runnable r) {
        try {r.run();throw new AssertionError("expected rejection");}
        catch (IllegalArgumentException ok) {n++;}
    }
    static void section(String s){System.out.printf(Locale.ROOT,"PASS %-32s checks=%d%n",s,n);}
    static void rules() {
        for (int size:new int[]{1,16,64}) {
            eq(Page.adjust(1,size,27,true),27*size);
            eq(Page.adjust(1,size,1,true),size);
            eq(Page.adjust(1,size,1,false),size==1?2:size);
            eq(Page.adjust(1,size,27,false),27*size);
            eq(Page.adjust(2,size,27,false),27*size+2);
            eq(Page.adjust(27*size,size,27,false),54*size);
            eq(Page.adjust(Page.adjust(size,size,-1,false),size,27,false),27*size);
            eq(Page.adjust(27*size,size,1,false),28*size);
            eq(Page.adjust(28*size,size,-27,false),size);
            eq(Page.adjust(size,size,-27,false),1);
        }
        bad(()->Page.adjust(Integer.MAX_VALUE,64,27,false));
        int[][] cases={{64,64,64},{65,64,75},{1728,64,1738},{1729,64,1793},{16,16,16},{17,16,27},
            {432,16,442},{433,16,449},{2,1,2},{100,64,110},{60,64,60},{0,64,0}};
        for (int[] c:cases) eq(calculate(c[0],c[1],defaults()).target(),c[2]);
        var t=defaults();t.add(new Tier(3,Unit.BOX,2,Unit.STACK));
        eq(calculate(5200,64,t).target(),5328);eq(calculate(5184,64,t).target(),5248);
        eq(calculate(1024,1,t).target(),1024);
        t.add(new Tier(16,Unit.ITEM,19,Unit.ITEM));bad(()->validate(t,16));validate(t,64);
        bad(()->calculate(Integer.MAX_VALUE,64,defaults()));
        var list=List.of(new Request("stone",40),new Request("stone",40),new Request("trash",10),
            new Request("minecraft:shulker_box",1),new Request("minecraft:blue_shulker_box",8),
            new Request("tool",2),new Request("zero",0));
        var ignore=defaultIgnore();eq(ignore.size(),17);ignore.add("trash");
        var ticket=prepare(list,k->k.equals("tool")?1:64,ignore,defaults());
        eq(ticket.lines().size(),2);eq(ticket.count(),92L);eq(ticket.ignored().size(),3);
        eq(prepare(List.of(new Request("stone",80),new Request("tool",2)),k->k.equals("tool")?1:64,
                ignore,defaults()).lines(),ticket.lines());
        eq(prepare(List.of(new Request("trash",9)),k->64,ignore,defaults()).count(),0L);
        section("threshold, ignore, both modes");
    }
    static Map<String,List<Recipe>> recipes=new HashMap<>();
    static void recipe(String name,String product,int count,Tool tool,String... slots) {
        var list=new ArrayList<List<String>>();
        for (var s:slots) list.add(List.of(s.split("\\+")));
        recipes.computeIfAbsent(product,k->new ArrayList<>()).add(new Recipe(name,product,count,tool,list));
    }
    static Source normal(int n){return new Source(n,false,"");}
    static Planner plan(Map<String,Source> inventory,boolean onlyCobble) {
        return new Planner(recipes,EnumSet.allOf(Tool.class),inventory,Map.of("furnace",onlyCobble?new Preference("",List.of("cobble","black"),Set.of("black")):new Preference("cobble")),Set.of());
    }
    static void planner() {
        recipe("furnace","furnace",1,Tool.TABLE,Collections.nCopies(8,"cobble+black").toArray(String[]::new));
        recipe("block","ironblock",1,Tool.TABLE,Collections.nCopies(9,"ingot").toArray(String[]::new));
        recipe("ingot","ingot",9,Tool.TABLE,"ironblock");
        recipe("planks","oak",4,Tool.TABLE,"oaklog");
        recipe("other","birch",4,Tool.TABLE,"birchlog");
        recipe("sticks","stick",4,Tool.TABLE,"birch+oak","birch+oak");
        recipe("gate","gate",1,Tool.TABLE,"stick","oak","stick","stick","oak","stick");
        recipe("stairs","stairs",4,Tool.TABLE,"stone","stone","stone","stone","stone","stone");
        recipe("cut","stairs",1,Tool.CUTTER,"stone");
        var f=plan(Map.of("cobble",normal(80),"furnace",normal(3)),true).plan("furnace",10,Map.of());
        eq(f.take(),Map.of("cobble",56,"furnace",3));eq(f.produced(),10);eq(f.make().getFirst().times(),7);
        var supply=Map.of("cobble",new Source(0,true,"断供"),"black",normal(200));
        eq(plan(supply,true).plan("furnace",7,Map.of()).produced(),0);
        eq(plan(supply,false).plan("furnace",7,Map.of()).take(),Map.of("black",56));
        var blocks=plan(Map.of("ironblock",new Source(0,true,"断供"),"ingot",normal(36)),true).plan("ironblock",10,Map.of("ironblock",6));
        eq(blocks.take(),Map.of());eq(blocks.produced(),6);eq(blocks.make().size(),0);
        eq(plan(Map.of(),true).plan("ironblock",1,Map.of()).produced(),0);
        var gate=plan(Map.of("oaklog",normal(2),"birchlog",normal(9)),true).plan("gate",1,Map.of());
        eq(gate.take(),Map.of("oaklog",1));eq(gate.surplus(),Map.of());eq(gate.make().size(),3);
        var stairs=plan(Map.of("stone",normal(8)),true).plan("stairs",5,Map.of());
        eq(stairs.take(),Map.of("stone",5));eq(stairs.make().getFirst().recipe().tool(),Tool.CUTTER);
        var table=new Planner(recipes,Set.of(Tool.TABLE),Map.of("stone",normal(12)),Map.of(),Set.of()).plan("stairs",5,Map.of());
        eq(table.take(),Map.of("stone",12)); eq(table.surplus(),Map.of("stairs",3));
        var failed=plan(Map.of("cobble",normal(17)),true).plan("furnace",5,Map.of());
        eq(failed.produced(),2);eq(failed.take(),Map.of("cobble",16));
        var bulk=plan(Map.of("stone",new Source(0,true,"")),true);
        eq(bulk.plan("stone",70,Map.of("stone",64)).take(),Map.of("stone",6));
        eq(bulk.plan("stone",64,Map.of("stone",64)).take(),Map.of());
        var stock=Map.of("oaklog",normal(32),"stick",normal(256));
        var doors=plan(stock,true).plan("gate",64,Map.of());
        eq(doors.make().size(),2);eq(doors.make().getFirst().times(),32);eq(doors.make().getLast().times(),64);
        var limited=new Planner(recipes,EnumSet.allOf(Tool.class),stock,Map.of(),Set.of(),Set.of("oak"));
        var denied=limited.plan("gate",3,Map.of("oak",2));
        eq(denied.produced(),1);eq(denied.take(),Map.of("stick",4));eq(denied.issue().contains("不合成"),true);
        limited=new Planner(recipes,EnumSet.allOf(Tool.class),Map.of("stone",normal(120),"stairs",normal(5)),Map.of(),Set.of(),Set.of("stairs"));
        var partial=limited.plan("stairs",8,Map.of());
        eq(partial.produced(),5);eq(partial.make().size(),0);eq(partial.take(),Map.of("stairs",5));
        for (Source shelf:List.of(normal(10),new Source(0,true,""),new Source(0,true,"断供"))) {
            var custom=plan(Map.of("furnace",shelf,"cobble",normal(16)),true);
            var made=custom.plan("furnace",2,Map.of("furnace",1),true);
            eq(made.produced(),2);eq(made.take(),Map.of("cobble",8));eq(made.make().getFirst().times(),1);
            var shortage=custom.plan("furnace",3,Map.of(),true);
            eq(shortage.produced(),2);eq(shortage.take(),Map.of("cobble",16));eq(shortage.issue().isEmpty(),false);
        }
        var stocked=plan(Map.of("furnace",normal(10),"cobble",normal(16)),true);
        eq(stocked.plan("furnace",1,Map.of(),true).take(),Map.of("cobble",8));
        eq(stocked.plan("furnace",1,Map.of()).take(),Map.of("furnace",1));
        var cycle=plan(Map.of("ironblock",normal(10)),true).plan("ironblock",1,Map.of(),true);
        eq(cycle.produced(),0);eq(cycle.take(),Map.of());
        eq(limited.plan("stairs",1,Map.of(),true).issue().contains("不合成列表"),true);
        var noStation=new Planner(recipes,Set.of(),Map.of("furnace",normal(10)),Map.of(),Set.of());
        eq(noStation.plan("furnace",1,Map.of(),true).issue().contains("没有可用工作站"),true);
        var stale=plan(Map.of("furnace",normal(99),"black",normal(1),"cobble",normal(0)),true);
        var missing=stale.plan("furnace",1,Map.of(),true);
        eq(missing.produced(),0);eq(stale.shortfalls(),Set.of("cobble"));
        eq(missing.issue().contains("cobble"),true);eq(missing.issue().contains("black"),false);
        eq(stale.plan("furnace",1,Map.of("cobble",8),true).produced(),1);
        eq(stale.shortfalls(),Set.of());
        var alternate=plan(supply,false);
        eq(alternate.plan("furnace",1,Map.of(),true).produced(),1);eq(alternate.shortfalls(),Set.of());
        var outage=plan(Map.of("stone",new Source(0,true,"断供")),false);
        eq(outage.plan("stairs",1,Map.of(),true).produced(),0);eq(outage.shortfalls(),Set.of("stone"));
        eq(outage.plan("stairs",1,Map.of("stone",1),true).produced(),1);eq(outage.shortfalls(),Set.of());
        var absent=plan(Map.of(),false);
        eq(absent.plan("stairs",1,Map.of(),true).issue().contains("未登记对应货位"),true);
        eq(absent.shortfalls(),Set.of());
        recipe("pair","pair",1,Tool.TABLE,"red","blue");
        var pair=plan(Map.of("red",normal(0),"blue",normal(0)),false);
        String both=pair.plan("pair",1,Map.of(),true).issue();
        eq(both.contains("red") && both.contains("blue"),true);
        eq(pair.shortfalls(),Set.of("red","blue"));
        section("finite, bulk, preference, craft");
    }
    static void priorities() {
        var all=EnumSet.allOf(Tool.class);
        var order=List.of("deep","black","cobble");
        var slots=Collections.nCopies(8,List.of("black","cobble","deep"));
        var furnace=new Recipe("oven","oven",1,Tool.TABLE,slots);
        var catalog=Map.of("oven",List.of(furnace));
        var prefs=new Preference("",order,Set.of("black"));
        var supply=Map.of("deep",normal(10),"cobble",normal(40),"black",normal(64));
        var plan=new Planner(catalog,all,supply,Map.of("oven",prefs),Set.of());
        var result=plan.plan("oven",2,Map.of("black",20));
        eq(result.take(),Map.of("deep",8,"cobble",8));eq(result.surplus(),Map.of("black",20));
        eq(result.produced(),2);
        eq(result.make().getFirst().inputs(),Collections.nCopies(8,"deep"));
        eq(result.make().getLast().inputs(),Collections.nCopies(8,"cobble"));
        for (int deep=0;deep<8;deep++) for (int cobble=0;cobble<8;cobble++) {
            var scarce=Map.of("deep",normal(deep),"cobble",normal(cobble),"black",normal(64));
            var skip=new Planner(catalog,all,scarce,Map.of("oven",prefs),Set.of()).plan("oven",1,Map.of());
            eq(skip.produced(),0);eq(skip.take(),Map.of());
        }
        var noMix=new Planner(catalog,all,Map.of("deep",normal(5),"black",normal(3)),Map.of(),Set.of());
        eq(noMix.plan("oven",1,Map.of()).take(),Map.of());
        var auto=new Planner(catalog,all,Map.of("deep",normal(5),"black",normal(8)),
                Map.of("oven",new Preference("deep")),Set.of());
        eq(auto.plan("oven",1,Map.of()).take(),Map.of("black",8));
        var none=new Preference("",order,Set.copyOf(order));
        var existing=new HashMap<>(supply);existing.put("oven",normal(1));
        var partial=new Planner(catalog,all,existing,Map.of("oven",none),Set.of()).plan("oven",2,Map.of());
        eq(partial.take(),Map.of("oven",1));eq(partial.produced(),1);eq(partial.issue().contains("禁用"),true);
        var saved=Data.JSON.fromJson(Data.JSON.toJson(prefs),Preference.class);
        eq(saved,prefs);eq(saved.enabled(),List.of("deep","cobble"));
        var legacy=Data.JSON.fromJson("{\"item\":\"cobble\",\"strict\":true}",Preference.class);
        eq(legacy.expanded(order).enabled(),List.of("cobble","deep","black"));
        eq(prefs.expanded(List.of("black","new")).enabled(),List.of());
        var mix=new Recipe("mix","dye",2,Tool.TABLE,List.of(List.of("green"),List.of("blue")));
        var flower=new Recipe("plant","dye",2,Tool.TABLE,List.of(List.of("flower")));
        var fallback=new Recipe("other","dye",2,Tool.TABLE,List.of(List.of("leaf")));
        var recipes=Map.of("dye",List.of(fallback,flower,mix));
        var pref=new Preference("",List.of("flower","blue+green","leaf"),Set.of("leaf"));
        var dyes=Map.of("flower",normal(1),"green",normal(1),"blue",normal(1),"leaf",normal(32));
        var batch=new Planner(recipes,all,dyes,Map.of("dye",pref),Set.of()).plan("dye",6,Map.of());
        eq(batch.produced(),4);eq(batch.take(),Map.of("flower",1,"green",1,"blue",1));
        eq(batch.make().stream().map(Make::recipe).toList(),List.of(flower,mix));
        var middle=new Recipe("middle","deep",8,Tool.TABLE,List.of(List.of("black")));
        var cut=new Recipe("cut","deep",1,Tool.CUTTER,List.of(List.of("stone")));
        var extra=Map.of("oven",List.of(furnace),"deep",List.of(cut));
        var shortStock=Map.of("stone",normal(64),"deep",normal(5),"cobble",normal(3));
        eq(new Planner(extra,all,shortStock,Map.of("oven",prefs),Set.of()).plan("oven",1,Map.of()).take(),Map.of());
        var replacement=Map.of("stone",normal(64),"deep",normal(5),"cobble",normal(8));
        eq(new Planner(extra,all,replacement,Map.of("oven",prefs),Set.of()).plan("oven",1,Map.of()).take(),Map.of("cobble",8));
        var via=new Planner(Map.of("oven",List.of(furnace),"deep",List.of(middle)),all,
                Map.of("black",normal(64),"cobble",normal(8)),Map.of("oven",prefs),Set.of());
        eq(via.plan("oven",1,Map.of()).take(),Map.of("cobble",8));
        section("drag order, exclusions, fallback and legacy settings");
    }
    static void warehouse() throws Exception {
        var wh=new Warehouse();P a=new P(8,2,13),b=new P(5,1,12);
        var area=new Area(Mode.NORMAL,a,b);
        eq(area.volume(),16L);
        Set<P> cells=new HashSet<>(); area.visit(cells::add);eq(cells.size(),16);eq(cells.contains(b),true);
        wh.register(area);bad(()->wh.register(new Area(Mode.NORMAL,b,a)));
        var pair=Node.pair(b,new P(4,1,12));eq(pair,Node.pair(new P(4,1,12),b));
        var box=new ScanTarget(pair,Mode.NORMAL);
        wh.record(box,Map.of());eq(wh.shelves.size(),0);
        wh.record(box,Map.of("a",33));wh.record(box,Map.of("a",20));eq(wh.byItem("a").quantity(),20);
        wh.record(box,Map.of());eq(wh.byItem("a"),null);
        eq(wh.stocked().count(),0L);
        wh.record(box,Map.of("b",1,"a",1));eq(wh.byItem("a"),null);
        wh.record(box,Map.of("a",10));
        wh.record(new ScanTarget(new Node(a,null),Mode.NORMAL),Map.of("a",10));eq(wh.shelves.size(),1);
        Data.World world=new Data.World();world.depot=wh;var path=Path.of("tests","warehouse-test.json");
        Data.write(path,world);
        var read=Data.load(path,Data.World.class,null);
        eq(read.depot.shelves,wh.shelves);
        wh.register(new Area(Mode.STORE,b,b));eq(wh.shelves.size(),0);
        wh.register(new Machine(a,new P(9,2,13)));eq(wh.excluded(new Node(a,null)),true);
        var home=new Data(Path.of("tests","cfg"));home.settings();
        eq(new Data(home.base).cfg.ignore,defaultIgnore());
        home.cfg.noCraft.add("minecraft:stick");home.settings();
        eq(new Data(home.base).cfg.noCraft,Set.of("minecraft:stick"));
        eq(Data.JSON.fromJson("{}",Data.Config.class).noCraft,Set.of());
        eq(Data.JSON.fromJson("{}",Data.Config.class).fastCraft,true);
        home.cfg.fastCraft=false;home.settings();
        eq(new Data(home.base).cfg.fastCraft,false);
        home.cfg.fastCraft=true;home.settings();
        eq(new Data(home.base).cfg.fastCraft,true);
        section("scan, pairing, overlap, disk");
    }
    static void optionsAndRoutes() {
        var old=Data.JSON.fromJson("{\"fastCraft\":false,\"refillMillis\":5100}",Data.Config.class);
        old.validateOptions();
        eq(old.fastCraft,false);eq(old.refillMillis,5100);
        eq(old.highlightSeconds,30);eq(old.eatFromBag,true);eq(old.iceForWater,false);
        eq(List.of(old.mixedStorage,old.servuxQuery,old.autoUpdateCheck),List.of(false,false,false));
        var enabled=Data.JSON.fromJson(
                "{\"mixedStorage\":true,\"servuxQuery\":true,\"autoUpdateCheck\":true}",Data.Config.class);
        var saved=Data.JSON.fromJson(Data.JSON.toJson(enabled),Data.Config.class);
        eq(List.of(saved.mixedStorage,saved.servuxQuery,saved.autoUpdateCheck),List.of(true,true,true));
        eq(old.usePickaxe && old.autoPack && old.smartRoute && old.soulRoad && old.storeDrops &&
                old.useStation && old.autoRepair && old.autoEat,true);
        eq(List.of(old.pickaxeReserve,old.stationBoxes,old.stationWaitTicks,old.machineWaitTicks,old.pickupTicks,
                old.eatAt,old.repairAt,old.repairTo,old.repairBatch),List.of(10,4,240,120,300,6,20,80,10));
        old.repairAt=old.repairTo;bad(old::validateOptions);old.repairTo=100;
        old.machineWaitTicks=19;bad(old::validateOptions);old.machineWaitTicks=20;
        old.stationWaitTicks=12001;bad(old::validateOptions);old.stationWaitTicks=12000;
        old.pickupTicks=0;bad(old::validateOptions);old.pickupTicks=20;
        old.repairBatch=65;bad(old::validateOptions);old.repairBatch=64;
        old.pickaxeReserve=0;bad(old::validateOptions);old.pickaxeReserve=1;
        old.eatAt=20;bad(old::validateOptions);old.eatAt=19;
        old.stationBoxes=-1;bad(old::validateOptions);old.stationBoxes=0;
        old.refillMillis=99;bad(old::validateOptions);old.refillMillis=100;
        old.highlightSeconds=0;bad(old::validateOptions);old.highlightSeconds=1;
        old.validateOptions();
        old.highlightSeconds=601;bad(old::validateOptions);old.highlightSeconds=600;
        old.validateOptions();
        var stops=new LinkedHashMap<String,P>();
        var zero=new P(0,64,0);
        eq(PickupRoute.order(stops,zero,List.of()),List.of());
        stops.put("mid",new P(8,64,0));stops.put("west",new P(2,64,0));stops.put("east",new P(12,64,0));
        eq(PickupRoute.order(stops,new P(15,64,0),List.of(new P(10,64,0))),List.of("east","mid","west"));
        eq(PickupRoute.order(stops,zero,List.of()),List.of("west","mid","east"));
        eq(PickupRoute.runs(List.of("east","mid","recipe","west"),stops,zero,List.of()),
                List.of("mid","east","recipe","west"));
        // Start next to the west shelf. With a west-side destination, visit
        // the far end first instead of making two round trips from the middle.
        stops.remove("mid");
        eq(PickupRoute.order(stops,new P(6,64,0),List.of(zero)),List.of("east","west"));
        stops.put("south",new P(7,64,10));
        eq(PickupRoute.order(stops,zero,List.of(new P(14,64,0))),List.of("west","south","east"));
        stops.clear();
        var ascending=new ArrayList<String>();
        for (int i=0;i<35;i++) {
            int z=i*13%35;
            stops.put("s"+z,new P(1,64,z));
            ascending.add("s"+i);
        }
        eq(PickupRoute.order(stops,zero,List.of(new P(1,64,40))),ascending);
        eq(PickupRoute.order(stops,new P(1,64,40),List.of(zero)),ascending.reversed());
        stops.clear();
        for (int i=0;i<15;i++) {
            int x=i*7%15-7;
            stops.put("arm"+x,new P(x,64,0));
        }
        for (int i=1;i<=5;i++) stops.put("stem"+i,new P(0,64,i));
        for (var start:List.of(new P(0,64,7),new P(-9,64,0))) {
            var route=PickupRoute.order(stops,start,List.of(new P(9,64,0)));
            eq(new HashSet<>(route),stops.keySet());
            long walk=0;
            var at=start;
            for (var id:route) {
                var next=stops.get(id);
                walk+=Math.abs(at.x()-next.x())+Math.abs(at.z()-next.z());at=next;
            }
            eq(walk+Math.abs(at.x()-9)+Math.abs(at.z()),start.x()==0?30L:28L);
        }
        section("automation options and pickup routes");
    }
    static void themes() throws Exception {
        var themes=Theme.values();
        eq(themes.length,6);
        var titles=new HashSet<String>();
        var palettes=new HashSet<List<Integer>>();
        var home=Files.createTempDirectory(Path.of("tests"),"themes-");
        var settings=home.resolve("settings.json");
        eq(new Data(home).cfg.theme,Theme.DEFAULT);
        Data.text(settings,"{\"fastCraft\":false}");
        var legacy=new Data(home);
        eq(legacy.cfg.theme,Theme.DEFAULT);eq(legacy.cfg.fastCraft,false);
        for (String invalid:List.of("\"unknown-theme\"","42","{}","null")) {
            Data.text(settings,"{\"theme\":"+invalid+",\"fastCraft\":false}");
            var recovered=new Data(home).cfg;
            eq(recovered.theme,Theme.DEFAULT);eq(recovered.fastCraft,false);
        }
        for (var theme:themes) {
            eq(theme.title.isBlank(),false);eq(titles.add(theme.title),true);
            eq(palettes.add(List.of(theme.panel,theme.header,theme.accent,theme.text,theme.sub,
                    theme.selected,theme.hover,theme.tile,theme.dark)),true);
            legacy.cfg.theme=theme;
            legacy.settings();
            eq(new Data(home).cfg.theme,theme);
        }
        section("theme palettes and settings");
    }
    static void transfer() throws Exception {
        var home=Files.createTempDirectory(Path.of("tests"),"handoff-");
        var data=new Data(home);data.folder=home.resolve("a");data.dimension="minecraft:overworld";
        data.world=new Data.World();
        var wh=data.world.depot;
        var p=new P(1,1,1);var ground=new P(1,0,1);
        wh.register(new Area(Mode.ROAD,ground,new P(12,0,1)));
        wh.register(new Area(Mode.NORMAL,p,p));
        wh.anvils.add(new P(2,1,1));wh.bottles.add(p);
        wh.record(new ScanTarget(new Node(p,null),Mode.NORMAL),Map.of("minecraft:experience_bottle",26));
        wh.migrateScans();
        wh.station.stand=new P(7,2,8);
        wh.station.input1=Node.pair(new P(9,2,8),new P(9,2,9));
        var cases=new Area(Mode.BULK,new P(10,1,2),new P(13,1,2));
        wh.register(cases);
        wh.record(new ScanTarget(new Node(cases.a(),null),Mode.BULK),Map.of("minecraft:stone",64));
        wh.record(new ScanTarget(new Node(cases.b(),null),Mode.BULK),Map.of("minecraft:stone",1728),true);
        data.cfg.custom.put("minecraft:book",13);
        data.cfg.renamed.put("minecraft:book|秘密",5);
        data.cfg.noCraft.add("minecraft:iron_block");
        data.cfg.smartRoute=false;data.cfg.pickaxeReserve=32;
        data.cfg.stationBoxes=7;data.cfg.pickupTicks=110;data.cfg.autoPack=false;
        data.cfg.autoEat=false;data.cfg.repairBatch=27;data.cfg.repairTo=90;
        data.cfg.highlightSeconds=45;data.cfg.eatFromBag=false;data.cfg.iceForWater=true;
        data.cfg.theme=Arrays.stream(Theme.values()).filter(t->t!=Theme.DEFAULT).findFirst().orElseThrow();
        var file=Transfer.export(data,true,false);
        var parsed=Transfer.read(file,data.dimension);
        eq(parsed.settings().highlightSeconds,45);eq(parsed.settings().eatFromBag,false);eq(parsed.settings().iceForWater,true);
        var legacyJson=Data.JSON.toJsonTree(parsed).getAsJsonObject();
        legacyJson.addProperty("format","autostock/1");
        var legacySettings=legacyJson.getAsJsonObject("settings");
        for (String key:List.of("highlightSeconds","eatFromBag","iceForWater","mixedStorage","servuxQuery","autoUpdateCheck"))
            legacySettings.remove(key);
        var legacyFile=home.resolve("legacy.json");
        Data.write(legacyFile,legacyJson);
        var legacy=Transfer.read(legacyFile,data.dimension).settings();
        eq(legacy.mixedStorage || legacy.servuxQuery || legacy.autoUpdateCheck,false);
        eq(legacy.highlightSeconds,30);eq(legacy.eatFromBag,true);eq(legacy.iceForWater,false);
        legacySettings.addProperty("highlightSeconds",601);
        Data.write(legacyFile,legacyJson);
        try {Transfer.read(legacyFile,data.dimension);throw new AssertionError("invalid imported highlight duration");}
        catch (IllegalArgumentException ok) {eq(ok.getMessage().contains("点击高亮时长"),true);}
        eq(parsed.warehouse().station.input1,wh.station.input1);
        eq(parsed.warehouse().cases("minecraft:stone").size(),1);
        eq(parsed.settings().custom,Map.of());eq(parsed.settings().renamed,Map.of());
        eq(parsed.warehouse().bottles,wh.bottles);eq(parsed.warehouse().anvils,wh.anvils);
        eq(parsed.warehouse().areas,wh.areas);eq(parsed.warehouse().shelves,wh.shelves);
        eq(parsed.warehouse().scanMarks.get(wh.areas.get(1)).green(),true);
        eq(Transfer.read(Transfer.export(data,false,false),data.dimension).settings(),null);
        try {Transfer.read(file,"minecraft:the_nether");throw new AssertionError("wrong dimension");}
        catch (IllegalArgumentException ok) {n++;}
        var local=new Data(home.resolve("local"));local.folder=home.resolve("b");
        local.dimension=data.dimension;local.world=new Data.World();local.world.depot.food.add(p);
        local.cfg.custom.put("minecraft:stone",7);local.cfg.renamed.put("minecraft:stone|本地",1);
        var localTheme=Arrays.stream(Theme.values()).filter(t->t!=data.cfg.theme && t!=Theme.DEFAULT)
                .findFirst().orElseThrow();
        local.cfg.theme=localTheme;
        eq(parsed.settings().theme,data.cfg.theme);
        parsed.settings().autoUpdateCheck=true;
        var backup=Transfer.install(local,parsed,true);
        var persisted=new Data(local.base).cfg;
        eq(persisted.autoUpdateCheck,false);
        eq(local.cfg.theme,localTheme);eq(persisted.theme,localTheme);
        eq(persisted.highlightSeconds,45);eq(persisted.eatFromBag,false);eq(persisted.iceForWater,true);
        eq(local.cfg.smartRoute || local.cfg.autoPack || local.cfg.autoEat,false);
        eq(List.of(local.cfg.pickaxeReserve,local.cfg.stationBoxes,local.cfg.pickupTicks,
                local.cfg.repairBatch,local.cfg.repairTo),List.of(32,7,110,27,90));
        eq(local.cfg.noCraft,data.cfg.noCraft);
        eq(local.cfg.renamed,Map.of("minecraft:stone|本地",1));eq(local.cfg.custom,Map.of("minecraft:stone",7));
        eq(local.world.depot.shelves,wh.shelves);
        Transfer.install(local,Transfer.read(backup,local.dimension),true);
        eq(local.cfg.theme,localTheme);
        eq(local.cfg.highlightSeconds,30);eq(local.cfg.eatFromBag,true);eq(local.cfg.iceForWater,false);
        eq(local.cfg.autoPack && local.cfg.smartRoute && local.cfg.autoEat,true);
        eq(local.cfg.noCraft,Set.of());eq(local.world.depot.food,List.of(p));eq(local.world.depot.shelves,Map.of());
        parsed.warehouse().anvils.add(new P(Integer.MIN_VALUE,2,0));Data.write(file,parsed);
        try {Transfer.read(file,data.dimension);throw new AssertionError("unsafe coordinate");}
        catch (IllegalArgumentException ok) {n++;}
        section("warehouse handoff, restore, privacy");
    }
    static net.minecraft.nbt.CompoundTag point(int x,int y,int z) {
        var p=new net.minecraft.nbt.CompoundTag();
        p.putInt("x",x);p.putInt("y",y);p.putInt("z",z);return p;
    }
    static void inventoryProjection() throws Exception {
        var regions=new net.minecraft.nbt.CompoundTag();var root=new net.minecraft.nbt.CompoundTag();root.put("Regions",regions);
        var region=new net.minecraft.nbt.CompoundTag();regions.put("A",region);
        region.put("Position",point(5,0,0));region.put("Size",point(-4,1,1));region.putLongArray("BlockStates",new long[2048]);
        var tiles=new net.minecraft.nbt.ListTag();region.put("TileEntities",tiles);
        var chest=point(0,0,0);tiles.add(chest);
        var items=new net.minecraft.nbt.ListTag();chest.put("Items",items);
        var old=new net.minecraft.nbt.CompoundTag();old.putString("id","minecraft:iron_ingot");
        old.putByte("Slot",(byte)0);old.putByte("Count",(byte)64);
        var legacy=new net.minecraft.nbt.CompoundTag();old.put("tag",legacy);
        var display=new net.minecraft.nbt.CompoundTag();legacy.put("display",display);
        display.putString("Name","{\"text\":\"测试\",\"extra\":[{\"text\":\"甲\"}]}");items.add(old);
        var now=new net.minecraft.nbt.CompoundTag();now.putString("id","minecraft:iron_ingot");
        now.putInt("slot",1);now.putInt("count",2);
        var components=new net.minecraft.nbt.CompoundTag();now.put("components",components);
        components.putString("minecraft:custom_name","测试乙|二");items.add(now);
        var more=now.copy();more.putInt("slot",2);more.remove("components");more.putInt("count",3);items.add(more);
        var other=region.copy();other.put("Position",point(2,0,0));other.put("Size",point(1,1,1));regions.put("B",other);
        var file=Path.of("tests","inventory-check.litematic");
        net.minecraft.nbt.NbtIo.writeCompressed(root,file);
        var contents=new FileProjection(file,true).containers();
        eq(contents.inventories(),1);eq(contents.unknown(),0);
        eq(contents.items(),Map.of("minecraft:iron_ingot|测试甲",64,"minecraft:iron_ingot|测试乙|二",2,"minecraft:iron_ingot",3));
        eq(ContainerList.name("minecraft:iron_ingot|测试乙|二"),"测试乙|二");
        eq(AnvilRun.validName("甲|乙"),true);eq(AnvilRun.validName(""),false);
        eq(AnvilRun.validName("测".repeat(51)),false);
        now.putInt("count",9);bad(()->ContainerList.read(regions));
        section("schematic names, counts and overlap");
    }
    static void roads() {
        var tiles=new LinkedHashSet<net.minecraft.core.BlockPos>();
        var start=new net.minecraft.world.phys.Vec3(.5,10,.5);
        var end=start.add(20,0,0);
        eq(SoulRoad.path(tiles,start,end),List.of());
        for (int i=1;i<=19;i++) tiles.add(new net.minecraft.core.BlockPos(i,10,1));
        var road=SoulRoad.path(tiles,start,end);
        eq(road.size(),4);eq(road.getFirst().getX(),1);eq(road.getLast().getX(),19);
        eq(SoulRoad.path(tiles,start.add(0,0,20),end.add(0,0,20)),List.of());
        for (int z=2;z<=19;z++) tiles.add(new net.minecraft.core.BlockPos(19,10,z));
        eq(SoulRoad.path(tiles,start,start.add(20,0,20)).contains(new net.minecraft.core.BlockPos(19,10,1)),true);
        tiles.clear();
        for (int x=2;x<=10;x++) tiles.add(new net.minecraft.core.BlockPos(x,x>=6 && x<=8?12:11,3));
        var steps=SoulRoad.path(tiles,start,start.add(12,0,0));
        eq(steps.contains(new net.minecraft.core.BlockPos(5,11,3)),true);
        eq(steps.contains(new net.minecraft.core.BlockPos(6,12,3)),true);
        eq(steps.contains(new net.minecraft.core.BlockPos(9,11,3)),true);
        tiles.clear();
        for (int x=1;x<=6;x++) tiles.add(new net.minecraft.core.BlockPos(x,x<=3?10:11,0));
        eq(SoulRoad.path(tiles,start,start.add(7,0,0),(from,to)->from.getY()==to.getY()),List.of());
        var wh=new Warehouse();
        wh.register(new Area(Mode.ROAD,new P(0,0,0),new P(1,1,1)));
        bad(()->wh.register(new Area(Mode.ROAD,new P(0,0,0),new P(1024,1,10))));
        section("straight, turning and stepped soul roads");
    }
    static void splits() {
        for (int size=1;size<=99;size++) for (int n=1;n<=size;n++) {
            int[] slots={size,0};int cursor=0;
            for (var tap:Slots.taps(0,1,size,n,false)) {
                int idx=tap.index();
                if(cursor==0) {
                    cursor=tap.button()==1 ? (slots[idx]+1)/2 : slots[idx];slots[idx]-=cursor;
                } else {
                    int amt=tap.button()==1 ? 1 : cursor;slots[idx]+=amt;cursor-=amt;
                }
            }
            eq(slots[1],n);eq(cursor,0);eq(slots[0],size-n);
        }
        section("all exact splits 1..99");
    }
    static void ledger() {
        var ticket=new Ticket(Map.of("a",new Line(90,10,100,"")),Map.of());
        var order=new Order(ticket,"test");
        order.boxed=Map.of("a",64);order.deposit(new P(1,1,1),3);order.boxed=Map.of("a",20);
        var p=order.progress("a",Map.of("a",6));
        eq(p.stored(),64);eq(p.transit(),26);eq(p.missing(),10);eq(p.baseShort(),0);eq(p.extraShort(),10);
        eq(order.toStore(),36L);
        var db=new Data(Path.of("tests","completed-orders"));
        db.cfg.custom=new LinkedHashMap<>(Map.of("a",100,"b",2,"skip",3));
        db.cfg.renamed=new LinkedHashMap<>(Map.of("b|one",2,"b|two",2,"b|three",1));
        var requests=new Ticket(Map.of("a",new Line(100,0,100,""),"b",new Line(2,0,2,"")),Map.of("skip",3));
        var manual=new Order(requests,Preview.CUSTOM);
        var pos=new P(1,2,3);
        manual.boxed=Map.of("a",64,"b",2);manual.deposit(pos,0);
        var pending=manual.clearCompleted(db);
        eq(pending.lines().keySet(),Set.of("a"));eq(pending.ignored(),requests.ignored());
        eq(new Data(db.base).cfg.custom,Map.of("a",100,"skip",3));
        eq(manual.ticket.count(),102L);eq(manual.toStore(),36L);
        manual.boxed=Map.of("a",36);manual.deposit(pos,1);
        eq(manual.clearCompleted(db),null);eq(new Data(db.base).cfg.custom,Map.of("skip",3));
        var named=new Order(new Ticket(Map.of("b|one",new Line(2,0,2,""),"b",new Line(1,0,1,"")),
                Map.of(),Set.of("b|three")),Preview.RENAME);
        named.boxed=Map.of("b",1,"b|one",2);named.deposit(pos,2);
        eq(named.clearCompleted(db),null);eq(new Data(db.base).cfg.renamed,Map.of("b|two",2));
        var projection=new Order(requests,"projection");
        projection.boxed=Map.of("a",100,"b",2,"skip",3);projection.deposit(pos,3);
        eq(projection.clearCompleted(db),requests);eq(db.cfg.custom,Map.of("skip",3));
        section("packing ledger");
    }
    static List<ItemStack> inventory(int free) {
        var slots=new ArrayList<ItemStack>(36);
        for (int i=0;i<36;i++) slots.add(i<free?ItemStack.EMPTY:new ItemStack(Items.DIRT,64));
        return slots;
    }
    static BatchSpace space(List<ItemStack> live) {
        return new BatchSpace(live,live.toArray(ItemStack[]::new),8);
    }
    static void capacity(Catalog.Book book) {
        String planks="minecraft:oak_planks",log="minecraft:oak_log",gate="minecraft:oak_fence_gate";
        var wood=new Planner(book.recipes,Set.of(Tool.TABLE),Map.of(log,normal(4096)),Choices.effective(book,Map.of()),Set.of());
        for (int free=2;free<=36;free++) {
            var space=space(inventory(free));
            var batch=space.largest(wood,planks,100000,Map.of());
            int count=(free-1)*64;
            eq(batch.produced(),count);eq(batch.take(),Map.of(log,count/4));
            eq(space.fits(batch),true);eq(space.fits(wood.plan(planks,count+1,Map.of())),false);
            eq(BatchSpace.gridLimit(batch.make().getFirst()),Math.min(64,count/4));
        }
        var live=inventory(3);
        live.set(20,new ItemStack(Items.OAK_PLANKS,13));
        var partial=space(live).largest(wood,planks,1024,Map.of());
        eq(partial.produced(),176);eq(partial.take(),Map.of(log,44));
        live.get(20).set(DataComponents.CUSTOM_NAME,Component.literal("reserved"));
        eq(space(live).largest(wood,planks,1024,Map.of()).produced(),128);
        eq(live.get(20).getCount(),13);
        live.set(22,new ItemStack(Items.OAK_LOG,12));
        eq(space(live).largest(wood,planks,1024,Map.of()).produced(),128);
        eq(live.get(22).getCount(),12);
        eq(space(live).largest(wood,planks,127,Map.of()).surplus(),Map.of(planks,1));
        var chain=space(inventory(8));
        eq(chain.fits(wood.plan(gate,192,Map.of())),false);
        var staged=chain.largest(wood,gate,192,Map.of());
        eq(staged.take(),Map.of(log,192));eq(staged.produced(),192);eq(chain.fits(staged),true);
        var bucket="minecraft:milk_bucket";
        var recipe=new Recipe("remainder","minecraft:cake",1,Tool.TABLE,List.of(List.of(bucket)));
        var buckets=new Planner(Map.of(recipe.result(),List.of(recipe)),Set.of(Tool.TABLE),Map.of(bucket,normal(20)),Map.of(),Set.of());
        eq(space(inventory(2)).largest(buckets,recipe.result(),4,Map.of()),null);
        var cakes=space(inventory(5)).largest(buckets,recipe.result(),8,Map.of());
        eq(cakes.produced(),3);eq(BatchSpace.gridLimit(cakes.make().getFirst()),1);
        var pearls=new Planner(Map.of(),Set.of(),Map.of("minecraft:ender_pearl",normal(300)),Map.of(),Set.of());
        eq(space(inventory(4)).largest(pearls,"minecraft:ender_pearl",300,Map.of()).produced(),48);
        String frame="minecraft:item_frame",stick="minecraft:stick",leather="minecraft:leather";
        var frames=new Planner(book.recipes,Set.of(Tool.TABLE),Map.of(stick,normal(14000),leather,normal(1800)),
                Choices.effective(book,Map.of()),Set.of());
        var pack=inventory(20);
        var original=pack.toArray(ItemStack[]::new);
        var before=new BatchSpace(pack,original,8);
        eq(before.largest(frames,frame,1728,Map.of(),true).produced(),128);
        pack.set(0,new ItemStack(Items.ITEM_FRAME,64));
        pack.set(1,new ItemStack(Items.ITEM_FRAME,64));
        int smaller=before.largest(frames,frame,1600,Map.of(),true).produced();
        eq(smaller<128,true);
        var stagedFrames=before.afterDelivery(Map.of(frame,128),Catalog::id);
        eq(stagedFrames.largest(frames,frame,1600,Map.of(),true).produced(),128);
        eq(pack.get(0).getCount(),64);eq(pack.get(1).getCount(),64);
        // Only a confirmed order quantity above the private floor may be staged.
        pack.set(1,new ItemStack(Items.COBBLESTONE,64));
        original[1]=new ItemStack(Items.COBBLESTONE,10);
        var mixed=before.afterDelivery(Map.of(frame,64,"minecraft:cobblestone",64),Catalog::id);
        eq(mixed.largest(frames,frame,1600,Map.of(),true).produced(),128);
        eq(mixed.fits(frames.plan(frame,129,Map.of(),true)),false);
        eq(original[1].getCount(),10);eq(pack.get(1).getCount(),64);
        original[0]=new ItemStack(Items.ITEM_FRAME,1);
        eq(before.afterDelivery(Map.of(frame,64,"minecraft:cobblestone",64),Catalog::id)
                .largest(frames,frame,1600,Map.of(),true).produced(),smaller);
        eq(before.afterDelivery(Map.of("minecraft:stick",64),Catalog::id)
                .largest(frames,frame,1600,Map.of(),true).produced(),smaller);
        section("inventory-limited craft batches");
    }
    static ItemStack shulker(List<ItemStack> items) {
        var box=new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(items));
        return box;
    }
    static void packingRoom() {
        String stone="minecraft:stone", pearl="minecraft:ender_pearl", bucket="minecraft:water_bucket";
        var stones=new ItemStack(Items.STONE);
        var pearls=new ItemStack(Items.ENDER_PEARL);
        var water=new ItemStack(Items.WATER_BUCKET);
        var slots=new ArrayList<>(Collections.nCopies(27,new ItemStack(Items.GLASS,64)));
        slots.set(0,stones.copyWithCount(32));
        eq(Shipping.roomAfterReady(slots,Map.of(pearl,64,stone,5),stone,stones),27);
        var named=stones.copy();
        named.set(DataComponents.CUSTOM_NAME,Component.literal("named"));
        eq(Shipping.roomAfterReady(slots,Map.of(),stone+"|named",named),0);
        slots.set(0,named.copyWithCount(32));
        eq(Shipping.roomAfterReady(slots,Map.of(),stone,stones),0);
        eq(Shipping.roomAfterReady(slots,Map.of(pearl,1),stone+"|named",named),32);

        slots.set(0,stones.copyWithCount(32));
        slots.set(1,pearls.copyWithCount(12));
        slots.set(2,ItemStack.EMPTY);
        slots.set(3,ItemStack.EMPTY);
        // Four pearls merge. Overflow claims an empty slot in units of 16.
        eq(Shipping.roomAfterReady(slots,Map.of(pearl,4,bucket,1),stone,stones),96);
        eq(Shipping.roomAfterReady(slots,Map.of(pearl,5,bucket,1),stone,stones),32);
        eq(Shipping.roomAfterReady(slots,Map.of(bucket,3),pearl,pearls),4);
        eq(Shipping.roomAfterReady(slots,Map.of(stone,64,pearl,4),bucket,water),1);
        eq(Shipping.roomAfterReady(List.of(),Map.of(),bucket,water),27);
        section("mixed packing capacity");
    }
    static void projectionCases() {
        String stone="minecraft:stone", pearl="minecraft:ender_pearl", bucket="minecraft:water_bucket";
        String slab="minecraft:stone_slab", named=stone+"|named", skipped="minecraft:cobblestone";
        var ticket=new Ticket(Map.of(stone,new Line(1728,5,1733,""),pearl,new Line(900,0,900,""),
                bucket,new Line(55,0,55,""),slab,new Line(1728,0,1728,""),
                named,new Line(1728,0,1728,""),skipped,new Line(1728,0,1728,"")),Map.of());
        var projection=new Order(ticket,"全部 · test.litematic");
        var registered=Set.of(stone,pearl,bucket,named,skipped);
        projection.issues.put(skipped,"skipped source");
        eq(Freight.projectionCases(projection,Map.of(),registered::contains),Map.of(stone,1,pearl,2,bucket,2));
        eq(Freight.projectionCases(projection,Map.of(),id->false),Map.of());
        for (String source:List.of(Preview.CUSTOM,Preview.RENAME))
            eq(Freight.projectionCases(new Order(ticket,source),Map.of(),id->true),Map.of());

        // Each count contributes one item, so omitting any of the six leaves a full case.
        projection.boxed=Map.of(stone,1);
        projection.deposit(new P(1,1,1),0);
        projection.boxed=Map.of(stone,1);
        projection.transit.put(stone,1);
        projection.staged.put(stone,1);
        projection.skipGoods("skipped parcel",Map.of(stone,1));
        eq(Freight.projectionCases(projection,Map.of(),registered::contains),Map.of(stone,1,pearl,2,bucket,2));
        eq(Freight.projectionCases(projection,Map.of(stone,1),registered::contains),Map.of(pearl,2,bucket,2));
        section("projection full case reservations");
    }
    static void bulkAndStation() {
        String stone="minecraft:stone", slab="minecraft:stone_slab", pearl="minecraft:ender_pearl";
        int unit=Freight.unit(stone);
        eq(unit,1728);eq(Freight.unit(pearl),432);
        var contents=new ArrayList<>(Collections.nCopies(27,new ItemStack(Items.STONE,64)));
        var full=shulker(contents);
        var pearls=shulker(Collections.nCopies(27,new ItemStack(Items.ENDER_PEARL,16)));
        var partial=shulker(contents.subList(0,26));
        contents.set(19,new ItemStack(Items.STONE,63));
        var shortBox=shulker(contents);
        contents.set(19,new ItemStack(Items.COBBLESTONE,64));
        var mixed=shulker(contents);
        contents.set(19,new ItemStack(Items.STONE,64));contents.get(19).set(DataComponents.CUSTOM_NAME,Component.literal("only one"));
        eq(Slots.fullCase(shulker(contents)),"");
        eq(Slots.fullCase(full),stone);eq(Slots.fullCase(partial),"");eq(Slots.fullCase(mixed),"");
        eq(Slots.cases(List.of(full,partial,shortBox,mixed,full,pearls,new ItemStack(Items.STONE,64))),
                Map.of(stone,3456,pearl,432));
        var wh=new Warehouse();
        var at=new P(0,64,0);
        wh.register(new Area(Mode.BULK,at,new P(9,64,0)));
        var boxes=new ScanTarget(new Node(at,null),Mode.BULK);
        var supply=new ScanTarget(new Node(new P(2,64,0),null),Mode.BULK);
        wh.record(boxes,Map.of(stone,2*unit),true);
        eq(CollectionRun.looseSource(wh,stone,false),null);
        eq(CollectionRun.looseSource(wh,stone,true),null);
        eq(BoxRun.canBorrow(wh.shelves.get(at)),false);
        wh.record(supply,Map.of(stone,1));
        eq(CollectionRun.looseSource(wh,stone,false).node(),supply.node());
        eq(CollectionRun.looseSource(wh,stone,true).node(),supply.node());
        eq(BoxRun.canBorrow(wh.byItem(stone)),false);
        eq(BoxRun.canBorrow(new Shelf(supply.node(),Mode.NORMAL,stone,unit,false,"")),true);
        wh.record(new ScanTarget(new Node(new P(3,64,0),null),Mode.BULK),Map.of(stone,unit),true);
        wh.record(new ScanTarget(new Node(new P(4,64,0),null),Mode.BULK),Map.of(pearl,432),true);
        eq(wh.byItem(stone).node(),supply.node());eq(wh.cases(stone).size(),2);
        eq(StationPlan.feeds(Map.of(stone,unit-1),wh),Map.of());
        eq(StationPlan.feeds(Map.of(stone,unit),wh),Map.of(stone,1));
        eq(StationPlan.feeds(Map.of(stone,unit*2+15,pearl,800),wh),Map.of(stone,2,pearl,1));
        eq(StationPlan.feeds(Map.of(stone,unit*20),wh),Map.of(stone,20));
        wh.record(boxes,Map.of(),true);eq(wh.cases(stone).size(),2);
        wh.record(new ScanTarget(new Node(new P(3,64,0),null),Mode.BULK),Map.of(),true);
        eq(wh.cases(stone).size(),2);
        eq(StationPlan.feeds(Map.of(stone,unit*20+1),wh),Map.of(stone,20));
        eq(CollectionRun.looseSource(wh,stone,false).node(),supply.node());
        eq(wh.record(boxes,Map.of(pearl,432),true).startsWith("冲突"),true);
        eq(wh.cases(stone).size(),1);
        eq(wh.registeredCases(stone).size(),2);
        wh.record(boxes,Map.of(stone,unit),true);
        eq(wh.cases(stone).size(),2);
        eq(new Shelf(boxes.node(),Mode.BULK,stone,0,false,"没有纯满盒",true).caseSource(),true);
        eq(new Shelf(boxes.node(),Mode.BULK,stone,0,true,"",true).caseSource(),false);
        eq(new Data.Config().refillMillis,4000);
        eq(BootCare.BATCH,10);eq(ExperienceRun.BATCH,5);
        var boots=new ItemStack(Items.IRON_BOOTS);
        boots.setDamageValue(boots.getMaxDamage()-1);eq(BootCare.low(boots),false);
        boots.setDamageValue(boots.getMaxDamage()/5);eq(BootCare.repaired(boots),true);
        boots.setDamageValue(boots.getMaxDamage()/5+1);eq(BootCare.repaired(boots),false);
        eq(Data.JSON.fromJson("{}",Warehouse.class).station.complete(),false);
        Station station=wh.station;
        station.input1=Node.pair(at,new P(1,64,0));station.stand=new P(1,64,0);
        bad(station::validate);station.stand=new P(1,65,0);
        station.box1=new P(11,64,0);station.box2=new P(12,64,0);station.box3=new P(13,64,0);
        station.input2=new Node(new P(11,65,0),null);station.output=new Node(new P(12,65,0),null);
        station.note=new P(13,65,0);station.table=new P(14,65,0);station.cutter=new P(15,65,0);
        eq(station.complete(),true);eq(wh.excluded(new Node(new P(1,64,0),null)),true);
        wh.prune();eq(wh.shelves.containsKey(at),false);
        eq(StationPlan.large(4*unit,unit,0,0),false);
        eq(StationPlan.large(4*unit+1,unit,0,0),true);
        eq(StationPlan.large(5*unit,unit,unit,0),false);
        eq(StationPlan.large(4*432+1,432,0,0),true);
        eq(StationPlan.large(1,unit,0,0,0),true);
        eq(StationPlan.large(8*unit,unit,unit-10,10,7),false);
        eq(StationPlan.large(8*unit+1,unit,unit-10,10,7),true);
        var bag=inventory(12);
        var cut=new Recipe("cut",slab,2,Tool.CUTTER,List.of(List.of(stone)));
        var supplies=Map.of(stone,normal(3*unit),slab,normal(10*unit));
        var planner=new Planner(Map.of(slab,List.of(cut)),Set.of(Tool.CUTTER),supplies,Map.of(),Set.of());
        var program=new StationPlan(slab,5*unit+1,planner,bag,bag.toArray(ItemStack[]::new),8,Map.of());
        while (program.next()) {}
        eq(program.produced,5*unit+1);eq(program.materials,Map.of(stone,4321));
        eq(program.batches.size()>5,true);
        var limited=new StationPlan(slab,9*unit,planner,bag,bag.toArray(ItemStack[]::new),8,Map.of());
        while (limited.next()) {}
        eq(limited.produced,6*unit);eq(limited.materials,Map.of(stone,3*unit));
        var receipts=new StationOutput();
        receipts.begin(List.of(full,ItemStack.EMPTY,ItemStack.EMPTY));
        receipts.expect(full,Slots.contents(full),Map.of(stone,unit));
        eq(receipts.verify(List.of(full,ItemStack.EMPTY,ItemStack.EMPTY)),false);
        try {receipts.verify(List.of(full,full,full));throw new AssertionError("ambiguous delivery");}
        catch (IllegalStateException ok) {n++;}
        eq(receipts.verify(List.of(full,ItemStack.EMPTY,full)),true);
        eq(receipts.pending.keySet(),Set.of(2));
        receipts.expect(partial,Slots.contents(partial),Map.of(stone,26*64));
        eq(receipts.verify(List.of(full,partial,full)),true);eq(receipts.space(),false);
        receipts.picked(1,12);eq(receipts.carried.get(12).counts(),Map.of(stone,26*64));
        receipts.check(List.of(full,ItemStack.EMPTY,full));
        var order=new Order(new Ticket(Map.of(stone,new Line(unit*2+3,0,unit*2+3,"")),Map.of()),"demo");
        order.transit.put(stone,unit);order.boxed=Map.of(stone,unit);
        eq(order.need(stone,Map.of()),3);eq(order.toStore(),2L*unit+3);
        order.deposit(at,0);eq(order.need(stone,Map.of()),3);
        order.skipGoods("跳过在途成品盒",order.transit);order.transit.clear();
        eq(order.need(stone,Map.of()),3);eq(order.toStore(),(long)unit+3);
        eq(order.progress(stone,Map.of()).missing(),unit+3);
        eq(order.stored,Map.of(stone,unit));eq(order.boxes.size(),1);
        eq(order.report("测试",Map.of(),"").contains("未计入库"),true);
        eq(limited.shortfalls(),Set.of(stone));
        receipts.reset();eq(receipts.empty(),true);
        section("bulk cases, station feeds, output receipts");
    }
    static void fastCraft() {
        String log="minecraft:oak_log",planks="minecraft:oak_planks";
        var recipe=new Recipe("planks",planks,4,Tool.TABLE,List.of(List.of(log),List.of()));
        var run=new Make(recipe,List.of(log,""),160);
        var next=new Make(recipe,run.inputs(),96);
        var shortRun=new Make(recipe,run.inputs(),32);
        var oak=new ItemStack(Items.OAK_LOG,64);
        var full=List.of(oak,ItemStack.EMPTY);
        eq(Workshop.matchesRefill(run,next,full,full),true);
        eq(Workshop.matchesRefill(run,next,full,List.of(oak.copyWithCount(12),ItemStack.EMPTY)),true);
        eq(Workshop.matchesRefill(run,shortRun,full,full),true);
        eq(BatchSpace.gridLimit(shortRun),32);
        eq(Workshop.matchesRefill(run,null,full,full),false);
        eq(Workshop.matchesRefill(run,next,full,List.of(ItemStack.EMPTY,ItemStack.EMPTY)),false);
        eq(Workshop.matchesRefill(run,next,full,List.of(oak,oak)),false);
        eq(Workshop.matchesRefill(run,next,full,List.of(new ItemStack(Items.BIRCH_LOG),ItemStack.EMPTY)),false);
        var custom=oak.copy();custom.set(DataComponents.CUSTOM_NAME,Component.literal("private"));
        eq(Workshop.matchesRefill(run,next,full,List.of(custom,ItemStack.EMPTY)),false);
        eq(Workshop.matchesRefill(run,new Make(recipe,List.of("minecraft:birch_log",""),12),full,full),false);
        var cut=new Recipe("cut",planks,4,Tool.CUTTER,recipe.slots());
        eq(Workshop.matchesRefill(run,new Make(cut,run.inputs(),40),full,full),false);
        var remainder=new Make(recipe,List.of("minecraft:milk_bucket",""),2);
        var buckets=List.of(new ItemStack(Items.MILK_BUCKET),ItemStack.EMPTY);
        eq(Workshop.matchesRefill(remainder,remainder,buckets,buckets),false);
        var ing=new Make(recipe,List.of(log,log),64);
        eq(Workshop.matchesRefill(ing,ing,List.of(oak,oak),full),true);
        section("fast crafting, refill and tail guards");
    }
    static void projectionAndMeals() {
        String rock="minecraft:cobblestone",ice="minecraft:ice",water="minecraft:water_bucket";
        var needs=Map.of(rock,184,ice,4,water,8);
        var actual=ProjectionStock.contents(List.of(new ItemStack(Items.COBBLESTONE,27),
                shulker(List.of(new ItemStack(Items.COBBLESTONE,64),new ItemStack(Items.ICE,5))),
                shulker(List.of(new ItemStack(Items.COBBLESTONE,4),new ItemStack(Items.WATER_BUCKET))),
                new ItemStack(Items.WATER_BUCKET),new ItemStack(Items.ICE,1)));
        eq(actual,Map.of(rock,95,ice,6,water,2));
        eq(ProjectionStock.missing(needs,actual,false),Map.of(rock,89,water,6));
        eq(ProjectionStock.missing(needs,actual,true),Map.of(rock,89,ice,4));
        eq(ProjectionStock.missing(needs,Map.of(),true),Map.of(rock,184,ice,12));
        eq(ProjectionStock.missing(needs,Map.of(rock,200,water,8,ice,4),true),Map.of());
        eq(ProjectionStock.missing(needs,Map.of(rock,200,water,12,ice,1),true),Map.of(ice,3));
        eq(ProjectionStock.missing(needs,Map.of(rock,200,ice,12),true),Map.of());
        var steak=new ItemStack(Items.COOKED_BEEF,6);
        eq(Meal.nutrition(steak),8);
        eq(Meal.nutrition(new ItemStack(Items.POISONOUS_POTATO)),0);
        eq(Meal.nutrition(ItemStack.EMPTY),0);
        var privateFood=new ItemStack[]{steak.copyWithCount(2),steak.copyWithCount(4),ItemStack.EMPTY};
        var planned=new ItemStack[]{steak.copyWithCount(5),steak.copyWithCount(4),new ItemStack(Items.STONE,10)};
        var live=List.of(steak.copyWithCount(7),ItemStack.EMPTY,new ItemStack(Items.STONE,10));
        var protectedFood=Cargo.mealFloor(privateFood,planned,live,steak,ItemStack.EMPTY,2);
        eq(protectedFood[0].getCount(),4);eq(Cargo.delta(protectedFood[0],live.get(0)),3);
        eq(protectedFood[2].isEmpty(),true);
        eq(Cargo.mealFloor(privateFood,planned,live,steak,ItemStack.EMPTY,1),null);
        eq(Cargo.mealFloor(privateFood,planned,List.of(steak.copyWithCount(7),ItemStack.EMPTY,
                new ItemStack(Items.STONE,9)),steak,ItemStack.EMPTY,2),null);
        eq(Cargo.mealFloor(privateFood,planned,List.of(steak.copyWithCount(2),ItemStack.EMPTY,
                new ItemStack(Items.STONE,10)),steak,ItemStack.EMPTY,7),null);
        var refill=Cargo.mealFloor(privateFood,planned,List.of(steak.copyWithCount(12),ItemStack.EMPTY,
                new ItemStack(Items.STONE,10)),steak,ItemStack.EMPTY,2);
        eq(refill[0].getCount(),9);
        section("projection stock, ice and meal refills");
    }
    static void mixedWarehouse() {
        var start=new P(0,64,0);
        var first=Node.pair(start,new P(1,64,0));
        var second=new Node(new P(2,64,0),null);
        var bulk=new Node(new P(3,64,0),null);
        var area=new Area(Mode.NORMAL,start,second.p());
        String cobble="minecraft:cobblestone",glass="minecraft:glass",sand="minecraft:sand";
        var original=new Warehouse();
        original.register(area);
        var firstTarget=new ScanTarget(first,Mode.NORMAL);
        var secondTarget=new ScanTarget(second,Mode.NORMAL);
        original.record(firstTarget,Map.of(cobble,4));
        String legacyJson=Data.JSON.toJson(original);
        eq(legacyJson.contains("\"additional\""),false);
        var wh=Data.JSON.fromJson(legacyJson,Warehouse.class);
        wh.migrateScans();
        eq(wh.scanMarks.get(area).green(),true);
        eq(wh.normalCount(cobble,false),4);
        eq(wh.normalCount(cobble,true),4);
        eq(wh.normalSources(cobble).getFirst().node(),first);
        eq(wh.record(secondTarget,Map.of(cobble,9),false,false).startsWith("冲突"),true);
        eq(wh.record(secondTarget,Map.of(cobble,9,glass,5),false,false).startsWith("冲突"),true);
        eq(wh.normalCount(cobble,false),4);
        eq(wh.record(secondTarget,Map.of(cobble,9,glass,5),false,true).startsWith("成功"),true);
        eq(wh.normalCount(cobble,true),13);
        eq(wh.normalCount(glass,true),5);
        eq(wh.normalCount(cobble,false),0);
        eq(wh.normalCount(glass,false),0);
        eq(wh.normalSources(cobble).stream().map(Shelf::node).collect(java.util.stream.Collectors.toSet()),
                Set.of(first,second));
        eq(wh.record(new ScanTarget(bulk,Mode.BULK),Map.of(cobble,1728,glass,1728),true,true)
                .startsWith("冲突"),true);
        wh.record(secondTarget,Map.of(cobble,6,sand,8),false,true);
        eq(wh.normalSources(glass),List.of());
        eq(wh.normalCount(sand,true),8);
        eq(wh.normalCount(cobble,true),10);
        wh.warn(second,"断供");
        eq(wh.normalCount(cobble,true),4);
        eq(wh.normalCount(sand,true),0);
        wh.observe(second,Map.of(sand,8));
        eq(wh.normalCount(cobble,true),4);
        eq(wh.normalSources(cobble).stream().filter(s->s.node().equals(second)).findFirst().orElseThrow().quantity(),0);
        eq(wh.normalCount(sand,true),8);
        var restored=Data.JSON.fromJson(Data.JSON.toJson(wh),Warehouse.class);
        eq(restored.normalSources(cobble).size(),2);
        eq(restored.normalCount(sand,true),8);
        restored.register(new Area(Mode.STORE,second.p(),second.p()));
        eq(restored.normalSources(cobble).size(),1);
        eq(restored.normalCount(cobble,false),4);
        eq(restored.normalSources(sand),List.of());
        section("mixed warehouse migration and reconfiguration");
    }
    static void releases() {
        String payload="""
                [
                  {"tag_name":"v1.9.0","draft":true,"assets":[{"name":"AutoStock-1.9.0-MC26.3.jar"}]},
                  {"tag_name":"v1.8.0","prerelease":true,"assets":[{"name":"AutoStock-1.8.0-MC26.3.jar"}]},
                  {"tag_name":"v1.7.0","assets":[{"name":"AutoStock-1.7.0-MC26.2.jar"}]},
                  {"tag_name":"v1.6.0-rc.2","assets":[{"name":"AutoStock-1.6.0-rc.2-MC26.3.jar"}]},
                  {"tag_name":"v1.5.0","assets":[{"name":"AutoStock-1.5.0-MC26.3.zip"},{"name":"AutoStock-1.3.0-MC26.3.jar"}]},
                  {"tag_name":"v1.4.9","assets":[{"name":"AutoStock-1.4.9-MC26.3.jar"}]},
                  {"tag_name":"v1.4.10","body":"Mixed storage fixes","assets":[
                    {"name":"AutoStock-1.4.10-MC26.3.jar"},{"name":"AutoStock-1.4.10-MC26.1.jar"}]}
                ]
                """;
        var latest=Updates.select(payload,"1.4.2","26.3").orElseThrow();
        eq(latest.version(),"1.4.10");
        eq(latest.notes(),"Mixed storage fixes");
        eq(latest.page().toString(),"https://github.com/leaf452/AutoStock/releases/tag/v1.4.10");
        eq(latest.asset(),"AutoStock-1.4.10-MC26.3.jar");
        eq(Updates.select(payload,"1.4.10","26.3"),Optional.empty());
        eq(Updates.select(payload,"1.4.11","26.3"),Optional.empty());
        eq(Updates.compare(payload,"1.4.11","26.3").message().contains("当前安装的版本更高"),true);
        eq(Updates.compare(payload,"1.4.10","26.3").message().contains("已是最新版"),true);
        eq(Updates.select(payload,"1.4.2","26.1.2").orElseThrow().asset(),"AutoStock-1.4.10-MC26.1.jar");
        eq(Updates.select(payload,"1.4.2","1.21.11"),Optional.empty());
        eq(Updates.compare(payload,"1.4.2","1.21.11").message().contains("未找到"),true);
        bad(()->Updates.select("{}", "1.4.2", "26.3"));
        section("compatible stable releases, offline JSON");
    }
    static void servuxSnapshots(RegistryAccess registries) {
        var pos=new BlockPos(29,85,-10);
        String type="minecraft:barrel";
        var tag=new CompoundTag();
        tag.putString("id",type);
        tag.putInt("x",pos.getX());tag.putInt("y",pos.getY());tag.putInt("z",pos.getZ());
        var stack=new ItemStack(Items.COBBLESTONE,9);
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("supply"));
        var ops=registries.createSerializationContext(NbtOps.INSTANCE);
        var stored=(CompoundTag)ItemStack.CODEC.encodeStart(ops,stack).result().orElseThrow();
        stored.putByte("Slot",(byte)4);
        var items=new ListTag();
        items.add(stored);
        tag.put("Items",items);
        var snapshot=ServuxQuery.decode(tag,pos,type,27,registries);
        eq(snapshot.size(),27);
        eq(ItemStack.matches(snapshot.get(4),stack),true);
        var mixedBox=shulker(List.of(stack,new ItemStack(Items.GHAST_TEAR,11)));
        var inBox=(CompoundTag)ItemStack.CODEC.encodeStart(ops,mixedBox).result().orElseThrow();
        inBox.putByte("Slot",(byte)9);
        items.add(inBox);
        eq(Slots.supply(ServuxQuery.decode(tag,pos,type,27,registries),Mode.NORMAL),
                Map.of("minecraft:cobblestone",18,"minecraft:ghast_tear",11));
        items.removeLast();
        eq(snapshot.stream().filter(ItemStack::isEmpty).count(),26L);
        eq(ServuxQuery.decode(tag,pos.offset(1,0,0),type,27,registries),null);
        eq(ServuxQuery.decode(tag,pos,"minecraft:chest",27,registries),null);
        eq(ServuxQuery.decode(tag,pos,type,4,registries),null);
        items.add(stored.copy());
        eq(ServuxQuery.decode(tag,pos,type,27,registries),null);
        items.removeLast();
        stored.remove("id");
        eq(ServuxQuery.decode(tag,pos,type,27,registries),null);
        items.clear();
        eq(ServuxQuery.decode(tag,pos,type,27,registries).stream().allMatch(ItemStack::isEmpty),true);
        tag.putString("LootTable","minecraft:chests/simple_dungeon");
        eq(ServuxQuery.decode(tag,pos,type,27,registries),null);
        tag.remove("LootTable");
        tag.remove("Items");
        eq(ServuxQuery.decode(tag,pos,type,27,registries),null);
        eq(new ServuxQuery(null,null).available(),false);
        eq(new ServuxQuery(null,null).offer(new Node(P.of(pos),null)),false);
        section("Servux snapshots and unavailable fallback");
    }
    static void vanilla() throws Exception {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var files=net.minecraft.world.level.storage.LevelStorageSource.createDefault(Path.of("tests","scratch"))
                .createAccess("World"+System.currentTimeMillis());
        var server=net.minecraft.gametest.framework.GameTestServer.create(Thread.currentThread(),files,
                net.minecraft.server.packs.repository.ServerPacksSource.createPackRepository(files),
                Optional.empty(),false,1);
        var init=server.getClass().getDeclaredMethod("initServer");
        init.setAccessible(true);
        init.invoke(server);
        try {
        mixedWarehouse();
        servuxSnapshots(server.overworld().registryAccess());
        bulkAndStation();
        packingRoom();
        projectionCases();
        projectionAndMeals();
        fastCraft();
        var base=new ItemStack(Items.COBBLESTONE,12);
        var live=base.copyWithCount(18);
        eq(Cargo.delta(base,live),6);eq(Cargo.delta(base,base.copyWithCount(10)),-1);
        var named=live.copy();named.set(DataComponents.CUSTOM_NAME,Component.literal("mine"));
        eq(Cargo.delta(base,named),-1);
        var items=new ArrayList<ItemStack>();
        items.add(new ItemStack(Items.COBBLESTONE,60));
        for (int i=1;i<27;i++) items.add(new ItemStack(Items.GLASS,64));
        eq(items.stream().mapToInt(s->Slots.room(s,live)).sum(),4);
        var box=new ItemStack(Items.SHULKER_BOX);box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(items));
        eq(Slots.boxMatches(box,box,items),true);
        items.set(0,live);eq(Slots.boxMatches(box,box,items),false);
        eq(Items.SHULKER_BOX.canFitInsideContainerItems(),false);
        eq(Catalog.size("minecraft:ender_pearl"),16);
        eq(Catalog.size("minecraft:iron_pickaxe"),1);
        for (String id:defaultIgnore()) eq(Catalog.box(Catalog.stack(id)),true);
        Catalog.loadGameRecipes();
        var rec=Catalog.class.getDeclaredField("vanilla");rec.setAccessible(true);
        var m=(Map<?,?>)rec.get(null);
        eq(m.containsKey("stone_stairs.json"),true);eq(m.containsKey("furnace.json"),true);
        System.out.println("Loaded "+m.size()+" built-in recipes");
        var book=new Catalog.Book();
        book.addCutters(server.overworld());
        m.forEach((name,obj)->book.fromFile(name.toString(),(com.google.gson.JsonObject)obj));
        var choices=Choices.list(book.recipes);
        capacity(book);
        System.out.println("Grouped "+choices.values().stream().filter(Choices.Entry::grouped).map(e->e.family).toList());
        for(String type:List.of("wool","wool_slab","wool_stairs","carpet","bed","stained_glass_pane","harness","cushion","bundle","shulker_box")) {
            var entry=choices.get("minecraft:red_"+type);
            eq(entry.grouped(),true);eq(entry.members.size(),16);eq(choices.containsKey("minecraft:blue_"+type),false);
            eq(entry.category(),Choices.Category.COLORS_16);
            eq(entry.members.stream().filter(choices::containsKey).count(),1L);
        }
        eq(choices.get("minecraft:red_dye").category(),Choices.Category.DYES);
        eq(choices.get("minecraft:furnace").category(),Choices.Category.WORK);
        eq(choices.get("minecraft:crafting_table").category(),Choices.Category.WORK);
        eq(choices.get("minecraft:oak_planks").category(),Choices.Category.WOOD);
        eq(choices.get("minecraft:mossy_cobblestone").category(),Choices.Category.STONE);
        eq(choices.values().stream().filter(e->e.members.contains("minecraft:quartz_stairs")).findFirst().orElseThrow().category(),Choices.Category.STONE);
        materials(book,choices);
        eq(choices.get("minecraft:red_cushion").preferred,"minecraft:red_wool_slab");
        var choice=choices.get("minecraft:red_wool_slab");
        var custom=new HashMap<String,Preference>();
        for (String type:List.of("bundle","shulker_box")) {
            var group=choices.get("minecraft:red_"+type);
            eq(group.options.size(),17);
            eq(group.preferred,"minecraft:"+type);
            custom.put(group.members.getFirst(),new Preference(group.options.getLast()));
            eq(group.shared(custom),null);
            for (String baseId:group.options) {
                Preference selected=new Preference(baseId);
                group.choose(custom,selected);
                eq(group.shared(custom),selected);
                for (String color:Choices.COLORS) {
                    String target=Choices.color(color,type),dye=Choices.color(color,"dye");
                    String use=baseId.equals(target)?group.preferred:baseId;
                    eq(custom.get(target).item(),use);
                    var supply=Map.of(use,normal(1),dye,normal(1));
                    var result=new Planner(book.recipes,Set.of(Tool.TABLE),supply,custom,Set.of()).plan(target,1,Map.of());
                    eq(result.take(),Map.of(use,1,dye,1));
                    eq(result.make().size(),1);
                }
            }
            group.reset(custom);eq(custom.isEmpty(),true);
        }
        for (String color:Choices.COLORS) {
            String wool=Choices.color(color,"wool"),slab=Choices.color(color,"wool_slab"),dye=Choices.color(color,"dye");
            var stock=Map.of(wool,normal(3),dye,normal(1));
            choice.choose(custom,new Preference("minecraft:red_wool"));
            var direct=new Planner(book.recipes,Set.of(Tool.TABLE),stock,custom,Set.of()).plan(slab,2,Map.of());
            eq(direct.take(),Map.of(wool,3));eq(direct.produced(),2);
            choice.choose(custom,new Preference("minecraft:white_wool_slab"));
            if (!color.equals("white")) {
                var supply=Map.of(wool,normal(3),dye,normal(1),"minecraft:white_wool_slab",normal(1));
                var dyed=new Planner(book.recipes,Set.of(Tool.TABLE),supply,custom,Set.of()).plan(slab,1,Map.of());
                eq(dyed.take(),Map.of("minecraft:white_wool_slab",1,dye,1));
            } else eq(custom.get(slab).item(),wool);
        }
        choice.reset(custom);eq(custom.isEmpty(),true);
        var logs=new ItemStack(Items.BIRCH_LOG,16);
        var planks=new ItemStack(Items.BIRCH_PLANKS,4);
        var start=new CraftBalance(List.of(base,logs),List.of(logs));
        for (int i=1;i<=16;i++) {
            var after=new CraftBalance(List.of(planks.copyWithCount(i*4),base),List.of(logs.copyWithCount(32-i)));
            eq(start.applications(after,List.of(logs),planks,16),i);
            eq(start.applications(after,List.of(logs),planks,i-1),-1);
        }
        var foreign=new CraftBalance(List.of(planks,logs,base,new ItemStack(Items.STICK)),List.of(logs.copyWithCount(15)));
        eq(start.applications(foreign,List.of(logs),planks,16),-1);
        var changed=new CraftBalance(List.of(planks,logs,named),List.of(logs.copyWithCount(15)));
        eq(start.applications(changed,List.of(logs),planks,16),-1);
        var milk=new ItemStack(Items.MILK_BUCKET);
        var cake=new ItemStack(Items.CAKE);
        var bottles=new CraftBalance(List.of(),List.of(milk));
        eq(bottles.applications(new CraftBalance(List.of(cake),List.of(new ItemStack(Items.BUCKET))),List.of(milk),cake,1),1);
        eq(bottles.applications(new CraftBalance(List.of(cake),List.of()),List.of(milk),cake,1),-1);
        var protect=CraftBalance.protect(new ItemStack[]{base,ItemStack.EMPTY},List.of(base.copyWithCount(5),base));
        eq(protect[0].getCount(),5);eq(protect[1].getCount(),7);
        section("26.3 item components & recipes");
        } finally { server.close(); }
    }
    static void materials(Catalog.Book book,Map<String,Choices.Entry> choices) {
        var defaults=Choices.effective(book,Map.of());
        eq(Choices.PRESETS.size(),51);
        Choices.PRESETS.forEach((id,pref)->eq(defaults.get(id),pref));
        eq(Choices.effective(book,Choices.PRESETS),defaults);
        var groups=new HashMap<String,MaterialGroup>();
        var seen=new HashSet<String>();
        for (var choice:choices.values()) {
            for (var member:choice.members) eq(seen.add(member),true);
            if (!(choice instanceof MaterialGroup group)) continue;
            groups.put(group.family,group);
            eq(group.custom(Choices.PRESETS),false);
            for (String option:group.options) {
                var updates=new HashMap<String,Preference>();
                group.choose(updates,new Preference(option));
                eq(updates.size(),group.paths.get(option).size());
                updates.forEach((output,pref)->eq(book.recipes.get(output).stream().anyMatch(r->r.allows(pref.item())),true));
                if (updates.size()==group.products.size()) eq(group.shared(updates),new Preference(option));
                group.reset(updates);eq(updates.isEmpty(),true);
            }
        }
        for (String name:List.of("blackstone","cobblestone","stone_brick","deepslate","tuff","copper","waxed_copper","stone_tool","wooden_tool"))
            eq(groups.containsKey(name),true);
        var wax=groups.get("waxed_copper");
        eq(wax.options.size(),2);
        eq(wax.members.size(),24);
        var cfg=new HashMap<String,Preference>();
        String stairs="minecraft:waxed_oxidized_cut_copper_stairs",plain="minecraft:oxidized_cut_copper_stairs",
                block="minecraft:waxed_oxidized_copper",honey="minecraft:honeycomb";
        var tools=Set.of(Tool.TABLE,Tool.CUTTER);
        var stock=Map.of(plain,normal(1),block,normal(1),honey,normal(1));
        wax.choose(cfg,new Preference(honey));
        eq(cfg.size(),24);
        eq(new Planner(book.recipes,tools,stock,cfg,Set.of()).plan(stairs,1,Map.of()).take(),Map.of(plain,1,honey,1));
        wax.choose(cfg,new Preference("minecraft:waxed_copper_block"));
        eq(wax.shared(cfg),new Preference("minecraft:waxed_copper_block"));
        eq(new Planner(book.recipes,tools,stock,cfg,Set.of()).plan(stairs,1,Map.of()).take(),Map.of(block,1));
        String cyan="minecraft:cyan_dye",blue="minecraft:blue_dye",green="minecraft:green_dye",plant="minecraft:pitcher_plant";
        var dye=choices.get(cyan);
        eq(dye.options.size(),2);
        eq(Set.copyOf(dye.options),Set.of(blue+"+"+green,plant));
        var mixed=new Preference(blue+"+"+green);
        eq(Choices.effective(book,Map.of(cyan,new Preference(green))).get(cyan),mixed);
        var dyes=Map.of(blue,normal(1),green,normal(1),plant,normal(1));
        dye.choose(cfg,mixed);
        eq(new Planner(book.recipes,tools,dyes,cfg,Set.of()).plan(cyan,2,Map.of()).take(),Map.of(blue,1,green,1));
        dye.choose(cfg,new Preference(plant));
        eq(new Planner(book.recipes,tools,dyes,cfg,Set.of()).plan(cyan,2,Map.of()).take(),Map.of(plant,1));
        section("grouped materials, PCL defaults and compound routes");
    }
    public static void main(String[] args) throws Exception {
        if (args.length==1 && args[0].equals("ledger")) {ledger();return;}
        if (args.length==1 && args[0].equals("planner")) {planner();return;}
        try {
            rules();planner();priorities();warehouse();roads();optionsAndRoutes();themes();releases();transfer();inventoryProjection();splits();ledger();vanilla();section("ALL");
        } catch (Throwable failure) {
            failure.printStackTrace();System.exit(1);
        }
    }
}
