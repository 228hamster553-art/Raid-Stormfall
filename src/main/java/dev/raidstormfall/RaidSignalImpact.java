package dev.raidstormfall;

import com.mojang.blaze3d.pipeline.RenderTarget;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class RaidSignalImpact {
    private static final int BLUR_TICKS = 46;
    private static final int SHAKE_TICKS = 23;
    private static final SoundEvent RING = SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "signal_rocket.ring"));
    private static ClientLevel hitLevel;
    private static long hitTick;
    private static int seed;
    private static PostChain blur;
    private static RenderTarget blurTarget;
    private static int width;
    private static int height;
    private static boolean blurUnavailable;

    private RaidSignalImpact() {}

    static void receive(RaidSignals.Impact impact) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null || !client.player.isAlive()) return;
        MedicalClient.flash();
        hitLevel = client.level;
        hitTick = hitLevel.getGameTime();
        seed = impact.seed();
        client.getSoundManager().play(SimpleSoundInstance.forUI(RING, 1.0F, 0.68F));
    }

    private static float age(double partialTick) {
        var client = Minecraft.getInstance();
        if (hitLevel == null || client.level != hitLevel || client.player == null || !client.player.isAlive()) return BLUR_TICKS;
        return Math.max(0, (float) (hitLevel.getGameTime() - hitTick + partialTick));
    }

    @SubscribeEvent
    public static void shake(ViewportEvent.ComputeCameraAngles event) {
        float age = age(event.getPartialTick());
        if (age >= SHAKE_TICKS) return;
        float strength = 1 - age / SHAKE_TICKS;
        strength *= strength;
        double phase = seed * 0.74;
        event.setYaw(event.getYaw() + (float) Math.sin(age * 3.2 + phase) * 3.0F * strength);
        event.setPitch(event.getPitch() + (float) Math.sin(age * 4.1 + phase * 1.21) * 3.4F * strength);
        event.setRoll(event.getRoll() + (float) Math.cos(age * 2.6 + phase) * 2.7F * strength);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void blur(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        float age = age(partial);
        if (age >= BLUR_TICKS) {
            clearBlur();
            hitLevel = null;
            return;
        }
        if (blurUnavailable) return;

        Minecraft client = Minecraft.getInstance();
        RenderTarget target = client.getMainRenderTarget();
        if (blur != null && target != blurTarget) clearBlur();
        if (blur == null) {
            try {
                blur = new PostChain(client.getTextureManager(), client.getResourceManager(), target,
                        ResourceLocation.withDefaultNamespace("shaders/post/blur.json"));
                blurTarget = target;
            } catch (IOException | com.google.gson.JsonSyntaxException error) {
                blurUnavailable = true;
                RaidStormfall.LOGGER.warn("Could not load the rocket impact blur", error);
                return;
            }
        }

        if (width != target.width || height != target.height) {
            width = target.width;
            height = target.height;
            blur.resize(width, height);
        }
        float fade = Math.max(0.0F, 1 - age / BLUR_TICKS);
        blur.setUniform("Radius", 0.8F + 6.25F * fade * fade);
        try {
            blur.process(partial);
        } finally {
            target.bindWrite(false);
        }
    }

    private static void clearBlur() {
        if (blur == null) return;
        blur.close();
        blur = null;
        blurTarget = null;
        width = 0;
        height = 0;
    }
}

