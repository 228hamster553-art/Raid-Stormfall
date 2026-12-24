package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
final class LockerVisuals {
    private static final List<ModelResourceLocation> DOORS=java.util.stream.IntStream.range(0,DeathLocker.FINISHES)
            .mapToObj(index->ModelResourceLocation.standalone(
                    ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"block/field_locker_"+index+"_door"))).toList();
    private static final List<ModelResourceLocation> HOUSINGS=java.util.stream.IntStream.range(0,DeathLocker.FINISHES)
            .mapToObj(index->ModelResourceLocation.standalone(
                    ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"block/field_locker_"+index))).toList();
    private static final WeakHashMap<DeathLocker.Box,Motion> MOTION=new WeakHashMap<>();

    private record Motion(float position,long time){
        Motion follow(float target,long now){
            float fraction=1-(float)Math.exp(-Math.max(0,now-time)/48d);
            float next=position+(target-position)*fraction;
            if(Math.abs(target-next)<.001f)next=target;
            return new Motion(next,now);
        }
    }

    private LockerVisuals(){}

    @SubscribeEvent static void models(ModelEvent.RegisterAdditional event){
        for(var model:DOORS)event.register(model);
        for(var model:HOUSINGS)event.register(model);
    }

    @SubscribeEvent static void blockEntityRenderers(EntityRenderersEvent.RegisterRenderers event){
        event.registerBlockEntityRenderer(DeathLocker.ENTITY.get(),context->LockerVisuals::render);
    }

    private static void render(DeathLocker.Box root,float partial,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        for(var box:root.cabinets())renderCabinet(box,pose,buffers,overlay);
    }

    private static void renderCabinet(DeathLocker.Box box,PoseStack pose,MultiBufferSource buffers,int overlay){
        var client=Minecraft.getInstance();
        var state=box.root.getBlockState();
        var facing=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        long now=Util.getMillis();
        float target=EnergyStorageClient.lockerTarget(box);
        var previous=MOTION.get(box);
        var motion=previous==null?new Motion(target,now):previous.follow(target,now);
        MOTION.put(box,motion);
        float angle=DeathLocker.angle(motion.position());
        int frontLight=LevelRenderer.getLightColor(box.getLevel(),box.getBlockPos().relative(facing));
        var model=client.getModelManager().getModel(DOORS.get(box.skin()));
        var housing=client.getModelManager().getModel(HOUSINGS.get(box.skin()));
        pose.pushPose();
        pose.translate(.5,0,.5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.getOpposite().toYRot()));
        pose.translate(-.5+box.offsetX()/16d,box.offsetY()/16d,-.5);
        client.getBlockRenderer().getModelRenderer().renderModel(pose.last(),buffers.getBuffer(RenderType.cutout()),
                state,housing,1,1,1,frontLight,overlay);
        pose.pushPose();
        pose.translate(DeathLocker.hingeX(),0,DeathLocker.hingeZ());
        pose.mulPose(Axis.YP.rotationDegrees(angle));
        pose.translate(-DeathLocker.hingeX(),0,-DeathLocker.hingeZ());
        client.getBlockRenderer().getModelRenderer().renderModel(pose.last(),buffers.getBuffer(RenderType.cutout()),
                state,model,1,1,1,frontLight,overlay);
        pose.popPose();
        var item=box.contents.getItem(0);
        if(!item.isEmpty()){
            pose.translate(.5,.205,.70);
            pose.scale(.33f,.33f,.33f);
            client.getItemRenderer().renderStatic(item,ItemDisplayContext.FIXED,frontLight,OverlayTexture.NO_OVERLAY,
                    pose,buffers,box.getLevel(),box.getBlockPos().hashCode());
        }
        pose.popPose();
    }
}
