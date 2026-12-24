package dev.raidstormfall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class VbotSounds {
    private static final DeferredRegister<SoundEvent> SOUNDS=DeferredRegister.create(Registries.SOUND_EVENT,RaidStormfall.ID);
    static final int BOOT_TICKS=200;
    static final float RANGE=3;
    static final float CLICK_VOLUME=.92f, DRIVE_VOLUME=.90f, FAN_VOLUME=.78f;
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> CD_INSERT=register("vbot.cd_insert",RANGE);
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> CD_EJECT=register("vbot.cd_eject",RANGE);
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> CLICK=register("vbot.click",RANGE);
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> BOOT=register("vbot.boot",RANGE);
    static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> FAN=register("vbot.fan",RANGE);

    private VbotSounds(){}

    static float gain(double distance){
        double progress=Math.clamp((distance-.95)/(RANGE-.95),0,1);
        return (float)((1-progress)*(1-progress)*(1+2*progress));
    }

    static float fanGain(double distance){return FAN_VOLUME*gain(distance);}

    static net.minecraft.world.phys.Vec3 origin(BlockPos pos,net.minecraft.world.level.block.state.BlockState state){
        var center=net.minecraft.world.phys.Vec3.atCenterOf(pos);
        var facing=net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;
        return state.hasProperty(facing)?center.add(net.minecraft.world.phys.Vec3.atLowerCornerOf(state.getValue(facing).getNormal()).scale(.28)):center;
    }

    private static net.neoforged.neoforge.registries.DeferredHolder<SoundEvent,SoundEvent> register(String name,float range){
        return SOUNDS.register(name,()->SoundEvent.createFixedRangeEvent(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,name),range));
    }

    static void register(IEventBus bus){SOUNDS.register(bus);}

    static void play(ServerLevel level,BlockPos pos,SoundEvent sound,float volume){
        var point=origin(pos,level.getBlockState(pos));
        var packet=new net.minecraft.nbt.CompoundTag();
        packet.putBoolean("VbotEffect",true);
        packet.putLong("Pos",pos.asLong());
        packet.putString("Sound",sound.getLocation().toString());
        packet.putFloat("Volume",volume);
        // Include camera offsets and eye height in recipient selection. The client applies the actual three-block fade.
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayersNear(level,null,point.x,point.y,point.z,RANGE+2,
                new Vant.View(packet));
    }
}
