package dev.raidstormfall;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class PdaKeys {
    static final KeyMapping OPEN = new KeyMapping("key.raidstormfall.pda", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_P, "key.categories.raidstormfall");

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) { if(LegacyAccess.PDA_ENABLED)event.register(OPEN); }
}
