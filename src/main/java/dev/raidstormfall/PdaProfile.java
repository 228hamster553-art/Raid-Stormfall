package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

final class PdaProfile extends SavedData {
    static final int SLOTS = 4;
    static final int CHANNELS = 15;
    private static final Factory<PdaProfile> FACTORY = new Factory<>(PdaProfile::new, PdaProfile::load, null);

    private final Map<UUID, CompoundTag> players = new HashMap<>();
    private final Map<UUID, SimpleContainer> installed = new HashMap<>();

    static PdaProfile get(ServerPlayer player) {
        return player.server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_pda_profiles");
    }

    CompoundTag player(ServerPlayer player) {
        return players.computeIfAbsent(player.getUUID(), ignored -> new CompoundTag());
    }

    SimpleContainer slots(ServerPlayer player) {
        UUID owner = player.getUUID();
        return installed.computeIfAbsent(owner, ignored -> {
            CompoundTag row = player(player);
            HolderLookup.Provider lookup = player.registryAccess();
            SimpleContainer slots = new SimpleContainer(SLOTS);
            for (int i = 0; i < SLOTS; i++) {
                String key = "Slot" + i;
                ItemStack stack = ItemStack.parseOptional(lookup, row.getCompound(key));
                if (FlashDrive.guideDriver(stack)) {
                    installGuide(player);
                    row.remove(key);
                    setDirty();
                } else slots.setItem(i, stack);
            }
            slots.addListener(container -> {
                for (int i = 0; i < SLOTS; i++) {
                    ItemStack stack = container.getItem(i);
                    if (stack.isEmpty()) row.remove("Slot" + i);
                    else row.put("Slot" + i, stack.save(lookup));
                }
                setDirty();
            });
            return slots;
        });
    }

    void logout(ServerPlayer player) { installed.remove(player.getUUID()); }

    int drivers(ServerPlayer player) {
        if(!LegacyAccess.PDA_ENABLED)return 0;
        SimpleContainer slots = slots(player);
        var profile = player(player);
        int flags = profile.getBoolean("GuideInstalled") ? FlashDrive.Driver.GUIDE.bit() : 0;
        if (profile.getBoolean("AssistantInstalled")) flags |= FlashDrive.Driver.ASSISTANT.bit();
        for (int i = 0; i < SLOTS; i++) {
            FlashDrive.Driver driver = FlashDrive.installed(slots.getItem(i));
            if (driver != null) flags |= driver.bit();
        }
        return flags;
    }

    boolean has(ServerPlayer player, FlashDrive.Driver driver) {
        return (drivers(player) & driver.bit()) != 0;
    }

    static boolean has(int flags, FlashDrive.Driver driver) { return (flags & driver.bit()) != 0; }

    static boolean hasModules(ServerPlayer player) {
        return LegacyAccess.PDA_ENABLED&&!get(player).slots(player).isEmpty();
    }

    static void moveModules(ServerPlayer player, SimpleContainer destination, int first) {
        var slots = get(player).slots(player);
        for (int i = 0; i < SLOTS; i++) {
            ItemStack stack = slots.removeItemNoUpdate(i);
            if (!stack.isEmpty()) {
                if (destination != null) destination.setItem(first + i, stack);
                else player.drop(stack, true, false);
            }
        }
        slots.setChanged();
    }

    int volume(ServerPlayer player) {
        var row = player(player);
        return row.contains("Volume", Tag.TAG_INT) ? Math.clamp(row.getInt("Volume"), 0, 100) : 65;
    }

    void setting(ServerPlayer player, String key, int value) {
        player(player).putInt(key, value);
        setDirty();
    }

    static String normalizeCallSign(String code) {
        String normalized=code.strip().toUpperCase(java.util.Locale.ROOT);
        return normalized.matches("PIR-[0-9]{3}-[0-9]{3}")?normalized:"";
    }

    UUID ownerOfCallSign(String code) {
        String normalized=normalizeCallSign(code);
        if(normalized.isEmpty()) return null;
        for(var entry:players.entrySet()) {
            if(entry.getValue().getString("CallSign").equalsIgnoreCase(normalized)) return entry.getKey();
        }
        return null;
    }

