package dev.raidstormfall;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.JukeboxSong;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

final class FlashDrive extends Item {
    enum Driver {
        GPS("gps_driver"), MP3("mp3_driver"), FM("fm_driver"), GUIDE("guide_driver"), CLOCK("clock_driver"), CRATE_PORT("crate_port_driver"), ASSISTANT("assistant_driver"), INTERCEPTOR("signal_interceptor"), HOUND("hound_module");

        final String id;
        Driver(String id) { this.id = id; }
        int bit() { return 1 << ordinal(); }
    }

    enum Sensor {
        THERMOMETER("thermometer_driver"), TOXINS("toxin_sensor"), AMPLIFIER("audio_amplifier"), HEADSET("fm_headset"), GROUP("group_module");

        final String id;
        Sensor(String id) { this.id = id; }
        int bit() { return 1 << ordinal(); }
    }

    static final String GUIDE_UNLOCK = "guide_flash";
    static final List<String> TRACKS = List.of("13", "cat", "blocks", "chirp", "far", "mall", "mellohi", "stal",
            "strad", "ward", "11", "wait", "pigstep", "otherside", "5", "relic", "creator", "creator_music_box", "precipice");

    final Driver driver;
    final int track;
    final boolean guide;
    final Sensor sensor;

    private FlashDrive(Driver driver, int track, boolean guide) {
        this(driver, track, guide, null);
    }

    private FlashDrive(Driver driver, int track, boolean guide, Sensor sensor) {
        super(new Item.Properties().stacksTo(1));
        this.driver = driver;
        this.track = track;
        this.guide = guide;
        this.sensor = sensor;
    }

    static Map<String, DeferredItem<FlashDrive>> register(DeferredRegister.Items items) {
        Map<String, DeferredItem<FlashDrive>> drives = new LinkedHashMap<>();
        for (Driver driver : Driver.values()) drives.put(driver.id, items.register(driver.id, () -> new FlashDrive(driver, -1, false)));
        drives.put(GUIDE_UNLOCK, items.register(GUIDE_UNLOCK, () -> new FlashDrive(null, -1, true)));
        for (Sensor sensor : Sensor.values()) drives.put(sensor.id, items.register(sensor.id, () -> new FlashDrive(null, -1, false, sensor)));
        for (int i = 0; i < TRACKS.size(); i++) {
            int track = i;
            String id = musicId(i);
            drives.put(id, items.register(id, () -> new FlashDrive(null, track, false)));
        }
        return drives;
    }

    static String musicId(int index) { return "mp3_flash_" + TRACKS.get(index); }

    static Driver installed(ItemStack stack) {
        return stack.getItem() instanceof FlashDrive drive && drive.driver != Driver.GUIDE
                && drive.driver != Driver.ASSISTANT ? drive.driver : null;
    }

    static boolean guideDriver(ItemStack stack) {
        return stack.getItem() instanceof FlashDrive drive && drive.driver == Driver.GUIDE;
    }

    static boolean permanent(ItemStack stack) {
        return stack.getItem() instanceof FlashDrive drive && (drive.driver == null || drive.driver == Driver.GUIDE || drive.driver == Driver.ASSISTANT);
    }

    static ResourceKey<JukeboxSong> song(int track) {
        return ResourceKey.create(Registries.JUKEBOX_SONG, ResourceLocation.withDefaultNamespace(TRACKS.get(track)));
    }
}
