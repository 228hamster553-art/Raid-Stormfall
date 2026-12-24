package dev.raidstormfall.mixin;

import dev.raidstormfall.RaidWorldEventClient;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientLevel.class)
abstract class EclipseSkyColorMixin {
    @Inject(method = "getSkyColor", at = @At("RETURN"), cancellable = true)
    private void raidstormfall$dimSky(Vec3 position, float partialTick, CallbackInfoReturnable<Vec3> callback) {
        float eclipse = RaidWorldEventClient.eclipseStrength();
        if (eclipse > 0) callback.setReturnValue(callback.getReturnValue().scale(1 - .69F * eclipse));
    }
}
