package dev.raidstormfall;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class LoadingClient {
    private static final SoundEvent READY = SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "interface_ready"));

    static void play() {
        Minecraft client = Minecraft.getInstance();
        client.getSoundManager().play(SimpleSoundInstance.forUI(READY, 1, 0.85F));
    }

    static void draw(GuiGraphics g, int left, int top, int panelWidth, int panelHeight, String title, double fraction) {
        g.fill(left, top, left + panelWidth, top + panelHeight, 0xFF0E171A);
        g.fill(left, top, left + panelWidth, top + 1, 0xFF426763);
        g.fill(left, top + panelHeight - 1, left + panelWidth, top + panelHeight, 0xFF426763);
        int center = left + panelWidth / 2;
        int width = Math.min(196, panelWidth - 16), height = 50;
        int x = center - width / 2, y = top + (panelHeight - height) / 2;
        g.fill(x, y, x + width, y + height, 0xF0172428);
        g.fill(x, y, x + width, y + 2, 0xFF81C2B8);
        g.fill(x, y + height - 1, x + width, y + height, 0xFF426763);
        var font = Minecraft.getInstance().font;
        g.drawCenteredString(font, title, center, y + 10, 0xFFE0EFEB);
        g.drawCenteredString(font, (int) Math.floor(fraction * 100) + "%", center, y + 23, 0xFFBDE6DA);
        g.fill(x + 12, y + 36, x + width - 12, y + 41, 0xFF273C40);
        g.fill(x + 12, y + 36, x + 12 + (int) ((width - 24) * fraction), y + 41, 0xFF81C2B8);
    }

    private static boolean blocks(Screen screen) {
        return screen instanceof PdaScreen pda && pda.loading()
                || screen instanceof TerminalsScreen station && station.loading();
    }

    @SubscribeEvent public static void press(ScreenEvent.MouseButtonPressed.Pre event) {
        if (blocks(event.getScreen())) event.setCanceled(true);
    }

    @SubscribeEvent public static void release(ScreenEvent.MouseButtonReleased.Pre event) {
        if (blocks(event.getScreen())) event.setCanceled(true);
    }

    @SubscribeEvent public static void drag(ScreenEvent.MouseDragged.Pre event) {
        if (blocks(event.getScreen())) event.setCanceled(true);
    }

    @SubscribeEvent public static void scroll(ScreenEvent.MouseScrolled.Pre event) {
        if (blocks(event.getScreen())) event.setCanceled(true);
    }

    @SubscribeEvent public static void key(ScreenEvent.KeyPressed.Pre event) {
        if (event.getKeyCode() != GLFW.GLFW_KEY_ESCAPE && blocks(event.getScreen())) event.setCanceled(true);
    }

    @SubscribeEvent public static void typed(ScreenEvent.CharacterTyped.Pre event) {
        if (blocks(event.getScreen())) event.setCanceled(true);
    }
}
