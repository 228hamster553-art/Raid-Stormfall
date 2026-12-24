package dev.raidstormfall;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class PdaMusicClient {
    private static final Map<Integer, MusicSound> SOUNDS = new HashMap<>();

    static void receive(PdaMusic.Audio packet) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) return;
        MusicSound current = SOUNDS.get(packet.emitter());
        if (packet.sound().isEmpty()) {
            if (current != null && current.level == client.level && current.sequence == packet.sequence()) {
                client.getSoundManager().stop(current);
                SOUNDS.remove(packet.emitter());
            }
            return;
        }
        if (current != null && current.level == client.level && current.sequence == packet.sequence() && !current.isStopped()) {
            current.requestedVolume = packet.volume() / 100f;
            current.range = packet.range();
            return;
        }
        if (current != null) client.getSoundManager().stop(current);
        ResourceLocation sound = ResourceLocation.tryParse(packet.sound());
        if (sound == null) return;
        MusicSound next = new MusicSound(client.level, sound, packet);
        SOUNDS.put(packet.emitter(), next);
        client.getSoundManager().play(next);
    }

    @SubscribeEvent public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        var manager = Minecraft.getInstance().getSoundManager();
        SOUNDS.values().forEach(manager::stop);
        SOUNDS.clear();
    }

    private static final class MusicSound extends AbstractTickableSoundInstance {
        final ClientLevel level;
        final int emitter, sequence, offset;
        float requestedVolume;
        int absent;
        int range;

        MusicSound(ClientLevel level, ResourceLocation sound, PdaMusic.Audio packet) {
            super(net.minecraft.sounds.SoundEvent.createVariableRangeEvent(sound), SoundSource.RECORDS, RandomSource.create());
            this.level = level;
            emitter = packet.emitter();
            sequence = packet.sequence();
            offset = packet.offset();
            requestedVolume = packet.volume() / 100f;
            range = packet.range();
            relative = true;
            attenuation = Attenuation.NONE;
            tick();
        }

        @Override public boolean canStartSilent() { return true; }

        @Override public void tick() {
            var client = Minecraft.getInstance();
            var player = client.player;
            if (player == null || client.level != level) {
                stop();
                return;
            }
            var source = player.getId() == emitter ? player : level.getEntity(emitter);
            if (source == null) {
                volume = 0;
                if (++absent > 20) stop();
                return;
            }
            absent = 0;
            double distance = Math.sqrt(player.distanceToSqr(source));
            volume = requestedVolume * (float) Math.max(0, 1 - distance / Math.max(1, range));
        }

        @Override
        public CompletableFuture<AudioStream> getStream(SoundBufferLibrary library, Sound sound, boolean loop) {
            var stream = library.getStream(sound.getPath(), loop);
            if (offset == 0) return stream;
            // Vanilla disc audio is streamed. Decode up to the emitter's current position before playback.
            return stream.thenApplyAsync(audio -> {
                var format = audio.getFormat();
                long bytes = (long) (offset * format.getSampleRate() / 20) * format.getFrameSize();
                try {
                    while (bytes > 0) {
                        int read = audio.read((int) Math.min(bytes, 65_536)).remaining();
                        if (read == 0) break;
                        bytes -= read;
                    }
                    return audio;
                } catch (IOException error) {
                    try { audio.close(); } catch (IOException close) { error.addSuppressed(close); }
                    throw new java.util.concurrent.CompletionException(error);
                }
            }, net.minecraft.Util.backgroundExecutor());
        }
    }
}
