package dev.raidstormfall;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;

final class Raids {
    private static final int WARNING_TICKS = 60;
    private static final long DEATH_COOLDOWN_TICKS = 5 * 60 * 20;
    enum Phase { WAITING, READY, DEPARTING }
    record Call(BlockPos elevator, Phase phase, long until, String destination) {}

    private Raids() {}

    static void holdClock(MinecraftServer server) {
        RaidState raid = RaidState.get(server);
        if (!raid.paused || raid.deadline <= 0) return;
        raid.started++;
        raid.deadline++;
        raid.setDirty();
        RaidOperations.get(server).delaySchedule(raid.serial);
    }

    static void begin(MinecraftServer server, RaidState data) {
        data.serial++;
        data.paused = false;
        data.started = server.overworld().getGameTime();
        data.ended = 0;
        data.deadline = data.started + RaidSettings.DURATION_MINUTES.get() * 1200L;
        RaiderCrates.beginRaid(server, data.serial);
        data.setDirty();
    }

    private static void end(MinecraftServer server, RaidState data, long now) {
        data.ended = Math.min(now, data.deadline);
        data.deadline = 0;
        data.paused = false;
        data.setDirty();
        WorldSnapshots.onRaidEnded(server);
    }

    static void enteredBunker(ServerPlayer player) {
        if (!player.serverLevel().dimension().equals(Bunkers.KEY)) return;
        RaidState data = RaidState.get(player.server);
        UUID id = player.getUUID();
        boolean wasParticipant = data.participants.remove(id);
        boolean wasExpired = data.expired.remove(id);
        data.calls.remove(id);
        if (!wasParticipant && !wasExpired) return;
        player.getPersistentData().remove("RaidLocationName");
        data.setDirty();
        if (wasParticipant && data.participants.isEmpty() && data.deadline > 0) {
            end(player.server, data, player.server.overworld().getGameTime());
        }
    }

    static long activeId(MinecraftServer server) {
        RaidState data = RaidState.get(server);
        return data.deadline > 0 ? data.serial : 0;
    }

    static long corpseRaidId(ServerPlayer player) {
        RaidState data = RaidState.get(player.server);
        return data.participants.contains(player.getUUID()) ? data.serial : 0;
    }

    static boolean isParticipant(ServerPlayer player) {
        RaidState data = RaidState.get(player.server);
        return data.participants.contains(player.getUUID()) || data.expired.contains(player.getUUID());
    }

    static void deploy(ServerPlayer player) { deploy(player, null); }

    static void deploy(ServerPlayer player, net.minecraft.nbt.CompoundTag destination) {
        deployAuthorized(player,destination);
    }

    private static void deployAuthorized(ServerPlayer player, net.minecraft.nbt.CompoundTag destination) {
        if (!player.serverLevel().dimension().equals(Bunkers.KEY) || player.isSpectator() || !player.isAlive()) return;
        if (WorldSnapshots.blocksRaid(player.server)) {
            tell(player, "raid.restoring");
            return;
        }
        if (isParticipant(player)) {
            tell(player, "raid.already");
            return;
        }
        ServerLevel world = player.server.overworld();
        RaidState data = RaidState.get(player.server);
        long now = world.getGameTime();
        long cooldown = data.cooldowns.getOrDefault(player.getUUID(), 0L) - now;
        if (cooldown > 0) {
            long left = seconds(cooldown);
            tell(player, "raid.reentry", String.format(Locale.ROOT, "%d:%02d", left / 60, left % 60));
            return;
        }
        if (data.paused) {
            tell(player, "raid.paused");
            return;
        }
        if (data.deadline > 0 && now >= data.deadline) {
            tell(player, "raid.ending");
            return;
        }
        if (data.deadline == 0 && data.autoRollback && !WorldSnapshots.ensureBaseline(player.server)) {
            tell(player, "raid.snapshot_failed");
            return;
        }
        BlockPos pos;
        if (destination == null) {
            RaidLanding site = RaidLanding.find(world, data);
            pos = site == null ? null : site.arrival();
        } else {
            if (!RaidLocations.get(player.server).canAccess(player,destination)) {
                tell(player,"locations.no_access");
                return;
            }
            if (!Lifts.hasPrice(player, destination)) {
                tell(player, "raid.landing_price", destination.getInt("Price"), Lifts.item(destination.getString("PriceItem")).getDescription());
                return;
            }
            pos = RaidLanding.findDestination(world, BlockPos.of(destination.getLong("Pos")));
        }
        if (pos == null) {
            tell(player, "raid.no_landing");
            return;
        }
        if (!player.teleportTo(world, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5,
                Set.of(), player.getYRot(), player.getXRot())) {
            tell(player, "raid.teleport_failed");
            return;
        }
        join(player,destination,data,now);
    }

