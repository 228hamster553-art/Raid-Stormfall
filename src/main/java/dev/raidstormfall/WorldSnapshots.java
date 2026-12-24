package dev.raidstormfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.io.IOException;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

final class WorldSnapshots {
    private record RestoreJob(String id, CompletableFuture<Void> prepared) {}
    private static final Map<MinecraftServer, RestoreJob> JOBS = new WeakHashMap<>();

    private WorldSnapshots() {}

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(commands("raidworld").requires(source -> source.hasPermission(2)));
    }

    static LiteralArgumentBuilder<CommandSourceStack> commands(String name) {
        return Commands.literal(name)
                .executes(context -> run(context.getSource(), "status"))
                .then(Commands.literal("status").executes(context -> run(context.getSource(), "status")))
                .then(Commands.literal("save").executes(context -> run(context.getSource(), "save")))
                .then(Commands.literal("verify").executes(context -> run(context.getSource(), "verify")))
                .then(Commands.literal("restore").executes(context -> run(context.getSource(), "queue"))
                        .then(Commands.literal("confirm").executes(context -> run(context.getSource(), "confirm"))))
                .then(Commands.literal("cancel-restore").executes(context -> run(context.getSource(), "cancel")));
    }

    private static int run(CommandSourceStack source, String action) {
        MinecraftServer server = source.getServer();
        OverworldArchive archive = archive(server);
        try {
            String latest = archive.latest();
            String pending = archive.pending();
            return switch (action) {
                case "status" -> reply(source, "Снимок " + (latest == null ? "отсутствует" : latest)
                        + " · откат " + (pending == null ? "не запрошен" : "в очереди")
                        + (JOBS.containsKey(server) ? " · снимок готовится к применению" : "")
                        + " · автооткат включён");
                case "save" -> {
                    idle(server);
                    if (pending != null || JOBS.containsKey(server)) throw new IOException("Сначала отмените запрос на откат и дождитесь завершения копирования.");
                    reply(source, "Сохраняю Overworld. На время копирования сервер приостановит тики.");
                    yield reply(source, "Снимок Overworld сохранён — " + save(server, archive));
                }
                case "verify" -> {
                    if (latest == null) throw new IOException("Сначала создайте снимок.");
                    yield reply(source, "Проверка SHA-256 пройдена. Файлов " + archive.verify(latest) + ".");
                }
                case "queue" -> {
                    idle(server);
                    if (latest == null) throw new IOException("Сначала создайте снимок.");
                    if (JOBS.containsKey(server)) throw new IOException("Снимок уже готовится к применению.");
                    if (pending == null) archive.request(latest);
                    yield reply(source, "Откат запрошен. /raidworld restore confirm применит снимок без перезапуска. "
                            + "/raidworld cancel-restore отменит запрос.");
                }
                case "confirm" -> {
                    idle(server);
                    if (pending == null) throw new IOException("Сначала выполните /raidworld restore.");
                    if (JOBS.containsKey(server)) throw new IOException("Снимок уже готовится к применению.");
                    prepare(server, archive, pending);
                    yield reply(source, "Подготовка отката началась.");
                }
                case "cancel" -> reply(source, archive.cancel() ? "Запрос на откат отменён." : "Запроса на откат нет.");
                default -> 0;
            };
        } catch (IOException error) {
            RaidStormfall.LOGGER.error("Операция со снимком Overworld завершилась ошибкой.", error);
            source.sendFailure(Component.literal(error.getMessage() == null ? "Ошибка ввода-вывода." : error.getMessage()));
            return 0;
        }
    }

    static void beforeStart(ServerAboutToStartEvent event) {
        try {
            if (archive(event.getServer()).restoreAtStartup()) {
                RaidStormfall.LOGGER.info("Снимок Overworld применён до загрузки измерений.");
            }
        } catch (OverworldArchive.RevertedRestore error) {
            RaidStormfall.LOGGER.error("Откат отменён. Исходные файлы Overworld на месте. "
                    + "Запрос можно снять командой /raidworld cancel-restore.", error);
        } catch (IOException error) {
            throw new IllegalStateException("Не удалось восстановить Overworld. Подробности в журнале сервера.", error);
        }
    }

    static void onLogin(ServerPlayer player) {
        try {
            String lastRestore = archive(player.server).lastRestore();
            var data = player.getPersistentData();
            if (lastRestore == null || lastRestore.equals(data.getString("OverworldRestoreSeen"))) return;
            if (player.level().dimension().equals(Level.OVERWORLD) && player.isAlive() && !Raids.isParticipant(player)) {
                if (!Bunkers.enter(player)) return;
                Notices.send(player, "Overworld восстановлен. Вы вернулись в свой бункер.");
            }
            data.putString("OverworldRestoreSeen", lastRestore);
        } catch (IOException error) {
            RaidStormfall.LOGGER.error("Не удалось прочитать номер последнего отката.", error);
        }
    }

    static boolean blocksRaid(MinecraftServer server) {
        try {
            return archive(server).pending() != null;
        } catch (IOException error) {
            RaidStormfall.LOGGER.error("Не удалось прочитать запрос на откат Overworld.", error);
            return true;
        }
    }

    static boolean ensureBaseline(MinecraftServer server) {
        OverworldArchive archive = archive(server);
        try {
            if (archive.latest() == null) {
                broadcast(server, "Создаётся исходный снимок Overworld для рейдов.");
                save(server, archive);
            }
            return true;
        } catch (IOException error) {
            RaidStormfall.LOGGER.error("Не удалось создать исходный снимок Overworld.", error);
            return false;
        }
    }

    private static String save(MinecraftServer server, OverworldArchive archive) throws IOException {
        server.overworld().save(null, true, false);
        return archive.save();
    }

    static void onRaidEnded(MinecraftServer server) {
        if (!RaidState.get(server).autoRollback) return;
        try {
            OverworldArchive archive = archive(server);
            String latest = archive.latest();
            if (latest != null && archive.pending() == null && !JOBS.containsKey(server)) {
                archive.request(latest);
                prepare(server, archive, latest);
            } else if (latest == null) {
                broadcast(server, "Для отката нет снимка Overworld.");
            }
        } catch (IOException error) {
            RaidStormfall.LOGGER.error("Автоматический откат Overworld не поставлен в очередь.", error);
        }
    }

    private static void prepare(MinecraftServer server, OverworldArchive archive, String id) {
        PdaMap.beforeRestore(server);
        broadcast(server, "Готовится откат Overworld. Следующий рейд откроется после восстановления.");
        CompletableFuture<Void> prepared = CompletableFuture.runAsync(() -> {
            try {
                archive.prepare(id);
            } catch (IOException error) {
                throw new CompletionException(error);
            }
        }, Util.ioPool());
        JOBS.put(server, new RestoreJob(id, prepared));
    }

    static void tick(MinecraftServer server) {
        RestoreJob job = JOBS.get(server);
        if (job == null || !job.prepared.isDone()) return;
        JOBS.remove(server);
        OverworldArchive archive = archive(server);
        try {
            job.prepared.join();
            if (!job.id.equals(archive.pending())) {
                archive.discardPrepared();
                return;
            }
            LiveOverworld.restore(server, archive);
            broadcast(server, "Overworld восстановлен. Можно начинать новый рейд.");
        } catch (IOException | CompletionException error) {
            try {
                archive.discardUnusedPrepared();
            } catch (IOException cleanup) {
                error.addSuppressed(cleanup);
            }
            RaidStormfall.LOGGER.error("Не удалось выполнить откат Overworld.", error);
            broadcast(server, "Откат Overworld прерван. Администратор может проверить журнал и отменить запрос.");
        }
    }

    static void beforeStop(ServerStoppingEvent event) {
        RestoreJob job = JOBS.remove(event.getServer());
        if (job == null) return;
        try {
            // Startup recovery may only touch staging once the background writer has stopped.
            job.prepared.join();
        } catch (CompletionException error) {
            RaidStormfall.LOGGER.error("Подготовка отката остановлена с ошибкой.", error);
        }
    }

    private static void broadcast(MinecraftServer server, String message) {
        Notices.broadcast(server, message);
    }

    private static void idle(MinecraftServer server) throws IOException {
        if (Raids.activeId(server) != 0) throw new IOException("Дождитесь окончания рейда.");
    }

    private static OverworldArchive archive(MinecraftServer server) {
        return new OverworldArchive(server.getWorldPath(LevelResource.ROOT));
    }

    private static int reply(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }
}
