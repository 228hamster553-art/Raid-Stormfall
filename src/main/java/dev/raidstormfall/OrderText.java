package dev.raidstormfall;

import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

final class OrderText {
    private OrderText() {}

    static ListTag encode(List<ItemStack> items, HolderLookup.Provider registries) {
        ListTag result = new ListTag();
        for (ItemStack item : items) {
            if (item.isEmpty()) continue;
            CompoundTag row = new CompoundTag();
            row.putInt("Count", item.getCount());
            String name = Component.Serializer.toJson(item.getHoverName(), registries);
            if (name.length() > 512) name = Component.Serializer.toJson(Component.translatable(item.getItem().getDescriptionId()), registries);
            row.putString("Name", name);
            result.add(row);
        }
        return result;
    }

    static String items(CompoundTag order, String key, HolderLookup.Provider registries) {
        if (order.contains(key, Tag.TAG_STRING)) return order.getString(key);
        ListTag items = order.getList(key, Tag.TAG_COMPOUND);
        if (items.isEmpty()) return "—";
        return items.stream().map(row -> {
            CompoundTag item = (CompoundTag) row;
            Component name = Component.Serializer.fromJson(item.getString("Name"), registries);
            return item.getInt("Count") + " × " + (name == null ? "?" : name.getString());
        }).collect(Collectors.joining(", "));
    }
}
