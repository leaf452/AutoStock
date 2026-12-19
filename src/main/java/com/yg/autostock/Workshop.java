package com.yg.autostock;

import java.util.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import static com.yg.autostock.Planner.*;
import static com.yg.autostock.Warehouse.*;

/** Run only a previously planned grid. Inputs are transferred manually so the recipe
 * book can never pull a player's personal tools or materials into the grid. */
final class Workshop {
    private enum Phase { OPEN, INPUT, RESULT, CONFIRM, CLEAN }
    private final Fulfill f;
    private Phase phase=Phase.OPEN;
    private P station;
    private Make work;
    private int times, index, done, wait;
    private boolean selected;
    private String failed;
    private List<ItemStack> grid=List.of();
    private List<ItemStack> submitted=List.of();
    private CraftBalance balance;
    private ItemStack outputStack=ItemStack.EMPTY;
    private int previous=-1,stable,settling;
    private ItemStack cursor=ItemStack.EMPTY;
    private int cursorTicks;
    private boolean detached;
    Workshop(Fulfill f) {this.f=f;}
    boolean confirming() {return phase==Phase.CONFIRM;}
    boolean busy() {return phase!=Phase.OPEN;}
    void reset() {
        station=null;work=null;phase=Phase.OPEN;index=0;done=0;wait=0;selected=false;
        failed=null;grid=List.of();submitted=List.of();balance=null;outputStack=ItemStack.EMPTY;
        previous=-1;stable=0;settling=0;detached=false;
        cursor=ItemStack.EMPTY;cursorTicks=0;
    }
    boolean detached() {
        if (f.mc.player.containerMenu!=f.mc.player.inventoryMenu) return false;
        f.resetAccess();
        if (phase==Phase.OPEN) reset();
        else {
            detached=true;
            if (phase!=Phase.CONFIRM) phase=Phase.CLEAN;
        }
        f.delay=4;
        return true;
    }
    private boolean cutting() {return work.recipe().tool()==Tool.CUTTER;}
    private int input(int i) {return cutting()?0:i+1;}
    private int output() {return cutting()?1:0;}
    private List<ItemStack> snapshot() {
        if (detached) return List.of();
        List<ItemStack> values=new ArrayList<>();
        for (int i=0;i<work.inputs().size();i++) values.add(f.menu.getSlot(input(i)).getItem().copy());
        return values;
    }
    void resume() {
        if (phase==Phase.OPEN) f.cargo.check();
        // An in-flight click is checked by confirm(), never submitted a second time.
        wait=settling=stable=0;
    }
    private void start() {
        work=f.make.getFirst();
        var targets=f.stations(work.recipe().tool());
        if (targets.isEmpty()) {f.replan();return;}
        station=targets.getFirst();
        times=BatchSpace.gridLimit(work);
    }
    void run() {
        if (work==null) start();
        if (station==null) return;
        int yield=work.recipe().yield();
        f.status=(confirming()?"核对产出 · ":cutting()?"切石 · ":"合成 · ")+Catalog.label(work.recipe().result())+
                " "+(done*yield)+"/"+(times*yield);
        if (phase==Phase.OPEN) {
            f.cargo.check();
            var result=f.open(new Node(station,null),cutting()?Mode.CUTTER:Mode.TABLE);
            if (result==Task.Access.WAIT) return;
            if (result==Task.Access.FAILED) {
                if (f.line.active()) {f.pause("合成站设备无法使用 · "+station+" · "+f.error);return;}
                f.failedStations.add(station);
                f.order.notes.add("工作站不可用 · "+station+" · "+f.error);
                f.replan(); return;
            }
            grid=snapshot();
            if (grid.stream().anyMatch(s->!s.isEmpty()) || !f.menu.getSlot(output()).getItem().isEmpty()) {
                f.pause("工作站已有物品，未动用 · "+station); return;
            }
            phase=Phase.INPUT;
            balance=new CraftBalance(f.cargo.inventory(),grid);
        }
        if (phase==Phase.CONFIRM) {confirm();return;}
        if (!reconcile()) return;
        switch(phase) {
            case INPUT -> fill();
            case RESULT -> collect();
            case CLEAN -> clear();
            default -> {}
        }
    }
    private boolean reconcile() {
        var inv=f.cargo.inventory();
        grid=snapshot();
        var expected=f.extras.includingPickups(balance);
        if (!expected.same(observed(inv,grid))) {
            if (++settling>100) f.pause("工作站与背包总量不符，请核对 "+station);
            return false;
        }
        if (returnCursor()) return false;
        balance=expected;
        f.extras.balanced();
        settling=0;
        if (!f.cargo.alignWorkshop(inv)) {
            submitted=List.of();
            if (grid.stream().allMatch(ItemStack::isEmpty)) {
                f.pause("玩家原有物品数量或组件不符");return false;
            }
            phase=Phase.CLEAN;
        }
        if (phase!=Phase.CLEAN) {
            index=0;
            for (int i=0;i<grid.size();i++) {
                var s=grid.get(i);
                if (!s.isEmpty() && (!Catalog.id(s).equals(work.inputs().get(i)) || s.getCount()>times)) {
                    phase=Phase.CLEAN;break;
                }
                if (s.getCount()<times && !work.inputs().get(i).isEmpty()) phase=Phase.INPUT;
            }
        }
        return true;
    }
    private CraftBalance observed(List<ItemStack> inv,List<ItemStack> slots) {
        var combined=new ArrayList<>(slots);
        if (!detached) combined.add(f.menu.getCarried());
        return new CraftBalance(inv,combined);
    }
    // Some refill handlers pick up a stack after QUICK_MOVE and leave it on the cursor.
    // Wait out their clicks. Only park a known ingredient or result after balancing all totals.
    private boolean returnCursor() {
        if (detached || f.menu.getCarried().isEmpty()) {
            cursor=ItemStack.EMPTY;cursorTicks=0;return false;
        }
        var held=f.menu.getCarried();
        if (!ItemStack.matches(held,cursor)) {cursor=held.copy();cursorTicks=0;}
        if (++cursorTicks<8) return true;
        if (!work.inputs().contains(Catalog.id(held)) && !Slots.same(held,outputStack)) {
            f.pause("光标物品与本次配方不符，请核对");return true;
        }
        int dest=Slots.destination(f.menu,held,true,-1);
        if (dest<0) {f.pause("请为光标上的物品留出背包空位");return true;}
        Slots.click(f.mc,f.menu,dest,0);
        cursorTicks=0;f.delay=2;stable=0;
        return true;
    }
    private void fill() {
        while (index<work.inputs().size()) {
            String id=work.inputs().get(index);
            if (id.isEmpty() || grid.get(index).getCount()==times) {index++;continue;}
            int inv=f.cargo.indexOf(id);
            int available=f.unreserved().getOrDefault(id,0);
            if (inv<0 || available<=0) {
                f.pause("工作站原料未核实 · "+Catalog.label(id));return;
            }
            int dest=input(index);
            int n=Math.min(available,Math.min(f.cargo.owned(inv),times-grid.get(index).getCount()));
            n=Math.min(n,Slots.capacity(f.menu.getSlot(dest),f.cargo.inv.getItem(inv)));
            if (n==0) {reject("原料的物品组件不兼容");return;}
            Slots.move(f.mc,f.menu,Slots.playerSlot(f.menu,inv),dest,n,false);
            grid=snapshot();
            f.delay=1;return;
        }
        if (cutting() && !selected) {
            var menu=(StonecutterMenu)f.menu;
            var entries=menu.getVisibleRecipes().entries();
            for (int i=0;i<entries.size();i++) {
                ItemStack choice=entries.get(i).recipe().optionDisplay().resolveForFirstStack(SlotDisplayContext.fromLevel(f.level));
                if (correct(choice) && menu.clickMenuButton(f.mc.player,i)) {
                    f.mc.gameMode.handleInventoryButtonClick(menu.containerId,i);
                    selected=true; break;
                }
            }
            if (!selected) {
                if (++wait>40) reject("切石机无匹配选项");
                return;
            }
        }
        phase=Phase.RESULT;wait=0;
    }
    private boolean correct(ItemStack result) {
        return !result.isEmpty() && Catalog.id(result).equals(work.recipe().result())
                && result.getCount()==work.recipe().yield();
    }
    private void collect() {
        var out=f.menu.getSlot(output()).getItem();
        if (!correct(out)) {
            if (++wait>70 || (!out.isEmpty() && wait>12)) reject("服务器的输出与配方不符");
            return;
        }
        int room=f.cargo.inventory().stream().mapToInt(s->Slots.room(s,out)).sum();
        if (room<times*out.getCount()) {f.pause("请为 "+Catalog.label(work.recipe().result())+" 留出成品空位");return;}
        outputStack=out.copy();
        phase=Phase.CONFIRM; wait=stable=0;previous=-1;
        f.mc.gameMode.handleContainerInput(f.menu.containerId,output(),0,ContainerInput.QUICK_MOVE,f.mc.player);
    }
    private void confirm() {
        var after=snapshot();
        var now=observed(f.cargo.inventory(),after);
        int n=f.extras.includingPickups(balance).applications(now,grid,outputStack,times);
        if (n>=0 && returnCursor()) return;
        stable=n==previous?stable+1:1;
        previous=n;
        wait++;
        // Client prediction often shows a single result until the server completes QUICK_MOVE.
        var info=f.mc.getConnection().getPlayerInfo(f.mc.player.getUUID());
        int latency=info==null?0:Math.clamp(info.getLatency()/50,0,60);
        if (n<=0 || stable<4 || wait<latency+(n==times?5:14)) {
            if (wait>120) f.pause(Catalog.label(work.recipe().result())+" · 产出和耗料尚未对上，未重复点击 "+station);
            return;
        }
        done=n;
        Rules.add(f.order.crafted,work.recipe().result(),n*outputStack.getCount());
        f.extras.balanced();
        submitted=grid;
        balance=now;grid=after;phase=Phase.CLEAN;
    }
    private void reject(String why) {
        failed=why; phase=Phase.CLEAN;
    }
    // A confirmed QUICK_MOVE can leave all or part of the next grid in place.
    // Check components as well as registry names before trusting another mod's refill.
    static boolean matchesRefill(Make work,Make next,List<ItemStack> before,List<ItemStack> now) {
        if (next==null || !next.recipe().equals(work.recipe()) || !next.inputs().equals(work.inputs()) ||
                before.size()!=work.inputs().size() || now.size()!=before.size()) return false;
        boolean any=false;
        for (int i=0;i<now.size();i++) {
            var old=before.get(i);
            if (!old.isEmpty() && old.getItem().getCraftingRemainder()!=null) return false;
            var stack=now.get(i);
            if (stack.isEmpty()) continue;
            if (old.isEmpty() || !Slots.same(old,stack) || !Catalog.id(stack).equals(next.inputs().get(i))) return false;
            any=true;
        }
        return any;
    }
    private boolean canContinue(Make next) {
        if (!f.db.cfg.fastCraft || detached || done<=0 || failed!=null || f.extras.pendingAtTable() ||
                !matchesRefill(work,next,submitted,grid)) return false;
        var bag=f.cargo.loose();
        return f.ready.entrySet().stream().allMatch(e->bag.getOrDefault(e.getKey(),0)>=e.getValue());
    }
    private void putBack(int i,int amount) {
        var from=grid.get(i);
        int dest=f.cargo.destination(f.menu,from,1);
        if (dest<0) dest=Slots.destination(f.menu,from,true,-1);
        if (dest<0) {f.pause("请为退回的原料留出背包空位");return;}
        int n=Math.min(amount,Slots.capacity(f.menu.getSlot(dest),from));
        Slots.move(f.mc,f.menu,input(i),dest,n,false);
        grid=snapshot();f.delay=2;
    }
    private void clear() {
        Make rest=work.times()>done?new Make(work.recipe(),work.inputs(),work.times()-done):null;
        Make next=rest!=null?rest:f.make.stream().skip(1).findFirst().orElse(null);
        boolean keep=canContinue(next);
        if (!keep) submitted=List.of();
        // A final short batch must not consume a full refill. Return only the excess.
        int limit=keep?BatchSpace.gridLimit(next):0;
        for (int i=0;i<grid.size();i++) {
            int excess=grid.get(i).getCount()-limit;
            if (excess>0) {putBack(i,excess);return;}
        }
        if (!keep) f.extras.tableCleared();
        if (failed!=null) {
            if (f.line.active()) {
                var why=failed;
                if (f.menu!=null) f.close();
                reset();
                f.pause("合成站 · "+why+"，请核对配方和工作站后继续");return;
            }
            f.disabled.add(work.recipe().name());
            f.order.notes.add(Catalog.label(work.recipe().result())+" · "+failed+" · "+station);
            f.replan();return;
        }
        f.make.removeFirst();
        if (rest!=null) f.make.addFirst(rest);
        if (!detached && f.menu!=null && !f.make.isEmpty() && f.make.getFirst().recipe().tool()==work.recipe().tool()) {
            P open=station;
            reset();
            work=f.make.getFirst();
            times=BatchSpace.gridLimit(work);
            station=open;
            grid=snapshot();
            balance=new CraftBalance(f.cargo.inventory(),grid);
            phase=Phase.INPUT;
            if (keep) {
                // Preserve an already selected stonecutting recipe, or select it again in fill().
                if (cutting() && correct(f.menu.getSlot(output()).getItem())) selected=true;
                fill();
            }
            return;
        }
        if (f.menu!=null) f.close();
        reset();
        f.advance();
    }
}
