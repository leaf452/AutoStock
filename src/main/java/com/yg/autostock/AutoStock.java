package com.yg.autostock;

import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import org.slf4j.*;
import static com.yg.autostock.Warehouse.*;

public final class AutoStock implements ClientModInitializer {
    static final Logger LOG=LoggerFactory.getLogger("AutoStock");
    static KeyMapping home;
    static Data db;
    static Task task;
    private static ClientLevel world;
    private static Mode mode;
    private static P first;
    private record StationPick(StationPage page, StationPage.Point point) {}
    private static StationPick stationPick;
    private static ProjectionPage stockPick;
    private static boolean heldLeft, heldRight;
    private static String configError="";
    static Catalog.Book book;
    static Rules.Ticket lastTicket;
    static Preview.Comparison lastComparison;
    static String lastSource="";
    static String result="";

    private static KeyMapping key(String name, KeyMapping.Category cat) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.autostock."+name, InputConstants.UNKNOWN.getValue(),cat));
    }
    @Override public void onInitializeClient() {
        var cat=KeyMapping.Category.register(Identifier.parse("autostock:main"));
        home=key("open",cat);
        ClientTickEvents.END_CLIENT_TICK.register(AutoStock::tick);
        ClientLifecycleEvents.CLIENT_STARTED.register(mc->{
            try {
                if (db==null) db=Data.open();
                if (db.cfg.autoUpdateCheck) Updates.checkAtStartup(mc);
            } catch (RuntimeException ex) {
                LOG.warn("无法读取启动时更新检查设置",ex);
            }
        });
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h)->{
            if (!(screen instanceof AbstractContainerScreen<?>)) return;
            ScreenKeyboardEvents.allowKeyPress(screen).register((s,k)->{
                if (!active() || !task.ownsScreen()) return true;
                if (!task.paused) { task.pause("检测到界面操作，点右上角继续"); return false; }
                return true;
            });
            ScreenMouseEvents.allowMouseClick(screen).register((s,e)->{
                if (!active() || !task.ownsScreen()) return true;
                if (task.paused && task instanceof Fulfill f && e.x()>=s.width-125 && e.x()<s.width-61 &&
                        e.y()>=4 && e.y()<23 && e.button()==InputConstants.MOUSE_BUTTON_LEFT) {
                    try {f.forceResume();} catch (Exception ex) {task.reason=ex.getMessage();say(task.reason);}
                    return false;
                }
                if (e.x()>=s.width-58 && e.x()<s.width-4 && e.y()>=4 && e.y()<23) {
                    toggle(); return false;
                }
                if (!task.paused) {task.pause("手动操作时暂停，未移动物品"); return false;}
                return true;
            });
            ScreenEvents.afterExtract(screen).register((s,g,x,y,pt)->{
                if (!active() || !task.ownsScreen()) return;
                var theme=Theme.current();
                g.fill(4,4,s.width-4,23,theme.panel);
                g.fill(s.width-58,4,s.width-4,23,task.paused?theme.successBg:theme.warningBg);
                g.centeredText(mc.font,task.paused?"继续":"暂停",s.width-31,9,theme.text);
                boolean recover=task.paused && task instanceof Fulfill;
                if (recover) {
                    g.fill(s.width-125,4,s.width-61,23,theme.warningBg);
                    g.centeredText(mc.font,"强行继续",s.width-93,9,theme.gold);
                }
                String line=task.paused?"已暂停 · "+task.reason:task.info();
                g.text(mc.font,mc.font.plainSubstrByWidth(line,s.width-(recover?138:74)),9,9,task.paused?theme.gold:theme.text);
            });
        });
        LOG.info("AutoStock 自动备货已加载 · Minecraft 26.3");
    }
    static Catalog.Book recipes() {
        if (book==null) book=Catalog.Book.current(Minecraft.getInstance());
        return book;
    }
    static boolean active() {return task!=null && !task.finished;}
    static void start(Task next) {
        if (active()) throw new IllegalStateException("请先完成当前任务");
        next.walk.beginTask();
        task=next; mode=null; first=null; stationPick=null;stockPick=null;
        Minecraft.getInstance().gui.setScreen(null);
        if (next instanceof Fulfill f)
            say("已开始备货 · "+f.order.ticket.lines().size()+" 种，目标 "+f.order.ticket.count()+" 件");
        else if (next instanceof ProjectionStock) say("开始盘点选区 · 请松开潜行键");
        else say("开始扫描 · 正在核对货位");
    }
    static void toggle() {
        if (!active()) return;
        try {
            if (task.paused) task.resume();
            else task.pause("手动暂停 · "+task.status);
        } catch (Exception ex) {task.reason=ex.getMessage(); say(task.reason);}
    }
    static void say(String msg) {
        var p=Minecraft.getInstance().player;
        if (p!=null) p.sendSystemMessage(Component.literal("§b[自动备货] §f"+msg));
    }
    static void register(Mode type) {
        if (active()) throw new IllegalStateException("任务期间不能更改登记");
        Minecraft.getInstance().gui.setScreen(null);
        mode=type; first=null; stationPick=null;stockPick=null;
        say(mode.text+" · "+(mode.point() ? "瞄准后右键登记" :
                mode==Mode.MACHINE ? "潜行＋使用选潜影盒，潜行＋攻击选音符盒" :
                        "潜行＋使用选第一角，潜行＋攻击选第二角"));
    }
    static void register(StationPage page,StationPage.Point point) {
        if (active() || !page.current()) throw new IllegalArgumentException("现在无法更改合成站登记");
        var mc=Minecraft.getInstance();
        mc.gui.setScreen(null);
        mode=null;first=null;stockPick=null;
        heldRight=mc.options.keyUse.isDown();
        stationPick=new StationPick(page,point);
        say(point.label+" · "+point.instruction()+" · 打开首页可取消");
    }
    static void selectStock(ProjectionPage projection) {
        if (active()) throw new IllegalStateException("请先完成当前任务");
        var mc=Minecraft.getInstance();
        if (!boundTo(mc.level) || mc.player==null) throw new IllegalStateException("请进入世界后选择范围");
        mc.gui.setScreen(null);
        mode=null;stationPick=null;first=null;stockPick=projection;
        heldLeft=mc.options.keyAttack.isDown();heldRight=mc.options.keyUse.isDown();
        say("选区查缺 · 潜行＋右键选第一角，潜行＋左键选对角。打开首页可取消");
    }
    static boolean selectingStock() {return stockPick!=null;}
    static void cancelRegistration() {
        say(stockPick!=null?"已取消选区查缺":"已取消登记");
        mode=null;first=null;stationPick=null;stockPick=null;
    }
    static boolean registering() {return mode!=null || stationPick!=null || stockPick!=null;}
    static boolean boundTo(ClientLevel level) {return level==world && configError.isEmpty();}
    static void openStation(Page dashboard) {
        mode=null;first=null;stationPick=null;stockPick=null;
        dashboard.show(new StationPage(dashboard));
    }
    private static P looking(Minecraft mc) {
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK)
            return P.of(hit.getBlockPos());
        throw new IllegalArgumentException("请瞄准方块");
    }
    private static void commit(String what) {
        db.world.depot.prune();
        db.save(); mode=null; first=null;
        say("已登记 · "+what);
    }
    private static void station(Minecraft mc) {
        if (mode==null || !mode.point()) return;
        var p=looking(mc);
        Block block=world.getBlockState(p.pos()).getBlock();
        if (mode==Mode.FOOD || mode==Mode.XP) {
            Node n=node(world,p);
            if (!supported(block,mode) || !intact(world,n)) throw new IllegalArgumentException("请瞄准"+mode.text+"容器");
            if (db.world.depot.machines.stream().anyMatch(m->n.has(m.box())))
                throw new IllegalArgumentException("不能使用手动打包机的盒位");
            if (db.world.depot.station.contains(n)) throw new IllegalArgumentException("不能使用合成站的容器");
            p=n.p();
        } else if (mode==Mode.ANVIL ? !(block instanceof AnvilBlock) :
                block!=(mode==Mode.TABLE ? Blocks.CRAFTING_TABLE : Blocks.STONECUTTER))
            throw new IllegalArgumentException("请瞄准"+mode.text);
        var list=db.world.depot.stations(mode);
        if (!list.contains(p)) list.add(p);
        commit(mode.text+" "+p);
    }
    public static boolean blockAttack() {
        return heldLeft || ((stockPick!=null || mode!=null && !mode.point()) && Minecraft.getInstance().options.keyShift.isDown());
    }
    public static boolean recoveringBox() {
        return task instanceof Fulfill f && f.fetch.box!=null && f.fetch.box.mining();
    }
    public static boolean borrowedBox(net.minecraft.core.BlockPos pos) {
        return task instanceof Fulfill f && f.fetch.box!=null && f.fetch.box.breaking(pos);
    }
    public static boolean protectedTask() {return active() && !task.paused;}
    public static boolean travelling() {return protectedTask() && task.walk.active();}
    public static boolean select(boolean left) {
        var mc=Minecraft.getInstance();
        if (!left && active() && task.meal.using()) return true;
        if (left?heldLeft:heldRight) return true;
        if (!left && stationPick!=null && mc.player!=null && mc.gui.screen()==null) {
            var pick=stationPick;
            if (active() || !pick.page.current()) {
                stationPick=null;
                return false;
            }
            heldRight=true;
            try {
                pick.page.select(pick.point,mc);
                stationPick=null;
                say("已登记 · "+pick.point.label);
                mc.gui.setScreen(pick.page);
            } catch(Exception ex) {say(ex.getMessage());}
            return true;
        }
        if (!left && mode!=null && mode.point() && mc.player!=null && mc.level==world) {
            heldRight=true;
            try {station(mc);} catch(Exception ex) {say(ex.getMessage());}
            return true;
        }
        if ((stockPick==null && (mode==null || mode.point())) || mc.player==null || mc.level!=world ||
                !(mc.options.keyShift.isDown() || mc.player.isShiftKeyDown())) return false;
        if (left) heldLeft=true; else heldRight=true;
        try {
            var p=looking(mc);
            Block block=world.getBlockState(p.pos()).getBlock();
            if (mode==Mode.ROAD) p=SoulRoad.surface(mc,p);
            if (!left) {
                if (mode==Mode.MACHINE && !(block instanceof ShulkerBoxBlock))
                    throw new IllegalArgumentException("请先选装货潜影盒");
                first=p;
                say("已选 "+p+" · 潜行＋攻击选"+(mode==Mode.MACHINE?"配对音符盒":"第二角"));
            } else {
                if (first==null) throw new IllegalArgumentException("请先用潜行＋使用选第一点");
                if (stockPick!=null) {
                    stockPick.selected.checkFile();
                    start(new ProjectionStock(mc,db,stockPick,new Area(Mode.NORMAL,first,p)));
                    return true;
                }
                if (mode==Mode.MACHINE) {
                    if (block!=Blocks.NOTE_BLOCK) throw new IllegalArgumentException("请选配对音符盒");
                    db.world.depot.register(new Machine(first,p));
                } else db.world.depot.register(new Area(mode,first,p));
                commit(mode.text+"  "+first+" → "+p);
            }
        } catch (Exception ex) {say(ex.getMessage());}
        return true;
    }

    static void bind(Minecraft mc) {
        if (active()) task.stopWorld();
        task=null;mode=null;first=null;stationPick=null;stockPick=null;world=mc.level;Stockroom.clear();
        heldLeft=false;heldRight=false;book=null;Slots.synced=null;lastTicket=null;lastComparison=null;result="";lastSource="";
        Catalog.items.clear();
        if (world!=null && mc.player!=null) {
            try {
                if (db==null) db=Data.open();
                db.bind(mc);
                configError="";
            } catch (Exception e) { configError=e.getMessage(); LOG.error("载入仓库失败",e); }
        }
    }
    static void ensureCatalog() {if (Catalog.items.isEmpty()) Catalog.populate(Minecraft.getInstance());}
    private static void tick(Minecraft mc) {
        try {
            if (mc.level!=world && (mc.level==null || mc.player!=null)) bind(mc);
            if (mc.level==null || mc.player==null || mc.gameMode==null) return;
            Updates.notifyInGame();
            Stockroom.draw(mc);
            if (!mc.options.keyAttack.isDown()) heldLeft=false;
            if (!mc.options.keyUse.isDown()) heldRight=false;
            while (home.consumeClick()) if (!home.isUnbound() && mc.gui.screen()==null) {
                if (!configError.isEmpty()) {say(configError);continue;}
                if (active() && !task.paused) task.pause("打开主界面");
                ensureCatalog();
                mc.gui.setScreen(new Dashboard());
            }
            if (active()) task.run();
        } catch (Exception | LinkageError ex) {
            LOG.error("自动备货操作中断",ex);
            String why=ex.getMessage()==null ? ex.getClass().getSimpleName() : ex.getMessage();
            if (active() && !task.paused) {
                try {task.pause(why);} catch(Exception nested){LOG.error("保存暂停状态失败",nested);}
            } else say(why);
        }
    }
    public static void sync(int id) {
        var p=Minecraft.getInstance().player;
        if (p!=null && p.containerMenu.containerId==id) {
            Slots.synced=p.containerMenu;
            Slots.syncSerial++;
        }
    }
    public static void changed(int id,int slot) {
        var p=Minecraft.getInstance().player;
        if (p!=null && p.containerMenu.containerId==id && (slot==0 || slot==1)) Slots.slotSerial++;
    }
    public static void pickup(int id,int player,int amount) {
        var mc=Minecraft.getInstance();
        if (!mc.isSameThread() || mc.player==null || mc.player.getId()!=player || !active() ||
                !(task instanceof Fulfill f) || mc.level!=f.level || amount<=0) return;
        if (mc.level.getEntity(id) instanceof net.minecraft.world.entity.item.ItemEntity drop) {
            var stack=drop.getItem();
            if (stack.isEmpty()) return;
            if (Catalog.box(stack)) Slots.pickupId=id;
            if (!f.paused) f.extras.received(stack,amount);
        }
    }
}
