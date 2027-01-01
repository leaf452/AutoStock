package com.yg.autostock;

import java.util.*;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import static com.yg.autostock.Warehouse.*;
import static com.yg.autostock.Fulfill.Stage;

/** Only empty slots claimed by this order may be used as temporary storage. */
final class Surplus {
    record Place(Node node,int slot) {}
    private final Fulfill f;
    private final Map<Place,ItemStack> parked=new LinkedHashMap<>();
    private final Set<Node> unavailable=new HashSet<>();
    private final Set<Long> searched=new HashSet<>();
    private final Map<Integer,ItemStack> changed=new LinkedHashMap<>();
    private final Map<String,Integer> materials=new LinkedHashMap<>();
    private Node target;
    private boolean verify,draining;
    Surplus(Fulfill f) {this.f=f;}
    String location() {
        StringBuilder s=new StringBuilder();
        parked.forEach((p,v)->s.append("\n暂存 ").append(p.node.p()).append(" 第 ").append(p.slot+1)
                .append(" 格 · ").append(Catalog.label(Catalog.id(v))).append(" × ").append(v.getCount()));
        return s.toString();
    }
    void resume() {unavailable.clear();searched.clear();}
    void afterDeposit() {draining=false;}
    Map<String,Integer> available() {
        Map<String,Integer> stock=new LinkedHashMap<>();
        f.order.staged.forEach((id,count)->{
            var line=f.order.ticket.lines().get(id);
            int reserved=line==null?0:Math.max(0,line.target()-f.order.stored.getOrDefault(id,0)-
                    f.order.boxed.getOrDefault(id,0)-f.order.transit.getOrDefault(id,0)-f.ready.getOrDefault(id,0));
            if (count>reserved) stock.put(id,count-reserved);
        });
        return stock;
    }
    boolean reuse(Map<String,Integer> requested,Map<String,Integer> spare) {
        requested.forEach((id,n)->{
            int use=Math.min(n,spare.getOrDefault(id,0));
            if (use>0) materials.put(id,use);
        });
        if (materials.isEmpty()) return false;
        f.stage=Stage.RETRIEVE;
        return true;
    }
    void cancelReuse() {materials.clear();}
    void skip() {
        boolean retrieving=f.stage==Stage.RETRIEVE;
        // Only forget the location that could not be verified. Other temporary
        // slots still contain this order's goods and must remain reserved.
        if (target!=null && (retrieving || verify || !changed.isEmpty())) {
            var unavailable=new LinkedHashMap<String,Integer>();
            parked.entrySet().removeIf(e->{
                if (!e.getKey().node.equals(target)) return false;
                var stack=e.getValue();
                Rules.add(unavailable,f.cargo.key(stack),stack.getCount());
                return true;
            });
            unavailable.forEach((id,n)->Rules.add(f.order.staged,id,-n));
            if (!unavailable.isEmpty()) f.order.skipGoods("暂存位置 "+target.p(),unavailable);
        }
        target=null;changed.clear();materials.clear();verify=draining=false;resume();
    }
    void stash() {
        resume();
        f.stage=Stage.STASH;
    }
    boolean flush(boolean last) {
        if (parked.isEmpty()) {draining=false;return false;}
        if (!last && !draining && stacks()<27) return false;
        if (parked.values().stream().noneMatch(this::canLoad)) {
            // The next order line may still top up a partial stack.
            if (f.ship.loaded()) return false;
            f.pause("请检查暂存物品能否装盒，并留出取回余料和捡盒的空位");return true;
        }
        draining=true;
        f.stage=Stage.RETRIEVE;
        return true;
    }
    private boolean canLoad(ItemStack stack) {
        return f.cargo.room(stack)>0 && f.ship.roomAfterReady(f.cargo.key(stack),stack)>0;
    }
    int stacks() {
        var counts=new HashMap<net.minecraft.world.item.ItemStackTemplate,Integer>();
        for (var s:parked.values()) counts.merge(CraftBalance.key(s),s.getCount(),Integer::sum);
        int n=0;
        for (var e:counts.entrySet()) n+=Math.ceilDiv(e.getValue(),e.getKey().create().getMaxStackSize());
        return n;
    }
    boolean reserved(Node node,int slot) {return parked.containsKey(new Place(node,slot));}
    private boolean select(boolean depositing) {
        if (target!=null) return true;
        var byDistance=Comparator.comparingDouble((Node n)->n.dist(f.mc.player.position()));
        if (!depositing) {
            target=parked.entrySet().stream().filter(e->materials.isEmpty()?canLoad(e.getValue()):
                            materials.containsKey(f.cargo.key(e.getValue())))
                    .map(e->e.getKey().node).min(byDistance).orElse(null);
            if (target==null) {f.stage=Stage.PLAN;return false;}
            return true;
        }
        var found=f.wh.discover(f.level,f.wh.areas,true);
        target=found.targets.values().stream().map(ScanTarget::node).filter(n->!unavailable.contains(n))
                .min(Comparator.comparing((Node n)->parked.keySet().stream().noneMatch(p->p.node.equals(n)))
                        .thenComparing(byDistance)).orElse(null);
        if (target!=null) {f.walk.stop();return true;}
        for (var e:found.unloaded.entrySet()) if (!searched.contains(e.getKey())) {
            if (!f.walk.near(e.getValue(),4)) searched.add(e.getKey());
            return false;
        }
        f.pause("暂存余料需要储存区的空格，请腾空后继续");
        return false;
    }
    private boolean valid() {
        for (var e:parked.entrySet()) if (e.getKey().node.equals(target) &&
                !ItemStack.matches(f.menu.getSlot(e.getKey().slot).getItem(),e.getValue())) return false;
        for (var e:changed.entrySet())
            if (!ItemStack.matches(f.menu.getSlot(e.getKey()).getItem(),e.getValue())) return false;
        return true;
    }
    void run() {
        boolean depositing=f.stage==Stage.STASH;
        if (!select(depositing)) return;
        f.status=(verify?"复核暂存 · ":depositing?"暂存余料 · ":materials.isEmpty()?"取回余料 · ":"复用余料 · ")+target.p();
        var access=f.open(target,Mode.STORE);
        if (access==Task.Access.WAIT) return;
        if (access==Task.Access.FAILED) {
            if (!depositing || verify || !changed.isEmpty()) f.pause("暂存位置无法核对 · "+target.p()+" · "+f.error);
            else {unavailable.add(target);target=null;}
            return;
        }
        if (!valid()) {f.pause("暂存槽位已变化，未动用其他物品 · "+target.p());return;}
        if (verify) {
            verify=false;changed.clear();
            f.close();target=null;
            if (!depositing && materials.isEmpty() || depositing && f.unreserved().isEmpty()) f.stage=Stage.PLAN;
            f.checkpoint();
            return;
        }
        if (depositing?put():take()) return;
        if (depositing) unavailable.add(target);
        f.close();
        verify=!changed.isEmpty();
        if (!verify) {
            if (!depositing) {f.pause("请留出取回余料和捡盒的空位");return;}
            target=null;
            if (f.unreserved().isEmpty()) f.stage=Stage.PLAN;
        }
    }
    private boolean put() {
        for (var entry:f.unreserved().entrySet()) {
            int inv=f.cargo.indexOf(entry.getKey());
            if (inv<0) throw new IllegalStateException("待暂存物品缺失");
            ItemStack src=f.cargo.inv.getItem(inv);
            int dst=-1;
            for (int i=0;i<f.menu.slots.size();i++) {
                var slot=f.menu.getSlot(i);
                if (slot.container instanceof Inventory || Slots.capacity(slot,src)<=0) continue;
                if (slot.getItem().isEmpty()) {if (dst<0) dst=i;}
                else if (parked.containsKey(new Place(target,i))) {dst=i;break;}
            }
            if (dst<0) continue;
            int n=Math.min(entry.getValue(),Math.min(f.cargo.owned(inv),Slots.capacity(f.menu.getSlot(dst),src)));
            f.cargo.move(f.mc,f.menu,Slots.playerSlot(f.menu,inv),dst,n,false);
            note(dst,entry.getKey(),n);
            return true;
        }
        return false;
    }
    private boolean take() {
        for (var e:parked.entrySet()) {
            if (!e.getKey().node.equals(target)) continue;
            ItemStack stack=e.getValue();
            int dst=f.cargo.destination(f.menu,stack,1);
            if (dst<0) continue;
            String id=f.cargo.key(stack);
            boolean reuse=!materials.isEmpty();
            int room=reuse?materials.getOrDefault(id,0):f.ship.roomAfterReady(id,stack);
            int n=Math.min(room,Math.min(stack.getCount(),Slots.capacity(f.menu.getSlot(dst),stack)));
            if (n<=0) continue;
            int src=e.getKey().slot;
            f.cargo.move(f.mc,f.menu,src,dst,n,false);
            if (reuse) Rules.add(materials,id,-n);else Rules.add(f.ready,id,n);
            note(src,id,-n);
            if (reuse && materials.isEmpty()) {f.close();verify=true;}
            return true;
        }
        return false;
    }
    private void note(int slot,String id,int n) {
        var key=new Place(target,slot);
        var live=f.menu.getSlot(slot).getItem().copy();
        if (live.isEmpty()) parked.remove(key);else parked.put(key,live);
        changed.put(slot,live);
        Rules.add(f.order.staged,id,n);
        f.delay=2;
        f.checkpoint();
    }
}
