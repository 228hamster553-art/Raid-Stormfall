package dev.raidstormfall.mixin;
import dev.raidstormfall.CraftQueue;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(AbstractContainerMenu.class)
abstract class CraftingClick {
    @Inject(method="clicked",at=@At("HEAD"),cancellable=true)
    private void raidstormfall$queue(int slot,int button,ClickType type,Player player,CallbackInfo call) {
        if(CraftQueue.resultClick((AbstractContainerMenu)(Object)this,slot,type,player))call.cancel();
    }
}
