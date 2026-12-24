package dev.raidstormfall;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class VoiceClient {
    private static final KeyMapping TALK = new KeyMapping("key.raidstormfall.voice", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_V, "key.categories.raidstormfall");
    private static final KeyMapping RADIO = new KeyMapping("key.raidstormfall.fm_voice", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_R, "key.categories.raidstormfall");
    private static boolean radioMode;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final Vec3[] REFLECTION_RAYS = {
        UP, new Vec3(0, -1, 0), new Vec3(1, 0, 0), new Vec3(-1, 0, 0),
        new Vec3(0, 0, 1), new Vec3(0, 0, -1), new Vec3(.707, .707, 0), new Vec3(-.707, .707, 0),
        new Vec3(0, .707, .707), new Vec3(0, .707, -.707)
    };
    private static final VoiceMixer MIXER = new VoiceMixer(() -> status("voice.output_error"));
    private static final AtomicInteger QUEUED = new AtomicInteger();
    private static ClientLevel level;
    private static volatile int captureSession;
    private static volatile boolean microphoneOpen;
    private static boolean pressed;
    private static float echoAmount, reflectionDistance = 5;
    private static long nextAcoustics;

    @EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Keys {
        @SubscribeEvent
        public static void register(RegisterKeyMappingsEvent event) { event.register(TALK); event.register(RADIO); }
    }

    static void receive(VoiceChat.Output packet) {
        Minecraft client = Minecraft.getInstance();
        changeLevel(client);
        if (packet.audio().length == 0) {
            MIXER.mute(packet.speaker());
            return;
        }
        if (client.player == null || level == null || packet.audio().length != VoiceCodec.BYTES) return;
        VoiceMixer.Channel channel = MIXER.channel(packet.speaker());
        channel.position = packet.position();
        channel.obstruction = packet.obstruction();
        channel.queue(packet.audio());
        float volume = volume(client);
        MIXER.volume(volume);
        updateSpatial(client, packet.speaker(), channel);
        if (volume > 0) MIXER.start();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        changeLevel(client);
        var connection = client.getConnection();
        boolean talking = client.player != null && client.player.isAlive() && !client.player.isSpectator()
                && connection != null && client.screen == null && client.isWindowActive() && (TALK.isDown() || RADIO.isDown());
        boolean radio = RADIO.isDown();
        if (pressed && (!talking || radio != radioMode)) {
            stopCapture(connection);
            pressed = false;
        }
        if (talking && !pressed) {
            pressed = true;
            radioMode = radio;
            startCapture(client, connection, radio);
        }

        if (client.player == null || level == null) return;
        float volume = volume(client);
        MIXER.volume(volume);
        var channels = MIXER.channels();
        if (!channels.iterator().hasNext()) return;
        long tick = level.getGameTime();
        if (tick >= nextAcoustics) {
            nextAcoustics = tick + 10;
            measureRoom(client);
        }
        channels.forEach(entry -> updateSpatial(client, entry.getKey(), entry.getValue()));
        if (volume > 0) MIXER.start();
    }

    private static void changeLevel(Minecraft client) {
        if (level == client.level) return;
        level = client.level;
        MIXER.clear();
        stopCapture(null);
        pressed = false;
        echoAmount = 0;
        nextAcoustics = 0;
    }

    private static void stopCapture(ClientPacketListener connection) {
        captureSession++;
        microphoneOpen = false;
        if (connection != null) PacketDistributor.sendToServer(new VoiceChat.Input(new byte[0], radioMode));
    }

    private static void startCapture(Minecraft client, ClientPacketListener connection, boolean radio) {
        int session = ++captureSession;
        Thread capture = new Thread(() -> capture(client, connection, session, radio), "Stormfall microphone");
        capture.setDaemon(true);
        capture.start();
    }

    private static void capture(Minecraft client, ClientPacketListener connection, int session, boolean radio) {
        try (TargetDataLine line = input()) {
            if (captureSession != session) return;
            microphoneOpen = true;
            AudioFormat format = line.getFormat();
            int channels = format.getChannels();
            int stride = (int) format.getSampleRate() / VoiceCodec.RATE;
            byte[] pcm = new byte[VoiceCodec.SAMPLES * stride * channels * 2];
            short[] mono = new short[VoiceCodec.SAMPLES];
            var encoder = new VoiceCodec.Encoder();
            line.start();
            while (captureSession == session && line.isOpen()) {
                int read = line.read(pcm, 0, pcm.length);
                if (read != pcm.length || captureSession != session) break;
                decodePcm(pcm, mono, stride, channels);
                VoicePreferences.process(mono);
                if (QUEUED.incrementAndGet() > 3) {
                    QUEUED.decrementAndGet();
                    continue;
                }
                byte[] audio = encoder.encode(mono);
                client.execute(() -> {
                    QUEUED.decrementAndGet();
                    if (captureSession == session && client.getConnection() == connection && client.screen == null
                            && client.isWindowActive() && (radio ? RADIO.isDown() : TALK.isDown())) {
                        PacketDistributor.sendToServer(new VoiceChat.Input(audio, radio));
                    }
                });
            }
        } catch (LineUnavailableException | IllegalArgumentException | SecurityException unavailable) {
            if (captureSession == session) status("voice.input_error");
        } finally {
            if (captureSession == session) microphoneOpen = false;
        }
    }

    static void decodePcm(byte[] pcm, short[] mono, int stride, int channels) {
        for (int i = 0, cursor = 0; i < mono.length; i++) {
            int sample = 0;
            for (int j = 0; j < stride * channels; j++, cursor += 2) {
                sample += (short) ((pcm[cursor] & 255) | ((pcm[cursor + 1] & 255) << 8));
            }
            mono[i] = (short) (sample / (stride * channels));
        }
    }

    static TargetDataLine input() throws LineUnavailableException {
        Mixer mixer = MicrophoneSettings.selectedMixer();
        for (int rate : new int[]{48_000, 32_000, VoiceCodec.RATE}) {
            for (int channels : new int[]{1, 2}) {
                try {
                    return input(mixer, new AudioFormat(rate, 16, channels, true, false));
                } catch (LineUnavailableException | IllegalArgumentException ignored) {
                    // A capture device can support only one of these PCM formats.
                }
            }
        }
        throw new LineUnavailableException("No compatible PCM capture format");
    }

    private static TargetDataLine input(Mixer mixer, AudioFormat format) throws LineUnavailableException {
        TargetDataLine line = mixer == null ? AudioSystem.getTargetDataLine(format)
                : (TargetDataLine) mixer.getLine(new DataLine.Info(TargetDataLine.class, format));
        try {
            line.open(format, (int) format.getSampleRate() * format.getFrameSize() / 16);
            return line;
        } catch (LineUnavailableException | RuntimeException error) {
            line.close();
            throw error;
        }
    }

    private static float volume(Minecraft client) {
        return client.options.getSoundSourceVolume(SoundSource.MASTER) * client.options.getSoundSourceVolume(SoundSource.VOICE);
    }

    private static void updateSpatial(Minecraft client, int id, VoiceMixer.Channel channel) {
        if (channel.obstruction < 0) {
            float gain = .7F * VoicePreferences.get("radio", 1);
            channel.settings = new VoiceSpatial.Settings(gain, gain, 0.68F, 0, 0, 720, 0);
            return;
        }

        if (client.player == null || channel.position == null) return;
        var entity = level.getEntity(id);
        Vec3 source = entity == null ? channel.position : entity.getEyePosition();
        var camera = client.gameRenderer.getMainCamera();
        Vec3 relative = source.subtract(camera.getPosition());
        Vec3 direction = relative.normalize();
        Vec3 look = new Vec3(camera.getLookVector());
        Vec3 right = Vec3.directionFromRotation(0, camera.getYRot()).cross(UP);
        float room = echoAmount;
        double obstruction = channel.obstruction / 100.0;
        var spatial = VoiceSpatial.calculate(relative.length(), direction.dot(right), direction.dot(look),
                obstruction, room, reflectionDistance);
        float gain = VoicePreferences.get("local", 1);
        if (entity instanceof net.minecraft.world.entity.player.Player player)
            gain *= VoicePreferences.get("player." + player.getUUID(), 1);
        channel.settings = new VoiceSpatial.Settings(spatial.left() * gain, spatial.right() * gain,
                spatial.cutoff(), spatial.leftDelay(), spatial.rightDelay(), spatial.echoDelay(), spatial.echo());
    }

    private static void measureRoom(Minecraft client) {
        Vec3 origin = client.player.getEyePosition();
        int hits = 0;
        double distance = 0;
        int horizontal = 0;
        for (int i = 0; i < REFLECTION_RAYS.length; i++) {
            Vec3 end = origin.add(REFLECTION_RAYS[i].scale(15));
            var hit = level.clip(new ClipContext(origin, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, client.player));
            if (hit.getType() != HitResult.Type.BLOCK) continue;
            hits++;
            distance += origin.distanceTo(hit.getLocation());
            if (i >= 2 && i <= 5) horizontal++;
        }
        echoAmount = horizontal < 2 ? 0 : (float) Math.clamp((hits - 2) / 8.0, 0, 1);
        reflectionDistance = hits == 0 ? 5 : (float) (distance / hits);
    }

    private static void status(String key) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) HudNoticeClient.post(UiText.component(key));
        });
    }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        if (!microphoneOpen || client.options.hideGui) return;
        var g = event.getGuiGraphics();
        var text = UiText.component("voice.transmitting");
        int x = 8, y = g.guiHeight() - 34;
        g.fill(x - 3, y - 3, x + client.font.width(text) + 10, y + 11, 0xAD142020);
        g.fill(x, y + 1, x + 3, y + 7, 0xFF81CBB2);
        g.drawString(client.font, text, x + 7, y, 0xFFF0F4EF, false);
    }
}
