package com.yg.autostock.mixin;

import com.yg.autostock.AutoStock;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(Minecraft.class)
abstract class InteractionMixin {
    @Inject(method="startUseItem",at=@At("HEAD"),cancellable=true)
    private void autostock$use(CallbackInfo ci) { if (AutoStock.select(false)) ci.cancel(); }
    @Inject(method="startAttack",at=@At("HEAD"),cancellable=true)
    private void autostock$attack(CallbackInfoReturnable<Boolean> cir) {
        if (AutoStock.select(true)) cir.setReturnValue(false);
    }
    @Inject(method="continueAttack",at=@At("HEAD"),cancellable=true)
    private void autostock$hold(boolean held,CallbackInfo ci) {
        if (AutoStock.recoveringBox() || held && AutoStock.blockAttack()) ci.cancel();
    }
}
