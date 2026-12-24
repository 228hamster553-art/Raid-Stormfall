package dev.raidstormfall;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class PdaSlotsScreen extends AbstractContainerScreen<PdaSlotsMenu> {
    private PdaSlotsScreen(PdaSlotsMenu menu, Inventory bag, Component title) {
        super(menu, bag, title);
        imageWidth = 188;
        imageHeight = 205;
    }

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(PdaSlotsMenu.TYPE.get(), PdaSlotsScreen::new);
    }

    @Override protected void init() {
        super.init();
        addRenderableWidget(new FieldButton(leftPos + 10, topPos + 180, 168, 17, UiText.text("return_to_pda"),
                0xFF7CBAB1, false, () -> {
                    if (minecraft.player == null) return;
                    minecraft.player.closeContainer();
                    PdaScreen.returnFromSlots();
                }));
    }

    @Override public void render(GuiGraphics g, int x, int y, float partial) {
        super.render(g, x, y, partial);
        renderTooltip(g, x, y);
    }

    @Override public void renderBackground(GuiGraphics g, int x, int y, float partial) {
        FieldUi.shade(g, width, height);
        renderBg(g, partial, x, y);
    }

    @Override protected void renderBg(GuiGraphics g, float partial, int x, int y) {
        FieldUi.terminalPanel(g, leftPos, topPos, imageWidth, imageHeight);
        for (var slot : menu.slots) {
            int sx = leftPos + slot.x, sy = topPos + slot.y;
            g.fill(sx - 1, sy - 1, sx + 17, sy + 17, 0xAD536D62);
            g.fill(sx, sy, sx + 16, sy + 16, 0xA4142424);
        }
    }

    @Override protected void renderLabels(GuiGraphics g, int mx, int my) {
        g.drawString(font, title, 10, 10, 0xFFBDE6DA, false);
        g.drawString(font, UiText.text("temporary"), 15, 31, 0xFFD4E7D8, false);
        g.drawString(font, UiText.text("permanent"), 120, 31, 0xFFD4E7D8, false);
        g.drawString(font, UiText.text("drag_a_flash_drive_into_the_matching_slot"), 10, 66, 0xFFB6C6BF, false);
        g.drawString(font, UiText.text("inventory"), 10, 86, 0xFFD4E7D8, false);
    }
}
