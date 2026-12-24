package dev.raidstormfall;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.saveddata.SavedData;

final class RaidLocations extends SavedData {
    private static final Factory<RaidLocations> FACTORY = new Factory<>(RaidLocations::new, RaidLocations::load, null);
    private final Map<String, CompoundTag> locations = new LinkedHashMap<>();
    private final Map<String, Boolean> groupModes = new LinkedHashMap<>();
    private final Map<String, String> groupMaps = new LinkedHashMap<>();
    private static final String OWNED_ZONES = "UnlockedRaidZones";
    private static final String ACCESS_ID = "AccessId";
    private int revision;

    static RaidLocations get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_locations");
    }

    boolean isEmpty() { return locations.isEmpty(); }
    static String key(String id) { return id.strip().toLowerCase(Locale.ROOT); }

    CompoundTag find(String id) {
        CompoundTag row = locations.get(id);
        if (row == null) return null;
        CompoundTag copy = row.copy();
        String group=key(row.getString("Group"));
        copy.putBoolean("Weighted", groupModes.getOrDefault(group, false));
        if(copy.getString("Map").isEmpty()&&groupMaps.containsKey(group))copy.putString("Map",groupMaps.get(group));
        return copy;
    }

    String saveLocation(String editing, CompoundTag row) {
        String id = row.getString("Id");
        if (!editing.isEmpty() && !locations.containsKey(editing)) return "locations.deleted";
        if (!editing.equals(id) && locations.containsKey(id)) return "locations.duplicate";
        if (editing.isEmpty() && locations.size() >= 128) return "locations.limit";
        String group = key(row.getString("Group"));
        if (!group.isEmpty()) {
            for (CompoundTag other : locations.values()) {
                if (other.getString("Id").equals(editing) || !key(other.getString("Group")).equals(group)) continue;
                if (!samePrice(other, row)) {
                    return "locations.price";
                }
            }
            groupModes.put(group, row.getBoolean("Weighted"));
        }
        CompoundTag old = locations.get(editing);
        CompoundTag saved = row.copy();
        saved.putUUID(ACCESS_ID, old == null ? UUID.randomUUID() : old.getUUID(ACCESS_ID));
        saved.putInt("UnlockPrice", unlockPrice(row));
        if (!editing.isEmpty() && !editing.equals(id)) locations.remove(editing);
        locations.put(id, saved);
        changed();
        return "";
    }

    int groupMap(String group,String map){
        int count=0;
        for(var row:locations.values()){
            if(!key(row.getString("Group")).equals(group))continue;
            row.putString("Map",map);
            count++;
        }
        if(count>0){groupMaps.put(group,map);changed();}
        return count;
    }

    void remove(String id) {
        if (locations.remove(id) != null) {
            changed();
        }
    }

    int revision() { return revision; }

    private static boolean samePrice(CompoundTag a, CompoundTag b) {
        return a.getInt("Price") == b.getInt("Price")
                && (a.getInt("Price") == 0 || a.getString("PriceItem").equals(b.getString("PriceItem")));
    }

    private void changed() {
        groupModes.keySet().removeIf(name -> locations.values().stream().noneMatch(row -> key(row.getString("Group")).equals(name)));
        revision++;
        setDirty();
    }

    ListTag groups() {
        Map<String, CompoundTag> groups = new LinkedHashMap<>();
        for (CompoundTag location : locations.values()) {
            String name = location.getString("Group");
            String id = key(name);
            if (id.isEmpty()) continue;
            CompoundTag group = groups.computeIfAbsent(id, ignored -> {
                CompoundTag entry = new CompoundTag();
                entry.putString("Id", id);
                entry.putString("Name", name);
                entry.putBoolean("Weighted", groupModes.getOrDefault(id, false));
                return entry;
            });
            group.putInt("Count", group.getInt("Count") + 1);
        }
        ListTag result = new ListTag();
        result.addAll(groups.values());
        return result;
    }

    String saveGroup(String editing, String name, boolean weighted, Set<String> members) {
        String id = key(name);
        if (members.isEmpty()) return "locations.group_empty";
        if (!editing.equals(id) && findGroup(id) != null) return "locations.group_duplicate";
        CompoundTag first = null;
        for (String member : members) {
            CompoundTag row = locations.get(member);
            if (row == null) return "locations.stale";
            if (first == null) first = row;
            else if (!samePrice(first, row)) return "locations.price";
        }

        for (CompoundTag row : locations.values()) {
            if (members.contains(row.getString("Id"))) row.putString("Group", name);
            else if (!editing.isEmpty() && key(row.getString("Group")).equals(editing)) row.remove("Group");
        }
        groupModes.put(id, weighted);
        changed();
        return "";
    }

    CompoundTag findGroup(String id) {
        for (Tag entry : groups()) {
            CompoundTag group = (CompoundTag) entry;
            if (group.getString("Id").equals(id)) return group;
        }
        return null;
    }

    void dissolveGroup(String id) {
        for (CompoundTag row : locations.values()) {
            if (key(row.getString("Group")).equals(id)) row.remove("Group");
        }
        changed();
    }

    private static int unlockPrice(CompoundTag row) {
        return Math.clamp(row.getInt("UnlockPrice"), 0, BunkerEconomy.LIMIT);
    }

    private static boolean unlocked(CompoundTag row, CompoundTag owned) {
        return unlockPrice(row) == 0 || owned.getBoolean(row.getUUID(ACCESS_ID).toString());
    }

    boolean canAccess(ServerPlayer player, CompoundTag destination) {
        if (destination == null) return false;
        CompoundTag current = locations.get(destination.getString("Id"));
        return current != null && destination.hasUUID(ACCESS_ID)
                && current.getUUID(ACCESS_ID).equals(destination.getUUID(ACCESS_ID))
                && unlocked(current, PdaProfile.get(player).player(player).getCompound(OWNED_ZONES));
    }

    ListTag zoneOptions(ServerPlayer player) {
        CompoundTag owned = PdaProfile.get(player).player(player).getCompound(OWNED_ZONES);
        ListTag result = new ListTag();
        for (CompoundTag row : locations.values()) {
            CompoundTag zone = new CompoundTag();
            zone.putString("Id", row.getString("Id"));
            zone.putString("Name", row.getString("Name"));
            zone.putString("Group", row.getString("Group"));
            zone.putUUID(ACCESS_ID, row.getUUID(ACCESS_ID));
            zone.putInt("UnlockPrice", unlockPrice(row));
            zone.putBoolean("Unlocked", unlocked(row, owned));
            zone.putString("PriceItem", row.getString("PriceItem"));
            zone.putInt("Price", row.getInt("Price"));
            result.add(zone);
        }
        return result;
    }

    String buyZone(ServerPlayer player, String id) {
        CompoundTag zone = locations.get(key(id));
        if (zone == null) return "locations.zone_missing";
        return buyZone(player, id, zone.getUUID(ACCESS_ID), unlockPrice(zone));
    }

    String buyZone(ServerPlayer player, String id, UUID expectedAccessId, int expectedUnlockPrice) {
        CompoundTag zone = locations.get(key(id));
        if (zone == null) return "locations.zone_missing";
        UUID accessId = zone.getUUID(ACCESS_ID);
        int price = unlockPrice(zone);
        if (!accessId.equals(expectedAccessId) || price != expectedUnlockPrice) return "locations.zone_stale";
        PdaProfile profiles = PdaProfile.get(player);
        CompoundTag profile = profiles.player(player);
        CompoundTag owned = profile.getCompound(OWNED_ZONES);
        if (unlocked(zone, owned)) return "locations.zone_owned";
        if (!BunkerEconomy.debit(player, price)) return "locations.zone_funds";
        // Keep only identities still present in the location catalog.
        Set<String> existing = new HashSet<>();
        for (CompoundTag row : locations.values()) existing.add(row.getUUID(ACCESS_ID).toString());
        for (String uuid : List.copyOf(owned.getAllKeys())) if (!existing.contains(uuid)) owned.remove(uuid);
        owned.putBoolean(accessId.toString(), true);
        profile.put(OWNED_ZONES, owned);
        profiles.setDirty();
        return "";
    }

    ListTag options(boolean admin) {
        return options(admin, row -> true);
    }

    ListTag options(ServerPlayer player) {
        CompoundTag owned = PdaProfile.get(player).player(player).getCompound(OWNED_ZONES);
        return options(false, row -> unlocked(row, owned));
    }

    private ListTag options(boolean admin, Predicate<CompoundTag> visible) {
        ListTag rows = new ListTag();
        Set<String> groups = new HashSet<>();
        for (CompoundTag row : locations.values()) {
            if (!visible.test(row)) continue;
            String group = key(row.getString("Group"));
            CompoundTag option = new CompoundTag();
            if (!admin && !group.isEmpty()) {
                if (!groups.add(group)) continue;
                option.putString("Choice", "g:" + group);
                option.putString("Name", row.getString("Group"));
                option.putBoolean("GroupChoice", true);
            } else {
                option.putString("Choice", "l:" + row.getString("Id"));
                option.putString("Name", row.getString("Name"));
            }
            if (admin) {
                option.putString("Id", row.getString("Id"));
                option.putString("Group", row.getString("Group"));
                option.putInt("UnlockPrice", unlockPrice(row));
            }
            option.putString("PriceItem", row.getString("PriceItem"));
            option.putInt("Price", row.getInt("Price"));
            rows.add(option);
        }
        return rows;
    }

    CompoundTag choose(ServerPlayer player, String choice, RandomSource random) {
        CompoundTag owned = PdaProfile.get(player).player(player).getCompound(OWNED_ZONES);
        return choose(choice, random, row -> unlocked(row, owned));
    }

    private CompoundTag choose(String choice, RandomSource random, Predicate<CompoundTag> visible) {
        if (choice.startsWith("l:")) {
            CompoundTag row = locations.get(choice.substring(2));
            return row == null || !row.getString("Group").isEmpty() || !visible.test(row) ? null : row.copy();
        }
        if (!choice.startsWith("g:")) return null;
        String group = choice.substring(2);
        if (group.isEmpty()) return null;
        List<CompoundTag> members = new ArrayList<>();
        for (CompoundTag row : locations.values()) {
            if (key(row.getString("Group")).equals(group) && visible.test(row)) members.add(row);
        }
        if (members.isEmpty()) return null;
        if (!groupModes.getOrDefault(group, false)) return members.get(random.nextInt(members.size())).copy();
        int total = members.stream().mapToInt(row -> Math.max(1, row.getInt("Weight"))).sum();
        int selection = random.nextInt(total);
        for (CompoundTag row : members) {
            selection -= Math.max(1, row.getInt("Weight"));
            if (selection < 0) return row.copy();
        }
        return null;
    }

    private static RaidLocations load(CompoundTag tag, HolderLookup.Provider registries) {
        RaidLocations data = new RaidLocations();
        for (Tag raw : tag.getList("Locations", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            String id = row.getString("Id");
            if (!row.hasUUID(ACCESS_ID)) {
                row.putUUID(ACCESS_ID, UUID.nameUUIDFromBytes(("raidstormfall:legacy-zone:" + id).getBytes(StandardCharsets.UTF_8)));
                data.setDirty();
            }
            data.locations.put(id, row);
        }
        CompoundTag modes = tag.getCompound("Groups");
        modes.getAllKeys().forEach(id -> data.groupModes.put(id, modes.getBoolean(id)));
        var maps=tag.getCompound("GroupMaps");
        maps.getAllKeys().forEach(id->data.groupMaps.put(id,maps.getString(id)));
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag rows = new ListTag();
        locations.values().forEach(row -> rows.add(row.copy()));
        tag.put("Locations", rows);
        CompoundTag modes = new CompoundTag();
        groupModes.forEach(modes::putBoolean);
        tag.put("Groups", modes);
        var maps=new CompoundTag();
        groupMaps.forEach(maps::putString);
        tag.put("GroupMaps",maps);
        return tag;
    }
}
