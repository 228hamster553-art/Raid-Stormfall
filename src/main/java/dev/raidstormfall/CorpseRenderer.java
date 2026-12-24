package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class CorpseRenderer extends EntityRenderer<Corpse> {
    private static final List<String> BODY_PARTS = List.of("head", "hat", "body", "jacket", "left_arm",
            "right_arm", "left_sleeve", "right_sleeve", "left_leg", "right_leg", "left_pants", "right_pants");
    private final ModelPart wide;
    private final ModelPart slim;

    private CorpseRenderer(EntityRendererProvider.Context context) {
        super(context);
        wide = context.bakeLayer(ModelLayers.PLAYER);
        slim = context.bakeLayer(ModelLayers.PLAYER_SLIM);
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(Corpse.TYPE.get(), CorpseRenderer::new);
    }

    private static PlayerSkin skin(Corpse body) {
        UUID owner = body.owner().orElse(body.getUUID());
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        PlayerInfo info = connection == null ? null : connection.getPlayerInfo(owner);
        return info == null ? DefaultPlayerSkin.get(owner) : info.getSkin();
    }

    @Override
    public ResourceLocation getTextureLocation(Corpse body) {
        return skin(body).texture();
    }

    @Override
    public void render(Corpse body, float yaw, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light) {
        PlayerSkin skin = skin(body);
        ModelPart model = skin.model() == PlayerSkin.Model.SLIM ? slim : wide;
        VertexConsumer vertices = buffers.getBuffer(RenderType.entityCutoutNoCull(skin.texture()));
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-yaw));
        pose.translate(0, 0.27, -0.5);
        pose.mulPose(Axis.XP.rotationDegrees(90));
        for (String name : BODY_PARTS) {
            if (model.hasChild(name)) model.getChild(name).render(pose, vertices, light, OverlayTexture.NO_OVERLAY);
        }
        pose.popPose();
        super.render(body, yaw, partialTick, pose, buffers, light);
    }
}
