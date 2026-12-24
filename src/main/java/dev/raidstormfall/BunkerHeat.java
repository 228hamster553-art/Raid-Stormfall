package dev.raidstormfall;

import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class BunkerHeat {
    private static final DeferredRegister<MobEffect> EFFECTS=DeferredRegister.create(Registries.MOB_EFFECT,RaidStormfall.ID);
    // Keep the registry entry for saves that still contain the retired effect.
    private static final net.neoforged.neoforge.registries.DeferredHolder<MobEffect,MobEffect> FREEZING=EFFECTS.register("freezing",
            ()->new MobEffect(MobEffectCategory.HARMFUL,0x85BED0){});
    private BunkerHeat(){}
    static void register(IEventBus bus){EFFECTS.register(bus);}
    static void updateEffect(ServerPlayer player){if(player.hasEffect(FREEZING))player.removeEffect(FREEZING);}
}
