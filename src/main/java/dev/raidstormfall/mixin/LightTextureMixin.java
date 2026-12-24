package dev.raidstormfall.mixin;

import dev.raidstormfall.RaidWorldEventClient;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(LightTexture.class)
abstract class LightTextureMixin {
    @ModifyArgs(method = "updateLightTexture",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/NativeImage;setPixelRGBA(III)V"))
    private void raidstormfall$dimEclipse(Args args) {
        float eclipse = RaidWorldEventClient.eclipseStrength();
        if (eclipse <= 0) return;
        int blockLight = args.get(0);
        int skyLight = args.get(1);
        if (blockLight == 15 && skyLight == 15) return;
        int packed = args.get(2);
        // Preserve the local contribution from torches and other strong block lights.
        float factor = 1 - eclipse * (.62F - .43F * blockLight / 15F);
        int red = Math.round((packed & 255) * factor);
        int green = Math.round((packed >>> 8 & 255) * factor);
        int blue = Math.round((packed >>> 16 & 255) * factor);
        args.set(2, (packed & 0xFF000000) | blue << 16 | green << 8 | red);
    }
}
