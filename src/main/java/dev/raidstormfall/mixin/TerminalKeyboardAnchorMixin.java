package dev.raidstormfall.mixin;

import dev.raidstormfall.TerminalKeyboard;
import dev.raidstormfall.TerminalKeyboardPose;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class TerminalKeyboardAnchorMixin {
    @Inject(method="isPushable",at=@At("HEAD"),cancellable=true)
    private void raidstormfall$preventKeyboardPush(CallbackInfoReturnable<Boolean> callback){
        if(raidstormfall$atKeyboard())callback.setReturnValue(false);
    }

    @Inject(method="knockback",at=@At("HEAD"),cancellable=true)
    private void raidstormfall$preventKeyboardKnockback(double force,double x,double z,CallbackInfo callback){
        if(raidstormfall$atKeyboard())callback.cancel();
    }

    private boolean raidstormfall$atKeyboard(){
        var entity=(LivingEntity)(Object)this;
        if(entity instanceof ServerPlayer player)return TerminalKeyboard.anchored(player);
        return entity.level().isClientSide&&entity instanceof Player player&&TerminalKeyboardPose.anchored(player);
    }
}
