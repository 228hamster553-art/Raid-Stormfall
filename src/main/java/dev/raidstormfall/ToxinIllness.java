package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.effect.MobEffectInstance;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.DeferredRegister;

final class ToxinIllness {
    enum Effect {
        COUGH(2500,5,15), HAZE(5000,20,30), NUMB(7500,15,30), EYES(5000,10,20), SENSITIVE(10000,3,3);
        final int threshold,early,late;
        Effect(int threshold,int early,int late){this.threshold=threshold;this.early=early;this.late=late;}
        int bit(){return 1<<ordinal();}
        String key(){return name().toLowerCase(java.util.Locale.ROOT);}
    }
    private static final String DATA="ToxinConsequences";
    private static final DeferredRegister<SoundEvent> SOUNDS=DeferredRegister.create(Registries.SOUND_EVENT,RaidStormfall.ID);
    private static final java.util.function.Supplier<SoundEvent> COUGH=SOUNDS.register("toxic_cough",
            ()->SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"toxic_cough")));
    private static final Map<MinecraftServer,Map<UUID,Symptoms>> RUNTIME=new java.util.WeakHashMap<>();
    private static final class Symptoms {
        long coughUntil,coughCooldown,hazeStart,hazeEnd,hazeCooldown,numbStart,numbEnd,numbCooldown;
        long irritatedUntil,flashUntil,adaptUntil,sprintUntil,lastHint;
        int outside,light=-1,numbStrength;
    }

    private ToxinIllness(){}
    static void register(IEventBus bus){SOUNDS.register(bus);}

    private static CompoundTag record(ServerPlayer player){
        var profile=PdaProfile.get(player).player(player);
        if(!profile.contains(DATA,Tag.TAG_COMPOUND))profile.put(DATA,new CompoundTag());
        return profile.getCompound(DATA);
    }
    private static Symptoms symptoms(ServerPlayer player){
        return RUNTIME.computeIfAbsent(player.server,k->new HashMap<>()).computeIfAbsent(player.getUUID(),k->new Symptoms());
    }
    static int active(ServerPlayer player){return record(player).getInt("Mask");}
    static boolean has(ServerPlayer player,Effect effect){return (active(player)&effect.bit())!=0;}

    static void expose(ServerPlayer player,int points,int gain){
        if(!player.isAlive()||player.isCreative()||player.isSpectator())return;
        if(gain>0)symptoms(player).irritatedUntil=BunkerPanel.now(player)+100;
        var data=record(player);
        int current=data.getInt("Mask"),rearm=data.getInt("Rearm"),old=rearm;
        long now=BunkerPanel.now(player);
        boolean changed=false;
        for(var effect:Effect.values()){
            if(points<effect.threshold){rearm&=~effect.bit();continue;}
            if((current&effect.bit())!=0||(rearm&effect.bit())!=0||data.contains(effect.key(),Tag.TAG_LONG))continue;
            // Draw the onset in seconds rather than on whole-minute marks.
            long seconds=effect.early==effect.late?effect.early*60L:
                    effect.early*60L+player.getRandom().nextInt((effect.late-effect.early)*60+1);
            data.putLong(effect.key(),now+seconds*20);
            changed=true;
        }
        if(rearm!=old){data.putInt("Rearm",rearm);changed=true;}
        if(changed)PdaProfile.get(player).setDirty();
    }

    static int increase(ServerPlayer player,int gain){
        if(gain<=0||!has(player,Effect.SENSITIVE))return gain;
        return (int)Math.min(Integer.MAX_VALUE,gain*4L);
    }

    static void force(ServerPlayer player,Effect effect){
        var data=record(player);
        data.putInt("Mask",data.getInt("Mask")|effect.bit());
        data.remove(effect.key());
        PdaProfile.get(player).setDirty();
        sync(player,symptoms(player),BunkerPanel.now(player));
    }

    static String summary(ServerPlayer player){
        var row=record(player);
        var list=new java.util.ArrayList<String>();
        for(var effect:Effect.values()){
            String name=UiText.text("illness."+effect.key());
            if(has(player,effect))list.add(name);
            else if(row.contains(effect.key(),Tag.TAG_LONG))
                list.add(UiText.text("illness.pending",name,Math.max(0,(row.getLong(effect.key())-BunkerPanel.now(player)+19)/20)));
        }
        return list.isEmpty()?UiText.text("lab.none"):String.join(" · ",list);
    }

    static boolean cure(ServerPlayer player,Effect effect){
        var row=record(player);
        int mask=row.getInt("Mask");
        if((mask&effect.bit())==0&&!row.contains(effect.key(),Tag.TAG_LONG))return false;
        row.putInt("Mask",mask&~effect.bit());
        row.remove(effect.key());
        if(Toxins.basisPoints(player)>=effect.threshold)row.putInt("Rearm",row.getInt("Rearm")|effect.bit());
        PdaProfile.get(player).setDirty();
        var time=symptoms(player);
        switch(effect){
            case COUGH->time.coughUntil=0;
            case HAZE->time.hazeStart=time.hazeEnd=0;
            case NUMB->time.numbStart=time.numbEnd=0;
            case EYES->time.flashUntil=time.adaptUntil=0;
            case SENSITIVE->{}
        }
        sync(player,time,BunkerPanel.now(player));
        return true;
    }

    static void damage(LivingDamageEvent.Post event){
        if(event.getNewDamage()>0&&event.getEntity() instanceof ServerPlayer player)
            symptoms(player).irritatedUntil=BunkerPanel.now(player)+140;
    }

    static void tick(MinecraftServer server){
        long now=server.overworld().getGameTime();
        if(now%20!=0)return;
        var runtime=RUNTIME.computeIfAbsent(server,k->new HashMap<>());
        runtime.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
        for(var player:server.getPlayerList().getPlayers()){
            if(!player.isAlive()||player.isCreative()||player.isSpectator())continue;
            var state=symptoms(player);
            var row=record(player);
            int flags=row.getInt("Mask");
            int original=flags;
            for(var effect:Effect.values())if((flags&effect.bit())==0&&row.contains(effect.key(),Tag.TAG_LONG)
                    &&now>=row.getLong(effect.key())){
                flags|=effect.bit();
                row.remove(effect.key());
                HudNotices.send(player,UiText.component("illness.onset",UiText.component("illness."+effect.key())));
            }
            if(flags!=original){row.putInt("Mask",flags);PdaProfile.get(player).setDirty();}
            if(player.isSprinting())state.sprintUntil=now+100;
            if((flags&Effect.COUGH.bit())!=0&&state.coughUntil>now&&Math.floorMod(state.coughUntil-now,40)==0)
                player.serverLevel().playSound(null,player.getX(),player.getY(),player.getZ(),COUGH.get(),SoundSource.PLAYERS,1.55f,.76f);
            boolean outdoors=player.level().dimension().equals(net.minecraft.world.level.Level.OVERWORLD)
                    &&player.level().canSeeSky(player.blockPosition());
            state.outside=outdoors?Math.min(600,state.outside+1):0;
            int points=Toxins.basisPoints(player);
            boolean exerted=now<state.sprintUntil||now<state.irritatedUntil;
            if((flags&Effect.COUGH.bit())!=0&&now>=state.coughCooldown
                    &&player.getRandom().nextInt(now<state.sprintUntil?3:state.outside>=10?3:7)==0){
                state.coughUntil=now+200;
                player.setSprinting(false);
                state.coughCooldown=now+20L*(12+player.getRandom().nextInt(7));
                player.stopUsingItem();
                player.serverLevel().playSound(null,player.getX(),player.getY(),player.getZ(),COUGH.get(),SoundSource.PLAYERS,1.85f,.81f);
                HudNotices.send(player,UiText.component("illness.cough_fit"));
            }
            if((flags&Effect.HAZE.bit())!=0&&now>=state.hazeCooldown&&player.getRandom().nextInt(exerted?2:6)==0){
                state.hazeStart=now+32;
                state.hazeEnd=state.hazeStart+(exerted?480:340);
                state.hazeCooldown=state.hazeEnd+20L*(4+player.getRandom().nextInt(6));
                notify(player,"illness.haze_warning");
            }
            if((flags&Effect.NUMB.bit())!=0&&now>=state.numbCooldown
                    &&player.getRandom().nextInt(Math.max(2,9-Math.min(points,12500)/1700))==0){
                state.numbStrength=Math.clamp(4+points/2500,4,9);
                state.numbStart=now+32;
                state.numbEnd=state.numbStart+100+state.numbStrength*30;
                state.numbCooldown=state.numbEnd+20L*(4+player.getRandom().nextInt(7));
                notify(player,"illness.numb_warning");
            }
            if((flags&Effect.EYES.bit())!=0){
                BlockPos eye=BlockPos.containing(player.getX(),player.getEyeY(),player.getZ());
                int light=Math.max(player.level().getBrightness(LightLayer.BLOCK,eye),
                        player.level().getBrightness(LightLayer.SKY,eye)-player.level().getSkyDarken());
                if(state.light>=0&&light>=9&&light-state.light>=4){
                    state.flashUntil=now+360;
                    notify(player,"illness.flash");
                }
                if(state.light>=8&&light<=6)state.adaptUntil=now+460;
                state.light=light;
            }else state.light=-1;
            if((flags&Effect.COUGH.bit())!=0&&state.coughUntil>now){
                player.setSprinting(false);
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,24,4,true,false));
                player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS,24,3,true,false));
                player.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN,24,2,true,false));
            }
            if((flags&Effect.NUMB.bit())!=0&&now>=state.numbStart&&now<state.numbEnd)
                player.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN,24,3,true,false));
            sync(player,state,now);
        }
    }

    private static void notify(ServerPlayer player,String key){
        player.playNotifySound(SoundEvents.NOTE_BLOCK_HAT.value(),SoundSource.PLAYERS,.35f,.6f);
        HudNotices.send(player,UiText.component(key));
    }

    private static void sync(ServerPlayer player,Symptoms state,long now){
        var data=new CompoundTag();
        data.putInt("Mask",active(player));
        data.putInt("HazeDelay",(int)Math.max(0,state.hazeStart-now));
        data.putInt("Haze",(int)Math.max(0,state.hazeEnd-now));
        data.putInt("NumbDelay",(int)Math.max(0,state.numbStart-now));
        data.putInt("Numb",(int)Math.max(0,state.numbEnd-now));
        data.putInt("Intensity",state.numbStrength);
        data.putInt("Flash",(int)Math.max(0,state.flashUntil-now));
        int dark=state.light>=0&&state.light<10?(10-state.light)*23:0;
        if(now<state.adaptUntil)dark+=Math.min(205,(int)(state.adaptUntil-now));
        data.putInt("Dark",Math.min(dark,242));
        PacketDistributor.sendToPlayer(player,new View(data));
    }

    static boolean precisionBlocked(ServerPlayer player){
        var state=symptoms(player);
        long now=BunkerPanel.now(player);
        return (now<state.coughUntil&&has(player,Effect.COUGH))
                ||(now>=state.numbStart&&now<state.numbEnd&&has(player,Effect.NUMB));
    }

    static boolean interrupt(ServerPlayer player){
        if(!precisionBlocked(player))return false;
        var state=symptoms(player);
        long now=BunkerPanel.now(player);
        if(now-state.lastHint>=30){
            state.lastHint=now;
            HudNotices.send(player,UiText.component("illness.interrupted"));
        }
        return true;
    }
    static void blockUse(PlayerInteractEvent.RightClickBlock event){
        if(!(event.getEntity() instanceof ServerPlayer player)||!precisionBlocked(player))return;
        var state=event.getLevel().getBlockState(event.getPos());
        boolean device=state.hasBlockEntity()||state.is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE)
                ||state.getBlock() instanceof BunkerSystems.Module
                ||RaidStormfall.CRATES.stream().anyMatch(id->state.is(id.get()));
        if((device||Laboratory.medicine(event.getItemStack()))&&interrupt(player))event.setCanceled(true);
    }
    static void itemUse(PlayerInteractEvent.RightClickItem event){
        if(event.getEntity() instanceof ServerPlayer player&&Laboratory.medicine(event.getItemStack())
                &&interrupt(player))event.setCanceled(true);
    }

    record View(CompoundTag data) implements CustomPacketPayload{
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"tox_illness"));
        static final StreamCodec<io.netty.buffer.ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data);
        @Override public Type<View> type(){return TYPE;}
    }
}