    String callSign(ServerPlayer player) {
        CompoundTag row = player(player);
        if (!row.contains("CallSign", Tag.TAG_STRING)) {
            // Collision-free anonymity on the server, including players who are offline.
            var used = new java.util.HashSet<String>();
            for (CompoundTag other : players.values()) used.add(other.getString("CallSign"));
            int number = player.getRandom().nextInt(1_000_000);
            String code;
            do {
                code = String.format(java.util.Locale.ROOT, "PIR-%03d-%03d", number / 1000, number % 1000);
                number = (number + 1) % 1_000_000;
            } while (used.contains(code) && used.size() < 1_000_000);
            row.putString("CallSign", code);
            setDirty();
        }
        return row.getString("CallSign");
    }

    boolean hasSensor(ServerPlayer player, FlashDrive.Sensor sensor) {
        return LegacyAccess.PDA_ENABLED&&(player(player).getInt("Sensors") & sensor.bit()) != 0;
    }

    java.util.Set<String> guides(ServerPlayer player) {
        var row = player(player);
        var ids = new java.util.LinkedHashSet<String>();
        if (row.contains("GuideIds", Tag.TAG_LIST)) {
            for (Tag entry : row.getList("GuideIds", Tag.TAG_STRING)) ids.add(entry.getAsString());
        } else {
            int mask = row.getInt("Guides");
            for (PdaGuide guide : PdaGuide.values()) if (guide.unlocked(mask)) ids.add(GuideCatalog.builtinId(guide));
        }
        ids.retainAll(GuideCatalog.get(player.server).ids());
        return ids;
    }

    private void saveGuides(CompoundTag row, java.util.Set<String> ids) {
        var list = new ListTag();
        for (String id : ids) list.add(net.minecraft.nbt.StringTag.valueOf(id));
        row.remove("Guides");
        row.put("GuideIds", list);
        setDirty();
    }

    private boolean installGuide(ServerPlayer player) {
        var row = player(player);
        if (row.getBoolean("GuideInstalled")) return false;
        row.putBoolean("GuideInstalled", true);
        var catalog = GuideCatalog.get(player.server);
        var owned = guides(player);
        var missing = catalog.locked(owned);
        while (owned.size() < catalog.starter() && !missing.isEmpty()) {
            owned.add(missing.remove(player.getRandom().nextInt(missing.size())));
        }
        saveGuides(row, owned);
        return true;
    }

    boolean install(ServerPlayer player, FlashDrive drive) {
        if (drive.driver == FlashDrive.Driver.GUIDE) return installGuide(player);
        CompoundTag row = player(player);
        if (drive.driver == FlashDrive.Driver.ASSISTANT) {
            if (row.getBoolean("AssistantInstalled")) return false;
            row.putBoolean("AssistantInstalled", true);
            setDirty();
            return true;
        }
        if (drive.sensor != null) {
            int sensors = row.getInt("Sensors");
            if ((sensors & drive.sensor.bit()) != 0) return false;
            setting(player, "Sensors", sensors | drive.sensor.bit());
            return true;
        }
        if (!drive.guide) {
            int bit = 1 << drive.track;
            int tracks = row.getInt("Tracks");
            if ((tracks & bit) != 0) return false;
            setting(player, "Tracks", tracks | bit);
            return true;
        }
        var owned = guides(player);
        var missing = GuideCatalog.get(player.server).locked(owned);
        if (missing.isEmpty()) return false;
        owned.add(missing.get(player.getRandom().nextInt(missing.size())));
        saveGuides(row, owned);
        return true;
    }

    private static PdaProfile load(CompoundTag tag, HolderLookup.Provider lookup) {
        var data = new PdaProfile();
        for (Tag entry : tag.getList("Players", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) entry;
            if (row.hasUUID("Id")) data.players.put(row.getUUID("Id"), row.getCompound("Profile"));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        ListTag records = new ListTag();
        players.forEach((id, data) -> {
            if (data.isEmpty()) return;
            CompoundTag record = new CompoundTag();
            record.putUUID("Id", id);
            record.put("Profile", data.copy());
            records.add(record);
        });
        tag.put("Players", records);
        return tag;
    }
}
