package dev.raidstormfall;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class OperationsMenu {
    private static final String SESSION = "RaidStormfallOperationsScreen";

    record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "operations_view"));
        static final StreamCodec<FriendlyByteBuf, View> CODEC =
                StreamCodec.of((buf, view) -> buf.writeNbt(view.data), buf -> new View(read(buf, 262144)));
        @Override public Type<View> type() { return TYPE; }
    }

    record Edit(int kind, int revision, boolean delete, CompoundTag data) implements CustomPacketPayload {
        static final Type<Edit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "operations_edit"));
        static final StreamCodec<FriendlyByteBuf, Edit> CODEC = StreamCodec.of((buf, edit) -> {
            buf.writeVarInt(edit.kind);
            buf.writeVarInt(edit.revision);
            buf.writeBoolean(edit.delete);
            buf.writeNbt(edit.data);
        }, buf -> new Edit(buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), read(buf, 8192)));
        @Override public Type<Edit> type() { return TYPE; }
    }

    private static CompoundTag read(FriendlyByteBuf buf, int limit) {
        var tag = buf.readNbt(net.minecraft.nbt.NbtAccounter.create(limit));
        return tag instanceof CompoundTag compound ? compound : new CompoundTag();
    }

    static void network(RegisterPayloadHandlersEvent event) {
        var packets = event.registrar("1");
        packets.playToClient(View.TYPE, View.CODEC, (packet, context) -> OperationsScreen.receive(packet.data));
        packets.playToServer(Edit.TYPE, Edit.CODEC, (packet, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || !player.hasPermissions(2) || !player.isAlive()
                    || packet.kind < 0 || packet.kind > RaidOperations.ZONES
                    || player.getPersistentData().getInt(SESSION) != packet.kind + 1) return;
            var settings = RaidOperations.get(player.server);
            String status = settings.change(packet.kind, packet.revision, packet.data, packet.delete, player);
            PacketDistributor.sendToPlayer(player, new View(settings.view(packet.kind, player, status, false)));
        });
    }

    static void commands(RegisterCommandsEvent event) {
        register(event, "raidscanners", RaidOperations.SCANS);
        event.getDispatcher().register(Commands.literal("raidscanners").requires(source -> source.hasPermission(2))
                .then(Commands.literal("run").then(Commands.argument("preset", StringArgumentType.string())
                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                RaidOperations.get(ctx.getSource().getServer()).scannerNames(), builder))
                        .executes(ctx -> RaidOperations.get(ctx.getSource().getServer()).runPreset(ctx.getSource(),
                                StringArgumentType.getString(ctx, "preset"))))));
        register(event, "raidrockets", RaidOperations.ROCKETS);
        register(event, "raidmissilezone", RaidOperations.ZONES);
        event.getDispatcher().register(Commands.literal("raidmissilezone").requires(source -> source.hasPermission(2))
                .then(Commands.literal("list").executes(c ->
                        RaidOperations.get(c.getSource().getServer()).listZones(c.getSource())))
                .then(zoneToggle("enable", true))
                .then(zoneToggle("disable", false)));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack>
            zoneToggle(String command, boolean enabled) {
        return Commands.literal(command).then(Commands.argument("id", net.minecraft.commands.arguments.UuidArgument.uuid())
                .executes(c -> RaidOperations.get(c.getSource().getServer()).enableZone(c.getSource(),
                        net.minecraft.commands.arguments.UuidArgument.getUuid(c, "id"), enabled)));
    }

    private static void register(RegisterCommandsEvent event, String command, int kind) {
        event.getDispatcher().register(Commands.literal(command).requires(source -> source.hasPermission(2)).executes(ctx -> {
            ServerPlayer player = ctx.getSource().getPlayerOrException();
            player.getPersistentData().putInt(SESSION, kind + 1);
            PacketDistributor.sendToPlayer(player, new View(RaidOperations.get(player.server).view(kind, player, "", true)));
            return 1;
        }));
    }
}
