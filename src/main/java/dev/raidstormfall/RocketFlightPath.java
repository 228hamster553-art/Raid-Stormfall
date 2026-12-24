package dev.raidstormfall;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class RocketFlightPath {
    private static final Vec3 UP = new Vec3(0, 1, 0);

    record Steering(Vec3 velocity, boolean avoiding) {}

    static Steering steer(ServerLevel world, Vec3 position, Vec3 aim, Vec3 current, double speed,
                          int age, int id, Entity target) {
        Vec3 delta = aim.subtract(position);
        double distance = delta.length();
        Vec3 forward = delta.normalize();
        Vec3 side = forward.cross(UP).normalize();
        if (side.lengthSqr() < .1) side = new Vec3(1, 0, 0);
        Vec3 vertical = side.cross(forward).normalize();
        Vec3 weave = weave(forward, side, vertical, distance, age, id);
        Vec3 smooth = current.lerp(weave.scale(speed), distance < 10 ? .72 : .34);
        if (distance < 3) return new Steering(forward.scale(speed), false);
        double probe = Math.min(distance, Math.max(12, speed * 7));
        Vec3 initial = smooth.normalize();
        double clearance = clearance(world, position, initial, probe, target);
        if (clearance >= probe - .05) return new Steering(smooth, false);

        Vec3 best = initial;
        double bestScore = clearance / probe;
        for (Vec3 turn : new Vec3[]{side, side.scale(-1), vertical, vertical.scale(-1), UP}) {
            for (double strength : new double[]{.8, 1.65, 3.2}) {
                Vec3 candidate = forward.add(turn.scale(strength)).normalize();
                double space = clearance(world, position, candidate, probe, target);
                double score = space / probe + .25 * candidate.dot(forward) + .18 * candidate.dot(initial);
                if (space > Math.min(speed + .6, probe) && score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
        }
        return new Steering(best.scale(speed), !best.equals(initial));
    }

    private static Vec3 weave(Vec3 forward, Vec3 side, Vec3 vertical, double distance, int age, int id) {
        double fade = Math.clamp((distance - 10) / 46, 0, 1);
        double sway = .66 * Math.sin(age * .21 + id * .53);
        double bob = .24 * Math.sin(age * .105 + id * .71);
        return forward.add(side.scale(sway * fade)).add(vertical.scale(bob * fade)).normalize();
    }

    private static double clearance(ServerLevel level, Vec3 position, Vec3 direction, double distance, Entity target) {
        var hit = cast(level, position, position.add(direction.scale(distance)), target);
        return hit == null ? distance : Math.min(distance, position.distanceTo(hit.getLocation()));
    }

    static BlockHitResult cast(ServerLevel level, Vec3 from, Vec3 to, Entity target) {
        if (Math.min(from.y, to.y) >= level.getMaxBuildHeight()) return null;
        int minX = Math.min(BlockPos.containing(from).getX(), BlockPos.containing(to).getX()) >> 4;
        int minZ = Math.min(BlockPos.containing(from).getZ(), BlockPos.containing(to).getZ()) >> 4;
        int maxX = Math.max(BlockPos.containing(from).getX(), BlockPos.containing(to).getX()) >> 4;
        int maxZ = Math.max(BlockPos.containing(from).getZ(), BlockPos.containing(to).getZ()) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return null;
            }
        }
        var hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target));
        return hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }

    private RocketFlightPath() {}
}
