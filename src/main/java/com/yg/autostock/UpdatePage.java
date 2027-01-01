package com.yg.autostock;

import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class UpdatePage extends Page {
    private Updates.Result displayed;

    UpdatePage(Screen parent) {super(parent,"AutoStock  /  版本与更新");}

    @Override int maxHeight() {return 199;}

    @Override public void tick() {
        if (displayed!=Updates.result()) refresh();
    }

    private void toggleStartup() {
        boolean previous=db.cfg.autoUpdateCheck;
        db.cfg.autoUpdateCheck=!previous;
        try {db.settings();}
        catch (RuntimeException ex) {
            db.cfg.autoUpdateCheck=previous;
            throw ex;
        }
        refresh();
    }

    @Override void build() {
        displayed=Updates.result();
        var release=displayed.release();
        label(12,35,w-24,"当前版本  "+Updates.installedVersion()+"    Minecraft "+
                net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("minecraft").orElseThrow()
                        .getMetadata().getVersion().getFriendlyString(),theme.text);
        hint=displayed.message();
        range(release==null?2:3,(b-52)/24);
        int half=(w-20)/2;
        for (int row=page*rows;row<Math.min(total,(page+1)*rows);row++) {
            int top=52+row%rows*24;
            switch (row) {
                case 0 -> {
                    label(12,top+5,w-104,"启动时检查更新",theme.text);
                    var toggle=btn(w-88,top,80,db.cfg.autoUpdateCheck?"§a已开启":"已关闭",this::toggleStartup);
                    toggle.setTooltip(Tooltip.create(Component.literal(
                            "下次启动时检查一次。找到兼容新版后，进入世界会收到提示。")));
                }
                case 1 -> {
                    btn(8,top,half,"检查更新",()->{
                        Updates.check(minecraft,false);
                        refresh();
                    }).active=displayed.status()!=Updates.Status.CHECKING;
                    btn(12+half,top,half,"打开 GitHub 仓库",
                            ()->ConfirmLinkScreen.confirmLinkNow(this,Updates.REPOSITORY));
                }
                case 2 -> {
                    btn(8,top,half,"查看更新说明",()->{
                        String notes=release.notes().isBlank()?"这次发布没有填写更新说明。":release.notes();
                        if (notes.length()>12_000) notes=notes.substring(0,12_000)+"\n\n…请到发布页查看全文。";
                        show(new Readout(this,"AutoStock "+release.version()+"  /  更新说明",notes));
                    });
                    btn(12+half,top,half,"打开发布页",
                            ()->ConfirmLinkScreen.confirmLinkNow(this,release.page()));
                }
            }
        }
        if (pages()>1) pager(8,b);
    }
}
