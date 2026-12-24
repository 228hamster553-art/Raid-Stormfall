package dev.raidstormfall;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class ToxinHud {
    private static LocalPlayer player;
    private static Toxins.Reading reading;

    static void receive(Toxins.Reading snapshot) {
        player = Minecraft.getInstance().player;
        reading = snapshot;
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        LocalPlayer current = Minecraft.getInstance().player;
        if (current == null || current != player || !current.isAlive() || reading == null) return;
        var graphics = event.getGuiGraphics();
        if (reading.darkness() > 0) {
            graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), reading.darkness() << 24);
        }
        if (!reading.clock()) return;
        var font = Minecraft.getInstance().font;
        int seconds = reading.raidSeconds();
        String time = seconds < 0 ? "—" : String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
        var lines = new java.util.ArrayList<String>();
        lines.add(UiText.text("hud.raid", time));
        int points = reading.toxinReading();
        if (points >= 0) lines.add(UiText.text("hud.toxins", String.format(java.util.Locale.ROOT, "%.2f%%", points / 100.0)));
        if (reading.temperature() != Toxins.NO_TEMPERATURE) lines.add(UiText.text("hud.temperature", reading.temperature()));
        int right = graphics.guiWidth() - 7;
        int left = right - lines.stream().mapToInt(font::width).max().orElse(0) - 14;
        int bottom = 34 + lines.size() * 12;
        graphics.fill(left, 29, right, bottom, 0xAC162320);
        graphics.fill(left, 29, left + 2, bottom, 0xFF7CBAB1);
        for (int i = 0; i < lines.size(); i++) {
            int color = i == 1 && points >= 7500 ? 0xFFEEAF6F : 0xFFE1E8DF;
            graphics.drawString(font, lines.get(i), left + 7, 33 + i * 12, color, false);
        }
    }
}
