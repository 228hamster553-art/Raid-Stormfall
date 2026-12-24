package dev.raidstormfall;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class GazeCensor {
    private static final float SPACING = 2.4F;
    private static final float TILE_INTERVAL = 4.8F;
    private static final int[] INK = {0, 0, 2, 5, 9, 15, 23, 31};

    record View(Vec3 right, Vec3 up, Vec3 toward, float tick) {
        static View of(Camera camera, float tick) {
            return new View(new Vec3(camera.getLeftVector()).scale(-1), new Vec3(camera.getUpVector()),
                    new Vec3(camera.getLookVector()).scale(-1), tick);
        }
    }

    static void draw(VertexConsumer out, Matrix4f pose, float[] lo, float[] hi, View view, int seed) {
        float[] local = new float[3];
        var normal = new Vector3f();
        var position = new Vector3f();
        for (int axis = 0; axis < 3; axis++) {
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            int columns = Math.max(1, Math.round((hi[u] - lo[u]) / TILE_INTERVAL));
            int rows = Math.max(1, Math.round((hi[v] - lo[v]) / TILE_INTERVAL));
            for (int sign = -1; sign <= 1; sign += 2) {
                normal.set(axis == 0 ? sign : 0, axis == 1 ? sign : 0, axis == 2 ? sign : 0);
                pose.transformDirection(normal).normalize();
                double facing = new Vec3(normal).dot(view.toward());
                if (facing <= .02) continue;
                // Tile centers use limb-local coordinates. Only the flat squares rotate with the camera.
                local[axis] = (sign < 0 ? lo[axis] : hi[axis]) + sign * .52F;
                for (int row = 0; row < rows; row++) {
                    local[v] = lo[v] + (row + .5F) * (hi[v] - lo[v]) / rows;
                    for (int column = 0; column < columns; column++) {
                        local[u] = lo[u] + (column + .5F) * (hi[u] - lo[u]) / columns;
                        position.set(local[0], local[1], local[2]).mul(1 / 16F);
                        pose.transformPosition(position);
                        int cell = PlayerCensorLayer.mix(seed * 1013 + axis * 277 + sign * 1193 + row * 661 + column * 199);
                        int window = (int) ((view.tick() + (cell & 7)) / 5);
                        int bits = PlayerCensorLayer.mix(cell + window * 3271);
                        double rhythm = view.tick() * .24 + (cell & 255) * .072;
                        boolean edge = row == 0 || column == 0 || row == rows - 1 || column == columns - 1;
                        double grow = edge && (bits & 7) < 3 ? .38 : 0;
                        double inset = (bits & 64) == 0 ? .08 : .28;
                        double turnSize = .85 + .15 * Math.sqrt(Math.min(1, facing * 2.3));
                        double half = ((SPACING * .5 - inset + grow) / 16 + .002 * Math.sin(rhythm)) * turnSize * 1.25;
                        Vec3 center = new Vec3(position).add(view.toward().scale(.028));
                        shadeSquare(out, view, center, half, INK[(bits >>> 12) & 7]);
                    }
                }
            }
        }
    }

    private static void shadeSquare(VertexConsumer out, View view, Vec3 center, double half, int shade) {
        Vec3 horizontal = view.right().scale(half), vertical = view.up().scale(half);
        vertex(out, center.subtract(horizontal).subtract(vertical), view.toward(), shade);
        vertex(out, center.add(horizontal).subtract(vertical), view.toward(), shade);
        vertex(out, center.add(horizontal).add(vertical), view.toward(), shade);
        vertex(out, center.subtract(horizontal).add(vertical), view.toward(), shade);
    }

    private static void vertex(VertexConsumer out, Vec3 point, Vec3 normal, int shade) {
        out.addVertex((float) point.x, (float) point.y, (float) point.z).setColor(shade, shade, shade, 255)
                .setUv(.5F, .5F).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal((float) normal.x, (float) normal.y, (float) normal.z);
    }

    private GazeCensor() {}
}
