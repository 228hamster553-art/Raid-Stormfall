package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid=RaidStormfall.ID,bus=EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class DepartureZoneRenderer implements BlockEntityRenderer<Vant.Machine> {
    private final VbotVisuals.Display display=new VbotVisuals.Display();
    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event){
        event.registerBlockEntityRenderer(Vant.ENTITY.get(),context->new DepartureZoneRenderer());
    }

    @Override public boolean shouldRenderOffScreen(Vant.Machine terminal){return true;}

    @Override public AABB getRenderBoundingBox(Vant.Machine terminal){
        var block = new AABB(terminal.getBlockPos());
        return terminal.showDepartureZone() ? block.minmax(terminal.departureArea()) : block;
    }

    @Override public void render(Vant.Machine terminal,float partial,PoseStack pose,
                                 MultiBufferSource buffers,int light,int overlay){
        display.render(terminal,pose,buffers);
        if(!terminal.showDepartureZone())return;
        var pos=terminal.getBlockPos();
        var box=terminal.departureArea().move(-pos.getX(),-pos.getY(),-pos.getZ()).deflate(.009);
        LevelRenderer.renderLineBox(pose,buffers.getBuffer(RenderType.lines()),box,1f,.72f,.33f,.92f);
    }
}
