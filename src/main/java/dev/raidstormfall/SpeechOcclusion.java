package dev.raidstormfall;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class SpeechOcclusion {
    static final double MAX_WALL_DEPTH = 3.0;
    private static final double EPSILON = 1e-6;

    private SpeechOcclusion() {}

    static boolean audibleThrough(ServerLevel level, Vec3 start, Vec3 end, double maxDepth) {
        return wallDepth(level, start, end, maxDepth) <= maxDepth + EPSILON;
    }

    static double wallDepth(ServerLevel level, Vec3 start, Vec3 end, double maxDepth) {
        Vec3 direction = end.subtract(start);
        double length = direction.length();
        if (length < EPSILON) return 0;
        double[] depth = {0};
        return BlockGetter.traverseBlocks(start, end, depth, (total, pos) -> {
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return Double.POSITIVE_INFINITY;
            var shape = chunk.getBlockState(pos).getCollisionShape(level, pos);
            if (shape.isEmpty()) return null;
            Vec3 localStart = start.subtract(pos.getX(), pos.getY(), pos.getZ());
            for (AABB box : shape.toAabbs()) {
                total[0] += segmentDepth(localStart, direction, length, box);
                if (total[0] > maxDepth + EPSILON) return total[0];
            }
            return null;
        }, total -> total[0]);
    }

    static double segmentDepth(Vec3 start, Vec3 direction, double length, AABB box) {
        double[] interval = {0, 1};
        if (!clipAxis(start.x, direction.x, box.minX, box.maxX, interval)
                || !clipAxis(start.y, direction.y, box.minY, box.maxY, interval)
                || !clipAxis(start.z, direction.z, box.minZ, box.maxZ, interval)) return 0;
        return (interval[1] - interval[0]) * length;
    }

    private static boolean clipAxis(double origin, double direction, double min, double max, double[] interval) {
        if (Math.abs(direction) < EPSILON) return origin >= min && origin <= max;
        double a = (min - origin) / direction;
        double b = (max - origin) / direction;
        interval[0] = Math.max(interval[0], Math.min(a, b));
        interval[1] = Math.min(interval[1], Math.max(a, b));
        return interval[1] > interval[0];
    }
}
