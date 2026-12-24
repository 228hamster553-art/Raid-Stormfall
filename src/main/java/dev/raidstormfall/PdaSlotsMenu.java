package dev.raidstormfall;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class PdaSlotsMenu extends AbstractContainerMenu {
    private static final int PERMANENT_SLOT = PdaProfile.SLOTS;
    private static final int FIRST_INVENTORY = PERMANENT_SLOT + 1;
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredHolder<MenuType<?>, MenuType<PdaSlotsMenu>> TYPE =
            MENUS.register("pda_slots", () -> new MenuType<>(PdaSlotsMenu::new, FeatureFlags.DEFAULT_FLAGS));
    private final SimpleContainer upload = new SimpleContainer(1);
    private final Player player;
    private ItemStack rejected = ItemStack.EMPTY;

    PdaSlotsMenu(int id, Inventory bag) {
        super(TYPE.get(), id);
        player = bag.player;
        SimpleContainer installed = player instanceof ServerPlayer serverPlayer
                ? PdaProfile.get(serverPlayer).slots(serverPlayer) : new SimpleContainer(PdaProfile.SLOTS);
        for (int i = 0; i < PdaProfile.SLOTS; i++) {
            addSlot(new Slot(installed, i, 15 + i * 23, 43) {
                @Override public boolean mayPlace(ItemStack stack) {
                    var driver = FlashDrive.installed(stack);
                    if (driver == null) return false;
                    for (int j = 0; j < PdaProfile.SLOTS; j++) {
                        if (j != getContainerSlot() && FlashDrive.installed(installed.getItem(j)) == driver) return false;
                    }
                    return true;
                }
                @Override public int getMaxStackSize() { return 1; }
            });
        }
        addSlot(new Slot(upload, 0, 140, 43) {
            @Override public boolean mayPlace(ItemStack stack) { return FlashDrive.permanent(stack); }
            @Override public int getMaxStackSize() { return 1; }
        });
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(bag, 9 + row * 9 + col, 10 + col * 18, 100 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(bag, col, 10 + col * 18, 158));
    }

    static void register(IEventBus bus) { MENUS.register(bus); }

    static void open(ServerPlayer player) {
        if (PdaInterference.active(player)) return;
        player.openMenu(new SimpleMenuProvider((window, bag, viewer) -> new PdaSlotsMenu(window, bag),
                UiText.component("pda.slots")));
    }

    @Override
    public void broadcastChanges() {
        if (player instanceof ServerPlayer serverPlayer && player.isAlive()) upload(serverPlayer);
        super.broadcastChanges();
    }

    private void upload(ServerPlayer serverPlayer) {
        ItemStack stack = upload.getItem(0);
        if (stack.isEmpty()) {
            rejected = ItemStack.EMPTY;
            return;
        }
        if (stack == rejected || !FlashDrive.permanent(stack)) return;
        FlashDrive drive = (FlashDrive) stack.getItem();
        if (PdaProfile.get(serverPlayer).install(serverPlayer, drive)) {
            upload.setItem(0, ItemStack.EMPTY);
            HudNotices.send(serverPlayer, Component.translatable(drive.driver == FlashDrive.Driver.ASSISTANT
                    ? "raidstormfall.upload.assistant" : drive.driver == FlashDrive.Driver.GUIDE
                    ? "raidstormfall.upload.guide_driver" : drive.sensor != null ? "raidstormfall.upload.sensor"
                    : drive.guide ? "raidstormfall.upload.guide" : "raidstormfall.upload.track"));
        } else {
            rejected = stack;
            HudNotices.send(serverPlayer, Component.translatable(drive.driver == FlashDrive.Driver.ASSISTANT
                    ? "raidstormfall.upload.assistant_duplicate" : drive.driver == FlashDrive.Driver.GUIDE
                    ? "raidstormfall.upload.guide_driver_duplicate" : drive.sensor != null ? "raidstormfall.upload.sensor_duplicate"
                    : drive.guide ? "raidstormfall.upload.guide_duplicate" : "raidstormfall.upload.track_duplicate"));
        }
    }

    @Override public boolean stillValid(Player viewer) { return viewer == player && viewer.isAlive() && !viewer.isSpectator(); }

    @Override
    public ItemStack quickMoveStack(Player viewer, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack current = slot.getItem(), original = current.copy();
        boolean moved;
        if (index < FIRST_INVENTORY) {
            moved = moveItemStackTo(current, FIRST_INVENTORY, slots.size(), true);
        } else if (FlashDrive.permanent(current)) {
            moved = moveItemStackTo(current, PERMANENT_SLOT, FIRST_INVENTORY, false);
        } else {
            moved = moveItemStackTo(current, 0, PERMANENT_SLOT, false);
        }
        if (!moved) return ItemStack.EMPTY;
        if (current.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(viewer, current);
        return original;
    }

    void discardUpload() { upload.clearContent(); }

    @Override
    public void removed(Player viewer) {
        super.removed(viewer);
        if (viewer instanceof ServerPlayer serverPlayer) {
            if (viewer.isAlive()) upload(serverPlayer);
            clearContainer(viewer, upload);
        }
    }
}
