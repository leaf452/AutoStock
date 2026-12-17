package com.yg.autostock.mixin;

import com.yg.autostock.AutoStock;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.*;
import net.minecraft.world.InteractionResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Reject stray pathing clicks, including a break action started by a previous path. */
@Mixin(MultiPlayerGameMode.class)
abstract class MovementMixin {
    @Inject(method={"startDestroyBlock","continueDestroyBlock"},at=@At("HEAD"),cancellable=true)
    private void autostock$break(BlockPos pos,Direction face,CallbackInfoReturnable<Boolean> result) {
        if (AutoStock.protectedTask() && !AutoStock.borrowedBox(pos)) result.setReturnValue(false);
    }
    @Inject(method={"useItemOn","useItem"},at=@At("HEAD"),cancellable=true)
    private void autostock$use(CallbackInfoReturnable<InteractionResult> result) {
        if (AutoStock.travelling()) result.setReturnValue(InteractionResult.FAIL);
    }
}
