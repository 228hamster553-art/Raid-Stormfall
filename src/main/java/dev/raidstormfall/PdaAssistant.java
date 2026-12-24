package dev.raidstormfall;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

final class PdaAssistant {
    private static final String WATER_RAID = "AssistantWaterRaid";

    static boolean enabled(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || PdaInterference.active(player)) return false;
        var profile = PdaProfile.get(player).player(player);
        return profile.getBoolean("AssistantInstalled") && profile.getInt("AssistantEnabled") == 1;
    }

    static Component text(String key, Object... args) {
        return UiText.component("assistant." + key, args);
    }

    static void alert(ServerPlayer player, String key) {
        if (enabled(player)) assistant(player, text(key));
    }

    static Component danger(ServerPlayer player, Component fallback) {
        if (!enabled(player)) return fallback;
        Component line = text("danger");
        AssistantArchive.offer(player, line);
        return line;
    }

    static void onRaidTick(ServerPlayer player, long remaining) {
        if (!player.serverLevel().dimension().equals(Level.OVERWORLD) || remaining % 1200 != 0) return;
        long minutes = remaining / 1200;
        if (minutes == 40 || minutes == 30 || minutes == 20 || minutes == 10 || minutes == 5) {
            if (!enabled(player)) return;
            long raid = RaidState.get(player.server).serial;
            var data = player.getPersistentData();
            String key = "AssistantClock" + minutes;
            if (data.getLong(key) == raid) return;
            data.putLong(key, raid);
            assistant(player, text("raid_minutes", minutes));
        }
    }

    static void toxicWater(ServerPlayer player) {
        if (!enabled(player)) return;
        RaidState raid = RaidState.get(player.server);
        var data = player.getPersistentData();
        if (raid.deadline <= player.server.overworld().getGameTime() || !raid.participants.contains(player.getUUID())
                || data.getLong(WATER_RAID) == raid.serial) return;
        data.putLong(WATER_RAID, raid.serial);
        assistant(player, text("water"));
    }

    static void assistant(ServerPlayer player, Component text) {
        AssistantArchive.offer(player, text);
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new HudNotices.Message(HudNotices.ASSISTANT, 0, text));
    }

    static void rocket(ServerPlayer target, RaidOperations.Kind kind) {
        String key = switch (kind) {
            case BLAST -> "blast";
            case TOXIN -> "toxin";
            case EMP -> "emp";
            default -> null;
        };
        if (key != null) alert(target, key);
    }
}
