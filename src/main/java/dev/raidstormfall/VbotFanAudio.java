package dev.raidstormfall;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
final class VbotFanAudio {
    private static final Map<BlockEntity,FanSound> PLAYING=new IdentityHashMap<>();
    private static final int BOOT_START_WINDOW=20;
    private VbotFanAudio(){}

    static void tick(BlockEntity machine){
        var client=Minecraft.getInstance();
        if(!audible(client,machine)){
            remove(machine);
            return;
        }

        long powerOn=((VantMonitor)machine).audioPowerOn();
        long now=client.level.getGameTime();
        long age=now-powerOn;
        boolean starting=powerOn>=0&&age<VbotSounds.BOOT_TICKS;
        var current=PLAYING.get(machine);
        var sounds=client.getSoundManager();
        if(current!=null&&current.powerOn==powerOn&&now<current.ends&&sounds.isActive(current))return;
        if(starting&&(current==null||current.powerOn!=powerOn)&&age>BOOT_START_WINDOW)return;
        if(current!=null)remove(machine);
        var next=new FanSound(machine,powerOn,starting&&age<=BOOT_START_WINDOW,now);
        PLAYING.put(machine,next);
        sounds.play(next);
    }

    private static boolean audible(Minecraft client,BlockEntity machine){
        return client.level!=null&&client.level==machine.getLevel()&&client.player!=null&&((VantMonitor)machine).powered()
                &&!machine.isRemoved()&&client.options.getSoundSourceVolume(SoundSource.MASTER)>0
                &&client.options.getSoundSourceVolume(SoundSource.BLOCKS)>0
                &&distance(client,machine)<VbotSounds.RANGE;
    }

    private static double distance(Minecraft client,BlockEntity machine){
        return VbotSounds.origin(machine.getBlockPos(),machine.getBlockState()).distanceTo(client.player.getEyePosition());
    }

    static void effect(net.minecraft.nbt.CompoundTag packet){
        var client=Minecraft.getInstance();
        if(client.level==null||client.player==null)return;
        var id=net.minecraft.resources.ResourceLocation.tryParse(packet.getString("Sound"));
        if(id==null||!id.getNamespace().equals(RaidStormfall.ID)||!id.getPath().startsWith("vbot."))return;
        var sound=net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.get(id);
        if(sound==null)return;
        var pos=net.minecraft.core.BlockPos.of(packet.getLong("Pos"));
        var origin=VbotSounds.origin(pos,client.level.getBlockState(pos));
        float volume=Math.clamp(packet.getFloat("Volume"),0f,1f)*VbotSounds.gain(origin.distanceTo(client.player.getEyePosition()));
        if(volume<=0)return;
        client.getSoundManager().play(new net.minecraft.client.resources.sounds.SimpleSoundInstance(
                id,SoundSource.BLOCKS,volume,1,RandomSource.create(),false,0,
                net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE,origin.x,origin.y,origin.z,false));
    }

    private static void remove(BlockEntity machine){
        var sound=PLAYING.remove(machine);
        if(sound!=null)Minecraft.getInstance().getSoundManager().stop(sound);
    }

    @SubscribeEvent static void logout(ClientPlayerNetworkEvent.LoggingOut event){
        for(var sound:PLAYING.values())Minecraft.getInstance().getSoundManager().stop(sound);
        PLAYING.clear();
    }

    private static final class FanSound extends AbstractTickableSoundInstance {
        private final BlockEntity machine;
        private final long powerOn,ends;

        FanSound(BlockEntity machine,long powerOn,boolean boot,long now){
            super(boot?VbotSounds.BOOT.get():VbotSounds.FAN.get(),SoundSource.BLOCKS,RandomSource.create());
            this.machine=machine;
            this.powerOn=powerOn;
            this.ends=boot?now+VbotSounds.BOOT_TICKS:Long.MAX_VALUE;
            var point=VbotSounds.origin(machine.getBlockPos(),machine.getBlockState());
            this.x=point.x;this.y=point.y;this.z=point.z;
            this.attenuation=Attenuation.NONE;
            this.volume=VbotSounds.fanGain(distance(Minecraft.getInstance(),machine));
            this.looping=!boot;
        }

        @Override public boolean canStartSilent(){return true;}

        @Override public void tick(){
            var client=Minecraft.getInstance();
            if(((VantMonitor)machine).audioPowerOn()!=powerOn||!audible(client,machine)){
                PLAYING.remove(machine,this);
                stop();
                return;
            }
            this.volume=VbotSounds.fanGain(distance(client,machine));
        }
    }
}
