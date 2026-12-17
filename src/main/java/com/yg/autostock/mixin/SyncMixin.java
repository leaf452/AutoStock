package com.yg.autostock.mixin;

import com.yg.autostock.AutoStock;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class SyncMixin {
    @Inject(method="handleContainerContent",at=@At("TAIL"))
    private void autostock$contents(ClientboundContainerSetContentPacket p,CallbackInfo ci) {
        AutoStock.sync(p.containerId());
    }
    @Inject(method="handleContainerSetSlot",at=@At("TAIL"))
    private void autostock$slot(ClientboundContainerSetSlotPacket p,CallbackInfo ci) {
        AutoStock.changed(p.getContainerId(),p.getSlot());
    }
    @Inject(method="handleTakeItemEntity",at=@At("HEAD"))
    private void autostock$taken(ClientboundTakeItemEntityPacket p,CallbackInfo ci) {
        AutoStock.pickup(p.getItemId(),p.getPlayerId(),p.getAmount());
    }
}
