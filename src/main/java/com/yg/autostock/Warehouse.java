package com.yg.autostock;

import java.util.*;
import java.util.function.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;

final class Warehouse {
    enum Mode {
        BULK("大宗物品"), NORMAL("普通物品"), MACHINE("手动打包机"),
        TABLE("工作台"), CUTTER("切石机"), STORE("储存区"), FOOD("食物点"),
        ROAD("灵魂土道路"), ANVIL("铁砧"), XP("附魔之瓶");
        final String text;
        Mode(String text) { this.text=text; }
        boolean point() { return this==TABLE || this==CUTTER || this==FOOD || this==ANVIL || this==XP; }
        boolean supply() { return this==BULK || this==NORMAL; }
    }
    record P(int x,int y,int z) {
        static P of(BlockPos p) { return new P(p.getX(),p.getY(),p.getZ()); }
        BlockPos pos() { return new BlockPos(x,y,z); }
        Vec3 center() { return Vec3.atCenterOf(pos()); }
        double dist(Vec3 v) { return center().distanceToSqr(v); }
        public String toString() { return x+", "+y+", "+z; }
    }
    record Area(Mode mode,P a,P b) {
        boolean contains(P p) {
            return p!=null && between(p.x,a.x,b.x) && between(p.y,a.y,b.y) && between(p.z,a.z,b.z);
        }
        private static boolean between(int i,int a,int b) { return i>=Math.min(a,b) && i<=Math.max(a,b); }
        long volume() { return (1L+Math.abs(a.x-b.x))*(1L+Math.abs(a.y-b.y))*(1L+Math.abs(a.z-b.z)); }
        void visit(Consumer<P> action) {
            if (volume()>500000) throw new IllegalArgumentException("选区过大，请拆成几个小区");
            for (int x=Math.min(a.x,b.x);x<=Math.max(a.x,b.x);x++)
                for (int z=Math.min(a.z,b.z);z<=Math.max(a.z,b.z);z++)
                    for (int y=Math.min(a.y,b.y);y<=Math.max(a.y,b.y);y++) action.accept(new P(x,y,z));
        }
        public String toString() { return mode.text+"  "+a+"  ~  "+b; }
    }
    record Machine(P box,P note) {}
    record Node(P p,P other) {
        boolean in(Area a) { return a.contains(p) || a.contains(other); }
        boolean has(P x) { return p.equals(x) || x.equals(other); }
        static Node pair(P a,P b) {
            if (b==null || a.pos().compareTo(b.pos())<=0) return new Node(a,b);
            return new Node(b,a);
        }
        double dist(Vec3 v) { return Math.min(p.dist(v),other==null? Double.MAX_VALUE:other.dist(v)); }
    }
    // One physical container per coordinate. Old single-item records have no additional entries.
    record Shelf(Node node, Mode mode, String item, int quantity, boolean missing, String warning, boolean cases,
                 Map<String,Integer> additional) {
        Shelf {
            additional=additional==null || additional.isEmpty()?null:
                    Collections.unmodifiableMap(new LinkedHashMap<>(additional));
            if (cases && mode==Mode.BULK && "没有纯满盒".equals(warning)) warning="";
        }
        Shelf(Node node,Mode mode,String item,int quantity,boolean missing,String warning,boolean cases) {
            this(node,mode,item,quantity,missing,warning,cases,null);
        }
        static Shelf normal(Node node,Map<String,Integer> counts,String warning) {
            var rest=new LinkedHashMap<>(counts);
            var first=rest.pollFirstEntry();
            return new Shelf(node,Mode.NORMAL,first.getKey(),first.getValue(),false,warning,false,rest);
        }
        Map<String,Integer> goods() {
            var all=new LinkedHashMap<String,Integer>();
            all.put(item,quantity);
            if (additional!=null) all.putAll(additional);
            return all;
        }
        boolean hasStock() {
            return quantity>0 || additional!=null && additional.values().stream().anyMatch(n->n>0);
        }
        boolean caseSource() {
            return cases && mode==Mode.BULK && !item.isBlank() && !missing && warning.isBlank();
        }
        Shelf(Node node, Mode mode, String item, int quantity, boolean missing, String warning) {
            this(node,mode,item,quantity,missing,warning,false);
        }
        Shelf update(int n, boolean absent) { return new Shelf(node,mode,item,n,absent,"",cases,additional); }
        Shelf warn(String s) { return new Shelf(node,mode,item,quantity,missing,s,cases,additional); }
        String status() { return missing ? "缺失 · 下单时复查" : !warning.isEmpty() ? warning :
                mode==Mode.BULK ? "可供货" : "× "+quantity; }
    }
    record ScanTarget(Node node, Mode mode) {}
    static final class ScanMark {
        boolean finished,inferred,unloaded;
        Set<P> problems=new LinkedHashSet<>();
        boolean green() {return finished && !unloaded && problems.isEmpty();}
        String label() {
            if (green()) return "已完成";
            if (!finished) return "未完成";
            return "有遗漏";
        }
        String detail() {
            var parts=new StringJoiner(" · ");
            if (inferred) parts.add("根据旧版库存记录推断");
            if (!finished) parts.add("扫描未完成");
            if (unloaded) parts.add("有区块未加载");
            if (!problems.isEmpty()) parts.add(problems.size()+" 处失败或冲突");
            if (green()) parts.add("扫描完成");
            return parts.toString();
        }
    }
    static final class Found {
        final Map<P,ScanTarget> targets = new LinkedHashMap<>();
        final Map<Long,P> unloaded = new LinkedHashMap<>();
        final Map<Long,Set<Area>> unavailable=new HashMap<>();
        final Map<P,Set<Area>> affected=new HashMap<>();
        final Map<P,String> problems = new LinkedHashMap<>();
        void missing(P p,Area region) {
            long key=((long)(p.x>>4)<<32) | ((p.z>>4)&0xffffffffL);
            unloaded.putIfAbsent(key,p);
            unavailable.computeIfAbsent(key,k->new LinkedHashSet<>()).add(region);
        }
        void problem(P p,String message,Area region) {
            problems.put(p,message);
            affected.computeIfAbsent(p,k->new LinkedHashSet<>()).add(region);
        }
    }

