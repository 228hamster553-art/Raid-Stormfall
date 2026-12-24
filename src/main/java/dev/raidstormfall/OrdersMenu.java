package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public final class OrdersMenu extends AbstractContainerMenu {
    final CompoundTag view;
    final BlockPos station;
    final Level level;
    final String mode;
    private final SimpleContainer draft;

    static OrdersMenu read(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        return new OrdersMenu(id, inventory, buf.readOptional(buffer -> buffer.readBlockPos()).orElse(null), buf.readNbt());
    }

    OrdersMenu(int id, Inventory inventory, BlockPos pos, CompoundTag view) {
        super(Orders.MENU.get(), id);
        this.view = view;
        this.station = pos == null ? null : pos.immutable();
        this.level = inventory.player.level();
        this.mode = view.getString("Page");
        int rows = mode.equals("create") ? 2 : mode.equals("submit") ? 1 : 0;
        draft = new SimpleContainer(rows * 9);
        if (rows == 0) return;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(draft, row * 9 + col, 49 + col * 18, 74 + row * 24));
        }
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, 9 + row * 9 + col, 49 + col * 18, 139 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col, 49 + col * 18, 197));
    }

    void discardDraft() { draft.clearContent(); }

    List<ItemStack> contents(int start) {
        List<ItemStack> items = new ArrayList<>();
        for (int i = start; i < start + 9; i++) {
            ItemStack stack = draft.getItem(i);
            if (!stack.isEmpty()) items.add(stack.copy());
        }
        return items;
    }

    void commitDeposit() {
        // Row two contains the author's requirement samples and is always returned on close.
        for (int i = 0; i < 9; i++) draft.removeItemNoUpdate(i);
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (player instanceof net.minecraft.server.level.ServerPlayer owner &&
            (!owner.isAlive() || owner.hasDisconnected())) {
            List<ItemStack> remaining = new ArrayList<>();
            for (int i = 0; i < draft.getContainerSize(); i++) {
                ItemStack stack = draft.removeItemNoUpdate(i);
                if (!stack.isEmpty()) remaining.add(stack);
            }
            if (!remaining.isEmpty()) {
                OrdersData data = OrdersData.get(owner.server);
                data.deliver(owner.getUUID(), OrdersData.encode(remaining, owner.registryAccess()));
                data.setDirty();
            }
            return;
        }
        if (!player.level().isClientSide) clearContainer(player, draft);
    }

    @Override
    public boolean stillValid(Player player) {
        return player.isAlive() && !player.isSpectator() && level == player.level() && (station == null || station.closerToCenterThan(player.position(), 8)
            && (level.getBlockState(station).is(RaidStormfall.TERMINAL.get())
                || level.getBlockState(station).is(RaidStormfall.ELEVATOR.get())));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack before = stack.copy();
        int count = draft.getContainerSize();
        boolean moved = index < count ? moveItemStackTo(stack, count, slots.size(), true)
            : moveItemStackTo(stack, 0, count, false);
        if (!moved) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return before;
    }
}

