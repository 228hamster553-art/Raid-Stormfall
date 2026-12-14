package dev.raidfrontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

final class DebugCommands {
    private DebugCommands() {}

    static void register(RegisterCommandsEvent event) {
        var command = event.getDispatcher().register(Commands.literal("raidstormfall")
                .requires(source -> source.hasPermission(2))
                .executes(context -> help(context.getSource()))
                .then(Commands.literal("help").executes(context -> help(context.getSource())))
                .then(WorldSnapshots.commands("world"))
                .then(BunkerDebugCommands.commands())
                .then(Commands.literal("admin").executes(c -> AdminPanel.open(c.getSource())))
                .then(Commands.literal("assistant").then(Commands.literal("unlockall")
                        .executes(c -> unlockAssistant(c.getSource(), c.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player()).executes(c ->
                                unlockAssistant(c.getSource(), EntityArgument.getPlayer(c, "player"))))))
                .then(Commands.literal("status").executes(context -> status(context.getSource())))
                .then(Commands.literal("coordinates")
                        .executes(context -> coordinateStatus(context.getSource()))
                        .then(Commands.literal("on").executes(context -> coordinates(context.getSource(), true)))
                        .then(Commands.literal("off").executes(context -> coordinates(context.getSource(), false))))
                .then(Commands.literal("pause").executes(c -> pause(c.getSource(), true)))
                .then(Commands.literal("resume").executes(c -> pause(c.getSource(), false)))
                .then(Commands.literal("autoload")
                        .executes(c -> autoRollback(c.getSource(), null))
                        .then(Commands.literal("on").executes(c -> autoRollback(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> autoRollback(c.getSource(), false))))
                .then(Commands.literal("start").executes(context -> start(context.getSource())))
                .then(Commands.literal("remaining").then(Commands.argument("seconds", IntegerArgumentType.integer(0, 86400))
                        .executes(context -> remaining(context.getSource(), IntegerArgumentType.getInteger(context, "seconds")))))
                .then(Commands.literal("end").executes(context -> remaining(context.getSource(), 0)))
                .then(Commands.literal("enter").executes(context -> enter(context.getSource())))
                .then(Commands.literal("bunker").executes(context -> bunker(context.getSource())))
                .then(Commands.literal("extract").executes(context -> bunker(context.getSource())))
                .then(Commands.literal("death").executes(context -> death(context.getSource())))
                .then(Commands.literal("cooldown")
                        .then(Commands.literal("reset").executes(context -> cooldown(context.getSource(), context.getSource().getPlayerOrException(), 0))
                                .then(Commands.argument("player", EntityArgument.player()).executes(context ->
                                        cooldown(context.getSource(), EntityArgument.getPlayer(context, "player"), 0))))
                        .then(Commands.literal("set").then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("seconds", IntegerArgumentType.integer(0, 86400)).executes(context ->
                                        cooldown(context.getSource(), EntityArgument.getPlayer(context, "player"),
                                                IntegerArgumentType.getInteger(context, "seconds")))))))
                .then(Commands.literal("corpses")
                        .then(Commands.literal("list").executes(context -> corpses(context.getSource(), false)))
                        .then(Commands.literal("clear").executes(context -> corpses(context.getSource(), true)))));
        event.getDispatcher().register(Commands.literal("raidadmin").requires(source -> source.hasPermission(2))
                .executes(c -> AdminPanel.open(c.getSource())));
        event.getDispatcher().register(Commands.literal("raidfrontier").requires(source -> source.hasPermission(2))
                .executes(context -> help(context.getSource())).redirect(command));
    }

    private static int unlockAssistant(CommandSourceStack source, ServerPlayer player) {
        int count = AssistantArchive.unlockAll(player);
        source.sendSuccess(() -> UiText.component("assistant.unlock_all", count, player.getDisplayName()), false);
        return count;
    }

    static void initializeCoordinates(ServerStartedEvent event) {
        var server = event.getServer();
        RaidState state = RaidState.get(server);
        if (state.coordinatesInitialized) return;
        server.overworld().getGameRules().getRule(GameRules.RULE_REDUCEDDEBUGINFO).set(true, server);
        state.coordinatesInitialized = true;
        state.setDirty();
    }

    private static int coordinates(CommandSourceStack source, boolean visible) {
        var server = source.getServer();
        server.overworld().getGameRules().getRule(GameRules.RULE_REDUCEDDEBUGINFO).set(!visible, server);
        return coordinateStatus(source);
    }

    private static int coordinateStatus(CommandSourceStack source) {
        boolean reduced = source.getServer().overworld().getGameRules().getBoolean(GameRules.RULE_REDUCEDDEBUGINFO);
        source.sendSuccess(() -> Component.translatable(reduced
                ? "raidfrontier.coordinates.hidden" : "raidfrontier.coordinates.visible"), false);
        return 1;
    }

    private static int help(CommandSourceStack source) {
        return reply(source, """
                Raid:Stormfall debug (OP 2)
                /raidadmin — меню с командами и редакторами
                /raidstormfall module — отладка поломок и мини-игр
                /raidsatellites — редактор спутников и пресеты
                /raidevent eclipse|storm|toxic_storm [секунды] или stop — события Overworld
                /raidlift и /raidcrate — редакторы лифтов и рейдерских ящиков
                /raidstormfall world — снимок Overworld и восстановление (также /raidworld)
                /raidstormfall assistant unlockall [player] — открыть все реплики помощника
                /raidstormfall status — таймер, участники, лифт, задержки
                /raidstormfall coordinates [on|off] — координаты в F3 и на карте КПК
                /raidstormfall pause|resume — приостановить или продолжить таймер и расписание сканеров
                /raidstormfall autoload [on|off] — автоматический откат мира после рейда
                /raidmissilezone list|enable <UUID>|disable <UUID> — управление ракетными зонами
                /raidcrate create <имя> | list | assign <профиль> <x y z> | place <профиль> <x y z> <вид>
                /raidcrate chance <профиль> <строка> <процент> — шанс выпадения выбранной строки
                /raidcrate reroll <x y z> — сбросить содержимое конкретного ящика
                /raidstormfall start — запустить общий таймер
                /raidstormfall remaining <секунды> — изменить остаток времени
                /raidstormfall end — завершить рейд с обычным предупреждением и гибелью участников
                /raidstormfall enter — войти через обычные проверки терминала
                /raidstormfall bunker или extract — немедленно вернуться в бункер с вещами
                /raidstormfall death — погибнуть в рейде для проверки тела и задержки
                /raidstormfall cooldown reset [игрок] — снять задержку
                /raidstormfall cooldown set <игрок> <секунды> — задать задержку
                /raidstormfall corpses list — тела в загруженных чанках
                /raidstormfall corpses clear — удалить эти тела вместе с содержимым
                """);
    }

    private static int pause(CommandSourceStack source, boolean value) {
        RaidState raid = RaidState.get(source.getServer());
        if (raid.deadline <= source.getServer().overworld().getGameTime()) {
            source.sendFailure(UiText.component("raid.no_active"));
            return 0;
        }
        raid.paused = value;
        raid.setDirty();
        source.sendSuccess(() -> UiText.component(value ? "raid.paused" : "raid.resumed"), false);
        return 1;
    }

    private static int autoRollback(CommandSourceStack source, Boolean value) {
        RaidState raid = RaidState.get(source.getServer());
        if (value != null) {
            raid.autoRollback = value;
            raid.setDirty();
        }
        source.sendSuccess(() -> UiText.component(raid.autoRollback ? "raid.auto_on" : "raid.auto_off"), false);
        return 1;
    }

    private static int status(CommandSourceStack source) {
        RaidState state = RaidState.get(source.getServer());
        long now = source.getServer().overworld().getGameTime();
        reply(source, "Рейд #" + state.serial + ", активен: " + (state.deadline > 0)
                + (state.paused ? " (пауза)" : "") + ", осталось: " + Math.max(0, (state.deadline - now + 19) / 20) + " с"
                + ", участников: " + state.participants.size() + ", ожидают гибели: " + state.expired.size()
                + ", вызовов лифта: " + state.calls.size()
                + ", лифт: " + (state.elevator == null ? "не создан" : state.elevator.toShortString()));
        for (UUID id : state.participants) reply(source, "Участник: " + id);
        state.cooldowns.forEach((id, until) -> {
            if (until > now) reply(source, "Задержка " + id + ": " + ((until - now + 19) / 20) + " с");
        });
        return 1;
    }

    private static int start(CommandSourceStack source) {
        RaidState state = RaidState.get(source.getServer());
        if (WorldSnapshots.blocksRaid(source.getServer())) return fail(source, "Сначала завершите или отмените откат Overworld.");
        if (state.deadline > 0) return fail(source, "Рейд уже идёт. Используйте remaining для изменения таймера.");
        if (state.autoRollback && !WorldSnapshots.ensureBaseline(source.getServer())) return fail(source, "Не удалось создать снимок Overworld.");
        Raids.begin(source.getServer(), state);
        return reply(source, "Общий таймер запущен. Для входа используйте терминал или enter в бункере.");
    }

    private static int remaining(CommandSourceStack source, int seconds) {
        RaidState state = RaidState.get(source.getServer());
        if (state.deadline == 0) return fail(source, "Активного рейда нет.");
        if (seconds == 0) state.paused = false;
        state.deadline = source.getServer().overworld().getGameTime() + seconds * 20L;
        state.setDirty();
        return reply(source, "Осталось " + seconds + " с. При нуле начнётся предупреждение о гибели.");
    }

    private static int enter(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!player.serverLevel().dimension().equals(Bunkers.KEY)) return fail(source, "Сначала перейдите в бункер командой bunker.");
        Raids.deploy(player);
        return Raids.isParticipant(player) ? 1 : 0;
    }

    private static int bunker(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!player.isAlive()) return fail(source, "Сначала возродитесь.");
        if (!Bunkers.enter(player)) return fail(source, "Не удалось найти свободное место в бункере.");
        return reply(source, "Игрок возвращён в бункер. Задержка после смерти сохранена.");
    }

    private static int death(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!player.isAlive() || !Raids.isParticipant(player)) return fail(source, "Нужен живой участник рейда.");
        player.kill();
        return reply(source, "Запущена тестовая гибель участника.");
    }

    private static int cooldown(CommandSourceStack source, ServerPlayer player, int seconds) {
        RaidState state = RaidState.get(source.getServer());
        if (seconds == 0) state.cooldowns.remove(player.getUUID());
        else state.cooldowns.put(player.getUUID(), source.getServer().overworld().getGameTime() + seconds * 20L);
        state.setDirty();
        return reply(source, "Задержка для " + player.getScoreboardName() + ": " + seconds + " с.");
    }

    private static int corpses(CommandSourceStack source, boolean clear) {
        int count = 0;
        for (ServerLevel level : source.getServer().getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof Corpse corpse)) continue;
                count++;
                if (clear) corpse.discard();
                else reply(source, corpse.getUUID() + " — " + level.dimension().location() + " "
                        + corpse.blockPosition().toShortString() + ", владелец: " + corpse.owner().orElse(null));
            }
        }
        return reply(source, (clear ? "Удалено тел с содержимым: " : "Загруженных тел: ") + count);
    }

    private static int reply(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }
}
