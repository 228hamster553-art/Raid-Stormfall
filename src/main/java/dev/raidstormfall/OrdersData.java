package dev.raidstormfall;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

final class OrdersData extends SavedData {
    static final long HOUR = 3_600_000L;
    private static final Factory<OrdersData> FACTORY = new Factory<>(OrdersData::new, OrdersData::load, null);
    final Map<UUID, CompoundTag> orders = new LinkedHashMap<>();
    private final Map<UUID, ListTag> mail = new LinkedHashMap<>();

    static OrdersData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_orders");
    }

    static OrdersData load(CompoundTag root, HolderLookup.Provider access) {
        OrdersData data = new OrdersData();
        for (Tag tag : root.getList("Orders", Tag.TAG_COMPOUND)) {
            CompoundTag order = (CompoundTag) tag;
            if (order.hasUUID("Id")) data.orders.put(order.getUUID("Id"), order);
        }
        for (Tag tag : root.getList("Mail", Tag.TAG_COMPOUND)) {
            CompoundTag box = (CompoundTag) tag;
            if (box.hasUUID("Owner")) data.mail.put(box.getUUID("Owner"), box.getList("Contents", Tag.TAG_COMPOUND));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider access) {
        ListTag entries = new ListTag();
        orders.values().forEach(value -> entries.add(value.copy()));
        root.put("Orders", entries);
        ListTag boxes = new ListTag();
        mail.forEach((id, items) -> {
            CompoundTag box = new CompoundTag();
            box.putUUID("Owner", id);
            box.put("Contents", items.copy());
            boxes.add(box);
        });
        root.put("Mail", boxes);
        return root;
    }

    static boolean owns(CompoundTag order, String role, UUID player) {
        return order.hasUUID(role) && player.equals(order.getUUID(role));
    }

    static ListTag stacks(CompoundTag order, String field) {
        return order.getList(field, Tag.TAG_COMPOUND);
    }

    static List<ItemStack> decode(ListTag items, HolderLookup.Provider access) {
        return items.stream().map(tag -> ItemStack.parse(access, tag).orElse(ItemStack.EMPTY)).toList();
    }

    static ListTag encode(List<ItemStack> items, HolderLookup.Provider access) {
        ListTag result = new ListTag();
        for (ItemStack stack : items) if (!stack.isEmpty()) result.add(stack.save(access));
        return result;
    }

    int mailboxSize(UUID id) {
        ListTag box = mail.get(id);
        return box == null ? 0 : box.size();
    }

    void deliver(UUID id, ListTag items) {
        if (!items.isEmpty()) mail.computeIfAbsent(id, ignored -> new ListTag()).addAll(items.copy());
    }

    void claim(ServerPlayer player) {
        ListTag box = mail.get(player.getUUID());
        if (box == null) return;
        ListTag remaining = new ListTag();
        for (Tag original : box) {
            ItemStack stack = ItemStack.parse(player.registryAccess(), original).orElse(ItemStack.EMPTY);
            if (stack.isEmpty()) {
                remaining.add(original);
                continue;
            }
            // Insert only into real slots. Inventory.add may discard overflow in creative mode.
            for (int i = 0; i < 36 && !stack.isEmpty(); i++) {
                ItemStack slot = player.getInventory().getItem(i);
                if (ItemStack.isSameItemSameComponents(stack, slot)) {
                    int moved = Math.min(stack.getCount(), Math.max(0, slot.getMaxStackSize() - slot.getCount()));
                    slot.grow(moved);
                    stack.shrink(moved);
                }
            }
            for (int i = 0; i < 36 && !stack.isEmpty(); i++) {
                if (player.getInventory().getItem(i).isEmpty()) {
                    player.getInventory().setItem(i, stack.split(stack.getMaxStackSize()));
                }
            }
            if (!stack.isEmpty()) remaining.add(stack.save(player.registryAccess()));
        }
        if (remaining.isEmpty()) mail.remove(player.getUUID());
        else mail.put(player.getUUID(), remaining);
        player.getInventory().setChanged();
        setDirty();
    }

    void settle(CompoundTag order, boolean keepGoods, boolean payWorker) {
        if (orders.get(order.getUUID("Id")) != order) return;
        UUID author = order.getUUID("Author");
        UUID worker = order.hasUUID("Worker") ? order.getUUID("Worker") : author;
        deliver(keepGoods ? author : worker, stacks(order, "Goods"));
        deliver(payWorker ? worker : author, stacks(order, "Reward"));
        orders.remove(order.getUUID("Id"));
        setDirty();
    }

    void expire(MinecraftServer server, long now) {
        Iterator<CompoundTag> it = orders.values().iterator();
        while (it.hasNext()) {
            CompoundTag order = it.next();
            if (now < order.getLong("Deadline")) continue;
            UUID author = order.getUUID("Author");
            if (order.getString("State").equals("review")) {
                UUID worker = order.getUUID("Worker");
                deliver(worker, stacks(order, "Goods"));
                var authorShare=new java.util.ArrayList<ItemStack>();
                var workerShare=new java.util.ArrayList<ItemStack>();
                for(var item:decode(stacks(order,"Reward"),server.registryAccess())){
                    if(BunkerEconomy.isMoney(item)){
                        int value=BunkerEconomy.value(item),half=value/2;
                        authorShare.add(BunkerEconomy.currency(value-half,BunkerEconomy.isDisk(item)));
                        workerShare.add(BunkerEconomy.currency(half,BunkerEconomy.isDisk(item)));
                    } else {
                        var half=item.copyWithCount(item.getCount()/2);
                        authorShare.add(half);
                        workerShare.add(half.copy());
                    }
                }
                deliver(author,encode(authorShare,server.registryAccess()));
                deliver(worker,encode(workerShare,server.registryAccess()));
            } else {
                deliver(author, stacks(order, "Reward"));
            }
            Orders.notify(server, author, "order.expired_mail");
            if (order.hasUUID("Worker")) Orders.notify(server, order.getUUID("Worker"), "order.expired");
            it.remove();
            setDirty();
        }
    }
}
