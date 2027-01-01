package com.yg.autostock;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** All six previews work on the title screen, before any item registry is available. */
final class ThemePage extends Page {
    ThemePage(Screen parent) {super(parent,"AutoStock  /  界面风格");}
    @Override int maxHeight() {return 246;}
    @Override void build() {
        label(11,38,w-94,"当前风格  ·  "+theme.title,theme.accent);
        btn(w-77,32,68,"恢复默认",()->choose(Theme.DEFAULT)).active=theme!=Theme.DEFAULT;
        int gap=6,top=56,inner=w-18;
        int high=(h-top-23-gap)/2;
        var all=Theme.values();
        for (int i=0;i<all.length;i++) {
            int col=i%3;
            int left=col*(inner+gap)/3;
            int right=(col+1)*(inner+gap)/3-gap;
            addRenderableWidget(new Card(x+9+left,y+top+i/3*(high+gap),right-left,high,all[i]));
        }
        hint="点击风景切换并保存  ·  导入仓库设置时保留本机风格";
    }
    private void choose(Theme next) {
        if (next==theme) return;
        db.cfg.theme=next;
        try {db.settings();}
        catch (RuntimeException ex) {db.cfg.theme=theme;throw ex;}
        refresh();
    }
    private final class Card extends Button {
        private final Theme sample;
        Card(int x,int y,int w,int h,Theme sample) {
            super(x,y,w,h,Component.literal(sample.title),v->ThemePage.this.safe(()->choose(sample)),DEFAULT_NARRATION);
            this.sample=sample;
            active=sample!=theme;
        }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float pt) {
            int x=getX(),y=getY(),w=getWidth(),h=getHeight();
            boolean hot=isHoveredOrFocused(),chosen=sample==theme;
            int footer=Math.min(24,Math.max(17,h/3));
            g.fill(x,y,x+w,y+h,hot?sample.selected:sample.tile);
            sample.landscape(g,x+2,y+2,w-4,h-footer-2,false);
            g.outline(x,y,w,h,chosen || hot?sample.accent:sample.border);
            if (chosen) {
                g.outline(x+1,y+1,w-2,h-2,sample.accent);
                g.fill(x+w-19,y+5,x+w-5,y+18,sample.dark);
                g.outline(x+w-19,y+5,14,13,sample.accent);
                for (int i=0;i<3;i++) g.fill(x+w-16+i,y+10+i,x+w-14+i,y+12+i,sample.accent);
                for (int i=0;i<5;i++) g.fill(x+w-14+i,y+12-i,x+w-12+i,y+14-i,sample.accent);
            }
            int mid=y+h-footer/2;
            g.text(font,sample.title,x+8,mid-4,chosen || hot?sample.accent:sample.text);
            int size=w>=120?8:6;
            int left=x+w-8-4*(size+1);
            if (left>=x+12+font.width(sample.title)) {
                for (int color:new int[]{sample.dark,sample.border,sample.accent,sample.gold}) {
                    g.fill(left,mid-size/2,left+size,mid+size/2,color);
                    left+=size+1;
                }
            }
        }
    }
}
