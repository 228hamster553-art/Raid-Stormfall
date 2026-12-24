package dev.raidstormfall;

import net.minecraft.core.registries.Registries;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

final class MissileIllumination {
    static final int COLOR = 0x78BAFF;
    private static final DeferredRegister<MobEffect> EFFECTS = DeferredRegister.create(Registries.MOB_EFFECT, RaidStormfall.ID);
    static final DeferredHolder<MobEffect, MobEffect> TINT = EFFECTS.register("missile_illumination",
            () -> new MobEffect(MobEffectCategory.NEUTRAL, COLOR) {});

    static void register(IEventBus bus) {
        EFFECTS.register(bus);
    }

    static void apply(ServerPlayer player, int seconds) {
        int duration = seconds * 20;
        // Use the ordinary outline for visibility through walls and sync just its tint as a separate effect.
        player.addEffect(new MobEffectInstance(MobEffects.GLOWING, duration));
        player.addEffect(new MobEffectInstance(TINT, duration, 0, false, false, false));
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, packet(player));
    }

    static void tracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer target
                && target.hasEffect(TINT)) PacketDistributor.sendToPlayer(viewer, packet(target));
    }

    static void cured(MobEffectEvent.Remove event) {
        if (!event.isCanceled() && event.getEntity() instanceof ServerPlayer player && event.getEffect().equals(TINT)) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new RaidSignals.Tint(player.getId(), 0));
        }
    }

    private static RaidSignals.Tint packet(ServerPlayer player) {
        var effect = player.getEffect(TINT);
        long end = effect == null ? 0 : player.serverLevel().getGameTime() + effect.getDuration();
        return new RaidSignals.Tint(player.getId(), end);
    }
}