    List<Area> areas = new ArrayList<>();
    List<Machine> machines = new ArrayList<>();
    Station station = new Station();
    List<P> tables = new ArrayList<>(), cutters = new ArrayList<>(), food = new ArrayList<>(), anvils = new ArrayList<>();
    List<P> bottles = new ArrayList<>();
    Map<P,Shelf> shelves = new LinkedHashMap<>();
    List<String> lastScan = new ArrayList<>();
    List<ScanTarget> retry = new ArrayList<>();
    Map<Area,ScanMark> scanMarks=new LinkedHashMap<>();
    private boolean hasScanHistory;
    // Older saves kept only the most recent report. Infer only areas with positive evidence.
    void migrateScans() {
        if (hasScanHistory) return;
        hasScanHistory=true;
        for (var a:areas) if (a.mode.supply() && !scanMarks.containsKey(a)) {
            var m=new ScanMark();
            m.finished=true;m.inferred=true;
            boolean known=false;
            for (var shelf:shelves.values()) if (shelf.mode==a.mode && shelf.node.in(a)) {
                known=true;
                if (!shelf.warning.isBlank() || shelf.missing) m.problems.add(shelf.node.p);
            }
            for (var t:retry) if (t.mode==a.mode && t.node.in(a)) m.problems.add(t.node.p);
            if (known || !m.problems.isEmpty()) scanMarks.put(a,m);
        }
    }
    List<P> stations(Mode m) {
        return switch(m) {
            case TABLE -> tables; case CUTTER -> cutters; case FOOD -> food; case ANVIL -> anvils; case XP -> bottles;
            default -> throw new IllegalArgumentException("不是单点登记");
        };
    }

