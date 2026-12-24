package dev.raidstormfall.mixin;

import dev.raidstormfall.MedicalClient;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(MouseHandler.class)
abstract class NeuropathyMouseMixin {
    @Unique private double stormfall$yaw;
    @Unique private double stormfall$pitch;

    @ModifyArgs(method="turnPlayer", at=@At(value="INVOKE",
            target="Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void stormfall$interfereWithMouse(Args args) {
        double yaw=MedicalClient.mouseInterference(0);
        double pitch=MedicalClient.mouseInterference(2.4)*.68;
        args.set(0,(double)args.get(0)+yaw-stormfall$yaw);
        args.set(1,(double)args.get(1)+pitch-stormfall$pitch);
        stormfall$yaw=yaw;
        stormfall$pitch=pitch;
    }
}
