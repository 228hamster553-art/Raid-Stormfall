package dev.raidstormfall;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringUtil;

final class PdaRadio extends SavedData {
    private record Message(String callSign, String text) {}
    static final int MAX_MESSAGES = 150;
    private static final Factory<PdaRadio> FACTORY = new Factory<>(PdaRadio::new, PdaRadio::load, null);
    static final int LOW = 2900, HIGH = 29900;
    private final Map<Integer, ArrayDeque<Message>> channels = new HashMap<>();
    private final Map<UUID, Long> nextMessage = new HashMap<>();

    static boolean valid(int value) { return value >= LOW && value <= HIGH; }

    private static int legacy(int slot) { return LOW + Math.clamp(slot, 0, 14) * (HIGH - LOW) / 14; }

    static String label(int value) {
        return String.format(java.util.Locale.ROOT, "%d,%02d", value / 100, value % 100);
    }

    static PdaRadio get(MinecraftServer server) { return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_fm"); }

    static int frequency(ServerPlayer player) {
        int value = PdaProfile.get(player).player(player).getInt("Frequency");
        return valid(value) ? value : legacy(value);
    }

    void logout(ServerPlayer player) { nextMessage.remove(player.getUUID()); }

    void send(ServerPlayer player, int frequency, String text) {
        if (frequency != frequency(player)) return;
        String clean = StringUtil.filterText(text).strip();
        if (clean.isEmpty() || clean.length() > 160) return;
        long now = player.server.overworld().getGameTime();
        if (now < nextMessage.getOrDefault(player.getUUID(), 0L)) return;
        nextMessage.put(player.getUUID(), now + 20);
        var channel = channels.computeIfAbsent(frequency, ignored -> new ArrayDeque<>());
        if (channel.size() == MAX_MESSAGES) channel.removeFirst();
        channel.addLast(new Message(PdaProfile.get(player).callSign(player), clean));
        setDirty();
    }

    ListTag messages(int frequency) {
        var list = new ListTag();
        var channel = channels.get(frequency);
        if (channel == null) return list;
        for (Message message : channel) {
            var row = new CompoundTag();
            row.putString("From", message.callSign);
            row.putString("Text", message.text);
            list.add(row);
        }
        return list;
    }

    private static PdaRadio load(CompoundTag tag, HolderLookup.Provider registries) {
        PdaRadio radio = new PdaRadio();
        var old = tag.getList("Channels", Tag.TAG_LIST);
        for (int i = 0; i < Math.min(15, old.size()); i++) radio.restore(legacy(i), old.getList(i));
        for (Tag entry : tag.getList("Frequencies", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) entry;
            if (valid(row.getInt("Frequency"))) radio.restore(row.getInt("Frequency"), row.getList("Messages", Tag.TAG_COMPOUND));
        }
        return radio;
    }

    private void restore(int frequency, ListTag messages) {
        if (messages.isEmpty()) return;
        var channel = new ArrayDeque<Message>();
        for (int j = Math.max(0, messages.size() - MAX_MESSAGES); j < messages.size(); j++) {
            var row = messages.getCompound(j);
            channel.addLast(new Message(row.getString("From"), row.getString("Text")));
        }
        channels.put(frequency, channel);
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var list = new ListTag();
        channels.keySet().stream().sorted().forEach(frequency -> {
            var row = new CompoundTag();
            row.putInt("Frequency", frequency);
            row.put("Messages", messages(frequency));
            list.add(row);
        });
        tag.put("Frequencies", list);
        return tag;
    }
}
