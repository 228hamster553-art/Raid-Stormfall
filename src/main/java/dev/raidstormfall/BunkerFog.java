package dev.raidstormfall;

import net.minecraft.client.Minecraft;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class BunkerFog {
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void renderFog(ViewportEvent.RenderFog event) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || !client.level.dimension().equals(Bunkers.KEY) || event.getType() != FogType.NONE) return;
        if (event.getCamera().getEntity() instanceof LivingEntity observer
                && (observer.hasEffect(MobEffects.BLINDNESS) || observer.hasEffect(MobEffects.DARKNESS))) return;
        float distance = client.options.getEffectiveRenderDistance() * 32.0F;
        event.setNearPlaneDistance(distance);
        event.setFarPlaneDistance(distance + 32.0F);
        event.setCanceled(true);
    }
}
