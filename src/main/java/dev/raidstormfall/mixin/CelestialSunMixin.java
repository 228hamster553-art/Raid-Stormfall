package dev.raidstormfall.mixin;

import dev.raidstormfall.CelestialEclipse;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Pseudo
@Mixin(targets = "fishcute.celestial.VRenderSystem", remap = false)
abstract class CelestialSunMixin {
    @ModifyArg(method = "setShaderTexture(ILfishcute/celestialmain/api/minecraft/wrappers/IResourceLocationWrapper;)V",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/systems/RenderSystem;setShaderTexture(ILnet/minecraft/resources/ResourceLocation;)V",
                    remap = false), index = 1, require = 0, remap = false)
    private ResourceLocation raidstormfall$eclipse(ResourceLocation texture) {
        return CelestialEclipse.texture(texture);
    }
}
