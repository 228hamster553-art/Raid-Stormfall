package dev.raidstormfall;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class ToxinZones extends SavedData {
    private record Zone(String world, BlockPos min, BlockPos max, int rate) {
        boolean contains(BlockPos pos) {
            return pos.getX() >= min.getX() && pos.getX() <= max.getX()
                    && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                    && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
        }
    }

    private static final Factory<ToxinZones> FACTORY = new Factory<>(ToxinZones::new, ToxinZones::load, null);
    private final Map<String, Zone> zones = new LinkedHashMap<>();
    private int waterRate = -1;

    static ToxinZones get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_toxin_zones");
    }

    int waterGain() { return waterRate < 0 ? RaidSettings.TOXIN_GAIN.get() : waterRate; }

    int gain(ServerPlayer player) {
        String world = player.level().dimension().location().toString();
        BlockPos pos = player.blockPosition();
        int rate = 0;
        for (Zone zone : zones.values()) {
            if (zone.world.equals(world) && zone.contains(pos)) rate = Math.max(rate, zone.rate);
        }
        return rate;
    }

    static void commands(RegisterCommandsEvent event) {
        var to = Commands.argument("to", BlockPosArgument.blockPos())
                .executes(c -> add(c.getSource(), StringArgumentType.getString(c, "id"),
                        BlockPosArgument.getBlockPos(c, "from"), BlockPosArgument.getBlockPos(c, "to"), RaidSettings.TOXIN_GAIN.get()))
                .then(Commands.argument("rate", IntegerArgumentType.integer(1, 10000))
                        .executes(c -> add(c.getSource(), StringArgumentType.getString(c, "id"),
                                BlockPosArgument.getBlockPos(c, "from"), BlockPosArgument.getBlockPos(c, "to"),
                                IntegerArgumentType.getInteger(c, "rate"))));
        event.getDispatcher().register(Commands.literal("raidtoxin").requires(s -> s.hasPermission(2))
                .then(Commands.literal("set").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("percent", IntegerArgumentType.integer(0, 1_000_000)).executes(c -> {
                            int percent = IntegerArgumentType.getInteger(c, "percent");
                            ServerPlayer player = EntityArgument.getPlayer(c, "player");
                            Toxins.debugSet(player, percent * 100);
                            c.getSource().sendSuccess(() -> Component.literal("Токсины: " + percent + "%."), false);
                            return 1;
                        }))))
                .then(Commands.literal("water")
                        .executes(c -> waterStatus(c.getSource()))
                        .then(Commands.argument("percentPerSecond", DoubleArgumentType.doubleArg(0, 100))
                                .executes(c -> water(c.getSource(),
                                        (int) Math.round(100 * DoubleArgumentType.getDouble(c, "percentPerSecond")))))
                        .then(Commands.literal("reset").executes(c -> water(c.getSource(), -1))))
                .then(Commands.literal("zone")
                        .then(Commands.literal("add").then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("from", BlockPosArgument.blockPos()).then(to))))
                        .then(Commands.literal("list").executes(c -> list(c.getSource())))
                        .then(Commands.literal("remove").then(Commands.argument("id", StringArgumentType.word())
                                .suggests((c, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                        get(c.getSource().getServer()).zones.keySet(), builder))
                                .executes(c -> remove(c.getSource(), StringArgumentType.getString(c, "id")))))));
    }

    private static int water(CommandSourceStack source, int rate) {
        ToxinZones data = get(source.getServer());
        data.waterRate = rate;
        data.setDirty();
        return waterStatus(source);
    }

    private static int waterStatus(CommandSourceStack source) {
        String rate = String.format(Locale.ROOT, "%.2f", get(source.getServer()).waterGain() / 100.0);
        source.sendSuccess(() -> Component.translatable("raidstormfall.toxins.water_rate", rate), false);
        return 1;
    }

    static ListTag wandRows(MinecraftServer server,String world) {
        var result=new ListTag();
        get(server).zones.forEach((id,zone)->{
            if(!zone.world.equals(world))return;
            var row=ZoneWands.row(id,id,zone.min,zone.max);
            row.putInt("Rate",zone.rate);
            result.add(row);
        });
        return result;
    }

    static boolean wandSave(ServerPlayer player,String id,BlockPos a,BlockPos b,int rate,boolean existing) {
        var data=get(player.server);
        if(id.length()>40||rate<1||rate>10000||!existing&&data.zones.containsKey(id)
                ||data.zones.size()>=256&&!data.zones.containsKey(id))return false;
        data.zones.put(id,new Zone(ZoneWands.world(player),ZoneWands.min(a,b),ZoneWands.max(a,b),rate));
        data.setDirty();
        return true;
    }

    static boolean wandRemove(MinecraftServer server,String id) {
        var data=get(server);
        if(data.zones.remove(id)==null)return false;
        data.setDirty();
        return true;
    }

    private static int add(CommandSourceStack source, String id, BlockPos a, BlockPos b, int rate) {
        ToxinZones data = get(source.getServer());
        if (id.length() > 40 || (!data.zones.containsKey(id) && data.zones.size() >= 256)) {
            source.sendFailure(Component.literal("До 256 зон, имя до 40 знаков."));
            return 0;
        }
        BlockPos min = new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
        BlockPos max = new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
        data.zones.put(id, new Zone(source.getLevel().dimension().location().toString(), min, max, rate));
        data.setDirty();
        source.sendSuccess(() -> Component.literal("Зона «" + id + "» сохранена. " + rate + " сотых процента в секунду."), false);
        return 1;
    }

    private static int remove(CommandSourceStack source, String id) {
        ToxinZones data = get(source.getServer());
        if (data.zones.remove(id) == null) {
            source.sendFailure(Component.literal("Зона «" + id + "» не найдена."));
            return 0;
        }
        data.setDirty();
        source.sendSuccess(() -> Component.literal("Зона «" + id + "» удалена."), false);
        return 1;
    }

    private static int list(CommandSourceStack source) {
        var zones = get(source.getServer()).zones;
        if (zones.isEmpty()) source.sendSuccess(() -> Component.literal("Зон токсинов пока нет."), false);
        zones.forEach((id, zone) -> source.sendSuccess(() -> Component.literal(id + " · " + zone.world + " · "
                + zone.min.toShortString() + " → " + zone.max.toShortString() + " · " + zone.rate + " /с"), false));
        return zones.size();
    }

    private static ToxinZones load(CompoundTag tag, HolderLookup.Provider provider) {
        ToxinZones data = new ToxinZones();
        if (tag.contains("WaterRate", Tag.TAG_INT)) data.waterRate = Math.clamp(tag.getInt("WaterRate"), -1, 10000);
        for (Tag entry : tag.getList("Zones", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) entry;
            data.zones.put(row.getString("Id"), new Zone(row.getString("World"), BlockPos.of(row.getLong("Min")),
                    BlockPos.of(row.getLong("Max")), row.getInt("Rate")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag entries = new ListTag();
        zones.forEach((id, zone) -> {
            CompoundTag row = new CompoundTag();
            row.putString("Id", id);
            row.putString("World", zone.world);
            row.putLong("Min", zone.min.asLong());
            row.putLong("Max", zone.max.asLong());
            row.putInt("Rate", zone.rate);
            entries.add(row);
        });
        tag.put("Zones", entries);
        if (waterRate >= 0) tag.putInt("WaterRate", waterRate);
        return tag;
    }
}
