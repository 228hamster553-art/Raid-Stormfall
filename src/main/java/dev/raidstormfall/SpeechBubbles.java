package dev.raidstormfall;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.util.TriState;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class SpeechBubbles {
    private static final Map<Integer, NavigableMap<Integer, Bubble>> BUBBLES = new HashMap<>();
    private static ClientLevel level;

    private static final class Bubble {
        final List<FormattedCharSequence> lines;
        final boolean whisper;
        final long until;
        final int range;
        Vec3 anchor;
        float slide;

        Bubble(List<FormattedCharSequence> lines, boolean whisper, long until, int range, Vec3 anchor) {
            this.lines = lines;
            this.whisper = whisper;
            this.until = until;
            this.range = range;
            this.anchor = anchor;
        }

        int height(int stride) { return lines.size() * stride + 3; }
    }

    static void receive(LocalChat.Bubble packet) {
        Minecraft client = Minecraft.getInstance();
        updateLevel(client);
        if (packet.ticks() <= 0) {
            var stack = BUBBLES.get(packet.entity());
            if (stack != null) {
                stack.remove(packet.id());
                if (stack.isEmpty()) BUBBLES.remove(packet.entity());
            }
        } else if (packet.text().isEmpty()) {
            var stack = BUBBLES.get(packet.entity());
            if (stack != null && stack.containsKey(packet.id())) stack.get(packet.id()).anchor = packet.anchor();
        } else if (level != null) {
            var text = Component.literal(packet.whisper() ? "«" + packet.text() + "»" : packet.text());
            if (packet.whisper()) text.withStyle(ChatFormatting.ITALIC);
            var stack = BUBBLES.computeIfAbsent(packet.entity(), ignored -> new TreeMap<>());
            var bubble = new Bubble(client.font.split(text, 148), packet.whisper(), Util.getMillis() + packet.ticks() * 50L,
                    LocalChat.range(packet.text(), packet.whisper()), packet.anchor());
            if (stack.isEmpty() || packet.id() > stack.lastKey()) {
                int shift = bubble.height(client.font.lineHeight + 1);
                stack.values().forEach(old -> old.slide += shift);
            }
            stack.put(packet.id(), bubble);
        }
    }

    private static void updateLevel(Minecraft client) {
        if (level == client.level) return;
        BUBBLES.clear();
        level = client.level;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        updateLevel(Minecraft.getInstance());
        long now = Util.getMillis();
        BUBBLES.values().removeIf(stack -> {
            stack.values().removeIf(bubble -> bubble.until <= now);
            stack.values().forEach(bubble -> bubble.slide *= .58F);
            return stack.isEmpty();
        });
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void nameplate(RenderNameTagEvent event) {
        if (event.getEntity() instanceof Player) event.setCanRender(TriState.FALSE);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || BUBBLES.isEmpty()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.options.hideGui || client.player == null || level == null || level != client.level
                || client.options.chatVisibility().get() != ChatVisiblity.FULL) return;

        PoseStack pose = new PoseStack();
        pose.mulPose(event.getModelViewMatrix());
        var buffers = client.renderBuffers().bufferSource();
        Vec3 camera = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        long now = Util.getMillis();
        Font font = client.font;
        int stride = font.lineHeight + 1;
        for (var entry : BUBBLES.entrySet()) {
            if (entry.getKey() == client.player.getId() && client.options.getCameraType().isFirstPerson()) continue;
            var entity = level.getEntity(entry.getKey());
            if (entity instanceof Player speaker && speaker.isInvisibleTo(client.player)) continue;
            var stack = entry.getValue();
            Vec3 anchor = entity instanceof Player speaker
                    ? speaker.getPosition(partial).add(0, speaker.getBbHeight() + .42, 0)
                    : stack.lastEntry().getValue().anchor;
            Vec3 offset = anchor.subtract(camera);
            if (offset.dot(new Vec3(event.getCamera().getLookVector())) <= 0) continue;
            pose.pushPose();
            pose.translate(offset.x, offset.y, offset.z);
            pose.mulPose(event.getCamera().rotation());
            float scale = .024F * (float) Math.clamp(offset.length() / 36, 1, 3.5);
            pose.scale(scale, -scale, scale);
            var matrix = pose.last().pose();
            int y = 0;
            for (Bubble bubble : stack.descendingMap().values()) {
                if (now >= bubble.until || entity instanceof Player speaker
                        && speaker.distanceToSqr(client.player) > bubble.range * bubble.range) continue;
                y -= bubble.height(stride);
                float fade = Math.clamp((bubble.until - now) / 1800F, 0F, 1F);
                int alpha = Math.round(fade * 255);
                if (alpha < 8) continue;
                int color = alpha << 24 | (bubble.whisper ? 0xE2D9CA : 0xF5EFE1);
                int background = Math.round(fade * 105) << 24 | 0x181818;
                float lineY = y + bubble.slide;
                for (var line : bubble.lines) {
                    font.drawInBatch(line, -font.width(line) / 2F, lineY, color, false, matrix, buffers,
                            Font.DisplayMode.SEE_THROUGH, background, 0xF000F0);
                    lineY += stride;
                }
            }
            pose.popPose();
        }
        buffers.endBatch();
    }
}
