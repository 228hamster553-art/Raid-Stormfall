package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;

public final class PlayerCensorLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final ResourceLocation SURFACE = ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,
            "textures/effect/censor_white.png");
    private static final Map<UUID, PlayerCensor.Style> MARKED = new HashMap<>();
    private static final int[] SHADES = {0, 3, 5, 9, 15, 21, 29};
    private static ClientPacketListener connection;

    PlayerCensorLayer(PlayerRenderer renderer) { super(renderer); }

    private static void refreshConnection() {
        var current = Minecraft.getInstance().getConnection();
        if (connection != current) {
            connection = current;
            MARKED.clear();
        }
    }

    public static boolean usesGaze(AbstractClientPlayer player) {
        refreshConnection();
        return MARKED.get(player.getUUID()) == PlayerCensor.Style.GAZE;
    }

    static void sync(PlayerCensor.Sync packet) {
        refreshConnection();
        if (packet.style() == PlayerCensor.Style.OFF) MARKED.remove(packet.target());
        else MARKED.put(packet.target(), packet.style());
    }

    @Override public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                                 float limbSwing, float limbAmount, float partialTick, float age, float yaw, float pitch) {
        refreshConnection();
        var style = MARKED.get(player.getUUID());
        if (style == null || !player.isAlive() || player.isInvisible() || player.isSpectator()) return;
        var model = getParentModel();
        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(SURFACE));
        int seed = player.getUUID().hashCode();
        int tick = player.tickCount;
        var gaze = style == PlayerCensor.Style.GAZE
                ? GazeCensor.View.of(Minecraft.getInstance().gameRenderer.getMainCamera(), age) : null;
        boolean slim = player.getSkin().model() == net.minecraft.client.resources.PlayerSkin.Model.SLIM;
        patch(pose, out, model.head, -4, -8, -4, 4, 0, 4, .55F, seed, tick, gaze);
        patch(pose, out, model.body, -4, 0, -2, 4, 12, 2, .75F, seed + 1, tick, gaze);
        patch(pose, out, model.rightArm, slim ? -2 : -3, -2, -2, 1, 10, 2, .7F, seed + 2, tick, gaze);
        patch(pose, out, model.leftArm, -1, -2, -2, slim ? 2 : 3, 10, 2, .7F, seed + 3, tick, gaze);
        patch(pose, out, model.rightLeg, -2, 0, -2, 2, 12, 2, .65F, seed + 4, tick, gaze);
        patch(pose, out, model.leftLeg, -2, 0, -2, 2, 12, 2, .65F, seed + 5, tick, gaze);
    }

    private static void patch(PoseStack pose, VertexConsumer out, ModelPart part,
                              float x0, float y0, float z0, float x1, float y1, float z1, float padding,
                              int seed, int tick, GazeCensor.View gaze) {
        if (!part.visible) return;
        pose.pushPose();
        part.translateAndRotate(pose);
        float[] lo = {x0 - padding, y0 - padding, z0 - padding};
        float[] hi = {x1 + padding, y1 + padding, z1 + padding};
        for (int axis = 0; axis < 3; axis++) {
            int uAxis = (axis + 1) % 3, vAxis = (axis + 2) % 3;
            float u0 = lo[uAxis], v0 = lo[vAxis], u1 = hi[uAxis], v1 = hi[vAxis];
            for (int sign = -1; sign <= 1; sign += 2) {
                float plane = sign < 0 ? lo[axis] : hi[axis];
                tile(out, pose.last(), axis, sign, plane, u0, v0, u1, v1, 2);
                if (gaze != null) continue;
                for (int row = 0; v0 + row * 2.4F < v1; row++) {
                    for (int column = 0; u0 + column * 2.4F < u1; column++) {
                        int key = seed * 101 + axis * 397 + sign * 1013 + row * 641 + column * 193;
                        int stage = (tick + (key & 7)) / 4;
                        int bits = mix(key + stage * 1177);
                        float u = u0 + column * 2.4F, v = v0 + row * 2.4F;
                        boolean edge = row == 0 || column == 0 || u + 2.4F >= u1 || v + 2.4F >= v1;
                        float grow = edge && (bits & 7) < 3 ? .38F : 0;
                        float inset = (bits & 64) == 0 ? .08F : .28F;
                        float lift = .09F + (bits >>> 4 & 3) * .14F;
                        float endU = Math.min(u1, u + 2.4F) - inset + grow;
                        float endV = Math.min(v1, v + 2.4F) - inset + grow;
                        if (endU <= u + inset - grow || endV <= v + inset - grow) continue;
                        tile(out, pose.last(), axis, sign, plane + sign * lift, u + inset - grow, v + inset - grow,
                                endU, endV, SHADES[Math.floorMod(bits, SHADES.length)]);
                    }
                }
            }
        }
        if (gaze != null) GazeCensor.draw(out, pose.last().pose(), lo, hi, gaze, seed);
        pose.popPose();
    }

    static int mix(int seed) {
        seed ^= seed >>> 16;
        seed *= 0x7feb352d;
        seed ^= seed >>> 15;
        return seed;
    }

    private static void tile(VertexConsumer out, PoseStack.Pose pose, int axis, int normal, float plane,
                             float u0, float v0, float u1, float v1, int shade) {
        vertex(out, pose, axis, normal, plane, u0, v0, shade);
        vertex(out, pose, axis, normal, plane, u1, v0, shade);
        vertex(out, pose, axis, normal, plane, u1, v1, shade);
        vertex(out, pose, axis, normal, plane, u0, v1, shade);
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose pose, int axis, int normal,
                               float p, float u, float v, int shade) {
        float x = axis == 0 ? p : axis == 1 ? v : u;
        float y = axis == 0 ? u : axis == 1 ? p : v;
        float z = axis == 0 ? v : axis == 1 ? u : p;
        out.addVertex(pose, x / 16F, y / 16F, z / 16F).setColor(shade, shade, shade, 255)
                .setUv(.5F, .5F).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, axis == 0 ? normal : 0, axis == 1 ? normal : 0, axis == 2 ? normal : 0);
    }
}