    static int deployGroup(ServerPlayer leader,java.util.List<ServerPlayer> group,net.minecraft.nbt.CompoundTag destination){
        var server=leader.server;
        if(group.isEmpty()||!group.contains(leader))return 0;
        var world=server.overworld();
        var data=RaidState.get(server);
        long now=world.getGameTime();
        if(WorldSnapshots.blocksRaid(server)){tell(leader,"raid.restoring");return 0;}
        if(data.paused){tell(leader,"raid.paused");return 0;}
        if(data.deadline>0&&now>=data.deadline){tell(leader,"raid.ending");return 0;}
        for(var player:group){
            if(player.serverLevel()!=leader.serverLevel()||!player.serverLevel().dimension().equals(Bunkers.KEY)
                    ||!player.isAlive()||player.isSpectator()||Knockout.down(player)||isParticipant(player)){
                tell(leader,"raid.group_unavailable",player.getDisplayName());return 0;
            }
            if(data.cooldowns.getOrDefault(player.getUUID(),0L)>now){
                tell(leader,"raid.group_cooldown",player.getDisplayName());return 0;
            }
            if(!Lifts.hasPrice(player,destination)){
                tell(leader,"raid.group_price",player.getDisplayName(),destination.getInt("Price"),
                        Lifts.item(destination.getString("PriceItem")).getDescription());
                return 0;
            }
        }
        if(data.deadline==0&&data.autoRollback&&!WorldSnapshots.ensureBaseline(server)){
            tell(leader,"raid.snapshot_failed");return 0;
        }
        var arrivals=RaidLanding.findGroup(world,BlockPos.of(destination.getLong("Pos")),group.size());
        if(arrivals.size()!=group.size()){tell(leader,"raid.group_space");return 0;}
        int joined=0;
        for(int i=0;i<group.size();i++){
            var player=group.get(i);
            var pos=arrivals.get(i);
            if(player.teleportTo(world,pos.getX()+.5,pos.getY(),pos.getZ()+.5,Set.of(),player.getYRot(),player.getXRot())){
                join(player,destination,data,now);
                joined++;
            }else tell(player,"raid.teleport_failed");
        }
        return joined;
    }

    private static void join(ServerPlayer player,net.minecraft.nbt.CompoundTag destination,RaidState data,long now){
        if(data.deadline==0)begin(player.server,data);
        data.participants.add(player.getUUID());
        PdaAssistant.onRaidTick(player,data.deadline-now);
        data.setDirty();
        var session=player.getPersistentData();
        session.remove("RaidPdaMapChoice");
        session.putString("RaidLocationMap",destination==null?"":destination.getString("Map"));
        session.putString("RaidLocationName",destination==null?"":destination.getString("Name"));
        if(destination!=null)Lifts.takePrice(player,destination);
        Notices.send(player,UiText.component("raid.started"));
    }

    static void evacuate(ServerPlayer player, BlockPos elevator) {
        Call call = RaidState.get(player.server).calls.get(player.getUUID());
        evacuate(player, elevator, call == null ? "" : call.destination());
    }

    static boolean hasCall(ServerPlayer player) {
        return RaidState.get(player.server).calls.containsKey(player.getUUID());
    }

    static void evacuate(ServerPlayer player, BlockPos elevator, String destination) {
        RaidState data = RaidState.get(player.server);
        UUID id = player.getUUID();
        if (!player.serverLevel().dimension().equals(Level.OVERWORLD) || !data.participants.contains(id)) {
            tell(player, "raid.extract_participant");
            return;
        }
        long now = player.server.overworld().getGameTime();
        if (now >= data.deadline || !player.isAlive()) return;
        if (!player.serverLevel().getBlockState(elevator).is(RaidStormfall.ELEVATOR.get())) return;
        Lifts.track(player.server, elevator);
        var settings = Lifts.settings(player.server, elevator);
        if (Lifts.broken(player.server, elevator, settings)) {
            tell(player, "raid.extract_broken");
            return;
        }
        Call call = data.calls.get(id);
        if (call == null) {
            if (!Lifts.hasPrice(player, settings)) {
                tell(player, "raid.elevator_price", settings.getInt("Price"), Lifts.item(settings.getString("PriceItem")).getDescription());
                return;
            }
            data.calls.put(id, new Call(elevator.immutable(), Phase.WAITING,
                    now + settings.getInt("Wait") * 20L, destination));
            FmIntercepts.elevator(player, elevator, settings);
            Notices.send(player, UiText.component("raid.extract_called"));
        } else if (!call.elevator().equals(elevator)) {
            tell(player, "raid.extract_other");
        } else if (call.phase() == Phase.READY && now < call.until()) {
            data.calls.put(id, new Call(call.elevator(), Phase.DEPARTING,
                    now + settings.getInt("Depart") * 20L, call.destination()));
            Notices.send(player, UiText.component("raid.extract_confirmed"));
        }
    }

