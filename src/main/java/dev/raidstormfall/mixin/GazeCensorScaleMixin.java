package dev.raidstormfall.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.raidstormfall.PlayerCensorLayer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
abstract class GazeCensorScaleMixin {
    @Inject(method = "scale(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;F)V",
            at = @At("RETURN"))
    private void raidstormfall$scaleGazeModel(AbstractClientPlayer player, PoseStack poses, float partialTick, CallbackInfo callback) {
        if (PlayerCensorLayer.usesGaze(player)) poses.scale(.88F, .88F, .88F);
    }
}
