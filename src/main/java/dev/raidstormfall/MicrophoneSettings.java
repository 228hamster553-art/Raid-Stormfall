package dev.raidstormfall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class MicrophoneSettings extends Screen {
    private static volatile String selected = load();
    private final Screen parent;
    private List<Mixer.Info> devices;
    private int index;
    private int playerIndex;
    private volatile int testSession;
    private volatile boolean testing;
    private volatile boolean testError;
    private boolean saved, saveError;

    MicrophoneSettings(Screen parent) {
        super(UiText.component("mic_settings"));
        this.parent = parent;
        refresh();
    }

    @SubscribeEvent
    public static void addToSoundOptions(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof SoundOptionsScreen screen)) return;
        event.addListener(new FieldButton(screen.width - 128, 5, 120, 17, UiText.text("mic_settings"),
                FieldButton.AMBER, false, () -> Minecraft.getInstance().setScreen(new MicrophoneSettings(screen))));
    }

    @SubscribeEvent
    public static void command(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("raidmic").executes(context -> {
            Minecraft client = Minecraft.getInstance();
            client.setScreen(new MicrophoneSettings(null));
            return 1;
        }));
    }

    private static Path file() { return FMLPaths.CONFIGDIR.get().resolve("raidstormfall-microphone.txt"); }

    private static String load() {
        try {
            return Files.exists(file()) ? Files.readString(file()) : "";
        } catch (IOException error) {
            return "";
        }
    }

    private static String id(Mixer.Info info) {
        return String.join("\t", info.getName(), info.getVendor(), info.getVersion(), info.getDescription());
    }

    private static List<Mixer.Info> list() {
        var devices = new ArrayList<Mixer.Info>();
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            try {
                for (var line : AudioSystem.getMixer(info).getTargetLineInfo()) {
                    if (TargetDataLine.class.isAssignableFrom(line.getLineClass())) {
                        devices.add(info);
                        break;
                    }
                }
            } catch (IllegalArgumentException | SecurityException ignored) {
                // Device may have disappeared while enumerating.
            }
        }
        return devices;
    }

    static Mixer selectedMixer() throws LineUnavailableException {
        String choice = selected;
        if (choice.isEmpty()) return null;
        for (Mixer.Info info : list()) if (id(info).equals(choice)) return AudioSystem.getMixer(info);
        throw new LineUnavailableException("Selected microphone is disconnected");
    }

    private void refresh() {
        devices = list();
        index = 0;
        if (selected.isEmpty()) return;
        index = -1;
        for (int i = 0; i < devices.size(); i++) {
            if (id(devices.get(i)).equals(selected)) {
                index = i + 1;
                return;
            }
        }
    }

    @Override protected void init() {
        clearWidgets();
        int w = Math.min(290, width - 18), x = (width - w) / 2, y = Math.max(5, (height - 216) / 2);
        String name = index < 0 ? UiText.text("mic_disconnected") : index == 0 ? UiText.text("mic_default")
                : devices.get(index - 1).getName();
        addRenderableWidget(new FieldButton(x, y + 29, w, 19, name + (devices.isEmpty() ? "" : "  ›"),
                FieldButton.AMBER, true, () -> {
                    stopTest();
                    index = (index + 1) % (devices.size() + 1);
                    saved = false;
                    saveError = false;
                    init();
                }));
        int gap = Math.max(2, w / 3);
        addRenderableWidget(new FieldButton(x, y + 59, gap - 3, 17, UiText.text("mic_refresh"), FieldButton.AMBER,
                false, () -> { refresh(); init(); }));
        var use = addRenderableWidget(new FieldButton(x + gap, y + 59, gap - 3, 17, UiText.text("mic_use"),
                FieldButton.AMBER, false, () -> {
                    String choice = index == 0 ? "" : id(devices.get(index - 1));
                    try {
                        Files.createDirectories(file().getParent());
                        Files.writeString(file(), choice);
                        stopTest();
                        selected = choice;
                        saved = true;
                        saveError = false;
                    } catch (IOException error) {
                        saveError = true;
                    }
                }));
        use.active = index >= 0;
        addRenderableWidget(new FieldButton(x + 2 * gap, y + 59, w - 2 * gap, 17,
                UiText.text("back_to_list"), FieldButton.AMBER, false, this::onClose));
        int half = (w - 4) / 2;
        slider(x, y + 97, half, "mic_gain", "gain", 1, VoicePreferences.MAX_INPUT_GAIN);
        slider(x + half + 4, y + 97, half, "mic_gate", "gate", 0, 1);
        slider(x, y + 117, half, "mic_local", "local", 1, 2);
        slider(x + half + 4, y + 117, half, "mic_fm", "radio", 1, 2);

        var connection = minecraft.getConnection();
        var players = connection == null ? List.<PlayerInfo>of() : connection.getOnlinePlayers().stream()
                .filter(p -> minecraft.player == null || !p.getProfile().getId().equals(minecraft.player.getUUID()))
                .sorted(java.util.Comparator.comparing(info -> info.getProfile().getName(), String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (!players.isEmpty()) {
            playerIndex = Math.floorMod(playerIndex, players.size());
            var profile = players.get(playerIndex).getProfile();
            addRenderableWidget(new FieldButton(x, y + 138, half, 17, profile.getName() + "  ›",
                    FieldButton.AMBER, false, () -> { playerIndex++; init(); }));
            slider(x + half + 4, y + 138, half, "mic_player_volume", "player." + profile.getId(), 1, 2);
        }
        addRenderableWidget(new FieldButton(x, y + 160, half, 17,
                UiText.text(testing ? "mic_stop_test" : "mic_test"), FieldButton.AMBER, testing, () -> {
                    if (testing) stopTest();
                    else startTest();
                    init();
                }));
        addRenderableWidget(new FieldButton(x + half + 4, y + 160, half, 17, UiText.text("mic_reset"),
                FieldButton.AMBER, false, () -> {
                    VoicePreferences.set("gain", 1);
                    VoicePreferences.set("gate", 0);
                    VoicePreferences.set("local", 1);
                    VoicePreferences.set("radio", 1);
                    if (!players.isEmpty()) VoicePreferences.set("player." + players.get(playerIndex).getProfile().getId(), 1);
                    init();
                }));
    }

    private void slider(int x, int y, int width, String label, String key, float fallback, float maximum) {
        addRenderableWidget(new AbstractSliderButton(x, y, width, 16, Component.empty(),
                VoicePreferences.get(key, fallback) / maximum) {
            { updateMessage(); }
            @Override protected void updateMessage() {
                setMessage(Component.literal(UiText.text(label) + " " + Math.round(value * maximum * 100) + "%"));
            }
            @Override protected void applyValue() { VoicePreferences.set(key, (float) value * maximum); }
        });
    }

    private void stopTest() {
        testSession++;
        testing = false;
    }

    private void startTest() {
        testing = true;
        testError = false;
        int session = ++testSession;
        Thread worker = new Thread(() -> {
            try (TargetDataLine line = VoiceClient.input()) {
                int channels = line.getFormat().getChannels();
                int stride = (int) line.getFormat().getSampleRate() / VoiceCodec.RATE;
                var pcm = new byte[VoiceCodec.SAMPLES * stride * channels * 2];
                var mono = new short[VoiceCodec.SAMPLES];
                line.start();
                while (testSession == session && testing && line.read(pcm, 0, pcm.length) == pcm.length) {
                    VoiceClient.decodePcm(pcm, mono, stride, channels);
                    VoicePreferences.process(mono);
                }
            } catch (LineUnavailableException | IllegalArgumentException | SecurityException error) {
                if (testSession == session) testError = true;
            } finally {
                minecraft.execute(() -> {
                    if (minecraft.screen == this && testSession == session) {
                        testing = false;
                        init();
                    }
                });
            }
        }, "Stormfall microphone test");
        worker.setDaemon(true);
        worker.start();
    }

    @Override public void removed() {
        stopTest();
        VoicePreferences.save();
    }

    @Override public void renderBackground(GuiGraphics g, int x, int y, float delta) {}
    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        int w = Math.min(290, width - 18), x = (width - w) / 2, y = Math.max(5, (height - 216) / 2);
        g.fill(x - 6, y - 6, x + w + 6, y + 202, 0xEE172124);
        g.fill(x - 6, y - 6, x + w + 6, y - 4, 0xFF81C2B8);
        g.drawCenteredString(font, title, width / 2, y + 7, 0xFFE1E8DF);
        String footer = UiText.text(saveError ? "mic_error" : saved ? "mic_saved" : "mic_hint");
        g.drawCenteredString(font, font.plainSubstrByWidth(footer, w), width / 2, y + 85, 0xFFAEC3C2);
        float signal = VoicePreferences.level();
        g.fill(x, y + 184, x + w, y + 190, 0xFF293638);
        g.fill(x, y + 184, x + Math.round(w * signal), y + 190, signal > .93F ? 0xFFC86459 : 0xFF81C2B8);
        if (testError) g.drawCenteredString(font, UiText.text("mic_error"), width / 2, y + 192, 0xFFC86459);
        super.render(g, mouseX, mouseY, delta);
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() {
        Minecraft.getInstance().setScreen(parent instanceof PdaScreen && PdaScreen.interferenceActive() ? null : parent);
    }
}
