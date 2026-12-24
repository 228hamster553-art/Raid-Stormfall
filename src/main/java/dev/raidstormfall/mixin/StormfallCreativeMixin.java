package dev.raidstormfall.mixin;

import dev.raidstormfall.StormfallCreative;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CreativeModeInventoryScreen.class)
abstract class StormfallCreativeMixin {
    @Inject(method="slotClicked",at=@At("HEAD"),cancellable=true)
    private void stormfall$blockDecorativeItems(Slot slot,int slotId,int mouseButton,ClickType type,CallbackInfo callback){
        if(slot!=null&&StormfallCreative.decorative(slot.getItem()))callback.cancel();
    }

    @Inject(method="getTooltipFromContainerItem",at=@At("HEAD"),cancellable=true)
    private void stormfall$hideDecorativeTooltip(net.minecraft.world.item.ItemStack stack,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<java.util.List<net.minecraft.network.chat.Component>> callback){
        if(StormfallCreative.decorative(stack))callback.setReturnValue(java.util.List.of());
    }

    @Inject(method="renderLabels",at=@At("TAIL"))
    private void stormfall$drawSections(GuiGraphics graphics,int mouseX,int mouseY,CallbackInfo callback){
        var screen=(AbstractContainerScreen<?>)(Object)this;
        var font=Minecraft.getInstance().font;
        for(var slot:screen.getMenu().slots){
            var stack=slot.getItem();
            if(!StormfallCreative.decorative(stack))continue;
            graphics.pose().pushPose();
            graphics.pose().translate(0,0,180);
            if(StormfallCreative.header(stack)){
                int x=slot.x-1,y=slot.y-1,w=162,h=18;
                int color=StormfallCreative.color(stack);
                graphics.fillGradient(x,y,x+w,y+h,color,0xFF352316);
                graphics.fill(x,y,x+w,y+1,0xFFDCC199);
                graphics.fill(x,y+h-1,x+w,y+h,0xFF3A281B);
                for(int i=1;i<=5;i++)
                    graphics.fill(x+w-4-i*5,y+4,x+w-2-i*5,y+h-4,0x44D9B480);
                graphics.drawString(font,StormfallCreative.label(stack),x+6,y+5,0xFFFFF0D5,false);
            }
            graphics.pose().popPose();
        }
    }
}

@Mixin(AbstractContainerScreen.class)
abstract class StormfallCreativeSlotMixin {
    @Inject(method="renderSlot",at=@At("HEAD"),cancellable=true)
    private void stormfall$hideDecorativeItems(GuiGraphics graphics,Slot slot,CallbackInfo callback){
        if((Object)this instanceof CreativeModeInventoryScreen&&StormfallCreative.decorative(slot.getItem()))callback.cancel();
    }
}
