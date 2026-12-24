package dev.raidstormfall;

import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid = RaidStormfall.ID)
public final class VoiceChat {
    static final int RANGE = 32;
    private static final double BLOCK_AT = 3.0 - 1e-6;
    private static final Map<MinecraftServer, Map<UUID, Talker>> SERVERS = new WeakHashMap<>();
    private static final StreamCodec<ByteBuf, byte[]> AUDIO = ByteBufCodecs.byteArray(VoiceCodec.BYTES);
    private static final StreamCodec<ByteBuf, Vec3> POSITION = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, Vec3::x, ByteBufCodecs.DOUBLE, Vec3::y, ByteBufCodecs.DOUBLE, Vec3::z, Vec3::new);

    record Input(byte[] audio, boolean radio) implements CustomPacketPayload {
        static final Type<Input> TYPE = new Type<>(id("voice_input"));
        static final StreamCodec<ByteBuf, Input> CODEC = StreamCodec.composite(AUDIO, Input::audio, ByteBufCodecs.BOOL, Input::radio, Input::new);
        @Override public Type<Input> type() { return TYPE; }
    }

    record Output(int speaker, Vec3 position, int obstruction, byte[] audio) implements CustomPacketPayload {
        static final Type<Output> TYPE = new Type<>(id("voice_output"));
        static final StreamCodec<ByteBuf, Output> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Output::speaker, POSITION, Output::position,
                ByteBufCodecs.VAR_INT, Output::obstruction, AUDIO, Output::audio, Output::new);
        @Override public Type<Output> type() { return TYPE; }
    }

    private static final class Talker {
        final Map<UUID, Integer> listeners = new HashMap<>();
        long checkedTick = Long.MIN_VALUE;
        long lastSpoke;
        long lastBudget = System.nanoTime();
        double allowance = 8;
        int entity;
        boolean halted, radio;

        boolean allowFrame() {
            long now = System.nanoTime();
            allowance = Math.min(8, allowance + (now - lastBudget) * 55e-9);
            lastBudget = now;
            if (allowance < 1) return false;
            allowance--;
            return true;
        }
    }

    private static ResourceLocation id(String key) { return ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, key); }

    @EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Network {
        @SubscribeEvent
        public static void register(RegisterPayloadHandlersEvent event) {
            VoiceChat.register(event);
        }
    }

    private static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("2");
        registrar.playToServer(Input.TYPE, Input.CODEC, (packet, context) -> {
            if (context.player() instanceof ServerPlayer player && player.isAlive() && !player.isSpectator()) {
                handle(player, packet.audio(), packet.radio());
            }
        });
        registrar.playToClient(Output.TYPE, Output.CODEC, (packet, context) -> VoiceClient.receive(packet));
    }

    private static void handle(ServerPlayer speaker, byte[] audio, boolean radio) {
        if (audio.length != VoiceCodec.BYTES && audio.length != 0) return;
        var talkers = SERVERS.computeIfAbsent(speaker.server, ignored -> new HashMap<>());
        Talker state = talkers.computeIfAbsent(speaker.getUUID(), ignored -> new Talker());
        if (!state.allowFrame()) return;
        long tick = speaker.server.overworld().getGameTime();
        if (state.entity != speaker.getId()) {
            close(speaker.server, state);
            state.entity = speaker.getId();
            state.checkedTick = Long.MIN_VALUE;
        }
        if (audio.length == 0) {
            state.halted = true;
            return;
        }
        if (state.radio != radio) {
            close(speaker.server, state);
            state.radio = radio;
            state.checkedTick = Long.MIN_VALUE;
        }
        state.halted = false;
        state.lastSpoke = tick;
        if (state.checkedTick != tick) refresh(speaker, state, tick);
        Vec3 position = speaker.getEyePosition();
        state.listeners.forEach((id, obstruction) -> {
            ServerPlayer viewer = speaker.server.getPlayerList().getPlayer(id);
            if (viewer == null) return;
            if (state.radio && (!radioReady(speaker) || !radioReady(viewer) || viewer.serverLevel() != speaker.serverLevel()
                    || viewer.distanceToSqr(speaker) > 600 * 600 || PdaRadio.frequency(speaker) != PdaRadio.frequency(viewer))) return;
            PacketDistributor.sendToPlayer(viewer, new Output(state.entity, position, obstruction, audio));
        });
    }

    private static boolean radioReady(ServerPlayer player) {
        var profile = PdaProfile.get(player);
        return !PdaInterference.active(player) && profile.has(player, FlashDrive.Driver.FM)
                && profile.hasSensor(player, FlashDrive.Sensor.HEADSET);
    }

    static boolean passesWall(double depth) { return depth < BLOCK_AT; }

    private static void refresh(ServerPlayer speaker, Talker state, long tick) {
        state.checkedTick = tick;
        Map<UUID, Integer> allowed = new HashMap<>();
        Vec3 from = speaker.getEyePosition();
        for (ServerPlayer viewer : speaker.server.getPlayerList().getPlayers()) {
            if (viewer == speaker || !viewer.isAlive() || viewer.isSpectator()
                    || viewer.serverLevel() != speaker.serverLevel()) continue;
            double distance = viewer.distanceToSqr(speaker);
            if (state.radio) {
                if (distance <= 600 * 600 && radioReady(speaker) && radioReady(viewer)
                        && PdaRadio.frequency(speaker) == PdaRadio.frequency(viewer)) {
                    allowed.put(viewer.getUUID(), -1 - (int) Math.round(Math.sqrt(distance) / 6));
                }
                continue;
            }
            if (distance >= RANGE * RANGE) continue;
            double depth = SpeechOcclusion.wallDepth(speaker.serverLevel(), from, viewer.getEyePosition(), BLOCK_AT);
            if (passesWall(depth)) allowed.put(viewer.getUUID(), (int) Math.round(depth * 100));
        }
        state.listeners.keySet().stream().filter(id -> !allowed.containsKey(id))
                .forEach(id -> mute(speaker.server, id, state.entity));
        state.listeners.clear();
        state.listeners.putAll(allowed);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        var talkers = SERVERS.get(server);
        if (talkers == null) return;
        long tick = server.overworld().getGameTime();
        Iterator<Map.Entry<UUID, Talker>> entries = talkers.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            Talker state = entry.getValue();
            ServerPlayer speaker = server.getPlayerList().getPlayer(entry.getKey());
            if (speaker == null || !speaker.isAlive() || speaker.getId() != state.entity || !state.listeners.isEmpty() && tick - state.lastSpoke >= (state.halted ? 8 : 12)) {
                close(server, state);
                entries.remove();
            } else if (tick - state.lastSpoke >= 40) {
                entries.remove();
            } else if (state.checkedTick != tick) {
                // In-flight audio must be muted if either player moves behind a wall during a pause.
                refresh(speaker, state, tick);
            }
        }
    }

    private static void close(MinecraftServer server, Talker state) {
        state.listeners.keySet().forEach(id -> mute(server, id, state.entity));
        state.listeners.clear();
    }

    private static void mute(MinecraftServer server, UUID id, int speaker) {
        ServerPlayer viewer = server.getPlayerList().getPlayer(id);
        if (viewer != null) PacketDistributor.sendToPlayer(viewer, new Output(speaker, Vec3.ZERO, 0, new byte[0]));
    }
}
