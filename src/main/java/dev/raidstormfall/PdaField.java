package dev.raidstormfall;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class PdaField {
    private static final long COOLDOWN = 3_600_000;
    private static final Map<MinecraftServer, Map<UUID, Device>> SERVERS = new WeakHashMap<>();
    private static final int CALIBRATION_TICKS = 56;
    static final double CALIBRATION_RADIUS = .19;
    private static final int CALIBRATION_HITS = 18;
    private static final String[] PACKETS = {
            "ALPHA/FIELD/READY", "RELAY/POWER/STABLE", "SOUTH/BEACON/ACTIVE", "RADIO/SIGNAL/LOCKED"
    };

    record Visual(CompoundTag data) implements CustomPacketPayload {
        static final Type<Visual> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "pda_field"));
        static final StreamCodec<FriendlyByteBuf, Visual> CODEC = StreamCodec.of(
                (buf, packet) -> buf.writeNbt(packet.data), buf -> {
                    var tag = buf.readNbt();
                    return new Visual(tag == null ? new CompoundTag() : tag);
                });
        @Override public Type<Visual> type() { return TYPE; }
    }

    private record Trace(double x, double y, double z, long expires) {}
    private record Signal(int frequency, String code) {}
    private static final class Device {
        final Map<Integer, Signal> signals = new LinkedHashMap<>();
        final Set<Integer> known = new HashSet<>();
        final ArrayList<Trace> traces = new ArrayList<>();
        long nextGuess, phaseStart, lastSample;
        int choice = -1, reveal = -1, exact = -1, partial, serial, selectedSignal;
        String signalStatus = "";
        int phase, packet, seed, hits;
        boolean hold;
        UUID target;
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;
        long trackStart, trackEnd;
        int targetEntity = -1;
        CompoundTag lastVisual = new CompoundTag();
    }

    static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Visual.TYPE, Visual.CODEC, (packet, context) -> FieldEffects.receive(packet.data));
    }

    private static Device get(ServerPlayer player) {
        return SERVERS.computeIfAbsent(player.server, ignored -> new HashMap<>())
                .computeIfAbsent(player.getUUID(), ignored -> new Device());
    }

    private static boolean has(ServerPlayer player, FlashDrive.Driver driver) {
        return PdaProfile.get(player).has(player, driver);
    }

    private static long now(ServerPlayer player) { return player.server.overworld().getGameTime(); }
    private static CompoundTag profile(ServerPlayer player) { return PdaProfile.get(player).player(player); }

    static void actions(ServerPlayer player, String kind, int value, String text) {
        if (kind.startsWith("team_")) {
            PdaTeams.get(player.server).act(player, kind.substring(5), text);
        } else if (kind.startsWith("sniff_") && has(player, FlashDrive.Driver.INTERCEPTOR)) {
            sniff(player, kind, value, text);
        } else if (kind.startsWith("hound_") && has(player, FlashDrive.Driver.HOUND)) {
            hound(player, kind, value, text);
        }
    }

    private static void look(ServerPlayer player, Device device) {
        var present = new HashSet<Integer>();
        for (ServerPlayer other : player.serverLevel().players()) {
            if (other != player && other.isAlive() && !other.isSpectator() && other.distanceToSqr(player) <= 120 * 120
                    && !PdaInterference.active(other) && has(other, FlashDrive.Driver.FM)) present.add(PdaRadio.frequency(other));
        }
        device.signals.values().removeIf(signal -> !present.contains(signal.frequency));
        for (int frequency : present) {
            if (device.signals.values().stream().anyMatch(signal -> signal.frequency == frequency)) continue;
            StringBuilder code = new StringBuilder(3);
            // A restricted alphabet keeps the password short enough to solve with position clues.
            for (int i = 0; i < 3; i++) code.append((char) ('0' + player.getRandom().nextInt(6)));
            device.signals.put(++device.serial, new Signal(frequency, code.toString()));
            if (device.known.add(frequency)) PdaAssistant.alert(player, "fm_detected");
        }
    }

    private static void sniff(ServerPlayer player, String action, int value, String text) {
        Device d = get(player);
        if (action.equals("sniff_select") && d.signals.containsKey(value)) {
            d.choice = value;
            d.reveal = -1;
            d.exact = -1;
            d.signalStatus = "";
            return;
        }
        if (!action.equals("sniff_guess") || value != d.choice || now(player) < d.nextGuess) return;
        look(player, d);
        Signal current = d.signals.get(value);
        if (current == null) { d.signalStatus = "signal_lost"; return; }
        String guess = text.strip().toUpperCase(java.util.Locale.ROOT);
        if (!guess.matches("[0-5]{3}")) { d.signalStatus = "bad_password"; return; }
        d.nextGuess = now(player) + 10;
        int exact = 0;
        int[] actual = new int[6], tried = new int[6];
        for (int i = 0; i < 3; i++) {
            if (guess.charAt(i) == current.code.charAt(i)) exact++;
            else {
                actual[current.code.charAt(i) - '0']++;
                tried[guess.charAt(i) - '0']++;
            }
        }
        int elsewhere = 0;
        for (int i = 0; i < actual.length; i++) elsewhere += Math.min(actual[i], tried[i]);
        d.exact = exact;
        d.partial = elsewhere;
        d.signalStatus = "";
        if (exact == 3) d.reveal = current.frequency;
    }

    static double marker(int seed, long age) {
        return .5 + .30 * Math.sin(age * .12 + seed * .19);
    }

    private static void hound(ServerPlayer player, String action, int value, String text) {
        Device d = get(player);
        if (profile(player).getLong("HoundUntil") > System.currentTimeMillis()) return;
        switch (action) {
            case "hound_start" -> {
                if (d.phase != 0) return;
                d.packet = player.getRandom().nextInt(PACKETS.length);
                d.seed = player.getRandom().nextInt(10_000);
                d.phase = 1;
            }
            case "hound_decode" -> {
                if (d.phase != 1) return;
                if (!PACKETS[d.packet].replace("/", "").equals(text.toUpperCase(java.util.Locale.ROOT))) {
                    fail(player, d);
                    return;
                }
                d.phase = 2;
                d.phaseStart = now(player) + 40;
                d.lastSample = Long.MIN_VALUE;
                d.hits = 0;
            }
            case "hound_sample" -> {
                long time = now(player);
                long age = time - d.phaseStart;
                if (d.phase != 2 || value < 0 || value > 1000 || age < 0 || age >= CALIBRATION_TICKS
                        || d.lastSample == time || !text.equals(Integer.toString(d.seed))) return;
                d.lastSample = time;
                if (Math.abs(value / 1000.0 - marker(d.seed, age)) <= CALIBRATION_RADIUS) d.hits++;
            }
            case "hound_cancel" -> {
                if (d.phase == 1 || d.phase == 2) fail(player, d);
            }
            case "hound_fire" -> {
                if (d.phase != 3) return;
                PdaTeams groups = PdaTeams.get(player.server);
                var target = player.serverLevel().players().stream()
                        .filter(other -> other != player && other.isAlive() && !other.isSpectator()
                                && player.distanceToSqr(other) <= 32 * 32 && !groups.sameGroup(player.getUUID(), other.getUUID()))
                        .min(java.util.Comparator.comparingDouble(player::distanceToSqr)).orElse(null);
                if (target == null) {
                    HudNotices.send(player, UiText.component("module.no_target"));
                    return;
                }
                lock(player);
                d.phase = 0;
                d.target = target.getUUID();
                d.targetEntity = target.getId();
                d.trackStart = now(player);
                d.trackEnd = d.trackStart + 260;
                d.traces.clear();
                d.hold = true;
                var pos = target.position();
                target.level().playSound(null, pos.x, pos.y, pos.z, net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL.value(),
                        net.minecraft.sounds.SoundSource.PLAYERS, 2.4F, 0.65F);
                PdaAssistant.alert(player, "hound_found");
                visual(player, d);
            }
            default -> {}
        }
    }

    private static void fail(ServerPlayer player, Device device) {
        device.phase = 0;
        var profiles = PdaProfile.get(player);
        int failures = profile(player).getInt("HoundFailures") + 1;
        if (failures >= 3) {
            lock(player);
            PdaAssistant.alert(player, "hound_failed");
        } else profiles.setting(player, "HoundFailures", failures);
    }

    private static void lock(ServerPlayer player) {
        var profiles = PdaProfile.get(player);
        profile(player).putLong("HoundUntil", System.currentTimeMillis() + COOLDOWN);
        profiles.setting(player, "HoundFailures", 0);
    }

    static CompoundTag view(ServerPlayer player) {
        Device d = get(player);
        var tag = new CompoundTag();
        if (has(player, FlashDrive.Driver.INTERCEPTOR)) {
            var signals = new ListTag();
            for (int id : d.signals.keySet()) {
                var row = new CompoundTag();
                row.putInt("Id", id);
                signals.add(row);
            }
            tag.put("Signals", signals);
            tag.putInt("Choice", d.choice);
            tag.putInt("Reveal", d.reveal);
            tag.putInt("Exact", d.exact);
            tag.putInt("Partial", d.partial);
            tag.putString("SignalStatus", d.signalStatus);
        }
        if (has(player, FlashDrive.Driver.HOUND)) {
            tag.putInt("HoundPhase", d.phase);
            tag.putInt("Attempts", 3 - profile(player).getInt("HoundFailures"));
            tag.putLong("Cooldown", Math.max(0, (profile(player).getLong("HoundUntil") - System.currentTimeMillis() + 999) / 1000));
            if (d.phase == 1) {
                String[] words = PACKETS[d.packet].split("/");
                int shift = 1 + d.seed % 2;
                tag.putString("Fragments", words[shift] + " / " + words[(1 + shift) % 3] + " / " + words[(2 + shift) % 3]);
            } else if (d.phase == 2) {
                tag.putInt("Seed", d.seed);
                tag.putLong("PhaseStart", d.phaseStart);
                tag.putInt("Duration", CALIBRATION_TICKS);
            }
        }
        return tag;
    }

    static void tick(MinecraftServer server) {
        long time = server.overworld().getGameTime();
        var devices = SERVERS.get(server);
        PdaTeams groups = PdaTeams.get(server);
        if (devices != null && time % 40 == 0) devices.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Device d = get(player);
            if (d.dimension != player.level().dimension()) {
                d.dimension = player.level().dimension();
                d.signals.clear();
                d.known.clear();
                d.choice = -1;
                d.reveal = -1;
                d.traces.clear();
                d.lastVisual = new CompoundTag();
                if (d.target != null) PdaAssistant.alert(player, "hound_complete");
                d.target = null; d.targetEntity = -1; d.hold = false;
            }
            boolean usable = player.isAlive() && !player.isSpectator() && !PdaInterference.active(player);
            if (time % 20 == 0 && usable && has(player, FlashDrive.Driver.INTERCEPTOR)) look(player, d);
            if (d.phase == 2 && time >= d.phaseStart + CALIBRATION_TICKS) {
                if (usable && has(player, FlashDrive.Driver.HOUND) && d.hits >= CALIBRATION_HITS) d.phase = 3;
                else fail(player, d);
            }
            if (d.target != null) {
                var target = server.getPlayerList().getPlayer(d.target);
                if (time >= d.trackEnd || target == null || !target.isAlive() || target.serverLevel() != player.serverLevel()
                        || !usable || groups.sameGroup(player.getUUID(), target.getUUID())) {
                    d.target = null; d.targetEntity = -1;
                    if (d.hold) PdaAssistant.alert(player, "hound_complete");
                    d.hold = false;
                    visual(player, d);
                } else if (time >= d.trackStart + 60 && time % 5 == 0) {
                    Vec3 pos = target.position();
                    d.traces.add(new Trace(pos.x, pos.y + .08, pos.z, time + 600));
                }
            }
            if (time % 5 == 0) {
                d.traces.removeIf(trace -> trace.expires <= time);
                visual(player, d);
            }
        }
    }

    static void forget(ServerPlayer player) {
        var devices = SERVERS.get(player.server);
        if (devices != null) {
            Device d = devices.remove(player.getUUID());
            if (d != null && (d.phase == 1 || d.phase == 2)) fail(player, d);
        }
    }

    private static void visual(ServerPlayer player, Device d) {
        var tag = new CompoundTag();
        int[] team = PdaTeams.get(player.server).visible(player);
        if (team.length > 0) tag.putIntArray("Teammates", team);
        if (d.targetEntity >= 0 && now(player) < d.trackStart + 60) tag.putInt("Target", d.targetEntity);
        if (!d.traces.isEmpty()) {
            var traces = new ListTag();
            for (Trace trace : d.traces) {
                var point = new CompoundTag();
                point.putDouble("X", trace.x); point.putDouble("Y", trace.y); point.putDouble("Z", trace.z);
                traces.add(point);
            }
            tag.put("Traces", traces);
        }
        if (!tag.equals(d.lastVisual)) {
            d.lastVisual = tag;
            PacketDistributor.sendToPlayer(player, new Visual(tag));
        }
    }
}
