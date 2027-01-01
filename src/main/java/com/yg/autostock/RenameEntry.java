package com.yg.autostock;

import java.util.*;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.world.inventory.AnvilMenu;

final class RenameEntry extends Page {
    private final ItemPage order;
    private final String previous,id;
    String name,quantity;
    private EditBox field;
    private boolean fresh;
    RenameEntry(ItemPage order,String key,boolean edit) {
        super(order,edit?"编辑改名物品":"添加改名物品");
        this.order=order;previous=edit?key:null;id=ContainerList.base(key);
        name=ContainerList.name(key);quantity=edit?order.edits.get(key):"1";
        fresh=!edit;
    }
    @Override int maxHeight() {return 174;}
    @Override protected void setInitialFocus() {if (field!=null) setInitialFocus(field);}
    @Override void build() {
        icon(12,36,id);label(36,40,w-48,Catalog.label(id),theme.accent);
        label(12,67,"新名称",theme.sub);
        field=input(64,62,w-78,name,"物品名称",AnvilMenu.MAX_NAME_LENGTH,v->name=v);
        label(12,95,"改名数量",theme.sub);
        quantity(64,90,Math.min(w-78,230),id,quantity,()->fresh,v->{fresh=false;quantity=v;});
        btn(12,b,(w-28)/2,"取消",this::onClose);
        btn(16+(w-28)/2,b,(w-28)/2,previous==null?"添加":"保存",this::commit);
        hint="铁砧 "+wh.anvils.size()+"  ·  附魔之瓶点 "+wh.bottles.size()+"  ·  经验 "+minecraft.player.experienceLevel+" 级";
    }
    void commit() {
        if (!AnvilRun.validName(name)) throw new IllegalArgumentException("请填写原版铁砧可用的名称");
        int n=number(quantity,false);
        var key=ContainerList.key(id,name);
        if (!key.equals(previous) && order.edits.containsKey(key))
            n=Math.addExact(n,number(order.edits.get(key),false));
        if (previous!=null && !key.equals(previous)) order.edits.remove(previous);
        order.edits.put(key,Integer.toString(n));
        order.page=new ArrayList<>(order.edits.keySet()).indexOf(key)/order.rows;
        order.save();show(order);
    }
}
