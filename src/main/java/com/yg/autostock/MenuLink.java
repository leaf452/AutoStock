package com.yg.autostock;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Loaded only when Mod Menu asks for its optional entry point. */
public final class MenuLink implements ModMenuApi {
    @Override public ConfigScreenFactory<Screen> getModConfigScreenFactory() {
        return parent->{
            var mc=Minecraft.getInstance();
            try {
                if (AutoStock.db==null) AutoStock.db=Data.open();
                if (mc.level!=null && (!AutoStock.boundTo(mc.level) || mc.player==null))
                    throw new IllegalStateException("仓库未就绪，请进入世界后再试");
                if (mc.level==null) return new SettingsPage(parent);
                AutoStock.ensureCatalog();
                if (AutoStock.active() && !AutoStock.task.paused) AutoStock.task.pause("打开主界面");
                return new Dashboard(parent);
            } catch (RuntimeException ex) {
                AutoStock.LOG.error("打开自动备货失败",ex);
                return new AlertScreen(()->mc.gui.setScreen(parent),Component.literal("无法打开自动备货"),
                        Component.literal(String.valueOf(ex.getMessage())));
            }
        };
    }
}
