package dev.raidstormfall;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

final class RaiderCrates extends SavedData {
    static final int SKINS = 30, VARIANTS = SKINS;
    private static final int LEGACY_VARIANTS = 15;
    static final int LIMIT = 27;
    static final int LOOT_MAX = LIMIT * 64;
    private static final String[][] DEFAULT_ITEMS = {
        {"iron_ingot", "coal", "string"},
        {"copper_ingot", "raw_iron", "torch"},
        {"gold_ingot", "lapis_lazuli", "arrow"},
        {"emerald", "iron_ingot", "bread"},
        {"amethyst_shard", "gold_nugget", "glowstone_dust"},
        {"redstone", "iron_nugget", "firework_rocket"},
        {"quartz", "copper_ingot", "experience_bottle"},
        {"diamond", "gold_ingot", "ender_pearl"},
        {"lapis_lazuli", "prismarine_shard", "heart_of_the_sea"},
        {"blaze_rod", "obsidian", "golden_apple"},
        {"gunpowder", "iron_ingot", "crossbow"},
        {"leather", "arrow", "enchanted_book"},
        {"netherite_scrap", "diamond", "ancient_debris"},
        {"bone", "rotten_flesh", "gold_nugget"},
        {"emerald", "diamond", "netherite_ingot"}
    };
    private static final Factory<RaiderCrates> FACTORY = new Factory<>(RaiderCrates::new, RaiderCrates::load, null);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, RaidStormfall.ID);
    static final DeferredHolder<MenuType<?>, MenuType<ChestMenu>> LOOT_MENU = MENUS.register("raider_crate_loot",
            () -> new MenuType<>((id, inventory) -> new ChestMenu(RaiderCrates.LOOT_MENU.get(), id,
                    inventory, new SimpleContainer(27), 3), FeatureFlags.DEFAULT_FLAGS));
    static final int MAX_PROFILES = 16384;
    private final Map<BlockPos, Integer> assignments = new LinkedHashMap<>();
    private final Map<Integer, CompoundTag> tables = new LinkedHashMap<>();
    private final Map<BlockPos, CompoundTag> contents = new LinkedHashMap<>();
    private final Map<BlockPos, SimpleContainer> openInventories = new LinkedHashMap<>();
    private record Attempt(BlockPos pos, long raid, int variant, int revision, CrateLock lock) {}
    private final Map<UUID, Attempt> attempts = new LinkedHashMap<>();
    private long cacheRaid;

    static void register(IEventBus bus) { MENUS.register(bus); }

    static RaiderCrates get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_crates");
    }

    static int variant(BlockState state) {
        for (int i = 0; i < RaidStormfall.CRATES.size(); i++) {
            if (state.is(RaidStormfall.CRATES.get(i).get())) return i + 1;
        }
        return 0;
    }

    static int variant(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
        int skin = variant(level.getBlockState(pos));
        return skin == 0 ? 0 : get(level.getServer()).assignments.getOrDefault(pos, skin);
    }

    int lastProfile() {
        return Math.max(VARIANTS, tables.keySet().stream().mapToInt(Integer::intValue).max().orElse(0));
    }

    boolean hasProfile(int id) { return id > 0 && (id <= VARIANTS || tables.containsKey(id)); }

    int create(String name) { return create(name,new CompoundTag()); }

    int create(String name,CompoundTag template) {
        int id = lastProfile() + 1;
        if (id > MAX_PROFILES || name.isBlank() || name.length() > 40) return 0;
        var table=template.copy();
        table.putString("Name",name);
        table.remove("Revision");
        if(!table.contains("Entries")){
            table.putInt("Min",1);
            table.putInt("Max",1);
            table.put("Entries",new ListTag());
        }
        setTable(id, table);
        return id;
    }

    void assign(MinecraftServer server, BlockPos pos, int profile) {
        remove(server, pos);
        assignments.put(pos.immutable(), profile);
        setDirty();
    }

    static void remove(MinecraftServer server, BlockPos pos) {
        RaiderCrates data = get(server);
        data.openInventories.remove(pos);
        data.attempts.values().removeIf(attempt -> attempt.pos.equals(pos));
        boolean changed = data.contents.remove(pos) != null;
        if (data.assignments.remove(pos) != null || changed) data.setDirty();
    }

    static boolean canAccess(ServerPlayer player, BlockPos pos, long raid) {
        if(!player.isAlive()||player.isSpectator()||Knockout.down(player)
                ||!player.serverLevel().dimension().equals(Level.OVERWORLD)||!pos.closerToCenterThan(player.position(),5))return false;
        int variant=variant(player.serverLevel(),pos);
        var data=get(player.server);
        if(variant==0||raid!=data.cacheRaid)return false;
        return switch(data.table(variant).getInt("Access")){
            case 1->Raids.corpseRaidId(player)!=0;
            case 2->Raids.activeId(player.server)==0;
            default->true;
        };
    }

    static void use(ServerPlayer player, BlockPos pos) {
        long raid = cycle(player.server);
        if (!canAccess(player, pos, raid)) {
            if(!Knockout.down(player))player.sendSystemMessage(UiText.component("equipment.crate_raid_only"));
            return;
        }
        var data = get(player.server);
        CompoundTag state = data.contents.get(pos);
        int variant = variant(player.serverLevel(), pos);
        CompoundTag settings=data.table(variant);
        long now=player.server.overworld().getGameTime();
        if(state!=null&&settings.getInt("Restock")==1&&state.contains("RefillAt")&&state.getLong("RefillAt")<=now){
            data.reroll(pos);
            state=null;
        }
        if (state != null && state.getInt("Variant") == variant) {
            data.openLoot(player, pos, raid, variant);
            return;
        }
        CrateLock lock = locker(player, pos, variant, settings);
        if (lock.stage() == CrateLock.Stage.OPEN) {
            unlock(player, pos, raid);
            return;
        }
        CompoundTag view = new CompoundTag();
        view.putInt("Hold", settings.getInt("Hold"));
        view.putInt("Hack", settings.getInt("Hack"));
        view.putInt("Revision", settings.getInt("Revision"));
        view.putInt("Stage", lock.stage().ordinal());
        view.putInt("Screws", lock.screwState());
        view.putInt("Key", CrateLock.keyIndex(pos.asLong()) + 1);
        view.putBoolean("CodePort", PdaProfile.get(player).has(player, FlashDrive.Driver.CRATE_PORT));
        view.putInt("HackLeft", lock.hackLeft(player.server.overworld().getGameTime()));
        EquipmentMenu.open(player, EquipmentMenu.CRATE, pos, variant, view);
    }

    static CrateLock locker(ServerPlayer player, BlockPos pos, int variant, CompoundTag settings) {
        var data = get(player.server);
        long raid = cycle(player.server);
        int revision = settings.getInt("Revision");
        data.attempts.values().removeIf(attempt -> attempt.raid != raid);
        Attempt attempt = data.attempts.get(player.getUUID());
        if (attempt == null || !attempt.pos.equals(pos) || variant != attempt.variant || revision != attempt.revision) {
            var lock = new CrateLock(CrateLock.Mode.fromSaved(settings.getInt("Mode")), settings.getInt("Hold"),
                    settings.getInt("Hack"), player.server.overworld().getGameTime());
            attempt = new Attempt(pos.immutable(), raid, variant, revision, lock);
            data.attempts.put(player.getUUID(), attempt);
        }
        return attempt.lock;
    }

    static CrateLock activeLock(ServerPlayer player, BlockPos pos, int revision) {
        var attempt = get(player.server).attempts.get(player.getUUID());
        return attempt == null || !attempt.pos.equals(pos) || attempt.revision != revision
                || attempt.raid != cycle(player.server)||revision!=get(player.server).table(attempt.variant).getInt("Revision") ? null : attempt.lock;
    }

    static void beginRaid(MinecraftServer server, long raid) {
        RaiderCrates data = get(server);
        data.cacheRaid = raid;
        data.contents.entrySet().removeIf(entry->{
            var state=entry.getValue();
            return data.table(state.getInt("Variant")).getInt("Restock")==0;
        });
        data.openInventories.clear();
        data.attempts.clear();
        data.setDirty();
    }

    static long cycle(MinecraftServer server){return get(server).cacheRaid;}

    static String code(long raid, BlockPos pos) { return codes(raid).get(CrateLock.keyIndex(pos.asLong())); }

    static List<String> codes(long raid) { return CrateLock.codes(raid); }

    static void unlock(ServerPlayer player, BlockPos pos, long raid) {
        if (!canAccess(player, pos, raid)) return;
        int variant = variant(player.serverLevel(), pos);
        var data = get(player.server);
        data.attempts.remove(player.getUUID());
        data.openLoot(player, pos, raid, variant);
    }

    private void openLoot(ServerPlayer player, BlockPos pos, long raid, int variant) {
        CompoundTag state = contents.get(pos);
        CompoundTag lootTable = table(variant);
        int revision = lootTable.getInt("Revision");
        long now=player.server.overworld().getGameTime();
        int restock=lootTable.getInt("Restock");
        int minutes=Math.clamp(lootTable.getInt("RestockMinutes"),1,1440);
        if(state!=null&&restock==1&&!state.contains("RefillAt")){
            state.putLong("RefillAt",now+minutes*1200L);
            setDirty();
        }
        if (state == null || state.getInt("Variant") != variant
                || restock==1&&state.getLong("RefillAt")<=now
                || state.contains("Revision") && state.getInt("Revision") != revision && !state.getBoolean("Touched")) {
            state = new CompoundTag();
            state.putLong("Pos", pos.asLong());
            state.putLong("Raid", raid);
            state.putInt("Variant", variant);
            state.putInt("Revision", revision);
            if(restock==1)state.putLong("RefillAt",now+minutes*1200L);
            state.put("Items", roll(player.registryAccess(), lootTable, player.serverLevel().random));
            contents.put(pos.immutable(), state);
            openInventories.remove(pos);
            setDirty();
        }
        SimpleContainer inventory = openInventories.get(pos);
        if (inventory == null) {
            CompoundTag stored = state;
            ServerLevel level = player.serverLevel();
            inventory = new SimpleContainer(27) {
                @Override
                public boolean stillValid(net.minecraft.world.entity.player.Player viewer) {
                    return viewer instanceof ServerPlayer sp && sp.level() == level && contents.get(pos) == stored
                            && canAccess(sp, pos, raid) && variant(sp.serverLevel(), pos) == variant;
                }
            };
            inventory.fromTag(stored.getList("Items", Tag.TAG_COMPOUND), player.registryAccess());
            inventory.addListener(changed -> {
                stored.putBoolean("Touched", true);
                stored.put("Items", ((SimpleContainer) changed).createTag(level.registryAccess()));
                setDirty();
            });
            openInventories.put(pos.immutable(), inventory);
        }
        SimpleContainer box = inventory;
        player.openMenu(new SimpleMenuProvider((id, bag, viewer) -> new ChestMenu(LOOT_MENU.get(), id, bag, box, 3),
                UiText.component("equipment.crate_number", variant)));
    }

    void reroll(BlockPos pos) {
        openInventories.remove(pos);
        if (contents.remove(pos) != null) setDirty();
    }

    private static ListTag roll(HolderLookup.Provider registries, CompoundTag table, net.minecraft.util.RandomSource random) {
        ListTag entries = table.getList("Entries", Tag.TAG_COMPOUND).copy();
        SimpleContainer loot = new SimpleContainer(27);
        int rolls = table.getInt("Min") + random.nextInt(table.getInt("Max") - table.getInt("Min") + 1);
        int total = entries.stream().map(CompoundTag.class::cast).mapToInt(entry -> entry.getInt("Weight")).sum();
        if (total <= 0) return new ListTag();
        for (int i = 0; i < rolls && total>0; i++) {
            int slot = random.nextInt(total);
            for (Tag raw : entries) {
                CompoundTag entry = (CompoundTag) raw;
                slot -= entry.getInt("Weight");
                if (slot >= 0) continue;
                if(table.getBoolean("Unique")){
                    total-=entry.getInt("Weight");
                    entries.remove(entry);
                }
                if (entry.contains("Chance") && random.nextDouble() * 100 >= entry.getDouble("Chance")) break;
                ItemStack template = template(entry, registries);
                if (template.isEmpty()) break;
                int count = entry.getInt("Min") + random.nextInt(entry.getInt("Max") - entry.getInt("Min") + 1);
                ItemStack stack = template.copyWithCount(count);
                while (!stack.isEmpty()) {
                    if (!loot.addItem(stack.split(stack.getMaxStackSize())).isEmpty()) break;
                }
                break;
            }
        }
        return loot.createTag(registries);
    }

    CompoundTag table(int variant) {
        CompoundTag table = tables.get(variant);
        if (table != null) return table.copy();
        table = new CompoundTag();
        if(variant<1||variant>VARIANTS)return table;
        int base = (variant-1)%LEGACY_VARIANTS+1;
        table.putInt("Min", base >= 12 ? 2 : 4);
        table.putInt("Max", base >= 12 ? 5 : 8);
        table.putInt("Mode", base <= 5 ? 1 : base <= 10 ? 2 : 3);
        table.putInt("Hack", 5);
        table.putInt("Hold", 5);
        ListTag entries = new ListTag();
        String[] items = DEFAULT_ITEMS[base - 1];
        entries.add(entry("minecraft:" + items[0], 10, 1, 4));
        entries.add(entry("minecraft:" + items[1], 6, 1, 2));
        entries.add(entry("minecraft:" + items[2], 2, 1, 2));
        if (variant % 4 == 0) entries.add(entry("raidstormfall:" + FlashDrive.GUIDE_UNLOCK, 1, 1, 1));
        else {
            var drivers = FlashDrive.Driver.values();
            entries.add(entry("raidstormfall:" + drivers[(variant - 1) % drivers.length].id, 1, 1, 1));
        }
        entries.add(entry("raidstormfall:" + FlashDrive.musicId((variant - 1) % FlashDrive.TRACKS.size()), 1, 1, 1));
        if (variant == 4 || variant == 10) entries.add(entry("raidstormfall:" + FlashDrive.Sensor.THERMOMETER.id, 1, 1, 1));
        if (variant == 8 || base == LEGACY_VARIANTS) entries.add(entry("raidstormfall:" + FlashDrive.Sensor.TOXINS.id, 1, 1, 1));
        if (variant == 6 || variant == 11 || base == LEGACY_VARIANTS) entries.add(entry("raidstormfall:energy_case", 1, 1, 1));
        if (base == LEGACY_VARIANTS) {
            for (int i = LEGACY_VARIANTS; i < FlashDrive.TRACKS.size(); i++) {
                entries.add(entry("raidstormfall:" + FlashDrive.musicId(i), 1, 1, 1));
            }
        }
        table.put("Entries", entries);
        return table;
    }

    static CompoundTag entry(String item, int weight, int min, int max) {
        CompoundTag entry = new CompoundTag();
        entry.putString("Item", item);
        entry.putInt("Weight", weight);
        entry.putInt("Min", min);
        entry.putInt("Max", max);
        return entry;
    }

    static CompoundTag sampledEntry(ItemStack sample, HolderLookup.Provider registries, int weight, int min, int max) {
        CompoundTag entry = entry(BuiltInRegistries.ITEM.getKey(sample.getItem()).toString(), weight, min, max);
        entry.put("Template", sample.copyWithCount(1).save(registries));
        return entry;
    }

    static ItemStack template(CompoundTag entry, HolderLookup.Provider registries) {
        if (entry.contains("Template", Tag.TAG_COMPOUND)) {
            return ItemStack.parse(registries, entry.getCompound("Template"))
                    .map(stack -> stack.copyWithCount(1)).orElse(ItemStack.EMPTY);
        }
        var item = Lifts.item(entry.getString("Item"));
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    void setTable(int variant, CompoundTag table) {
        tables.put(variant, table.copy());
        setDirty();
    }

    private static RaiderCrates load(CompoundTag tag, HolderLookup.Provider registries) {
        RaiderCrates data = new RaiderCrates();
        data.cacheRaid=tag.getLong("Cycle");
        for (Tag raw : tag.getList("Tables", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            data.tables.put(row.getInt("Variant"), row);
        }
        for (Tag raw : tag.getList("Contents", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            data.contents.put(BlockPos.of(row.getLong("Pos")), row);
            if(!tag.contains("Cycle"))data.cacheRaid=Math.max(data.cacheRaid,row.getLong("Raid"));
        }
        for (Tag raw : tag.getList("Assignments", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            int id = row.getInt("Profile");
            if (data.hasProfile(id)) data.assignments.put(BlockPos.of(row.getLong("Pos")), id);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong("Cycle",cacheRaid);
        ListTag tableList = new ListTag();
        tables.forEach((variant, table) -> {
            CompoundTag row = table.copy();
            row.putInt("Variant", variant);
            tableList.add(row);
        });
        tag.put("Tables", tableList);
        ListTag contentList = new ListTag();
        contents.values().forEach(row -> contentList.add(row.copy()));
        tag.put("Contents", contentList);
        ListTag assigned = new ListTag();
        assignments.forEach((pos, profile) -> {
            var row = new CompoundTag();
            row.putLong("Pos", pos.asLong());
            row.putInt("Profile", profile);
            assigned.add(row);
        });
        tag.put("Assignments", assigned);
        return tag;
    }
}
