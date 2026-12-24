package dev.raidstormfall;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.minecraft.world.phys.Vec3;

public final class Bunkers extends SavedData {
    public static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath("raidstormfall", "bunkers"));
    private static final Factory<Bunkers> FACTORY = new Factory<>(Bunkers::new, Bunkers::load, null);
    private static final int ROOM_RADIUS = 4;
    private static final int ROOF_LAYERS = 3;
    private static final int BUNKER_SPACING = 5024;
    private static final int MIN_CENTER_DISTANCE = 5000 + 2 * ROOM_RADIUS;
    private final Map<UUID, Integer> rooms = new HashMap<>();
    private final Set<UUID> stoneRooms = new HashSet<>();

    static void onChunkLoad(ChunkEvent.Load event) {
        if (event.isNewChunk() || !(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(KEY)
                || !(event.getChunk() instanceof LevelChunk chunk)) return;
        int top = level.getMaxBuildHeight() - 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = top; y > top - ROOF_LAYERS; y--) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    pos.set(chunk.getPos().getMinBlockX() + x, y, chunk.getPos().getMinBlockZ() + z);
                    if (!chunk.getBlockState(pos).is(Blocks.BEDROCK)) {
                        var server = level.getServer();
                        server.tell(new net.minecraft.server.TickTask(server.getTickCount(), () -> ensureRoof(level, chunk, top)));
                        return;
                    }
                }
            }
        }
    }

    private static void ensureRoof(ServerLevel level, LevelChunk chunk, int top) {
        if (level.getChunkSource().getChunkNow(chunk.getPos().x, chunk.getPos().z) != chunk) return;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = top; y > top - ROOF_LAYERS; y--) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    pos.set(chunk.getPos().getMinBlockX() + x, y, chunk.getPos().getMinBlockZ() + z);
                    if (!chunk.getBlockState(pos).is(Blocks.BEDROCK)) {
                        chunk.setBlockState(pos, Blocks.BEDROCK.defaultBlockState(), false);
                    }
                }
            }
        }
    }

    private static Bunkers data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_bunkers");
    }

    public static boolean hasBunker(ServerPlayer player) {
        ServerLevel level = player.server.getLevel(KEY);
        return level != null && data(level).rooms.containsKey(player.getUUID());
    }

    static BlockPos terminalFor(ServerPlayer player) {
        ServerLevel level=player.server.getLevel(KEY);
        Integer index=level==null?null:data(level).rooms.get(player.getUUID());
        return index==null?null:terminalPos(roomFloor(index));
    }

    public static boolean ownsTerminal(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        if (!level.dimension().equals(KEY)) return false;
        Integer index = data(level).rooms.get(player.getUUID());
        return index != null && terminalPos(roomFloor(index)).equals(pos)
                && level.getBlockState(pos).is(Vant.COMPUTER.get());
    }

    public static boolean enter(ServerPlayer player) {
        ServerLevel level = player.server.getLevel(KEY);
        if (level == null) return false;
        Bunkers data = data(level);
        UUID owner = player.getUUID();
        Integer existing = data.rooms.get(owner);
        Integer index = existing == null ? data.allocate(level) : existing;
        if (index == null) return false;
        BlockPos floor = roomFloor(index);
        if (!fits(level, floor)) return false;
        level.getChunkAt(floor);
        if (existing == null) {
            buildRoom(level, floor);
            data.rooms.put(owner, index);
            data.stoneRooms.add(owner);
            data.setDirty();
        } else if (!data.stoneRooms.contains(owner)) {
            migrateShell(level, floor);
            data.stoneRooms.add(owner);
            data.setDirty();
        }
        ensureTerminal(level,terminalPos(floor),player);
        BlockPos landing = findLanding(level, floor);
        if (landing == null) return false;
        boolean moved = player.teleportTo(level, landing.getX() + 0.5, landing.getY(),
                landing.getZ() + 0.5, Set.of(), 0, 0);
        if (moved) {
            player.setDeltaMovement(Vec3.ZERO);
            player.fallDistance = 0;
            Raids.enteredBunker(player);
        }
        return moved;
    }

    static void refreshTerminal(ServerPlayer player){
        var level=player.serverLevel();
        if(!level.dimension().equals(KEY))return;
        var pos=terminalFor(player);
        if(pos!=null&&pos.closerToCenterThan(player.position(),32))ensureTerminal(level,pos,player);
    }

    private static void ensureTerminal(ServerLevel level,BlockPos terminal,ServerPlayer owner){
        if(level.isEmptyBlock(terminal)||level.getBlockState(terminal).is(RaidStormfall.TERMINAL.get()))
            level.setBlockAndUpdate(terminal,Vant.COMPUTER.get().defaultBlockState());
    }

    private Integer allocate(ServerLevel level) {
        var border = level.getWorldBorder();
        int maxX = (int) Math.floor((border.getMaxX() - 8 - ROOM_RADIUS) / BUNKER_SPACING);
        int maxZ = (int) Math.floor((border.getMaxZ() - 8 - ROOM_RADIUS) / BUNKER_SPACING);
        int minX = Math.max(0, (int) Math.ceil((border.getMinX() - 8 + ROOM_RADIUS) / BUNKER_SPACING));
        int minZ = Math.max(0, (int) Math.ceil((border.getMinZ() - 8 + ROOM_RADIUS) / BUNKER_SPACING));
        var used = new HashSet<>(rooms.values());
        var legacy = used.stream().filter(index -> index >= 0).map(Bunkers::roomFloor).toList();
        if (minX > maxX || minZ > maxZ) return null;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                int edge = Math.max(x, z);
                int cell = edge * edge + (x == edge ? z : 2 * edge - x);
                int index = -1 - cell;
                if (used.contains(index)) continue;
                BlockPos floor = roomFloor(index);
                if (fits(level, floor) && legacy.stream().noneMatch(old -> {
                    long dx = (long) floor.getX() - old.getX();
                    long dz = (long) floor.getZ() - old.getZ();
                    return dx * dx + dz * dz < (long) MIN_CENTER_DISTANCE * MIN_CENTER_DISTANCE;
                })) return index;
            }
        }
        return null;
    }

    private static boolean fits(ServerLevel level, BlockPos floor) {
        return level.getWorldBorder().isWithinBounds(floor.offset(-ROOM_RADIUS, 0, -ROOM_RADIUS))
                && level.getWorldBorder().isWithinBounds(floor.offset(ROOM_RADIUS, 0, ROOM_RADIUS));
    }

    // Negative IDs select the new grid and preserve the coordinates of older saves.
    private static BlockPos roomFloor(int index) {
        boolean spaced = index < 0;
        int cell = spaced ? -1 - index : index;
        int edge = (int) Math.sqrt(cell);
        int offset = cell - edge * edge;
        int x = offset <= edge ? edge : 2 * edge - offset;
        int z = Math.min(offset, edge);
        int stride = spaced ? BUNKER_SPACING : 128;
        return new BlockPos(8 + x * stride, 64, 8 + z * stride);
    }

    private static BlockPos terminalPos(BlockPos floor) {
        return floor.offset(0, 1, 3);
    }

    private static void buildRoom(ServerLevel level, BlockPos floor) {
        for (int x = -ROOM_RADIUS; x <= ROOM_RADIUS; x++) {
            for (int z = -ROOM_RADIUS; z <= ROOM_RADIUS; z++) {
                for (int y = 0; y <= 4; y++) {
                    boolean wall = Math.abs(x) == ROOM_RADIUS || Math.abs(z) == ROOM_RADIUS;
                    Block material = Blocks.STONE_BRICKS;
                    if (!wall && y > 0 && y < 4) {
                        material = Blocks.AIR;
                    } else if (y == 4 && Math.abs(x) == 2 && Math.abs(z) == 2) {
                        material = Blocks.SEA_LANTERN;
                    }
                    level.setBlockAndUpdate(floor.offset(x, y, z), material.defaultBlockState());
                }
            }
        }
    }

    private static void migrateShell(ServerLevel level, BlockPos floor) {
        for (int x = -ROOM_RADIUS; x <= ROOM_RADIUS; x++) {
            for (int z = -ROOM_RADIUS; z <= ROOM_RADIUS; z++) {
                for (int y = 0; y <= 4; y++) {
                    if (y > 0 && y < 4 && Math.abs(x) != ROOM_RADIUS && Math.abs(z) != ROOM_RADIUS) continue;
                    BlockPos pos = floor.offset(x, y, z);
                    if (level.getBlockState(pos).is(Blocks.REINFORCED_DEEPSLATE)) {
                        level.setBlockAndUpdate(pos, Blocks.STONE_BRICKS.defaultBlockState());
                    }
                }
            }
        }
    }

    private static BlockPos findLanding(ServerLevel level, BlockPos floor) {
        // Try the centre first, then other clear tiles if the owner has furnished the room.
        for (int radius = 0; radius < ROOM_RADIUS; radius++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != radius) continue;
                    BlockPos base = floor.offset(x, 0, z);
                    BlockState support = level.getBlockState(base);
                    if (support.isFaceSturdy(level, base, Direction.UP)
                            && support.getFluidState().isEmpty() && !EntityType.PLAYER.isBlockDangerous(support)
                            && level.isEmptyBlock(base.above()) && level.isEmptyBlock(base.above(2))) {
                        return base.above();
                    }
                }
            }
        }
        return null;
    }

    private static Bunkers load(CompoundTag tag, HolderLookup.Provider registries) {
        Bunkers data = new Bunkers();
        ListTag entries = tag.getList("Rooms", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            UUID owner = entry.getUUID("Owner");
            data.rooms.put(owner, entry.getInt("Index"));
            if (entry.getBoolean("Stone")) data.stoneRooms.add(owner);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag entries = new ListTag();
        rooms.forEach((owner, index) -> {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Owner", owner);
            entry.putInt("Index", index);
            entry.putBoolean("Stone", stoneRooms.contains(owner));
            entries.add(entry);
        });
        tag.put("Rooms", entries);
        return tag;
    }
}
