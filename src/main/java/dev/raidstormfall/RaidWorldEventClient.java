package dev.raidstormfall;

import com.mojang.blaze3d.shaders.FogShape;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Vector3f;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class RaidWorldEventClient {
    private static final Vector3f ASH = new Vector3f(.57F, .60F, .62F);
    private static final Vector3f RUST = new Vector3f(.65F, .31F, .15F);
    private static final DustParticleOptions ASH_DUST = new DustParticleOptions(ASH, .78F);
    private static final DustParticleOptions RUST_DUST = new DustParticleOptions(RUST, .9F);
    private static final ResourceLocation[] CORONA = new ResourceLocation[8];
    static {
        for (int i = 0; i < CORONA.length; i++) {
            CORONA[i] = ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "textures/environment/eclipse_" + i + ".png");
        }
    }

    private static ClientPacketListener connection;
    private static RaidWorldEvents.State state;
    private static float eclipse;

    static void receive(RaidWorldEvents.State value) {
        connection = Minecraft.getInstance().getConnection();
        if (state == null || state.start() != value.start() || state.kind() != value.kind()) EclipseBlend.invalidate();
        state = value;
    }

    private static boolean active() {
        var mc = Minecraft.getInstance();
        return state != null && connection == mc.getConnection() && mc.level != null
                && mc.level.dimension().equals(Level.OVERWORLD) && mc.level.getGameTime() < state.end();
    }

    private static float strength() {
        long time = Minecraft.getInstance().level.getGameTime();
        return Math.clamp(Math.min((time - state.start()) / 30F, (state.end() - time) / 30F), 0, 1);
    }

    public static float eclipseStrength() { return eclipse; }

    public static ResourceLocation sunTexture(ResourceLocation original) {
        if (original.getPath().contains("moon")) return original;
        return sunTexture(original, false);
    }

    static ResourceLocation sunTexture(ResourceLocation original, boolean fit) {
        var level = Minecraft.getInstance().level;
        if (eclipse <= .001F || level == null) return original;
        var ring = CORONA[Math.floorMod(level.getGameTime() / 3, CORONA.length)];
        return EclipseBlend.texture(original, ring, eclipse, fit);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!active()) {
            if (eclipse > 0) EclipseBlend.invalidate();
            eclipse = 0;
            return;
        }
        if (state.kind() == RaidWorldEvents.ECLIPSE) {
            float sun = (float) Math.cos(mc.level.getTimeOfDay(1) * Math.PI * 2);
            long time = mc.level.getGameTime();
            float fade = Math.max(1, Math.min(160, (state.end() - state.start()) / 2F));
            float progress = Math.clamp(Math.min(time - state.start(), state.end() - time) / fade, 0, 1);
            float eased = progress * progress * (3 - 2 * progress);
            eclipse = eased * Math.clamp(sun * 5, 0, 1);
            return;
        }
        eclipse = 0;
        if (state.kind() != RaidWorldEvents.STORM && state.kind() != RaidWorldEvents.TOXIC_STORM) return;
        if (mc.player == null || mc.isPaused() || mc.level.getGameTime() % 3 != 0) return;
        var camera = mc.gameRenderer.getMainCamera().getPosition();
        var random = mc.level.random;
        var dust = state.kind() == RaidWorldEvents.TOXIC_STORM ? RUST_DUST : ASH_DUST;
        for (int i = 0; i < 17; i++) {
            double x = camera.x + random.nextDouble() * 36 - 18;
            double y = camera.y + random.nextDouble() * 12 - 5;
            double z = camera.z + random.nextDouble() * 36 - 18;
            if (mc.level.getBlockState(BlockPos.containing(x, y, z)).isAir()) {
                mc.level.addParticle(dust, x, y, z, .65 + random.nextDouble() * .28, -.045, .18);
            }
        }
    }

    public static boolean hideStormSky() { return storm(); }

    private static boolean storm() {
        return active() && (state.kind() == RaidWorldEvents.STORM || state.kind() == RaidWorldEvents.TOXIC_STORM);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void fog(ViewportEvent.RenderFog event) {
        if (!storm() || event.getType() != FogType.NONE) return;
        float amount = Math.clamp(strength() * 2, 0, 1);
        boolean sky = event.getMode() == FogRenderer.FogMode.FOG_SKY;
        float limit = Math.min(64, event.getFarPlaneDistance());
        float start = Math.min(sky ? 0 : 13, event.getNearPlaneDistance());
        event.setNearPlaneDistance(net.minecraft.util.Mth.lerp(amount, event.getNearPlaneDistance(), start));
        event.setFarPlaneDistance(net.minecraft.util.Mth.lerp(amount, event.getFarPlaneDistance(), limit));
        event.setFogShape(FogShape.SPHERE);
        event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void fogColor(ViewportEvent.ComputeFogColor event) {
        if (event.getCamera().getFluidInCamera() != FogType.NONE) return;
        if (storm()) {
            Vector3f tint = state.kind() == RaidWorldEvents.TOXIC_STORM ? RUST : ASH;
            float amount = strength() * .91F;
            event.setRed(net.minecraft.util.Mth.lerp(amount, event.getRed(), tint.x));
            event.setGreen(net.minecraft.util.Mth.lerp(amount, event.getGreen(), tint.y));
            event.setBlue(net.minecraft.util.Mth.lerp(amount, event.getBlue(), tint.z));
        } else if (eclipse > 0) {
            float dim = 1 - eclipse * .30F;
            event.setRed(event.getRed() * dim);
            event.setGreen(event.getGreen() * dim);
            event.setBlue(event.getBlue() * dim);
        }
    }
}
