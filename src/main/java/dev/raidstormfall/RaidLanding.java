package dev.raidstormfall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** A reusable extraction site with a walkable arrival spot beside it. */
record RaidLanding(BlockPos elevator, BlockPos arrival) {
    static RaidLanding find(ServerLevel level, RaidState data) {
        if (data.elevator != null && level.getWorldBorder().isWithinBounds(data.elevator)
                && level.getBlockState(data.elevator).is(Veot.BLOCK.get())) {
            RaidLanding existing = landingBeside(level, data.elevator);
            if (existing != null) return existing;
        }
        BlockPos center = level.getSharedSpawnPos();
        int offset = Math.max(32, level.getServer().getSpawnProtectionRadius() + 4);
        for (int ring = 0; ring < 5; ring++) {
            int radius = offset + ring * 12;
            for (int step = 0; step < 16; step++) {
                double angle = Math.PI * step / 8;
                int x = center.getX() + (int) Math.round(radius * Math.cos(angle));
                int z = center.getZ() + (int) Math.round(radius * Math.sin(angle));
                int spawnDistance = Math.max(Math.abs(x - center.getX()), Math.abs(z - center.getZ()));
                if (spawnDistance <= level.getServer().getSpawnProtectionRadius()) continue;
                if (!level.getWorldBorder().isWithinBounds(new BlockPos(x, 0, z))) continue;
                BlockPos floor = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
                if (!canStand(level, floor)) continue;
                RaidLanding site = landingBeside(level, floor);
                if (site != null && level.setBlockAndUpdate(floor, Veot.BLOCK.get().defaultBlockState())) {
                    data.elevator = floor;
                    data.setDirty();
                    return site;
                }
            }
        }
        return null;
    }

    private static RaidLanding landingBeside(ServerLevel level, BlockPos elevator) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos feet = elevator.relative(direction);
            if (canStand(level, feet)) return new RaidLanding(elevator, feet);
        }
        return null;
    }

    static BlockPos findDestination(ServerLevel level, BlockPos requested) {
        if (canStand(level, requested)) return requested;
        for (int radius = 1; radius <= 8; radius++) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos candidate = requested.relative(direction, radius);
                if (canStand(level, candidate)) return candidate;
                if (!level.getWorldBorder().isWithinBounds(candidate)) continue;
                candidate = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, candidate);
                if (Math.abs(candidate.getY() - requested.getY()) <= 12 && canStand(level, candidate)) return candidate;
            }
        }
        return null;
    }

    static java.util.List<BlockPos> findGroup(ServerLevel level,BlockPos requested,int count){
        var positions=new java.util.ArrayList<BlockPos>();
        BlockPos anchor=findDestination(level,requested);
        if(anchor==null||count<1)return positions;
        int[] heights={0,1,-1,2,-2};
        for(int radius=0;radius<=8;radius++){
            for(int z=-radius;z<=radius;z++)for(int x=-radius;x<=radius;x++){
                if(Math.max(Math.abs(x),Math.abs(z))!=radius)continue;
                for(int dy:heights){
                    BlockPos feet=anchor.offset(x,dy,z);
                    if(!canStand(level,feet))continue;
                    double px=feet.getX()+.5, py=feet.getY(), pz=feet.getZ()+.5;
                    if(!level.noCollision(new net.minecraft.world.phys.AABB(px-.31,py,pz-.31,px+.31,py+1.85,pz+.31)))continue;
                    positions.add(feet);
                    if(positions.size()==count)return positions;
                    break;
                }
            }
        }
        return positions;
    }

    private static boolean canStand(ServerLevel level, BlockPos feet) {
        if (!level.getWorldBorder().isWithinBounds(feet) || level.isOutsideBuildHeight(feet.above())
                || !level.isEmptyBlock(feet) || !level.isEmptyBlock(feet.above())) return false;
        BlockPos below = feet.below();
        BlockState floor = level.getBlockState(below);
        return floor.isFaceSturdy(level, below, Direction.UP) && floor.getFluidState().isEmpty()
                && !floor.is(BlockTags.LEAVES) && !floor.is(Blocks.MAGMA_BLOCK)
                && !floor.is(Blocks.CACTUS) && !floor.is(Blocks.CAMPFIRE) && !floor.is(Blocks.SOUL_CAMPFIRE);
    }
}
