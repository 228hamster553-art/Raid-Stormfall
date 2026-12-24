package dev.raidstormfall;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.SequencedMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
final class FloppyVisuals {
    private static final SequencedMap<String,ResourceLocation> LABELS=new LinkedHashMap<>(64,.75f,true);
    private static BlockEntityWithoutLevelRenderer renderer;

    private FloppyVisuals(){}

    private static ModelResourceLocation model(DyeColor color){
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"item/floppy/"+color.getName()));
    }

    @SubscribeEvent static void models(ModelEvent.RegisterAdditional event){
        for(var color:DyeColor.values())event.register(model(color));
    }

    @SubscribeEvent static void extensions(RegisterClientExtensionsEvent event){
        event.registerItem(new IClientItemExtensions(){
            @Override public boolean applyForgeHandTransform(PoseStack pose,net.minecraft.client.player.LocalPlayer player,
                    net.minecraft.world.entity.HumanoidArm arm,ItemStack stack,float partial,float equipped,float swing){
                int side=arm==net.minecraft.world.entity.HumanoidArm.RIGHT?1:-1;
                pose.translate(side*.41,-.245-equipped*.05,-.86);
                pose.mulPose(Axis.ZP.rotationDegrees(side*2*(float)Math.sin(swing*Math.PI)));
                return true;
            }

            @Override public BlockEntityWithoutLevelRenderer getCustomRenderer(){
                if(renderer==null)renderer=new Renderer(Minecraft.getInstance());
                return renderer;
            }
        },Vant.DATA.get(),Vant.CREDIT.get(),BunkerEconomy.DISK.get());
    }

    @SubscribeEvent static void placed(EntityRenderersEvent.RegisterRenderers event){
        event.registerBlockEntityRenderer(FloppySurface.ENTITY.get(),context->(unit,partial,pose,buffers,light,overlay)->{
            for(var disk:unit.disks()){
                pose.pushPose();
                var center=disk.fromPlane(disk.x(),disk.centerY(),disk.z());
                pose.translate(center.x,center.y,center.z);
                pose.mulPose(disk.face().getRotation());
                pose.mulPose(Axis.YP.rotationDegrees(-disk.yaw()));
                pose.mulPose(Axis.XP.rotationDegrees(-90));
                Minecraft.getInstance().getItemRenderer().renderStatic(disk.item(),ItemDisplayContext.NONE,
                        light,overlay,pose,buffers,unit.getLevel(),0);
                pose.popPose();
            }
        });
    }

    private static final class Renderer extends BlockEntityWithoutLevelRenderer {
        private Renderer(Minecraft client){super(client.getBlockEntityRenderDispatcher(),client.getEntityModels());}

        @Override public void renderByItem(ItemStack stack,ItemDisplayContext context,PoseStack pose,
                                           MultiBufferSource buffers,int light,int overlay){
            var client=Minecraft.getInstance();
            var model=client.getModelManager().getModel(model(FloppyItem.color(stack)));
            boolean left=context==ItemDisplayContext.FIRST_PERSON_LEFT_HAND||context==ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            pose.pushPose();
            // The outer item renderer already moved the origin into model coordinates.
            pose.translate(.5,.5,.5);
            client.getItemRenderer().render(stack,context,left,pose,buffers,light,overlay,model);
            var pixels=FloppyItem.ink(stack);
            if(!FloppyItem.blank(pixels)){
                model.getTransforms().getTransform(context).apply(left,pose);
                pose.translate(-.5,-.5,-.5);
                var consumer=buffers.getBuffer(RenderType.entityCutoutNoCull(texture(client,pixels)));
                // South face of the exported Label element, with a small depth offset.
                float leftX=6/16f,rightX=10/16f,bottom=5/16f,top=7/16f,z=8.54f/16;
                vertex(consumer,pose,leftX,bottom,z,0,1,light,overlay);
                vertex(consumer,pose,rightX,bottom,z,1,1,light,overlay);
                vertex(consumer,pose,rightX,top,z,1,0,light,overlay);
                vertex(consumer,pose,leftX,top,z,0,0,light,overlay);
            }
            pose.popPose();
        }
    }

    private static void vertex(VertexConsumer consumer,PoseStack pose,float x,float y,float z,float u,float v,int light,int overlay){
        consumer.addVertex(pose.last(),x,y,z).setColor(255,255,255,255).setUv(u,v)
                .setOverlay(overlay).setLight(light).setNormal(pose.last(),0,0,1);
    }

    private static ResourceLocation texture(Minecraft client,byte[] pixels){
        String key=Base64.getEncoder().encodeToString(pixels);
        var existing=LABELS.get(key);
        if(existing!=null)return existing;
        var pixelsImage=new NativeImage(FloppyItem.WIDTH,FloppyItem.HEIGHT,true);
        for(int y=0;y<FloppyItem.HEIGHT;y++)for(int x=0;x<FloppyItem.WIDTH;x++){
            if(FloppyItem.marked(pixels,x,y))pixelsImage.setPixelRGBA(x,y,0xFF000000);
        }
        var textures=client.getTextureManager();
        var id=textures.register("stormfall_floppy_label",new DynamicTexture(pixelsImage));
        LABELS.put(key,id);
        if(LABELS.size()>96)textures.release(LABELS.pollFirstEntry().getValue());
        return id;
    }
}
