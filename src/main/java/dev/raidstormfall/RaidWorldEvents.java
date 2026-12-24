package dev.raidstormfall;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Direction;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class RaidWorldEvents {
    static final int ECLIPSE = 1, STORM = 2, TOXIC_STORM = 3;
    private static final String KIND = "RaidStormfallWorldEvent", START = "RaidStormfallWorldEventStart",
            END = "RaidStormfallWorldEventEnd";
    private static final Direction[] WALLS = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    private static final int TOXIN_GAIN = 10;

    record State(int kind, long start, long end) implements CustomPacketPayload {
        static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "world_event"));
        static final StreamCodec<ByteBuf, State> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, State::kind, ByteBufCodecs.VAR_LONG, State::start,
                ByteBufCodecs.VAR_LONG, State::end, State::new);
        @Override public Type<State> type() { return TYPE; }
    }

    private static State state(MinecraftServer server) {
        RaidState raid = RaidState.get(server);
        return new State(raid.worldEvent, raid.worldEventStart, raid.worldEventEnd);
    }

    static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(State.TYPE, State.CODEC, (packet, context) -> RaidWorldEventClient.receive(packet));
    }

    static void sync(ServerPlayer player) { PacketDistributor.sendToPlayer(player, state(player.server)); }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidevent").requires(s -> s.hasPermission(2))
                .then(start("eclipse", ECLIPSE))
                .then(start("storm", STORM))
                .then(start("toxic_storm", TOXIC_STORM))
                .then(Commands.literal("stop").executes(c -> set(c.getSource(), 0, 0))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> start(String id, int kind) {
        return Commands.literal(id).executes(c -> set(c.getSource(), kind, 120))
                .then(Commands.argument("seconds", IntegerArgumentType.integer(5, 7200))
                        .executes(c -> set(c.getSource(), kind, IntegerArgumentType.getInteger(c, "seconds"))));
    }

    private static int set(CommandSourceStack source, int kind, int seconds) {
        var server = source.getServer();
        var raid = RaidState.get(server);
        long now = server.overworld().getGameTime();
        raid.worldEvent = kind;
        raid.worldEventStart = now;
        raid.worldEventEnd = kind == 0 ? now : now + seconds * 20L;
        raid.setDirty();
        for (var player : server.getPlayerList().getPlayers()) sync(player);
        String key = switch (kind) {
            case ECLIPSE -> "eclipse";
            case STORM -> "storm";
            case TOXIC_STORM -> "toxic_storm";
            default -> "stop";
        };
        source.sendSuccess(() -> UiText.component("world_event." + key, seconds), false);
        return 1;
    }

    static void load(RaidState state, net.minecraft.nbt.CompoundTag nbt) {
        state.worldEvent = nbt.getInt(KIND);
        state.worldEventStart = nbt.getLong(START);
        state.worldEventEnd = nbt.getLong(END);
    }

    static void save(RaidState state, net.minecraft.nbt.CompoundTag nbt) {
        nbt.putInt(KIND, state.worldEvent);
        nbt.putLong(START, state.worldEventStart);
        nbt.putLong(END, state.worldEventEnd);
    }

    static int toxinGain(ServerPlayer player, long now) {
        if (!player.level().dimension().equals(Level.OVERWORLD)) return 0;
        var state = RaidState.get(player.server);
        if (state.worldEvent != TOXIC_STORM || now >= state.worldEventEnd) return 0;
        Vec3 eyes = player.getEyePosition();
        if (blocked(player, eyes, eyes.add(0, 10, 0))) return 0;
        for (Direction side : WALLS) {
            Vec3 edge = eyes.relative(side, 10);
            // A wall has to cover the player at head and chest height.
            if (!blocked(player, eyes, edge) || !blocked(player, eyes.add(0, -.55, 0), edge.add(0, -.55, 0))) {
                return TOXIN_GAIN;
            }
        }
        return 0;
    }

    private static boolean blocked(ServerPlayer player, Vec3 from, Vec3 to) {
        return player.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                .getType() == HitResult.Type.BLOCK;
    }
}
