package dev.raidstormfall;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class PlayerCensor extends SavedData {
    private static final Factory<PlayerCensor> FACTORY = new Factory<>(PlayerCensor::new, PlayerCensor::load, null);
    private final Map<UUID, Mark> marked = new HashMap<>();

    enum Style {
        OFF, CLASSIC, GAZE;

        static Style read(int value) {
            return switch (value) {
                case 1 -> CLASSIC;
                case 2 -> GAZE;
                default -> OFF;
            };
        }
    }

    private record Mark(long until, Style style) {}

    record Sync(UUID target, Style style) implements CustomPacketPayload {
        static final Type<Sync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "player_censor"));
        static final StreamCodec<FriendlyByteBuf, Sync> CODEC = StreamCodec.of((buf, value) -> {
            buf.writeUUID(value.target());
            buf.writeByte(value.style().ordinal());
        }, buf -> new Sync(buf.readUUID(), Style.read(buf.readUnsignedByte())));
        @Override public Type<Sync> type() { return TYPE; }
    }

    static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("2").playToClient(Sync.TYPE, Sync.CODEC, (packet, context) -> PlayerCensorLayer.sync(packet));
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidcensor").requires(source -> source.hasPermission(2))
                .executes(c -> toggle(c.getSource()))
                .then(enable("on", Style.CLASSIC))
                .then(enable("gaze", Style.GAZE))
                .then(Commands.literal("off")
                        .executes(c -> change(c.getSource(), List.of(c.getSource().getPlayerOrException()), Style.OFF, 0))
                        .then(Commands.argument("players", EntityArgument.players())
                                .executes(c -> change(c.getSource(), EntityArgument.getPlayers(c, "players"), Style.OFF, 0)))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> enable(String name, Style style) {
        return Commands.literal(name)
                .executes(c -> change(c.getSource(), List.of(c.getSource().getPlayerOrException()), style, -1))
                .then(Commands.argument("players", EntityArgument.players())
                        .executes(c -> change(c.getSource(), EntityArgument.getPlayers(c, "players"), style, -1))
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 86400))
                                .executes(c -> change(c.getSource(), EntityArgument.getPlayers(c, "players"),
                                        style, IntegerArgumentType.getInteger(c, "seconds")))));
    }

    private static PlayerCensor get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_player_censor");
    }

    private static int toggle(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        return change(source, List.of(player),
                get(player.server).style(player) == Style.OFF ? Style.CLASSIC : Style.OFF, -1);
    }

    private static int change(CommandSourceStack source, Collection<ServerPlayer> players, Style style, int seconds) {
        var server = source.getServer();
        var data = get(server);
        long expires = seconds < 0 ? Long.MAX_VALUE : server.overworld().getGameTime() + seconds * 20L;
        for (var player : players) {
            if (style == Style.OFF) data.marked.remove(player.getUUID());
            else data.marked.put(player.getUUID(), new Mark(expires, style));
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new Sync(player.getUUID(), style));
        }
        data.setDirty();
        source.sendSuccess(() -> UiText.component(style == Style.OFF ? "censor.off" : style == Style.GAZE ? "censor.gaze" : "censor.on", players.size()), false);
        return players.size();
    }

    private Style style(ServerPlayer player) {
        Mark mark = marked.get(player.getUUID());
        return mark != null && mark.until() > player.server.overworld().getGameTime() ? mark.style() : Style.OFF;
    }

    static void syncSelf(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new Sync(player.getUUID(), get(player.server).style(player)));
    }

    static void tracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer target)
            PacketDistributor.sendToPlayer(viewer, new Sync(target.getUUID(), get(viewer.server).style(target)));
    }

    static void tick(MinecraftServer server) {
        long time = server.overworld().getGameTime();
        if (time % 5 != 0) return;
        var data = get(server);
        var iterator = data.marked.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getValue().until() > time) continue;
            var target = server.getPlayerList().getPlayer(entry.getKey());
            if (target != null) PacketDistributor.sendToPlayersTrackingEntityAndSelf(target, new Sync(target.getUUID(), Style.OFF));
            iterator.remove();
            data.setDirty();
        }
    }

    private static PlayerCensor load(CompoundTag root, HolderLookup.Provider access) {
        var data = new PlayerCensor();
        for (Tag entry : root.getList("Players", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) entry;
            if (!row.hasUUID("Id")) continue;
            Style style = row.contains("Style", Tag.TAG_ANY_NUMERIC) ? Style.read(row.getByte("Style")) : Style.CLASSIC;
            if (style != Style.OFF) data.marked.put(row.getUUID("Id"), new Mark(row.getLong("Until"), style));
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider access) {
        var list = new ListTag();
        marked.forEach((id, mark) -> {
            var row = new CompoundTag();
            row.putUUID("Id", id);
            row.putLong("Until", mark.until());
            row.putByte("Style", (byte) mark.style().ordinal());
            list.add(row);
        });
        root.put("Players", list);
        return root;
    }
}
