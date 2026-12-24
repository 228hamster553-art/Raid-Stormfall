package dev.raidstormfall;

import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class CraftQueuePanel {
    private static final int TEXT = 0xFF404040;
    private static final int MUTED = 0xFF555555;
    private static final int ROW_HEIGHT = 24;
    private static Screen owner, closingClick;
    private static CraftQueue.View view;
    private static int offset, refresh;
    private static UUID pending;
    private static Layout layout;

    private record Layout(int left, int top, int width, int height, int rows) {
        static Layout of(Screen screen, int size) {
            int width = Math.min(310, screen.width - 16);
            int rows = Math.min(Math.max(1, (screen.height - 70) / ROW_HEIGHT), Math.min(8, Math.max(2, size)));
            int height = 60 + rows * ROW_HEIGHT;
            return new Layout((screen.width - width) / 2, (screen.height - height) / 2, width, height, rows);
        }
        int rowY(int row) { return top + 34 + row * ROW_HEIGHT; }
        int cancelX() { return left + width - 63; }
        int closeX() { return left + width - 48; }
    }

    @SubscribeEvent public static void button(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof InventoryScreen || event.getScreen() instanceof CraftingScreen)) return;
        var screen = (AbstractContainerScreen<?>) event.getScreen();
        int x = Math.max(2, screen.getGuiLeft() + 5);
        int y = Math.max(0, screen.getGuiTop() - 19);
        event.addListener(Button.builder(UiText.component("craft.panel"),button->open(screen)).bounds(x,y,117,16).build());
    }

    private static void open(Screen screen) {
        owner = screen;
        view = null;
        layout = null;
        pending = null;
        offset = 0;
        request("");
    }

    private static void close() {
        owner = null;
        view = null;
        pending = null;
        layout = null;
    }

    private static void request(String id) {
        if (Minecraft.getInstance().getConnection() == null) return;
        PacketDistributor.sendToServer(new CraftQueue.Manage(id));
        refresh = 12;
    }

    static void receive(CraftQueue.View update) {
        if (owner == null || Minecraft.getInstance().screen != owner) return;
        view = update;
        pending = null;
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (owner == null) return;
        if (client.screen != owner || client.getConnection() == null || client.player == null || !client.player.isAlive()) {
            close();
            return;
        }
        if (--refresh <= 0) request("");
    }

    @SubscribeEvent public static void render(ScreenEvent.Render.Post event) {
        if (owner == null || event.getScreen() != owner) return;
        var g = event.getGuiGraphics();
        var font = Minecraft.getInstance().font;
        int count = view == null ? 0 : view.entries().size();
        layout = Layout.of(owner, count);
        offset = Math.clamp(offset, 0, Math.max(0, count - layout.rows));
        int x = layout.left, y = layout.top, w = layout.width, h = layout.height;
        g.pose().pushPose();
        g.pose().translate(0, 0, 450);
        try {
            g.fill(0, 0, owner.width, owner.height, 0x66000000);
            g.fill(x,y,x+w,y+h,0xFF171717);
            g.fill(x+1,y+1,x+w-1,y+h-1,0xFFC6C6C6);
            g.fill(x+2,y+2,x+w-2,y+4,0xFFFFFFFF);
            g.fill(x+2,y+2,x+4,y+h-2,0xFFFFFFFF);
            g.fill(x+w-4,y+4,x+w-2,y+h-2,0xFF555555);
            g.fill(x+4,y+h-4,x+w-2,y+h-2,0xFF555555);
            g.drawString(font, UiText.text("craft.panel_count", count, CraftQueue.CAPACITY), x + 10, y + 10, TEXT, false);
            button(g, layout.closeX(), y + 5, 39, UiText.text("craft.panel_close"),
                    event.getMouseX(), event.getMouseY(), true);
            if (count == 0) {
                String key = view == null ? "craft.panel_loading" : "craft.panel_empty";
                g.drawCenteredString(font, UiText.text(key), x + w / 2, y + h / 2 - 4, MUTED);
            } else {
                int visible = Math.min(layout.rows, count - offset);
                for (int row = 0; row < visible; row++) {
                    int index = row + offset;
                    var entry = view.entries().get(index);
                    int ry = layout.rowY(row);
                    g.fill(x+8,ry,x+w-8,ry+22,index==0?0xFFD8D8D8:0xFFB7B7B7);
                    g.fill(x+10,ry+2,x+28,ry+20,0xFF373737);
                    g.fill(x+11,ry+3,x+27,ry+19,0xFF8B8B8);
                    g.fill(x+11,ry+19,x+28,ry+20,0xFFFFFFFF);
                    var item = BuiltInRegistries.ITEM.get(entry.item());
                    g.renderItem(new ItemStack(item), x + 11, ry + 3);
                    String label = entry.name().isEmpty() ? new ItemStack(item).getHoverName().getString() : entry.name();
                    String name = entry.count() + "× " + label;
                    g.drawString(font, font.plainSubstrByWidth(name, w - 104), x + 31, ry + 2, TEXT, false);
                    String mode = UiText.text("craft.panel_mode_" + entry.mode());
                    String state = UiText.text(index != 0 ? "craft.panel_waiting" : view.paused()
                            ? "craft.panel_paused" : "craft.panel_active", (entry.remaining() + 19) / 20);
                    g.drawString(font, font.plainSubstrByWidth(mode + " · " + state, w - 104),
                            x + 31, ry + 12, MUTED, false);
                    button(g, layout.cancelX(), ry + 3, 51, UiText.text("craft.panel_cancel"),
                            event.getMouseX(), event.getMouseY(), pending == null);
                }
            }
            if (count > layout.rows) {
                g.drawCenteredString(font, (offset + 1) + "–" + Math.min(count, offset + layout.rows) + " / " + count,
                        x + w / 2, y + h - 15, MUTED);
            } else if (count != 0) {
                g.drawCenteredString(font, UiText.text("craft.panel_refund"), x + w / 2, y + h - 15, MUTED);
            }
        } finally {
            g.pose().popPose();
        }
    }

    private static void button(GuiGraphics g, int x, int y, int width, String text, int mx, int my, boolean enabled) {
        var button = Button.builder(Component.literal(text),ignored->{}).bounds(x,y,width,16).build();
        button.active = enabled;
        button.render(g, mx, my, 0);
    }

    private static boolean contains(double x, double y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }

    @SubscribeEvent public static void mouse(ScreenEvent.MouseButtonPressed.Pre event) {
        if (owner == null || event.getScreen() != owner) return;
        event.setCanceled(true);
        if (layout == null || event.getButton() != 0) return;
        double x = event.getMouseX(), y = event.getMouseY();
        if (contains(x, y, layout.closeX(), layout.top + 5, 39, 16)) {
            closingClick=owner;
            close();
            return;
        }
        if (view == null || pending != null) return;
        for (int row = 0; row < Math.min(layout.rows, view.entries().size() - offset); row++) {
            if (contains(x, y, layout.cancelX(), layout.rowY(row) + 3, 51, 16)) {
                pending = view.entries().get(row + offset).id();
                request(pending.toString());
                return;
            }
        }
    }

    @SubscribeEvent public static void release(ScreenEvent.MouseButtonReleased.Pre event) {
        if (owner != null && event.getScreen() == owner) event.setCanceled(true);
        if (closingClick!=null) {
            if (closingClick==event.getScreen()) event.setCanceled(true);
            closingClick=null;
        }
    }

    @SubscribeEvent public static void drag(ScreenEvent.MouseDragged.Pre event) {
        if (owner != null && event.getScreen() == owner) event.setCanceled(true);
    }

    @SubscribeEvent public static void scroll(ScreenEvent.MouseScrolled.Pre event) {
        if (owner == null || event.getScreen() != owner) return;
        event.setCanceled(true);
        if (view != null && layout != null)
            offset = Math.clamp(offset - (int) Math.signum(event.getScrollDeltaY()), 0, Math.max(0, view.entries().size() - layout.rows));
    }

    @SubscribeEvent public static void key(ScreenEvent.KeyPressed.Pre event) {
        if (owner == null || event.getScreen() != owner) return;
        event.setCanceled(true);
        int key = event.getKeyCode();
        if (key == GLFW.GLFW_KEY_ESCAPE) close();
        else if (key == GLFW.GLFW_KEY_UP) offset = Math.max(0, offset - 1);
        else if (key == GLFW.GLFW_KEY_DOWN && view != null && layout != null)
            offset = Math.min(Math.max(0, view.entries().size() - layout.rows), offset + 1);
    }

    @SubscribeEvent public static void typed(ScreenEvent.CharacterTyped.Pre event) {
        if (owner != null && event.getScreen() == owner) event.setCanceled(true);
    }
}
