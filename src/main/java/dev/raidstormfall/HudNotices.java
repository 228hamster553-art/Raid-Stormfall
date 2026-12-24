package dev.raidstormfall;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class HudNotices {
    static final int NOTICE = 0, BARRIER = 1, MISSILE_ZONE = 2, ASSISTANT = 3;

    record Message(int channel, int ticks, Component text) implements CustomPacketPayload {
        static final Type<Message> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "hud_notice"));
        static final StreamCodec<RegistryFriendlyByteBuf, Message> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Message::channel, ByteBufCodecs.VAR_INT, Message::ticks,
                ComponentSerialization.STREAM_CODEC, Message::text, Message::new);
        @Override public Type<Message> type() { return TYPE; }
    }

    static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Message.TYPE, Message.CODEC, (packet, context) -> HudNoticeClient.receive(packet));
    }

    static void send(ServerPlayer player, Component text) {
        PacketDistributor.sendToPlayer(player, new Message(NOTICE, 0, text));
    }

    static void countdown(ServerPlayer player, int channel, long remaining, Component text) {
        PacketDistributor.sendToPlayer(player, new Message(channel, (int) Math.max(0, remaining), text));
    }

    static void clear(ServerPlayer player, int channel) {
        countdown(player, channel, 0, Component.empty());
    }
}
