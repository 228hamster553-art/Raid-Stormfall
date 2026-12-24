package dev.raidstormfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class Notices {
    private static final String KEY = "RaidStormfallNotices";

    static boolean enabled(ServerPlayer player) { return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getBoolean(KEY); }

    static void send(ServerPlayer player, String message) {
        send(player, Component.literal(message));
    }

    static void send(ServerPlayer player, Component message) {
        if (enabled(player)) player.sendSystemMessage(message);
    }

    static void broadcast(MinecraftServer server, String message) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) send(player, message);
    }

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(commands());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> commands() {
        return Commands.literal("raidnotices")
                .executes(c -> status(c.getSource().getPlayerOrException()))
                .then(Commands.literal("on").executes(c -> set(c.getSource().getPlayerOrException(), true)))
                .then(Commands.literal("off").executes(c -> set(c.getSource().getPlayerOrException(), false)));
    }

    private static int set(ServerPlayer player, boolean enabled) {
        var data = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        data.putBoolean(KEY, enabled);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, data);
        return status(player);
    }

    private static int status(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("Служебные уведомления " + (enabled(player) ? "включены." : "выключены.")));
        return 1;
    }
}
