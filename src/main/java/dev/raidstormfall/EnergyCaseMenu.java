package dev.raidstormfall;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

final class EnergyCaseMenu extends AbstractContainerMenu {
    static final int TOP = 1000;
    static final int MAX_PULL_PER_TICK = 155;
    static final int RETRY = 1, OPEN = 2;
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, RaidStormfall.ID);
    static final DeferredHolder<MenuType<?>, MenuType<EnergyCaseMenu>> TYPE = MENUS.register("energy_case",
            () -> new MenuType<>((id, inventory) -> new EnergyCaseMenu(id, inventory, InteractionHand.MAIN_HAND), FeatureFlags.DEFAULT_FLAGS));

    final DataSlot progress = DataSlot.standalone();
    final DataSlot stage = DataSlot.standalone();
    private final InteractionHand hand;
    private final ItemStack held;
    private final Player player;
    private int pendingPull, fallSpeed;
    private boolean slip;
    private long lastTick = Long.MIN_VALUE;

    private EnergyCaseMenu(int id, Inventory inventory, InteractionHand hand) {
        super(TYPE.get(), id);
        this.hand = hand;
        player = inventory.player;
        held = player.getItemInHand(hand);
        if (player instanceof ServerPlayer serverPlayer) {
            fallSpeed = randomSpeed(serverPlayer);
            if (EnergyCase.firstPull(held)) stage.set(RETRY);
        }
        addDataSlot(progress);
        addDataSlot(stage);
    }

    static void register(IEventBus bus) {
        MENUS.register(bus);
        bus.addListener(EnergyCaseMenu::registerNetwork);
    }

    static void open(ServerPlayer player, InteractionHand hand) {
        player.openMenu(new SimpleMenuProvider((id, inventory, user) -> new EnergyCaseMenu(id, inventory, hand),
                UiText.component("case.title")));
    }

    private static int randomSpeed(ServerPlayer player) { return 9 + player.getRandom().nextInt(13); }

    @Override public boolean stillValid(Player viewer) {
        if (!(viewer instanceof ServerPlayer)) return true;
        return viewer == player && viewer.isAlive() && !viewer.isSpectator()
                && !viewer.level().dimension().equals(Bunkers.KEY) && viewer.getItemInHand(hand) == held
                && EnergyCase.isCase(held) && (!EnergyCase.opened(held) || stage.get() == OPEN);
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

    static int step(int progress, int pull, int fallSpeed) {
        return Math.clamp(progress + Math.clamp(pull, 0, MAX_PULL_PER_TICK) - fallSpeed, 0, TOP);
    }

    @Override public void broadcastChanges() {
        if (player instanceof ServerPlayer serverPlayer && stillValid(player) && stage.get() != OPEN) tick(serverPlayer);
        super.broadcastChanges();
    }

    private void tick(ServerPlayer serverPlayer) {
        long now = EnergyCell.clock(serverPlayer.serverLevel());
        if (now == lastTick) return;
        lastTick = now;
        int next = step(progress.get(), slip ? 0 : pendingPull, slip ? fallSpeed * 3 : fallSpeed);
        pendingPull = 0;
        progress.set(next);
        if (slip) {
            if (next == 0) {
                fallSpeed = randomSpeed(serverPlayer);
                slip = false;
            }
        } else if (next == TOP) {
            if (EnergyCase.unlatch(held)) {
                stage.set(OPEN);
                serverPlayer.playNotifySound(SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 0.65F, 0.82F);
                ItemStack cell = new ItemStack(RaidStormfall.ENERGY_CELL.get());
                EnergyCell.update(cell, now, false);
                var inventory = serverPlayer.getInventory();
                if (inventory.getFreeSlot() < 0 || !inventory.add(cell)) serverPlayer.drop(cell, false);
                serverPlayer.inventoryMenu.broadcastChanges();
            } else {
                stage.set(RETRY);
                slip = true;
                serverPlayer.playNotifySound(SoundEvents.PISTON_EXTEND, SoundSource.PLAYERS, 0.55F, 1.12F);
            }
        }
    }

    record Pull(int containerId, int travel) implements CustomPacketPayload {
        static final Type<Pull> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "case_pull"));
        static final StreamCodec<ByteBuf, Pull> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Pull::containerId,
                ByteBufCodecs.VAR_INT, Pull::travel, Pull::new);
        @Override public Type<Pull> type() { return TYPE; }
    }

    private static void registerNetwork(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(Pull.TYPE, Pull.CODEC, (pull, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof EnergyCaseMenu menu
                    && menu.containerId == pull.containerId && menu.stillValid(player) && menu.stage.get() != OPEN && !menu.slip) {
                menu.pendingPull = Math.min(MAX_PULL_PER_TICK, menu.pendingPull + Math.clamp(pull.travel, 0, MAX_PULL_PER_TICK));
            }
        });
    }
}
