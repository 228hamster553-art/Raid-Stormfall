package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
final class AuxiliaryDisplayClient implements BlockEntityRenderer<AuxiliaryDisplay.Unit> {
    private static final ResourceLocation PIXEL=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"textures/block/vbot/pixel.png");
    private static final int WIDTH=72,HEIGHT=54;

    @SubscribeEvent static void register(EntityRenderersEvent.RegisterRenderers event){
        event.registerBlockEntityRenderer(AuxiliaryDisplay.ENTITY.get(),context->new AuxiliaryDisplayClient());
    }

    @Override public void render(AuxiliaryDisplay.Unit screen,float partial,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        pose.pushPose();
        pose.translate(.5,0,.5);
        var facing=screen.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.getOpposite().toYRot()));
        pose.translate(-.5,0,-.5);
        pose.translate(11/16d,9/16d,14.894/16);
        float pixel=4/16f/WIDTH;
        pose.scale(-pixel,-pixel,pixel);
        var matrix=pose.last().pose();
        var vertices=buffers.getBuffer(RenderType.entityCutoutNoCull(PIXEL));
        rectangle(vertices,matrix,0,0,WIDTH,HEIGHT,0,screen.powered()?0xff23170f:0xff080909);
        if(screen.powered()){
            for(int y=2;y<HEIGHT;y+=3)rectangle(vertices,matrix,1,y,WIDTH-1,y+1,-.04f,0xff291b12);
            rectangle(vertices,matrix,1,1,WIDTH-1,2,-.08f,0xffa9713d);
            var stats=screen.stats();
            float charge=stats.charge();
            rectangle(vertices,matrix,6,23,WIDTH-6,29,-.08f,0xff87592f);
            rectangle(vertices,matrix,7,24,WIDTH-7,28,-.12f,0xff130d08);
            int filled=Math.round((WIDTH-14)*charge);
            if(filled>0){
                rectangle(vertices,matrix,7,24,7+filled,28,-.16f,0xffd48b43);
                rectangle(vertices,matrix,7,24,7+filled,25,-.2f,0xffffcd83);
            }
            pose.translate(0,0,-.24);
            var font=Minecraft.getInstance().font;
            line(font,pose,buffers,Component.translatable("raidstormfall.monitor.energy"),4,0xffffbd72);
            line(font,pose,buffers,Component.translatable("raidstormfall.monitor.percent",Math.round(charge*100)),13,0xffffdda1);
            line(font,pose,buffers,Component.translatable("raidstormfall.monitor.modules"),32,0xffffbd72);
            line(font,pose,buffers,Component.literal(Integer.toString(stats.modules())),42,0xffffdda1);
        }
        pose.popPose();
    }

    private static void line(Font font,PoseStack pose,MultiBufferSource buffers,Component text,float y,int color){
        font.drawInBatch(text,(WIDTH-font.width(text))/2f,y,color,false,pose.last().pose(),buffers,Font.DisplayMode.NORMAL,0,LightTexture.FULL_BRIGHT);
    }

    private static void rectangle(VertexConsumer out,Matrix4f matrix,int left,int top,int right,int bottom,float z,int color){
        vertex(out,matrix,left,top,z,color);
        vertex(out,matrix,right,top,z,color);
        vertex(out,matrix,right,bottom,z,color);
        vertex(out,matrix,left,bottom,z,color);
    }

    private static void vertex(VertexConsumer out,Matrix4f matrix,int x,int y,float z,int color){
        out.addVertex(matrix,x,y,z).setColor(color).setUv(.5f,.5f)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,0,-1);
    }
}
