package dev.raidstormfall;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringUtil;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class HudNoticeClient {
    private static final long HOLD_MS = 5000;
    private static final Map<Integer, Alert> TIMERS = new LinkedHashMap<>();
    private static final ArrayList<Alert> MESSAGES = new ArrayList<>();
    private static ClientPacketListener connection;
    private static final java.util.Set<String> REPORTED = new java.util.HashSet<>();

    private record Alert(Component text, long until, long deadline) {}

    static void receive(HudNotices.Message packet) {
        resetConnection();
        long now = Util.getMillis();
        if (packet.channel() == HudNotices.NOTICE) {
            post(packet.text());
        } else if (packet.channel() == HudNotices.ASSISTANT) {
            post(packet.text(), 15_000);
            AssistantAudio.offer(AssistantArchive.id(packet.text()));
        } else if (packet.ticks() <= 0) {
            Alert old = TIMERS.remove(packet.channel());
            if (old != null && old.until > now) MESSAGES.add(new Alert(old.text, old.until, 0));
        } else {
            Alert old = TIMERS.get(packet.channel());
            String id = AssistantArchive.id(packet.text());
            if (!id.isEmpty() && (old == null || !id.equals(AssistantArchive.id(old.text)))) AssistantAudio.offer(id);
            TIMERS.put(packet.channel(), new Alert(packet.text(), old == null ? now + holdFor(packet.text()) : old.until,
                    now + packet.ticks() * 50L));
        }
    }

    public static void post(Component text) { post(text, HOLD_MS); }

    private static void post(Component text, long duration) {
        resetConnection();
        if (text.getString().isBlank()) return;
        long now = Util.getMillis();
        MESSAGES.removeIf(alert -> alert.until <= now || alert.text.equals(text));
        MESSAGES.add(new Alert(text, now + duration, 0));
    }

    private static long holdFor(Component text) {
        if (text.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tr
                && tr.getKey().startsWith("raidstormfall.ui.assistant.")) return 15_000;
        return HOLD_MS;
    }

    private static void resetConnection() {
        var current = Minecraft.getInstance().getConnection();
        if (current != connection) {
            TIMERS.clear();
            MESSAGES.clear();
            REPORTED.clear();
            AssistantAudio.clear();
            connection = current;
        }
    }

    @SubscribeEvent
    public static void systemOverlay(ClientChatReceivedEvent.System event) {
        if (!event.isOverlay()) return;
        post(event.getMessage());
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        resetConnection();
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !client.player.isAlive() || client.options.hideGui) return;
        long now = Util.getMillis();
        for (Iterator<Alert> iterator = TIMERS.values().iterator(); iterator.hasNext();) {
            Alert alert = iterator.next();
            if (alert.deadline + 1000 <= now) {
                iterator.remove();
                if (alert.until > now) MESSAGES.add(new Alert(alert.text, alert.until, 0));
            }
        }
        MESSAGES.removeIf(alert -> alert.until <= now);
        var g = event.getGuiGraphics();
        int y = g.guiHeight() - 69;
        Component craft=LockerScreen.craftNotice();
        if(client.screen==null&&!craft.getString().isBlank()) y=draw(g,new Alert(craft,now,0),y,now);
        for (Alert alert : TIMERS.values()) {
            if(y<=16)break;
            y = draw(g, alert, y, now);
        }
        for (int i = 0; i < MESSAGES.size() && y > 16; i++) {
            y = draw(g, MESSAGES.get(i), y, now);
        }
    }

    private static int draw(GuiGraphics g, Alert alert, int baseline, long now) {
        var font = Minecraft.getInstance().font;
        String id = AssistantArchive.id(alert.text);
        if (!id.isEmpty() && connection != null && Minecraft.getInstance().screen == null && REPORTED.add(id)) {
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(new AssistantArchive.Seen(id));
        }
        int center = g.guiWidth() / 2;
        String clean = StringUtil.stripColor(alert.text.getString());
        var lines = font.split(Component.literal(clean), Math.max(70, Math.min(420, g.guiWidth() - 22)));
        int top = baseline - lines.size() * 10, width = 0;
        for (var line : lines) width = Math.max(width, font.width(line));
        g.fill(center - width / 2 - 4, top - 2, center + (width + 1) / 2 + 4, baseline + 1, 0xB0000000);
        for (var line : lines) {
            g.drawString(font, line, center - font.width(line) / 2, top, id.isEmpty() ? 0xFFFFFFFF : PdaScreen.assistantAccent(), true);
            top += 10;
        }
        int next = baseline - lines.size() * 10 - 5;
        if (alert.deadline != 0) {
            long seconds = Math.max(0, (alert.deadline - now + 999) / 1000);
            String timer = UiText.text("assistant.countdown", seconds);
            int half = (font.width(timer) + 1) / 2;
            g.fill(center - half - 4, next - 11, center + half + 4, next + 1, 0xB0000000);
            g.drawCenteredString(font, timer, center, next - 9, 0xFFFFFFFF);
            next -= 15;
        }
        return next;
    }
}
