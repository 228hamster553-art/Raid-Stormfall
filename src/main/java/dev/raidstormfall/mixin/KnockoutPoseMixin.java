package dev.raidstormfall.mixin;

import dev.raidstormfall.Knockout;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class KnockoutPoseMixin {
    @Inject(method="updatePlayerPose",at=@At("HEAD"),cancellable=true)
    private void raidstormfall$crawl(CallbackInfo callback){
        var player=(Player)(Object)this;
        if(!Knockout.crawling(player))return;
        player.setPose(Pose.SWIMMING);
        callback.cancel();
    }
}
