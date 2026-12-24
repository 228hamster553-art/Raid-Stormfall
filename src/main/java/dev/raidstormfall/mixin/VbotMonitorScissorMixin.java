package dev.raidstormfall.mixin;

import dev.raidstormfall.VbotMonitorCapture;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(GuiGraphics.class)
abstract class VbotMonitorScissorMixin {
    @ModifyArgs(method="applyScissor",at=@At(value="INVOKE",
            target="Lcom/mojang/blaze3d/systems/RenderSystem;enableScissor(IIII)V"))
    private void raidstormfall$scaleMonitorClip(Args args){
        double x=VbotMonitorCapture.scissorScale(true);
        double y=VbotMonitorCapture.scissorScale(false);
        if(x==1&&y==1)return;
        int left=args.get(0), bottom=args.get(1), width=args.get(2), height=args.get(3);
        int scaledLeft=(int)Math.round(left*x), scaledBottom=(int)Math.round(bottom*y);
        args.set(0,scaledLeft);
        args.set(1,scaledBottom);
        args.set(2,(int)Math.round((left+width)*x)-scaledLeft);
        args.set(3,(int)Math.round((bottom+height)*y)-scaledBottom);
    }
}
