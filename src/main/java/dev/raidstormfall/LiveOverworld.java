package dev.raidstormfall;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.ChunkProgressListener;
import net.minecraft.world.entity.ai.village.VillageSiege;
import net.minecraft.world.entity.npc.CatSpawner;
import net.minecraft.world.entity.npc.WanderingTraderSpawner;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ForcedChunksSavedData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.border.BorderChangeListener;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.PatrolSpawner;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.world.chunk.ForcedChunkManager;
import net.neoforged.neoforge.event.level.LevelEvent;

final class LiveOverworld {
    private static final ChunkProgressListener PROGRESS = new ChunkProgressListener() {
        @Override public void updateSpawnPos(ChunkPos pos) {}
        @Override public void onStatusChange(ChunkPos pos, ChunkStatus status) {}
        @Override public void start() {}
        @Override public void stop() {}
    };

    private LiveOverworld() {}

    static void restore(MinecraftServer server, OverworldArchive archive) throws IOException {
        ServerLevel previous = server.overworld();
        Field storageField = field(MinecraftServer.class, "storageSource");
        Field cacheField = field(DimensionDataStorage.class, "cache");
        var storage = (LevelStorageSource.LevelStorageAccess) read(storageField, server);
        var data = server.getWorldData().overworldData();
        var stem = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM).get(LevelStem.OVERWORLD);
        if (stem == null) throw new IOException("В реестре нет измерения Overworld.");
        for (var player : List.copyOf(previous.players())) {
            if (!Bunkers.enter(player) || player.serverLevel() == previous) {
                throw new IOException("Не удалось перевести игрока " + player.getScoreboardName() + " в бункер.");
            }
        }

        var border = previous.getWorldBorder().createSettings();
        var dataStorage = previous.getDataStorage();
        previous.save(null, true, false);
        NeoForge.EVENT_BUS.post(new LevelEvent.Unload(previous));
        IOException failure = null;
        try {
            previous.close();
            archive.applyPrepared();
        } catch (IOException error) {
            failure = error;
        }

        // Open the storage again even when the file transaction rolled back.
        var spawners = List.of(new PhantomSpawner(), new PatrolSpawner(), new CatSpawner(),
                new VillageSiege(), new WanderingTraderSpawner(data));
        var replacement = new ServerLevel(server, Util.backgroundExecutor(), storage, data, Level.OVERWORLD,
                stem, PROGRESS, server.getWorldData().isDebugWorld(),
                BiomeManager.obfuscateSeed(server.getWorldData().worldGenOptions().seed()), spawners, true, null);
        shareSavedData(cacheField, dataStorage, replacement.getDataStorage());
        server.forgeGetWorldMap().put(Level.OVERWORLD, replacement);
        server.markWorldsDirty();
        replacement.getWorldBorder().applySettings(border);
        server.getPlayerList().addWorldborderListener(replacement);
        for (ServerLevel other : server.getAllLevels()) {
            if (other != replacement) replacement.getWorldBorder().addListener(
                    new BorderChangeListener.DelegateBorderChangeListener(other.getWorldBorder()));
        }
        replacement.setSpawnSettings(server.isSpawningMonsters(), server.isSpawningAnimals());
        replacement.setDefaultSpawnPos(data.getSpawnPos(), data.getSpawnAngle());
        var forced = replacement.getDataStorage().get(ForcedChunksSavedData.factory(), "chunks");
        if (forced != null) {
            for (long chunk : forced.getChunks()) replacement.getChunkSource().updateChunkForced(new ChunkPos(chunk), true);
            ForcedChunkManager.reinstatePersistentChunks(replacement, forced);
        }
        NeoForge.EVENT_BUS.post(new LevelEvent.Load(replacement));
        if (failure != null) throw failure;
    }

    private static Field field(Class<?> type, String name) throws IOException {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException error) {
            throw new IOException("Эта сборка NeoForge не поддерживает переоткрытие Overworld.", error);
        }
    }

    private static Object read(Field field, Object target) throws IOException {
        try {
            return field.get(target);
        } catch (IllegalAccessException error) {
            throw new IOException("Не удалось получить хранилище Overworld.", error);
        }
    }

    @SuppressWarnings("unchecked")
    private static void shareSavedData(Field field, DimensionDataStorage previous, DimensionDataStorage replacement)
            throws IOException {
        var current = (Map<String, SavedData>) read(field, previous);
        var fresh = (Map<String, SavedData>) read(field, replacement);
        current.putAll(fresh);
        try {
            // Command storage and the scoreboard keep their original SavedData references.
            field.set(replacement, current);
        } catch (IllegalAccessException error) {
            throw new IOException("Не удалось сохранить данные сервера при переоткрытии Overworld.", error);
        }
    }
}
