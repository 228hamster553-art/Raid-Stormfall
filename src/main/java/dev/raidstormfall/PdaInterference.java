package dev.raidstormfall;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class PdaInterference {
    private static final String UNTIL = "RaidStormfallPdaJammedUntil";

    record Status(long until) implements CustomPacketPayload {
        static final Type<Status> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "pda_interference"));
        static final StreamCodec<ByteBuf, Status> CODEC = ByteBufCodecs.VAR_LONG.map(Status::new, Status::until);
        @Override public Type<Status> type() { return TYPE; }
    }

    static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Status.TYPE, Status.CODEC, (packet, context) -> PdaScreen.interference(packet.until));
    }

    static boolean active(ServerPlayer player) {
        return player.getPersistentData().getLong(UNTIL) > player.server.overworld().getGameTime();
    }

    static void jam(ServerPlayer player, int seconds) {
        long until = player.server.overworld().getGameTime() + seconds * 20L;
        var data = player.getPersistentData();
        data.putLong(UNTIL, Math.max(until, data.getLong(UNTIL)));
        PdaMusic.get(player.server).stop(player);
        if (player.containerMenu instanceof PdaSlotsMenu) player.closeContainer();
        sync(player);
        Toxins.sync(player);
        HudNotices.send(player, UiText.component("operations.emp_warning", seconds));
    }

    static void sync(ServerPlayer player) {
        long remaining = Math.max(0, player.getPersistentData().getLong(UNTIL) - player.server.overworld().getGameTime());
        long until = remaining == 0 ? 0 : player.serverLevel().getGameTime() + remaining;
        PacketDistributor.sendToPlayer(player, new Status(until));
    }

    static void reset(ServerPlayer player) {
        player.getPersistentData().remove(UNTIL);
    }
}
