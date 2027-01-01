package com.yg.autostock;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Local UI preference. The enum name is saved, never the translated label or atlas position. */
enum Theme {
    //                          panel     header    tile      dark      border    text      sub       accent    gold      red
    OCEAN    ("深海棱镜",0, 0x101e29,0x193643,0x1d3340,0x0c1721,0x426572,0xf1fbfa,0xb3cbd2,0x65ead1,0xffd18b,0xff9e92),
    BLOSSOM  ("樱花山谷",1, 0x271c2b,0x482b41,0x3b283a,0x201623,0x78536b,0xfff3f6,0xdec0d2,0xffa7cb,0xffd39a,0xff998c),
    SPRUCE   ("苔影松林",2, 0x15251f,0x293f2b,0x23382c,0x101d19,0x536e49,0xf4f9e9,0xbfd0b3,0xbbe887,0xffd986,0xffa892),
    DUNES    ("暮金沙丘",3, 0x291e1b,0x503125,0x402b23,0x201716,0x805837,0xfff6e5,0xe0c4ac,0xffbc68,0xffe293,0xff9c91),
    AMETHYST ("紫晶洞天",4, 0x1d192e,0x362a54,0x2d2645,0x161327,0x625389,0xf8f5ff,0xc9c2ec,0xc8a6ff,0xffd88d,0xff9ab0),
    AURORA   ("雪原极光",5, 0x101e34,0x203b60,0x1d324f,0x0d172b,0x476b93,0xf1f8ff,0xb4cee6,0x8ad6ff,0xffd898,0xffa9a2);

    static final Theme DEFAULT=OCEAN;
    private static final Identifier ART=Identifier.parse("autostock:textures/gui/landscapes.png");
    final String title;
    private final int row;
    final int panel,header,tile,dark,border,text,sub,accent,gold,red;
    final int button,hover,selected,success,successBg,warningBg,errorBg;

    Theme(String title,int row,int panel,int header,int tile,int dark,int border,int text,int sub,
          int accent,int gold,int red) {
        this.title=title;this.row=row;
        this.panel=opaque(panel);this.header=opaque(header);this.tile=opaque(tile);
        this.dark=opaque(dark);this.border=opaque(border);this.text=opaque(text);
        this.sub=opaque(sub);this.accent=opaque(accent);this.gold=opaque(gold);this.red=opaque(red);
        button=mix(tile,border,26);
        hover=mix(tile,accent,24);
        selected=mix(tile,accent,17);
        success=mix(0x88efae,text,15);
        successBg=mix(panel,0x49b277,28);
        warningBg=mix(panel,0xe89945,27);
        errorBg=mix(panel,0xe95759,27);
    }
    private static int opaque(int rgb) {return 0xff000000|rgb;}
    private static int mix(int a,int b,int percent) {
        int rgb=0;
        for (int shift=0;shift<24;shift+=8)
            rgb|=(((a>>shift&255)*(100-percent)+(b>>shift&255)*percent)/100)<<shift;
        return opaque(rgb);
    }
    static Theme current() {
        var db=AutoStock.db;
        return db==null || db.cfg.theme==null?DEFAULT:db.cfg.theme;
    }
    void landscape(GuiGraphicsExtractor g,int x,int y,int w,int h,boolean banner) {
        // The second column fades into the header colour on both edges.
        g.blit(RenderPipelines.GUI_TEXTURED,ART,x,y,banner?160:0,row*56,w,h,160,banner?26:56,320,336);
    }
}