    static void tick(MinecraftServer server) {
        RaidState data = RaidState.get(server);
        data.calls.clear();
        long now = server.overworld().getGameTime();
        if (now % 20 == 0 && data.cooldowns.values().removeIf(until -> until <= now)) data.setDirty();
        if (data.deadline > 0 && now >= data.deadline + WARNING_TICKS) {
            data.expired.addAll(data.participants);
            data.participants.clear();
            data.calls.clear();
            end(server, data, now);
        }
        if (data.participants.isEmpty() && data.expired.isEmpty()) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            if (data.expired.contains(id)) {
                if (player.serverLevel().dimension().equals(Bunkers.KEY)) enteredBunker(player);
                else if (player.isAlive()) player.kill();
                continue;
            }
            if (!data.participants.contains(id)) continue;
            if (player.serverLevel().dimension().equals(Bunkers.KEY)) {
                enteredBunker(player);
                continue;
            }
            if (now >= data.deadline) {
                if (now == data.deadline) Notices.send(player, UiText.component("raid.time_expired"));
                continue;
            }
            PdaAssistant.onRaidTick(player, data.deadline - now);
            Call call = data.calls.get(id);
            if (call != null) advanceCall(player, data, call, now);
        }
    }

    private static void advanceCall(ServerPlayer player, RaidState data, Call call, long now) {
        UUID id = player.getUUID();
        ServerLevel level = player.server.overworld();
        var settings = Lifts.settings(player.server, call.elevator());
        var chunk = level.getChunkSource().getChunkNow(call.elevator().getX() >> 4, call.elevator().getZ() >> 4);
        if (Lifts.broken(player.server, call.elevator(), settings)
                || (chunk != null && !chunk.getBlockState(call.elevator()).is(RaidStormfall.ELEVATOR.get()))
                || (call.phase() == Phase.DEPARTING && !player.serverLevel().dimension().equals(Level.OVERWORLD))) {
            data.calls.remove(id);
            Notices.send(player, UiText.component("raid.extract_interrupted"));
            return;
        }
        if (now < call.until()) {
            if (now % 20 == 0) {
                String label = switch (call.phase()) {
                    case WAITING -> "raid.overlay_wait";
                    case READY -> "raid.overlay_ready";
                    case DEPARTING -> "raid.overlay_depart";
                };
                overlay(player, label, seconds(call.until() - now));
            }
            return;
        }
        switch (call.phase()) {
            case WAITING -> {
                data.calls.put(id, new Call(call.elevator(), Phase.READY,
                        now + settings.getInt("Confirm") * 20L, call.destination()));
                if (!settings.getBoolean("SoundOff")) player.playNotifySound(SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 1.0F, 0.85F);
                Notices.send(player, UiText.component("raid.extract_arrived"));
            }
            case READY -> {
                data.calls.remove(id);
                Notices.send(player, UiText.component("raid.extract_missed"));
            }
            case DEPARTING -> {
                data.calls.remove(id);
                if (!Lifts.hasPrice(player, settings)) {
                    tell(player, "raid.extract_no_payment");
                    return;
                }
                if (Terminals.arrive(player, call.destination())) {
                    Lifts.takePrice(player, settings);
                    enteredBunker(player);
                    Notices.send(player, UiText.component("raid.extract_done"));
                } else {
                    tell(player, "raid.bunker_unavailable");
                }
            }
        }
    }

    static void commands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("raidleave").executes(c -> {
            ServerPlayer player = c.getSource().getPlayerOrException();
            if (!player.isAlive() || !player.serverLevel().dimension().equals(Level.OVERWORLD)) {
                c.getSource().sendFailure(Component.translatable("raidstormfall.raidleave.overworld"));
                return 0;
            }
            RaidState data = RaidState.get(player.server);
            if (data.deadline <= player.server.overworld().getGameTime() || !data.participants.contains(player.getUUID())) {
                c.getSource().sendFailure(Component.translatable("raidstormfall.raidleave.inactive"));
                return 0;
            }
            data.participants.remove(player.getUUID());
            data.calls.remove(player.getUUID());
            player.getPersistentData().remove("RaidLocationName");
            data.setDirty();
            player.sendSystemMessage(Component.translatable("raidstormfall.raidleave.done"));
            return 1;
        }));
    }

    static void login(ServerPlayer player) {
        enteredBunker(player);
        if (isParticipant(player)) Notices.send(player, UiText.component("raid.rejoined"));
    }

    static void logout(ServerPlayer player) {
        RaidState.get(player.server).calls.remove(player.getUUID());
    }

    static void death(ServerPlayer player) {
        RaidState data = RaidState.get(player.server);
        UUID id = player.getUUID();
        if (!data.participants.remove(id) && !data.expired.remove(id)) return;
        data.calls.remove(id);
        data.cooldowns.put(id, player.server.overworld().getGameTime() + DEATH_COOLDOWN_TICKS);
        data.setDirty();
    }

    private static long seconds(long ticks) {
        return (ticks + 19L) / 20L;
    }

    private static void tell(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(UiText.component(key, args));
    }

    private static void overlay(ServerPlayer player, String key, Object... args) {
        if (Notices.enabled(player)) HudNotices.send(player, UiText.component(key, args));
    }
}
