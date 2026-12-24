package dev.raidstormfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.neoforged.fml.loading.FMLPaths;

final class VoicePreferences {
    static final float MAX_INPUT_GAIN = 5;
    private static final Path FILE = FMLPaths.CONFIGDIR.get().resolve("raidstormfall-voice.properties");
    private static final Properties VALUES = new Properties();
    private static volatile float inputLevel;
    private static volatile long sampled;

    static {
        if (Files.isRegularFile(FILE)) {
            try (var stream = Files.newInputStream(FILE)) {
                VALUES.load(stream);
            } catch (IOException error) {
                LogUtils.getLogger().warn("Could not read Stormfall voice settings", error);
            }
        }
    }

    static float get(String key, float fallback) {
        try {
            float value = Float.parseFloat(VALUES.getProperty(key, Float.toString(fallback)));
            return Float.isFinite(value) ? Math.clamp(value, 0, key.equals("gain") ? MAX_INPUT_GAIN : 2) : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    static void set(String key, float value) { VALUES.setProperty(key, Float.toString(value)); }

    static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            try (var stream = Files.newOutputStream(FILE)) {
                VALUES.store(stream, "Raid:Stormfall voice settings");
            }
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not save Stormfall voice settings", error);
        }
    }

    static float level() { return System.nanoTime() - sampled < 250_000_000L ? inputLevel : 0; }

    static void process(short[] pcm) {
        float gain = get("gain", 1);
        float gate = get("gate", 0) * .025F;
        double square = 0;
        for (short sample : pcm) square += (double) sample * sample;
        float rms = (float) Math.sqrt(square / pcm.length) * gain / 32768F;
        inputLevel = Math.min(1, rms * 3);
        sampled = System.nanoTime();
        float envelope = gate == 0 ? 1 : Math.clamp((rms - gate * .55F) / (gate * .45F), 0, 1);
        for (int i = 0; i < pcm.length; i++)
            pcm[i] = (short) Math.clamp(Math.round(pcm[i] * gain * envelope), Short.MIN_VALUE, Short.MAX_VALUE);
    }
}
