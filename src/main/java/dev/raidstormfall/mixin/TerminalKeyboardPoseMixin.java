package dev.raidstormfall.mixin;

import dev.raidstormfall.TerminalKeyboardPose;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerModel.class)
abstract class TerminalKeyboardPoseMixin {
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("TAIL"))
    private void raidstormfall$animateKeyboard(LivingEntity entity,float stride,float amount,float age,
                                             float yaw,float pitch,CallbackInfo callback){
        TerminalKeyboardPose.apply((PlayerModel<?>)(Object)this,entity,age);
    }
}