    void register(Area area) {
        if (!area.mode.supply() && area.mode!=Mode.STORE && area.mode!=Mode.ROAD)
            throw new IllegalArgumentException("区域类型无效");
        if (area.mode==Mode.ROAD && area.volume()>16384)
            throw new IllegalArgumentException("请分段选路，每段选区最多 16384 格");
        if (area.volume()>500000) throw new IllegalArgumentException("选区过大，请分区登记");
        for (Area r : areas) if (r.mode==area.mode && r.volume()==area.volume() && r.contains(area.a) && r.contains(area.b))
            throw new IllegalArgumentException("这个选区已经登记");
        areas.add(area);
        prune();
    }
    void register(Machine m) {
        if (station.contains(new Node(m.box,m.note)))
            throw new IllegalArgumentException("不能使用合成站的盒位或音符盒");
        if (machines.stream().anyMatch(x->x.box.equals(m.box) || x.note.equals(m.note)))
            throw new IllegalArgumentException("该盒位或音符盒已配对，请先删除旧记录");
        machines.add(m);
        prune();
    }
    boolean excluded(Node n) {
        return station.contains(n) || machines.stream().anyMatch(m->n.has(m.box)||n.has(m.note)) ||
                tables.stream().anyMatch(n::has) || cutters.stream().anyMatch(n::has) || food.stream().anyMatch(n::has) ||
                anvils.stream().anyMatch(n::has) ||
                areas.stream().anyMatch(a->a.mode==Mode.STORE && n.in(a));
    }
    boolean ordinary(Node n) {
        return supplyArea(n,Mode.NORMAL);
    }
    boolean supplyArea(Node n,Mode mode) {
        return mode.supply() && !excluded(n) && areas.stream().anyMatch(a->a.mode==mode && n.in(a)) &&
                areas.stream().noneMatch(a->a.mode.supply() && a.mode!=mode && n.in(a));
    }
    void prune() {
        looseIndex=null;
        scanMarks.keySet().retainAll(areas);
        shelves.values().removeIf(s->s.item.isBlank() || excluded(s.node) ||
            areas.stream().noneMatch(a->s.mode==a.mode && s.node.in(a)));
        lastScan.removeIf(line->line.contains(" · 空箱 · "));
        retry.removeIf(t->excluded(t.node) || areas.stream().noneMatch(a->t.mode==a.mode && t.node.in(a)));
    }
    java.util.stream.Stream<Shelf> stocked() {
        return shelves.values().stream().filter(s->!s.item.isBlank() && (s.hasStock() || s.caseSource()) && !s.missing &&
                !station.contains(s.node));
    }
    // Project each physical shelf into per-material candidates. Never serialize this derived index.
    private transient Map<String,List<Shelf>> looseIndex;
    Map<String,List<Shelf>> sources() {
        if (looseIndex==null) {
            looseIndex=new LinkedHashMap<>();
            for (Shelf s:shelves.values()) {
                if (s.cases || excluded(s.node)) continue;
                looseIndex.computeIfAbsent(s.item,k->new ArrayList<>()).add(s);
                if (s.additional!=null) s.additional.forEach((id,n)->
                        looseIndex.computeIfAbsent(id,k->new ArrayList<>()).add(
                                new Shelf(s.node,s.mode,id,n,s.missing,s.warning,false)));
            }
        }
        return looseIndex;
    }
    List<Shelf> candidates(String id) {return sources().getOrDefault(id,List.of());}
    List<Shelf> normalSources(String id) {
        return candidates(id).stream().filter(s->s.mode==Mode.NORMAL).toList();
    }
    boolean allowed(Shelf s,boolean mixed) {
        if (mixed || s.mode!=Mode.NORMAL) return true;
        var physical=shelves.get(s.node.p);
        return physical!=null && physical.additional==null && candidates(s.item).size()==1;
    }
    int normalCount(String id,boolean mixed) {
        return (int)Math.min(Integer.MAX_VALUE,normalSources(id).stream()
                .filter(s->allowed(s,mixed) && !s.missing && s.warning.isBlank()).mapToLong(Shelf::quantity).sum());
    }
    Shelf bulkSource(String id) {
        for (Shelf s:candidates(id)) if (s.mode==Mode.BULK) return s;
        return null;
    }
    Shelf byItem(String item) {
        var bulk=bulkSource(item);
        return bulk!=null?bulk:candidates(item).stream().findFirst().orElse(null);
    }
    List<Shelf> cases(String item) {
        return shelves.values().stream().filter(s->s.caseSource() && s.item.equals(item) && !excluded(s.node)).toList();
    }
    List<Shelf> registeredCases(String item) {
        return shelves.values().stream().filter(s->s.cases && s.mode==Mode.BULK &&
                s.item.equals(item) && !excluded(s.node)).toList();
    }
    void set(Shelf s) { shelves.put(s.node.p,s);looseIndex=null; }
    void remove(P p) {shelves.remove(p);looseIndex=null;}
    void forget(Node node,String id) {
        var old=shelves.get(node.p);
        if (old==null || !old.node.equals(node)) return;
        var goods=old.goods();
        if (goods.remove(id)==null) return;
        if (goods.isEmpty()) remove(node.p);
        else set(Shelf.normal(node,goods,old.warning));
    }
    // A withdrawal is an observation, not a rescan. Keep emptied bindings for the next order.
    void observe(Node node,Map<String,Integer> counts) {
        Shelf old=shelves.get(node.p);
        if (old==null || old.mode!=Mode.NORMAL || !old.node.equals(node)) return;
        var goods=old.goods();
        goods.replaceAll((id,n)->0);
        goods.putAll(counts);
        set(Shelf.normal(node,goods,""));
    }
    void warn(Node n, String why) {
        var old=shelves.get(n.p);
        if (old!=null) set(old.warn(why));
    }
    String record(ScanTarget target, Map<String,Integer> counts) {
        return record(target,counts,false);
    }
    String record(ScanTarget target, Map<String,Integer> counts, boolean cases) {
        return record(target,counts,cases,false);
    }
    String record(ScanTarget target, Map<String,Integer> counts, boolean cases,boolean mixed) {
        Node n=target.node;
        Mode kind=target.mode;
        if (excluded(n)) return "已排除 · 非供货容器";
        Shelf old=shelves.get(n.p);
        if (old!=null && old.mode!=kind) {warn(n,"货区类型冲突");return "冲突 · 货区类型不同";}
        if (kind==Mode.NORMAL && mixed) {
            // A newly joined chest replaces both previous single-chest bindings.
            if (n.other!=null) {
                var peer=shelves.get(n.other);
                if (peer!=null && peer.mode==Mode.NORMAL) remove(n.other);
            }
            if (counts.isEmpty()) {remove(n.p);return "空箱";}
            set(Shelf.normal(n,counts,""));
            if (counts.size()==1) return "成功 · "+counts.keySet().iterator().next()+" × "+counts.values().iterator().next();
            return "成功 · 混放 "+counts.size()+" 种 · "+Order.describe(counts);
        }
        if (counts.size()>1) {warn(n,"混放多种物品");return "冲突 · 混放多种物品";}
        if (old!=null && old.cases!=cases) {
            set(old.update(0,false).warn("大宗容器类型变化"));
            return "冲突 · 大宗容器类型变化";
        }
        if (counts.isEmpty()) {
            if (old!=null && !old.item.isBlank() && kind==Mode.BULK)
                set(new Shelf(n,kind,old.item,0,false,cases?old.warning:"空盒 · 待复扫",cases));
            else remove(n.p);
            return "空箱";
        }
        String id=counts.keySet().iterator().next();
        if (old!=null && !old.item.isEmpty() && !old.item.equals(id) && (old.quantity>0 || old.mode==Mode.BULK)) {
            warn(n,"物品发生变化"); return "冲突 · 原绑定 "+old.item+"，现为 "+id;
        }
        Shelf other=cases?null:mixed && kind==Mode.BULK?bulkSource(id):byItem(id);
        if (other!=null && !other.node.p.equals(n.p)) {
            if (other.mode==Mode.NORMAL && other.quantity==0 && shelves.get(other.node.p).additional==null) remove(other.node.p);
            else return "冲突 · "+id+" 已登记在 "+other.node.p;
        }
        set(new Shelf(n,kind,id,counts.get(id),false,"",cases));
        return "成功 · "+(cases?"满盒箱 · ":"")+id+" × "+counts.get(id);
    }
    static boolean supported(Block b,Mode kind) {
        if (kind==Mode.BULK) return b instanceof ShulkerBoxBlock || b instanceof ChestBlock;
        if (b instanceof ChestBlock || b instanceof BarrelBlock) return true;
        if (kind==Mode.STORE) return false;
        return b instanceof ShulkerBoxBlock || b instanceof HopperBlock || b instanceof DispenserBlock;
    }
    static Node node(ClientLevel world, P p) {
        var state=world.getBlockState(p.pos());
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
            BlockPos other=ChestBlock.getConnectedBlockPos(p.pos(),state);
            return Node.pair(p,P.of(other));
        }
        return new Node(p,null);
    }
    static boolean intact(ClientLevel w, Node n) {
        if (!w.hasChunkAt(n.p.pos()) || !node(w,n.p).equals(n)) return false;
        return n.other==null || (w.hasChunkAt(n.other.pos()) && node(w,n.other).equals(n) &&
                w.getBlockState(n.p.pos()).getBlock()==w.getBlockState(n.other.pos()).getBlock());
    }
    Found discover(ClientLevel world, Collection<Area> regions, boolean storage) {
        Found f=new Found();
        for (Area region : regions) {
            if (storage ? region.mode!=Mode.STORE : !region.mode.supply()) continue;
            region.visit(p-> {
                if (!world.hasChunkAt(p.pos())) { f.missing(p,region); return; }
                Block b=world.getBlockState(p.pos()).getBlock();
                if (!supported(b,region.mode)) return;
                Node n=node(world,p);
                if (storage && (station.contains(n) || food.stream().anyMatch(n::has) || bottles.stream().anyMatch(n::has))) return;
                if (!storage && excluded(n)) return;
                if (!intact(world,n)) {
                    if (n.other!=null && !world.hasChunkAt(n.other.pos())) f.missing(n.other,region);
                    else if (!world.hasChunkAt(n.p.pos())) f.missing(n.p,region);
                    else f.problem(n.p,"大箱子连接异常",region);
                    return;
                }
                if (!storage && areas.stream().anyMatch(a->a.mode.supply() && a.mode!=region.mode && n.in(a))) {
                    f.problem(n.p,"大宗区和普通区重叠",region);
                    return;
                }
                f.targets.putIfAbsent(n.p,new ScanTarget(n,region.mode));
            });
        }
        return f;
    }
}
