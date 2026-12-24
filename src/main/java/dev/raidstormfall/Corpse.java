package dev.raidstormfall;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class Corpse extends Entity {
    private static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, RaidStormfall.ID);
    static final DeferredHolder<EntityType<?>, EntityType<Corpse>> TYPE = ENTITIES.register("corpse",
            () -> EntityType.Builder.<Corpse>of(Corpse::new, MobCategory.MISC)
                    .sized(1.95F, 0.55F).fireImmune().clientTrackingRange(8).build("raidstormfall:corpse"));
    private static final EntityDataAccessor<Optional<UUID>> OWNER =
            SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final long LIFETIME = 20L * 60 * 20;
    private long raidId;
    private long expiresAt;
    private final SimpleContainer inventory = new SimpleContainer(54) {
        @Override
        public boolean stillValid(Player viewer) {
            return canLoot(viewer);
        }
    };

    private Corpse(EntityType<? extends Corpse> type, Level level) {
        super(type, level);
        noPhysics = true;
    }

    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, RaidStormfall.ID);
    static final DeferredHolder<MenuType<?>, MenuType<ChestMenu>> MENU = MENUS.register("corpse_inventory",
            () -> new MenuType<>((id, bag) -> new ChestMenu(Corpse.MENU.get(), id, bag,
                    new SimpleContainer(54), 6), FeatureFlags.DEFAULT_FLAGS));

    public static void register(IEventBus bus) {
        MENUS.register(bus);
        ENTITIES.register(bus);
    }

    public static boolean capture(ServerPlayer player, long raidId) {
        return capture(player, raidId, true);
    }

    static boolean captureModules(ServerPlayer player) {
        return capture(player, 0, false);
    }

    // If another mod rejects creation, leave the original items in place.
    private static boolean capture(ServerPlayer player, long raidId, boolean includeInventory) {
        Corpse body = null;
        if (raidId > 0 || PdaProfile.hasModules(player)) {
            ServerLevel level = player.serverLevel();
            body = new Corpse(TYPE.get(), level);
            body.entityData.set(OWNER, Optional.of(player.getUUID()));
            body.setCustomName(Component.translatable("raidstormfall.corpse.title", player.getName()));
            body.moveTo(player.getX(), player.getY(), player.getZ(), player.getYRot(), 0);
            body.raidId = raidId;
            body.expiresAt = level.getGameTime() + LIFETIME;
            if (!level.addFreshEntity(body)) return false;
            if(LegacyAccess.PDA_ENABLED)PdaProfile.moveModules(player, body.inventory, body.inventory.getContainerSize() - PdaProfile.SLOTS);
        }
        if (!includeInventory) return body != null;
        Container items = player.getInventory();
        Container crafting = player.inventoryMenu.getCraftSlots();
        for (int i = 0; i < items.getContainerSize(); i++) {
            ItemStack stack = items.removeItemNoUpdate(i);
            if (body != null && raidId > 0) body.inventory.setItem(i, stack);
        }
        int craftStart = items.getContainerSize();
        for (int i = 0; i < crafting.getContainerSize(); i++) {
            ItemStack stack = crafting.removeItemNoUpdate(i);
            if (body != null && raidId > 0) body.inventory.setItem(craftStart + i, stack);
        }
        ItemStack carried = player.containerMenu.getCarried();
        player.containerMenu.setCarried(ItemStack.EMPTY);
        if (body != null && raidId > 0) body.inventory.setItem(craftStart + crafting.getContainerSize(), carried);
        player.closeContainer();
        return true;
    }

    public Optional<UUID> owner() {
        return entityData.get(OWNER);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(OWNER, Optional.empty());
    }

    private boolean expired(ServerLevel level) {
        return level.getGameTime() >= expiresAt || (raidId > 0 && Raids.activeId(level.getServer()) != raidId);
    }

    private boolean canLoot(Player player) {
        return isAlive() && !owner().filter(player.getUUID()::equals).isPresent()
                && player.level() == level() && player.distanceToSqr(this) <= 64
                && level() instanceof ServerLevel level && !expired(level);
    }

    @Override
    public void tick() {
        super.tick();
        if (level() instanceof ServerLevel level && expired(level)) discard();
    }

    @Override
    public boolean isPickable() {
        return isAlive();
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer viewer) {
            if (owner().filter(viewer.getUUID()::equals).isPresent()) {
                HudNotices.send(viewer, Component.translatable("raidstormfall.corpse.owner_denied"));
            } else if (canLoot(viewer)) {
                viewer.openMenu(new SimpleMenuProvider((id, bag, looter) ->
                        new ChestMenu(MENU.get(), id, bag, inventory, 6), getDisplayName()));
            }
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        owner().ifPresent(uuid -> tag.putUUID("Owner", uuid));
        tag.putLong("Raid", raidId);
        tag.putLong("ExpiresAt", expiresAt);
        ContainerHelper.saveAllItems(tag, inventory.getItems(), registryAccess());
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        entityData.set(OWNER, tag.hasUUID("Owner") ? Optional.of(tag.getUUID("Owner")) : Optional.empty());
        raidId = tag.getLong("Raid");
        expiresAt = tag.getLong("ExpiresAt");
        ContainerHelper.loadAllItems(tag, inventory.getItems(), registryAccess());
    }
}
