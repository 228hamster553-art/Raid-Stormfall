package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;

public final class Knockout {
    static final int BLEEDOUT=120*20, REVIVE=30*20;
    // Allow brief packet delays. Releasing use still cancels assistance immediately.
    private static final int HOLD_TIMEOUT_TICKS=24;
    private static final String DOWN="RaidKnockoutLeft";
    private static final Map<MinecraftServer,Map<UUID,Assist>> RESCUES=new java.util.WeakHashMap<>();
    static boolean clientDown;
    static Player clientPlayer;
    private record Assist(UUID helper,long until,int ticks){}
    private Knockout(){}

    static boolean down(ServerPlayer player){return PdaProfile.get(player).player(player).getInt(DOWN)>0;}
    public static boolean crawling(Player player){
        return player instanceof ServerPlayer server?down(server):player==clientPlayer&&clientDown;
    }

    static void damage(LivingDamageEvent.Pre event){
        if(!(event.getEntity() instanceof ServerPlayer player)||!player.isAlive()||player.isCreative()||player.isSpectator()
                ||event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)||event.getNewDamage()<=0)return;
        if(down(player)){
            event.setNewDamage(0);
            return;
        }
        if(player.getHealth()-event.getNewDamage()>4)return;
        event.setNewDamage(Math.max(0,player.getHealth()-1));
        begin(player);
        if(event.getSource().getEntity() instanceof ServerPlayer attacker)RaidCombat.knockout(attacker,player);
    }

    static boolean force(ServerPlayer player){
        if(!player.isAlive()||player.isSpectator()||down(player))return false;
        player.setHealth(1);
        begin(player);
        return true;
    }

    private static void begin(ServerPlayer player){
        var profile=PdaProfile.get(player);
        profile.player(player).putInt(DOWN,BLEEDOUT);
        profile.setDirty();
        player.stopUsingItem();
        player.stopRiding();
        player.closeContainer();
        if(player.getAbilities().flying){
            player.getAbilities().flying=false;
            player.onUpdateAbilities();
        }
        player.setSprinting(false);
        player.setPose(Pose.SWIMMING);
        send(player,BLEEDOUT,0,false);
        HudNotices.send(player,UiText.component("knock.started"));
    }

    static void attack(AttackEntityEvent event){
        if(event.getEntity() instanceof ServerPlayer player&&down(player))event.setCanceled(true);
    }
    static void blockUse(PlayerInteractEvent.RightClickBlock event){
        if(event.getEntity() instanceof ServerPlayer player&&down(player))event.setCanceled(true);
    }
    static void itemUse(PlayerInteractEvent.RightClickItem event){
        if(event.getEntity() instanceof ServerPlayer player&&down(player))event.setCanceled(true);
    }
    static void mining(PlayerInteractEvent.LeftClickBlock event){
        if(event.getEntity() instanceof ServerPlayer player&&down(player))event.setCanceled(true);
    }
    static void entityUse(PlayerInteractEvent.EntityInteract event){
        if(!(event.getEntity() instanceof ServerPlayer player))return;
        if(down(player)){
            event.setCanceled(true);
            return;
        }
        if(!(event.getTarget() instanceof ServerPlayer target)||!down(target))return;
        event.setCanceled(true);
        if(player.isShiftKeyDown()&&event.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND
                &&valid(player,target)&&!ToxinIllness.interrupt(player)){
            request(player,-1);
            KnockoutLoot.open(player,target);
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        }
    }

    static void request(ServerPlayer helper,int targetId){
        var assists=RESCUES.computeIfAbsent(helper.server,k->new HashMap<>());
        if(targetId<0){assists.entrySet().removeIf(entry->entry.getValue().helper.equals(helper.getUUID()));return;}
        if(!(helper.serverLevel().getEntity(targetId) instanceof ServerPlayer target)||!down(target)||!valid(helper,target))return;
        long until=helper.server.overworld().getGameTime()+HOLD_TIMEOUT_TICKS;
        var present=assists.get(target.getUUID());
        if(present==null||present.helper.equals(helper.getUUID())){
            assists.entrySet().removeIf(entry->!entry.getKey().equals(target.getUUID())&&entry.getValue().helper.equals(helper.getUUID()));
            assists.put(target.getUUID(),new Assist(helper.getUUID(),until,present==null?0:present.ticks));
        }
    }

    static boolean valid(ServerPlayer helper,ServerPlayer target){
        if(helper==target||helper.level()!=target.level()||!helper.isAlive()||helper.isSpectator()||down(helper)
                ||!target.isAlive()||helper.distanceToSqr(target)>13||!helper.hasLineOfSight(target)
                ||ToxinIllness.precisionBlocked(helper))return false;
        var direction=target.getBoundingBox().getCenter().subtract(helper.getEyePosition());
        return direction.lengthSqr()<.01||helper.getLookAngle().dot(direction.normalize())>.68;
    }

    static void tick(MinecraftServer server){
        long now=server.overworld().getGameTime();
        var assists=RESCUES.computeIfAbsent(server,k->new HashMap<>());
        var online=server.getPlayerList();
        assists.entrySet().removeIf(entry->online.getPlayer(entry.getKey())==null);
        for(var player:online.getPlayers()){
            if(!player.isAlive())continue;
            var profile=PdaProfile.get(player);
            var row=profile.player(player);
            int remaining=row.getInt(DOWN);
            if(remaining<=0)continue;
            player.setSprinting(false);
            if(now%10==0)player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,15,5,true,false));
            if(player.getHealth()>1)player.setHealth(1);
            var aid=assists.get(player.getUUID());
            ServerPlayer helper=aid==null?null:online.getPlayer(aid.helper);
            boolean supported=aid!=null&&aid.until>=now&&helper!=null&&valid(helper,player);
            if(supported){
                int ticks=aid.ticks+1;
                if(ticks>=REVIVE){
                    recover(player);
                    send(helper,0,0,false);
                    continue;
                }
                assists.put(player.getUUID(),new Assist(aid.helper,aid.until,ticks));
                if(now%4==0){send(player,remaining,ticks,false);send(helper,0,ticks,true);}
            }else{
                assists.remove(player.getUUID());
                row.putInt(DOWN,--remaining);
                profile.setDirty();
                if(remaining<=0){
                    row.remove(DOWN);
                    send(player,0,0,false);
                    player.kill();
                }else if(now%4==0)send(player,remaining,0,false);
            }
        }
        if(now%10==0)for(var player:online.getPlayers()){
            var nearby=player.serverLevel().players().stream().filter(other->other!=player&&other.distanceToSqr(player)<=4096&&down(other))
                    .mapToInt(Player::getId).toArray();
            var state=new CompoundTag();
            state.putIntArray("Nearby",nearby);
            PacketDistributor.sendToPlayer(player,new View(state));
        }
    }

    static boolean recover(ServerPlayer player){
        if(!player.isAlive()||!down(player))return false;
        clear(player);
        player.setPose(Pose.STANDING);
        player.setHealth(Math.min(6,player.getMaxHealth()));
        player.invulnerableTime=Math.max(player.invulnerableTime,35);
        send(player,0,0,false);
        HudNotices.send(player,UiText.component("knock.recovered"));
        return true;
    }

    static void clear(ServerPlayer player){
        var assists=RESCUES.get(player.server);
        if(assists!=null)assists.remove(player.getUUID());
        var profile=PdaProfile.get(player);
        if(profile.player(player).contains(DOWN)){
            profile.player(player).remove(DOWN);
            profile.setDirty();
        }
    }

    private static void send(ServerPlayer player,int left,int effort,boolean helper){
        var view=new CompoundTag();
        view.putInt("Left",left);view.putInt("Effort",effort);view.putBoolean("Helper",helper);
        PacketDistributor.sendToPlayer(player,new View(view));
    }

    record View(CompoundTag data) implements CustomPacketPayload{
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"knockout_view"));
        static final StreamCodec<io.netty.buffer.ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data);
        @Override public Type<View> type(){return TYPE;}
    }
    record Hold(int target) implements CustomPacketPayload{
        static final Type<Hold> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"knockout_hold"));
        static final StreamCodec<io.netty.buffer.ByteBuf,Hold> CODEC=ByteBufCodecs.VAR_INT.map(Hold::new,Hold::target);
        @Override public Type<Hold> type(){return TYPE;}
    }
}
