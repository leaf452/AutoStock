package com.yg.autostock;

import java.util.*;
import java.util.function.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** Coordinates in pages are relative to the centred panel. */
abstract class Page extends Screen {
    static final int WHITE=0xfff5fbf8, TEAL=0xff70dfc3, SUB=0xffb5c6cf, GOLD=0xffffd58a, RED=0xffff9789;
    static final int TILE=0xff1e323d, DARK=0xff0e1a23;
    final Screen parent;
    final Data db;
    final Warehouse wh;
    int x,y,w,h,b;
    int page,rows=1,total;
    String hint="",warning="";
    List<RunnableDraw> draws;
    interface RunnableDraw {void draw(GuiGraphicsExtractor g,int mx,int my);}
    interface Act {void run() throws Exception;}

    Page(Screen parent,String title) {
        super(Component.literal(title)); this.parent=parent;db=AutoStock.db;wh=db.world==null?null:db.world.depot;
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {show(parent);}
    void show(Screen s) {minecraft.gui.setScreen(s);}
    void safe(Act action) {
        try { warning=""; action.run(); }
        catch (Exception ex) {
            warning=Objects.toString(ex.getMessage(),"操作失败");
            if (!(ex instanceof IllegalArgumentException)) AutoStock.LOG.warn("界面操作失败",ex);
        }
    }
    abstract void build();
    void paint(GuiGraphicsExtractor g,int mx,int my) {}
    int maxHeight() {return 324;}
    int titleWidth() {return w-65;}
    @Override final protected void init() {
        w=Math.min(504,width-10);h=Math.min(maxHeight(),height-10);
        x=(width-w)/2;y=(height-h)/2;b=h-39;
        draws=new ArrayList<>();
        button(w-48,5,42,18,parent==null?"关闭":"返回",this::onClose);
        build();
    }
    void refresh() {rebuildWidgets();}
    String fit(String text,int width) {
        if (font.width(text)<=width) return text;
        int end=text.length(), low=0;
        while (low<end) {
            int mid=(low+end+1)/2;
            if (font.width(text.substring(0,mid)+"…")<=width) low=mid; else end=mid-1;
        }
        if (low>0 && Character.isHighSurrogate(text.charAt(low-1))) low--;
        return text.substring(0,low)+"…";
    }
    void label(int a,int t,String s,int color) {draws.add((g,mx,my)->g.text(font,s,x+a,y+t,color));}
    void label(int a,int t,int width,String s,int color) {
        String shortText=fit(s,width);
        draws.add((g,mx,my)->{
            g.text(font,shortText,x+a,y+t,color);
            if (!shortText.equals(s) && over(mx,my,a,t,width,11)) tip(g,mx,my,s);
        });
    }
    void tile(int a,int t,int wide,int high,int color) {
        draws.add((g,mx,my)->g.fill(x+a,y+t,x+a+wide,y+t+high,color));
    }
    void icon(int a,int t,String id) {
        var stack=Catalog.stack(id);
        draws.add((g,mx,my)->{
            g.item(stack,x+a,y+t);
            if (over(mx,my,a,t,16,16)) tip(g,mx,my,Catalog.label(id),"§7"+id);
        });
    }
    boolean over(int mx,int my,int a,int t,int wide,int high) {
        return mx>=x+a && mx<x+a+wide && my>=y+t && my<y+t+high;
    }
    void tip(GuiGraphicsExtractor g,int mx,int my,String... lines) {
        g.setComponentTooltipForNextFrame(font,Arrays.stream(lines).<Component>map(Component::literal).toList(),mx,my);
    }
    Button button(int a,int t,int wide,int high,String text,Act action) {
        String shortText=fit(text,wide-6);
        Button btn=addRenderableWidget(Button.builder(Component.literal(shortText),v->safe(action))
                .bounds(x+a,y+t,wide,high).build());
        if (!shortText.equals(text)) btn.setTooltip(Tooltip.create(Component.literal(text)));
        return btn;
    }
    Button btn(int a,int t,int wide,String text,Act action) {return button(a,t,wide,19,text,action);}
    EditBox input(int a,int t,int wide,String value,String placeholder,int limit,Consumer<String> listener) {
        EditBox field=addRenderableWidget(new EditBox(font,x+a,y+t,wide,18,Component.literal(placeholder)));
        field.setHint(Component.literal(placeholder));field.setMaxLength(limit);field.setValue(value);
        field.setResponder(listener);return field;
    }
    static int number(String s,boolean zero) {
        try {
            int v=Integer.parseInt(s.strip());
            if (v>0 || zero && v==0) return v;
        } catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException(zero?"请填写非负整数":"请填写正整数");
    }
    static int adjust(int value,int size,int groups,boolean justAdded) {
        long step=(long)groups*size;
        // One is the minimum, even after reopening or reducing an order. A non-stackable
        // still needs a second +stack click to get from one to two.
        boolean replace=value==1 && (step>1 || step==1 && justAdded);
        long result=(replace?0:value)+step;
        if (result>Integer.MAX_VALUE) throw new IllegalArgumentException("数量过大，请拆单");
        return (int)Math.max(1,result);
    }
    void quantity(int a,int t,int width,String id,String value,BooleanSupplier fresh,Consumer<String> change) {
        int stack=Catalog.size(id),step=Math.min(32,(width-50)/4);
        var field=input(a+2*step,t,width-4*step,value,"数量",10,change);
        for (int groups:new int[]{-27,-1,1,27}) {
            int pos=switch (groups) {
                case -27 -> a; case -1 -> a+step;
                case 1 -> a+width-2*step+2; default -> a+width-step+2;
            };
            String unit=Math.abs(groups)==1?"组":"盒";
            String sign=groups<0?"-":"+";
            var control=button(pos,t,step-2,18,sign+unit,()->{
                int current=field.getValue().isBlank()?0:number(field.getValue(),true);
                int next=adjust(current,stack,groups,fresh.getAsBoolean());
                String result=Integer.toString(next);
                if (result.equals(field.getValue())) change.accept(result);
                else field.setValue(result);
            });
            control.setTooltip(Tooltip.create(Component.literal(sign+"1"+unit+" · "+Math.abs(groups)*stack+" 个")));
        }
    }
    int pages() {return Math.max(1,Math.ceilDiv(total,rows));}
    void range(int count,int capacity) {
        total=count;rows=Math.max(1,capacity);page=Math.clamp(page,0,pages()-1);
    }
    void pager(int a,int t) {
        button(a,t,19,18,"‹",()->turn(-1)).active=page>0;
        label(a+22,t+5,44,(page+1)+"/"+pages(),SUB);
        button(a+68,t,19,18,"›",()->turn(1)).active=page<pages()-1;
    }
    void turn(int by) {page=Math.clamp(page+by,0,pages()-1);refresh();}
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        if (dy!=0 && pages()>1) {safe(()->turn(dy>0?-1:1));return true;}
        return super.mouseScrolled(mx,my,dx,dy);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float pt) {
        g.fill(x-2,y-2,x+w+2,y+h+2,0xb0000000);
        g.fill(x,y,x+w,y+h,0xfc101d27);g.outline(x,y,w,h,0xff41606a);
        g.fill(x+1,y+1,x+w-1,y+27,0xff1c3541);
        g.fill(x+1,y+1,x+4,y+27,TEAL);
        g.text(font,fit(title.getString(),titleWidth()),x+10,y+9,WHITE);
        for (var draw:draws) draw.draw(g,mx,my);
        paint(g,mx,my);
        var msg=warning.isEmpty()?hint:warning;
        g.text(font,fit(msg,w-18),x+9,y+h-14,warning.isEmpty()?SUB:RED);
        if (over(mx,my,4,h-17,w-8,16) && font.width(msg)>w-18) tip(g,mx,my,msg);
        super.extractRenderState(g,mx,my,pt);
    }
}
