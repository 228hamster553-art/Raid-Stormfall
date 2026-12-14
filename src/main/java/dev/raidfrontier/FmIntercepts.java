package dev.raidfrontier;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringUtil;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class FmIntercepts extends SavedData {
    private static final int LIMIT = PdaRadio.MAX_MESSAGES;
    private static final int RED = 0xFF5555;
    private static final Factory<FmIntercepts> FACTORY = new Factory<>(FmIntercepts::new, FmIntercepts::load, null);
    private final ListTag history = new ListTag();

    static FmIntercepts get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidfrontier_fm_intercepts");
    }

    ListTag history() { return history.copy(); }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidfm").requires(source -> source.hasPermission(2))
                .then(Commands.literal("intercept")
                        .then(colorArgument(false))
                        .then(Commands.literal("from").then(Commands.argument("sender", StringArgumentType.word())
                                .suggests((c, builder) -> SharedSuggestionProvider.suggest(java.util.List.of("XXX-XXX-XXX", "random"), builder))
                                .then(colorArgument(true))))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> colorArgument(boolean explicitSender) {
        return Commands.argument("color", StringArgumentType.word())
                .suggests((c, builder) -> SharedSuggestionProvider.suggest(ChatFormatting.getNames(true, false), builder))
                .then(Commands.argument("message", StringArgumentType.greedyString()).executes(c -> send(c.getSource(),
                        explicitSender ? StringArgumentType.getString(c, "sender") : "random",
                        StringArgumentType.getString(c, "color"), StringArgumentType.getString(c, "message"))));
    }

    private static int send(CommandSourceStack source, String sender, String color, String message) {
        ChatFormatting format = ChatFormatting.getByName(color);
        if (format == null || format.getColor() == null) {
            source.sendFailure(UiText.component("intercept.invalid_color"));
            return 0;
        }
        String sign = sender.equalsIgnoreCase("random") ? randomSender(source.getLevel().random)
                : sender.toUpperCase(java.util.Locale.ROOT);
        if (!sign.matches("[A-Z]{3}-[A-Z]{3}-[A-Z]{3}")) {
            source.sendFailure(UiText.component("intercept.invalid_sender"));
            return 0;
        }
        String clean = StringUtil.filterText(message).strip();
        if (clean.isEmpty() || clean.length() > 300) {
            source.sendFailure(UiText.component("intercept.invalid_message"));
            return 0;
        }
        CompoundTag row = entry(sign, format.getColor());
        row.putString("Text", clean);
        get(source.getServer()).publish(source.getServer(), row, UiText.component("intercept.notice"), "intercept", null);
        source.sendSuccess(() -> UiText.component("intercept.sent", sign), false);
        return 1;
    }

    static String randomSender(RandomSource random) {
        StringBuilder sender = new StringBuilder(11);
        for (int i = 0; i < 9; i++) {
            if (i == 3 || i == 6) sender.append('-');
            sender.append((char) ('A' + random.nextInt(26)));
        }
        return sender.toString();
    }

    static void elevator(ServerPlayer caller, BlockPos pos, CompoundTag settings) {
        MinecraftServer server = caller.server;
        CompoundTag lift = new CompoundTag();
        lift.putString("Name", settings.getString("Name"));
        Lifts.useShortLabel(lift, pos);
        CompoundTag row = entry(randomSender(server.overworld().random), RED);
        row.put("Elevator", lift);
        get(server).publish(server, row, UiText.component("intercept.elevator_notice", Lifts.title(lift)), "lift_signal", caller);
        PdaAssistant.alert(caller, "lift_called");
    }

    private static CompoundTag entry(String sender, int color) {
        CompoundTag row = new CompoundTag();
        row.putString("From", sender);
        row.putInt("Color", color);
        return row;
    }

    static Component display(CompoundTag row) {
        var message = row.contains("Elevator", Tag.TAG_COMPOUND)
                ? UiText.component("intercept.elevator_call", Lifts.title(row.getCompound("Elevator")))
                : Component.literal(row.getString("Text"));
        var line = Component.empty();
        for (String part : row.getString("From").split("-")) {
            if (!line.getSiblings().isEmpty()) line.append("-");
            line.append(Component.literal(part).withStyle(style -> style.withObfuscated(true)));
        }
        return line.append("  ").append(message).withStyle(style -> style.withColor(row.getInt("Color")));
    }

    private void publish(MinecraftServer server, CompoundTag row, Component alert, String assistantLine, ServerPlayer caller) {
        history.add(row);
        trim();
        setDirty();
        for (var player : server.getPlayerList().getPlayers()) {
            if (player == caller || !PdaProfile.get(player).has(player, FlashDrive.Driver.FM)) continue;
            player.playNotifySound(SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 0.72F, 1.15F);
            if (PdaAssistant.enabled(player)) PdaAssistant.alert(player, assistantLine);
            else HudNotices.send(player, alert);
        }
    }

    private void trim() { while (history.size() > LIMIT) history.remove(0); }

    private static FmIntercepts load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new FmIntercepts();
        data.history.addAll(tag.getList("Signals", Tag.TAG_COMPOUND));
        data.trim();
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put("Signals", history());
        return tag;
    }
}
