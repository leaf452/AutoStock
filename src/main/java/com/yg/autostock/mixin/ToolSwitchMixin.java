package com.yg.autostock.mixin;

import com.yg.autostock.AutoStock;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep our reserved hand empty for this one borrowed box. No Tweakeroo dependency. */
@Pseudo
@Mixin(targets="fi.dy.masa.tweakeroo.util.InventoryUtils",remap=false)
abstract class ToolSwitchMixin {
    @Inject(method="trySwitchToEffectiveTool(Lnet/minecraft/core/BlockPos;)V",at=@At("HEAD"),cancellable=true,require=0,remap=false)
    private static void autostock$keepEmptyHand(BlockPos pos,CallbackInfo ci) {
        if (AutoStock.borrowedBox(pos)) ci.cancel();
    }
}
