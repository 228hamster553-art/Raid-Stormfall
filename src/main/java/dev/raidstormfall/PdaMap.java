package dev.raidstormfall;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.Locale;
import java.util.Map;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class PdaMap extends SavedData {
    static final int SIZE = 128;
    static final int LEGACY_SIZE = 64;
    static final int MAX_MARKERS = 32;
    private static final Factory<PdaMap> FACTORY = new Factory<>(PdaMap::new, PdaMap::load, null);
    private final Map<String, CompoundTag> maps = new LinkedHashMap<>();
    private String defaultId = "";
    private int revision;
    private Scan scan;

    private static final int GENERATING_SCAN_SIZE = 2048;

    private static boolean overview(CompoundTag map) {
        return map.getInt("Width") > GENERATING_SCAN_SIZE || map.getInt("Height") > GENERATING_SCAN_SIZE;
    }

    private static final class Scan {
        private record Probe(Map.Entry<ChunkPos, List<Integer>> entry, CompletableFuture<Boolean> generated) {}
        private final ArrayDeque<Probe> probes = new ArrayDeque<>();
        private final boolean existingOnly;
        final ServerLevel level;
        final CompoundTag map;
        final Iterator<Map.Entry<ChunkPos, List<Integer>>> chunks;
        final int total;
        final int[] colors = new int[SIZE * SIZE];
        final int[] heights = new int[SIZE * SIZE];
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Map.Entry<ChunkPos, List<Integer>> current;
        CompletableFuture<ChunkResult<ChunkAccess>> future;
        int done;
        boolean failed;

        Scan(ServerLevel level, CompoundTag map) {
            this.level = level;
            this.map = map;
            existingOnly = overview(map);
            Map<ChunkPos, List<Integer>> pending = new LinkedHashMap<>();
            for (int i = 0; i < colors.length; i++) {
                ChunkPos chunk = new ChunkPos(block("X", "Width", i % SIZE) >> 4, block("Z", "Height", i / SIZE) >> 4);
                pending.computeIfAbsent(chunk, ignored -> new ArrayList<>()).add(i);
            }
            total = pending.size();
            chunks = pending.entrySet().iterator();
        }

        private int block(String origin, String size, int cell) {
            return map.getInt(origin) + (int) ((2L * cell + 1) * map.getInt(size) / (2 * SIZE));
        }

        boolean tick() {
            if (future != null) {
                if (!future.isDone()) return false;
                ChunkAccess chunk = future.isCompletedExceptionally() ? null : future.join().orElse(null);
                future = null;
                if (chunk == null) {
                    failed = true;
                    return true;
                }
                sample(chunk);
            }
            if (!existingOnly) {
                if (!chunks.hasNext()) return true;
                current = chunks.next();
                readCurrent();
                return future == null && !chunks.hasNext();
            }

            // Large surveys read bounded batches of saved chunks without generating empty land.
            var source = level.getChunkSource();
            for (int i = probes.size(); i < 32 && chunks.hasNext(); i++) {
                var entry = chunks.next();
                ChunkPos request = entry.getKey();
                var available = source.getChunkNow(request.x, request.z) != null
                        ? CompletableFuture.completedFuture(true)
                        : source.chunkMap.read(request).thenApply(tag -> tag.map(Scan::fullyGenerated).orElse(false));
                probes.addLast(new Probe(entry, available));
            }
            for (int i = 0; i < 24 && !probes.isEmpty(); i++) {
                Probe next = probes.getFirst();
                if (!next.generated.isDone()) return false;
                probes.removeFirst();
                if (next.generated.isCompletedExceptionally()) {
                    failed = true;
                    return true;
                }
                if (!next.generated.join()) {
                    done++;
                    continue;
                }
                current = next.entry;
                readCurrent();
                if (future != null) return false;
            }
            return probes.isEmpty() && !chunks.hasNext();
        }

        private static boolean fullyGenerated(CompoundTag tag) {
            String status = tag.getString("Status");
            if (status.isEmpty()) status = tag.getCompound("Level").getString("Status");
            return status.equals("full") || status.equals("minecraft:full");
        }

        private void readCurrent() {
            ChunkPos request = current.getKey();
            var source = level.getChunkSource();
            var loaded = source.getChunkNow(request.x, request.z);
            if (loaded != null) {
                sample(loaded);
                return;
            }
            // The async entry point yields to the server thread while a saved chunk is being loaded.
            future = CompletableFuture.supplyAsync(() -> source.getChunkFuture(request.x, request.z, ChunkStatus.FULL, true),
                    net.minecraft.Util.backgroundExecutor()).thenCompose(pending -> pending);
        }

        private void sample(ChunkAccess chunk) {
            boolean bunker = level.dimension().equals(Bunkers.KEY);
            for (int cell : current.getValue()) {
                int x = block("X", "Width", cell % SIZE), z = block("Z", "Height", cell / SIZE);
                int top = Math.min(level.getMaxBuildHeight() - 1, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15));
                if (bunker) top = Math.min(top, map.getInt("Slice"));
                int bottom = Math.max(level.getMinBuildHeight(), bunker ? top - 64 : top - 32);
                for (int y = top; y >= bottom; y--) {
                    pos.set(x, y, z);
                    var state = chunk.getBlockState(pos);
                    if (state.isAir()) continue;
                    MapColor color = state.getMapColor(level, pos);
                    if (color == MapColor.NONE) continue;
                    if (bunker && (!chunk.getBlockState(pos.above()).isAir())) continue;
                    colors[cell] = color.col | 0xFF000000;
                    heights[cell] = y;
                    break;
                }
            }
            done++;
        }
    }

    static void beforeRestore(MinecraftServer server) {
        PdaMap data = get(server);
        if (data.scan != null && data.scan.level == server.overworld()) data.scan = null;
    }

    static void tick(MinecraftServer server) {
        PdaMap data = get(server);
        if (data.scan != null && data.scan.level == server.overworld() && WorldSnapshots.blocksRaid(server)) return;
        if (data.scan == null) {
            for (CompoundTag map : data.maps.values()) {
                if (!map.getBoolean("ScanPending")) continue;
                if (map.getString("World").equals("minecraft:overworld") && WorldSnapshots.blocksRaid(server)) continue;
                for (ServerLevel level : server.getAllLevels()) {
                    if (level.dimension().location().toString().equals(map.getString("World"))) {
                        data.scan = new Scan(level, map);
                        break;
                    }
                }
                if (data.scan != null) break;
            }
        }
        Scan scan = data.scan;
        if (scan == null || !scan.tick()) return;
        if (data.maps.get(scan.map.getString("Id")) == scan.map) {
            if (!scan.failed) {
                scan.map.putIntArray("Colors", scan.colors);
                scan.map.putIntArray("Elevations", scan.heights);
            }
            scan.map.remove("ScanPending");
            scan.map.putBoolean("ScanFailed", scan.failed);
            data.changed(scan.map);
        }
        data.scan = null;
    }

    static PdaMap get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_pda_map");
    }

    private static PdaMap load(CompoundTag tag, HolderLookup.Provider registries) {
        PdaMap data = new PdaMap();
        data.revision = tag.getInt("Revision");
        data.defaultId = tag.getString("Default");
        for (Tag raw : tag.getList("Maps", Tag.TAG_COMPOUND)) {
            CompoundTag map = (CompoundTag) raw;
            if (!overview(map) && !map.contains("ScanPending") && !map.getBoolean("ScanFailed") && map.getString("World").equals("minecraft:overworld")
                    && (map.getIntArray("Colors").length == 0 || java.util.Arrays.stream(map.getIntArray("Colors")).anyMatch(color -> color == 0))) {
                map.putBoolean("ScanPending", true);
                data.setDirty();
            }
            data.maps.put(map.getString("Id"), map);
        }
        CompoundTag previous = tag.getCompound("Map");
        if (data.maps.isEmpty() && !previous.isEmpty()) {
            previous.putString("Id", "default");
            previous.putInt("Revision", ++data.revision);
            if (previous.getString("World").equals("minecraft:overworld")) previous.putBoolean("ScanPending", true);
            data.setDirty();
            data.maps.put("default", previous);
            data.defaultId = "default";
        }
        if (!data.maps.isEmpty() && !data.maps.containsKey(data.defaultId)) {
            data.defaultId = data.maps.keySet().iterator().next();
            data.setDirty();
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        maps.values().forEach(map -> list.add(map.copy()));
        tag.put("Maps", list);
        tag.putString("Default", defaultId);
        tag.putInt("Revision", revision);
        return tag;
    }

    CompoundTag view(String id) {
        CompoundTag map = maps.get(has(id) ? id : defaultId);
        return map == null ? new CompoundTag() : map;
    }

    boolean has(String id) { return maps.containsKey(id); }

    ListTag options() {
        ListTag list = new ListTag();
        maps.forEach((id, map) -> {
            CompoundTag row = new CompoundTag();
            row.putString("Id", id);
            row.putString("Name", map.getString("Name"));
            list.add(row);
        });
        return list;
    }

    static String key(String name) { return name.strip().toLowerCase(Locale.ROOT); }

    private CompoundTag editing(CommandSourceStack source) {
        if (source.getEntity() instanceof ServerPlayer player) return view(player.getPersistentData().getString("RaidMapEditing"));
        return view("");
    }

    private void changed(CompoundTag map) { map.putInt("Revision", ++revision); setDirty(); }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raidmap").requires(source -> source.hasPermission(2))
                .then(Commands.literal("group").then(Commands.argument("group", StringArgumentType.string())
                        .then(Commands.argument("map", StringArgumentType.greedyString()).executes(c -> {
                            String map=key(StringArgumentType.getString(c,"map"));
                            var server=c.getSource().getServer();
                            if(!get(server).has(map))return fail(c.getSource(),"Unknown map");
                            int count=RaidLocations.get(server).groupMap(RaidLocations.key(StringArgumentType.getString(c,"group")),map);
                            c.getSource().sendSuccess(()->UiText.component("vpft.map_linked",count),true);
                            return count;
                        }))))
                .then(Commands.literal("pos1").executes(c -> corner(c.getSource(), 1, BlockPos.containing(c.getSource().getPosition())))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c ->
                                corner(c.getSource(), 1, BlockPosArgument.getBlockPos(c, "pos")))))
                .then(Commands.literal("pos2").executes(c -> corner(c.getSource(), 2, BlockPos.containing(c.getSource().getPosition())))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c ->
                                corner(c.getSource(), 2, BlockPosArgument.getBlockPos(c, "pos")))))
                .then(Commands.literal("create").then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(c -> create(c.getSource(), c.getSource().getPlayerOrException().getPersistentData()
                                .getCompound("RaidMapSelection"), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("list").executes(c -> {
                    var data = get(c.getSource().getServer());
                    if (data.maps.isEmpty()) return reply(c.getSource(), "Карт пока нет.");
                    data.maps.forEach((id, map) -> reply(c.getSource(), id + " · " + map.getString("Name")));
                    return data.maps.size();
                }))
                .then(Commands.literal("use").then(Commands.argument("map", StringArgumentType.greedyString()).executes(c -> {
                    String id = key(StringArgumentType.getString(c, "map"));
                    if (!get(c.getSource().getServer()).has(id)) return fail(c.getSource(), "Карта не найдена.");
                    c.getSource().getPlayerOrException().getPersistentData().putString("RaidMapEditing", id);
                    return reply(c.getSource(), "Выбрана карта «" + id + "».");
                })))
                .then(Commands.literal("scan").executes(c -> scan(c.getSource())))
                .then(Commands.literal("status").executes(c -> status(c.getSource())))
                .then(Commands.literal("marker")
                        .then(Commands.literal("add").then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .then(Commands.argument("name", StringArgumentType.greedyString()).executes(c ->
                                        marker(c.getSource(), BlockPosArgument.getBlockPos(c, "pos"),
                                                StringArgumentType.getString(c, "name"))))))
                        .then(Commands.literal("list").executes(c -> list(c.getSource())))
                        .then(Commands.literal("remove").then(Commands.argument("index", IntegerArgumentType.integer(1, MAX_MARKERS))
                                .executes(c -> remove(c.getSource(), IntegerArgumentType.getInteger(c, "index")))))));
    }

    private static int corner(CommandSourceStack source, int index, BlockPos pos) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CompoundTag player = source.getPlayerOrException().getPersistentData();
        CompoundTag selection = player.getCompound("RaidMapSelection");
        selection.putLong("Pos" + index, pos.asLong());
        selection.putString("World" + index, source.getLevel().dimension().location().toString());
        player.put("RaidMapSelection", selection);
        return reply(source, "Точка " + index + " → " + pos.toShortString());
    }

    private static int create(CommandSourceStack source, CompoundTag selection, String name) {
        String world = source.getLevel().dimension().location().toString();
        if (!world.equals(selection.getString("World1")) || !world.equals(selection.getString("World2"))) {
            return fail(source, "Задайте обе точки в текущем измерении.");
        }
        BlockPos a = BlockPos.of(selection.getLong("Pos1")), b = BlockPos.of(selection.getLong("Pos2"));
        long width = Math.abs((long) a.getX() - b.getX()) + 1;
        long height = Math.abs((long) a.getZ() - b.getZ()) + 1;
        if (!Level.isInSpawnableBounds(new BlockPos(a.getX(), 0, a.getZ()))
                || !Level.isInSpawnableBounds(new BlockPos(b.getX(), 0, b.getZ()))) {
            return fail(source, "Обе точки должны находиться в пределах координат мира.");
        }
        if (width < 8 || height < 8 || name.isBlank() || name.length() > 48 || name.contains("|")) {
            return fail(source, "Стороны должны быть не меньше 8 блоков, название — до 48 знаков.");
        }
        PdaMap data = get(source.getServer());
        String id = key(name);
        if (!data.maps.containsKey(id) && data.maps.size() >= 64) return fail(source, "Достигнут лимит в 64 карты.");
        CompoundTag next = new CompoundTag();
        next.putString("Id", id);
        next.putString("Name", name);
        next.putString("World", world);
        next.putInt("X", Math.min(a.getX(), b.getX()));
        next.putInt("Z", Math.min(a.getZ(), b.getZ()));
        next.putInt("Width", (int) width);
        next.putInt("Height", (int) height);
        next.putInt("Slice", Math.max(a.getY(), b.getY()));
        next.put("Markers", new ListTag());
        if (data.scan != null && id.equals(data.scan.map.getString("Id"))) data.scan = null;
        data.maps.put(id, next);
        if (data.defaultId.isEmpty()) data.defaultId = id;
        if (source.getEntity() instanceof ServerPlayer player) player.getPersistentData().putString("RaidMapEditing", id);
        return scan(source);
    }

    static ListTag wandRows(MinecraftServer server,String world) {
        var rows=new ListTag();
        get(server).maps.forEach((id,map)->{
            if(!map.getString("World").equals(world))return;
            int x=map.getInt("X"),z=map.getInt("Z"),y=map.getInt("Slice");
            var a=new BlockPos(x,map.contains("PreviewLow")?map.getInt("PreviewLow"):y,z);
            var b=new BlockPos(x+map.getInt("Width")-1,y,z+map.getInt("Height")-1);
            rows.add(ZoneWands.row(id,map.getString("Name"),a,b));
        });
        return rows;
    }

    static boolean wandSave(ServerPlayer player,String id,String name,BlockPos a,BlockPos b,boolean existing) {
        var data=get(player.server);
        long width=Math.abs((long)a.getX()-b.getX())+1,height=Math.abs((long)a.getZ()-b.getZ())+1;
        if(width<8||height<8||name.length()>48||name.contains("|")
                ||!existing&&(data.maps.containsKey(id)||data.maps.size()>=64))return false;
        var previous=data.maps.get(id);
        var world=ZoneWands.world(player);
        if(previous!=null&&!world.equals(previous.getString("World")))return false;
        var map=new CompoundTag();
        map.putString("Id",id);
        map.putString("Name",name);
        map.putString("World",world);
        map.putInt("X",Math.min(a.getX(),b.getX()));
        map.putInt("Z",Math.min(a.getZ(),b.getZ()));
        map.putInt("Width",(int)width);
        map.putInt("Height",(int)height);
        map.putInt("Slice",Math.max(a.getY(),b.getY()));
        map.putInt("PreviewLow",Math.min(a.getY(),b.getY()));
        map.put("Markers",previous==null?new ListTag():previous.getList("Markers",Tag.TAG_COMPOUND).copy());
        map.putBoolean("ScanPending",true);
        if(data.scan!=null&&data.scan.map==previous)data.scan=null;
        data.maps.put(id,map);
        if(data.defaultId.isEmpty())data.defaultId=id;
        player.getPersistentData().putString("RaidMapEditing",id);
        data.changed(map);
        return true;
    }

    private static int scan(CommandSourceStack source) {
        PdaMap data = get(source.getServer());
        ServerLevel level = source.getLevel();
        CompoundTag map = data.editing(source);
        if (!level.dimension().location().toString().equals(map.getString("World"))) {
            return fail(source, "Создайте карту или перейдите в её измерение.");
        }
        if (map.getBoolean("ScanPending")) return status(source);
        map.putBoolean("ScanPending", true);
        map.remove("ScanFailed");
        data.changed(map);
        return reply(source, "Карта «" + map.getString("Name") + "» поставлена в очередь. Прогресс: /raidmap status."
                + (overview(map) ? " Обзор большой области использует уже созданный рельеф. После исследования повторите /raidmap scan." : ""));
    }

    private static int status(CommandSourceStack source) {
        PdaMap data = get(source.getServer());
        CompoundTag map = data.editing(source);
        if (map.isEmpty()) return fail(source, "Сначала выберите карту через /raidmap use.");
        Scan scan = data.scan;
        String state;
        if (scan != null && scan.map == map) state = "сканируется, чанков " + scan.done + " из " + scan.total;
        else if (map.getBoolean("ScanPending")) state = "в очереди на сканирование";
        else if (map.getBoolean("ScanFailed")) state = "ошибка сканирования, повторите /raidmap scan";
        else state = "готова";
        return reply(source, "Карта «" + map.getString("Name") + "»: " + state + ".");
    }

    private static int marker(CommandSourceStack source, BlockPos pos, String name) {
        PdaMap data = get(source.getServer());
        CompoundTag map = data.editing(source);
        long dx = (long) pos.getX() - map.getInt("X"), dz = (long) pos.getZ() - map.getInt("Z");
        if (!source.getLevel().dimension().location().toString().equals(map.getString("World"))
                || dx < 0 || dz < 0 || dx >= map.getInt("Width") || dz >= map.getInt("Height")) {
            return fail(source, "Метка должна находиться в границах карты и в её измерении.");
        }
        ListTag markers = map.getList("Markers", Tag.TAG_COMPOUND);
        if (name.isBlank() || name.length() > 40 || markers.size() >= MAX_MARKERS) {
            return fail(source, "До 32 меток на карте, название до 40 знаков.");
        }
        CompoundTag entry = new CompoundTag();
        entry.putLong("Pos", pos.asLong());
        entry.putString("Name", name);
        markers.add(entry);
        map.put("Markers", markers);
        data.changed(map);
        return reply(source, "Метка " + markers.size() + " добавлена.");
    }

    private static int list(CommandSourceStack source) {
        ListTag markers = get(source.getServer()).editing(source).getList("Markers", Tag.TAG_COMPOUND);
        if (markers.isEmpty()) return reply(source, "Метки пока не добавлены.");
        for (int i = 0; i < markers.size(); i++) {
            CompoundTag marker = markers.getCompound(i);
            reply(source, (i + 1) + ". " + marker.getString("Name") + " · " + BlockPos.of(marker.getLong("Pos")).toShortString());
        }
        return markers.size();
    }

    private static int remove(CommandSourceStack source, int index) {
        PdaMap data = get(source.getServer());
        CompoundTag map = data.editing(source);
        ListTag markers = map.getList("Markers", Tag.TAG_COMPOUND);
        if (index > markers.size()) return fail(source, "Метки с таким номером нет.");
        markers.remove(index - 1);
        data.changed(map);
        return reply(source, "Метка удалена.");
    }

    private static int reply(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int fail(CommandSourceStack source, String text) {
        source.sendFailure(Component.literal(text));
        return 0;
    }
}
