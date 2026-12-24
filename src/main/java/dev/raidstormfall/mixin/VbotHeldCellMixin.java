package dev.raidstormfall.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.raidstormfall.VbotVisuals;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandLayer.class)
abstract class VbotHeldCellMixin {
    @Inject(method="renderArmWithItem",at=@At("HEAD"),cancellable=true)
    private void raidstormfall$hideCellInFittingHand(LivingEntity entity,ItemStack stack,ItemDisplayContext display,
                                                    HumanoidArm arm,PoseStack pose,MultiBufferSource buffers,
                                                    int light,CallbackInfo callback){
        if(VbotVisuals.hideHeldCell(entity,stack,arm))callback.cancel();
    }
}
