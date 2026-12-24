package dev.raidstormfall;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class Barriers extends SavedData {
    private static final Factory<Barriers> FACTORY = new Factory<>(Barriers::new, Barriers::load, null);
    private record Zone(String id, String world, BlockPos min, BlockPos max, int margin, int delay) {
        boolean containsEdge(ServerPlayer player) {
            if (!world.equals(player.level().dimension().location().toString())) return false;
            var p = player.position();
            double dx = Math.min(p.x - min.getX(), max.getX() + 1.0 - p.x);
            double dy = Math.min(p.y - min.getY(), max.getY() + 1.0 - p.y);
            double dz = Math.min(p.z - min.getZ(), max.getZ() + 1.0 - p.z);
            double edge = Math.min(dx, Math.min(dy, dz));
            return edge >= 0 && edge <= margin;
        }

        String key() { return world + "/" + id; }
    }
    private record Exposure(Zone zone, long deadline) {}

    private final Map<String, Zone> zones = new LinkedHashMap<>();
    private final Map<UUID, Exposure> exposure = new LinkedHashMap<>();

    private static Barriers get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_barriers");
    }

    static void tick(MinecraftServer server) {
        Barriers data = get(server);
        if (data.zones.isEmpty() && data.exposure.isEmpty()) return;
        long now = server.overworld().getGameTime();
        data.exposure.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Zone hit = null;
            if (player.isAlive() && !player.isSpectator() && !player.isCreative()) {
                for (Zone zone : data.zones.values()) {
                    if (zone.containsEdge(player) && (hit == null || zone.delay < hit.delay)) hit = zone;
                }
            }
            UUID id = player.getUUID();
            if (hit == null) {
                if (data.exposure.remove(id) != null) HudNotices.clear(player, HudNotices.BARRIER);
                continue;
            }
            Exposure previous = data.exposure.get(id);
            if (previous == null || !previous.zone.world.equals(hit.world)) {
                long deadline = now + hit.delay * 20L;
                data.exposure.put(id, new Exposure(hit, deadline));
                player.playNotifySound(SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.PLAYERS, 0.7F, 0.7F);
                warn(player, hit, deadline - now);
            } else {
                long deadline = Math.min(previous.deadline, now + hit.delay * 20L);
                if (now >= deadline) {
                    data.exposure.remove(id);
                    HudNotices.clear(player, HudNotices.BARRIER);
                    player.kill();
                } else {
                    boolean changed = !previous.zone.equals(hit);
                    if (changed) data.exposure.put(id, new Exposure(hit, deadline));
                    if (changed || (deadline - now) % 20 == 0) warn(player, hit, deadline - now);
                }
            }
        }
    }

    private static void warn(ServerPlayer player, Zone zone, long ticks) {
        HudNotices.countdown(player, HudNotices.BARRIER, ticks,
                PdaAssistant.danger(player, UiText.component("assistant.barrier_plain", zone.id)));
    }

    static long remaining(ServerPlayer player) {
        Exposure state = get(player.server).exposure.get(player.getUUID());
        return state == null ? 0 : Math.max(1, (state.deadline - player.server.overworld().getGameTime() + 19) / 20);
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidbarrier").requires(s -> s.hasPermission(2))
                .then(Commands.literal("add").then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                        .then(Commands.argument("to", BlockPosArgument.blockPos())
                        .executes(c -> put(c.getSource(), StringArgumentType.getString(c, "name"),
                                BlockPosArgument.getBlockPos(c, "from"), BlockPosArgument.getBlockPos(c, "to")))))))
                .then(Commands.literal("tune").then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("margin", IntegerArgumentType.integer(0, 48))
                        .then(Commands.argument("delay", IntegerArgumentType.integer(1, 120))
                        .executes(c -> tune(c.getSource(), StringArgumentType.getString(c, "name"),
                                IntegerArgumentType.getInteger(c, "margin"), IntegerArgumentType.getInteger(c, "delay")))))))
                .then(Commands.literal("list").executes(c -> {
                    var source = c.getSource();
                    for (Zone zone : get(source.getServer()).zones.values()) {
                        reply(source, zone.id + " · " + zone.world + " · " + zone.min.toShortString() + " → "
                                + zone.max.toShortString() + " · " + zone.margin + " м / " + zone.delay + " с");
                    }
                    return 1;
                }))
                .then(Commands.literal("remove").then(Commands.argument("name", StringArgumentType.word()).executes(c -> {
                    var source = c.getSource();
                    Barriers data = get(source.getServer());
                    if (data.zones.remove(key(source, StringArgumentType.getString(c, "name"))) == null) {
                        source.sendFailure(Component.literal("Барьер в этом измерении не найден."));
                        return 0;
                    }
                    data.setDirty();
                    return reply(source, "Барьер удалён.");
                }))));
    }

    static ListTag wandRows(MinecraftServer server,String world) {
        var result=new ListTag();
        for(Zone zone:get(server).zones.values())if(zone.world.equals(world)){
            var row=ZoneWands.row(zone.id,zone.id,zone.min,zone.max);
            row.putInt("Margin",zone.margin);
            row.putInt("Delay",zone.delay);
            result.add(row);
        }
        return result;
    }

    static boolean wandSave(ServerPlayer player,String id,BlockPos a,BlockPos b,int margin,int delay) {
        if(id.length()>32||margin<0||margin>48||delay<1||delay>120)return false;
        var source=player.createCommandSourceStack();
        var data=get(player.server);
        var zone=new Zone(id,world(source),ZoneWands.min(a,b),ZoneWands.max(a,b),margin,delay);
        if(data.zones.size()>=128&&!data.zones.containsKey(zone.key()))return false;
        data.zones.put(zone.key(),zone);
        data.setDirty();
        return true;
    }

    static boolean wandRemove(ServerPlayer player,String id) {
        var data=get(player.server);
        if(data.zones.remove(key(player.createCommandSourceStack(),id))==null)return false;
        data.setDirty();
        return true;
    }

    private static int put(CommandSourceStack source, String id, BlockPos a, BlockPos b) {
        Barriers data = get(source.getServer());
        if (id.length() > 32 || (data.zones.size() >= 128 && !data.zones.containsKey(key(source, id)))) {
            source.sendFailure(Component.literal("До 128 барьеров, имя до 32 символов."));
            return 0;
        }
        Zone previous = data.zones.get(key(source, id));
        var min = new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
        var max = new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
        Zone zone = new Zone(id, world(source), min, max, previous == null ? 5 : previous.margin, previous == null ? 3 : previous.delay);
        data.zones.put(zone.key(), zone);
        data.setDirty();
        return reply(source, "Барьер сохранён.");
    }

    private static int tune(CommandSourceStack source, String id, int margin, int delay) {
        Barriers data = get(source.getServer());
        Zone previous = data.zones.get(key(source, id));
        if (previous == null) {
            source.sendFailure(Component.literal("Барьер в этом измерении не найден."));
            return 0;
        }
        data.zones.put(previous.key(), new Zone(id, previous.world, previous.min, previous.max, margin, delay));
        data.setDirty();
        return reply(source, "Параметры барьера сохранены.");
    }

    private static String world(CommandSourceStack source) { return source.getLevel().dimension().location().toString(); }
    private static String key(CommandSourceStack source, String id) { return world(source) + "/" + id; }

    private static int reply(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static Barriers load(CompoundTag tag, HolderLookup.Provider registries) {
        Barriers data = new Barriers();
        for (Tag raw : tag.getList("Zones", Tag.TAG_COMPOUND)) {
            var zone = (CompoundTag) raw;
            var entry = new Zone(zone.getString("Id"), zone.getString("World"), BlockPos.of(zone.getLong("Min")),
                    BlockPos.of(zone.getLong("Max")), zone.getInt("Margin"), zone.getInt("Delay"));
            data.zones.put(entry.key(), entry);
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Zone zone : zones.values()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("Id", zone.id);
            entry.putString("World", zone.world);
            entry.putLong("Min", zone.min.asLong());
            entry.putLong("Max", zone.max.asLong());
            entry.putInt("Margin", zone.margin);
            entry.putInt("Delay", zone.delay);
            list.add(entry);
        }
        tag.put("Zones", list);
        return tag;
    }
}
