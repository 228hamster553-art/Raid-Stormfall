package dev.raidstormfall;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

final class EclipseBlend {
    private static final int SIZE = 128;
    private static final ResourceLocation COMPOSITE = ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,
            "eclipse_blend");
    private static DynamicTexture texture;
    private static int[] daylight;
    private static int[] corona;
    private static ResourceLocation lastCorona;
    private static ResourceLocation lastSun;
    private static int lastAmount = -1;
    private static boolean fitted;
    private static Footprint sourceFootprint;
    private static Footprint coronaFootprint;

    private record Footprint(double x, double y, double width, double height) {}
    private static boolean failed;

    static void invalidate() {
        lastSun = null;
        lastCorona = null;
        coronaFootprint = null;
        failed = false;
    }

    static ResourceLocation texture(ResourceLocation sun, ResourceLocation ring, float strength) {
        return texture(sun, ring, strength, false);
    }

    static ResourceLocation texture(ResourceLocation sun, ResourceLocation ring, float strength, boolean fit) {
        if (strength >= .999F && !fit) return ring;
        if (strength <= .001F || failed) return sun;
        int amount = Math.round(strength * 255);
        try {
            if (!sun.equals(lastSun) || fitted != fit) {
                daylight = pixels(sun);
                sourceFootprint = fit ? footprint(daylight) : null;
                if (fit && coronaFootprint == null) coronaFootprint = footprint(pixels(ResourceLocation.fromNamespaceAndPath(
                        RaidStormfall.ID, "textures/environment/eclipse_0.png")));
                fitted = fit;
                lastSun = sun;
                lastCorona = null;
                lastAmount = -1;
            }
            if (texture == null) {
                texture = new DynamicTexture(SIZE, SIZE, true);
                Minecraft.getInstance().getTextureManager().register(COMPOSITE, texture);
            }
            if (!ring.equals(lastCorona)) {
                var frame = pixels(ring);
                corona = fitted ? fitCorona(frame, sourceFootprint, coronaFootprint) : frame;
                lastCorona = ring;
                lastAmount = -1;
            }
            if (lastAmount != amount) {
                NativeImage image = texture.getPixels();
                for (int i = 0; i < daylight.length; i++) {
                    image.setPixelRGBA(i % SIZE, i / SIZE, blend(daylight[i], corona[i], amount));
                }
                texture.upload();
                lastAmount = amount;
            }
            return COMPOSITE;
        } catch (IOException error) {
            failed = true;
            LogUtils.getLogger().warn("Could not blend the eclipse textures", error);
            return sun;
        }
    }

    private static int[] pixels(ResourceLocation location) throws IOException {
        var resources = Minecraft.getInstance().getResourceManager();
        try (var stream = resources.open(location); var image = NativeImage.read(stream)) {
            int[] pixels = new int[SIZE * SIZE];
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    pixels[y * SIZE + x] = image.getPixelRGBA(x * image.getWidth() / SIZE, y * image.getHeight() / SIZE);
                }
            }
            return pixels;
        }
    }

    private static Footprint footprint(int[] image) {
        int peak = 0;
        for (int pixel : image) peak = Math.max(peak, pixel >>> 24);
        int cutoff = Math.max(1, (int) (peak * .7));
        int left = SIZE, top = SIZE, right = -1, bottom = -1;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if ((image[y * SIZE + x] >>> 24) < cutoff) continue;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x);
                bottom = Math.max(bottom, y);
            }
        }
        return right < left ? new Footprint(SIZE / 2.0, SIZE / 2.0, SIZE, SIZE)
                : new Footprint((left + right) / 2.0, (top + bottom) / 2.0, right - left + 1, bottom - top + 1);
    }

    private static int[] fitCorona(int[] frame, Footprint sun, Footprint ring) {
        double xScale = sun.width() / ring.width(), yScale = sun.height() / ring.height();
        var output = new int[SIZE * SIZE];
        for (int y = 0; y < SIZE; y++) {
            int sy = (int) Math.round(ring.y() + (y - sun.y()) / yScale);
            if (sy < 0 || sy >= SIZE) continue;
            for (int x = 0; x < SIZE; x++) {
                int sx = (int) Math.round(ring.x() + (x - sun.x()) / xScale);
                if (sx >= 0 && sx < SIZE) output[y * SIZE + x] = frame[sy * SIZE + sx];
            }
        }
        return output;
    }

    private static int blend(int first, int second, int amount) {
        int a = (first >>> 24) * (255 - amount);
        int b = (second >>> 24) * amount;
        int total = a + b;
        if (total == 0) return 0;
        int result = ((total + 127) / 255) << 24;
        for (int shift = 0; shift < 24; shift += 8) {
            int channel = (((first >>> shift & 255) * a + (second >>> shift & 255) * b) + total / 2) / total;
            result |= channel << shift;
        }
        return result;
    }

}
