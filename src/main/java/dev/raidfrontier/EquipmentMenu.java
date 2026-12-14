package dev.raidfrontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

final class EquipmentMenu extends AbstractContainerMenu {
    static final int LIFTS = 0, LIFT = 1, LOOT = 2, CRATE = 3, LOOT_ITEM = 4;
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, RaidFrontier.ID);
    static final DeferredHolder<MenuType<?>, MenuType<EquipmentMenu>> TYPE = MENUS.register("equipment",
            () -> IMenuTypeExtension.create(EquipmentMenu::read));
    final int kind;
    final BlockPos pos;
    final int variant;
    final CompoundTag view;
    private final long raid;

    private final Level level;
    private long held = -1;
    private final CrateLock crateLock;
    private final SimpleContainer sample;
    final DataSlot screws = DataSlot.standalone();
    final DataSlot hackLeft = DataSlot.standalone();
    final DataSlot feedback = DataSlot.standalone();

    private EquipmentMenu(int id, Inventory inventory, int kind, BlockPos pos, int variant, CompoundTag view) {
        super(TYPE.get(), id);
        this.kind = kind;
        this.pos = pos.immutable();
        this.variant = variant;
        this.view = view;
        level = inventory.player.level();
        if (inventory.player instanceof ServerPlayer player) {
            raid = RaiderCrates.cycle(player.server);
            crateLock = kind == CRATE ? RaiderCrates.activeLock(player, pos, view.getInt("Revision")) : null;
        } else {
            raid = 0;
            crateLock = null;
        }
        sample = kind == LOOT_ITEM ? new SimpleContainer(1) : null;
        if (sample != null) addSampleSlots(inventory);
        if (kind == CRATE) {
            screws.set(view.getInt("Screws"));
            hackLeft.set(view.getInt("HackLeft"));
            addDataSlot(screws);
            addDataSlot(hackLeft);
            addDataSlot(feedback);
        }
    }

    private void addSampleSlots(Inventory inventory) {
        if (inventory.player instanceof ServerPlayer player) {
            var entries = RaiderCrates.get(player.server).table(variant).getList("Entries", Tag.TAG_COMPOUND);
            int index = view.getInt("EntryIndex");
            if (index >= 0 && index < entries.size()) {
                sample.setItem(0, RaiderCrates.template(entries.getCompound(index), player.registryAccess()));
            }
        }
        addSlot(new Slot(sample, 0, 18, 57) {
            @Override public boolean mayPlace(ItemStack stack) { return false; }
            @Override public boolean mayPickup(Player player) { return false; }
        });
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, 9 + row * 9 + col, 61 + col * 18, 126 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col, 61 + col * 18, 184));
    }

    @Override
    public void broadcastChanges() {
        if (crateLock != null && level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            screws.set(crateLock.screwState());
            hackLeft.set(crateLock.hackLeft(serverLevel.getServer().overworld().getGameTime()));
        }
        super.broadcastChanges();
    }

    static void register(IEventBus bus) {
        MENUS.register(bus);
        bus.addListener(EquipmentMenu::network);
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidlift").requires(source -> source.hasPermission(2))
                .executes(c -> { openLifts(c.getSource().getPlayerOrException()); return 1; })
                .then(Commands.literal("config").then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                    editLift(c.getSource().getPlayerOrException(), BlockPosArgument.getBlockPos(c, "pos"));
                    return 1;
                })))
                .then(Commands.literal("place").then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                    var player = c.getSource().getPlayerOrException();
                    var world = player.server.overworld();
                    BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                    if (player.serverLevel() != world || !world.hasChunkAt(pos) || world.isOutsideBuildHeight(pos)
                            || !world.getWorldBorder().isWithinBounds(pos) || !world.isEmptyBlock(pos)) {
                        message(player, "equipment.no_placement");
                        return 0;
                    }
                    if (!world.setBlockAndUpdate(pos, RaidFrontier.ELEVATOR.get().defaultBlockState())) return 0;
                    editLift(player, pos);
                    return 1;
                }))));
        event.getDispatcher().register(Commands.literal("raidcrate").requires(source -> source.hasPermission(2))
                .executes(c -> { loot(c.getSource().getPlayerOrException(), 1); return 1; })
                .then(Commands.literal("create").then(Commands.argument("name", StringArgumentType.greedyString()).executes(c -> {
                    var player = c.getSource().getPlayerOrException();
                    int id = RaiderCrates.get(player.server).create(StringArgumentType.getString(c, "name").strip());
                    if (id == 0) return 0;
                    loot(player, id);
                    return id;
                })))
                .then(Commands.literal("list").executes(c -> listCrates(c.getSource())))
                .then(crateLimits("rolls", false))
                .then(crateLimits("amount", true))
                .then(Commands.literal("reroll").then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> rerollCrate(c.getSource(), BlockPosArgument.getBlockPos(c, "pos")))))
                .then(Commands.literal("chance")
                        .then(Commands.argument("profile", IntegerArgumentType.integer(1, RaiderCrates.MAX_PROFILES))
                        .then(Commands.argument("row", IntegerArgumentType.integer(1, RaiderCrates.LIMIT))
                        .then(Commands.argument("percent", DoubleArgumentType.doubleArg(0, 100)).executes(c ->
                                crateChance(c.getSource(), IntegerArgumentType.getInteger(c, "profile"),
                                        IntegerArgumentType.getInteger(c, "row"), DoubleArgumentType.getDouble(c, "percent")))))))
                .then(Commands.literal("place").then(Commands.argument("profile", IntegerArgumentType.integer(1, RaiderCrates.MAX_PROFILES))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .then(Commands.argument("skin", IntegerArgumentType.integer(1, RaiderCrates.SKINS)).executes(c ->
                                configureCrate(c.getSource(), BlockPosArgument.getBlockPos(c, "pos"),
                                        IntegerArgumentType.getInteger(c, "profile"), IntegerArgumentType.getInteger(c, "skin")))))))
                .then(Commands.literal("assign").then(Commands.argument("profile", IntegerArgumentType.integer(1, RaiderCrates.MAX_PROFILES))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c ->
                                configureCrate(c.getSource(), BlockPosArgument.getBlockPos(c, "pos"),
                                        IntegerArgumentType.getInteger(c, "profile"), 0)))))
                .then(Commands.argument("variant", IntegerArgumentType.integer(1, RaiderCrates.MAX_PROFILES)).executes(c -> {
                    int id = IntegerArgumentType.getInteger(c, "variant");
                    if (!RaiderCrates.get(c.getSource().getServer()).hasProfile(id)) return 0;
                    loot(c.getSource().getPlayerOrException(), id);
                    return 1;
                })));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack>
            crateLimits(String command, boolean entry) {
        var limits = Commands.argument("min", IntegerArgumentType.integer(entry ? 1 : 0, RaiderCrates.LOOT_MAX))
                .then(Commands.argument("max", IntegerArgumentType.integer(entry ? 1 : 0, RaiderCrates.LOOT_MAX)).executes(c -> {
                    var source = c.getSource();
                    int profile = IntegerArgumentType.getInteger(c, "profile");
                    int min = IntegerArgumentType.getInteger(c, "min"), max = IntegerArgumentType.getInteger(c, "max");
                    RaiderCrates crates = RaiderCrates.get(source.getServer());
                    if (min > max || !crates.hasProfile(profile)) {
                        source.sendFailure(UiText.component("equipment.invalid_loot_range"));
                        return 0;
                    }
                    var table = crates.table(profile);
                    CompoundTag row = table;
                    if (entry) {
                        var rows = table.getList("Entries", Tag.TAG_COMPOUND);
                        int index = IntegerArgumentType.getInteger(c, "row") - 1;
                        if (index >= rows.size()) {
                            source.sendFailure(UiText.component("equipment.invalid_loot_range"));
                            return 0;
                        }
                        row = rows.getCompound(index);
                    }
                    row.putInt("Min", min);
                    row.putInt("Max", max);
                    table.putInt("Revision", table.getInt("Revision") + 1);
                    crates.setTable(profile, table);
                    source.sendSuccess(() -> UiText.component("equipment.loot_range_saved", profile, min, max), false);
                    return 1;
                }));
        var profile = Commands.argument("profile", IntegerArgumentType.integer(1, RaiderCrates.MAX_PROFILES));
        if (entry) profile.then(Commands.argument("row", IntegerArgumentType.integer(1, RaiderCrates.LIMIT)).then(limits));
        else profile.then(limits);
        return Commands.literal(command).then(profile);
    }

    private static int rerollCrate(net.minecraft.commands.CommandSourceStack source, BlockPos pos) {
        var world = source.getServer().overworld();
        if (source.getLevel() != world || !world.hasChunkAt(pos) || RaiderCrates.variant(world, pos) == 0) {
            source.sendFailure(UiText.component("equipment.no_crate"));
            return 0;
        }
        RaiderCrates.get(source.getServer()).reroll(pos);
        source.sendSuccess(() -> UiText.component("equipment.crate_rerolled", pos.toShortString()), false);
        return 1;
    }

    private static int crateChance(net.minecraft.commands.CommandSourceStack source, int profile, int row, double percent) {
        RaiderCrates data = RaiderCrates.get(source.getServer());
        if (!data.hasProfile(profile)) return 0;
        var table = data.table(profile);
        var entries = table.getList("Entries", Tag.TAG_COMPOUND);
        if (row > entries.size()) return 0;
        entries.getCompound(row - 1).putDouble("Chance", percent);
        table.putInt("Revision", table.getInt("Revision") + 1);
        data.setTable(profile, table);
        source.sendSuccess(() -> UiText.component("equipment.crate_saved", profile), false);
        return 1;
    }

    private static int listCrates(net.minecraft.commands.CommandSourceStack source) {
        RaiderCrates data = RaiderCrates.get(source.getServer());
        source.sendSuccess(() -> UiText.component("equipment.builtin_crates", RaiderCrates.VARIANTS), false);
        for (int id = RaiderCrates.VARIANTS + 1; id <= data.lastProfile(); id++) {
            if (!data.hasProfile(id)) continue;
            var text = Component.literal("#" + id + "  " + data.table(id).getString("Name"));
            source.sendSuccess(() -> text, false);
        }
        return 1;
    }

    private static int configureCrate(net.minecraft.commands.CommandSourceStack source, BlockPos pos, int profile, int skin) {
        var world = source.getServer().overworld();
        RaiderCrates data = RaiderCrates.get(source.getServer());
        if (!data.hasProfile(profile) || source.getLevel() != world || !world.hasChunkAt(pos)
                || world.isOutsideBuildHeight(pos) || !world.getWorldBorder().isWithinBounds(pos)) {
            source.sendFailure(UiText.component("equipment.no_placement"));
            return 0;
        }
        if (skin == 0 ? RaiderCrates.variant(world.getBlockState(pos)) == 0
                : !world.isEmptyBlock(pos) || !world.setBlockAndUpdate(pos, RaidFrontier.CRATES.get(skin - 1).get().defaultBlockState())) {
            source.sendFailure(UiText.component("equipment.no_placement"));
            return 0;
        }
        data.assign(source.getServer(), pos, profile);
        source.sendSuccess(() -> UiText.component("equipment.assigned_crate", profile, pos.toShortString()), false);
        return 1;
    }

    private static void openLifts(ServerPlayer player) {
        CompoundTag list = new CompoundTag();
        list.put("Lifts", Lifts.list(player.server));
        open(player, LIFTS, BlockPos.ZERO, 0, list);
    }

    private static void editLift(ServerPlayer player, BlockPos pos) {
        var world = player.server.overworld();
        if (!world.getWorldBorder().isWithinBounds(pos) || !world.getBlockState(pos).is(RaidFrontier.ELEVATOR.get())) {
            message(player, "equipment.no_elevator");
            return;
        }
        Lifts.track(player.server, pos);
        open(player, LIFT, pos, 0, Lifts.settings(player.server, pos));
    }

    private static void loot(ServerPlayer player, int variant) { loot(player, variant, 0); }

    private static void loot(ServerPlayer player, int variant, int index) {
        var view = RaiderCrates.get(player.server).table(variant);
        view.putInt("EditingIndex", index);
        view.putInt("LastProfile", RaiderCrates.get(player.server).lastProfile());
        for (Tag entry : view.getList("Entries", Tag.TAG_COMPOUND)) ((CompoundTag) entry).remove("Template");
        open(player, LOOT, BlockPos.ZERO, variant, view);
    }

    private void editSample(ServerPlayer player, CompoundTag table, ListTag entries, int index) {
        var view = new CompoundTag();
        view.putInt("Revision", table.getInt("Revision"));
        view.putInt("EntryIndex", index);
        if (index == entries.size()) {
            view.putInt("Weight", 1);
            view.putInt("Min", 1);
            view.putInt("Max", 1);
        } else {
            var entry = entries.getCompound(index);
            view.putInt("Weight", entry.getInt("Weight"));
            if (entry.contains("Chance")) view.putDouble("Chance", entry.getDouble("Chance"));
            view.putInt("Min", entry.getInt("Min"));
            view.putInt("Max", entry.getInt("Max"));
        }
        open(player, LOOT_ITEM, BlockPos.ZERO, variant, view);
    }

    static void open(ServerPlayer player, int kind, BlockPos pos, int variant, CompoundTag view) {
        player.openMenu(new SimpleMenuProvider((id, inventory, owner) -> new EquipmentMenu(id, inventory, kind, pos, variant, view),
                UiText.component(switch (kind) {
                    case LIFTS, LIFT -> "equipment.elevators";
                    case LOOT -> "equipment.loot";
                    case LOOT_ITEM -> "equipment.sample";
                    default -> "equipment.crate";
                })), buf -> {
                    buf.writeVarInt(kind); buf.writeBlockPos(pos); buf.writeVarInt(variant); buf.writeNbt(view);
                });
    }

    private static EquipmentMenu read(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        return new EquipmentMenu(id, inventory, buf.readVarInt(), buf.readBlockPos(), buf.readVarInt(), buf.readNbt());
    }

    @Override
    public void clicked(int slot, int button, ClickType type, Player player) {
        if (sample != null && slot == 0) {
            if (type == ClickType.PICKUP && stillValid(player)) {
                ItemStack carried = getCarried();
                if (!carried.isEmpty()) sample.setItem(0, carried.copyWithCount(1));
                else if (button == 1) sample.setItem(0, ItemStack.EMPTY);
            }
            return;
        }
        super.clicked(slot, button, type, player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        if (sample != null && slot > 0 && slot < slots.size() && stillValid(player)) {
            ItemStack stack = getSlot(slot).getItem();
            if (!stack.isEmpty()) sample.setItem(0, stack.copyWithCount(1));
        }
        return ItemStack.EMPTY;
    }

    @Override public boolean stillValid(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return true;
        if (!player.isAlive() || level != player.level()) return false;
        if (kind != CRATE) return player.hasPermissions(2);
        return crateLock != null && crateLock == RaiderCrates.activeLock(serverPlayer, pos, view.getInt("Revision"))
                && RaiderCrates.canAccess(serverPlayer, pos, raid) && RaiderCrates.variant(serverPlayer.serverLevel(), pos) == variant;
    }

    record Action(int id, String action, String values) implements CustomPacketPayload {
        static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID, "equipment_action"));
        static final StreamCodec<RegistryFriendlyByteBuf, Action> CODEC = new StreamCodec<>() {
            @Override public Action decode(RegistryFriendlyByteBuf b) { return new Action(b.readVarInt(), b.readUtf(20), b.readUtf(512)); }
            @Override public void encode(RegistryFriendlyByteBuf b, Action a) {
                b.writeVarInt(a.id); b.writeUtf(a.action, 20); b.writeUtf(a.values, 512);
            }
        };
        @Override public Type<Action> type() { return TYPE; }
    }

    private static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(Action.TYPE, Action.CODEC, (action, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof EquipmentMenu menu
                    && menu.containerId == action.id && menu.stillValid(player)) {
                try { menu.act(player, action); }
                catch (IllegalArgumentException e) { message(player, "equipment.invalid"); }
            }
        });
    }

    private void act(ServerPlayer player, Action action) {
        if (kind == CRATE) {
            unlock(player, action);
            return;
        }
        String[] fields = action.values.split("\\|", -1);
        switch (kind) {
            case LIFTS -> {
                if (!action.action.equals("select")) return;
                BlockPos target = BlockPos.of(Long.parseLong(action.values));
                for (Tag raw : view.getList("Lifts", Tag.TAG_COMPOUND)) {
                    if (((CompoundTag) raw).getLong("Pos") == target.asLong()) {
                        editLift(player, target);
                        break;
                    }
                }
            }
            case LIFT -> {
                if (action.action.equals("back")) openLifts(player);
                if (!action.action.equals("save") || fields.length != 10) return;
                if (!player.server.overworld().getBlockState(pos).is(RaidFrontier.ELEVATOR.get())) {
                    message(player, "equipment.removed");
                    return;
                }
                CompoundTag tag = new CompoundTag();
                tag.putString("Name", label(fields[0], 32));
                tag.putInt("Wait", number(fields[1], 1, 600));
                tag.putInt("Confirm", number(fields[2], 1, 600));
                tag.putInt("Depart", number(fields[3], 1, 120));
                tag.putInt("BreakMin", number(fields[4], 0, 86400));
                tag.putInt("BreakMax", number(fields[5], tag.getInt("BreakMin"), 86400));
                tag.putString("PriceItem", itemId(fields[6], fields[7].equals("0")));
                tag.putInt("Price", number(fields[7], 0, 576));
                tag.putBoolean("SoundOff", number(fields[8], 0, 1) == 0);
                tag.putInt("RepairMode", number(fields[9], 0, 2));
                if (Lifts.update(player.server, pos, tag)) {
                    message(player, "equipment.elevator_saved");
                    editLift(player, pos);
                } else message(player, "equipment.limit");
            }
            case LOOT, LOOT_ITEM -> editLoot(player, action, fields);
            default -> {}
        }
    }

    private void editLoot(ServerPlayer player, Action action, String[] fields) {
        if (kind == LOOT_ITEM && action.action.equals("back")) {
            loot(player, variant, view.getInt("EntryIndex"));
            return;
        }
        if (kind == LOOT_ITEM && !action.action.equals("sampleSave")) return;
        if (action.action.equals("variant")) {
            int id = number(action.values, 1, RaiderCrates.MAX_PROFILES);
            if (RaiderCrates.get(player.server).hasProfile(id)) loot(player, id);
            return;
        }
        RaiderCrates data = RaiderCrates.get(player.server);
        CompoundTag table = data.table(variant);
        if (table.getInt("Revision") != view.getInt("Revision")) {
            message(player, "equipment.changed");
            loot(player, variant);
            return;
        }
        ListTag entries = table.getList("Entries", Tag.TAG_COMPOUND);
        int selected = view.getInt("EditingIndex");
        switch (action.action) {
            case "sample" -> {
                int index = number(action.values, 0, Math.min(entries.size(), RaiderCrates.LIMIT - 1));
                editSample(player, table, entries, index);
                return;
            }
            case "sampleSave" -> {
                if (kind != LOOT_ITEM || fields.length != 4) return;
                ItemStack stack = sample.getItem(0);
                if (stack.isEmpty()) {
                    message(player, "equipment.no_sample");
                    return;
                }
                int index = number(Integer.toString(view.getInt("EntryIndex")), 0,
                        Math.min(entries.size(), RaiderCrates.LIMIT - 1));
                int min = number(fields[1], 1, RaiderCrates.LOOT_MAX);
                CompoundTag entry = RaiderCrates.sampledEntry(stack, player.registryAccess(),
                        number(fields[0], 1, 10000), min, number(fields[2], min, RaiderCrates.LOOT_MAX));
                setChance(entry, fields[3]);
                if (index == entries.size()) entries.add(entry);
                else entries.set(index, entry);
                selected = index;
            }
            case "createProfile", "copyProfile" -> {
                String name=action.values.strip();
                if(name.indexOf('|')>=0||name.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException();
                int id=action.action.equals("copyProfile")?data.create(name,table):data.create(name);
                if(id==0)throw new IllegalArgumentException();
                loot(player,id);
                return;
            }
            case "table" -> {
                if (fields.length != 10) return;
                String name=fields[5].strip();
                if(name.length()>40||name.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException();
                table.putString("Name",name);
                table.putInt("Access",number(fields[6],0,2));
                table.putInt("Restock",number(fields[7],0,2));
                table.putInt("RestockMinutes",number(fields[8],1,1440));
                table.putBoolean("Unique",number(fields[9],0,1)==1);
                table.putInt("Min", number(fields[0], 0, RaiderCrates.LOOT_MAX));
                table.putInt("Max", number(fields[1], table.getInt("Min"), RaiderCrates.LOOT_MAX));
                table.putInt("Mode", number(fields[2], 0, 4));
                table.putInt("Hack", number(fields[3], 0, 120));
                table.putInt("Hold", number(fields[4], 0, 60));
            }
            case "entry" -> {
                if (fields.length != 6) return;
                int index = number(fields[0], 0, entries.size());
                if (index >= RaiderCrates.LIMIT) throw new IllegalArgumentException();
                int min = number(fields[3], 1, RaiderCrates.LOOT_MAX);
                CompoundTag entry = RaiderCrates.entry(itemId(fields[1], false), number(fields[2], 1, 10000),
                        min, number(fields[4], min, RaiderCrates.LOOT_MAX));
                setChance(entry, fields[5]);
                if (index == entries.size()) entries.add(entry);
                else {
                    CompoundTag previous = entries.getCompound(index);
                    if (sameItemId(previous.getString("Item"), entry.getString("Item"))
                            && previous.contains("Template", Tag.TAG_COMPOUND)) {
                        entry.put("Template", previous.getCompound("Template").copy());
                    }
                    entries.set(index, entry);
                }
                selected = index;
            }
            case "remove" -> {
                selected = number(action.values, 0, entries.size() - 1);
                entries.remove(selected);
            }
            default -> { return; }
        }
        table.put("Entries", entries);
        table.putInt("Revision", table.getInt("Revision") + 1);
        data.setTable(variant, table);
        message(player, "equipment.crate_saved", variant);
        loot(player, variant, selected);
    }

    private static void setChance(CompoundTag entry, String value) {
        if (value.isBlank()) return;
        double chance = Double.parseDouble(value.strip().replace(',', '.'));
        if (!Double.isFinite(chance) || chance < 0 || chance > 100) throw new IllegalArgumentException();
        entry.putDouble("Chance", chance);
    }

    private void unlock(ServerPlayer player, Action action) {
        if(Knockout.down(player)||ToxinIllness.interrupt(player))return;
        long now = player.server.overworld().getGameTime();
        CrateLock.Stage previous = crateLock.stage();
        switch (previous) {
            case CLAMP -> {
                switch (action.action) {
                    case "hold" -> { if (held < 0) held = now; }
                    case "advance" -> crateLock.releaseClamp(held, now);
                    case "release" -> {
                        crateLock.releaseClamp(held, now);
                        held = -1;
                    }
                    default -> {}
                }
            }
            case SCREWS -> {
                if (action.action.equals("screw")) crateLock.turn(number(action.values, 0, CrateLock.SCREW_COUNT - 1), now);
            }
            case CODE -> {
                if (action.action.equals("code")) {
                    var result = crateLock.submit(action.values, RaiderCrates.code(raid, pos), now);
                    feedback.set(result.ordinal());
                }
            }
            default -> {}
        }
        if (crateLock.stage() != previous) RaiderCrates.use(player, pos);
        else broadcastChanges();
    }

    private static int number(String text, int min, int max) {
        int i = Integer.parseInt(text.strip());
        if (i < min || i > max) throw new IllegalArgumentException();
        return i;
    }

    private static String label(String text, int max) {
        String value = text.strip();
        if (value.isEmpty() || value.length() > max) throw new IllegalArgumentException();
        return value;
    }

    private static boolean sameItemId(String left, String right) {
        return Lifts.item(left) == Lifts.item(right);
    }

    private static String itemId(String text, boolean optional) {
        String id = label(text, 128);
        if (!optional && Lifts.item(id) == Items.AIR) throw new IllegalArgumentException();
        if (optional && Lifts.item(id) == Items.AIR) return "minecraft:air";
        return id;
    }

    private static void message(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(UiText.component(key, args));
    }
}
