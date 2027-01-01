package com.yg.autostock;

import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import static com.yg.autostock.Choices.Entry;
import static com.yg.autostock.Rules.Preference;

final class RoutePage extends Page {
    final Entry entry;
    private final MaterialGroup owner;
    private boolean details;
    final Scroller scroll=new Scroller();
    List<String> order;
    Set<String> blocked;
    static final int ROW=24;
    int top;
    private int pressed=-1,drop=-1,pressY,mouseY,edgeTicks;
    private boolean dragging;

    RoutePage(ChoicePage parent,Entry entry) {
        super(parent,"合成优先级  /  "+entry.title());
        this.entry=entry;owner=null;
    }
    private RoutePage(RoutePage parent,Entry product,MaterialGroup group) {
        super(parent,group.title()+"  /  "+product.title());
        entry=product;owner=group;
    }
    @Override int maxHeight() {
        return entry.grouped()?324:Math.min(324,105+entry.options.size()*ROW);
    }
    private void tab(boolean individual) {
        page=0;details=individual;refresh();
    }
    private void save() {
        db.settings();refresh();
    }
    private void apply() {
        entry.choose(db.cfg.choices,new Preference("",order,blocked));
        save();
    }
    @Override void build() {
        cancelDrag();
        var cfg=db.cfg.choices;
        int header=32;
        if (entry instanceof MaterialGroup group) {
            int half=(w-20)/2;
            btn(8,header,half,"整组选材",()->tab(false)).active=details;
            btn(12+half,header,half,"逐项设置 · "+entry.members.size(),()->tab(true)).active=!details;
            tile(details?12+half:8,header+20,half,2,theme.accent);
            header+=27;
            if (details) {products(group,header);return;}
        } else if (entry.grouped()) {
            int start=(w-16*18)/2;
            for (int i=0;i<entry.members.size();i++) icon(start+i*18,header+1,entry.members.get(i));
            header+=24;
        }
        var setting=owner==null?entry.shared(cfg):owner.current(entry,cfg);
        boolean mixed=setting==null;
        if (mixed) setting=cfg.getOrDefault(entry.groupKey(),entry.baseline());
        var view=setting.expanded(entry.options);
        order=new ArrayList<>(view.order());
        blocked=new LinkedHashSet<>(view.blocked());
        label(13,header+5,"顺序",theme.sub);
        label(56,header+5,w-152,mixed?"候选原料  ·  分项设置":"候选原料",theme.sub);
        label(w-73,header+5,"合成状态",theme.sub);
        top=header+21;
        int count=Math.max(1,(b-top-3)/ROW);
        scroll.layout(x+w-15,y+top,count*ROW,order.size(),count);
        int width=Math.min(81,(w-26)/4);
        label(12,b+6,w-2*width-30,"自动替换",theme.accent);
        boolean allOff=blocked.size()==order.size();
        btn(w-10-width*2,b,width,allOff?"全部启用":"全部禁用",()->{
            if (allOff) blocked.clear(); else blocked.addAll(order);
            apply();
        });
        btn(w-8-width,b,width,"恢复默认",()->{
            entry.reset(cfg);scroll.offset=0;save();
        });
        int active=view.enabled().size();
        hint=allOff?"全部路线已禁用  ·  仅取现货":!entry.grouped() && db.cfg.noCraft.contains(entry.id)?
                "此成品已在不合成列表中  ·  仅取现货":
                "启用 "+active+" / "+order.size()+"  ·  禁用 "+blocked.size();
    }
    private int row(double mx,double my) {
        if (details || mx<x+8 || mx>=x+w-19 || my<y+top || my>=y+top+scroll.h) return -1;
        int index=scroll.offset+((int)my-y-top)/ROW;
        return index<order.size()?index:-1;
    }
    private int target(int my) {
        int slot=Math.clamp((my-y-top)/ROW,0,scroll.visible-1);
        return Math.min(order.size()-1,scroll.offset+slot);
    }
    private void cancelDrag() {
        pressed=drop=-1;dragging=false;edgeTicks=0;scroll.release();
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
        if (details || e.button()!=InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(e,twice);
        if (scroll.click(e)) return true;
        int index=row(e.x(),e.y());
        if (index<0) return super.mouseClicked(e,twice);
        String option=order.get(index);
        if (e.x()>=x+w-82) safe(()->{
            if (!blocked.remove(option)) blocked.add(option);
            apply();
        });
        else {
            pressed=drop=index;
            pressY=mouseY=(int)e.y();
        }
        return true;
    }
    @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {
        if (pressed<0) return scroll.drag(e)||super.mouseDragged(e,dx,dy);
        mouseY=(int)e.y();
        if (Math.abs(mouseY-pressY)>=3) dragging=true;
        if (dragging) drop=target(mouseY);
        return true;
    }
    @Override public void tick() {
        super.tick();
        if (!dragging || ++edgeTicks<3) return;
        edgeTicks=0;
        int d=mouseY<=y+top+5?-1:mouseY>=y+top+scroll.h-6?1:0;
        scroll.offset=Math.clamp(scroll.offset+d,0,scroll.max);
        drop=target(mouseY);
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        if (details) return super.mouseScrolled(mx,my,dx,dy);
        boolean changed=scroll.wheel(dy);
        if (changed && pressed>=0) {dragging=true;mouseY=(int)my;drop=target(mouseY);}
        return changed;
    }
    @Override public boolean mouseReleased(MouseButtonEvent e) {
        if (scroll.release()) return true;
        if (pressed<0 || e.button()!=InputConstants.MOUSE_BUTTON_LEFT) return super.mouseReleased(e);
        int from=pressed,to=dragging?target((int)e.y()):0;
        boolean apply=dragging?from!=to:row(e.x(),e.y())==from && !blocked.contains(order.get(from));
        cancelDrag();
        if (apply) safe(()->{
            order.add(to,order.remove(from));
            if (to==0) scroll.offset=0;
            apply();
        });
        return true;
    }
    @Override void paint(GuiGraphicsExtractor g,int mx,int my) {
        if (details) return;
        scroll.paint(g,theme);
        int hover=row(mx,my);
        int rank=0;
        for (int i=0;i<Math.min(order.size(),scroll.offset+scroll.visible);i++) {
            int src=i;
            if (dragging) {
                if (i==drop) src=pressed;
                else if (i>=pressed && i<drop) src=i+1;
                else if (i<=pressed && i>drop) src=i-1;
            }
            String opt=order.get(src);
            boolean off=blocked.contains(opt);
            if (!off) rank++;
            if (i<scroll.offset) continue;
            boolean held=dragging && i==drop,hot=!dragging && i==hover;
            boolean active=!off;
            int t=y+top+(i-scroll.offset)*ROW;
            g.fill(x+8,t,x+w-19,t+ROW-1,held?theme.selected:hot?theme.hover:i%2==0?theme.tile:theme.dark);
            if (held) g.outline(x+8,t,w-27,ROW-1,theme.accent);
            for (int line=-1;line<=1;line++) g.fill(x+14,t+11+line*3,x+22,t+12+line*3,held?theme.text:theme.sub);
            g.centeredText(font,active?Integer.toString(rank):"–",x+36,t+7,!active?theme.sub:rank==1?theme.accent:theme.text);
            int left=52;
            for (String id:new LinkedHashSet<>(Arrays.asList(opt.split("[+]")))) {
                if (left>=124) break;
                g.item(Catalog.stack(id),x+left,t+3);
                left+=18;
            }
            String label=entry.label(opt);
            if (entry instanceof MaterialGroup group) label+="  ·  "+group.paths.get(opt).size()+" 种";
            g.text(font,fit(label,w-left-89),x+left+3,t+7,active?theme.text:theme.sub);
            int color=off?theme.errorBg:theme.successBg;
            g.fill(x+w-81,t+2,x+w-22,t+21,color);
            g.centeredText(font,off?"不合成":"可合成",x+w-51,t+7,off?theme.red:theme.text);
            if (hot) tip(g,mx,my,label,mx>=x+w-82?(off?"启用此路线":"禁用此路线"):
                    "拖动调整优先级"+(off?"":"  ·  单击移到首位"));
        }
    }
    private void products(MaterialGroup group,int top) {
        range(group.products.size(),(b-top-3)/25);
        int split=(w-70)/2;
        for (int i=page*rows;i<Math.min(total,(page+1)*rows);i++) {
            Entry product=group.products.get(i);
            var pref=group.current(product,db.cfg.choices);
            int t=top+25*(i%rows);
            tile(8,t,w-16,23,i%2==0?theme.tile:theme.dark);
            icon(11,t+3,product.id);
            label(31,t+7,split-27,product.title(),theme.text);
            boolean off=pref.item().isEmpty();
            if (!off) icon(split+7,t+3,Choices.iconId(pref.item()));
            button(split+27,t+2,w-split-95,19,off?"仅取现货":product.label(pref.item()),
                    ()->show(new RoutePage(this,product,group)));
            var view=pref.expanded(product.options);
            label(w-58,t+7,48,view.enabled().size()+" / "+view.order().size(),off?theme.red:theme.accent);
        }
        if (pages()>1) pager(8,b);
        btn(w-104,b,95,"整组恢复默认",()->{group.reset(db.cfg.choices);save();});
        hint=group.title()+"  ·  "+total+" 种";
    }
}
