package com.yg.autostock;

import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import java.util.function.Consumer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.*;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.ItemContainerContents;
import static com.yg.autostock.Warehouse.*;

public final class Integration implements ClientModInitializer {
    final String suite=System.getProperty("autostock.check","");
    static final List<Item> row=List.of(Items.GOLD_BLOCK,Items.GLASS,Items.SAND,Items.PAPER,Items.BOOK,Items.BRICK,
        Items.CLAY,Items.REDSTONE,Items.HONEY_BLOCK,Items.SLIME_BLOCK,Items.TORCH,Items.RAIL,Items.OBSERVER,
        Items.PISTON,Items.DROPPER,Items.DISPENSER,Items.STICK,Items.GOLD_INGOT,Items.EMERALD,Items.OAK_LOG);
    boolean gates() {return suite.startsWith("gates");}
    boolean high() {return suite.startsWith("high");}
    boolean grounded() {return suite.equals("high-ground");}
    boolean recess() {return suite.equals("high-recess");}
    double nearestWall=10;
    int elevation() {return grounded()?5:suite.equals("high-ledge")?6:7;}
    boolean leftFloor;
    boolean forceBatch() {return suite.equals("batch-force");}
    boolean forceSpare() {return suite.equals("gates-force");}
    boolean reuse() {return suite.equals("gates-reuse");}
    boolean fullStash() {return suite.equals("surplus-full");}
    boolean efficiency() {return suite.equals("efficiency");}
    boolean packing() {return suite.equals("packing");}
    boolean packingRecovery() {return suite.equals("packing-recovery");}
    boolean stationPacking() {return suite.equals("station-packing");}
    boolean stationCraft() {return suite.equals("station-craft") || stationMixed();}
    boolean stationMixed() {return suite.equals("station-mixed");}
    boolean mixedStorage() {return suite.equals("mixed-storage");}
    final Map<String,Integer> extraItems=new LinkedHashMap<>();
    int maxParked;
    boolean forced;
    int recoveryTicks;
    boolean meal() {return suite.startsWith("meal");}
    boolean mealOrder() {return suite.equals("meal-order");}
    boolean stockCheck() {return suite.equals("meal-stock");}
    boolean forceGrid() {return suite.equals("gates-grid");}
    boolean interruptedGrid;
    final List<Item> elevated=List.of(Items.FURNACE,Items.CARROT,Items.REDSTONE,Items.GOLD_BLOCK,Items.GLASS);
    int airborneOpens;
    final Set<String> highMenus=new HashSet<>();
    Area highRow() {return new Area(Mode.NORMAL,new P(2,Y+elevation(),-1),new P(6,Y+elevation(),-1));}
    boolean batches() {return suite.startsWith("batch");}
    boolean fastCraft() {return suite.equals("batch-fast");}
    volatile int lastRefill;
    boolean tight() {return suite.equals("batch-tight");}
    boolean chain() {return suite.equals("batch-chain");}
    int plankCount() {return tight()?512:1920;}
    int boxes() {return fullStash() || batches() && !tight() && !chain()?2:1;}
    boolean routes() {return suite.startsWith("routes");}
    boolean pure() {return suite.startsWith("routes-pure");}
    boolean skipFurnace() {return suite.equals("routes-pure-skip");}
    boolean pickupCase() {return suite.startsWith("pickup");}
    boolean colors() {return suite.equals("scanmarks");}
    boolean drops() {return suite.startsWith("drops");}
    boolean tightDrops() {return suite.equals("drops-tight");}
    boolean tableDrops() {return suite.equals("drops-table");}
    volatile boolean scattered;
    static void scatter(ServerLevel w,net.minecraft.world.entity.player.Player player,ItemStack stack) {
        var item=new ItemEntity(w,player.getX(),player.getY()+.1,player.getZ(),stack);
        item.setDeltaMovement(0,0,0);item.setPickUpDelay(4);w.addFreshEntity(item);
    }
    boolean naming() {return suite.startsWith("naming");}
    boolean noXp() {return suite.equals("naming-no-xp");}
    boolean noSpare() {return suite.equals("naming-no-spare");}
    boolean standalone() {return suite.equals("naming-standalone");}
    boolean renameForce() {return suite.equals("naming-force");}
    boolean renameCraft() {return suite.equals("naming-craft");}
    boolean extended() {return !suite.equals("basic") && !suite.equals("maintenance") && !supplyTest() && !drops() && !naming() && !gates() && !routes() && !pickupCase() && !colors() && !batches() && !high() && !meal() && !fullStash() && !efficiency() && !mixedStorage() && !packing() && !packingRecovery() && !stationPacking() && !stationCraft();}
    static final P anvil=p(4,-2),xp=p(1,2),spare=p(3,2),extra=p(0,-2);
    static final String firstName="minecraft:cobblestone|第一批",secondName="minecraft:cobblestone|第二批";
    volatile boolean broken;
    Walk sprintRoute;
    boolean road() {return suite.equals("road") || suite.equals("carpet");}
    boolean boxTest() {return suite.startsWith("box-");}
    boolean multiOrder() {return suite.equals("multi-order");}
    final List<Map<String,Integer>> loads=new ArrayList<>();
    final Map<String,Integer> multiGoods=Map.of("minecraft:furnace",1,"minecraft:crafting_table",1,
            "minecraft:chest",1,"minecraft:stone",1);
    boolean supplyTest() {return suite.startsWith("supply-");}
    boolean bulkSupply() {return suite.equals("supply-bulk");}
    boolean shortSupply() {return suite.equals("supply-short");}
    boolean restockBox() {return suite.equals("box-restock");}
    int finalStock() {return shortSupply()?0:bulkSupply()?44:37;}
    volatile int stockChanges;
    boolean resumeChecked;
    boolean distantBox() {return suite.equals("box-distance");}
    boolean sawPlacement,checkedGuards;
    String lastBag="";
    void safeSettings(boolean guarded) {
        var cfg=baritone.api.BaritoneAPI.getSettings();
        if (cfg.allowBreak.value==guarded || cfg.allowPlace.value==guarded || cfg.allowInventory.value==guarded ||
                cfg.allowWaterBucketFall.value==guarded || cfg.allowParkour.value==guarded ||
                cfg.rightClickContainerOnArrival.value==guarded || cfg.allowBreakAnyway.value.isEmpty()!=guarded ||
                cfg.maxFallHeightNoWater.value!=(guarded?2:6))
            throw new AssertionError("Baritone protection state "+guarded);
    }
    int roadSteps;
    boolean roadClosed;
    int yawChanges,sprinting,leg;
    float lastYaw;
    volatile boolean refilled;
    final Map<String,List<Integer>> trips=new LinkedHashMap<>();
    final Set<Integer> tables=new LinkedHashSet<>();
    Fulfill.Stage previousStage;
    int shifts;
    boolean confirming;
    String lastCraft="",serverCraft="";
    String describe(net.minecraft.world.entity.player.Player player) {
        if (!(player.containerMenu instanceof net.minecraft.world.inventory.CraftingMenu m)) return "";
        List<String> stacks=new ArrayList<>();
        for(int i=0;i<m.slots.size();i++) if(m.getSlot(i).hasItem()) stacks.add(i+"="+m.getSlot(i).getItem());
        return "cursor="+m.getCarried()+" "+stacks;
    }
    boolean mixed() {return suite.equals("mixed") || suite.equals("release");}
    boolean release() {return suite.equals("release");}
    final Path log=Path.of("check-"+suite+".txt");
    static final int Y=85;
    static P p(int x,int z) {return new P(x,Y,z);}
    static final P source=p(0,2),box=p(10,2),full=p(13,2),storage=p(15,2),
            craft=p(2,-2),cutter=p(8,-2),bulk=p(4,2),stone=p(6,2);
    final P note=p(pickupCase()?7:11,2);
    int pickupTime,travelTicks,forwardTicks;
    double beforeDistance;
    boolean walkedBeforeDrop,foundHidden,movedDrop;
    ItemEntity movingBox;
    ItemStack actualBox;
    net.minecraft.world.phys.Vec3 prior;
    int stage,tick,total;
    volatile int pulses;
    int pulse;
    volatile boolean initialized;
    boolean done;
    String last="";
    Minecraft mc;
    CompletableFuture<Void> serverTask;
    final Set<String> pauses=new LinkedHashSet<>();
    private void record(String msg) {
        try {Files.writeString(log,total+"  "+msg+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(Exception e){throw new RuntimeException(e);}
        System.out.println("[STOCK-CHECK] "+msg);
    }
    private void require(boolean condition,String message) {
        if (!condition) throw new AssertionError(message);
        record("PASS "+message);
    }
    @Override public void onInitializeClient() {
        if (suite.isEmpty()) return;
        Data.text(log.toAbsolutePath(),"Fabric isolated check · "+suite+"\n");
        ClientTickEvents.END_CLIENT_TICK.register(this::loop);
    }
    void next() {stage++;tick=0;}
    void runServer(Consumer<ServerLevel> action) {
        var s=mc.getSingleplayerServer();
        serverTask=CompletableFuture.runAsync(()->action.accept(s.overworld()),s);
    }
    static Container at(ServerLevel w,P pos) {return (Container)w.getBlockEntity(pos.pos());}
    static void set(ServerLevel w,P pos,Block b) {w.setBlockAndUpdate(pos.pos(),b.defaultBlockState());}
    static void fill(ServerLevel w,P pos,Item item,int n) {
        var c=at(w,pos);c.clearContent();
        for (int i=0;n>0;i++) {int count=Math.min(n,item.getDefaultMaxStackSize());c.setItem(i,new ItemStack(item,count));n-=count;}
        c.setChanged();
    }
    static ItemStack caseOfStone() {
        var box=new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(Collections.nCopies(27,new ItemStack(Items.STONE,64))));
        return box;
    }
    static void wornBoots(ServerLevel w,boolean mending) {
        var pl=w.getServer().getPlayerList().getPlayers().getFirst();
        var boots=new ItemStack(Items.DIAMOND_BOOTS);
        boots.setDamageValue(boots.getMaxDamage()-boots.getMaxDamage()/5);
        var ench=w.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        boots.enchant(ench.getOrThrow(Enchantments.SOUL_SPEED),3);
        if (mending) boots.enchant(ench.getOrThrow(Enchantments.MENDING),1);
        pl.setItemSlot(EquipmentSlot.FEET,boots);
        pl.inventoryMenu.broadcastChanges();
    }
    static final int efficiencyWornSlot=10,efficiencyToolSlot=12,efficiencyFrameCount=256;
    static final P efficiencySticks=p(3,2),efficiencySticksOther=p(4,2),efficiencyLeather=p(5,2);
    static final List<P> efficiencyRoute=List.of(p(12,2),p(8,2),p(2,2));
    static final List<Item> efficiencyRouteGoods=List.of(Items.GHAST_TEAR,Items.BLAZE_ROD,Items.PHANTOM_MEMBRANE);
    final List<Integer> efficiencyBatches=new ArrayList<>();
    boolean efficiencyMined,efficiencyStaged,efficiencyTaking;

    static ItemStack efficiencyPersonal(int slot,int wear) {
        if (slot==9) return new ItemStack(Items.COBBLESTONE,12);
        if (slot==efficiencyWornSlot || slot==efficiencyToolSlot) {
            var pick=new ItemStack(Items.IRON_PICKAXE);
            pick.setDamageValue(slot==efficiencyWornSlot?pick.getMaxDamage()-1:20+wear);
            return pick;
        }
        if (slot<7 || slot>=11 && slot<=17) return new ItemStack(Items.DIRT,slot+2);
        return ItemStack.EMPTY;
    }
    void efficiencyFixture(ServerLevel w) {
        fill(w,source,Items.COBBLESTONE,0);
        var loan=new ItemStack(Items.DYED_SHULKER_BOX.blue());
        loan.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.COBBLESTONE,48))));
        at(w,source).setItem(8,loan);
        var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,net.minecraft.core.Direction.NORTH);
        for (var half:List.of(efficiencySticks,efficiencySticksOther)) {
            var type=half.equals(efficiencySticks)?net.minecraft.world.level.block.state.properties.ChestType.LEFT:
                    net.minecraft.world.level.block.state.properties.ChestType.RIGHT;
            w.setBlockAndUpdate(half.pos(),chest.setValue(ChestBlock.TYPE,type));
            fill(w,half,Items.STICK,efficiencyFrameCount*4);
        }
        set(w,efficiencyLeather,Blocks.BARREL);fill(w,efficiencyLeather,Items.LEATHER,efficiencyFrameCount);
        for (int i=0;i<efficiencyRoute.size();i++) {
            var place=efficiencyRoute.get(i);
            set(w,place,Blocks.BARREL);fill(w,place,efficiencyRouteGoods.get(i),8);
        }
        var inv=w.getServer().getPlayerList().getPlayers().getFirst().getInventory();
        for (int i=0;i<36;i++) inv.setItem(i,efficiencyPersonal(i,0));
        inv.setSelectedSlot(0);
    }
    private static final P checkedLeft=p(3,-2),checkedRight=p(4,-2),checkedBarrel=p(5,-2);
    private volatile boolean foodRefilled;
    private int areaCount;
    private void stockFixture(ServerLevel w) {
        var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,net.minecraft.core.Direction.NORTH);
        w.setBlockAndUpdate(checkedLeft.pos(),chest.setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.LEFT));
        w.setBlockAndUpdate(checkedRight.pos(),chest.setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.RIGHT));
        fill(w,checkedLeft,Items.COBBLESTONE,6);
        fill(w,checkedRight,Items.COBBLESTONE,4);
        set(w,checkedBarrel,Blocks.BARREL);
        var parcel=new ItemStack(Items.SHULKER_BOX);
        parcel.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(
                new ItemStack(Items.COBBLESTONE,12),new ItemStack(Items.ICE,3),new ItemStack(Items.WATER_BUCKET))));
        at(w,checkedBarrel).setItem(0,parcel);
        fill(w,source,Items.COBBLESTONE,120);
        set(w,bulk,Blocks.BARREL);fill(w,bulk,Items.ICE,10);
        var inv=w.getServer().getPlayerList().getPlayers().getFirst().getInventory();
        inv.setItem(10,new ItemStack(Items.COOKED_BEEF,2));
        inv.setItem(11,new ItemStack(Items.COOKED_BEEF,5));
        inv.setSelectedSlot(0);
    }
    static net.minecraft.nbt.CompoundTag vector(int x,int y,int z) {
        var point=new net.minecraft.nbt.CompoundTag();
        point.putInt("x",x);point.putInt("y",y);point.putInt("z",z);return point;
    }
    static Blueprint stockFile() throws Exception {
        var root=new net.minecraft.nbt.CompoundTag();
        var regions=new net.minecraft.nbt.CompoundTag();root.put("Regions",regions);
        int x=0;
        for (var entry:Map.of("cobblestone",100,"water",6,"ice",2).entrySet()) {
            int n=entry.getValue();
            var region=new net.minecraft.nbt.CompoundTag();regions.put(entry.getKey(),region);
            region.put("Size",vector(n,1,1));region.put("Position",vector(x,0,0));x+=n;
            var palette=new net.minecraft.nbt.ListTag();var block=new net.minecraft.nbt.CompoundTag();
            block.putString("Name","minecraft:"+entry.getKey());palette.add(block);
            region.put("BlockStatePalette",palette);
            region.putLongArray("BlockStates",new long[Math.ceilDiv(2*n,64)]);
        }
        var path=Path.of("selected-stock.litematic");
        net.minecraft.nbt.NbtIo.writeCompressed(root,path);
        return new FileProjection(path);
    }
    void startStockCheck() throws Exception {
        efficiencySettings();
        var db=AutoStock.db;
        var wh=db.world.depot;
        db.cfg.iceForWater=true;db.cfg.highlightSeconds=1;
        Stockroom.highlight(new Node(craft,null),"test");
        require(Stockroom.highlightDuration().equals("1 秒") && Stockroom.mark!=null,"highlight uses configured seconds");
        wh.food.add(p(3,2));
        efficiencyStock(new Node(source,null),Items.COBBLESTONE,120);
        efficiencyStock(new Node(bulk,null),Items.ICE,10);
        var page=new ProjectionPage(new Dashboard());
        mc.gui.setScreen(page);page.selected=stockFile();page.go(ProjectionPage.View.FILE);
        clickButton(page,"全部材料");
        var projection=(Preview)mc.gui.screen();
        require(projection.amounts.get("minecraft:ice").equals("8") && !projection.amounts.containsKey("minecraft:water_bucket"),
                "plain projection merges water with existing ice");
        projection.onClose();
        Preview.open(page,Map.of("minecraft:water_bucket",2),Preview.CONTENTS+"sample");
        require(((Preview)mc.gui.screen()).amounts.containsKey("minecraft:water_bucket"),"container order keeps water buckets");
        mc.gui.screen().onClose();
        areaCount=wh.areas.size();
        clickButton(page,"选区查缺补货");
        require(mc.gui.screen()==null && AutoStock.selectingStock(),"selecting a temporary region");
        mc.options.keyShift.setDown(true);
        mc.hitResult=new net.minecraft.world.phys.BlockHitResult(checkedBarrel.center(),net.minecraft.core.Direction.UP,checkedBarrel.pos(),false);
        require(AutoStock.select(false),"choose first corner");
        mc.hitResult=new net.minecraft.world.phys.BlockHitResult(checkedLeft.center(),net.minecraft.core.Direction.UP,checkedLeft.pos(),false);
        require(AutoStock.select(true) && AutoStock.task instanceof ProjectionStock,"choose opposite corner");
        mc.options.keyShift.setDown(false);
        stage=78;tick=0;
    }
    void stockOrder() {
        var current=AutoStock.task;
        if (current.paused) throw new AssertionError(current.info()+" "+current.reason);
        if (!last.equals(current.info())) {last=current.info();record(last);}
        if (stage==78) {
            if (!current.finished) return;
            var preview=(Preview)mc.gui.screen();
            require(preview.comparison!=null && preview.comparison.containers()==2 &&
                    preview.amounts.equals(Map.of("minecraft:cobblestone","78","minecraft:ice","4")),
                    "double chest counted once, packed contents included, exact deficit before confirmation "+preview.amounts);
            require(!AutoStock.active() && AutoStock.db.world.depot.areas.size()==areaCount &&
                    AutoStock.db.world.depot.shelves.size()==2,"no registration or order before confirming");
            preview.onClose();
            mc.gui.setScreen(new Dashboard());clickButton((Dashboard)mc.gui.screen(),"开始备货");
            var reopened=(Preview)mc.gui.screen();
            require(reopened.comparison!=null && reopened.amounts.equals(preview.amounts),"reopened comparison keeps counts");
            clickButton(reopened,"开始备货");next();return;
        }
        if (stage==80) {
            if (serverTask!=null || mc.player.getFoodData().getFoodLevel()!=6) return;
            AutoStock.db.cfg.eatFromBag=false;
            foodRefilled=false;
            efficiencyStart(List.of(new Rules.Request("minecraft:ice",1)),"全部 · food-point");
            next();return;
        }
        var order=(Fulfill)current;
        if (stage==81) {
            if (!order.finished && serverTask==null) runServer(w->{
                var player=w.getServer().getPlayerList().getPlayers().getFirst();
                var inv=player.getInventory();
                if (!foodRefilled && inv.getItem(0).is(Items.COOKED_BEEF) && inv.getItem(0).getCount()==1 &&
                        inv.getItem(10).is(Items.COOKED_BEEF)) {
                    inv.setItem(0,new ItemStack(Items.COOKED_BEEF,6));inv.setItem(10,ItemStack.EMPTY);
                    player.inventoryMenu.broadcastFullState();foodRefilled=true;
                }
                machine(w);
            });
            if (!order.finished || serverTask!=null) return;
            require(foodRefilled && order.order.stored.equals(Map.of("minecraft:ice",1)),
                    "food-point refill kept separate from delivery");
            runServer(w->{
                var inv=w.getServer().getPlayerList().getPlayers().getFirst().getInventory();
                require(at(w,p(3,2)).countItem(Items.COOKED_BEEF)==18 && inv.countItem(Items.COOKED_BEEF)==5 &&
                        inv.getSelectedSlot()==0 && inv.getItem(0).is(Items.DIRT),"disabled bag preference uses food point and restores hand");
            });
            stage=11;tick=0;return;
        }
        if (!order.finished && serverTask==null) runServer(w->{
            var player=w.getServer().getPlayerList().getPlayers().getFirst();
            var inv=player.getInventory();
            if (!foodRefilled && inv.getItem(0).is(Items.COOKED_BEEF) && inv.getItem(0).getCount()==1) {
                inv.setItem(0,new ItemStack(Items.COOKED_BEEF,6));inv.setItem(11,ItemStack.EMPTY);
                player.inventoryMenu.broadcastFullState();foodRefilled=true;
            }
            machine(w);
        });
        if (!order.finished || serverTask!=null) return;
        require(order.order.stored.equals(Map.of("minecraft:cobblestone",78,"minecraft:ice",4)) &&
                order.order.obtained.equals(order.order.stored),"confirmed stock deficits delivered exactly");
        require(foodRefilled && mc.player.getFoodData().getFoodLevel()>6 && Stockroom.mark==null,
                "refilled steak consumed and highlight expired");
        runServer(w->{
            var inv=w.getServer().getPlayerList().getPlayers().getFirst().getInventory();
            require(inv.getSelectedSlot()==0 && inv.getItem(0).is(Items.DIRT) && inv.getItem(0).getCount()==2 &&
                    inv.countItem(Items.COOKED_BEEF)==5 && inv.getItem(9).getCount()==12 &&
                    at(w,p(3,2)).countItem(Items.COOKED_BEEF)==20,"private inventory and food point accounted for");
            require(at(w,checkedLeft).getItem(0).getCount()==6 && at(w,checkedRight).getItem(0).getCount()==4 &&
                    Slots.counts(Slots.contents(at(w,checkedBarrel).getItem(0))).get("minecraft:cobblestone")==12,
                    "selected containers unchanged");
            var player=w.getServer().getPlayerList().getPlayers().getFirst();
            player.getFoodData().setSaturation(0);player.getFoodData().setFoodLevel(6);
        });
        next();
    }
    void efficiencySettings() {
        var db=AutoStock.db;
        var wall=Blocks.SHULKER_BOX.defaultBlockState();
        var bag=new ArrayList<ItemStack>(Collections.nCopies(36,ItemStack.EMPTY));
        var gold=new ItemStack(Items.GOLDEN_PICKAXE);
        var iron=new ItemStack(Items.IRON_PICKAXE);
        gold.setDamageValue(gold.getMaxDamage()-10);
        bag.set(6,gold);bag.set(17,iron);
        var own=bag.toArray(ItemStack[]::new);
        require(BoxRun.bestPick(bag,own,wall,10)==17,"pick at reserve is skipped");
        require(BoxRun.bestPick(bag,own,wall,9)==6,"faster hotbar pick wins");
        iron.enchant(mc.level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.EFFICIENCY),4);
        require(BoxRun.bestPick(bag,own,wall,9)==17,"efficiency enchantment affects pick speed");
        own[17]=ItemStack.EMPTY;
        require(BoxRun.bestPick(bag,own,wall,10)==-1,"no pick from order stock or below reserve");
        var parent=new SettingsPage(new Dashboard());
        mc.gui.setScreen(parent);
        for (var group:OptionsPage.Group.values()) {
            clickButton(parent,group.title);
            var page=(OptionsPage)mc.gui.screen();
            clickButton(page,"恢复默认");
            if (group==OptionsPage.Group.TRANSPORT) clickButton(page,"已关闭");
            clickButton(page,"已开启");
            if (group==OptionsPage.Group.MAINTENANCE) {
                require(page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(page.x+page.w-86,page.y+59,
                        new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0)),false),
                        "toggle backpack meals");
                require(page.warning.isEmpty(),page.warning);
            }
            var fields=page.children().stream().filter(net.minecraft.client.gui.components.EditBox.class::isInstance)
                    .map(net.minecraft.client.gui.components.EditBox.class::cast).toList();
            var input=switch(group) {
                case TRANSPORT -> List.of("17","45");
                case PACKING -> List.of("7","5.25","10.5","8","7.5");
                case MAINTENANCE -> List.of("9","25","91","15");
            };
            require(fields.size()==input.size(),"all options visible "+group);
            for (int i=0;i<fields.size();i++) fields.get(i).setValue(input.get(i));
            clickButton(page,"保存");
            var saved=new Data(db.base).cfg;
            require(mc.gui.screen()==parent && switch(group) {
                case TRANSPORT -> !saved.smartRoute && saved.pickaxeReserve==17 && saved.highlightSeconds==45 && saved.iceForWater;
                case PACKING -> !saved.autoPack && saved.stationBoxes==7 && saved.refillMillis==5250 &&
                        saved.stationWaitTicks==210 && saved.machineWaitTicks==160 && saved.pickupTicks==150;
                case MAINTENANCE -> !saved.autoEat && !saved.eatFromBag && saved.eatAt==9 && saved.repairAt==25 &&
                        saved.repairTo==91 && saved.repairBatch==15;
            },"persisted settings and units "+group);
            clickButton(parent,group.title);
            page=(OptionsPage)mc.gui.screen();
            if (group==OptionsPage.Group.TRANSPORT) {
                var duration=page.children().stream().filter(net.minecraft.client.gui.components.EditBox.class::isInstance)
                        .map(net.minecraft.client.gui.components.EditBox.class::cast).toList().get(1);
                for (String value:List.of("0","601","1.5")) {
                    duration.setValue(value);
                    require(page.warning.contains("点击高亮时长"),"reject invalid highlight seconds "+value);
                }
                for (String value:List.of("1","600")) {
                    duration.setValue(value);
                    require(page.warning.isEmpty(),"accept highlight seconds "+value);
                }
            }
            var first=page.children().stream().filter(net.minecraft.client.gui.components.EditBox.class::isInstance)
                    .map(net.minecraft.client.gui.components.EditBox.class::cast).findFirst().orElseThrow();
            first.setValue("-1");
            require(!page.warning.isEmpty(),"reject invalid option "+group);
            clickButton(page,"恢复默认");
            clickButton(page,"保存");
        }
        var defaults=new Data(db.base).cfg;
        require(defaults.smartRoute && defaults.autoPack && defaults.usePickaxe && defaults.pickaxeReserve==10 &&
                defaults.autoEat && defaults.stationBoxes==4 && defaults.refillMillis==4000 &&
                defaults.highlightSeconds==30 && defaults.eatFromBag && !defaults.iceForWater,
                "restored and persisted defaults for all groups");
        mc.gui.setScreen(null);
    }

    void efficiencyStart(List<Rules.Request> requests,String source) {
        var ticket=Rules.prepare(requests,Catalog::size,Set.of(),List.of());
        AutoStock.start(new Fulfill(mc,AutoStock.db,ticket,source,AutoStock.recipes()));
    }
    void efficiencyStock(Node loc,Item item,int count) {
        AutoStock.db.world.depot.record(new ScanTarget(loc,Mode.NORMAL),Map.of(Catalog.id(item),count));
    }
    void startEfficiency() {
        efficiencySettings();
        efficiencyStock(new Node(source,null),Items.COBBLESTONE,48);
        efficiencyStart(List.of(new Rules.Request("minecraft:cobblestone",24)),"全部 · efficiency-box");
        stage=73;tick=0;
    }
    void efficiencyOrder() {
        String frame=Catalog.id(Items.ITEM_FRAME);
        if (stage==74) {
            if (serverTask!=null) return;
            if (!ItemStack.matches(mc.player.getInventory().getItem(efficiencyToolSlot),efficiencyPersonal(efficiencyToolSlot,1))) return;
            Node sticks=Warehouse.node(mc.level,efficiencySticks);
            require(sticks.has(efficiencySticksOther),"double chest exposes both halves of the stick stock");
            efficiencyStock(sticks,Items.STICK,efficiencyFrameCount*8);
            efficiencyStock(new Node(efficiencyLeather,null),Items.LEATHER,efficiencyFrameCount);
            efficiencyStart(List.of(new Rules.Request(frame,efficiencyFrameCount)),Preview.CUSTOM);
            require(((Fulfill)AutoStock.task).cargo.free()==20,"crafting starts with 20 empty inventory slots");
            next();return;
        }
        if (stage==76) {
            if (serverTask!=null || mc.player.getX()<15) return;
            var requests=new ArrayList<Rules.Request>();
            for (int i:new int[]{2,0,1}) {
                var item=efficiencyRouteGoods.get(i);
                efficiencyStock(new Node(efficiencyRoute.get(i),null),item,8);
                requests.add(new Rules.Request(Catalog.id(item),1));
            }
            efficiencyStart(requests,"全部 · efficiency-route.litematic");
            next();return;
        }
        var f=(Fulfill)AutoStock.task;
        if (f.paused) throw new AssertionError(f.info()+" · "+f.reason);
        if (!f.finished && serverTask==null) runServer(this::machine);
        if (stage==73 && f.fetch.box!=null && f.fetch.box.phase==BoxRun.Phase.MINE) efficiencyMined=true;
        if (stage==75) {
            if (!efficiencyStaged && f.order.boxed.getOrDefault(frame,0)==128 && f.order.crafted.getOrDefault(frame,0)==128) {
                require(pulses==1,"first crafting batch loaded without ejecting a shipment");
                efficiencyStaged=true;
            }
            boolean taking=f.stage==Fulfill.Stage.TAKE;
            if (taking && !efficiencyTaking) {
                if (!efficiencyBatches.isEmpty()) require(efficiencyStaged && pulses==1,
                        "second withdrawal starts while the first batch waits in the machine");
                efficiencyBatches.add(f.amount);
                require(f.take.equals(Map.of(Catalog.id(Items.STICK),f.amount*8,Catalog.id(Items.LEATHER),f.amount)),
                        "one withdrawal trip plans both recipe ingredients for "+f.amount+" frames");
            }
            efficiencyTaking=taking;
        }
        if (!f.finished || serverTask!=null) return;
        require(f.order.toStore()==0 && f.order.boxes.size()==1,"efficiency order delivered in one box");
        if (stage==73) {
            require(efficiencyMined,"borrowed material box reached mining");
            runServer(w->{
                var origin=at(w,source);
                var loan=origin.getItem(8);
                require(loan.is(Items.DYED_SHULKER_BOX.blue()) && Slots.counts(Slots.contents(loan)).equals(Map.of("minecraft:cobblestone",24)),
                        "borrowed blue box returned to slot 8 with exactly 24 cobblestone");
                efficiencyInventory(w);
                efficiencyDelivery(w,0,Map.of("minecraft:cobblestone",24));
            });
            next();return;
        }
        if (stage==75) {
            require(efficiencyStaged && efficiencyBatches.equals(List.of(128,128)),
                    "two full crafting rounds with intermediate loading "+efficiencyBatches);
            require(f.order.crafted.equals(Map.of(frame,efficiencyFrameCount)),"crafted exact frame quantity");
            runServer(w->{
                efficiencyInventory(w);
                efficiencyDelivery(w,1,Map.of(frame,efficiencyFrameCount));
                w.getServer().getPlayerList().getPlayers().getFirst().connection.teleport(15.5,Y,.5,0f,0f);
            });
            next();return;
        }
        var expected=efficiencyRouteGoods.stream().map(Catalog::id).toList();
        require(new ArrayList<>(f.order.obtained.keySet()).equals(expected),
                "projection pickups followed the route without backtracking "+f.order.obtained);
        var delivery=new LinkedHashMap<String,Integer>();
        expected.forEach(id->delivery.put(id,1));
        runServer(w->{efficiencyInventory(w);efficiencyDelivery(w,2,delivery);});
        stage=11;tick=0;
    }
    void efficiencyInventory(ServerLevel w) {
        var inv=w.getServer().getPlayerList().getPlayers().getFirst().getInventory();
        for (int slot=0;slot<36;slot++) if (!ItemStack.matches(inv.getItem(slot),efficiencyPersonal(slot,1)))
            throw new AssertionError("server inventory slot "+slot+" was not restored: "+inv.getItem(slot));
        require(inv.getSelectedSlot()==0,"server restored selected slot, personal stacks and both pickaxes with exactly one wear");
    }
    void efficiencyDelivery(ServerLevel w,int slot,Map<String,Integer> expected) {
        var dst=at(w,storage);
        require(dst.countItem(Items.SHULKER_BOX)==slot+1 && pulses==slot+1,"exactly one machine ejection per efficiency order");
        require(Slots.counts(Slots.contents(dst.getItem(slot))).equals(expected),"server storage contains "+expected);
    }

    static final P packingFirst=p(1,-2),packingSecond=p(4,-2),packingGlass=p(7,-2),packingGlassExtra=p(9,-2);
    static final String packingStone="minecraft:stone",packingIron="minecraft:iron_block",
            packingCobble="minecraft:cobblestone",packingGlassId="minecraft:glass";
    static final int packingUnit=27*64;
    static final Map<String,Integer> packingLoose=Map.of(packingCobble,193,packingStone,7);
    static final Map<String,Integer> packingTotal=Map.of(packingCobble,193,packingStone,packingUnit+7,
            packingIron,3*packingUnit);
    final List<Map<String,Integer>> packingTrips=new ArrayList<>();
    Fulfill.Stage packingPrevious;
    int packingLooseLoads;
    SettingsPage packingTitleSettings;

    static ItemStack packingPersonal(int slot) {
        if (slot==9) return new ItemStack(Items.COBBLESTONE,12);
        if (slot==8 || slot==10 || slot==11 || slot==12) return ItemStack.EMPTY;
        return new ItemStack(Items.DIRT,3);
    }
    static ItemStack packingCase(Item box,Item contents) {
        var stack=new ItemStack(box);
        var full=new ItemStack(contents,contents.getDefaultMaxStackSize());
        stack.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(Collections.nCopies(27,full)));
        return stack;
    }
    void packingFixture(ServerLevel w) {
        set(w,packingFirst,Blocks.CHEST);
        set(w,packingSecond,Blocks.CHEST);
        at(w,packingFirst).setItem(0,packingCase(Items.DYED_SHULKER_BOX.blue(),Items.STONE));
        for (int i=0;i<3;i++) at(w,packingSecond).setItem(i,packingCase(Items.DYED_SHULKER_BOX.red(),Items.IRON_BLOCK));
        fill(w,source,Items.COBBLESTONE,193);
        fill(w,stone,Items.STONE,7);
        set(w,packingGlass,Blocks.BARREL);fill(w,packingGlass,Items.GLASS,packingUnit);
        set(w,packingGlassExtra,Blocks.BARREL);fill(w,packingGlassExtra,Items.GLASS,64);
        var inv=w.getServer().getPlayerList().getPlayers().getFirst().getInventory();
        inv.setSelectedSlot(0);
        for (int i=0;i<36;i++) inv.setItem(i,packingPersonal(i));
    }
    void packingThemes(SettingsPage settings) {
        var db=AutoStock.db;
        var initial=db.cfg.theme;
        var themes=Theme.values();
        require(themes.length==6,"six interface themes");
        for (int offset=1;offset<=themes.length;offset++)
            choosePackingTheme(settings,themes[(initial.ordinal()+offset)%themes.length]);
        choosePackingTheme(settings,Theme.DEFAULT);
        choosePackingTheme(settings,initial);
    }
    void choosePackingTheme(SettingsPage settings,Theme theme) {
        mc.gui.setScreen(settings);
        clickButton(settings,"界面风格");
        require(mc.gui.screen() instanceof ThemePage,"theme page opened");
        var db=AutoStock.db;
        if (db.cfg.theme!=theme) clickButton((ThemePage)mc.gui.screen(),theme.title);
        require(db.cfg.theme==theme && new Data(db.base).cfg.theme==theme,"theme applied and reloaded: "+theme.title);
    }
    void packingTitle() {
        var parent=mc.gui.screen();
        packingTitleSettings=(SettingsPage)com.terraformersmc.modmenu.ModMenu.getConfigScreen("autostock",parent);
        packingThemes(packingTitleSettings);
        mc.gui.setScreen(packingTitleSettings);
        clickButton(packingTitleSettings,"界面风格");
        stage=93;tick=0;
    }
    void packingTitlePreview() {
        if (tick<8) return;
        shot("packing-theme-preview");
        mc.gui.setScreen(packingTitleSettings);
        packingTitleSettings.onClose();
        require(mc.gui.screen() instanceof TitleScreen,"theme settings return to title");
        stage=0;tick=0;
    }
    void startPacking() {
        var dashboard=new Dashboard();
        mc.gui.setScreen(dashboard);
        clickButton(dashboard,"设置");
        packingThemes((SettingsPage)mc.gui.screen());
        registerPackingStock();
        efficiencyStart(List.of(new Rules.Request(packingStone,packingUnit+7),
                new Rules.Request(packingCobble,193),new Rules.Request(packingIron,3*packingUnit)),
                "全部 · packing-freight.litematic");
        stage=90;tick=0;
    }
    void registerPackingStock() {
        var db=AutoStock.db;
        var wh=db.world.depot;
        wh.areas.clear();
        wh.register(new Area(Mode.STORE,storage,storage));
        wh.register(new Area(Mode.NORMAL,source,stone));
        wh.register(new Area(Mode.NORMAL,packingGlass,packingGlassExtra));
        for (var pos:List.of(packingFirst,packingSecond)) wh.register(new Area(Mode.BULK,pos,pos));
        wh.set(new Shelf(new Node(packingFirst,null),Mode.BULK,packingStone,packingUnit,false,"",true));
        wh.set(new Shelf(new Node(packingSecond,null),Mode.BULK,packingIron,3*packingUnit,false,"",true));
        efficiencyStock(new Node(source,null),Items.COBBLESTONE,193);
        efficiencyStock(new Node(stone,null),Items.STONE,7);
        wh.record(new ScanTarget(new Node(packingGlass,null),Mode.NORMAL),Map.of(packingGlassId,packingUnit),false,true);
        wh.record(new ScanTarget(new Node(packingGlassExtra,null),Mode.NORMAL),Map.of(packingGlassId,64),false,true);
        db.cfg.mixedStorage=true;
        db.cfg.autoPack=true;
        db.cfg.smartRoute=packing();
        db.save();
    }
    int packingRecoveryRefill;
    boolean packingRecoveryWaited,packingRecovered;
    void startPackingRecovery() {
        registerPackingStock();
        var cfg=AutoStock.db.cfg;
        packingRecoveryRefill=cfg.refillMillis;
        cfg.refillMillis=300;
        efficiencyStart(List.of(new Rules.Request(packingStone,packingUnit+7),
                new Rules.Request(packingIron,packingUnit),new Rules.Request(packingCobble,193)),
                "全部 · packing-recovery.litematic");
        stage=95;tick=0;
    }
    void packingRecoveryOrder() {
        var f=(Fulfill)AutoStock.task;
        if (f.status.contains("等待大宗箱补满盒")) packingRecoveryWaited=true;
        if (f.paused && !packingRecovered) {
            AutoStock.db.cfg.refillMillis=packingRecoveryRefill;
            require(packingRecoveryWaited && f.stage==Fulfill.Stage.FREIGHT &&
                    f.reason.contains("大宗满盒暂不可用"),"second freight source timed out");
            require(f.order.transit.equals(Map.of(packingStone,packingUnit)) &&
                    f.order.obtained.equals(f.order.transit) && f.order.boxes.isEmpty() && f.freight.load().size()==1 &&
                    f.freight.load().entrySet().stream().allMatch(e->packingStone.equals(e.getValue()) &&
                            packingStone.equals(Slots.fullCase(f.cargo.inv.getItem(e.getKey())))),
                    "one verified stone case remains in transit when iron runs out");
            f.forceResume();
            require(!f.paused,"forced resume accepted the verified freight");
            packingRecovered=true;
            return;
        }
        if (!f.finished && serverTask==null) runServer(this::machine);
        task();
        if (!f.finished || serverTask!=null) return;
        var expected=Map.of(packingStone,packingUnit+7,packingCobble,193);
        require(packingRecovered && f.order.issues.keySet().equals(Set.of(packingIron)) &&
                f.order.toStore()==packingUnit && f.order.stored.equals(expected) && f.order.obtained.equals(expected) &&
                f.order.crafted.isEmpty() && f.order.transit.isEmpty() && f.freight.load().isEmpty() &&
                f.cargo.sealed.isEmpty() && f.order.boxes.size()==2 &&
                f.order.boxes.getFirst().manifest().equals(Map.of(packingStone,packingUnit)) &&
                f.order.boxes.getLast().manifest().equals(packingLoose),
                "only missing iron skipped; verified case and loose stock delivered once");
        runServer(w->{
            var dst=at(w,storage);
            require(pulses==1 && dst.countItem(Items.DYED_SHULKER_BOX.blue())==1 &&
                    dst.countItem(Items.SHULKER_BOX)==1,"one direct case and one machine box in storage");
            require(at(w,packingFirst).isEmpty() && at(w,packingSecond).isEmpty() &&
                    at(w,source).isEmpty() && at(w,stone).isEmpty(),"verified case and loose fixture stock withdrawn");
            verifyPackingBoxes(dst,f.order.boxes);
            verifyPackingInventory(w);
        });
        stage=11;tick=0;
    }
    void packingOrder() {
        if (stage==91) {
            if (serverTask!=null) return;
            packingPrevious=null;
            efficiencyStart(List.of(new Rules.Request(packingGlassId,packingUnit+64)),
                    "全部 · packing-full.litematic");
            next();return;
        }
        var f=(Fulfill)AutoStock.task;
        if (!f.finished && serverTask==null) runServer(this::machine);
        if (stage==90 && f.stage==Fulfill.Stage.STORE && packingPrevious==Fulfill.Stage.FREIGHT) {
            var aboard=new LinkedHashMap<String,Integer>();
            for (int i=0;i<36;i++) {
                var id=Slots.fullCase(f.cargo.inv.getItem(i));
                if (!id.isEmpty()) Rules.add(aboard,id,1);
            }
            var expected=packingTrips.isEmpty()?Map.of(packingStone,1,packingIron,2):Map.of(packingIron,1);
            require(aboard.equals(expected),"full cases carried together before storage: "+aboard);
            require(f.cargo.free()==4-aboard.values().stream().mapToInt(Integer::intValue).sum() &&
                    pulses==0 && !f.order.obtained.containsKey(packingCobble) &&
                    f.order.obtained.getOrDefault(packingStone,0)==packingUnit,
                    "freight precedes loose withdrawals and keeps a free working slot");
            packingTrips.add(Map.copyOf(aboard));
        }
        if (stage==90 && f.stage==Fulfill.Stage.LOAD && packingPrevious!=Fulfill.Stage.LOAD) packingLooseLoads++;
        packingPrevious=f.stage;
        task();
        if (!f.finished || serverTask!=null) return;
        if (stage==90) {
            require(packingTrips.size()==2 && packingLooseLoads>=2,"two freight trips followed by multiple loose loads");
            require(f.order.stored.equals(packingTotal) && f.order.toStore()==0 && f.order.crafted.isEmpty() &&
                    f.order.boxes.size()==5 && f.order.boxes.getLast().manifest().equals(packingLoose),
                    "four intact cases and one combined loose box accounted for");
            runServer(w->{
                var dst=at(w,storage);
                require(dst.countItem(Items.DYED_SHULKER_BOX.blue())==1 &&
                        dst.countItem(Items.DYED_SHULKER_BOX.red())==3 &&
                        dst.countItem(Items.SHULKER_BOX)==1 && pulses==1,"only the loose box used the machine");
                require(at(w,packingFirst).isEmpty() && at(w,packingSecond).isEmpty() &&
                        at(w,source).isEmpty() && at(w,stone).isEmpty(),"all requested fixture stock withdrawn");
                verifyPackingBoxes(dst,f.order.boxes);
                verifyPackingInventory(w);
            });
            next();return;
        }
        require(f.order.stored.equals(Map.of(packingGlassId,packingUnit+64)) && f.order.toStore()==0 &&
                f.order.crafted.isEmpty() && f.order.boxes.size()==2,"28 stacks fit in two boxes");
        runServer(w->{
            var dst=at(w,storage);
            var first=f.order.boxes.getFirst();
            var last=f.order.boxes.getLast();
            require(first.manifest().equals(Map.of(packingGlassId,packingUnit)) &&
                    packingGlassId.equals(Slots.fullCase(dst.getItem(first.slot()))) &&
                    last.manifest().equals(Map.of(packingGlassId,64)),"first glass box has 27 full stacks; tail has one");
            require(pulses==3 && dst.countItem(Items.SHULKER_BOX)==3,"one pulse per machine box");
            verifyPackingBoxes(dst,f.order.boxes);
            verifyPackingInventory(w);
        });
        stage=11;tick=0;
    }
    void verifyPackingBoxes(Container dst,List<Order.Stored> receipts) {
        for (var receipt:receipts) {
            var stack=dst.getItem(receipt.slot());
            require(receipt.p().equals(storage) && Catalog.box(stack) &&
                    Slots.counts(Slots.contents(stack)).equals(receipt.manifest()),
                    "server box matches receipt at slot "+receipt.slot());
        }
    }
    void verifyPackingInventory(ServerLevel w) {
        var inv=w.getServer().getPlayerList().getPlayers().getFirst().getInventory();
        for (int i=0;i<36;i++) if (!ItemStack.matches(inv.getItem(i),packingPersonal(i)))
            throw new AssertionError("packing changed personal inventory slot "+i+": "+inv.getItem(i));
        require(inv.getSelectedSlot()==0,"personal stacks, selected slot and all four free slots restored");
    }

    static final P stationPackingInput1=p(5,-2),stationPackingInput2=p(7,-2),stationPackingOutput=p(11,-2);
    static final P stationPackingBox1=p(7,2),stationPackingBox2=p(8,2);
    static final P stationCraftTable=p(9,-2),stationCraftOak=p(1,2),stationCraftBirch=p(3,2);
    static final P stationMixedManualBox=p(17,2),stationMixedManualNote=p(18,2);
    static final int stationPackingCount=3*64+1;
    static final String stationOakPlanks="minecraft:oak_planks",stationBirchPlanks="minecraft:birch_planks";
    final Set<String> stationCraftOnTable=new LinkedHashSet<>();
    boolean stationMixedGlassFirst;
    int stationPackingLoads;
    void stationPackingFixture(ServerLevel w) {
        fill(w,source,Items.GLASS,stationCraft()?1:stationPackingCount);
        for (var pos:List.of(stationPackingInput1,stationPackingInput2,stationPackingOutput)) set(w,pos,Blocks.CHEST);
        for (var pos:List.of(stationPackingBox1,stationPackingBox2)) set(w,pos,Blocks.SHULKER_BOX);
        if (stationCraft()) {
            set(w,stationCraftTable,Blocks.CRAFTING_TABLE);
            set(w,stationCraftOak,Blocks.BARREL);fill(w,stationCraftOak,Items.OAK_LOG,8);
            set(w,stationCraftBirch,Blocks.BARREL);fill(w,stationCraftBirch,Items.BIRCH_LOG,8);
        }
        if (stationMixed()) {
            set(w,stationMixedManualBox,Blocks.SHULKER_BOX);
            set(w,stationMixedManualNote,Blocks.NOTE_BLOCK);
        }
        var inv=w.getServer().getPlayerList().getPlayers().getFirst().getInventory();
        inv.setSelectedSlot(0);
        for (int i=0;i<36;i++) inv.setItem(i,packingPersonal(i));
    }
    void startStationPacking() {
        registerPackingStation();
        efficiencyStock(new Node(source,null),Items.GLASS,stationPackingCount);
        AutoStock.db.save();
        efficiencyStart(List.of(new Rules.Request(packingGlassId,stationPackingCount)),
                "全部 · station-packing.litematic");
        stage=94;tick=0;
    }
    void registerPackingStation() {
        var db=AutoStock.db;
        var wh=db.world.depot;
        wh.machines.clear();wh.tables.clear();wh.cutters.clear();
        wh.areas.removeIf(a->a.mode()==Mode.STORE);
        wh.register(new Area(Mode.STORE,storage,storage));
        var site=wh.station;
        site.stand=p(10,0);
        site.box1=stationPackingBox1;site.box2=stationPackingBox2;site.box3=box;
        site.note=note;site.table=stationCraft()?stationCraftTable:craft;site.cutter=cutter;
        site.input1=new Node(stationPackingInput1,null);site.input2=new Node(stationPackingInput2,null);
        site.output=new Node(stationPackingOutput,null);
        require(site.complete() && wh.machines.isEmpty(),"only a complete crafting station is registered for packing");
        db.cfg.autoPack=true;db.cfg.useStation=true;
    }
    void startStationCraft() {
        registerPackingStation();
        var db=AutoStock.db;
        if (stationMixed()) db.world.depot.register(new Machine(stationMixedManualBox,stationMixedManualNote));
        db.cfg.stationBoxes=0;
        db.cfg.smartRoute=false;
        efficiencyStock(new Node(stationCraftOak,null),Items.OAK_LOG,8);
        efficiencyStock(new Node(stationCraftBirch,null),Items.BIRCH_LOG,8);
        efficiencyStock(new Node(source,null),Items.GLASS,1);
        db.save();
        var glass=new Rules.Request(packingGlassId,1);
        var oak=new Rules.Request(stationOakPlanks,32);
        var birch=new Rules.Request(stationBirchPlanks,32);
        efficiencyStart(stationMixed()?List.of(glass,oak,birch):List.of(oak,birch,glass),"全部 · "+suite+".litematic");
        stage=96;tick=0;
    }
    void stationCraftOrder() {
        var f=(Fulfill)AutoStock.task;
        if (!f.finished && serverTask==null) runServer(this::machine);
        if (stationMixed() && !stationMixedGlassFirst && !f.order.obtained.isEmpty()) {
            require(f.order.obtained.equals(Map.of(packingGlassId,1)),"glass is withdrawn before either crafting material");
            stationMixedGlassFirst=true;
        }
        if (f.stage==Fulfill.Stage.CRAFT && f.menu instanceof net.minecraft.world.inventory.CraftingMenu &&
                stationCraftOnTable.add(f.product))
            require(f.line.active() && f.position().equals(stationCraftTable.toString()),
                    "active station plan crafts at its fixed workbench: "+f.product);
        task();
        if (!f.finished || serverTask!=null) return;
        var crafted=Map.of(stationOakPlanks,32,stationBirchPlanks,32);
        var expected=Rules.sum(crafted,Map.of(packingGlassId,1));
        require(stationCraftOnTable.equals(crafted.keySet()) && f.order.crafted.equals(crafted) &&
                f.order.notes.stream().filter(n->n.startsWith("合成站 · ")).count()==2 &&
                f.order.obtained.equals(Map.of("minecraft:oak_log",8,"minecraft:birch_log",8,packingGlassId,1)),
                "two station plans craft both plank types from the exact logs");
        require(f.order.toStore()==0 && f.order.stored.equals(expected) && f.order.boxes.size()==1,
                "both station products and ordinary stock share the same tail box");
        runServer(w->{
            require(pulses==1 && at(w,stationPackingOutput).isEmpty() && at(w,box).isEmpty() &&
                    at(w,stationCraftOak).isEmpty() && at(w,stationCraftBirch).isEmpty() && at(w,source).isEmpty(),
                    "one ejection and exact physical ingredients and stock withdrawn");
            require(at(w,storage).countItem(Items.SHULKER_BOX)==1,"one station box in storage");
            if (stationMixed()) require(stationMixedGlassFirst && at(w,stationMixedManualBox).isEmpty() &&
                    w.getBlockState(stationMixedManualNote.pos()).getValue(NoteBlock.NOTE)==0,
                    "glass was collected first and the manual packer was unused");
            verifyPackingBoxes(at(w,storage),f.order.boxes);
            verifyPackingInventory(w);
        });
        stage=11;tick=0;
    }
    void stationPackingOrder() {
        var f=(Fulfill)AutoStock.task;
        if (!f.finished && serverTask==null) runServer(this::machine);
        if (f.stage==Fulfill.Stage.LOAD && packingPrevious!=Fulfill.Stage.LOAD) stationPackingLoads++;
        packingPrevious=f.stage;
        task();
        if (!f.finished || serverTask!=null) return;
        var expected=Map.of(packingGlassId,stationPackingCount);
        require(stationPackingLoads>=2 && f.order.obtained.equals(expected) && f.order.crafted.isEmpty() &&
                f.order.toStore()==0 && f.order.stored.equals(expected) && f.order.boxes.size()==1,
                "multiple loads of existing stock are delivered in one station box");
        runServer(w->{
            require(pulses==1 && at(w,stationPackingOutput).isEmpty() && at(w,box).isEmpty() &&
                    at(w,source).isEmpty(),"one station ejection collected and all requested stock withdrawn");
            var dst=at(w,storage);
            require(dst.countItem(Items.SHULKER_BOX)==1,"exactly one station box in storage");
            verifyPackingBoxes(dst,f.order.boxes);
            verifyPackingInventory(w);
        });
        stage=11;tick=0;
    }
    static final P mixedSecond=p(1,2),mixedFar=p(19,2);
    static final Area mixedArea=new Area(Mode.NORMAL,source,mixedSecond);
    static final String mixedTear="minecraft:ghast_tear",mixedRod="minecraft:blaze_rod",
            mixedMembrane="minecraft:phantom_membrane",mixedRedstone="minecraft:redstone",mixedGlass="minecraft:glass";
    boolean mixedMined;
    final Set<P> mixedVisits=new LinkedHashSet<>();
    void mixedFixture(ServerLevel w) {
        var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,net.minecraft.core.Direction.NORTH);
        w.setBlockAndUpdate(checkedLeft.pos(),chest.setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.LEFT));
        w.setBlockAndUpdate(checkedRight.pos(),chest.setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.RIGHT));
        fill(w,source,Items.GHAST_TEAR,4);
        at(w,source).setItem(1,new ItemStack(Items.BLAZE_ROD,6));
        at(w,source).setItem(2,new ItemStack(Items.REDSTONE,8));
        set(w,mixedSecond,Blocks.BARREL);
        fill(w,mixedSecond,Items.GHAST_TEAR,5);
        var loan=new ItemStack(Items.DYED_SHULKER_BOX.blue());
        loan.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(
                new ItemStack(Items.PHANTOM_MEMBRANE,9),new ItemStack(Items.FEATHER,7))));
        at(w,mixedSecond).setItem(8,loan);
        set(w,mixedFar,Blocks.BARREL);
        fill(w,mixedFar,Items.BLAZE_ROD,8);
    }
    void mixedScan() {
        AutoStock.start(new Scan(mc,AutoStock.db,List.of(mixedArea),false));
    }
    void verifyServuxFallback() {
        require(!new ServuxQuery(mc.level).available(),"isolated world has no Servux server");
        var loc=new Node(source,null);
        var tag=new net.minecraft.nbt.CompoundTag();
        tag.putString("id","minecraft:barrel");
        tag.putInt("x",source.x());tag.putInt("y",source.y());tag.putInt("z",source.z());
        tag.put("Items",new net.minecraft.nbt.ListTag());
        class Feed implements ServuxQuery.Source {
            ServuxQuery.Snapshot reply=new ServuxQuery.Snapshot(System.currentTimeMillis(),tag);
            int requests;
            public boolean available() {return true;}
            public boolean request(BlockPos pos) {requests++;return true;}
            public ServuxQuery.Snapshot snapshot(BlockPos pos) {return reply;}
        }
        var feed=new Feed();
        var query=new ServuxQuery(mc.level,feed);
        require(query.offer(loc) && query.offer(loc),"Servux queue accepts a loaded container and coalesces duplicates");
        query.tick();
        query.tick();
        require(feed.requests==1 && query.poll()==null,"cached pre-request snapshot is ignored");
        feed.reply=new ServuxQuery.Snapshot(System.currentTimeMillis()+1000,tag);
        query.tick();
        var scan=query.poll();
        require(scan!=null && scan.node().equals(loc) && scan.stacks().size()==27 &&
                scan.stacks().stream().allMatch(ItemStack::isEmpty),"fresh valid empty snapshot is distinct from a failed query");
        require(query.offer(loc),"Servux accepts a second request after draining the result");
        for (int i=0;i<61;i++) query.tick();
        scan=query.poll();
        require(feed.requests==2 && scan!=null && scan.node().equals(loc) && scan.stacks()==null,
                "missing fresh reply times out and returns a menu fallback result");
        var pair=Warehouse.node(mc.level,checkedLeft);
        var replies=new HashMap<BlockPos,ServuxQuery.Snapshot>();
        var asked=new LinkedHashSet<BlockPos>();
        query=new ServuxQuery(mc.level,new ServuxQuery.Source() {
            public boolean available(){return true;}
            public boolean request(BlockPos p){return asked.add(p);}
            public ServuxQuery.Snapshot snapshot(BlockPos p){return replies.get(p);}
        });
        require(pair.has(checkedRight) && query.offer(pair),"double chest accepted as a single node");
        query.tick();
        require(asked.equals(Set.of(checkedLeft.pos(),checkedRight.pos())),"only the two requested chest coordinates were queried");
        for (var p:List.of(checkedLeft,checkedRight)) {
            require(query.poll()==null,"incomplete chest not committed");
            var half=tag.copy();half.putString("id","minecraft:chest");
            half.putInt("x",p.x());half.putInt("y",p.y());half.putInt("z",p.z());
            replies.put(p.pos(),new ServuxQuery.Snapshot(System.currentTimeMillis()+2000,half));
            query.tick();
        }
        scan=query.poll();
        require(scan!=null && scan.stacks()!=null && scan.stacks().size()==54,"both complete halves yielded exactly 54 slots");
    }
    void startMixedStorage() {
        var db=AutoStock.db;
        verifyServuxFallback();
        db.world.depot.areas.removeIf(a->a.mode()==Mode.NORMAL);
        db.world.depot.register(mixedArea);
        var settings=new SettingsPage(new Dashboard());
        mc.gui.setScreen(settings);
        clickButton(settings,"版本与更新");
        require(mc.gui.screen() instanceof UpdatePage page && page.children().stream().anyMatch(child->
                child instanceof net.minecraft.client.gui.components.Button button &&
                        button.getMessage().getString().equals("检查更新") && button.active),
                "version page offers a manual update check");
        require(Updates.result().status()==Updates.Status.IDLE,"opening version page did not check the network");
        mc.gui.screen().onClose();
        var page=mixedOptions(settings);
        clickButton(page,"恢复默认");
        clickButton(page,"已关闭");
        clickButton(page,"已关闭");
        clickButton(page,"保存");
        var saved=new Data(db.base).cfg;
        require(saved.servuxQuery && saved.mixedStorage,"both warehouse switches saved to settings");
        page=mixedOptions(settings);
        require(page.children().stream().filter(child->child instanceof net.minecraft.client.gui.components.Button button &&
                button.getMessage().getString().contains("已开启")).count()==2,"warehouse options reopen with both switches enabled");
        clickButton(page,"恢复默认");
        clickButton(page,"保存");
        saved=new Data(db.base).cfg;
        require(!saved.servuxQuery && !saved.mixedStorage,"restoring warehouse defaults writes both disabled switches");
        page=mixedOptions(settings);
        clickButton(page,"已关闭");
        clickButton(page,"保存");
        saved=new Data(db.base).cfg;
        require(saved.servuxQuery && !saved.mixedStorage,"Servux switch saves independently from mixed storage");
        mixedScan();
        stage=82;tick=0;
    }
    OptionsPage mixedOptions(SettingsPage settings) {
        clickButton(settings,"仓库与扫描");
        return (OptionsPage)mc.gui.screen();
    }
    void mixedTransfer() throws Exception {
        var db=AutoStock.db;
        var dashboard=new Dashboard();
        mc.gui.setScreen(dashboard);
        clickButton(dashboard,"导入 / 导出");
        var page=(TransferPage)mc.gui.screen();
        clickButton(page,"导出文件");
        Path file=Path.of(page.field);
        require(Files.isRegularFile(file),"warehouse and rules export created a handoff file");
        db.world.depot.forget(new Node(source,null),mixedRod);
        require(db.world.depot.normalCount(mixedRod,true)==8,"test edit removed the near source before import");
        clickButton(page,"预览导入");
        require(page.pending!=null && page.pending.format().equals(Transfer.FORMAT) &&
                        page.pending.warehouse().normalSources(mixedRod).size()==2 &&
                        page.pending.warehouse().normalCount(mixedRod,true)==11 &&
                        page.pending.warehouse().bulkSource(mixedRod).node().p().equals(bulk),
                "import preview accepts mixed, duplicate normal, and bulk binding for the same item");
        clickButton(page,"备份并替换当前仓库");
        var persisted=Data.load(db.folder.resolve("warehouse.json"),Data.World.class,null).depot;
        require(db.world.depot.normalCount(mixedRod,true)==11 && persisted.normalCount(mixedRod,true)==11 &&
                        persisted.normalSources(mixedRod).size()==2 && persisted.normalCount(mixedGlass,true)==10 &&
                        db.cfg.servuxQuery && db.cfg.mixedStorage,
                "import restored and persisted mixed warehouse stock and settings");
        try (var files=Files.list(db.folder.resolve("backups"))) {
            var backup=files.max(Comparator.naturalOrder()).orElseThrow();
            require(Transfer.read(backup,db.dimension).warehouse().normalCount(mixedRod,true)==8,
                    "import backed up the pre-import warehouse");
        }
    }
    void mixedStorageOrder() throws Exception {
        var db=AutoStock.db;
        var wh=db.world.depot;
        if (stage==84) {
            if (serverTask!=null) return;
            mixedScan();
            next();return;
        }
        if (stage==86) {
            if (serverTask!=null) return;
            efficiencyStart(List.of(new Rules.Request(mixedTear,11),new Rules.Request(mixedRod,3),
                    new Rules.Request(mixedMembrane,3)),"全部 · mixed-storage.litematic");
            next();return;
        }
        var active=AutoStock.task;
        if (active.paused) throw new AssertionError(active.info()+" · "+active.reason);
        if ((stage==87 || stage==89) && !active.finished) {
            var f=(Fulfill)active;
            if (f.fetch.box!=null && f.fetch.box.phase==BoxRun.Phase.MINE) mixedMined=true;
            if (stage==89 && f.fetch.shelf!=null) mixedVisits.add(f.fetch.shelf.node().p());
            if (serverTask==null) runServer(this::machine);
            return;
        }
        if (!active.finished || serverTask!=null) return;
        if (stage==82) {
            require(!wh.scanMarks.get(mixedArea).green() && wh.normalCount(mixedTear,false)==0,
                    "legacy scan rejects mixed containers when the switch is off");
            var settings=new SettingsPage(new Dashboard());
            mc.gui.setScreen(settings);
            var page=mixedOptions(settings);
            clickButton(page,"已关闭");
            clickButton(page,"保存");
            mixedScan();next();return;
        }
        if (stage==83) {
            require(wh.scanMarks.get(mixedArea).green() && wh.retry.isEmpty() &&
                    wh.normalSources(mixedTear).size()==2 && wh.normalCount(mixedTear,true)==9 &&
                    wh.normalCount(mixedRod,true)==6 && wh.normalCount(mixedMembrane,true)==9,
                    "Servux unavailable: ordinary menu scan indexed both mixed barrels and the mixed loan box");
            runServer(w->{var origin=at(w,source);origin.setItem(2,new ItemStack(Items.GLASS,10));origin.setChanged();});
            next();return;
        }
        if (stage==85) {
            require(wh.scanMarks.get(mixedArea).green() && wh.normalCount(mixedRedstone,true)==0 &&
                    wh.normalCount(mixedGlass,true)==10 && wh.normalCount(mixedTear,true)==9,
                    "rescan replaced obsolete stock and counted each source once");
            runServer(w->{var origin=at(w,source);origin.setItem(0,new ItemStack(Items.GHAST_TEAR,2));origin.setChanged();});
            next();return;
        }
        if (stage==88) {
            wh.register(new Area(Mode.NORMAL,mixedFar,mixedFar));
            wh.register(new Area(Mode.BULK,bulk,bulk));
            require(wh.record(new ScanTarget(new Node(mixedFar,null),Mode.NORMAL),Map.of(mixedRod,8),false,true).startsWith("成功") &&
                    wh.record(new ScanTarget(new Node(bulk,null),Mode.BULK),Map.of(mixedRod,5),false,true).startsWith("成功"),
                    "same item bound to two ordinary sources and one bulk source");
            mixedTransfer();
            db.cfg.refillMillis=300; // Fast outage simulation for this order only.
            efficiencyStart(List.of(new Rules.Request(mixedRod,2)),"全部 · mixed-bulk-fallback.litematic");
            next();return;
        }
        var f=(Fulfill)active;
        if (stage==89) {
            require(new ArrayList<>(mixedVisits).equals(List.of(bulk,source)) &&
                            f.failedSources.getOrDefault(bulk,"").contains("大宗未补盒") &&
                            f.checked.contains(bulk) && !f.checked.contains(mixedFar) &&
                            f.order.obtained.equals(Map.of(mixedRod,2)) &&
                            f.order.stored.equals(Map.of(mixedRod,2)) && f.order.toStore()==0,
                    "bulk outage fell back to the nearest normal source and never inspected the farther source "+mixedVisits);
            require(wh.normalCount(mixedRod,true)==9 && wh.normalSources(mixedRod).size()==2,
                    "mixed warehouse counts reflect the successful withdrawal and untouched farther source");
            db.cfg.refillMillis=4000;
            db.cfg.mixedStorage=db.cfg.servuxQuery=false;
            db.settings();
            runServer(w->{
                require(at(w,bulk).isEmpty() && ItemStack.matches(at(w,source).getItem(1),new ItemStack(Items.BLAZE_ROD,1)) &&
                                ItemStack.matches(at(w,mixedFar).getItem(0),new ItemStack(Items.BLAZE_ROD,8)),
                        "server left the distant barrel untouched after fulfilling the fallback order");
                efficiencyDelivery(w,1,Map.of(mixedRod,2));
            });
            stage=11;tick=0;return;
        }
        var shipped=Map.of(mixedTear,7,mixedRod,3,mixedMembrane,3);
        require(f.order.obtained.equals(shipped) && f.order.stored.equals(shipped) && f.order.crafted.isEmpty(),
                "projection took exact live stock across two mixed barrels and a returned box "+f.order.obtained);
        require(mixedMined && f.order.toStore()==4 && f.order.issues.keySet().equals(Set.of(mixedTear)) &&
                Files.readString(f.reportPath).lines().anyMatch(l->l.contains("原始需求缺") && l.contains("4")),
                "live shortage of four appears in the saved report");
        runServer(w->{
            var origin=at(w,source);
            var other=at(w,mixedSecond);
            require(origin.getItem(0).isEmpty() && other.getItem(0).isEmpty() &&
                    ItemStack.matches(origin.getItem(1),new ItemStack(Items.BLAZE_ROD,3)) &&
                    ItemStack.matches(origin.getItem(2),new ItemStack(Items.GLASS,10)),
                    "server barrels kept unrelated and leftover loose stock in their original slots");
            var returned=other.getItem(8);
            require(returned.is(Items.DYED_SHULKER_BOX.blue()) && Slots.counts(Slots.contents(returned)).equals(
                    Map.of(mixedMembrane,6,"minecraft:feather",7)),"mixed blue box returned to slot 8 with unrelated feathers intact");
            require(ItemStack.matches(w.getServer().getPlayerList().getPlayers().getFirst().getInventory().getItem(9),
                    new ItemStack(Items.COBBLESTONE,12)),"personal carried stock is intact");
            efficiencyDelivery(w,0,shipped);
            at(w,bulk).clearContent();
            at(w,bulk).setChanged();
        });
        next();
    }
    void fixture(ServerLevel w) {
        var pl=w.getServer().getPlayerList().getPlayers().getFirst();
        for(int x=-4;x<=21;x++)for(int z=-5;z<=5;z++) set(w,new P(x,Y-1,z),Blocks.SMOOTH_STONE);
        if (road()) for (int x=1;x<=19;x++) set(w,new P(x,Y-1,-1),Blocks.SOUL_SOIL);
        if (suite.equals("carpet")) for (int x=1;x<=19;x++) set(w,p(x,-1),Blocks.CARPET.red());
        if (!suite.equals("maintenance")) {
            set(w,source,bulkSupply()?Blocks.SHULKER_BOX:boxTest() && !distantBox()?Blocks.CHEST:Blocks.BARREL);
            fill(w,source,Items.COBBLESTONE,120);
        }
        if (high()) for (int i=0;i<elevated.size();i++) {
            P p=new P(i+2,Y+elevation(),-1);
            for (int j=0;j<elevation();j++) {
                if (recess()) set(w,new P(i+2,Y+j,j==0?-1:-2),Blocks.SMOOTH_STONE);
                else set(w,new P(i+2,Y+j,-1),elevation()==7?Blocks.CHEST:Blocks.SMOOTH_STONE);
            }
            set(w,p,Blocks.CHEST);fill(w,p,elevated.get(i),i+1);
        }
        if (extended()) {
            var stacks=new ArrayList<ItemStack>();
            for (int i=0;i<27;i++) stacks.add(new ItemStack(Items.COBBLESTONE,64));
            ItemStack unit=new ItemStack(Items.SHULKER_BOX);
            unit.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(stacks));
            at(w,source).clearContent();at(w,source).setItem(8,unit);
            for (int i=0;i<row.size();i++) {
                P loc=new P(i,Y+4,-3);
                set(w,loc,Blocks.SHULKER_BOX);fill(w,loc,row.get(i),i+3);
            }
        }
        set(w,box,Blocks.SHULKER_BOX); set(w,note,Blocks.NOTE_BLOCK);
        if (pickupCase()) {
            var old=new ItemEntity(w,15.5,Y,4.5,new ItemStack(Items.SHULKER_BOX));
            old.setDeltaMovement(0,0,0);old.setPickUpDelay(6000);w.addFreshEntity(old);
        }
        set(w,full,Blocks.BARREL);fill(w,full,Items.DIRT,1728);
        set(w,storage,Blocks.BARREL);set(w,craft,Blocks.CRAFTING_TABLE);set(w,cutter,Blocks.STONECUTTER);
        if (forceSpare()) at(w,storage).setItem(8,new ItemStack(Items.OAK_PLANKS,41));
        set(w,bulk,Blocks.SHULKER_BOX);fill(w,bulk,Items.IRON_BLOCK,64);
        set(w,stone,Blocks.BARREL);fill(w,stone,Items.STONE,42);
        if (boxTest()) {
            for(int x=-4;x<=21;x++) for(int z=-5;z<=5;z++) if (w.getBlockState(p(x,z).pos()).isAir())
                set(w,p(x,z),Blocks.CARPET.red());
            if (distantBox()) {
                for(P support:List.of(source,stone,full,storage)) set(w,P.of(support.pos().above()),Blocks.CARPET.red());
                set(w,p(9,0),Blocks.AIR);
                set(w,new P(9,Y-1,0),Blocks.GLASS);
                for(int z=-2;z<=2;z++) for(int y=Y;y<Y+3;y++) set(w,new P(5,y,z),Blocks.GLASS);
            }
        }
        if (colors()) {
            set(w,p(8,2),Blocks.BARREL);fill(w,p(8,2),Items.GOLD_INGOT,20);
            at(w,p(8,2)).setItem(1,new ItemStack(Items.EMERALD));
        }
        if (routes()) {
            if (pure()) {
                fill(w,source,Items.COBBLESTONE,5);
                set(w,p(9,2),Blocks.BARREL);fill(w,p(9,2),Items.BLACKSTONE,skipFurnace()?3:8);
                set(w,p(2,2),Blocks.BARREL);fill(w,p(2,2),Items.COBBLED_DEEPSLATE,64);
            }
            set(w,p(1,2),Blocks.BARREL);fill(w,p(1,2),Catalog.stack("minecraft:white_wool_slab").getItem(),10);
            set(w,p(3,2),Blocks.BARREL);fill(w,p(3,2),Catalog.stack("minecraft:red_dye").getItem(),10);
            set(w,p(5,2),Blocks.BARREL);fill(w,p(5,2),Catalog.stack("minecraft:light_blue_wool").getItem(),12);
            set(w,p(7,2),Blocks.BARREL);fill(w,p(7,2),Items.STONE_STAIRS,1);
            set(w,p(8,2),Blocks.BARREL);fill(w,p(8,2),Catalog.stack("minecraft:red_wool").getItem(),30);
        }
        if (gates()) {
            set(w,p(1,2),Blocks.BARREL);fill(w,p(1,2),Items.BIRCH_LOG,32);
            set(w,p(3,2),Blocks.BARREL);fill(w,p(3,2),Items.STICK,716);
            set(w,p(5,2),Blocks.BARREL);fill(w,p(5,2),Items.OAK_LOG,58);
            set(w,p(7,2),Blocks.BARREL);
        }
        pl.getInventory().clearContent();pl.getInventory().setItem(9,new ItemStack(Items.COBBLESTONE,12));
        if (multiOrder()) {
            var unit=new ItemStack(Items.SHULKER_BOX);
            unit.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.FURNACE))));
            at(w,source).setItem(8,unit);
            set(w,p(1,2),Blocks.BARREL);fill(w,p(1,2),Items.CRAFTING_TABLE,3);
            set(w,p(3,2),Blocks.BARREL);fill(w,p(3,2),Items.CHEST,4);
            for (int i=0;i<36;i++) if (i!=9 && i!=8 && i!=10 && i!=11 && i!=12)
                pl.getInventory().setItem(i,new ItemStack(Items.DIRT,3));
        }
        if (tightDrops()) for (int i=0;i<34;i++) if (i!=9) pl.getInventory().setItem(i,new ItemStack(Items.GLASS,3));
        if (batches()) {
            set(w,p(1,2),Blocks.BARREL);fill(w,p(1,2),Items.OAK_LOG,chain()?192:plankCount()/4+(forceBatch()?10:0));
            if (tight() || chain()) for(int i=0;i<(chain()?28:32);i++) if (i!=9) pl.getInventory().setItem(i,new ItemStack(Items.DIRT,2+i));
        }
        if (gates()) pl.getInventory().setItem(10,new ItemStack(Items.BIRCH_LOG,3));
        if (fullStash()) {
            List<Item> contents=new ArrayList<>(row);
            for (String color:Choices.COLORS.subList(0,7)) contents.add(Catalog.stack(Choices.color(color,"wool")).getItem());
            for (int i=0;i<contents.size();i++) {
                pl.getInventory().setItem(i==9?27:i,new ItemStack(contents.get(i),64));
                extraItems.put(Catalog.id(contents.get(i)),64);
            }
        }
        if (release()) for(int i=0;i<9;i++) pl.getInventory().setItem(i,new ItemStack(Items.DIRT,2+i));
        if (naming()) {
            set(w,anvil,Blocks.ANVIL);
            set(w,xp,Blocks.BARREL);fill(w,xp,Items.EXPERIENCE_BOTTLE,32);
            set(w,extra,Blocks.BARREL);fill(w,extra,Items.EXPERIENCE_BOTTLE,24);
            set(w,spare,Blocks.BARREL);fill(w,spare,Items.ANVIL,noSpare()?0:4);
            for(int i=0;i<9;i++) pl.getInventory().setItem(i,new ItemStack(Items.DIRT,2+i));
        }
        if (meal()) {
            set(w,p(3,2),Blocks.BARREL);fill(w,p(3,2),Items.COOKED_BEEF,20);
            at(w,p(3,2)).setItem(1,new ItemStack(Items.DIRT,4));
            for(int i=0;i<9;i++) pl.getInventory().setItem(i,new ItemStack(Items.DIRT,2+i));
            pl.getFoodData().setSaturation(0);pl.getFoodData().setFoodLevel(mealOrder()?20:6);
        }
        if (suite.equals("maintenance")) {
            set(w,xp,Blocks.BARREL);fill(w,xp,Items.EXPERIENCE_BOTTLE,64);
            set(w,source,Blocks.CHEST);at(w,source).setItem(8,caseOfStone());
            set(w,p(2,2),Blocks.BARREL);
            for (int i=0;i<9;i++) pl.getInventory().setItem(i,new ItemStack(Items.DIRT,2+i));
            pl.getInventory().setItem(11,new ItemStack(Items.EXPERIENCE_BOTTLE,7));
            wornBoots(w,true);
        }
        if (efficiency()) efficiencyFixture(w);
        if (packing() || packingRecovery()) packingFixture(w);
        if (packingRecovery()) at(w,packingSecond).clearContent();
        if (stationPacking() || stationCraft()) stationPackingFixture(w);
        if (stockCheck()) stockFixture(w);
        if (mixedStorage()) mixedFixture(w);
        if (grounded()) pl.connection.teleport(2.1,Y,1.9,0f,0f);
        else if (recess()) pl.connection.teleport(2.5,Y,4.5,0f,0f);
        else pl.connection.teleport(0.5,Y,0.5,0f,0f);
        pl.setGameMode(GameType.SURVIVAL);
        pl.inventoryMenu.broadcastChanges();
        initialized=true;
    }
    void machine(ServerLevel w) {
        if (stationMixed() && w.getBlockState(stationMixedManualNote.pos()).getValue(NoteBlock.NOTE)!=0)
            throw new AssertionError("the manual packer ejected instead of the station");
        if (supplyTest() || restockBox()) {
            var player=w.getServer().getPlayerList().getPlayers().getFirst();
            var c=at(w,source);
            int taken=player.getInventory().countItem(Items.COBBLESTONE)-12;
            int before=c.countItem(Items.COBBLESTONE);
            if (restockBox() && stockChanges==0 && c.getItem(8).isEmpty()) {
                c.setItem(3,new ItemStack(Items.COBBLESTONE,19));stockChanges++;
            } else if (supplyTest() && stockChanges==0 && taken==52 && before==68) {
                c.setItem(2,new ItemStack(Items.COBBLESTONE,20));stockChanges++;
            } else if (supplyTest() && stockChanges==1 && taken==64 && before==76) {
                c.clearContent();
                c.setItem(5,new ItemStack(Items.COBBLESTONE,shortSupply()?7:bulkSupply()?18:11));stockChanges++;
            } else if (supplyTest() && stockChanges==2 && taken==75 && player.containerMenu==player.inventoryMenu) {
                c.setItem(7,new ItemStack(Items.COBBLESTONE,37));stockChanges++;
            }
            if (before!=c.countItem(Items.COBBLESTONE)) {
                c.setChanged();player.containerMenu.broadcastChanges();
                record("external stock "+before+" -> "+c.countItem(Items.COBBLESTONE)+" after taking "+taken);
            }
        }
        if (boxTest()) {
            var player=w.getServer().getPlayerList().getPlayers().getFirst();
            var bag=new ArrayList<String>();
            for (int i=0;i<36;i++) if (!player.getInventory().getItem(i).isEmpty())
                bag.add(i+"="+player.getInventory().getItem(i));
            if (!lastBag.equals(bag.toString())) {lastBag=bag.toString();record("server bag "+lastBag);}
        }
        if (drops() && !scattered && AutoStock.task instanceof Fulfill &&
                (tableDrops()?w.getServer().getPlayerList().getPlayers().getFirst().containerMenu instanceof net.minecraft.world.inventory.CraftingMenu:
                at(w,source).countItem(Items.COBBLESTONE)<120)) {
            var player=w.getServer().getPlayerList().getPlayers().getFirst();
            scattered=true;
            scatter(w,player,new ItemStack(Items.COBBLESTONE,7));
            var named=new ItemStack(tableDrops()?Items.FURNACE:Items.DIRT,3);
            named.set(DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("杂物留存"));
            scatter(w,player,named);
            record("scattered seven cobble and three named "+named);
        }
        if (naming() && !broken) {
            var player=w.getServer().getPlayerList().getPlayers().getFirst();
            for (var item:player.getInventory().getNonEquipmentItems()) if (ContainerList.key(item).equals(
                    renameCraft()?"minecraft:furnace|炉一":firstName)) {
                w.removeBlock(anvil.pos(),false);broken=true;
                record("broke anvil after first rename");break;
            }
        }
        var srv=describe(w.getServer().getPlayerList().getPlayers().getFirst());
        if(!srv.equals(serverCraft)) {record("SERVER "+srv);serverCraft=srv;}
        if (fastCraft()) {
            var pl=w.getServer().getPlayerList().getPlayers().getFirst();
            if (pl.containerMenu instanceof net.minecraft.world.inventory.CraftingMenu menu) {
                var inv=pl.getInventory();
                var slot=menu.getSlot(1);
                int made=inv.countItem(Items.OAK_PLANKS);
                if (made>0 && made==lastRefill && slot.getItem().isEmpty())
                    throw new AssertionError("auto-refilled grid was emptied before next shift");
                if (made>lastRefill && made<plankCount() && made%256==0 && slot.getItem().isEmpty()) {
                    for (int i=0;i<36;i++) if (inv.getItem(i).is(Items.OAK_LOG)) {
                        var refill=inv.removeItemNoUpdate(i);
                        slot.set(refill);
                        menu.broadcastFullState();
                        lastRefill=made;
                        record("external refill after "+made+" planks, supplied "+refill.getCount()+" logs");
                        break;
                    }
                }
            }
        }
        if (gates() && !refilled) {
            var pl=w.getServer().getPlayerList().getPlayers().getFirst();
            if (pl.containerMenu instanceof net.minecraft.world.inventory.CraftingMenu menu && menu.getSlot(1).getItem().isEmpty()) {
                var inv=pl.getInventory();
                if (inv.countItem(Items.BIRCH_PLANKS)!=128) return;
                for (int i=0;i<36;i++) if (inv.getItem(i).is(Items.BIRCH_PLANKS) && inv.getItem(i).getCount()==64) {
                    int to=i==30?31:30;
                    if (!inv.getItem(to).isEmpty()) continue;
                    inv.setItem(to,inv.removeItemNoUpdate(i));
                    for (int j=0;j<36;j++) if (inv.getItem(j).is(Items.BIRCH_LOG)) {
                        menu.getSlot(1).set(inv.removeItemNoUpdate(j));break;
                    }
                    menu.broadcastFullState();
                    refilled=true;
                    record("server shifted output and refilled "+describe(pl));
                    break;
                }
            }
        }
        int current=w.getBlockState(note.pos()).getValue(NoteBlock.NOTE);
        if (pickupCase() && (current!=pulse || pulses>0)) {
            var player=w.getServer().getPlayerList().getPlayers().getFirst();
            if (current!=pulse) {
                pulse=current;pulses++;
                beforeDistance=Math.sqrt(box.dist(player.position()));
                record("pulse at "+player.position()+" distance "+beforeDistance);
            }
            if (++pickupTime<32) {
                if (Math.sqrt(box.dist(player.position()))<beforeDistance-1.6) walkedBeforeDrop=true;
                return;
            }
            if (movingBox==null) {
                var c=at(w,box);
                var stacks=new ArrayList<ItemStack>();
                for(int i=0;i<27;i++) stacks.add(c.getItem(i).copy());
                actualBox=new ItemStack(Items.SHULKER_BOX);
                actualBox.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(stacks));
                c.clearContent();w.removeBlock(box.pos(),false);
                set(w,box,Blocks.SHULKER_BOX);
                boolean top=suite.contains("top");
                movingBox=top?new ItemEntity(w,10.5,Y+1.05,2.5,actualBox.copy()):
                        new ItemEntity(w,13.4,Y+.1,.5,new ItemStack(Items.SHULKER_BOX));
                movingBox.setDeltaMovement(0,0,0);movingBox.setPickUpDelay(top?5:6000);w.addFreshEntity(movingBox);
                record("delayed spawn "+movingBox.position()+" player "+player.position());
            }
            if (!suite.contains("top") && !foundHidden && player.distanceToSqr(movingBox)<2.5) {
                if (!movedDrop) {
                    movedDrop=true;movingBox.teleportTo(6.5,Y+.2,-2.5);
                    record("hidden drop followed, moved to "+movingBox.position());
                } else {
                    foundHidden=true;
                    movingBox.setItem(actualBox.copy());movingBox.setPickUpDelay(4);
                    record("reached moving item before contents visible "+player.position());
                }
            }
            return;
        }
        if (current==pulse) return;
        pulse=current;pulses++;
        var c=at(w,box);if (c==null) return;
        List<ItemStack> stacks=new ArrayList<>();
        for (int i=0;i<27;i++) stacks.add(c.getItem(i).copy());
        ItemStack output=new ItemStack(Items.SHULKER_BOX);
        output.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(stacks));
        c.clearContent();w.removeBlock(box.pos(),false);
        if (stationPacking() || stationCraft()) {
            var target=at(w,stationPackingOutput);
            require(target.isEmpty(),"station ejection output has space");
            target.setItem(0,output);target.setChanged();
            set(w,box,Blocks.SHULKER_BOX);
            return;
        }
        ItemEntity drop=new ItemEntity(w,10.5,Y+0.22,0.5,output);
        drop.setDeltaMovement(0,0,0);drop.setPickUpDelay(5);w.addFreshEntity(drop);
        set(w,box,Blocks.SHULKER_BOX);
        if (drops()) {
            var loots=new ItemEntity(w,10.5,Y+.22,.5,new ItemStack(Items.FEATHER,4));
            loots.setDeltaMovement(0,0,0);loots.setPickUpDelay(5);w.addFreshEntity(loots);
        }
    }
    void setup() {
        if (boxTest()) {
            var cfg=baritone.api.BaritoneAPI.getSettings();
            cfg.allowBreak.value=cfg.allowPlace.value=cfg.allowInventory.value=cfg.allowWaterBucketFall.value=true;
            cfg.allowParkour.value=cfg.rightClickContainerOnArrival.value=true;
            cfg.allowBreakAnyway.value=List.of(Blocks.GLASS);cfg.maxFallHeightNoWater.value=6;
            safeSettings(false);
        }
        if (pickupCase()) {
            var settings=baritone.api.BaritoneAPI.getSettings();
            settings.freeLook.value=false;
            settings.allowSprint.value=false;
            settings.remainWithExistingLookDirection.value=true;
            settings.smoothLook.value=true;
        }
        var db=AutoStock.db;
        var wh=db.world.depot;
        // Test profiles persist across launches. Restore the timing and feature defaults
        // before a different suite simulates a delayed refill.
        db.cfg.refillMillis=4000;
        db.cfg.mixedStorage=db.cfg.servuxQuery=false;
        db.cfg.noCraft.clear();
        db.cfg.choices.clear();
        db.settings();
        if (high()) wh.register(highRow());
        wh.register(new Area(Mode.NORMAL,storage,source));
        wh.register(new Area(Mode.NORMAL,stone,source));
        if (extended()) wh.register(new Area(Mode.BULK,new P(0,Y+4,-3),new P(row.size()-1,Y+4,-3)));
        wh.register(new Area(Mode.STORE,storage,full));
        wh.register(new Machine(box,note));
        AutoStock.register(Mode.TABLE);
        mc.hitResult=new net.minecraft.world.phys.BlockHitResult(craft.center(),net.minecraft.core.Direction.UP,craft.pos(),false);
        require(AutoStock.select(false) && wh.tables.contains(craft),"right click records table");
        wh.cutters.add(cutter);db.save();
        if (naming()) {
            for (Mode mode:List.of(Mode.ANVIL,Mode.XP)) {
                if (mode==Mode.XP && noXp()) continue;
                P target=mode==Mode.XP?(standalone()?extra:xp):anvil;
                wh.stations(mode).add(target);
            }
            db.cfg.renamed.clear();db.settings();db.save();
        }
        AutoStock.ensureCatalog();
        record("catalog items="+Catalog.items.size()+" recipes="+AutoStock.recipes().recipes.size());
        require(AutoStock.recipes().recipes.containsKey("minecraft:furnace"),"recipe book furnace");
        require(AutoStock.recipes().recipes.get("minecraft:stone_stairs").stream().anyMatch(r->r.tool()==Planner.Tool.CUTTER),"stonecutting list");
        require(Arrays.stream(mc.options.keyMappings).filter(k->k.getName().startsWith("key.autostock.")).toList()
                .equals(List.of(AutoStock.home)),"only main screen mapping");
        if (suite.equals("catalog")) {
            var ids=Choices.list(AutoStock.recipes().recipes).keySet();
            AutoStock.recipes().recipes.forEach((id,recipes)->{
                if (!ids.contains(id)) return;
                record("SOURCE "+id+" "+recipes.stream().map(r->r.tool()+" "+r.slots().stream().filter(a->!a.isEmpty()).distinct().toList()).distinct().toList().toString());
            });
        }
    }
    void shot(String name) {
        Screenshot.grab(mc.gameDirectory,name+".png",mc.gameRenderer.mainRenderTarget(),1,c->{});
    }
    void clickButton(Page page,String text) {
        var button=page.children().stream().filter(c->c instanceof net.minecraft.client.gui.components.Button b &&
                b.getMessage().getString().contains(text) && b.active).map(c->(net.minecraft.client.gui.components.Button)c)
                .findFirst().orElseThrow(()->new AssertionError("No active button "+text+" in "+page.getTitle().getString()));
        require(page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(button.getX()+4,button.getY()+5,
                new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0)),false),
                "click "+text);
        require(page.warning.isEmpty(),page.warning);
    }
    void stockSort(Stockroom shelf) {
        var cfg=AutoStock.db.cfg;
        var old=cfg.stockSort;
        for (var sort:List.of(Stockroom.Sort.CREATIVE,Stockroom.Sort.ID,Stockroom.Sort.COUNT,old)) {
            if (cfg.stockSort!=sort) clickButton(shelf,sort.title);
            require(new Data(AutoStock.db.base).cfg.stockSort==sort,"sort saved "+sort);
            var ids=shelf.entries.stream().map(Shelf::item).toList();
            require(ids.size()>=3,"shelves for sorting");
            if (sort==Stockroom.Sort.ID) require(ids.equals(ids.stream().sorted().toList()),"id order");
            if (sort==Stockroom.Sort.COUNT) {
                var amounts=shelf.entries.stream().map(Shelf::quantity).toList();
                require(amounts.equals(amounts.stream().sorted(Comparator.reverseOrder()).toList()),"count order");
            }
            if (sort==Stockroom.Sort.CREATIVE) {
                var expected=net.minecraft.world.item.CreativeModeTabs.searchTab().getDisplayItems().stream()
                        .map(Catalog::id).distinct().filter(ids::contains).toList();
                require(ids.equals(expected),"creative order "+ids+" vs "+expected);
            }
            record("SORT "+sort+" "+ids);
        }
    }
    void checkMainButtons(Stockroom shelf) {
        var db=AutoStock.db;
        var wh=db.world.depot;
        var page=new Dashboard();
        mc.gui.setScreen(page);
        clickButton(page,"登记管理");
        var list=(Records)mc.gui.screen();
        int expected=(int)wh.areas.stream().filter(a->!a.mode().supply()).count()+wh.machines.size()+wh.tables.size()+wh.cutters.size()+
                wh.food.size()+wh.anvils.size()+wh.bottles.size();
        require(!list.scanning && list.list.size()==expected && !wh.shelves.isEmpty(),"no individual stock rows");
        clickButton(list,"返回");
        clickButton(page,"设置");
        var settings=(SettingsPage)mc.gui.screen();
        if (!db.cfg.fastCraft) clickButton(settings,"已关闭");
        clickButton(settings,"已开启");
        require(!new Data(db.base).cfg.fastCraft,"fast craft off persisted");
        clickButton(settings,"已关闭");
        require(new Data(db.base).cfg.fastCraft,"fast craft on persisted");
        clickButton(settings,"返回");
        mc.gui.setScreen(shelf);
    }
    void projectionEdits() throws Exception {
        var root=Path.of(System.getProperty("autostock.samples","../tests"),"inventory-check.litematic").toAbsolutePath().normalize();
        mc.gui.setScreen(new Dashboard());clickButton((Dashboard)mc.gui.screen(),"投影备货");
        var select=(ProjectionPage)mc.gui.screen();
        require(!select.containers,"building materials selected by default");
        clickButton(select,"投影容器备货");
        require(select.containers,"switch to containers");
        select.choose(root);
        require(select.inventory.inventories()==1 && select.inventory.items().size()==3,"inventory reader");
        clickButton(select,"备货预览");
        var preview=(Preview)mc.gui.screen();
        require(preview.edited().count()==69 && preview.edited().lines().size()==3,"actual quantities, no threshold");
        clickButton(preview,"全部不改名");
        require(preview.edited().count()==69 && preview.edited().lines().size()==1,"plain merge");
        clickButton(preview,"全部改名");
        clickButton(preview,"×");
        require(preview.edited().count()==66 && preview.edited().lines().size()==2,"delete plain item");
        var edit=preview.children().stream().filter(c->c instanceof net.minecraft.client.gui.components.EditBox)
                .map(c->(net.minecraft.client.gui.components.EditBox)c).filter(e->e.getValue().equals("64")).findFirst().orElseThrow();
        edit.setValue("11");
        require(preview.edited().count()==13 && preview.edited().lines().get("minecraft:iron_ingot|测试甲").target()==11,
                "edited named item "+preview.edited().lines());
        clickButton(preview,"添加物品");
        var picker=(ItemPage)mc.gui.screen();
        picker.search.setValue("minecraft:stone");
        picker.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(picker.x+picker.split+13,picker.y+68,
                new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0)),false);
        require(preview.edited().count()==14 && preview.edited().lines().get("minecraft:stone").target()==1,"added item");
        var amounts=new LinkedHashMap<String,Integer>();
        amounts.put("minecraft:stone",100);amounts.put("minecraft:iron_ingot",90);
        Preview.open(new Dashboard(),amounts,"全部 · 投影");
        preview=(Preview)mc.gui.screen();clickButton(preview,"×");
        preview.amounts.put("minecraft:iron_ingot","12");
        preview.onClose();
        require(AutoStock.lastTicket.count()==12 && AutoStock.lastTicket.lines().size()==1,"ordinary projection edits remembered");
        mc.gui.setScreen(null);
    }
    void openRoute(ChoicePage page,String query) {
        page.search.setValue(query);
        require(page.results.size()==1,"one result for "+query+" got "+page.results.stream().map(e->e.id).toList());
        page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(page.x+45,page.y+ChoicePage.TOP+6,
                new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0)),false);
        require(mc.gui.screen() instanceof RoutePage,"open route "+query);
    }
    void checkCategories(ChoicePage page) {
        var initial=page.results;
        require(initial.equals(initial.stream().sorted(Choices.ORDER).toList()),"stable category order");
        var cfg=AutoStock.db.cfg.choices;
        var saved=new HashMap<>(cfg);
        var last=initial.getLast();
        last.choose(cfg,new Rules.Preference(last.preferred));
        page.search.setValue("oak");
        page.search.setValue("");
        require(page.results.equals(initial),"editing preference does not reorder rows");
        cfg.clear();cfg.putAll(saved);
        for (var cat:List.of(Choices.Category.DYES,Choices.Category.WORK,Choices.Category.WOOD,Choices.Category.STONE,
                Choices.Category.METAL,Choices.Category.OTHER,Choices.Category.COLORS_16,Choices.Category.ALL)) {
            var tab=page.children().stream().filter(c->c instanceof net.minecraft.client.gui.components.Button button &&
                    button.getMessage().getString().equals(cat.title)).map(c->(net.minecraft.client.gui.components.Button)c)
                    .findFirst().orElseThrow();
            page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(tab.getX()+3,tab.getY()+5,
                    new net.minecraft.client.input.MouseButtonInfo(1,0)),false);
            var expected=initial.stream().filter(e->cat==Choices.Category.ALL || e.category()==cat).toList();
            require(!expected.isEmpty() && page.results.equals(expected),"category "+cat.title+" "+page.results.size());
            record(cat.title+" "+page.results.stream().map(e->e.id.replace("minecraft:","")).toList());
        }
        for (String term:List.of("收纳袋","潜影盒","潜隐盒","minecraft:blue_bundle","minecraft:green_shulker_box")) {
            page.search.setValue(term);
            require(page.results.size()==1 && page.results.getFirst().grouped() && page.results.getFirst().options.size()==17,
                    "single 16-colour result for "+term);
        }
    }
    void openContainerChoices(ChoicePage page,String term) {
        page.search.setValue(term);
        page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(page.x+50,page.y+ChoicePage.TOP+5,
                new net.minecraft.client.input.MouseButtonInfo(1,0)),false);
        require(mc.gui.screen() instanceof RoutePage,"opened "+term);
    }
    net.minecraft.client.input.MouseButtonEvent event(int x,int y) {
        return new net.minecraft.client.input.MouseButtonEvent(x,y,new net.minecraft.client.input.MouseButtonInfo(
                com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0));
    }
    void move(RoutePage page,String option,int target) {
        int index=page.order.indexOf(option);
        require(index>=0,"found "+option);
        var s=page.scroll;
        s.offset=Math.clamp(index,0,s.max);
        int x=page.x+16;
        int y=page.y+page.top+(index-s.offset)*RoutePage.ROW+10;
        require(page.mouseClicked(event(x,y),false),"press drag handle");
        while (target<s.offset || target>=s.offset+s.visible) {
            int old=s.offset;
            int edge=target<s.offset?s.y:s.y+s.h-1;
            page.mouseDragged(event(x,edge),0,edge-y);
            for (int i=0;i<3;i++) page.tick();
            require(old!=s.offset,"drag autoscroll");
        }
        int end=page.y+page.top+(target-s.offset)*RoutePage.ROW+10;
        page.mouseDragged(event(x,end),0,end-y);
        require(page.mouseReleased(event(x,end)) && page.warning.isEmpty(),"release "+option+" "+page.warning);
        require(page.order.get(target).equals(option),"priority "+target+" "+option);
    }
    void toggleRoute(RoutePage page,String option) {
        int index=page.order.indexOf(option);
        page.scroll.offset=Math.clamp(index,0,page.scroll.max);
        boolean was=page.blocked.contains(option);
        var click=event(page.x+page.w-44,page.y+page.top+(index-page.scroll.offset)*RoutePage.ROW+11);
        page.mouseClicked(click,false);page.mouseReleased(click);
        require(was!=page.blocked.contains(option) && page.warning.isEmpty(),"toggle "+option);
    }
    void pickBlack(RoutePage colors) {
        var group=colors.entry;
        move(colors,Choices.color("black",group.family),0);
        colors.onClose();
        var saved=new Data(AutoStock.db.base).cfg.choices;
        require(mc.gui.screen() instanceof ChoicePage && group.shared(saved).item().equals(
                Choices.color("black",group.family)),"black base persisted "+group.family);
        group.reset(AutoStock.db.cfg.choices);AutoStock.db.settings();
    }
    void task() {
        if (grounded() && mc.player.getY()>Y+.15) leftFloor=true;
        if (recess() && mc.player.getY()>Y+.15 && mc.player.getX()>1.65 && mc.player.getX()<7.35) {
            nearestWall=Math.min(nearestWall,mc.player.getZ());
            if (nearestWall<=.28) throw new AssertionError("jump advanced into recessed wall "+nearestWall+" at "+mc.player.position());
        }
        if (high() && !mc.player.onGround() && !AutoStock.task.position().isEmpty() &&
                highMenus.add(AutoStock.task.position())) airborneOpens++;
        if (pickupCase()) {
            var pos=mc.player.position();
            if (AutoStock.task.walk.active() && prior!=null && pos.subtract(prior).horizontalDistanceSqr()>.01) {
                var movement=pos.subtract(prior).multiply(1,0,1).normalize();
                var facing=mc.player.getLookAngle().multiply(1,0,1).normalize();
                ++travelTicks;
                if (movement.dot(facing)>.6) ++forwardTicks;
                else if (movement.dot(facing)<-.2) record("backwards "+movement+" facing "+facing);
            }
            prior=pos;
        }
        String live=describe(mc.player);
        if(!live.equals(lastCraft)) {record("CLIENT "+live);lastCraft=live;}
        var t=AutoStock.task;
        String info=t.info()+" "+(t.paused?t.reason:"");
        if (!last.equals(info)) {record(info+" @"+mc.player.blockPosition());last=info;}
        if (t.paused && t instanceof Fulfill f) {
            for(int i=0;i<36;i++) {
                var now=f.cargo.inv.getItem(i);
                if (!ItemStack.matches(f.cargo.expected[i],now))
                    record("slot "+i+" expected "+f.cargo.expected[i]+" got "+now);
            }
            record("selected="+f.cargo.inv.getSelectedSlot()+" cursor="+mc.player.containerMenu.getCarried()+
                    " screen="+mc.gui.screen()+" position="+mc.player.position());
        }
        if (t.paused) throw new AssertionError(t.reason);
        if (t instanceof Fulfill f && !t.finished) {
            // Hold the next test action until the server edit reaches the open menu.
            if (supplyTest() && f.stage==Fulfill.Stage.TAKE) {
                int taken=f.order.obtained.getOrDefault("minecraft:cobblestone",0);
                if (f.fetch.phase==CollectionRun.Phase.MOVE && f.menu!=null) {
                    if (taken==52 && f.menu.getSlot(2).getItem().getCount()!=20 ||
                            taken==64 && f.menu.getSlot(5).getItem().isEmpty()) f.delay=Math.max(1,f.delay);
                } else if (taken==75 && f.fetch.phase==CollectionRun.Phase.CHECK && stockChanges<3)
                    f.delay=Math.max(1,f.delay);
            }
            if (bulkSupply() && !resumeChecked && f.fetch.phase==CollectionRun.Phase.MOVE && f.menu!=null
                    && f.menu.getSlot(2).getItem().getCount()==20) {
                f.pause("test live stock on resume");f.resume();
                require(!f.paused && f.fetch.remaining==88,"resume with changed stock");resumeChecked=true;
            }
            if (boxTest()) {
                safeSettings(true);
                if (total%40==0 && f.walk.active())
                    record("walking "+mc.player.position()+" toward "+baritone.api.BaritoneAPI.getProvider()
                            .getPrimaryBaritone().getPathingBehavior().getGoal());
                if (f.fetch.box!=null && f.fetch.box.phase==BoxRun.Phase.OPEN && !sawPlacement) {
                    var actual=f.fetch.box.site;
                    require(actual.equals(distantBox()?p(9,0):P.of(source.pos().above())),"expected placement site "+actual);
                    sawPlacement=true;
                }
                if (!checkedGuards && f.stage==Fulfill.Stage.TAKE) {
                    t.pause("test guard release");safeSettings(false);
                    t.resume();safeSettings(true);
                    require(!mc.gameMode.startDestroyBlock(source.pos(),net.minecraft.core.Direction.UP),"blocked a stray dig");
                    checkedGuards=true;
                }
            }
            if (renameForce() && !forced && f.stage==Fulfill.Stage.ANVIL && mc.player.getInventory().countItem(Items.EXPERIENCE_BOTTLE)==3) {
                f.pause("recount during xp");
                f.forceResume();forced=true;
                require(!f.paused,"resume with three bottles pending");return;
            }
            String phase=f.stage.name();
            if (forceGrid() && !interruptedGrid && f.stage==Fulfill.Stage.CRAFT && f.menu!=null &&
                    f.menu.getSlot(1).getItem().is(Items.STICK) && f.menu.getSlot(2).getItem().is(Items.BIRCH_PLANKS)) {
                interruptedGrid=true;f.pause("grid populated");
                f.forceResume();
                require(mc.player.containerMenu==mc.player.inventoryMenu && !f.paused,"force with ingredients on table");
                return;
            }
            if (fullStash()) {
                maxParked=Math.max(maxParked,f.surplus.stacks());
                if (f.stage==Fulfill.Stage.TAKE && maxParked<27) throw new AssertionError("continued before full surplus cycle");
                if (f.stage==Fulfill.Stage.TAKE && f.order.boxes.isEmpty()) throw new AssertionError("surplus flush delayed");
            }
            if (f.stage==Fulfill.Stage.TAKE && previousStage!=f.stage) {
                trips.computeIfAbsent(f.product,k->new ArrayList<>()).add(f.amount);
                record("trip "+f.product+" x"+f.amount+" withdrawals "+f.take);
            }
            if (multiOrder() && f.stage==Fulfill.Stage.LOAD && previousStage!=f.stage) {
                loads.add(Map.copyOf(f.ready));record("delivery "+f.ready);
            }
            previousStage=f.stage;
            if (f.stage==Fulfill.Stage.CRAFT && f.menu instanceof net.minecraft.world.inventory.CraftingMenu)
                tables.add(f.menu.containerId);
            if (!confirming && f.workshop.confirming()) shifts++;
            confirming=f.workshop.confirming();
            if (f.stage==Fulfill.Stage.CRAFT && f.workshop.confirming() && f.menu!=null &&
                    f.menu.getCarried().isEmpty() && pauses.add("confirmation")) {
                t.pause("integration after Shift"); t.resume();
                record("PASS pause during confirmation");
            }
            if (EnumSet.of(Fulfill.Stage.TAKE,Fulfill.Stage.PICKUP,Fulfill.Stage.STORE,Fulfill.Stage.VERIFY).contains(f.stage)
                    && pauses.add(phase)) {
                t.pause("integration "+phase);
                t.resume();
            }
        }
    }
    boolean recover(Fulfill f) {
        if (forced || !forceBatch() && !forceSpare()) return false;
        if (recoveryTicks==0) {
            if (f.stage!=Fulfill.Stage.PLAN ||
                    (forceBatch()?f.order.boxes.size()!=1:f.order.staged.getOrDefault("minecraft:oak_planks",0)!=2))
                return false;
            f.pause("integration changed inventory");
            if (forceSpare()) require(f.order.boxed.getOrDefault("minecraft:birch_fence_gate",0)==64 &&
                    f.cargo.loose().getOrDefault("minecraft:oak_planks",0)==0,"surplus stored separately from boxed items");
            stage=45;
            runServer(w->{
                var pl=w.getServer().getPlayerList().getPlayers().getFirst();
                var inv=pl.getInventory();
                if (forceBatch()) {
                    for (int i=0;i<36;i++) if (inv.getItem(i).is(Items.OAK_PLANKS)) {
                        inv.removeItem(i,40);break;
                    }
                } else require(at(w,storage).getItem(0).getCount()==2 && at(w,storage).getItem(8).getCount()==41,
                        "spare stack did not merge with existing storage");
                inv.setItem(24,inv.removeItemNoUpdate(9));
                inv.setItem(9,new ItemStack(Items.DIRT,7));pl.inventoryMenu.broadcastFullState();
            });
            recoveryTicks=1;return true;
        }
        if (serverTask!=null || ++recoveryTicks<10) return true;
        if (recoveryTicks==10) {
            boolean refused=false;
            try {f.resume();} catch (IllegalStateException ex) {refused=true;}
            require(refused && f.paused,"normal resume rejects changed inventory");
            mc.gui.setScreen(new Dashboard());return true;
        }
        if (recoveryTicks==15) shot("force-continue");
        if (recoveryTicks<18) return true;
        var page=(Dashboard)mc.gui.screen();
        page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(page.x+page.w-122,page.y+48,
                new net.minecraft.client.input.MouseButtonInfo(1,0)),false);
        require(!f.paused && mc.gui.screen()==null,"clicked force recovery");
        forced=true;stage=7;return true;
    }
    void verify(ServerLevel w) {
        var pl=w.getServer().getPlayerList().getPlayers().getFirst();
        if (multiOrder()) {
            require(at(w,source).isEmpty(),"empty shulker removed from supply");
            var empty=at(w,storage).getItem(0);
            require(Catalog.box(empty) && Slots.counts(Slots.contents(empty)).isEmpty(),"empty shulker in storage");
            require(Slots.counts(Slots.contents(at(w,storage).getItem(1))).equals(multiGoods),"four products packed together");
            require(pl.getInventory().countItem(Items.DIRT)==93 && pl.getInventory().countItem(Items.COBBLESTONE)==12,"personal stacks intact");
            require(pulses==1,"empty material box not counted as shipment");
            return;
        }
        if (boxTest()) {
            safeSettings(false);
            require(sawPlacement && checkedGuards,"placement, pause, resume and completion settings");
            require(!pl.isShiftKeyDown(),"sneak released");
            if (distantBox()) for (int z=-2;z<=2;z++) for (int y=Y;y<Y+3;y++)
                require(w.getBlockState(new BlockPos(5,y,z)).is(Blocks.GLASS),"obstacle intact "+z+" "+y);
        }
        require((boxTest()?pl.getInventory().countItem(Items.COBBLESTONE):
                pl.getInventory().getItem(forced && !naming()?24:9).getCount())==12,"player 12 preserved, total cobble "+
                pl.getInventory().countItem(Items.COBBLESTONE)+" slot 9 "+pl.getInventory().getItem(9));
        if (naming()) {
            for (int i=0;i<9;i++) require(ItemStack.matches(pl.getInventory().getItem(i),
                    new ItemStack(Items.DIRT,2+i)),"renaming restored slot "+i);
            require(standalone()?at(w,xp).countItem(Items.EXPERIENCE_BOTTLE)==32:
                    at(w,extra).countItem(Items.EXPERIENCE_BOTTLE)==24,"unregistered bottle stock untouched");
            int taken=standalone()?24-at(w,extra).countItem(Items.EXPERIENCE_BOTTLE):32-at(w,xp).countItem(Items.EXPERIENCE_BOTTLE);
            require(noXp()?taken==0:taken>0 && taken%5==0 && taken<=10,"batches of five only: "+taken);
            if (renameForce()) require(forced && pl.getInventory().countItem(Items.EXPERIENCE_BOTTLE)==0,"all bottles accounted for");
            if (noSpare()) require(w.getBlockState(anvil.pos()).isAir() && at(w,bulk).countItem(Items.IRON_BLOCK)==64,
                    "no crafting anvils");
            else if (!noXp()) require(at(w,spare).countItem(Items.ANVIL)<4 &&
                    w.getBlockState(anvil.pos()).getBlock() instanceof AnvilBlock,"anvil replaced from shelf");
            var received=new TreeMap<String,Integer>();
            for (var s:Slots.contents(at(w,storage).getItem(0))) if (!s.isEmpty())
                received.merge(ContainerList.key(s),s.getCount(),Integer::sum);
            require(received.equals(renameCraft()?Map.of("minecraft:furnace|炉一",3,"minecraft:stone",3):
                    noXp()?Map.of("minecraft:stone",3):noSpare()?Map.of(firstName,15,"minecraft:stone",3):
                    Map.of(firstName,15,secondName,2,"minecraft:stone",3)),"server manifest "+received);
            return;
        }
        if (forceBatch() || forceSpare()) require(forced && pl.getInventory().getItem(9).getCount()==7,"new personal item kept");
        if (forceSpare()) require(at(w,storage).getItem(8).getCount()==41,"existing spare stock untouched");
        if (mealOrder()) {
            require(at(w,p(3,2)).getItem(0).getCount()==18 && pl.getFoodData().getFoodLevel()>6,"refed while fulfilling");
            for (int i=0;i<9;i++) require(ItemStack.matches(pl.getInventory().getItem(i),
                    new ItemStack(Items.DIRT,2+i)),"meal restored "+i);
        }
        if (release()) for (int i=0;i<9;i++) require(ItemStack.matches(pl.getInventory().getItem(i),
                new ItemStack(Items.DIRT,2+i)),"hotbar "+i+" unchanged");
        if (batches()) {
            require(at(w,p(1,2)).isEmpty(),"all requested logs consumed");
            require(pl.getInventory().countItem(Items.OAK_PLANKS)==0,"all planks packed");
            if (tight() || chain()) for(int i=0;i<(chain()?28:32);i++) if (i!=9) require(ItemStack.matches(pl.getInventory().getItem(i),
                    new ItemStack(Items.DIRT,2+i)),"protected slot "+i);
        } else if (routes()) {
            if (pure()) {
                require(at(w,source).getItem(0).getCount()==5,"five cobblestone untouched");
                require(at(w,p(9,2)).getItem(0).getCount()==(skipFurnace()?3:0),"blackstone used only as a full recipe");
                require(at(w,p(2,2)).getItem(0).getCount()==64,"blocked full stack untouched");
            }
            require(at(w,p(1,2)).getItem(0).getCount()==5 && at(w,p(3,2)).getItem(0).getCount()==5,"five white slabs dyed");
            require(at(w,p(8,2)).getItem(0).getCount()==30,"spared red wool");
            require(at(w,p(5,2)).getItem(0).getCount()==10,"crafted carpet with two matching wool");
            require(at(w,p(7,2)).isEmpty() && at(w,stone).getItem(0).getCount()==42,"stock only forbids cutting");
            require(at(w,bulk).getItem(0).getCount()==64,"no iron used for banned intermediate ingots");
        } else if (gates()) {
            require(refilled,"auto-refill fixture executed");
            require(pl.getInventory().countItem(Items.BIRCH_LOG)==3,"personal birch logs preserved");
            require(at(w,p(1,2)).isEmpty() && at(w,p(3,2)).isEmpty() && at(w,p(5,2)).isEmpty(),"32 birch, 58 oak and 716 sticks taken");
        }
        else if (supplyTest()) {
            require(stockChanges==(shortSupply()?2:3),"all external changes applied");
            require(at(w,source).countItem(Items.COBBLESTONE)==finalStock(),"server stock "+finalStock());
            if (bulkSupply()) require(resumeChecked,"resumed during bulk withdrawal");
        }
        else if (tableDrops()) require(at(w,source).countItem(Items.COBBLESTONE)==96,"only 24 cobblestone used");
        else if (!extended()) require(at(w,source).getItem(0).getCount()+at(w,source).getItem(1).getCount()==45,"120 - 75 remaining");
        else {
            var unit=at(w,source).getItem(8);
            require(Catalog.box(unit),"loan returned to original slot 9");
            require(Slots.counts(Slots.contents(unit)).equals(Map.of("minecraft:cobblestone",1653)),"1728 - 75 in box");
            if (restockBox()) require(stockChanges==1 && at(w,source).getItem(3).getCount()==19,"restock during loan intact");
        }
        require(at(w,full).getItem(0).getCount()==64,"full storage skipped");
        var stored=at(w,storage).getItem(0);
        if (drops()) {
            require(scattered,"dropped items picked up while taking");
            require(at(w,storage).countItem(Items.COBBLESTONE)==7,"only seven extra cobble stored");
            require(at(w,storage).countItem(Items.FEATHER)==4,"pickup beside box stored");
            require(at(w,storage).countItem(tableDrops()?Items.FURNACE:Items.DIRT)==3,"three named blocks stored");
            if (tightDrops()) require(pl.getInventory().countItem(Items.GLASS)==99,"protected filled bag");
            require(pl.getInventory().countItem(Items.COBBLESTONE)==12,"no personal or order stack taken");
            boolean name=false;
            for (int i=0;i<27;i++) {
                var s=at(w,storage).getItem(i);
                if (Catalog.box(s)) stored=s;
                if (ContainerList.name(s).equals("杂物留存")) name=true;
            }
            require(name,"drop name intact");
        }
        require(stored.getItem()==Items.SHULKER_BOX,"entire box in destination");
        var actual=Slots.counts(stored.get(DataComponents.CONTAINER).nonEmptyItemCopyStream().toList());
        if (fullStash()) {
            require(maxParked==27 && actual.equals(extraItems),"27 full stacks packed before next product");
            require(Slots.counts(Slots.contents(at(w,storage).getItem(1))).equals(Map.of("minecraft:cobblestone",75)),
                    "completed pending product after full surplus flush");
            require(pulses==2,"one signal per box");
            return;
        }
        if (boxes()==2) require(Slots.counts(Slots.contents(at(w,storage).getItem(1))).equals(Map.of("minecraft:oak_planks",192)),
                "second receipt contains exactly 192 planks");
        var wanted=chain()?Map.of("minecraft:oak_fence_gate",192):batches()?Map.of("minecraft:oak_planks",Math.min(1728,plankCount())):
                routes()?Map.of("minecraft:red_wool_slab",5,"minecraft:light_blue_carpet",3,"minecraft:stone_stairs",1):
                reuse()?Map.of("minecraft:birch_fence_gate",64,"minecraft:oak_fence_gate",115,"minecraft:stick",4):
                gates()?Map.of("minecraft:birch_fence_gate",64,"minecraft:oak_fence_gate",115,"minecraft:oak_planks",2):
                mixed()?Map.of("minecraft:cobblestone",75,"minecraft:oak_fence_gate",2,"minecraft:stone_stairs",5):
                Map.of("minecraft:cobblestone",75);
        var expected=new HashMap<>(wanted);
        if (shortSupply()) expected.put("minecraft:cobblestone",71);
        if (tableDrops()) {expected.clear();expected.put("minecraft:furnace",3);}
        if (pure() && !skipFurnace()) expected.put("minecraft:furnace",1);
        require(actual.equals(expected),"server manifest = "+actual);
        if (mixed()) require(at(w,stone).getItem(0).getCount()==37,"cutter consumed five stone");
        require(pulses==boxes(),"one pulse per box");
        if (pickupCase()) {
            require(walkedBeforeDrop,"left note block and approached 3-block offset box before drop spawn");
            if (!suite.contains("top")) require(foundHidden && movedDrop,"followed hidden contents across moving drop");
            require(travelTicks>8 && forwardTicks>=travelTicks*.8,"facing direction of travel "+forwardTicks+"/"+travelTicks);
            var settings=baritone.api.BaritoneAPI.getSettings();
            require(!settings.freeLook.value && !settings.allowSprint.value && settings.remainWithExistingLookDirection.value && settings.smoothLook.value,
                    "Baritone camera settings restored");
        }
    }
    int refillTicks;
    boolean sawBatch;
    void titleSettings() {
        var parent=mc.gui.screen();
        require(com.terraformersmc.modmenu.ModMenu.hasConfigScreen("autostock"),"Mod Menu config present");
        var settings=(SettingsPage)com.terraformersmc.modmenu.ModMenu.getConfigScreen("autostock",parent);
        mc.gui.setScreen(settings);
        var old=AutoStock.home.saveString();
        clickButton(settings,AutoStock.home.isUnbound()?"未绑定":AutoStock.home.getTranslatedKeyMessage().getString());
        var input=new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_F8,0,0);
        require(settings.keyPressed(input) && AutoStock.home.matches(input) &&
                FilesExist.key(AutoStock.home.saveString()),"key binding saved in options");
        clickButton(settings,"清除");
        require(AutoStock.home.isUnbound(),"key binding cleared");
        AutoStock.home.setKey(com.mojang.blaze3d.platform.InputConstants.getKey(old));
        KeyMapping.resetMapping();mc.options.save();
        settings.onClose();require(mc.gui.screen()==parent,"return to title");
    }
    static class FilesExist {
        static boolean key(String binding) {
            try {return Files.readString(Path.of("options.txt")).contains("key_key.autostock.open:"+binding);}
            catch (java.io.IOException e) {throw new AssertionError(e);}
        }
    }
    void startMaintenance() throws Exception {
        var db=AutoStock.db;
        var wh=db.world.depot;
        wh.areas.clear();
        wh.register(new Area(Mode.STORE,p(2,2),p(2,2)));
        wh.register(new Area(Mode.BULK,source,source));
        wh.register(new Area(Mode.NORMAL,xp,xp));wh.bottles.add(xp);
        wh.record(new ScanTarget(new Node(xp,null),Mode.NORMAL),Map.of("minecraft:experience_bottle",64));
        var main=(Dashboard)com.terraformersmc.modmenu.ModMenu.getConfigScreen("autostock",null);
        mc.gui.setScreen(main);
        clickButton(main,"其他位点");
        var points=(OtherPoints)mc.gui.screen();
        require(points.children().size()==7,"six additional points and return");
        clickButton(points,"合成站");mc.gui.screen().onClose();
        require(mc.gui.screen()==points,"station returns to points");
        points.onClose();
        clickButton(main,"设置");
        var settings=(SettingsPage)mc.gui.screen();
        for (String label:List.of("合成优先级","不合成列表","备货阈值","备货忽略物品")) {
            clickButton(settings,label);
            require(mc.gui.screen()!=settings,label+" opens");
            mc.gui.screen().onClose();
        }
        settings.onClose();
        clickButton(main,"扫描列表");
        var scan=(Records)mc.gui.screen();
        require(scan.list.size()==2 && scan.list.stream().allMatch(r->r.area().mode().supply()),"only supplies in scans");
        clickButton(scan,"删除");clickButton((Confirm)mc.gui.screen(),"取消");
        require(wh.areas.size()==3,"cancel keeps registration");
        projectionEdits();
        var records=new Records(new Dashboard(),false);
        mc.gui.setScreen(records);
        var button=new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0);
        require(records.list.stream().noneMatch(r->r.area()!=null && r.area().mode().supply()),"no duplicate supplies");
        int index=1+wh.machines.size();
        records.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(records.x+15,records.y+38+22*index,button),false);
        require(mc.gui.screen()==null && new Node(craft,null).equals(Stockroom.mark),"registered workbench highlight");
        wh.station.stand=p(0,0);
        var page=new StationPage(new Dashboard());mc.gui.setScreen(page);
        page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(page.x+15,page.y+56,button),false);
        require(mc.gui.screen()==null && new Node(p(0,0),null).equals(Stockroom.mark),"station highlight");
        wh.station.stand=null;Stockroom.clear();
        require(BootCare.low(mc.player.getItemBySlot(EquipmentSlot.FEET)),"low soul speed durability");
        AutoStock.start(new Scan(mc,db,List.of(wh.areas.get(1)),false));
        stage=60;tick=0;
    }
    void maintenance() {
        var db=AutoStock.db;
        var wh=db.world.depot;
        var inv=mc.player.getInventory();
        var feet=mc.player.getItemBySlot(EquipmentSlot.FEET);
        if (stage==61 || stage==63) {
            if (serverTask!=null || tick<10 || !BootCare.low(feet)) return;
            if (stage==61) {
                var ticket=Rules.prepare(List.of(new Rules.Request("minecraft:stone",3456)),Catalog::size,Set.of(),List.of());
                var order=new Fulfill(mc,db,ticket,"projection",AutoStock.recipes());
                require(order.planner(Map.of()).usable("minecraft:stone")==0 &&
                        order.planner(Map.of(),true).usable("minecraft:stone")==Integer.MAX_VALUE,"station-only infinite input");
                AutoStock.start(order);
            } else AutoStock.start(new Scan(mc,db,List.of(wh.areas.get(1)),false));
            next();return;
        }
        task();
        if (inv.countItem(Items.EXPERIENCE_BOTTLE)==17) sawBatch=true;
        if (stage==62 && AutoStock.task.status.contains("等待大宗箱补满盒") && ++refillTicks==12)
            runServer(w->at(w,source).setItem(4,caseOfStone()));
        if (!AutoStock.task.finished || serverTask!=null) return;
        require(inv.countItem(Items.EXPERIENCE_BOTTLE)==7 && inv.getItem(9).getCount()==12,"private items intact");
        if (stage==60) {
            require(sawBatch && BootCare.repaired(feet),"ten-bottle batches repaired boots to 80% or better");
            require(wh.cases("minecraft:stone").size()==1,"scan resumed after repair");
            int remain=wh.byItem("minecraft:experience_bottle").quantity();
            runServer(w->{
                require(remain==at(w,xp).countItem(Items.EXPERIENCE_BOTTLE) && remain<54,"bottle ledger and remainder");
                at(w,xp).clearContent();wornBoots(w,true);
            });
            next();return;
        }
        require(feet.isEmpty(),"low boots removed");
        if (stage==62) {
            require(refillTicks>=12 && ((Fulfill)AutoStock.task).order.stored.equals(Map.of("minecraft:stone",3456)),
                    "delayed second case, only actual cases deposited");
            runServer(w->{
                var dst=at(w,p(2,2));
                require(dst.countItem(Items.DIAMOND_BOOTS)==1 && dst.countItem(Items.SHULKER_BOX)==2,"no bottles: boots stored, order completed");
                fill(w,xp,Items.EXPERIENCE_BOTTLE,10);wornBoots(w,false);
            });
            next();return;
        }
        require(wh.cases("minecraft:stone").size()==1,"empty rescan retains binding");
        runServer(w->{
            require(at(w,p(2,2)).countItem(Items.DIAMOND_BOOTS)==2 &&
                    at(w,xp).countItem(Items.EXPERIENCE_BOTTLE)==10,"non-mending boots stored without XP");
            at(w,source).setItem(4,caseOfStone());
            set(w,maintenanceCopper,Blocks.BARREL);
            fill(w,maintenanceCopper,Items.COPPER_INGOT,8);
            fill(w,stone,Items.AMETHYST_SHARD,4);
        });
        next();
    }
    static final P maintenanceCopper=p(5,2);
    static final String copperId="minecraft:copper_ingot",stoneId="minecraft:stone",ironBlockId="minecraft:iron_block";
    int removedCaseSlot=-1;
    boolean resumedWithoutCase;
    void startMaintenanceOrder(Rules.Request... items) {
        var ticket=Rules.prepare(List.of(items),Catalog::size,Set.of(),List.of());
        AutoStock.start(new Fulfill(mc,AutoStock.db,ticket,"projection",AutoStock.recipes()));
        next();
    }
    void maintenanceOrders() throws Exception {
        var wh=AutoStock.db.world.depot;
        if (stage==65) {
            if (serverTask!=null || tick<10) return;
            wh.register(new Area(Mode.NORMAL,maintenanceCopper,stone));
            wh.register(new Area(Mode.BULK,bulk,bulk));
            wh.set(new Shelf(new Node(maintenanceCopper,null),Mode.NORMAL,copperId,0,false,""));
            wh.set(new Shelf(new Node(source,null),Mode.BULK,stoneId,0,true,"",true));
            wh.set(new Shelf(new Node(bulk,null),Mode.BULK,ironBlockId,0,true,""));
            startMaintenanceOrder(new Rules.Request(stoneId,1728),new Rules.Request(copperId,3),
                    new Rules.Request(ironBlockId,1),new Rules.Request("minecraft:spyglass",1));
            return;
        }
        if (stage==67) {
            if (serverTask!=null || tick<10) return;
            startMaintenanceOrder(new Rules.Request(stoneId,1728),new Rules.Request(copperId,2));
            return;
        }
        var f=(Fulfill)AutoStock.task;
        if (stage==66) {
            if (f.position().equals(stone.toString())) throw new AssertionError("opened unbound supply barrel");
        } else if (removedCaseSlot<0 && f.stage==Fulfill.Stage.STORE &&
                f.order.boxed.equals(Map.of(stoneId,1728))) {
            int slot=f.cargo.boxSlot;
            require(slot>=0 && stoneId.equals(Slots.fullCase(f.cargo.inv.getItem(slot))),"direct case held before storage");
            f.pause("integration removing direct case before storage");
            removedCaseSlot=slot;
            runServer(w->{
                var player=w.getServer().getPlayerList().getPlayers().getFirst();
                require(stoneId.equals(Slots.fullCase(player.getInventory().getItem(slot))),"server holds the same direct case");
                player.getInventory().removeItemNoUpdate(slot);
                player.containerMenu.broadcastFullState();
            });
            return;
        } else if (removedCaseSlot>=0 && !resumedWithoutCase) {
            if (serverTask!=null || !f.cargo.inv.getItem(removedCaseSlot).isEmpty()) return;
            require(f.paused,"removed case synchronized while paused");
            f.forceResume();
            require(!f.paused,"force resume accepted missing direct case");
            resumedWithoutCase=true;
            return;
        }
        if (f.stage==Fulfill.Stage.PICKUP && !f.finished && serverTask==null) runServer(this::machine);
        task();
        if (!f.finished || serverTask!=null) return;
        require(mc.player.getItemBySlot(EquipmentSlot.FEET).isEmpty(),"maintenance orders ran without boots");
        if (stage==66) {
            require(f.order.stored.equals(Map.of(stoneId,1728,copperId,3,ironBlockId,1)),
                    "stored goods from stale normal, bulk loose, and bulk case records");
            String report=Files.readString(f.reportPath);
            require(f.order.issues.containsKey("minecraft:spyglass") &&
                    report.lines().anyMatch(line->line.contains("原始需求缺") && line.contains("紫水晶碎片")) &&
                    !report.contains("minecraft:amethyst_shard") && !wh.shelves.containsKey(stone),
                    "missing material reported in Chinese without scanning unbound supply");
            runServer(w->{
                require(at(w,source).countItem(Items.SHULKER_BOX)==0 && at(w,bulk).countItem(Items.IRON_BLOCK)==63 &&
                        at(w,maintenanceCopper).countItem(Items.COPPER_INGOT)==5,"reopened all three bound supply containers");
                at(w,source).setItem(4,caseOfStone());
            });
            next();return;
        }
        require(resumedWithoutCase && f.order.stored.equals(Map.of(copperId,2)) &&
                f.order.boxed.isEmpty() && f.order.transit.isEmpty() && !f.order.skipped.isEmpty(),
                "missing direct case skipped without deposit and later copper order completed");
        runServer(w->{
            var dst=at(w,p(2,2));
            int cases=0,copper=0;
            for (int i=0;i<dst.getContainerSize();i++) {
                var stack=dst.getItem(i);
                if (stoneId.equals(Slots.fullCase(stack))) cases++;
                if (Catalog.box(stack)) for (var item:Slots.contents(stack))
                    if (item.is(Items.COPPER_INGOT)) copper+=item.getCount();
            }
            require(cases==3 && copper==5 && at(w,stone).countItem(Items.AMETHYST_SHARD)==4,
                    "physical storage and unbound supply match the order result");
            for (int i=0;i<dst.getContainerSize();i++)
                if (dst.getItem(i).isEmpty()) dst.setItem(i,new ItemStack(Items.DIRT,64));
        });
        next();
    }
    int dropStorageSlot=-1;
    void maintenanceDrops() {
        if (stage==69) {
            if (serverTask!=null || tick<10) return;
            startMaintenanceOrder(new Rules.Request(copperId,1));
            AutoStock.task.delay=12;
            runServer(w->scatter(w,w.getServer().getPlayerList().getPlayers().getFirst(),new ItemStack(Items.FEATHER,4)));
            return;
        }
        var f=(Fulfill)AutoStock.task;
        var inv=mc.player.getInventory();
        if (f.paused && f.extras.running()) {
            if (dropStorageSlot<0) {
                require(f.reason.contains("杂物槽") && inv.countItem(Items.FEATHER)==4,"full storage paused extra drop transfer");
                dropStorageSlot=26;
                runServer(w->{
                    var dst=at(w,p(2,2));
                    require(dst.getItem(dropStorageSlot).is(Items.DIRT),"storage has temporary filler at destination");
                    dst.removeItemNoUpdate(dropStorageSlot);
                });
            } else if (serverTask==null) {
                f.forceResume();
                require(!f.paused,"force resume accepted skipped extra drop transfer");
            }
            return;
        }
        if (f.stage==Fulfill.Stage.PICKUP && !f.finished && serverTask==null) runServer(this::machine);
        task();
        if (!f.finished || serverTask!=null) return;
        require(dropStorageSlot>=0 && f.order.skipped.stream().anyMatch(s->s.contains("转存杂物")) &&
                f.order.stored.equals(Map.of(copperId,1)) && inv.countItem(Items.FEATHER)==4,
                "skipped extra drops remained in the bag and copper was deposited");
        runServer(w->{
            var dst=at(w,p(2,2));
            var delivered=dst.getItem(dropStorageSlot);
            require(Catalog.box(delivered) && Slots.counts(Slots.contents(delivered)).equals(Map.of(copperId,1)) &&
                    dst.countItem(Items.FEATHER)==0,"storage contains only the verified copper delivery");
            dst.removeItemNoUpdate(25);
            fill(w,maintenanceCopper,Items.COBBLESTONE,8);
            at(w,bulk).clearContent();
        });
        next();
    }
    void maintenanceCustom() throws Exception {
        var wh=AutoStock.db.world.depot;
        String cobble="minecraft:cobblestone",cane="minecraft:sugar_cane";
        if (stage==71) {
            if (serverTask!=null || tick<10) return;
            wh.set(new Shelf(new Node(maintenanceCopper,null),Mode.NORMAL,cobble,2,false,""));
            wh.set(new Shelf(new Node(bulk,null),Mode.BULK,cane,0,true,""));
            var ticket=Rules.prepare(List.of(new Rules.Request("minecraft:furnace",1),
                    new Rules.Request("minecraft:paper",1)),Catalog::size,Set.of(),List.of());
            AutoStock.start(new Fulfill(mc,AutoStock.db,ticket,Preview.CUSTOM,AutoStock.recipes()));
            next();return;
        }
        var f=(Fulfill)AutoStock.task;
        if (f.stage==Fulfill.Stage.PICKUP && !f.finished && serverTask==null) runServer(this::machine);
        task();
        if (!f.finished || serverTask!=null) return;
        require(f.order.obtained.equals(Map.of(cobble,8)) && f.order.crafted.equals(Map.of("minecraft:furnace",1))
                && f.order.stored.equals(f.order.crafted),"custom order rechecked insufficient same-type input and crafted a furnace");
        require(wh.byItem(cane).missing() && f.checked.contains(bulk) &&
                Files.readString(f.reportPath).lines().anyMatch(l->l.contains("原始需求缺") &&
                l.contains("甘蔗") && l.contains("大宗未补盒")),"confirmed empty bulk slot reports Chinese material after waiting");
        stage=11;tick=0;
    }
    void loop(Minecraft app) {
        mc=app;
        if (done) return;
        try {
            tick++;total++;
            if (meal() && initialized && mc.player!=null && tick%30==0)
                record("food "+mc.player.getFoodData().getFoodLevel()+" hand "+mc.player.getMainHandItem()+" eating "+mc.player.isUsingItem());
            if (serverTask!=null && serverTask.isDone()) {serverTask.join(); serverTask=null;}
            if (total%200==0) record("stage "+stage+" tick "+tick+" screen "+mc.gui.screen());
            if (total>4000) throw new AssertionError("timeout stage "+stage);
            if (initialized && mc.getSingleplayerServer()!=null && ((stage>=4 && stage<11) || stage==46) && serverTask==null)
                runServer(this::machine);
            switch(stage) {
                case 0 -> {
                    if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.AccessibilityOnboardingScreen intro) {
                        mc.options.onboardingAccessibilityFinished();
                        intro.onClose();
                        if (mc.gui.screen()==intro) mc.gui.setScreen(new TitleScreen());
                        return;
                    }
                    if (!mc.isGameLoadFinished() || !(mc.gui.screen() instanceof TitleScreen) || mc.gui.overlay()!=null) return;
                    mc.options.pauseOnLostFocus=false;
                    if (suite.equals("maintenance")) titleSettings();
                    if (packing() && packingTitleSettings==null) {packingTitle();return;}
                    String name="StockCheck"+System.currentTimeMillis();
                    var settings=new LevelSettings(name,GameType.SURVIVAL,
                            new LevelSettings.DifficultySettings(meal()?Difficulty.NORMAL:Difficulty.PEACEFUL,false,false),true,WorldDataConfiguration.DEFAULT);
                    record("creating "+name);next();
                    mc.createWorldOpenFlows().createFreshLevel(name,settings,new WorldOptions(777L,false,false),
                            WorldPresets::createTestWorldDimensions,mc.gui.screen());
                }
                case 1 -> {
                    if (mc.player==null || mc.level==null || mc.gui.screen()!=null || mc.getSingleplayerServer()==null) return;
                    runServer(this::fixture);next();
                }
                case 2 -> {
                    if (tick>180) throw new AssertionError("fixture sync: "+initialized+" slot 9="+mc.player.getInventory().getItem(9));
                    if (!initialized || tick<40 || mc.player.getInventory().getItem(9).getCount()!=12) return;
                    if (suite.equals("sprint") || road()) {
                        if (road()) {
                            require(SoulRoad.find(mc,p(20,0)).isEmpty(),"no road until registered");
                            if (suite.equals("carpet")) require(SoulRoad.surface(mc,p(1,-1)).equals(new P(1,Y-1,-1)),
                                    "select carpet over soul soil");
                            AutoStock.db.world.depot.register(new Area(Mode.ROAD,new P(1,Y-1,-1),new P(19,Y-1,-1)));
                            require(SoulRoad.find(mc,p(20,0)).size()==2,"road entry and exit selected");
                            require(SoulRoad.find(mc,p(3,0)).isEmpty(),"short approach skips road");
                        }
                        sprintRoute=new Walk(mc);
                        var settings=baritone.api.BaritoneAPI.getSettings();
                        settings.freeLook.value=false;settings.allowSprint.value=false;
                        lastYaw=mc.player.getYRot();stage=40;tick=0;return;
                    }
                    setup();
                    if (efficiency()) {startEfficiency();return;}
                    if (packing()) {startPacking();return;}
                    if (packingRecovery()) {startPackingRecovery();return;}
                    if (stationPacking()) {startStationPacking();return;}
                    if (stationCraft()) {startStationCraft();return;}
                    if (stockCheck()) {startStockCheck();return;}
                    if (mixedStorage()) {startMixedStorage();return;}
                    if (suite.equals("maintenance")) {startMaintenance();return;}
                    if (multiOrder()) {
                        var db=AutoStock.db;
                        db.cfg.custom.clear();
                        var requests=new ArrayList<Rules.Request>();
                        var locations=List.of(source,p(1,2),p(3,2),stone);
                        var names=List.of("minecraft:furnace","minecraft:crafting_table","minecraft:chest","minecraft:stone");
                        for (int i=0;i<names.size();i++) {
                            String id=names.get(i);
                            db.world.depot.record(new ScanTarget(new Node(locations.get(i),null),Mode.NORMAL),Map.of(id,1));
                            db.cfg.custom.put(id,1);requests.add(new Rules.Request(id,1));
                        }
                        db.settings();
                        AutoStock.lastSource=Preview.CUSTOM;
                        AutoStock.lastTicket=Rules.prepare(requests,Catalog::size,Set.of(),List.of());
                        AutoStock.start(new Fulfill(mc,db,AutoStock.lastTicket,Preview.CUSTOM,AutoStock.recipes()));
                        stage=7;tick=0;return;
                    }
                    if (boxTest() || supplyTest()) {
                        var db=AutoStock.db;
                        db.world.depot.record(new ScanTarget(new Node(source,null),bulkSupply()?Mode.BULK:Mode.NORMAL),
                                Map.of("minecraft:cobblestone",boxTest()?1728:120));
                        var ticket=Rules.prepare(List.of(new Rules.Request("minecraft:cobblestone",75)),Catalog::size,Set.of(),List.of());
                        AutoStock.start(new Fulfill(mc,db,ticket,"box",AutoStock.recipes()));
                        stage=7;tick=0;return;
                    }
                    if (suite.equals("projection-edits")) {projectionEdits();stage=11;tick=0;return;}
                    if (suite.equals("catalog")) {stage=11;tick=0;return;}
                    mc.gui.setScreen(new Dashboard());next();
                }
                case 60,61,62,63,64 -> maintenance();
                case 65,66,67,68 -> maintenanceOrders();
                case 69,70 -> maintenanceDrops();
                case 71,72 -> maintenanceCustom();
                case 73,74,75,76,77 -> efficiencyOrder();
                case 78,79,80,81 -> stockOrder();
                case 82,83,84,85,86,87,88,89 -> mixedStorageOrder();
                case 90,91,92 -> packingOrder();
                case 93 -> packingTitlePreview();
                case 94 -> stationPackingOrder();
                case 95 -> packingRecoveryOrder();
                case 96 -> stationCraftOrder();
                case 40 -> {
                    if (tick>320) throw new AssertionError("sprint route timeout "+mc.player.position());
                    var target=leg==0?p(20,0):p(0,0);
                    if (road() && mc.player.blockPosition().getZ()==-1) {
                        roadSteps++;
                        if (leg==1 && !roadClosed && mc.player.blockPosition().getX()<16 && serverTask==null) {
                            roadClosed=true;
                            runServer(w->{for (int i=1;i<=10;i++) set(w,new P(i,Y-1,-1),Blocks.SMOOTH_STONE);});
                        }
                    }
                    if (mc.player.blockPosition().equals(target.pos())) {
                        sprintRoute.stop();
                        if (road()) {
                            if (leg==0) require(roadSteps>25,"walked on soul soil for "+roadSteps+" ticks");
                            else require(roadClosed,"route survived removal");
                        }
                        require(yawChanges>=1 && yawChanges<=2,"visible heading changes on leg "+leg+" = "+yawChanges);
                        require(sprinting>25,"sprinting on leg "+leg+" for "+sprinting+" ticks");
                        var cfg=baritone.api.BaritoneAPI.getSettings();
                        require(!cfg.freeLook.value && !cfg.allowSprint.value,"settings restored between runs");
                        if (++leg==2) {stage=11;tick=0;return;}
                        yawChanges=0;sprinting=0;tick=0;return;
                    }
                    if (!sprintRoute.near(target,0)) throw new AssertionError("no path");
                    float yaw=mc.player.getYRot();
                    if (Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw-lastYaw))>1) {yawChanges++;record("turn "+yaw);}
                    lastYaw=yaw;
                    if (mc.player.isSprinting()) sprinting++;
                }
                case 3 -> {
                    if (meal() && tick==3) {
                        AutoStock.register(Mode.FOOD);
                        mc.hitResult=new net.minecraft.world.phys.BlockHitResult(p(3,2).center(),net.minecraft.core.Direction.UP,p(3,2).pos(),false);
                        require(AutoStock.select(false) && AutoStock.db.world.depot.food.contains(p(3,2)),"food registration");
                        mc.gui.setScreen(new Dashboard());
                    }
                    if (tick==12) shot("home");
                    if (tick<20) return;
                    clickButton((Dashboard)mc.gui.screen(),"下单");
                    require(mc.gui.screen() instanceof ItemPage p && p.kind==ItemPage.Kind.CUSTOM,"order entry point");next();
                }
                case 4 -> {
                    if (tick==5) {
                        var pane=(ItemPage)mc.gui.screen();
                        if (suite.equals("quantity")) {
                            pane.search.setValue("minecraft:white_concrete_stairs");
                            if (pane.filtered.isEmpty()) pane.search.setValue("minecraft:stone_stairs");
                            var event=new net.minecraft.client.input.MouseButtonEvent(pane.x+pane.split+13,pane.y+68,
                                    new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0));
                            String key=pane.filtered.getFirst().id();
                            pane.mouseClicked(event,false);
                            clickButton(pane,"+盒");require("1728".equals(pane.edits.get(key)),"one box");
                            clickButton(pane,"+组");require("1792".equals(pane.edits.get(key)),"box and stack");
                            clickButton(pane,"-盒");require("64".equals(pane.edits.get(key)),"remove box");
                            clickButton(pane,"-组");require("1".equals(pane.edits.get(key)),"keep one");
                            clickButton(pane,"+组");require("64".equals(pane.edits.get(key)),"one stack after editing");
                            clickButton(pane,"-组");clickButton(pane,"+盒");
                            require("1728".equals(pane.edits.get(key)),"one box after editing");
                            clickButton(pane,"×");pane.mouseClicked(event,false);
                            clickButton(pane,"+组");require("64".equals(pane.edits.get(key)),"first stack");
                            clickButton(pane,"-组");clickButton(pane,"×");pane.mouseClicked(event,false);
                            clickButton(pane,"+盒");pane.save();
                            require(AutoStock.db.cfg.custom.get(key)==1728,"quick quantity saved");
                            clickButton(pane,"-盒");pane.save();
                            var reopened=new ItemPage(new Dashboard(),ItemPage.Kind.CUSTOM);
                            mc.gui.setScreen(reopened);
                            clickButton(reopened,"+盒");
                            require("1728".equals(reopened.edits.get(key)),"one box after reopening at one");
                            reopened.save();
                            return;
                        }
                        if (high()) {
                            pane.search.setValue("rl");
                            require(pane.filtered.getFirst().id().equals("minecraft:furnace"),"rl -> furnace");
                            pane.search.setValue("ronglu");
                            require(pane.filtered.getFirst().id().equals("minecraft:furnace"),"ronglu -> furnace");
                            require(pane.pool.stream().noneMatch(e->e.id().equals("minecraft:bedrock") || e.id().equals("minecraft:dirt")),
                                    "unobtainable and uncraftable items hidden");
                            pane.search.setValue("");
                        }
                        var e=new net.minecraft.client.input.MouseButtonEvent(pane.x+pane.split+13,pane.y+68,
                                new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0));
                        String id=pane.filtered.getFirst().id();
                        pane.mouseClicked(e,false);pane.mouseClicked(e,false);
                        require(pane.edits.get(id).equals("2"),"left click adds twice");
                        pane.edits.clear();pane.save();
                    }
                    if (tick==12) shot("items");
                    if (tick<20) return;
                    if (suite.equals("quantity")) {
                        var pane=(ItemPage)mc.gui.screen();
                        clickButton(pane,"预览");require(((Preview)mc.gui.screen()).edited().count()==1728,"preview quantity");
                        pane.edits.clear();pane.save();mc.gui.setScreen(null);stage=11;tick=0;return;
                    }
                    mc.gui.setScreen(new TierPage(new Dashboard()));next();
                }
                case 5 -> {
                    if (tick==12) shot("threshold");
                    if (tick<20) return;
                    mc.gui.setScreen(null);
                    var db=AutoStock.db;
                    AutoStock.start(new Scan(mc,db,grounded() || recess()?List.of(highRow()):db.world.depot.areas.stream().filter(a->a.mode().supply()).toList(),false));
                    next();
                }
                case 6 -> {
                    task();if (!AutoStock.task.finished) return;
                    var db=AutoStock.db;
                    record("scan results "+db.world.depot.lastScan);
                    if (naming()) {
                        require(db.world.depot.byItem("minecraft:experience_bottle").quantity()==32,"registered bottle stock scanned");
                        mc.gui.setScreen(new Dashboard());
                        clickButton((Dashboard)mc.gui.screen(),"下单");
                        clickButton((ItemPage)mc.gui.screen(),"改名下单");
                        var pane=(ItemPage)mc.gui.screen();
                        pane.search.setValue("minecraft:cobblestone");
                        for (String key:List.of(firstName,secondName)) {
                            pane.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(pane.x+pane.split+13,pane.y+68,
                                new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0)),false);
                            var entry=(RenameEntry)mc.gui.screen();
                            entry.name=ContainerList.name(key);entry.quantity=key.equals(firstName)?"15":"2";
                            clickButton(entry,"添加");
                        }
                        require(db.cfg.renamed.equals(Map.of(firstName,15,secondName,2)),"separate names in order");
                        clickButton(pane,"预览");
                        var preview=(Preview)mc.gui.screen();
                        preview.append("minecraft:stone");preview.amounts.put("minecraft:stone","3");
                        require(preview.edited().count()==20,"exact order quantity");
                        if (renameCraft()) {
                            preview.amounts.clear();preview.amounts.put("minecraft:furnace|炉一","3");preview.amounts.put("minecraft:stone","3");
                        }
                        clickButton(preview,"开始备货");next();return;
                    }
                    if (meal() && !mealOrder()) {
                        require(!db.world.depot.shelves.containsKey(p(3,2)) && db.world.depot.retry.isEmpty(),"food not scanned as stock");
                        require(mc.player.getFoodData().getFoodLevel()>6,"refed during scan");
                        require(mc.player.getInventory().getSelectedSlot()==0,"restored selected slot");
                        runServer(w->{
                            var pl=w.getServer().getPlayerList().getPlayers().getFirst();
                            require(at(w,p(3,2)).getItem(0).getCount()==18,"ate two steaks");
                            for(int i=0;i<9;i++) require(ItemStack.matches(pl.getInventory().getItem(i),new ItemStack(Items.DIRT,2+i)),
                                    "unchanged slot "+i);
                        });
                        stage=11;tick=0;return;
                    }
                    if (high()) {
                        for (int i=0;i<elevated.size();i++) {
                            var s=db.world.depot.byItem(Catalog.id(elevated.get(i)));
                            require(s!=null && s.node().p().equals(new P(i+2,Y+elevation(),-1)) && s.quantity()==i+1,"high chest "+i);
                        }
                        if (grounded()) require(!leftFloor && airborneOpens==0,"reached all five high chests without jumping");
                        else require(airborneOpens>=5,"opened five chests in midair "+airborneOpens);
                        var shelf=new Stockroom(new Dashboard());mc.gui.setScreen(shelf);
                        if (grounded()) stockSort(shelf);
                        shelf.search.setValue("rl");
                        require(shelf.entries.getFirst().item().equals("minecraft:furnace"),"warehouse initials");
                        var choices=new ChoicePage(new Dashboard());mc.gui.setScreen(choices);
                        choices.search.setValue("rl");
                        require(choices.results.stream().anyMatch(e->e.id.equals("minecraft:furnace")),"choices initials");
                        mc.gui.setScreen(new Records(new Dashboard(),true));stage=43;tick=0;return;
                    }
                    if (colors()) {
                        var wh=db.world.depot;
                        wh.register(new Area(Mode.NORMAL,p(-3,2),p(-1,2)));db.save();
                        var saved=Data.load(db.folder.resolve("warehouse.json"),Data.World.class,null).depot;
                        require(saved.scanMarks.size()==2 && !saved.scanMarks.get(wh.areas.get(0)).green() &&
                            saved.scanMarks.get(wh.areas.get(1)).green() && !saved.scanMarks.containsKey(wh.areas.getLast()),
                            "persistent orange, green, unscanned states");
                        mc.gui.setScreen(new Records(new Dashboard(),true));stage=33;tick=0;return;
                    }
                    require(db.world.depot.shelves.size()==(extended()?3+row.size():gates()?6:pure()?10:routes()?8:batches()?4:3),"all shelves after deduplication");
                    if (gates()) require(!db.world.depot.shelves.containsKey(p(7,2)),"empty barrel not recorded");
                    if (extended()) for (int i=0;i<row.size();i++) {
                        var shelf=db.world.depot.byItem(Catalog.id(row.get(i)));
                        require(shelf!=null && shelf.quantity()==i+3 && shelf.node().p().equals(new P(i,Y+4,-3)),"row position "+i);
                    }
                    require(db.world.depot.byItem("minecraft:cobblestone").quantity()==(extended()?1728:pure()?5:120),"scan ignores player");
                    mc.gui.setScreen(new Stockroom(new Dashboard()));
                    stage=20;tick=0;
                }
                case 43 -> {
                    if (tick==6) shot("scan-list");
                    if (tick<10) return;
                    var page=(Records)mc.gui.screen();
                    page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(page.x+21,page.y+38,
                            new net.minecraft.client.input.MouseButtonInfo(1,0)),false);
                    require(mc.gui.screen()==null && highRow().equals(Stockroom.region),"area highlighted from scan list");
                    new Walk(mc).look(highRow().a().center());next();
                }
                case 44 -> {
                    if (tick==6) shot("scan-outline");
                    if ((grounded() || recess()) && tick==10) {
                        var ticket=new Rules.Ticket(Map.of("minecraft:furnace",new Rules.Line(1,0,1,"")),Map.of());
                        AutoStock.start(new Fulfill(mc,AutoStock.db,ticket,"ground",AutoStock.recipes()));
                        stage=46;tick=0;return;
                    }
                    if (tick>=10) {stage=11;tick=0;}
                }
                case 46 -> {
                    task();
                    if (!AutoStock.task.finished) return;
                    var f=(Fulfill)AutoStock.task;
                    require(!leftFloor && f.order.stored.equals(Map.of("minecraft:furnace",1)),"high withdrawal and delivery");
                    if (recess()) require(nearestWall>.28 && nearestWall<2 && mc.player.onGround(),"safe jump and return "+nearestWall);
                    stage=11;tick=0;
                }
                case 33 -> {
                    if(tick==7) shot("scan-status");
                    if(tick<12) return;
                    var db=AutoStock.db;
                    AutoStock.start(new Scan(mc,db,List.of(db.world.depot.areas.get(1)),false));next();
                }
                case 34 -> {
                    task();if (!AutoStock.task.finished) return;
                    var wh=AutoStock.db.world.depot;
                    require(wh.retry.size()==1,"scanning another area retains its neighbour's retry");
                    if (serverTask!=null) return;
                    runServer(w->at(w,p(8,2)).clearContent());next();
                }
                case 35 -> {
                    if (serverTask!=null || tick<3) return;
                    AutoStock.start(new Scan(mc,AutoStock.db,List.of(),true));next();
                }
                case 36 -> {
                    task();if (!AutoStock.task.finished) return;
                    var db=AutoStock.db;
                    var saved=Data.load(db.folder.resolve("warehouse.json"),Data.World.class,null).depot;
                    require(saved.scanMarks.size()==2 && saved.scanMarks.values().stream().allMatch(ScanMark::green)
                            && saved.retry.isEmpty(),"retrying now-empty failed barrel restored green");
                    mc.gui.setScreen(new Records(new Dashboard(),false));next();
                }
                case 37 -> {
                    if (tick==7) shot("scan-retry");
                    if (tick<12) return;
                    mc.gui.setScreen(null);stage=11;tick=0;
                }
                case 20 -> {
                    if(tick==5) shot("warehouse");
                    if(tick<10) return;
                    var s=(Stockroom)mc.gui.screen();
                    if (fastCraft() || routes()) checkMainButtons(s);
                    if (routes()) stockSort(s);
                    require(s.section==Mode.NORMAL && s.entries.stream().noneMatch(v->v.mode()==Mode.BULK),"ordinary tab only");
                    clickButton(s,"大宗物品");
                    require(s.entries.size()==(extended()?row.size():0) && s.entries.stream().allMatch(v->v.mode()==Mode.BULK),"bulk tab only");
                    s.search.setValue("minecraft:gold_block");
                    if (extended()) require(s.entries.size()==1 && s.entries.getFirst().node().p().equals(new P(0,Y+4,-3)),"bulk search");
                    clickButton(s,"普通物品");
                    require(s.entries.isEmpty(),"bulk search never leaks into ordinary tab");
                    s.search.setValue(pure()?"minecraft:cobblestone":"圆石");
                    require(s.entries.size()==1 && s.entries.getFirst().node().p().equals(source),"shelf search");
                    s.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(s.x+s.left+4,s.y+Stockroom.TOP+4,
                            new net.minecraft.client.input.MouseButtonInfo(1,0)),false);
                    require(mc.gui.screen()==null,"highlight returns to game");
                    new Walk(mc).look(source.center());
                    next();
                }
                case 21 -> {
                    if(tick==6) shot("highlight");
                    if(tick<10) return;
                    var page=new ChoicePage(new Dashboard());
                    require(page.all.get("minecraft:furnace").preferred.equals("minecraft:cobblestone"),"default furnace");
                    mc.gui.setScreen(page);
                    next();
                }
                case 22 -> {
                    if(tick==6) shot("choices");
                    if(tick<10) return;
                    var page=(ChoicePage)mc.gui.screen();
                    checkCategories(page);
                    if (routes()) {
                        var effective=Choices.effective(AutoStock.recipes(),Map.of());
                        Choices.PRESETS.forEach((id,pref)->require(pref.equals(effective.get(id)),"preset "+id));
                        page.search.setValue("泥灰岩");
                        require(page.results.size()==1 && page.results.getFirst().family.equals("tuff"),"tuff alias");
                        openRoute(page,"minecraft:cyan_dye");
                        stage=51;tick=0;return;
                    }
                    openContainerChoices(page,"收纳袋");
                    stage=41;tick=0;
                }
                case 51 -> {
                    if (tick==6) shot("cyan");
                    if (tick<10) return;
                    var route=(RoutePage)mc.gui.screen();
                    require(route.entry.options.size()==2,"two cyan choices");
                    move(route,"minecraft:pitcher_plant",0);
                    move(route,"minecraft:blue_dye+minecraft:green_dye",0);
                    toggleRoute(route,"minecraft:pitcher_plant");
                    var saved=new Data(AutoStock.db.base).cfg.choices;
                    require(saved.get("minecraft:cyan_dye").enabled().equals(List.of("minecraft:blue_dye+minecraft:green_dye")),
                            "saved compound recipe");
                    clickButton(route,"全部禁用");
                    require(route.entry.shared(AutoStock.db.cfg.choices).enabled().isEmpty(),"stock only");
                    clickButton(route,"全部启用");
                    clickButton(route,"恢复默认");
                    route.onClose();
                    openRoute((ChoicePage)mc.gui.screen(),"涂蜡铜制品");next();
                }
                case 52 -> {
                    if (tick==6) shot("waxed");
                    if (tick<10) return;
                    var route=(RoutePage)mc.gui.screen();
                    var group=(MaterialGroup)route.entry;
                    move(route,"minecraft:honeycomb",0);
                    var saved=new Data(AutoStock.db.base).cfg.choices;
                    require(group.members.size()==24 && group.shared(saved).item().equals("minecraft:honeycomb"),
                            "saved all waxed products");
                    move(route,"minecraft:waxed_copper_block",0);
                    require(group.shared(AutoStock.db.cfg.choices).item().equals("minecraft:waxed_copper_block"),
                            "switched to waxed blocks");
                    clickButton(route,"逐项设置");next();
                }
                case 53 -> {
                    if (tick==6) shot("products");
                    if (tick<10) return;
                    var route=(RoutePage)mc.gui.screen();
                    clickButton(route,Catalog.label("minecraft:waxed_copper_block"));
                    var product=(RoutePage)mc.gui.screen();
                    require(product!=route && !product.entry.grouped(),"open individual item");
                    move(product,product.order.stream().filter(s->s.contains("honeycomb")).findFirst().orElseThrow(),0);
                    product.onClose();
                    var saved=new Data(AutoStock.db.base).cfg.choices;
                    require(route.entry.shared(saved)==null && saved.get(product.entry.id).item().contains("honeycomb"),"mixed selections");
                    clickButton(route,"整组恢复默认");
                    require(!route.entry.custom(new Data(AutoStock.db.base).cfg.choices),"group reset");
                    route.onClose();
                    var page=(ChoicePage)mc.gui.screen();
                    if (pure()) {
                        page.search.setValue("minecraft:furnace");
                        int index=page.results.indexOf(page.all.get("minecraft:furnace"));
                        require(index>=0,"furnace found");
                        page.mouseClicked(event(page.x+43,page.y+ChoicePage.TOP+index*ChoicePage.ROW+6),false);
                        var furnace=(RoutePage)mc.gui.screen();
                        clickButton(furnace,"恢复默认");
                        move(furnace,"minecraft:blackstone",0);
                        move(furnace,"minecraft:cobblestone",0);
                        toggleRoute(furnace,"minecraft:cobbled_deepslate");
                        var savedChoice=new Data(AutoStock.db.base).cfg.choices.get("minecraft:furnace");
                        require(savedChoice.enabled().equals(List.of("minecraft:cobblestone","minecraft:blackstone")),"furnace order on disk");
                        furnace.onClose();
                        page.mouseClicked(event(page.x+43,page.y+ChoicePage.TOP+index*ChoicePage.ROW+6),false);
                        var reopened=(RoutePage)mc.gui.screen();
                        require(reopened.blocked.equals(savedChoice.blocked()) && reopened.order.equals(savedChoice.order()),"settings survived reopen");
                        stage=54;tick=0;return;
                    }
                    openContainerChoices(page,"收纳袋");
                    stage=41;tick=0;
                }
                case 54 -> {
                    if (tick==6) shot("furnace-priority");
                    if (tick<10) return;
                    ((RoutePage)mc.gui.screen()).onClose();
                    openContainerChoices((ChoicePage)mc.gui.screen(),"收纳袋");
                    stage=41;tick=0;
                }
                case 41,42 -> {
                    if (tick==6) shot(stage==41?"bundle-options":"shulker-options");
                    if (tick<10) return;
                    pickBlack((RoutePage)mc.gui.screen());
                    var page=(ChoicePage)mc.gui.screen();
                    if (stage==41) {openContainerChoices(page,"潜隐盒");next();return;}
                    page.search.setValue("淡蓝色羊毛台阶");
                    page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(page.x+50,page.y+ChoicePage.TOP+5,
                            new net.minecraft.client.input.MouseButtonInfo(1,0)),false);
                    require(mc.gui.screen() instanceof RoutePage,"one result for light blue wool slabs");
                    stage=30;tick=0;
                }
                case 30 -> {
                    if(tick==5) shot("colors");
                    if(tick<10) return;
                    var c=(RoutePage)mc.gui.screen();
                    move(c,"minecraft:white_wool_slab",0);
                    c.onClose();
                    var db=AutoStock.db;
                    require(mc.gui.screen() instanceof ChoicePage && c.entry.members.stream().allMatch(db.cfg.choices::containsKey),
                            "choice saved for all 16 colors");
                    require(db.cfg.choices.get("minecraft:blue_wool_slab").item().equals("minecraft:white_wool_slab"),
                            "white dyeing route selected");
                    c.entry.reset(db.cfg.choices);db.settings();
                    mc.gui.setScreen(new ItemPage(new Dashboard(),ItemPage.Kind.NO_CRAFT));next();
                }
                case 31 -> {
                    var page=(ItemPage)mc.gui.screen();
                    if(tick==3) {
                        page.search.setValue("minecraft:stone_stairs");
                        page.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(page.x+page.split+13,page.y+68,
                                new net.minecraft.client.input.MouseButtonInfo(1,0)),false);
                        require(new Data(AutoStock.db.base).cfg.noCraft.contains("minecraft:stone_stairs"),"no craft stored");
                    }
                    if(tick==6) shot("no-craft");
                    if(tick<10) return;
                    if (routes()) {
                        AutoStock.db.cfg.noCraft.add("minecraft:iron_ingot");
                        var families=Choices.list(AutoStock.recipes().recipes);
                        families.get("minecraft:red_wool_slab").choose(AutoStock.db.cfg.choices,new Rules.Preference("minecraft:white_wool_slab"));
                        families.get("minecraft:red_carpet").choose(AutoStock.db.cfg.choices,new Rules.Preference("minecraft:red_wool"));
                    } else AutoStock.db.cfg.noCraft.clear();
                    AutoStock.db.settings();
                    var browser=new ProjectionPage(new Dashboard());
                    Path fixtures=Path.of("check-directories").toAbsolutePath();
                    for(int i=0;i<26;i++) Files.createDirectories(fixtures.resolve("仓库投影 "+(char)('A'+i)));
                    browser.dir=fixtures;browser.field=fixtures.toString();
                    mc.gui.setScreen(browser);
                    browser.mouseScrolled(120,100,0,-1);
                    require(browser.scroll.offset==1,"one scroll advances one file");
                    browser.mouseScrolled(120,100,0,-1);
                    browser.mouseScrolled(120,100,0,1);
                    require(browser.scroll.offset==1,"reverse scroll moves one file");
                    stage=24;tick=0;
                }
                case 24 -> {
                    if(tick==5) shot("file-browser");
                    if(tick<10) return;
                    var db=AutoStock.db;
                    var desired=new LinkedHashMap<String,Integer>();
                    desired.put("minecraft:cobblestone",65);
                    if (batches()) {
                        desired.clear();
                        if (chain()) desired.put("minecraft:oak_fence_gate",182);
                        else desired.put("minecraft:oak_planks",plankCount()-(tight()?10:64));
                    }
                    if (routes()) {
                        desired.clear();
                        if (pure()) desired.put("minecraft:furnace",1);
                        desired.put("minecraft:stone_stairs",5);desired.put("minecraft:iron_trapdoor",1);
                        desired.put("minecraft:red_wool_slab",5);desired.put("minecraft:light_blue_carpet",3);
                    }
                    if (gates()) {
                        desired.clear();
                        Path path=Path.of("check-order.litematic");
                        if (Files.exists(path)) {
                            var projection=Blueprint.open(path);
                            desired.putAll(projection.all());
                            require(desired.equals(Map.of("minecraft:birch_fence_gate",64,"minecraft:oak_fence_gate",105)),
                                    "exact schematic quantities "+desired);
                            require(new FileProjection(path).all().equals(desired),"local projection parity "+projection.getClass().getSimpleName()+" "+desired);
                        } else {
                            desired.put("minecraft:birch_fence_gate",64);desired.put("minecraft:oak_fence_gate",105);
                        }
                    }
                    if (reuse()) desired.put("minecraft:stick",4);
                    if (mixed()) {
                        db.world.depot.shelves.values().removeIf(s->s.item().equals("minecraft:stick"));
                        desired.put("minecraft:oak_fence_gate",2);desired.put("minecraft:stone_stairs",5);
                    }
                    if (tableDrops()) {desired.clear();desired.put("minecraft:furnace",3);}
                    Preview.open(new Dashboard(),desired,"integration");stage=23;tick=0;
                }
                case 23 -> {
                    if (tick<6) return;
                    var p=(Preview)mc.gui.screen();
                    p.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(p.x+p.w-60,p.y+p.b+9,
                            new net.minecraft.client.input.MouseButtonInfo(1,0)),false);
                    require(AutoStock.task instanceof Fulfill && AutoStock.active(),"preview click started "+p.warning);
                    if (mealOrder()) runServer(w->{
                        var pl=w.getServer().getPlayerList().getPlayers().getFirst();
                        pl.getFoodData().setSaturation(0);pl.getFoodData().setFoodLevel(6);
                    });
                    if (fullStash()) {
                        // Seed the post-craft state without running 27 independent recipe chains.
                        var f=(Fulfill)AutoStock.task;
                        for (int i=0;i<28;i++) if (i!=9) f.cargo.original[i]=ItemStack.EMPTY;
                        require(f.cargo.loose().equals(extraItems),"27 simulated surplus stacks");
                        f.surplus.stash();
                    }
                    stage=7;tick=0;
                }
                case 7,45 -> {
                    if (recover((Fulfill)AutoStock.task)) return;
                    task();if (!AutoStock.task.finished) return;
                    var order=((Fulfill)AutoStock.task).order;
                    if (multiOrder()) {
                        require(loads.equals(List.of(Map.of("minecraft:furnace",1,"minecraft:crafting_table",1,
                                "minecraft:chest",1),Map.of("minecraft:stone",1))),"multi-product capacity "+loads);
                        require(AutoStock.lastTicket==null && new Data(AutoStock.db.base).cfg.custom.isEmpty(),
                                "verified lines gone from saved list and preview");
                        require(order.stored.equals(multiGoods) && order.ticket.count()==4,"order report preserved");
                    }
                    if (supplyTest() || restockBox()) {
                        var shelf=AutoStock.db.world.depot.byItem("minecraft:cobblestone");
                        require(shelf.quantity()==(restockBox()?1672:finalStock()) && !shelf.missing(),"live stock recorded "+shelf.quantity());
                        require(order.obtained.equals(Map.of("minecraft:cobblestone",shortSupply()?71:75)),"only own transfers credited "+order.obtained);
                    }
                    if (boxTest()) require(ItemStack.matches(mc.player.getInventory().getItem(9),new ItemStack(Items.COBBLESTONE,12)),
                            "personal cobble in original slot at completion");
                    record("trips "+trips+" station menus "+tables+" shifts "+shifts);
                    if (chain()) {
                        require(trips.get("minecraft:oak_fence_gate").equals(List.of(192)) && tables.size()==1,"192 gates in one visit");
                        require(order.crafted.equals(Map.of("minecraft:oak_fence_gate",192,"minecraft:oak_planks",768,
                                "minecraft:stick",768)),"exact intermediate counts");
                    } else if (forceBatch()) {
                        require(trips.get("minecraft:oak_planks").equals(List.of(1920,40)),"only re-made missing 40");
                        require(order.obtained.get("minecraft:oak_log")==490,"ten more logs needed after rescan");
                    } else if (batches()) {
                        if (fastCraft()) require(lastRefill==1792,"used all seven external grid refills");
                        var expected=tight()?List.of(192,192,128):List.of(1920);
                        require(trips.get("minecraft:oak_planks").equals(expected),"maximal withdrawals "+expected);
                        require(tables.size()==expected.size() && shifts==(tight()?3:8),"one table per trip and full grids");
                        require(order.crafted.get("minecraft:oak_planks")==plankCount(),"all planks credited");
                    }
                    if (gates()) {
                        require(trips.get("minecraft:oak_fence_gate").equals(List.of(115)),"one oak gate trip");
                        if (forceGrid()) require(interruptedGrid,"interrupted grid restarted");
                        require(tables.size()==(reuse() || forceGrid()?3:2) && shifts==(reuse()?6:5),"expected menus and grid count");
                        require(order.crafted.get("minecraft:birch_planks")==128,"credited exactly 128 birch planks");
                        require(order.crafted.get("minecraft:oak_planks")==232,"credited exactly 232 oak planks");
                    }
                    if (routes()) {
                        require(order.toStore()==(skipFurnace()?6:5) && order.issues.size()==(skipFurnace()?3:2) &&
                                order.issues.containsKey("minecraft:furnace")==skipFurnace() &&
                                order.issues.values().stream().filter(v->v.contains("不合成")).count()==2,
                                "exact stock-only shortfall "+order.issues);
                        AutoStock.db.cfg.noCraft.clear();AutoStock.db.cfg.choices.clear();AutoStock.db.settings();
                    } else if (noXp() || noSpare()) {
                        require(order.toStore()==(noXp()?17:2) && order.issues.containsKey(secondName),"named shortfall "+order.issues);
                        require(!order.crafted.containsKey("minecraft:anvil"),"no spare crafting");
                    } else if (shortSupply()) require(order.toStore()==4 && order.issues.containsKey("minecraft:cobblestone"),"exact shortfall of four");
                    else require(order.toStore()==0,"job ledger complete");
                    require(order.boxes.size()==boxes(),"one receipt per box");
                    require(order.boxes.getFirst().p().equals(storage),"storage position");
                    next();
                }
                case 8 -> {if (tick>8) {stage=11;tick=0;runServer(this::verify);}}
                case 11 -> {if (serverTask==null) {record("ALL PASS");next();mc.disconnectWithSavingScreen();}}
                case 12 -> {if (tick>30 && mc.level==null) {done=true;mc.stop();}}
            }
        } catch (Throwable e) {
            e.printStackTrace();record("FAIL "+e);done=true;mc.stop();
        }
    }
}
