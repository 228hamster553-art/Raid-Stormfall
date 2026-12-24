package dev.raidstormfall;

import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class EnergyCaseScreen extends AbstractContainerScreen<EnergyCaseMenu> {
    private static final int INK = 0xFF111111, WASH = 0xFF292929, STEEL = 0xFF8A8A8A, WHITE = 0xFFF0F0F0;
    private static final int RAIL_X = 103, RAIL_TOP = 45, RAIL_BOTTOM = 146;
    private double travel;
    private float visual;
    private int stage, animationTick, detent;
    private boolean dragging;

    private EnergyCaseScreen(EnergyCaseMenu menu, Inventory bag, Component title) {
        super(menu, bag, title);
        imageWidth = 234;
        imageHeight = 190;
    }

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) { event.register(EnergyCaseMenu.TYPE.get(), EnergyCaseScreen::new); }

    @SubscribeEvent
    public static void properties(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent event) {
        event.enqueueWork(() -> net.minecraft.client.renderer.item.ItemProperties.register(RaidStormfall.ENERGY_CASE.get(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "opened"),
                (stack, level, entity, seed) -> EnergyCase.opened(stack) ? 1F : 0F));
    }

    @Override protected void containerTick() {
        super.containerTick();
        animationTick++;
        int state = menu.stage.get();
        if (state != stage) {
            dragging = false;
            travel = 0;
            stage = state;
        }
        int nextDetent = menu.progress.get() / 250;
        if (dragging && nextDetent > detent && nextDetent < 4) {
            minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                    net.minecraft.sounds.SoundEvents.LEVER_CLICK, 0.72F + nextDetent * 0.12F, 0.25F));
        }
        detent = nextDetent;
        sendTravel();
    }

    private void sendTravel() {
        int whole = (int) travel;
        if (whole <= 0 || stage == EnergyCaseMenu.OPEN) return;
        travel -= whole;
        PacketDistributor.sendToServer(new EnergyCaseMenu.Pull(menu.containerId, whole));
    }

    private int handleY() {
        return topPos + RAIL_BOTTOM - Math.round((RAIL_BOTTOM - RAIL_TOP) * visual / EnergyCaseMenu.TOP);
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && stage != EnergyCaseMenu.OPEN && Math.abs(x - leftPos - RAIL_X) <= 31 && Math.abs(y - handleY()) <= 11) {
            dragging = true;
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (!dragging || button != 0) return super.mouseDragged(x, y, button, dx, dy);
        if (dy < 0) travel = Math.min(EnergyCaseMenu.MAX_PULL_PER_TICK, travel - dy * 15);
        return true;
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        if (button != 0 || !dragging) return super.mouseReleased(x, y, button);
        sendTravel();
        dragging = false;
        travel = 0;
        return true;
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        g.fill(0, 0, width, height, 0xB9000000);
        renderBg(g, partial, mx, my);
    }

    @Override protected void renderBg(GuiGraphics g, float partial, int mx, int my) {
        int x = leftPos, y = topPos;
        g.fill(x, y, x + imageWidth, y + imageHeight, 0xF0181818);
        g.renderOutline(x, y, imageWidth, imageHeight, STEEL);
        g.fill(x + 9, y + 25, x + imageWidth - 9, y + 27, WHITE);
        g.fill(x + 21, y + 33, x + 210, y + 162, WASH);
        g.renderOutline(x + 21, y + 33, 189, 129, STEEL);
        for (int sx : new int[] {27, 205}) {
            for (int sy : new int[] {39, 155}) {
                g.fill(x + sx - 2, y + sy - 2, x + sx + 3, y + sy + 3, 0xFFB5B5B5);
                g.fill(x + sx - 1, y + sy, x + sx + 2, y + sy + 1, INK);
            }
        }

        float target = menu.progress.get();
        visual += (target - visual) * (dragging ? 0.56F : 0.27F);
        int handleY = handleY();
        int handleX = x + RAIL_X;
        int railTop = y + RAIL_TOP, railBottom = y + RAIL_BOTTOM;
        g.fill(handleX - 9, railTop - 2, handleX + 10, railBottom + 3, 0xFF575757);
        g.fill(handleX - 6, railTop, handleX + 7, railBottom + 1, INK);
        int gaugeX = x + 63;
        g.fill(gaugeX - 6, railTop, gaugeX - 3, railBottom + 1, STEEL);
        g.fill(gaugeX - 6, handleY, gaugeX - 3, railBottom + 1, WHITE);
        for (int i = 0; i <= 10; i++) {
            int mark = railTop + i * (railBottom - railTop) / 10;
            g.fill(gaugeX, mark, gaugeX + (i % 5 == 0 ? 9 : 5), mark + 1, i % 5 == 0 ? WHITE : STEEL);
        }
        g.fill(gaugeX + 14, railTop + 4, gaugeX + 17, railTop + 6, STEEL);
        g.fill(gaugeX + 13, railTop + 2, gaugeX + 18, railTop + 4, STEEL);
        g.fill(gaugeX + 15, railTop, gaugeX + 16, railTop + 9, STEEL);

        int pivotX = x + 167, pivotY = y + 111;
        g.fill(pivotX - 14, pivotY - 10, pivotX + 15, pivotY + 12, INK);
        g.renderOutline(pivotX - 14, pivotY - 10, 29, 22, 0xFFB0B0B0);
        var pose = g.pose();
        pose.pushPose();
        pose.translate(pivotX, pivotY, 0);
        pose.mulPose(Axis.ZP.rotation((float)Math.atan2(handleY - pivotY, handleX - pivotX)));
        int length = (int) Math.hypot(handleX - pivotX, handleY - pivotY);
        g.fill(0, -4, length, 5, 0xFF5E5E5E);
        g.fill(0, -4, length, -2, WHITE);
        g.fill(0, 3, length, 5, INK);
        pose.popPose();
        g.fill(pivotX - 5, pivotY - 5, pivotX + 6, pivotY + 6, STEEL);
        g.fill(pivotX - 2, pivotY - 2, pivotX + 3, pivotY + 3, INK);
        boolean hovered = Math.abs(mx - handleX) <= 31 && Math.abs(my - handleY) <= 11;
        g.fill(handleX - 30, handleY - 7, handleX + 31, handleY + 8, INK);
        g.fill(handleX - 29, handleY - 6, handleX + 30, handleY - 2, dragging || hovered ? WHITE : STEEL);
        g.fill(handleX - 27, handleY - 2, handleX + 27, handleY + 4, 0xFF494949);
        for (int i = -24; i <= 24; i += 6) g.fill(handleX + i, handleY - 2, handleX + i + 2, handleY + 4, 0xFF777777);

        if (stage == EnergyCaseMenu.OPEN || stage == EnergyCaseMenu.RETRY && animationTick / 4 % 2 == 0) {
            g.fill(x + 190, y + 45, x + 200, y + 50, WHITE);
        } else g.fill(x + 190, y + 45, x + 200, y + 50, STEEL);
    }

    @Override protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 12, 11, WHITE, false);
        String key = switch (stage) {
            case EnergyCaseMenu.OPEN -> "case.released";
            case EnergyCaseMenu.RETRY -> "case.retry";
            default -> "case.pull";
        };
        g.drawCenteredString(font, UiText.text(key), imageWidth / 2, 172, WHITE);
    }
}
