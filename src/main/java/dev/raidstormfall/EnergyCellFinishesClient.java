package dev.raidstormfall;

import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
final class EnergyCellFinishesClient {
    @SubscribeEvent public static void register(FMLClientSetupEvent event){
        event.enqueueWork(()->ItemProperties.register(RaidStormfall.ENERGY_CELL.get(),
                ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"cell_finish"),
                (stack,level,entity,seed)->EnergyCell.finish(stack)/(float)MachineFinishes.COUNT));
    }
}
