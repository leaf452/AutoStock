package com.yg.autostock;

import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.*;
import net.minecraft.core.component.DataComponents;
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
        var file=Transfer.export(data,true,false);
        var parsed=Transfer.read(file,data.dimension);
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
        var backup=Transfer.install(local,parsed,true);
        eq(local.cfg.noCraft,data.cfg.noCraft);
        eq(local.cfg.renamed,Map.of("minecraft:stone|本地",1));eq(local.cfg.custom,Map.of("minecraft:stone",7));
        eq(local.world.depot.shelves,wh.shelves);
        Transfer.install(local,Transfer.read(backup,local.dimension),true);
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
        section("inventory-limited craft batches");
    }
    static ItemStack shulker(List<ItemStack> items) {
        var box=new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(items));
        return box;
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
        bulkAndStation();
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
            rules();planner();priorities();warehouse();roads();transfer();inventoryProjection();splits();ledger();vanilla();section("ALL");
        } catch (Throwable failure) {
            failure.printStackTrace();System.exit(1);
        }
    }
}
