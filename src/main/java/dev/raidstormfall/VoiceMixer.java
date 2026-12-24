package dev.raidstormfall;

import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import net.minecraft.world.phys.Vec3;

final class VoiceMixer {
    static final class Channel {
        final ArrayBlockingQueue<short[]> frames = new ArrayBlockingQueue<>(5);
        final VoiceSpatial.Filter filter = new VoiceSpatial.Filter();
        volatile VoiceSpatial.Settings settings = VoiceSpatial.Settings.SILENT;
        volatile long lastFrame = System.nanoTime();
        volatile Vec3 position;
        volatile int obstruction;
        private boolean ready;
        private short[] lastClean;
        private int dropped;

        void queue(byte[] audio) {
            short[] samples = VoiceCodec.decode(audio);
            if (obstruction < 0) {
                double loss = Math.clamp((-obstruction - 1) / 100.0, 0, 1);
                var random = java.util.concurrent.ThreadLocalRandom.current();
                if (loss >= 1 || dropped > 0 || random.nextDouble() < loss * loss * .74) {
                    dropped = dropped > 0 ? dropped - 1 : 1 + (int) (loss * random.nextInt(5));
                    if (lastClean != null && loss < 1 && dropped > 0) {
                        samples = lastClean.clone();
                        for (int i = 0; i < samples.length; i++) samples[i] = (short) (samples[i] * (1 - loss) * .68);
                    } else Arrays.fill(samples, (short) 0);
                } else {
                    int hold = 1 + (int) (loss * 6);
                    int quantization = 1 + (int) (loss * loss * 90);
                    for (int i = 0; i < samples.length; i += hold) {
                        short value = (short) (samples[i] / quantization * quantization);
                        Arrays.fill(samples, i, Math.min(i + hold, samples.length), value);
                    }
                    lastClean = samples;
                }
            }
            if (!frames.offer(samples)) {
                frames.poll();
                frames.offer(samples);
            }
            lastFrame = System.nanoTime();
        }

        short[] frame(long now) {
            if (!ready) {
                if (frames.size() < 2 && now - lastFrame < 50_000_000L) return null;
                ready = true;
            }
            return frames.poll();
        }
    }

    private final ConcurrentHashMap<Integer, Channel> channels = new ConcurrentHashMap<>();
    private final Runnable error;
    private volatile float volume = 1;
    private Thread worker;
    private volatile int generation;
    private long retryAt;

    VoiceMixer(Runnable error) { this.error = error; }

    Channel channel(int id) { return channels.computeIfAbsent(id, ignored -> new Channel()); }
    Iterable<java.util.Map.Entry<Integer, Channel>> channels() { return channels.entrySet(); }
    void mute(int id) { channels.remove(id); }
    void volume(float value) { volume = value; }

    synchronized void clear() {
        channels.clear();
        generation++;
    }

    synchronized void start() {
        if (worker != null || System.nanoTime() < retryAt) return;
        int session = generation;
        worker = new Thread(() -> run(session), "Stormfall voice playback");
        worker.setDaemon(true);
        worker.start();
    }

    private void run(int session) {
        try (SourceDataLine line = output()) {
            int oversample = (int) line.getFormat().getSampleRate() / VoiceCodec.RATE;
            byte[] pcm = new byte[VoiceCodec.SAMPLES * oversample * 4];
            float[] left = new float[VoiceCodec.SAMPLES], right = new float[VoiceCodec.SAMPLES];
            long lastActive = System.nanoTime();
            float lastL = 0, lastR = 0;
            line.start();
            while (session == generation) {
                long now = System.nanoTime();
                channels.entrySet().removeIf(entry -> now - entry.getValue().lastFrame > 800_000_000L);
                if (!channels.isEmpty()) lastActive = now;
                else if (now - lastActive > 2_500_000_000L) break;
                Arrays.fill(left, 0);
                Arrays.fill(right, 0);
                for (Channel channel : channels.values()) channel.filter.mix(channel.frame(now), channel.settings, left, right);
                int at = 0;
                for (int i = 0; i < VoiceCodec.SAMPLES; i++) {
                    for (int n = 1; n <= oversample; n++) {
                        float blend = n / (float) oversample;
                        at = write(pcm, at, (lastL + (left[i] - lastL) * blend) * volume);
                        at = write(pcm, at, (lastR + (right[i] - lastR) * blend) * volume);
                    }
                    lastL = left[i];
                    lastR = right[i];
                }
                line.write(pcm, 0, pcm.length);
            }
        } catch (LineUnavailableException | IllegalArgumentException | SecurityException unavailable) {
            synchronized (this) { retryAt = System.nanoTime() + 10_000_000_000L; }
            error.run();
        } finally {
            synchronized (this) { worker = null; }
        }
    }

    private static SourceDataLine output() throws LineUnavailableException {
        AudioFormat format = new AudioFormat(48_000, 16, 2, true, false);
        try {
            return output(format);
        } catch (IllegalArgumentException | LineUnavailableException ignored) {
            return output(new AudioFormat(VoiceCodec.RATE, 16, 2, true, false));
        }
    }

    private static SourceDataLine output(AudioFormat format) throws LineUnavailableException {
        SourceDataLine line = AudioSystem.getSourceDataLine(format);
        try {
            line.open(format, (int) format.getSampleRate() * 4 / 16);
            return line;
        } catch (LineUnavailableException | RuntimeException error) {
            line.close();
            throw error;
        }
    }

    private static int write(byte[] pcm, int offset, float sample) {
        float limited = sample / (1 + .25F * Math.abs(sample));
        int value = Math.clamp((int) (limited * 32767), Short.MIN_VALUE, Short.MAX_VALUE);
        pcm[offset] = (byte) value;
        pcm[offset + 1] = (byte) (value >> 8);
        return offset + 2;
    }
}
