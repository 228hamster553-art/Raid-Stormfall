package dev.raidstormfall;

import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class AssistantAudio {
    private static final ArrayDeque<Integer> queued = new ArrayDeque<>();
    private static ClientPacketListener connection;
    private static LineSound current;
    private static int soundAge;

    static void offer(String id) {
        int number = AssistantArchive.soundNumber(id);
        if (number == 0 || PdaScreen.assistantVolume() == 0) return;
        if (current == null && queued.isEmpty()) play(number);
        else if (queued.size() < 21) queued.addLast(number);
    }

    static void preview(String id) {
        int number = AssistantArchive.soundNumber(id);
        if (number == 0) return;
        stopCurrent();
        if (PdaScreen.assistantVolume() > 0) play(number);
    }

    private static void stopCurrent() {
        if (current != null) Minecraft.getInstance().getSoundManager().stop(current);
        current = null;
    }

    static void clear() {
        queued.clear();
        stopCurrent();
        connection = Minecraft.getInstance().getConnection();
    }

    private static void play(int number) {
        current = new LineSound(number);
        soundAge = 0;
        Minecraft.getInstance().getSoundManager().play(current);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (connection != client.getConnection()) clear();
        if (client.player == null || client.isPaused()) return;
        if (PdaScreen.assistantVolume() == 0) {
            if (current != null || !queued.isEmpty()) clear();
            return;
        }
        if (current != null && ++soundAge > 2 && !client.getSoundManager().isActive(current)) current = null;
        if (current == null && !queued.isEmpty()) play(queued.removeFirst());
    }

    private static final class LineSound extends AbstractTickableSoundInstance {
        LineSound(int number) {
            super(SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(
                    RaidStormfall.ID, "assistant." + number)), SoundSource.VOICE, RandomSource.create());
            relative = true;
            attenuation = Attenuation.NONE;
            tick();
        }

        @Override public void tick() { volume = PdaScreen.assistantVolume() / 100f; }
    }
}
