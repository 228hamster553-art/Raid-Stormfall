package dev.raidstormfall;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class Pda {

    record Request(int mapRevision, String choice) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "pda_request"));
        static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::mapRevision, ByteBufCodecs.stringUtf8(128), Request::choice, Request::new);
        @Override public Type<Request> type() { return TYPE; }
    }

    record Action(String kind, int value, String text) implements CustomPacketPayload {
        static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "pda_action"));
        static final StreamCodec<ByteBuf, Action> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(24), Action::kind, ByteBufCodecs.VAR_INT, Action::value,
                ByteBufCodecs.stringUtf8(160), Action::text, Action::new);
        @Override public Type<Action> type() { return TYPE; }
    }

    record Snapshot(CompoundTag data) implements CustomPacketPayload {
        static final Type<Snapshot> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "pda_snapshot"));
        static final StreamCodec<FriendlyByteBuf, Snapshot> CODEC = new StreamCodec<>() {
            @Override public Snapshot decode(FriendlyByteBuf buf) {
                CompoundTag tag = buf.readNbt();
                return new Snapshot(tag == null ? new CompoundTag() : tag);
            }
            @Override public void encode(FriendlyByteBuf buf, Snapshot value) { buf.writeNbt(value.data); }
        };
        @Override public Type<Snapshot> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("6");
        registrar.playToServer(Request.TYPE, Request.CODEC, (packet, context) -> {
            if (!LegacyAccess.PDA_ENABLED || !(context.player() instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator() || PdaInterference.active(player)) return;
            long now = player.server.overworld().getGameTime();
            CompoundTag data = player.getPersistentData();
            PdaMap maps = PdaMap.get(player.server);
            if (!packet.choice.isEmpty() && PdaProfile.get(player).has(player, FlashDrive.Driver.GPS) && maps.has(packet.choice)) data.putString("RaidPdaMapChoice", packet.choice);
            else if (now < data.getLong("NextPdaSnapshot")) return;
            data.putLong("NextPdaSnapshot", now + 15);
            PacketDistributor.sendToPlayer(player, new Snapshot(view(player, now, packet.mapRevision)));
        });
        registrar.playToServer(Action.TYPE, Action.CODEC, (packet, context) -> {
            if (LegacyAccess.PDA_ENABLED && context.player() instanceof ServerPlayer player && player.isAlive() && !player.isSpectator() && !PdaInterference.active(player)) act(player, packet);
        });
        registrar.playToClient(PdaMusic.Audio.TYPE, PdaMusic.Audio.CODEC, (packet, context) -> PdaMusicClient.receive(packet));
        registrar.playToClient(Toxins.Reading.TYPE, Toxins.Reading.CODEC, (packet, context) -> ToxinHud.receive(packet));
        registrar.playToClient(Snapshot.TYPE, Snapshot.CODEC, (packet, context) -> PdaScreen.receive(packet.data));
    }

    private static void act(ServerPlayer player, Action packet) {
        PdaProfile profiles = PdaProfile.get(player);
        if (packet.kind.startsWith("team_") || packet.kind.startsWith("sniff_") || packet.kind.startsWith("hound_")) {
            PdaField.actions(player, packet.kind, packet.value, packet.text);
            return;
        }
        switch (packet.kind) {
            case "slots" -> PdaSlotsMenu.open(player);
            case "guide_read" -> GuideEditorMenu.readArticle(player, packet.text);
            case "assistant" -> {
                if (profiles.has(player, FlashDrive.Driver.ASSISTANT)) {
                    profiles.setting(player, "AssistantEnabled", packet.value == 1 ? 1 : 0);
                }
            }
            case "frequency" -> {
                if (profiles.has(player, FlashDrive.Driver.FM) && PdaRadio.valid(packet.value)) {
                    profiles.setting(player, "Frequency", packet.value);
                }
            }
            case "radio" -> {
                if (profiles.has(player, FlashDrive.Driver.FM)) PdaRadio.get(player.server).send(player, packet.value, packet.text);
            }
            default -> {
                if (!profiles.has(player, FlashDrive.Driver.MP3)) return;
                PdaMusic playerMusic = PdaMusic.get(player.server);
                switch (packet.kind) {
                    case "play" -> playerMusic.play(player, packet.value, false);
                    case "play_list" -> playerMusic.play(player, packet.value, true);
                    case "start_list" -> playerMusic.startPlaylist(player);
                    case "pause" -> playerMusic.pause(player);
                    case "stop" -> playerMusic.stop(player);
                    case "next" -> playerMusic.next(player, 1, false);
                    case "previous" -> playerMusic.next(player, -1, false);
                    case "playlist" -> playerMusic.addOrRemove(player, packet.value);
                    case "volume" -> profiles.setting(player, "Volume", Math.clamp(packet.value, 0, 100));
                    case "repeat" -> profiles.setting(player, "Repeat", Math.clamp(packet.value, 0, 2));
                    default -> {}
                }
            }
        }
    }

    private static CompoundTag view(ServerPlayer player, long now, int knownMap) {
        var server = player.server;
        RaidState raid = RaidState.get(server);
        CompoundTag tag = new CompoundTag();
        var persistent = player.getPersistentData();
        PdaProfile profiles = PdaProfile.get(player);
        int drivers = profiles.drivers(player);
        tag.putInt("Drivers", drivers);
        tag.putString("CallSign",profiles.callSign(player));
        tag.putBoolean("GroupModule", profiles.hasSensor(player, FlashDrive.Sensor.GROUP));
        tag.putBoolean("Headset", profiles.hasSensor(player, FlashDrive.Sensor.HEADSET));
        if (profiles.hasSensor(player, FlashDrive.Sensor.GROUP)) tag.put("Team", PdaTeams.get(server).view(player));
        if (PdaProfile.has(drivers, FlashDrive.Driver.INTERCEPTOR) || PdaProfile.has(drivers, FlashDrive.Driver.HOUND))
            tag.put("Field", PdaField.view(player));
        CompoundTag profile = profiles.player(player);
        tag.putBoolean("AssistantEnabled", profile.getInt("AssistantEnabled") == 1);
        if (PdaProfile.has(drivers, FlashDrive.Driver.ASSISTANT)) AssistantArchive.write(player, tag);
        if (PdaProfile.has(drivers, FlashDrive.Driver.GPS)) {
            String mapId = persistent.getString("RaidPdaMapChoice");
            PdaMap maps = PdaMap.get(server);
            if (!maps.has(mapId)) mapId = persistent.getString("RaidLocationMap");
            CompoundTag map = maps.view(mapId);
            tag.put("Maps", maps.options());
            int revision = map.getInt("Revision");
            tag.putInt("MapRevision", revision);
            if (knownMap != revision) tag.put("Map", map.copy());
        } else {
            tag.putInt("MapRevision", -1);
            if (knownMap != -1) tag.put("Map", new CompoundTag());
        }
        if (PdaProfile.has(drivers, FlashDrive.Driver.MP3)) {
            CompoundTag music = new CompoundTag();
            PdaMusic.get(server).write(player, music);
            tag.put("Music", music);
        }
        if (PdaProfile.has(drivers, FlashDrive.Driver.FM)) {
            int frequency = PdaRadio.frequency(player);
            tag.putInt("Frequency", frequency);
            tag.put("Radio", PdaRadio.get(server).messages(frequency));
            tag.put("Intercepts", FmIntercepts.get(server).history());
        }
        if (PdaProfile.has(drivers, FlashDrive.Driver.GUIDE)) {
            var catalog = GuideCatalog.get(server);
            tag.put("GuideRows", catalog.labels(player, profiles.guides(player)));
            tag.putInt("GuideTotal", catalog.size());
            tag.putInt("GuideRevision", catalog.revision());
        }
        tag.putBoolean("Restoring", WorldSnapshots.blocksRaid(server));
        tag.putLong("Immunity", (Toxins.immunity(player) + 19) / 20);
        tag.putLong("Barrier", Barriers.remaining(player));
        tag.putString("RaidLocation", player.getPersistentData().getString("RaidLocationName"));
        tag.put("Orders", Orders.pdaOrders(player));
        if(PdaProfile.has(drivers,FlashDrive.Driver.CRATE_PORT)){
            var codes = new net.minecraft.nbt.ListTag();
            for (String code : RaiderCrates.codes(RaiderCrates.cycle(server))) codes.add(net.minecraft.nbt.StringTag.valueOf(code));
            tag.put("Codes", codes);
        }
        tag.putBoolean("Active", raid.deadline > 0);
        tag.putBoolean("Participant", raid.participants.contains(player.getUUID()));
        tag.putInt("Participants", raid.participants.size());
        tag.putLong("Remaining", Math.max(0, (raid.deadline - now + 19) / 20));
        tag.putLong("Combat", RaidCombat.remaining(player));
        tag.putLong("Cooldown", Math.max(0, (raid.cooldowns.getOrDefault(player.getUUID(), now) - now + 19) / 20));
        var lifts = Lifts.list(server);
        for (var entry : lifts) {
            CompoundTag lift = (CompoundTag) entry;
            Lifts.useShortLabel(lift, BlockPos.of(lift.getLong("Pos")));
        }
        tag.put("Lifts", lifts);
        CompoundTag nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var entry : lifts) {
            CompoundTag lift = (CompoundTag) entry;
            double next = BlockPos.of(lift.getLong("Pos")).distToCenterSqr(player.position());
            if (next < distance) { distance = next; nearest = lift; }
        }
        BlockPos elevator = nearest == null ? null : BlockPos.of(nearest.getLong("Pos"));
        if (elevator != null) {
            tag.put("Lift", nearest);
            long remaining = Lifts.breakRemaining(server, elevator, Lifts.settings(server, elevator));
            if (remaining > 0) tag.putLong("LiftBreak", remaining);
            var surface = server.overworld();
            var chunk = surface.getChunkSource().getChunkNow(elevator.getX() >> 4, elevator.getZ() >> 4);
            tag.putString("LiftStatus", nearest.getBoolean("Broken") ? "elevator.broken" : chunk == null ? "elevator.no_signal" :
                    chunk.getBlockState(elevator).is(RaidStormfall.ELEVATOR.get()) ? "elevator.ready" : "elevator.unavailable");
            if (player.level().dimension().equals(Level.OVERWORLD)) {
                tag.putInt("Distance", (int) Math.hypot(player.getX() - elevator.getX(), player.getZ() - elevator.getZ()));
            }
        }
        Raids.Call call = raid.calls.get(player.getUUID());
        if (call != null) {
            tag.putString("Phase", switch (call.phase()) {
                case WAITING -> "elevator.call";
                case READY -> "elevator.confirm";
                case DEPARTING -> "elevator.departure";
            });
            tag.putLong("PhaseTime", Math.max(0, (call.until() - now + 19) / 20));
        }
        return tag;
    }
}
