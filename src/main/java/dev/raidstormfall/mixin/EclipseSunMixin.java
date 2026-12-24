package dev.raidstormfall.mixin;

import dev.raidstormfall.RaidWorldEventClient;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(LevelRenderer.class)
abstract class EclipseSunMixin {
    @ModifyArg(method = "renderSky",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;setShaderTexture(ILnet/minecraft/resources/ResourceLocation;)V", ordinal = 0),
            index = 1, require = 0)
    private ResourceLocation raidstormfall$eclipseSun(ResourceLocation texture) {
        return RaidWorldEventClient.sunTexture(texture);
    }
}
