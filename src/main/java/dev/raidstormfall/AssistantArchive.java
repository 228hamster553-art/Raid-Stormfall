package dev.raidstormfall;

import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class AssistantArchive {
    private static final String PREFIX = "raidstormfall.ui.assistant.";
    private static final String PROFILE = "AssistantSeen";
    private static final String MINUTES = "raid_minutes/";
    private static final java.util.List<String> LINES = java.util.List.of(
            "intercept", "lift_signal", "danger", "scanner", "blast",
            "toxin", "emp", "water", "lift_called", "fm_detected",
            "raid_minutes/40", "raid_minutes/30", "raid_minutes/20", "raid_minutes/10", "raid_minutes/5",
            "team_invited", "team_kicked", "team_leader", "hound_found", "hound_failed",
            "hound_complete");
    private static final Set<String> IDS = Set.copyOf(LINES);
    private static final Map<ServerPlayer, Map<String, Long>> OFFERED = new WeakHashMap<>();

    record Seen(String id) implements CustomPacketPayload {
        static final Type<Seen> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "assistant_seen"));
        static final StreamCodec<ByteBuf, Seen> CODEC = ByteBufCodecs.stringUtf8(48).map(Seen::new, Seen::id);
        @Override public Type<Seen> type() { return TYPE; }
    }

    static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(Seen.TYPE, Seen.CODEC, (packet, context) -> {
            if (context.player() instanceof ServerPlayer player) recordSeen(player, packet.id);
        });
    }

    static String id(Component message) {
        if (!(message.getContents() instanceof TranslatableContents contents)
                || !contents.getKey().startsWith(PREFIX)) return "";
        String id = contents.getKey().substring(PREFIX.length());
        if (id.equals("raid_minutes") && contents.getArgs().length == 1) {
            Object value = contents.getArgs()[0];
            String number = value instanceof Component arg ? arg.getString() : String.valueOf(value);
            try {
                id = MINUTES + new java.math.BigDecimal(number).intValueExact();
            } catch (NumberFormatException | ArithmeticException invalid) {
                return "";
            }
        }
        return IDS.contains(id) ? id : "";
    }

    static int soundNumber(String id) { return LINES.indexOf(id) + 1; }

    static int unlockAll(ServerPlayer player) {
        var profiles = PdaProfile.get(player);
        var profile = profiles.player(player);
        var seen = profile.getList(PROFILE, Tag.TAG_STRING);
        for (String id : LINES.reversed()) {
            var entry = StringTag.valueOf(id);
            if (!seen.contains(entry)) seen.add(entry);
        }
        profile.put(PROFILE, seen);
        profiles.setDirty();
        return LINES.size();
    }

    static Component line(String id) {
        if (!IDS.contains(id)) return Component.empty();
        if (id.startsWith(MINUTES)) {
            return UiText.component("assistant.raid_minutes", id.substring(MINUTES.length()));
        }
        return UiText.component("assistant." + id);
    }

    static void offer(ServerPlayer player, Component line) {
        String id = id(line);
        if (id.isEmpty()) return;
        var profiles = PdaProfile.get(player);
        if (profiles.player(player).getList(PROFILE, Tag.TAG_STRING).contains(StringTag.valueOf(id))) return;
        OFFERED.computeIfAbsent(player, ignored -> new HashMap<>()).put(id, player.server.overworld().getGameTime() + 1200);
    }

    private static void recordSeen(ServerPlayer player, String id) {
        var pending = OFFERED.get(player);
        if (pending == null) return;
        Long until = pending.remove(id);
        if (pending.isEmpty()) OFFERED.remove(player);
        if (until == null || until < player.server.overworld().getGameTime()) return;
        var profiles = PdaProfile.get(player);
        var profile = profiles.player(player);
        var seen = profile.getList(PROFILE, Tag.TAG_STRING);
        var entry = StringTag.valueOf(id);
        if (seen.contains(entry)) return;
        seen.add(entry);
        profile.put(PROFILE, seen);
        profiles.setDirty();
    }

    static void write(ServerPlayer player, CompoundTag snapshot) {
        var seen = PdaProfile.get(player).player(player).getList(PROFILE, Tag.TAG_STRING);
        var recent = new ListTag();
        for (int i = seen.size() - 1; i >= 0; i--) {
            String id = seen.getString(i);
            if (IDS.contains(id)) recent.add(StringTag.valueOf(id));
        }
        snapshot.put("AssistantRows", recent);
        snapshot.putInt("AssistantTotal", IDS.size());
    }
}
