package com.yg.autostock;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import java.util.function.IntConsumer;

/** Row-based scroll range shared by the item shelf and file list. */
final class Scroller {
    int offset, visible, max;
    int x,y,h,thumb,grab=-1;
    void layout(int x,int y,int h,int rows,int visible) {
        this.x=x; this.y=y; this.h=h;
        this.visible=Math.max(1,visible);
        max=Math.max(0,rows-this.visible);
        thumb=max==0?h:Math.max(14,h*this.visible/rows);
        offset=Math.clamp(offset,0,max);
    }
    int top() {return y+(max==0?0:(int)Math.round((h-thumb)*offset/(double)max));}
    boolean wheel(double dy) {
        if (dy==0 || max==0) return false;
        offset=Math.clamp(offset-(int)Math.signum(dy),0,max);return true;
    }
    boolean click(MouseButtonEvent e) {
        if (max==0 || e.button()!=InputConstants.MOUSE_BUTTON_LEFT ||
                e.x()<x-2 || e.x()>=x+9 || e.y()<y || e.y()>=y+h) return false;
        grab=e.y()>=top() && e.y()<top()+thumb ? (int)e.y()-top() : thumb/2;
        return drag(e);
    }
    boolean drag(MouseButtonEvent e) {
        if (grab<0 || max==0) return false;
        offset=Math.clamp((int)Math.round((e.y()-y-grab)*max/Math.max(1,h-thumb)),0,max);
        return true;
    }
    boolean release() {
        if (grab<0) return false;
        grab=-1;return true;
    }
    void paint(GuiGraphicsExtractor g) {
        g.fill(x,y,x+7,y+h,0xff121518);
        int start=top();
        g.fill(x+1,start,x+7,start+thumb,max==0?0xff465158:0xffaab4b8);
        if (max>0) {
            g.fill(x+1,start,x+6,start+thumb-1,grab<0?0xffe6e6e6:Page.TEAL);
            for (int i=-2;i<=2;i+=2) g.fill(x+2,start+thumb/2+i,x+5,start+thumb/2+i+1,0xff75828a);
        }
    }
}
