package dev.raidstormfall;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.SavedData;

final class Lifts extends SavedData {
    private static final Factory<Lifts> FACTORY = new Factory<>(Lifts::new, Lifts::load, null);
    private static final int LIMIT = 128;
    private final Map<BlockPos, CompoundTag> lifts = new LinkedHashMap<>();

    private static Lifts get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_lifts");
    }

    static void track(MinecraftServer server, BlockPos pos) {
        Lifts data = get(server);
        if (data.lifts.size() >= LIMIT || data.lifts.containsKey(pos)) return;
        data.lifts.put(pos.immutable(), defaults(pos));
        data.setDirty();
    }

    static void remove(MinecraftServer server, BlockPos pos) {
        Lifts data = get(server);
        if (data.lifts.remove(pos) != null) data.setDirty();
    }

    private static CompoundTag defaults(BlockPos pos) {
        CompoundTag tag = new CompoundTag();
        tag.putLong("Pos", pos.asLong());
        tag.putString("Name", "Лифт " + pos.getX() + "/" + pos.getZ());
        tag.putInt("Wait", RaidSettings.WAIT_SECONDS.get());
        tag.putInt("Confirm", RaidSettings.CONFIRM_SECONDS.get());
        tag.putInt("Depart", RaidSettings.LOCK_SECONDS.get());
        tag.putString("PriceItem", "minecraft:iron_ingot");
        return tag;
    }

    static CompoundTag settings(MinecraftServer server, BlockPos pos) {
        CompoundTag tag = get(server).lifts.get(pos);
        return tag == null ? defaults(pos) : tag.copy();
    }

    static boolean update(MinecraftServer server, BlockPos pos, CompoundTag tag) {
        Lifts data = get(server);
        if (!data.lifts.containsKey(pos) && data.lifts.size() >= LIMIT) return false;
        tag.putLong("Pos", pos.asLong());
        data.lifts.put(pos.immutable(), tag.copy());
        data.setDirty();
        return true;
    }

    static boolean defaultName(String label) {
        return label.matches("Лифт -?[0-9]+/-?[0-9]+");
    }

    static void useShortLabel(CompoundTag row, BlockPos pos) {
        if (defaultName(row.getString("Name"))) row.putInt("LabelId", Math.floorMod(Long.hashCode(pos.asLong()), 10000));
    }

    static net.minecraft.network.chat.Component title(CompoundTag row) {
        String label = row.getString("Name");
        if (row.contains("LabelId", Tag.TAG_INT)) {
            return UiText.component("elevator.label", String.format(java.util.Locale.ROOT, "%04d", row.getInt("LabelId")));
        }
        return defaultName(label) ? UiText.component("elevator.label", label.substring(label.indexOf(' ') + 1))
                : net.minecraft.network.chat.Component.literal(label);
    }

    static ListTag list(MinecraftServer server) {
        RaidState raid = RaidState.get(server);
        if (raid.elevator != null) track(server, raid.elevator);
        ListTag list = new ListTag();
        get(server).lifts.forEach((pos, settings) -> {
            CompoundTag row = new CompoundTag();
            row.putLong("Pos", pos.asLong());
            row.putString("Name", settings.getString("Name"));
            row.putBoolean("Broken", broken(server, pos, settings));
            list.add(row);
        });
        return list;
    }

    private static boolean repairOnStart(CompoundTag settings) {
        return switch (settings.getInt("RepairMode")) {
            case 1 -> true;
            case 2 -> false;
            default -> RaidSettings.REPAIR_LIFTS_ON_START.get();
        };
    }

    static boolean broken(MinecraftServer server, BlockPos pos, CompoundTag settings) {
        return breakRemaining(server, pos, settings) == 0;
    }

    static long breakRemaining(MinecraftServer server, BlockPos pos, CompoundTag settings) {
        int max = settings.getInt("BreakMax");
        RaidState raid = RaidState.get(server);
        if (max <= 0 || raid.serial == 0) return -1;
        int min = Math.min(max, Math.max(1, settings.getInt("BreakMin")));
        long start = raid.started > 0 ? raid.started : raid.deadline - RaidSettings.DURATION_MINUTES.get() * 1200L;
        int delay = min + new Random(raid.serial * 0x9E3779B97F4A7C15L ^ pos.asLong()).nextInt(max - min + 1);
        long breaksAt = start + delay * 20L;
        if (raid.deadline == 0) {
            return repairOnStart(settings) && raid.ended > 0 && breaksAt <= raid.ended ? 0 : -1;
        }
        return Math.max(0, (breaksAt - Math.min(raid.deadline, server.overworld().getGameTime()) + 19) / 20);
    }

    static Item item(String id) {
        ResourceLocation name = ResourceLocation.tryParse(id);
        return name == null || !BuiltInRegistries.ITEM.containsKey(name) ? Items.AIR : BuiltInRegistries.ITEM.get(name);
    }

    static boolean hasPrice(ServerPlayer player, CompoundTag settings) {
        int needed = settings.getInt("Price");
        if (needed == 0 || player.getAbilities().instabuild) return true;
        if(settings.getString("PriceItem").equals(BunkerEconomy.PRICE_ID))return BunkerEconomy.hasDrives(player,needed);
        if(settings.getString("PriceItem").equals(BunkerEconomy.CREDIT_ID))return BunkerEconomy.balance(player)>=needed;
        Item item = item(settings.getString("PriceItem"));
        if (item == Items.AIR) return false;
        for (ItemStack stack : player.getInventory().items) {
            if (stack.is(item)) needed -= stack.getCount();
            if (needed <= 0) return true;
        }
        return false;
    }

    static void takePrice(ServerPlayer player, CompoundTag settings) {
        if (player.getAbilities().instabuild) return;
        int needed = settings.getInt("Price");
        if(settings.getString("PriceItem").equals(BunkerEconomy.PRICE_ID)) {
            BunkerEconomy.spendDrives(player,needed);
            return;
        }
        if(settings.getString("PriceItem").equals(BunkerEconomy.CREDIT_ID)) {
            BunkerEconomy.debit(player,needed);
            return;
        }
        Item item = item(settings.getString("PriceItem"));
        for (ItemStack stack : player.getInventory().items) {
            if (needed <= 0) break;
            if (!stack.is(item)) continue;
            int moved = Math.min(needed, stack.getCount());
            stack.shrink(moved);
            needed -= moved;
        }
        player.getInventory().setChanged();
    }

    private static Lifts load(CompoundTag tag, HolderLookup.Provider registries) {
        Lifts data = new Lifts();
        for (Tag entry : tag.getList("Lifts", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) entry;
            data.lifts.put(BlockPos.of(row.getLong("Pos")), row);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        lifts.values().forEach(row -> list.add(row.copy()));
        tag.put("Lifts", list);
        return tag;
    }
}
