package com.yg.autostock;

import java.util.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import static com.yg.autostock.Warehouse.P;

/** Ground entities are navigation hints. The actual inventory stack must match the order. */
final class BoxPickup {
    private final Fulfill f;
    private final P origin;
    private final AABB area;
    private final ItemStack kind;
    private final List<ItemStack> manifest;
    private final Set<Integer> previous=new HashSet<>();
    private int tracked=-1;
    private boolean verified;
    BoxPickup(Fulfill f,P origin,ItemStack kind,List<ItemStack> manifest,int radius) {
        this.f=f;this.origin=origin;this.kind=kind;this.manifest=manifest;
        area=new AABB(origin.pos()).inflate(radius);
        for (var e:nearby()) previous.add(e.getId());
        Slots.pickupId=-1;
        f.walk.clearRetries();
    }
    private List<ItemEntity> nearby() {
        return f.level.getEntitiesOfClass(ItemEntity.class,area,e->e.isAlive() && Catalog.box(e.getItem()));
    }
    boolean unexpectedPickup() {
        int id=Slots.pickupId;
        return id>=0 && (previous.contains(id) || tracked>=0 && tracked!=id);
    }
    void follow(String label) {
        var exact=new ArrayList<ItemEntity>();
        var unknown=new ArrayList<ItemEntity>();
        for (var e:nearby()) {
            if (previous.contains(e.getId()) || !ItemStack.isSameItem(e.getItem(),kind)) continue;
            if (Slots.boxMatches(e.getItem(),kind,manifest)) exact.add(e);
            else if (Slots.contents(e.getItem()).stream().allMatch(ItemStack::isEmpty)) unknown.add(e);
        }
        var candidates=exact.isEmpty()?unknown:exact;
        if (candidates.size()>1) {f.pause("附近出现多个候选"+label+"，请核对 "+origin);return;}
        ItemEntity drop=candidates.isEmpty()?null:candidates.getFirst();
        if (drop!=null) {
            if (verified && tracked!=drop.getId()) {f.pause(label+"掉落物已变化，请核对 "+origin);return;}
            tracked=drop.getId();
            verified|=!exact.isEmpty();
        }
        // Start walking even before a drop packet arrives. This also handles servers
        // that omit the contents component while an item is on the ground.
        boolean reached=f.walk.collect(origin,drop);
        if (!reached) f.status="寻找拾取位置 · "+label+" "+origin;
        else if (drop==null) f.status="前往盒位 · "+origin+" · 等待"+label;
        else f.status="跟随"+label+" · "+P.of(drop.blockPosition());
    }
}
