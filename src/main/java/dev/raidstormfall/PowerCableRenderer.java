package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class PowerCableRenderer implements BlockEntityRenderer<PowerCables.Wire> {
    private static final ResourceLocation SURFACE = ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "textures/block/wire_surface.png");
    private static final int[] CORE = {0xFF76D88D, 0xFFFFC45B, 0xFFED6666};
    private static final int[] EDGE = {0xFF274A37, 0xFF644619, 0xFF64272D};

    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(PowerCables.ENTITY.get(), context -> new PowerCableRenderer());
    }

    @Override public void render(PowerCables.Wire wire, float partialTick, PoseStack stack,
                                 MultiBufferSource source, int light, int overlay) {
        var world = wire.getLevel();
        if (world == null) return;
        var vertices = source.getBuffer(RenderType.entityCutoutNoCull(SURFACE));
        var pose = stack.last();
        for (var face : PowerCables.DIRECTIONS) {
            if (!wire.on(face)) continue;
            Direction u = face.getAxis() == Direction.Axis.X ? Direction.SOUTH : Direction.EAST;
            Direction v = face.getAxis() == Direction.Axis.Y ? Direction.SOUTH : Direction.UP;
            for (int type = 0; type < PowerCables.TYPE_COUNT; type++) {
                if (!wire.has(face, type)) continue;
                float center = .5F + (type - 1) * .17F;
                boolean left=PowerCables.arm(world,wire.getBlockPos(),face,u.getOpposite(),type);
                boolean right=PowerCables.arm(world,wire.getBlockPos(),face,u,type);
                boolean bottom=PowerCables.arm(world,wire.getBlockPos(),face,v.getOpposite(),type);
                boolean top=PowerCables.arm(world,wire.getBlockPos(),face,v,type);
                if(left||right) segment(vertices,pose,face,u,v,left?0:center-.035F,center,right?1:center+.035F,true,type,light,overlay);
                if(bottom||top) segment(vertices,pose,face,v,u,bottom?0:center-.035F,center,top?1:center+.035F,false,type,light,overlay);
                if(!left&&!right&&!bottom&&!top)
                    segment(vertices,pose,face,u,v,center-.055F,center,center+.055F,true,type,light,overlay);
            }
        }
    }

    private static void segment(VertexConsumer vertices, PoseStack.Pose pose, Direction face, Direction along,
                                Direction across, float start, float center, float end, boolean horizontal,
                                int type, int light, int overlay) {
        float depth = .018F + type * .0014F + (horizontal ? 0 : .0005F);
        strip(vertices, pose, face, along, across, start, center, end, .041F, depth, EDGE[type], light, overlay);
        strip(vertices, pose, face, along, across, start, center, end, .024F, depth + .0007F, CORE[type], light, overlay);
    }

    private static void strip(VertexConsumer out, PoseStack.Pose pose, Direction face, Direction along, Direction across,
                              float start, float center, float end, float half, float depth, int color, int light, int overlay) {
        point(out, pose, face, along, across, start, center - half, depth, color, light, overlay, 0, 0);
        point(out, pose, face, along, across, end, center - half, depth, color, light, overlay, 1, 0);
        point(out, pose, face, along, across, end, center + half, depth, color, light, overlay, 1, 1);
        point(out, pose, face, along, across, start, center + half, depth, color, light, overlay, 0, 1);
    }

    private static void point(VertexConsumer out, PoseStack.Pose pose, Direction face, Direction along, Direction across,
                              float u, float v, float depth, int color, int light, int overlay, float s, float t) {
        float normal = .5F - depth;
        float x = .5F + face.getStepX() * normal + along.getStepX() * (u - .5F) + across.getStepX() * (v - .5F);
        float y = .5F + face.getStepY() * normal + along.getStepY() * (u - .5F) + across.getStepY() * (v - .5F);
        float z = .5F + face.getStepZ() * normal + along.getStepZ() * (u - .5F) + across.getStepZ() * (v - .5F);
        out.addVertex(pose, x, y, z).setColor(color).setUv(s, t).setOverlay(overlay).setLight(light)
                .setNormal(pose, -face.getStepX(), -face.getStepY(), -face.getStepZ());
    }
}
