package dev.raidstormfall.mixin;

import dev.raidstormfall.VbotVisuals;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class VbotCameraMixin {
    @Shadow public abstract Vec3 getPosition();
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw,float pitch);
    @Shadow public abstract float getYRot();
    @Shadow public abstract float getXRot();

    @Inject(method="setup",at=@At("TAIL"))
    private void raidstormfall$moveTowardKeyboard(BlockGetter level,Entity entity,boolean detached,boolean mirrored,float partial,
                                                CallbackInfo info){
        if(detached)return;
        var point=VbotVisuals.camera(getPosition(),getYRot(),getXRot());
        if(point!=null){
            setPosition(point.pos());
            setRotation(point.yaw(),point.pitch());
        }
    }
}
