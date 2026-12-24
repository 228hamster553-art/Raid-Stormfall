package dev.raidstormfall;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.netty.buffer.ByteBuf;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.stream.Collectors;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.MessageArgument;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringUtil;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class LocalChat {
    static final int TALK_RANGE = 32;
    static final int WHISPER_RANGE = 5;
    private static final int MAX_VISIBLE = 3;
    private static final Map<MinecraftServer, Map<UUID, ArrayDeque<Speech>>> SERVERS = new WeakHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger MESSAGE_ID = new java.util.concurrent.atomic.AtomicInteger();

    private record Speech(int entity, int id, String text, boolean whisper, long until, Set<UUID> targets, Set<UUID> visible) {}
    record Bubble(int entity, int id, String text, boolean whisper, int ticks, Vec3 anchor) implements CustomPacketPayload {
        static final Type<Bubble> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "speech_bubble"));
        private static final StreamCodec<ByteBuf, Vec3> POSITION = StreamCodec.composite(ByteBufCodecs.DOUBLE, Vec3::x,
                ByteBufCodecs.DOUBLE, Vec3::y, ByteBufCodecs.DOUBLE, Vec3::z, Vec3::new);
        static final StreamCodec<ByteBuf, Bubble> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Bubble::entity, ByteBufCodecs.VAR_INT, Bubble::id, ByteBufCodecs.stringUtf8(256), Bubble::text,
                ByteBufCodecs.BOOL, Bubble::whisper, ByteBufCodecs.VAR_INT, Bubble::ticks, POSITION, Bubble::anchor, Bubble::new);
        @Override public Type<Bubble> type() { return TYPE; }
    }

    static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Bubble.TYPE, Bubble.CODEC, (packet, context) -> SpeechBubbles.receive(packet));
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("whisper")
                .then(Commands.argument("message", StringArgumentType.greedyString()).executes(c -> {
                    ServerPlayer player = c.getSource().getPlayerOrException();
                    return say(player, StringArgumentType.getString(c, "message"), true, null) ? 1 : 0;
                })));
    }

    static int range(String text, boolean whisper) {
        if (whisper) return WHISPER_RANGE;
        return TALK_RANGE + endingCount(text, '!') * 32 - endingCount(text, '.') * 10;
    }

    static double wallDepth(String text, boolean whisper) {
        int shouts = whisper ? 0 : endingCount(text, '!');
        return shouts == 0 ? SpeechOcclusion.MAX_WALL_DEPTH : shouts * 5;
    }

    private static int endingCount(String text, char mark) {
        int count = 0, end = text.length() - 1;
        while (end >= 0 && count < 3 && text.charAt(end--) == mark) count++;
        return count;
    }

    private static Vec3 anchor(ServerPlayer player) { return player.position().add(0, player.getBbHeight() + .42, 0); }

    private static boolean nearby(ServerPlayer sender, ServerPlayer receiver, int range, double wallDepth, Vec3 anchor) {
        return sender.serverLevel() == receiver.serverLevel()
                && sender.distanceToSqr(receiver) <= range * range
                && receiver.getChatVisibility() == ChatVisiblity.FULL
                && !sender.isInvisibleTo(receiver)
                && SpeechOcclusion.audibleThrough(sender.serverLevel(), receiver.getEyePosition(), anchor, wallDepth);
    }

    static void chat(ServerChatEvent event) {
        if (event.isCanceled()) return;
        event.setCanceled(true);
        ServerPlayer sender = event.getPlayer();
        if (say(sender, event.getMessage().getString(), false, null)) {
            RaidStormfall.LOGGER.info("[Local chat] {}: {}", sender.getGameProfile().getName(), event.getRawText());
        }
    }

    private static boolean say(ServerPlayer sender, String message, boolean whisper, Set<UUID> targets) {
        String clean = StringUtil.filterText(message).strip();
        if (clean.isBlank() || clean.length() > 256) {
            sender.sendSystemMessage(UiText.component("speech.invalid"));
            return false;
        }
        var server = sender.server;
        long now = server.overworld().getGameTime();
        long duration = Math.clamp(80 + clean.length(), 100, 240);
        var active = SERVERS.computeIfAbsent(server, ignored -> new HashMap<>());
        var speech = new Speech(sender.getId(), MESSAGE_ID.incrementAndGet(), clean, whisper, now + duration, targets, new HashSet<>());
        var lines = active.computeIfAbsent(sender.getUUID(), ignored -> new ArrayDeque<>());
        if (lines.size() >= MAX_VISIBLE) hide(server, lines.removeFirst());
        lines.addLast(speech);
        audience(server, sender, speech, now);
        return true;
    }

    static void tick(MinecraftServer server) {
        var active = SERVERS.get(server);
        if (active == null || active.isEmpty()) return;
        long now = server.overworld().getGameTime();
        if (now % 4 != 0) return;
        active.entrySet().removeIf(entry -> {
            ServerPlayer sender = server.getPlayerList().getPlayer(entry.getKey());
            var lines = entry.getValue();
            lines.removeIf(speech -> {
                if (now >= speech.until() || sender == null || !sender.isAlive() || sender.getId() != speech.entity()) {
                    hide(server, speech);
                    return true;
                }
                audience(server, sender, speech, now);
                return false;
            });
            return lines.isEmpty();
        });
    }

    private static void audience(MinecraftServer server, ServerPlayer sender, Speech speech, long now) {
        int ticks = (int) (speech.until() - now);
        int range = range(speech.text(), speech.whisper());
        double wallDepth = wallDepth(speech.text(), speech.whisper());
        Vec3 anchor = anchor(sender);
        for (ServerPlayer receiver : server.getPlayerList().getPlayers()) {
            UUID id = receiver.getUUID();
            if ((speech.targets() == null || id.equals(sender.getUUID()) || speech.targets().contains(id))
                    && nearby(sender, receiver, range, wallDepth, anchor)) {
                if (speech.visible().add(id)) {
                    PacketDistributor.sendToPlayer(receiver, new Bubble(speech.entity(), speech.id(), speech.text(), speech.whisper(), ticks, anchor));
                } else if (now % 8 == 0) {
                    PacketDistributor.sendToPlayer(receiver, new Bubble(speech.entity(), speech.id(), "", speech.whisper(), ticks, anchor));
                }
            } else if (speech.visible().remove(id)) {
                PacketDistributor.sendToPlayer(receiver, new Bubble(speech.entity(), speech.id(), "", false, 0, Vec3.ZERO));
            }
        }
        speech.visible().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
    }

    private static void hide(MinecraftServer server, Speech speech) {
        for (UUID id : speech.visible()) {
            ServerPlayer receiver = server.getPlayerList().getPlayer(id);
            if (receiver != null) PacketDistributor.sendToPlayer(receiver, new Bubble(speech.entity(), speech.id(), "", false, 0, Vec3.ZERO));
        }
    }

    static void command(CommandEvent event) {
        if (event.isCanceled()) return;
        var parse = event.getParseResults();
        var root = parse.getContext();
        if (!(root.getSource().getEntity() instanceof ServerPlayer sender) || root.getNodes().isEmpty()) return;
        String command = root.getNodes().getFirst().getNode().getName();
        if (command.startsWith("minecraft:")) command = command.substring("minecraft:".length());
        var context = root.build(parse.getReader().getString()).getLastChild();
        try {
            switch (command) {
                case "msg", "tell", "w" -> {
                    var targets = EntityArgument.getPlayers(context, "targets").stream().filter(target -> nearby(sender, target, WHISPER_RANGE, SpeechOcclusion.MAX_WALL_DEPTH, anchor(sender)))
                            .map(ServerPlayer::getUUID).collect(Collectors.toSet());
                    String text = MessageArgument.getMessage(context, "message").getString();
                    event.setCanceled(true);
                    if (targets.isEmpty()) sender.sendSystemMessage(UiText.component("speech.no_nearby_target"));
                    else say(sender, text, true, targets);
                }
                case "teammsg", "tm" -> {
                    if (sender.getTeam() == null) return;
                    var targets = sender.server.getPlayerList().getPlayers().stream()
                            .filter(target -> sender.getTeam() == target.getTeam()).map(ServerPlayer::getUUID).collect(Collectors.toSet());
                    String text = MessageArgument.getMessage(context, "message").getString();
                    event.setCanceled(true);
                    say(sender, text, false, targets);
                }
                case "me" -> {
                    String text = MessageArgument.getMessage(context, "action").getString();
                    event.setCanceled(true);
                    say(sender, text, false, null);
                }
                default -> {}
            }
        } catch (IllegalArgumentException | CommandSyntaxException ignored) {
            // Let Brigadier report invalid arguments.
        }
    }
}
