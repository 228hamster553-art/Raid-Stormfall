package dev.raidstormfall;

import io.netty.buffer.ByteBuf;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.JukeboxSong;
import net.neoforged.neoforge.network.PacketDistributor;

final class PdaMusic {
    private static final Map<MinecraftServer, PdaMusic> SERVERS = new WeakHashMap<>();

    record Audio(int emitter, int sequence, String sound, int volume, int offset, int range) implements CustomPacketPayload {
        static final Type<Audio> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "pda_audio"));
        static final StreamCodec<ByteBuf, Audio> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Audio::emitter, ByteBufCodecs.VAR_INT, Audio::sequence,
                ByteBufCodecs.stringUtf8(128), Audio::sound, ByteBufCodecs.VAR_INT, Audio::volume,
                ByteBufCodecs.VAR_INT, Audio::offset, ByteBufCodecs.VAR_INT, Audio::range, Audio::new);
        @Override public Type<Audio> type() { return TYPE; }
    }

    private static final class Playback {
        final int emitter;
        final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;
        final int track;
        final String sound;
        final int length;
        final boolean playlist;
        final Set<UUID> listeners = new HashSet<>();
        int sequence;
        long start;
        int paused = -1;
        int volume = -1;
        int range;

        Playback(ServerPlayer player, int track, JukeboxSong song, boolean playlist, int sequence, long start) {
            emitter = player.getId();
            dimension = player.level().dimension();
            this.track = track;
            sound = song.soundEvent().value().getLocation().toString();
            length = song.lengthInTicks();
            this.playlist = playlist;
            this.sequence = sequence;
            this.start = start;
        }

        int offset(long now) { return paused >= 0 ? paused : (int) Math.clamp(now - start, 0, length); }
    }

    private final Map<UUID, Playback> playing = new HashMap<>();
    private int sequence;

    static PdaMusic get(MinecraftServer server) { return SERVERS.computeIfAbsent(server, ignored -> new PdaMusic()); }

    static int repeat(CompoundTag profile) { return Math.clamp(profile.getInt("Repeat"), 0, 2); }

    static boolean owns(int tracks, int index) {
        return index >= 0 && index < FlashDrive.TRACKS.size() && (tracks & (1 << index)) != 0;
    }

    void addOrRemove(ServerPlayer player, int track) {
        PdaProfile data = PdaProfile.get(player);
        CompoundTag profile = data.player(player);
        if (!owns(profile.getInt("Tracks"), track)) return;
        int[] list = profile.getIntArray("Playlist");
        if (Arrays.stream(list).anyMatch(number -> number == track)) {
            list = Arrays.stream(list).filter(number -> number != track).toArray();
        } else {
            list = Arrays.copyOf(list, list.length + 1);
            list[list.length - 1] = track;
        }
        profile.putIntArray("Playlist", list);
        data.setDirty();
    }

    void play(ServerPlayer player, int track, boolean playlist) {
        if (!owns(PdaProfile.get(player).player(player).getInt("Tracks"), track)) return;
        var registry = player.registryAccess().registryOrThrow(Registries.JUKEBOX_SONG);
        var song = registry.getHolder(FlashDrive.song(track));
        if (song.isEmpty()) return;
        stop(player);
        playing.put(player.getUUID(), new Playback(player, track, song.get().value(), playlist, ++sequence,
                player.server.overworld().getGameTime()));
    }

    void startPlaylist(ServerPlayer player) {
        int[] list = PdaProfile.get(player).player(player).getIntArray("Playlist");
        if (list.length > 0) play(player, list[0], true);
    }

    void pause(ServerPlayer player) {
        Playback active = playing.get(player.getUUID());
        if (active == null) return;
        long now = player.server.overworld().getGameTime();
        if (active.paused < 0) {
            active.paused = active.offset(now);
            silence(player.server, active);
        } else {
            active.start = now - active.paused;
            active.paused = -1;
            active.sequence = ++sequence;
        }
    }

    void stop(ServerPlayer player) {
        Playback old = playing.remove(player.getUUID());
        if (old != null) silence(player.server, old);
    }

    private static void silence(MinecraftServer server, Playback playback) {
        for (UUID id : playback.listeners) {
            ServerPlayer receiver = server.getPlayerList().getPlayer(id);
            if (receiver != null) PacketDistributor.sendToPlayer(receiver,
                    new Audio(playback.emitter, playback.sequence, "", 0, 0, 3));
        }
        playback.listeners.clear();
    }

    private static int[] library(CompoundTag profile) {
        return java.util.stream.IntStream.range(0, FlashDrive.TRACKS.size())
                .filter(track -> owns(profile.getInt("Tracks"), track)).toArray();
    }

    void next(ServerPlayer player, int step, boolean automatic) {
        Playback active = playing.get(player.getUUID());
        if (active == null) return;
        CompoundTag profile = PdaProfile.get(player).player(player);
        int repeat = repeat(profile);
        if (automatic && repeat == 2) {
            play(player, active.track, active.playlist);
            return;
        }
        if (automatic && !active.playlist) {
            if (repeat == 1) play(player, active.track, false);
            else stop(player);
            return;
        }
        int[] list = active.playlist ? profile.getIntArray("Playlist") : library(profile);
        int target = nextTrack(list, active.track, step, !automatic || repeat == 1);
        if (target < 0) stop(player);
        else play(player, target, active.playlist);
    }

    static int nextTrack(int[] list, int track, int step, boolean wrap) {
        if (list.length == 0) return -1;
        int index = 0;
        while (index < list.length && list[index] != track) index++;
        if (index == list.length) return list[step > 0 ? 0 : list.length - 1];
        int next = index + step;
        if (next < 0 || next >= list.length) return wrap ? list[Math.floorMod(next, list.length)] : -1;
        return list[next];
    }

    void write(ServerPlayer player, CompoundTag tag) {
        PdaProfile data = PdaProfile.get(player);
        CompoundTag profile = data.player(player);
        tag.putInt("Volume", data.volume(player));
        tag.putInt("Tracks", profile.getInt("Tracks"));
        tag.putIntArray("Playlist", profile.getIntArray("Playlist"));
        tag.putInt("Repeat", repeat(profile));
        Playback playback = playing.get(player.getUUID());
        tag.putInt("Track", playback == null ? -1 : playback.track);
        if (playback != null) {
            tag.putBoolean("Paused", playback.paused >= 0);
            tag.putInt("SongTime", playback.offset(player.server.overworld().getGameTime()) / 20);
            tag.putInt("SongLength", (playback.length + 19) / 20);
        }
    }

    static void tick(MinecraftServer server) {
        PdaMusic state = SERVERS.get(server);
        if (state == null || state.playing.isEmpty()) return;
        long now = server.overworld().getGameTime();
        for (UUID id : java.util.List.copyOf(state.playing.keySet())) {
            ServerPlayer emitter = server.getPlayerList().getPlayer(id);
            Playback playback = state.playing.get(id);
            if (emitter == null || !emitter.isAlive() || emitter.isSpectator() || emitter.getId() != playback.emitter
                    || !emitter.level().dimension().equals(playback.dimension)
                    || !PdaProfile.get(emitter).has(emitter, FlashDrive.Driver.MP3)) {
                state.playing.remove(id);
                silence(server, playback);
            } else if (playback.paused < 0) {
                if (playback.offset(now) >= playback.length) state.next(emitter, 1, true);
                else updateListeners(server, emitter, playback, now);
            }
        }
    }

    private static void updateListeners(MinecraftServer server, ServerPlayer emitter, Playback playback, long now) {
        var profile = PdaProfile.get(emitter);
        int volume = profile.volume(emitter);
        int range = profile.hasSensor(emitter, FlashDrive.Sensor.AMPLIFIER) ? 3 + volume * 29 / 100 : 3;
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            UUID id = viewer.getUUID();
            boolean inRange = viewer.isAlive() && viewer.level() == emitter.level()
                    && viewer.distanceToSqr(emitter) < range * range;
            if (inRange) {
                if (playback.listeners.add(id) || playback.volume != volume || playback.range != range) {
                    PacketDistributor.sendToPlayer(viewer, new Audio(playback.emitter, playback.sequence,
                            playback.sound, volume, playback.offset(now), range));
                }
            } else if (playback.listeners.remove(id)) {
                PacketDistributor.sendToPlayer(viewer, new Audio(playback.emitter, playback.sequence, "", 0, 0, 3));
            }
        }
        playback.volume = volume;
        playback.range = range;
    }
}
