package dev.raidstormfall.mixin;

import dev.raidstormfall.HudNoticeClient;
import net.minecraft.client.gui.Gui;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
abstract class OverlayHudMixin {
    @Inject(method="setOverlayMessage",at=@At("HEAD"),cancellable=true)
    private void raidstormfall$stackOverlay(Component text,boolean animate,CallbackInfo callback) {
        HudNoticeClient.post(text);
        callback.cancel();
    }
}
