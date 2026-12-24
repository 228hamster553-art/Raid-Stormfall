package dev.raidstormfall;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

final class RaidState extends SavedData {
    private static final Factory<RaidState> FACTORY = new Factory<>(RaidState::new, RaidState::load, null);
    final Set<UUID> participants = new HashSet<>();
    final Set<UUID> expired = new HashSet<>();
    final Map<UUID, Long> cooldowns = new HashMap<>();
    // A disconnected player or restarted server requires a fresh physical elevator call.
    final Map<UUID, Raids.Call> calls = new HashMap<>();
    long deadline;
    boolean paused;
    boolean autoRollback = true;
    long started;
    long ended;
    long serial;
    int worldEvent;
    long worldEventStart, worldEventEnd;
    BlockPos elevator;
    boolean coordinatesInitialized;

    static RaidState get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_raid");
    }

    private static RaidState load(CompoundTag tag, HolderLookup.Provider registries) {
        RaidState data = new RaidState();
        RaidWorldEvents.load(data, tag);
        data.deadline = tag.getLong("Deadline");
        data.paused = tag.getBoolean("Paused") && data.deadline > 0;
        data.autoRollback = !tag.contains("AutoRollback") || tag.getBoolean("AutoRollback");
        data.started = tag.getLong("Started");
        data.coordinatesInitialized = tag.getBoolean("CoordinatesInitialized");
        data.ended = tag.getLong("Ended");
        // Older saves already in a raid did not have a serial.
        data.serial = Math.max(data.deadline > 0 ? 1L : 0L, tag.getLong("RaidSerial"));
        readIds(tag, "Participants", data.participants);
        readIds(tag, "Expired", data.expired);
        for (Tag entry : tag.getList("DeathCooldowns", Tag.TAG_COMPOUND)) {
            CompoundTag cooldown = (CompoundTag) entry;
            if (cooldown.hasUUID("Player")) {
                data.cooldowns.put(cooldown.getUUID("Player"), cooldown.getLong("Until"));
            }
        }
        if (tag.contains("Elevator", Tag.TAG_LONG)) {
            data.elevator = BlockPos.of(tag.getLong("Elevator"));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        RaidWorldEvents.save(this, tag);
        tag.putLong("Deadline", deadline);
        tag.putBoolean("Paused", paused);
        tag.putBoolean("AutoRollback", autoRollback);
        tag.putLong("Started", started);
        tag.putBoolean("CoordinatesInitialized", coordinatesInitialized);
        tag.putLong("Ended", ended);
        tag.putLong("RaidSerial", serial);
        tag.put("Participants", writeIds(participants));
        tag.put("Expired", writeIds(expired));
        ListTag cooldownList = new ListTag();
        cooldowns.forEach((id, until) -> {
            CompoundTag cooldown = new CompoundTag();
            cooldown.putUUID("Player", id);
            cooldown.putLong("Until", until);
            cooldownList.add(cooldown);
        });
        tag.put("DeathCooldowns", cooldownList);
        if (elevator != null) tag.putLong("Elevator", elevator.asLong());
        return tag;
    }

    private static ListTag writeIds(Set<UUID> ids) {
        ListTag list = new ListTag();
        for (UUID id : ids) list.add(NbtUtils.createUUID(id));
        return list;
    }

    private static void readIds(CompoundTag tag, String key, Set<UUID> ids) {
        for (Tag id : tag.getList(key, Tag.TAG_INT_ARRAY)) ids.add(NbtUtils.loadUUID(id));
    }

}
