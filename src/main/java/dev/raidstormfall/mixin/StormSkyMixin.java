package dev.raidstormfall.mixin;
import dev.raidstormfall.RaidWorldEventClient;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(LevelRenderer.class)
abstract class StormSkyMixin {
    @Inject(method={"renderSky","renderClouds"},at=@At("HEAD"),cancellable=true)
    private void raidstormfall$hideWeatherSky(CallbackInfo call) {
        if(RaidWorldEventClient.hideStormSky()) call.cancel();
    }
}
