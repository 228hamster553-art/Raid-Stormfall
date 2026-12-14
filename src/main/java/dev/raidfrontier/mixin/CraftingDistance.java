package dev.raidfrontier.mixin;
import dev.raidfrontier.CraftQueue;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.CraftingMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(CraftingMenu.class)
abstract class CraftingDistance {
    @Inject(method="stillValid",at=@At("HEAD"),cancellable=true)
    private void raidfrontier$distance(Player player,CallbackInfoReturnable<Boolean> call) {
        call.setReturnValue(((CraftingAccess)this).raidfrontier$access()
                .evaluate((level,pos)->CraftQueue.benchValid(level,pos,player),true));
    }
}
