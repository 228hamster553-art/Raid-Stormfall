package dev.raidfrontier;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class VbotSounds {
    private static final DeferredRegister<SoundEvent> SOUNDS=DeferredRegister.create(Registries.SOUND_EVENT,RaidFrontier.ID);
    static final int BOOT_TICKS=200;
    static final float RANGE=3;
    static final float CLICK_VOLUME=.72f, DRIVE_VOLUME=.52f, FAN_VOLUME=.78f;
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> CD_INSERT=register("vbot.cd_insert",RANGE);
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> CD_EJECT=register("vbot.cd_eject",RANGE);
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> CLICK=register("vbot.click",RANGE);
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> BOOT=register("vbot.boot",RANGE);
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> FAN=register("vbot.fan",RANGE);

    private VbotSounds(){}

    static float fanGain(double distance){
        double progress=Math.clamp((distance-.6)/(RANGE-.6),0,1);
        return (float)(FAN_VOLUME*(1-progress)*(1-progress)*(1+2*progress));
    }

    private static net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> register(String name,float range){
        return SOUNDS.register(name,()->SoundEvent.createFixedRangeEvent(ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID,name),range));
    }

    static void register(IEventBus bus){SOUNDS.register(bus);}

    static void play(ServerLevel level,BlockPos pos,SoundEvent sound,float volume){
        level.playSound(null,pos,sound,SoundSource.BLOCKS,volume,1);
    }
}
