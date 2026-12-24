package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;

final class EnergyCase extends Item {
    private static final String OPENED = "RaidStormfallCaseOpened";
    private static final String DOUBLE_PULL = "RaidStormfallCaseDoublePull";
    private static final String FIRST_PULL = "RaidStormfallCaseFirstPull";

    EnergyCase() { super(new Item.Properties().stacksTo(1)); }

    static boolean isCase(ItemStack stack) { return !stack.isEmpty() && stack.getItem() instanceof EnergyCase; }

    static boolean opened(ItemStack stack) { return flag(stack, OPENED); }

    static boolean firstPull(ItemStack stack) { return flag(stack, FIRST_PULL); }

    private static boolean flag(ItemStack stack, String field) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        return data.contains(field) && data.copyTag().getBoolean(field);
    }

    static boolean unlatch(ItemStack stack) {
        if (flag(stack, DOUBLE_PULL) && !firstPull(stack)) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(FIRST_PULL, true));
            return false;
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(OPENED, true));
        return true;
    }

    @Override public String getDescriptionId(ItemStack stack) {
        return opened(stack) ? "item.raidstormfall.energy_case.opened" : super.getDescriptionId(stack);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player user, InteractionHand hand) {
        ItemStack stack = user.getItemInHand(hand);
        if (opened(stack) || level.dimension().equals(Bunkers.KEY) || user.isSpectator()) return InteractionResultHolder.pass(stack);
        if (user instanceof ServerPlayer player) {
            var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
            if (!data.contains(DOUBLE_PULL)) {
                CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(DOUBLE_PULL, player.getRandom().nextBoolean()));
            }
            EnergyCaseMenu.open(player, hand);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(UiText.component(opened(stack) ? "case.tooltip_opened" : "case.tooltip_closed"));
    }

    static void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive() || player.isSpectator()) continue;
            if (player.serverLevel().dimension().equals(Bunkers.KEY)) {
                if (server.overworld().getGameTime() % 20 == 0) removeFromBunkerInventory(player);
                continue;
            }
            if (server.overworld().getGameTime() % 5 != 0) continue;
            var bag = player.getInventory();
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                if (hasClosedCase(bag.getItem(slot), 0)) {
                    player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 7, 1, true, false));
                    break;
                }
            }
        }
    }

    private static boolean hasClosedCase(ItemStack stack, int depth) {
        if (stack.isEmpty()) return false;
        if (isCase(stack)) return !opened(stack);
        if (depth >= 16) return false;
        var contents = stack.get(DataComponents.CONTAINER);
        if (contents != null) for (ItemStack item : contents.nonEmptyItems()) {
            if (hasClosedCase(item, depth + 1)) return true;
        }
        var bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null) for (ItemStack item : bundle.items()) {
            if (hasClosedCase(item, depth + 1)) return true;
        }
        return false;
    }

    static void removeFromBunkerInventory(ServerPlayer player) {
        if (!player.serverLevel().dimension().equals(Bunkers.KEY)) return;
        var bag = player.getInventory();
        boolean changed = false;
        for (int i = 0; i < bag.getContainerSize(); i++) {
            ItemStack item = bag.getItem(i);
            if (!removeCases(item, 0)) continue;
            bag.setItem(i, item.isEmpty() ? ItemStack.EMPTY : item);
            changed = true;
        }
        ItemStack cursor = player.containerMenu.getCarried();
        if (removeCases(cursor, 0)) {
            player.containerMenu.setCarried(cursor.isEmpty() ? ItemStack.EMPTY : cursor);
            changed = true;
        }
        if (changed) player.containerMenu.broadcastChanges();
    }

    private static boolean removeCases(ItemStack stack, int depth) {
        if (stack.isEmpty()) return false;
        if (isCase(stack)) {
            stack.setCount(0);
            return true;
        }
        if (depth >= 16) return false;
        boolean changed = false;
        ItemContainerContents container = stack.get(DataComponents.CONTAINER);
        if (container != null) {
            List<ItemStack> items = container.stream().toList();
            boolean changedContainer = false;
            for (ItemStack item : items) changedContainer |= removeCases(item, depth + 1);
            if (changedContainer) {
                stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
                changed = true;
            }
        }
        BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null) {
            List<ItemStack> items = new ArrayList<>(bundle.itemCopyStream().toList());
            boolean changedBundle = false;
            for (ItemStack item : items) changedBundle |= removeCases(item, depth + 1);
            if (changedBundle) {
                items.removeIf(ItemStack::isEmpty);
                stack.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(items));
                changed = true;
            }
        }
        return changed;
    }
}
