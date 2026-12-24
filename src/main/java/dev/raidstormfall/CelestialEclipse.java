package dev.raidstormfall;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

public final class CelestialEclipse {
    private static final ResourceLocation VANILLA_SUN = ResourceLocation.withDefaultNamespace("textures/environment/sun.png");
    private static ResourceManager cachedResources;
    private static Set<ResourceLocation> solarTextures = Set.of();

    public static ResourceLocation texture(ResourceLocation original) {
        if (RaidWorldEventClient.eclipseStrength() <= .001F) return original;
        var resources = Minecraft.getInstance().getResourceManager();
        if (cachedResources != resources) {
            solarTextures = loadSolarTextures(resources);
            cachedResources = resources;
        }
        return solarTextures.contains(original) ? RaidWorldEventClient.sunTexture(original, !VANILLA_SUN.equals(original)) : original;
    }

    private static Set<ResourceLocation> loadSolarTextures(ResourceManager resources) {
        var textures = new HashSet<ResourceLocation>();
        textures.add(VANILLA_SUN);
        // Celestial resolves sky objects from resources, so the actual solar texture can have any name.
        var files = resources.listResources("sky", id -> id.getNamespace().equals("celestial")
                && id.getPath().contains("/objects/") && id.getPath().endsWith(".json"));
        files.forEach((id, resource) -> {
            try (var reader = resource.openAsReader()) {
                var data = JsonParser.parseReader(reader).getAsJsonObject();
                boolean solar = id.getPath().endsWith("/sun.json")
                        || data.has("raidstormfall_sun") && data.get("raidstormfall_sun").getAsBoolean();
                if (!solar || !data.has("texture")) return;
                var texture = ResourceLocation.tryParse(data.get("texture").getAsString());
                if (texture != null) textures.add(texture);
            } catch (IOException | IllegalStateException | UnsupportedOperationException | com.google.gson.JsonParseException error) {
                LogUtils.getLogger().debug("Could not inspect Celestial sky object {}", id, error);
            }
        });
        return Set.copyOf(textures);
    }

    private CelestialEclipse() {}
}
