package dev.raidstormfall;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class TerminalsMenu extends AbstractContainerMenu {
    static final int ZONES_PER_PAGE = 5;
    enum View { LOCKED, OWNER, VISITOR, ELEVATOR, HEATER, SHOP, ZONES, PASS }
    enum Action { UNLOCK, PASSWORD, ROTATE_GUEST, DEPLOY, ORDERS, EVACUATE, HEATER, RETURN, UPGRADES, BUY, WITHDRAW, ZONES, ZONE_PAGE, BUY_ZONE }
    final BlockPos pos;
    final View view;
    final String address;
    final String guest;
    final CompoundTag zones;
    // Identity is a server-only session token. Setting a new password revokes other open sessions.
    final byte[] credential;
    final DataSlot feedback = DataSlot.standalone();
    final DataSlot heating = DataSlot.standalone();
    final DataSlot cellCount=DataSlot.standalone(), charge=DataSlot.standalone();
    private final DataSlot ready = DataSlot.standalone();
    private final DataSlot walletLo = DataSlot.standalone(), walletHi = DataSlot.standalone();
    private final DataSlot drivesLo = DataSlot.standalone(), drivesHi = DataSlot.standalone();
    final DataSlot freeRecycler = DataSlot.standalone();

    int wallet() { return joined(walletLo, walletHi); }
    int drives() { return joined(drivesLo, drivesHi); }
    private static int joined(DataSlot lo, DataSlot hi) {
        return (hi.get() & 65535) << 16 | (lo.get() & 65535);
    }
    private final int startupTicks;
    private final long startupEnd;
    private final SimpleContainer heater;
    private final Player player;

    TerminalsMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, inventory, buf.readBlockPos(), buf.readEnum(View.class), buf.readUtf(10), buf.readUtf(6),
                new byte[0], null, buf.readVarInt(), buf.readNbt());
    }

    TerminalsMenu(int id, Inventory bag, BlockPos pos, View view, String address, String guest, byte[] credential,
                  SimpleContainer heater, int startupTicks) {
        this(id, bag, pos, view, address, guest, credential, heater, startupTicks, new CompoundTag());
    }

    TerminalsMenu(int id, Inventory bag, BlockPos pos, View view, String address, String guest, byte[] credential,
                  SimpleContainer heater, int startupTicks, CompoundTag zones) {
        super(Terminals.MENU.get(), id);
        this.pos = pos;
        this.view = view;
        this.address = address;
        this.guest = guest;
        this.zones = zones == null ? new CompoundTag() : zones;
        this.credential = credential;
        this.heater = heater == null ? new SimpleContainer(Terminals.CELL_BAYS) : heater;
        player = bag.player;
        this.startupTicks = startupTicks;
        startupEnd = player.level().getGameTime() + startupTicks;
        ready.set(startupTicks == 0 ? 1 : 0);
        addDataSlot(feedback);
        addDataSlot(heating);
        addDataSlot(ready);
        addDataSlot(cellCount);
        addDataSlot(charge);
        if (hasWallet()) {
            addDataSlot(walletLo);
            addDataSlot(walletHi);
            addDataSlot(drivesLo);
            addDataSlot(drivesHi);
            addDataSlot(freeRecycler);
            if (player instanceof ServerPlayer owner) wallet(owner);
        }
    }

    @Override
    public boolean stillValid(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return true;
        boolean elevator = view == View.ELEVATOR;
        return player.isAlive() && !player.isSpectator() && Terminals.near(serverPlayer, pos)
                && player.level().dimension().equals(elevator ? Level.OVERWORLD : Bunkers.KEY)
                && player.level().getBlockState(pos).is(elevator ? RaidStormfall.ELEVATOR.get() : RaidStormfall.TERMINAL.get())
                && (view != View.HEATER || Terminals.heaterSession(serverPlayer, pos, credential, heater))
                && (!hasWallet() || Bunkers.ownsTerminal(serverPlayer, pos));
    }

    boolean loading() {
        return ready.get() == 0;
    }

    boolean hasStartup() { return startupTicks > 0; }

    private boolean hasWallet() { return view == View.SHOP || view == View.ZONES; }

    private void wallet(ServerPlayer owner) {
        int value = BunkerEconomy.balance(owner);
        walletLo.set(value & 65535);
        walletHi.set(value >>> 16);
        int discs = BunkerEconomy.driveBalance(owner);
        drivesLo.set(discs & 65535);
        drivesHi.set(discs >>> 16);
        freeRecycler.set(BunkerEconomy.firstRecycler(owner) ? 1 : 0);
    }

    @Override
    public void broadcastChanges() {
        if (player instanceof ServerPlayer && loading() && player.level().getGameTime() >= startupEnd) {
            ready.set(1);
        }
        if (player instanceof ServerPlayer owner && view != View.ELEVATOR) {
            heating.set(Terminals.heating(owner.server, pos) ? 1 : 0);
            cellCount.set(Terminals.cellCount(owner.server,pos));
            charge.set(Terminals.charge(owner.serverLevel(),pos));
        }
        if (hasWallet() && player instanceof ServerPlayer owner) wallet(owner);
        super.broadcastChanges();
    }

    @Override public ItemStack quickMoveStack(Player viewer,int index){return ItemStack.EMPTY;}

    record Request(int containerId, int action, String text) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "station_action"));
        static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::containerId, ByteBufCodecs.VAR_INT, Request::action,
                ByteBufCodecs.stringUtf8(32), Request::text, Request::new);

        @Override
        public Type<Request> type() { return TYPE; }
    }

    static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("3").playToServer(Request.TYPE, Request.CODEC, (packet, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof TerminalsMenu menu
                    && menu.containerId == packet.containerId() && packet.action() >= 0 && packet.action() < Action.values().length) {
                Terminals.act(player, menu, Action.values()[packet.action()], packet.text());
            }
        });
    }
}
