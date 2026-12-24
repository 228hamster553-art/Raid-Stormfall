package dev.raidstormfall;

import java.util.LinkedHashSet;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

final class LocationsMenu extends AbstractContainerMenu {
    static final int PICK = 0, LIST = 1, EDIT = 2, GROUPS = 3, GROUP_EDIT = 4;
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, RaidStormfall.ID);
    static final DeferredHolder<MenuType<?>, MenuType<LocationsMenu>> TYPE = MENUS.register("locations",
            () -> IMenuTypeExtension.create(LocationsMenu::read));
    final int mode;
    final CompoundTag view;
    private final BlockPos terminal;
    private final Level level;

    private LocationsMenu(int id, Inventory inventory, int mode, BlockPos terminal, CompoundTag view) {
        super(TYPE.get(), id);
        this.mode = mode;
        this.view = view;
        this.terminal = terminal;
        level = inventory.player.level();
    }

    static void register(IEventBus bus) {
        MENUS.register(bus);
        bus.addListener(LocationsMenu::network);
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidlocation").requires(s -> s.hasPermission(2))
                .executes(c -> { list(c.getSource().getPlayerOrException()); return 1; }));
    }

    static void openPicker(ServerPlayer player, BlockPos terminal) {
        RaidLocations data = RaidLocations.get(player.server);
        if (data.isEmpty()) {
            player.closeContainer();
            Raids.deploy(player);
            return;
        }
        showPicker(player,terminal,data);
    }

    private static void showPicker(ServerPlayer player,BlockPos terminal,RaidLocations data) {
        var view = new CompoundTag();
        view.put("Rows", data.options(player));
        view.putInt("Revision",data.revision());
        open(player,PICK,terminal.immutable(),view);
    }

    private static void list(ServerPlayer player) {
        var view = new CompoundTag();
        view.put("Rows", RaidLocations.get(player.server).options(true));
        open(player, LIST, BlockPos.ZERO, view);
    }

    private static void groups(ServerPlayer player, RaidLocations data) {
        CompoundTag view = new CompoundTag();
        view.put("Groups", data.groups());
        open(player, GROUPS, BlockPos.ZERO, view);
    }

    private static void editGroup(ServerPlayer player, RaidLocations data, CompoundTag view) {
        view.put("Rows", data.options(true));
        view.putInt("Revision", data.revision());
        open(player, GROUP_EDIT, BlockPos.ZERO, view);
    }

    private static void edit(ServerPlayer player, CompoundTag row) {
        row.put("Maps", PdaMap.get(player.server).options());
        open(player, EDIT, BlockPos.ZERO, row);
    }

    private static void open(ServerPlayer player, int mode, BlockPos terminal, CompoundTag view) {
        player.openMenu(new SimpleMenuProvider((id, bag, ignored) -> new LocationsMenu(id, bag, mode, terminal, view),
                UiText.component(mode == PICK ? "locations.deploy" : "locations.editor")), buffer -> {
                    buffer.writeVarInt(mode);
                    buffer.writeBlockPos(terminal);
                    buffer.writeNbt(view);
                });
    }

    private static LocationsMenu read(int id, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        return new LocationsMenu(id, inventory, buffer.readVarInt(), buffer.readBlockPos(), buffer.readNbt());
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

    @Override public boolean stillValid(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return true;
        if (!player.isAlive() || player.isSpectator() || player.level() != level) return false;
        if (mode != PICK) return player.hasPermissions(2);
        return level.dimension().equals(Bunkers.KEY) && Terminals.near(serverPlayer, terminal)
                && level.getBlockState(terminal).is(RaidStormfall.TERMINAL.get());
    }

    record Action(int window, String action, String value) implements CustomPacketPayload {
        static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "location_action"));
        static final StreamCodec<RegistryFriendlyByteBuf, Action> CODEC = new StreamCodec<>() {
            @Override public Action decode(RegistryFriendlyByteBuf buffer) {
                return new Action(buffer.readVarInt(), buffer.readUtf(20), buffer.readUtf(4096));
            }
            @Override public void encode(RegistryFriendlyByteBuf buffer, Action action) {
                buffer.writeVarInt(action.window);
                buffer.writeUtf(action.action, 20);
                buffer.writeUtf(action.value, 4096);
            }
        };
        @Override public Type<Action> type() { return TYPE; }
    }

    private static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("2").playToServer(Action.TYPE, Action.CODEC, (request, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player && player.containerMenu instanceof LocationsMenu menu
                    && menu.containerId == request.window && menu.stillValid(player)) {
                try { menu.act(player, request); }
                catch (IllegalArgumentException error) { message(player, "locations.invalid"); }
            }
        });
    }

    private void act(ServerPlayer player, Action request) {
        RaidLocations data = RaidLocations.get(player.server);
        switch (mode) {
            case PICK, LIST -> {
                if (mode == LIST && request.action.equals("groups")) { groups(player, data); return; }
                if (mode == LIST && request.action.equals("new")) {
                    var blank = new CompoundTag();
                    blank.putLong("Pos", player.serverLevel().dimension().equals(Level.OVERWORLD)
                            ? player.blockPosition().asLong() : player.server.overworld().getSharedSpawnPos().asLong());
                    blank.putString("PriceItem", BunkerEconomy.PRICE_ID);
                    blank.putInt("Weight", 1);
                    edit(player, blank);
                    return;
                }
                if (!request.action.equals("choose")) return;
                if (mode == PICK && view.getInt("Revision") != data.revision()) {
                    message(player,"locations.stale");
                    showPicker(player,terminal,data);
                    return;
                }
                for (Tag raw : view.getList("Rows", Tag.TAG_COMPOUND)) {
                    if (!((CompoundTag) raw).getString("Choice").equals(request.value)) continue;
                    if (mode == LIST) {
                        CompoundTag row = data.find(request.value.substring(2));
                        if (row != null) edit(player, row);
                    } else {
                        CompoundTag destination = data.choose(player, request.value, player.getRandom());
                        if (destination == null) {
                            message(player, "locations.stale");
                            showPicker(player,terminal,data);
                            return;
                        }
                        player.closeContainer();
                        Raids.deploy(player, destination);
                    }
                    return;
                }
            }
            case GROUPS -> {
                if (request.action.equals("back")) { list(player); return; }
                if (request.action.equals("new")) { editGroup(player, data, new CompoundTag()); return; }
                if (!request.action.equals("choose")) return;
                CompoundTag group = data.findGroup(request.value);
                if (group == null) message(player, "locations.stale");
                else editGroup(player, data, group);
            }
            case GROUP_EDIT -> {
                if (request.action.equals("back")) { groups(player, data); return; }
                if (!request.action.equals("save") && !request.action.equals("dissolve")) return;
                if (view.getInt("Revision") != data.revision()) {
                    message(player, "locations.stale");
                    groups(player, data);
                    return;
                }
                String id = view.getString("Id");
                if (request.action.equals("dissolve")) {
                    if (!id.isEmpty()) data.dissolveGroup(id);
                    groups(player, data);
                    return;
                }
                String[] fields = request.value.split("\\|", -1);
                if (fields.length < 2 || fields.length > 130) throw new IllegalArgumentException();
                String name = label(fields[0], 32);
                boolean weighted = number(fields[1], 0, 1) == 1;
                var members = new LinkedHashSet<String>();
                for (int i = 2; i < fields.length; i++) {
                    if (!fields[i].matches("[a-z0-9_-]{1,24}") || !members.add(fields[i])) throw new IllegalArgumentException();
                }
                String result = data.saveGroup(id, name, weighted, members);
                if (result.isEmpty()) groups(player, data);
                else message(player, result);
            }
            case EDIT -> {
                if (request.action.equals("back")) { list(player); return; }
                if (request.action.equals("delete")) { data.remove(view.getString("Id")); list(player); return; }
                if (!request.action.equals("save")) return;
                String[] f = request.value.split("\\|", -1);
                if (f.length != 12) return;
                String id = RaidLocations.key(f[0]);
                if (!id.matches("[a-z0-9_-]{1,24}")) throw new IllegalArgumentException();
                String name = label(f[1], 40);
                BlockPos pos = new BlockPos(Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]));
                var overworld = player.server.overworld();
                if (!overworld.getWorldBorder().isWithinBounds(pos) || overworld.isOutsideBuildHeight(pos)
                        || overworld.isOutsideBuildHeight(pos.above())) throw new IllegalArgumentException();
                String item = f[5].strip();
                int unlockPrice = number(f[11], 0, BunkerEconomy.LIMIT);
                boolean cdPayment = item.equals(BunkerEconomy.PRICE_ID);
                int price = number(f[6], 0, cdPayment ? BunkerEconomy.LIMIT : 576);
                if (unlockPrice > 0 && price > 0 && !cdPayment) {
                    message(player, "locations.zone_cd_only");
                    return;
                }
                var priceItem = Lifts.item(item);
                if (price != 0 && priceItem == Items.AIR) throw new IllegalArgumentException();
                String group = f[7].strip();
                String map = PdaMap.key(f[10]);
                if (group.length() > 32 || !map.isEmpty() && !PdaMap.get(player.server).has(map)) throw new IllegalArgumentException();
                CompoundTag row = new CompoundTag();
                row.putString("Id", id);
                row.putString("Name", name);
                row.putLong("Pos", pos.asLong());
                row.putString("PriceItem", cdPayment ? BunkerEconomy.PRICE_ID : price == 0 ? "minecraft:air"
                        : net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(priceItem).toString());
                row.putInt("Price", price);
                row.putInt("UnlockPrice", unlockPrice);
                row.putString("Group", group);
                row.putInt("Weight", number(f[8], 1, 10000));
                row.putBoolean("Weighted", number(f[9], 0, 1) == 1);
                row.putString("Map", map);
                String result = data.saveLocation(view.getString("Id"), row);
                if (!result.isEmpty()) message(player, result);
                else list(player);
            }
            default -> {}
        }
    }

    private static int number(String input, int min, int max) {
        int result = Integer.parseInt(input);
        if (result < min || result > max) throw new IllegalArgumentException();
        return result;
    }

    private static String label(String text, int max) {
        String name = text.strip();
        if (name.isEmpty() || name.length() > max) throw new IllegalArgumentException();
        return name;
    }

    private static void message(ServerPlayer player, String message) { player.sendSystemMessage(UiText.component(message)); }
}
