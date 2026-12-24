package dev.raidstormfall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class RaidOperations extends SavedData {
    static final int SCANS = 0, ROCKETS = 1, ZONES = 2;
    static final int LIMIT = 64;
    private static final int WARNING_TICKS = 100;
    private static final String ZONE_ENTERED = "RaidStormfallMissileZoneEntered";
    private static final String ZONE_WORLD = "RaidStormfallMissileZoneWorld";
    private static final int WORLD_LIMIT = 29_999_872;
    private static final Factory<RaidOperations> FACTORY = new Factory<>(RaidOperations::new, RaidOperations::load, null);

    enum Kind { STANDARD, BLAST, MARK, TOXIN, EMP, ZONE }

    record Rocket(Kind kind, boolean breaksBlocks, int amount, Vec3 origin) {
        Rocket(Kind kind, boolean breaksBlocks, int amount) {
            this(kind, breaksBlocks, amount, null);
        }

        static final Rocket STANDARD = new Rocket(Kind.STANDARD, false, 0);
        static final Rocket ZONE = new Rocket(Kind.ZONE, false, 0);

        static Rocket read(CompoundTag row) {
            int type = row.getInt("Type");
            if (type < 1 || type > 4) return STANDARD;
            return new Rocket(Kind.values()[type], row.getBoolean("Breaks"), row.getInt("Amount"),
                    row.getBoolean("FixedLaunch") ? point(row, "L") : null);
        }
    }

    private record Exposure(ServerPlayer player, long entered) {}
    private final Map<UUID, Exposure> warning = new HashMap<>();
    private record Zone(AABB bounds, Vec3 launch) {}
    private final Map<String, List<Zone>> zoneBounds = new HashMap<>();
    private final List<ListTag> rows = List.of(new ListTag(), new ListTag(), new ListTag());
    private ListTag pending = new ListTag();
    private long plannedRaid;
    private long scheduleShift;
    private int revision;

    private RaidOperations() {
        for (int type = 1; type <= 4; type++) {
            var row = new CompoundTag();
            row.putUUID("Id", new UUID(0, type));
            row.putInt("Type", type);
            row.putInt("Amount", switch (type) {
                case 2 -> 300;
                case 3 -> 75;
                case 4 -> 60;
                default -> 0;
            });
            rows.get(ROCKETS).add(row);
        }
    }

    static RaidOperations get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_operations");
    }

    private static RaidOperations load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new RaidOperations();
        for (int kind = 0; kind < data.rows.size(); kind++) {
            if (!tag.contains("Rows" + kind, Tag.TAG_LIST)) continue;
            data.rows.get(kind).clear();
            data.rows.get(kind).addAll(tag.getList("Rows" + kind, Tag.TAG_COMPOUND));
        }
        data.pending = tag.getList("Pending", Tag.TAG_COMPOUND);
        if (!tag.getBoolean("ScannerHeightUpdated")) {
            for (ListTag scans : List.of(data.rows.get(SCANS), data.pending)) {
                for (Tag entry : scans) {
                    var scan = (CompoundTag) entry;
                    if (scan.getInt("Height") != 704) continue;
                    scan.putInt("AY", RaidSignals.DEFAULT_FLOOR);
                    scan.putInt("BY", RaidSignals.DEFAULT_FLOOR);
                    scan.putInt("Height", RaidSignals.DEFAULT_HEIGHT);
                }
            }
            data.setDirty();
        }
        data.plannedRaid = tag.getLong("PlannedRaid");
        data.scheduleShift = tag.getLong("ScheduleShift");
        data.rebuildZones();
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        for (int i = 0; i < rows.size(); i++) tag.put("Rows" + i, rows.get(i).copy());
        tag.put("Pending", pending.copy());
        tag.putBoolean("ScannerHeightUpdated", true);
        tag.putLong("PlannedRaid", plannedRaid);
        tag.putLong("ScheduleShift", scheduleShift);
        return tag;
    }

    CompoundTag view(int kind, ServerPlayer player, String status, boolean select) {
        var tag = new CompoundTag();
        tag.putInt("Kind", kind);
        tag.putInt("Revision", revision);
        tag.put("Rows", rows.get(kind).copy());
        if (kind == SCANS) tag.put("Rockets", rows.get(ROCKETS).copy());
        tag.putString("Status", status);
        if (select) {
            tag.putLong("Here", player.blockPosition().asLong());
            tag.putString("World", player.level().dimension().location().toString());
        }
        return tag;
    }

    List<String> scannerNames() {
        var names = new ArrayList<String>();
        for (Tag entry : rows.get(SCANS)) {
            CompoundTag scan = (CompoundTag) entry;
            names.add(com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(scan.getString("Name")));
        }
        return names;
    }

    int runPreset(net.minecraft.commands.CommandSourceStack source, String name) {
        CompoundTag selected = null;
        UUID requestedId = null;
        try { requestedId = UUID.fromString(name); }
        catch (IllegalArgumentException ignored) {}
        if (requestedId != null) selected = find(SCANS, requestedId);
        if (selected == null) {
            for (Tag entry : rows.get(SCANS)) {
                CompoundTag scan = (CompoundTag) entry;
                if (!scan.getString("Name").equalsIgnoreCase(name)) continue;
                if (selected != null) {
                    source.sendFailure(UiText.component("operations.preset_ambiguous"));
                    return 0;
                }
                selected = scan;
            }
        }
        if (selected == null) {
            source.sendFailure(UiText.component("operations.preset_missing", name));
            return 0;
        }
        CompoundTag rocket = find(ROCKETS, selected.getUUID("Rocket"));
        if (rocket == null) {
            source.sendFailure(UiText.component("operations.no_rocket"));
            return 0;
        }
        CompoundTag spec = selected.copy();
        spec.put("Payload", rocket.copy());
        var server = source.getServer();
        var raid = RaidState.get(server);
        long serial = raid.deadline > server.overworld().getGameTime() ? raid.serial : 0;
        if (!RaidSignals.scheduled(server.overworld(), spec, serial)) {
            source.sendFailure(UiText.component("operations.preset_unavailable"));
            return 0;
        }
        source.sendSuccess(() -> UiText.component("operations.preset_started", spec.getString("Name")), false);
        return 1;
    }

    ListTag wandRows(String world) {
        var result=new ListTag();
        for(var raw:rows.get(ZONES)){
            var zone=(CompoundTag)raw;
            if(!zone.getString("World").equals(world))continue;
            var row=zone.copy();
            row.putString("Key",row.getUUID("Id").toString());
            row.putLong("A",new net.minecraft.core.BlockPos(row.getInt("AX"),row.getInt("AY"),row.getInt("AZ")).asLong());
            row.putLong("B",new net.minecraft.core.BlockPos(row.getInt("BX"),row.getInt("BY"),row.getInt("BZ")).asLong());
            result.add(row);
        }
        return result;
    }

    String wandChange(ServerPlayer player,CompoundTag draft,boolean remove) {
        return change(ZONES,revision,draft,remove,player);
    }

    UUID saveWandZone(ServerPlayer player,CompoundTag input){
        if(!wandChange(player,input,false).equals("saved"))return null;
        if(input.hasUUID("Id"))return input.getUUID("Id");
        var zones=rows.get(ZONES);
        return zones.getCompound(zones.size()-1).getUUID("Id");
    }

    static boolean missileZoneFits(int ax,int az,int bx,int bz){
        return Math.abs((long)ax-bx)<10_000&&Math.abs((long)az-bz)<10_000;
    }

    private CompoundTag find(int kind, UUID id) {
        for (Tag entry : rows.get(kind)) {
            CompoundTag row = (CompoundTag) entry;
            if (row.getUUID("Id").equals(id)) return row;
        }
        return null;
    }

    String change(int kind, int expected, CompoundTag input, boolean remove, ServerPlayer player) {
        if (expected != revision) return "stale";
        UUID id = input.hasUUID("Id") ? input.getUUID("Id") : null;
        CompoundTag existing = id == null ? null : find(kind, id);
        if (id != null && existing == null) return "stale";
        if (remove) {
            if (existing == null) return "invalid";
            if (kind == ROCKETS && rows.get(SCANS).stream().map(CompoundTag.class::cast)
                    .anyMatch(scan -> scan.hasUUID("Rocket") && id.equals(scan.getUUID("Rocket")))) return "used";
            rows.get(kind).remove(existing);
        } else {
            if (existing == null && rows.get(kind).size() >= LIMIT) return "limit";
            CompoundTag validated = validate(kind, input, existing, player);
            if (validated == null) return "invalid";
            validated.putUUID("Id", id == null ? UUID.randomUUID() : id);
            if (existing == null) rows.get(kind).add(validated);
            else rows.get(kind).set(rows.get(kind).indexOf(existing), validated);
        }
        revision++;
        if (kind == ZONES) rebuildZones();
        setDirty();
        return remove ? "deleted" : "saved";
    }

    private CompoundTag validate(int kind, CompoundTag input, CompoundTag existing, ServerPlayer player) {
        var row = new CompoundTag();
        String name = input.getString("Name").strip();
        if (name.length() > 40 || (kind != ROCKETS && name.isEmpty())) return null;
        row.putString("Name", name);
        if (kind == ROCKETS) {
            if (!integer(input, "Type", 1, 4)) return null;
            int type = input.getInt("Type");
            int bound = type == 3 ? 100 : 3600;
            if (type != 1 && !integer(input, "Amount", 1, bound)) return null;
            row.putInt("Type", type);
            row.putInt("Amount", type == 1 ? 0 : input.getInt("Amount"));
            row.putBoolean("Breaks", type == 1 && input.getBoolean("Breaks"));
            return copyLaunch(input, row) ? row : null;
        }

        for (String corner : List.of("A", "B")) {
            for (String axis : List.of("X", "Y", "Z")) {
                int limit = axis.equals("Y") ? 2048 : WORLD_LIMIT;
                if (!integer(input, corner + axis, -limit, limit)) return null;
                row.putInt(corner + axis, input.getInt(corner + axis));
            }
        }
        row.putBoolean("Enabled", input.getBoolean("Enabled"));
        if (kind == ZONES) {
            if(!missileZoneFits(row.getInt("AX"),row.getInt("AZ"),row.getInt("BX"),row.getInt("BZ")))return null;
            row.putString("World", existing != null ? existing.getString("World")
                    : player.level().dimension().location().toString());
            return copyLaunch(input, row) ? row : null;
        }

        double distance = point(row, "A").distanceTo(point(row, "B"));
        double speed = input.getDouble("Speed");
        if (distance < 1 || !Double.isFinite(speed) || speed < 0.1 || speed > 400
                || distance / speed > 7200) return null;
        if (!integer(input, "Width", 1, 10000) || !integer(input, "Height", 1, 1536)
                || !integer(input, "First", 0, 14400) || !integer(input, "Last", 0, 14400)
                || !integer(input, "Count", 1, 64) || !integer(input, "Interval", 1, 14400)
                || !input.hasUUID("Rocket") || find(ROCKETS, input.getUUID("Rocket")) == null) return null;
        boolean random = input.getBoolean("Random");
        if (random && input.getInt("Last") - input.getInt("First") + 1 < input.getInt("Count")) return null;
        for (String key : List.of("Width", "Height", "First", "Last", "Count", "Interval")) row.putInt(key, input.getInt(key));
        row.putDouble("Speed", speed);
        row.putBoolean("Random", random);
        row.putUUID("Rocket", input.getUUID("Rocket"));
        return row;
    }

    private static boolean copyLaunch(CompoundTag input, CompoundTag row) {
        boolean fixed = input.getBoolean("FixedLaunch");
        row.putBoolean("FixedLaunch", fixed);
        if (!fixed) return true;
        for (String axis : List.of("X", "Y", "Z")) {
            int limit = axis.equals("Y") ? 2048 : WORLD_LIMIT;
            if (!integer(input, "L" + axis, -limit, limit)) return false;
            row.putInt("L" + axis, input.getInt("L" + axis));
        }
        return true;
    }

    private static boolean integer(CompoundTag row, String key, int min, int max) {
        return row.contains(key, Tag.TAG_INT) && row.getInt(key) >= min && row.getInt(key) <= max;
    }

    static Vec3 point(CompoundTag tag, String prefix) {
        return new Vec3(tag.getInt(prefix + "X") + 0.5, tag.getInt(prefix + "Y"), tag.getInt(prefix + "Z") + 0.5);
    }

    private void rebuildZones() {
        zoneBounds.clear();
        for (Tag entry : rows.get(ZONES)) {
            var zone = (CompoundTag) entry;
            if (!zone.getBoolean("Enabled")) continue;
            Vec3 a = point(zone, "A").add(-0.5, 0, -0.5);
            Vec3 b = point(zone, "B").add(-0.5, 0, -0.5);
            var box = new AABB(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z),
                    Math.max(a.x, b.x) + 1, Math.max(a.y, b.y) + 1, Math.max(a.z, b.z) + 1);
            zoneBounds.computeIfAbsent(zone.getString("World"), ignored -> new ArrayList<>()).add(new Zone(box, zone.getBoolean("FixedLaunch") ? point(zone, "L") : null));
        }
    }

    static void tick(MinecraftServer server) {
        RaidOperations data = get(server);
        data.runSchedule(server);
        data.watchZones(server);
    }

    void delaySchedule(long serial) {
        if (plannedRaid != serial || pending.isEmpty()) return;
        scheduleShift++;
        setDirty();
    }

    private void runSchedule(MinecraftServer server) {
        RaidState raid = RaidState.get(server);
        long now = server.overworld().getGameTime();
        if (raid.paused || raid.deadline <= now || WorldSnapshots.blocksRaid(server)) return;
        if (plannedRaid != raid.serial) plan(server, raid);
        var iterator = pending.iterator();
        while (iterator.hasNext()) {
            var event = (CompoundTag) iterator.next();
            if (event.getLong("At") + scheduleShift > now) break;
            if (!RaidSignals.scheduled(server.overworld(), event, raid.serial)) break;
            iterator.remove();
            setDirty();
        }
    }

    private void plan(MinecraftServer server, RaidState raid) {
        var events = new ArrayList<CompoundTag>();
        var random = server.overworld().getRandom();
        int lastSecond = (int) ((raid.deadline - raid.started - 1) / 20);
        for (Tag entry : rows.get(SCANS)) {
            var scan = (CompoundTag) entry;
            if (!scan.getBoolean("Enabled")) continue;
            CompoundTag rocket = find(ROCKETS, scan.getUUID("Rocket"));
            if (rocket == null) continue;
            int first = scan.getInt("First");
            if (first > lastSecond) continue;
            int count = scan.getInt("Count");
            if (scan.getBoolean("Random")) {
                int last = Math.min(lastSecond, scan.getInt("Last"));
                int span = last - first + 1;
                // Sample distinct seconds without allocating the whole time range.
                var chosen = new HashSet<Integer>();
                for (int i = Math.max(0, span - count); i < span; i++) {
                    int draw = random.nextInt(i + 1);
                    if (!chosen.add(draw)) chosen.add(i);
                }
                for (int second : chosen) addEvent(events, raid, scan, rocket, first + second);
            } else {
                for (int i = 0; i < count; i++) {
                    int second = first + i * scan.getInt("Interval");
                    if (second > lastSecond) break;
                    addEvent(events, raid, scan, rocket, second);
                }
            }
        }
        events.sort(java.util.Comparator.comparingLong(event -> event.getLong("At")));
        pending.clear();
        pending.addAll(events);
        plannedRaid = raid.serial;
        scheduleShift = 0;
        setDirty();
    }

    private static void addEvent(List<CompoundTag> events, RaidState raid, CompoundTag scan, CompoundTag rocket, int second) {
        var event = scan.copy();
        event.put("Payload", rocket.copy());
        event.putLong("At", raid.started + 20L * second);
        events.add(event);
    }

    int listZones(net.minecraft.commands.CommandSourceStack source) {
        for (Tag entry : rows.get(ZONES)) {
            var zone = (CompoundTag) entry;
            source.sendSuccess(() -> UiText.component("operations.zone_row", zone.getString("Name"),
                    zone.getUUID("Id").toString(), zone.getString("World"),
                    zone.getInt("AX"), zone.getInt("AZ"), zone.getInt("BX"), zone.getInt("BZ"),
                    UiText.component(zone.getBoolean("Enabled") ? "operations.on" : "operations.off")), false);
        }
        if (rows.get(ZONES).isEmpty()) source.sendSuccess(() -> UiText.component("operations.no_zones"), false);
        return 1;
    }

    int enableZone(net.minecraft.commands.CommandSourceStack source, UUID id, boolean enabled) {
        var zone = find(ZONES, id);
        if (zone == null) {
            source.sendFailure(UiText.component("operations.zone_missing"));
            return 0;
        }
        zone.putBoolean("Enabled", enabled);
        revision++;
        rebuildZones();
        setDirty();
        source.sendSuccess(() -> UiText.component(enabled ? "operations.zone_enabled" : "operations.zone_disabled",
                zone.getString("Name")), false);
        return 1;
    }

    private void watchZones(MinecraftServer server) {
        long now = server.overworld().getGameTime();
        warning.values().removeIf(entry -> server.getPlayerList().getPlayer(entry.player.getUUID()) != entry.player);
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            UUID id = player.getUUID();
            if ((now + player.getId()) % 20 == 0) {
                String world = player.level().dimension().location().toString();
                var borders = zoneBounds.getOrDefault(world, List.of()).stream().map(Zone::bounds)
                        .filter(box -> MissileZoneBorders.nearBorder(box, player.getX(), player.getZ()))
                        .toList();
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new MissileZoneBorders(world, borders));
            }
            if (RaidSignals.finishOutstandingPursuit(player)) {
                resetWarning(player);
                continue;
            }
            String dimension = player.level().dimension().location().toString();
            Zone currentZone = null;
            if (player.isAlive() && !player.isSpectator() && !player.isCreative()) {
                for (Zone zone : zoneBounds.getOrDefault(dimension, List.of())) {
                    if (zone.bounds().intersects(player.getBoundingBox())) {
                        currentZone = zone;
                        break;
                    }
                }
            }
            if (currentZone == null) {
                resetWarning(player);
                continue;
            }

            var data = player.getPersistentData();
            Exposure exposure = warning.get(id);
            boolean newlyTracked = exposure == null || exposure.player != player;
            if (newlyTracked) {
                long entered = dimension.equals(data.getString(ZONE_WORLD))
                        ? Math.min(now, data.getLong(ZONE_ENTERED)) : now;
                data.putString(ZONE_WORLD, dimension);
                data.putLong(ZONE_ENTERED, entered);
                exposure = new Exposure(player, entered);
                warning.put(id, exposure);
            }
            long elapsed = now - exposure.entered;
            if (elapsed >= WARNING_TICKS) {
                resetWarning(player);
                RaidSignals.pursue(player, currentZone.launch());
                HudNotices.send(player, UiText.component("operations.zone_launched"));
            } else if (newlyTracked || elapsed % 20 == 0) {
                HudNotices.countdown(player, HudNotices.MISSILE_ZONE, WARNING_TICKS - elapsed,
                        PdaAssistant.danger(player, UiText.component("assistant.zone_plain")));
            }
        }
    }

    static void forgetConnection(ServerPlayer player) {
        get(player.server).warning.remove(player.getUUID());
    }

    static void resetWarning(ServerPlayer player) {
        var data = player.getPersistentData();
        if (data.contains(ZONE_WORLD)) {
            data.remove(ZONE_WORLD);
            data.remove(ZONE_ENTERED);
        }
        if (get(player.server).warning.remove(player.getUUID()) != null) clearWarning(player);
    }

    private static void clearWarning(ServerPlayer player) {
        HudNotices.clear(player, HudNotices.MISSILE_ZONE);
    }
}
