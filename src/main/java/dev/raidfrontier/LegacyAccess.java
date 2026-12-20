package dev.raidfrontier;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

final class LegacyAccess {
    static final boolean PDA_ENABLED=false;
    private LegacyAccess(){}

    static boolean retired(Block block){
        var id=BuiltInRegistries.BLOCK.getKey(block);
        String path=id.getPath();
        return id.getNamespace().equals(RaidFrontier.ID)&&!path.equals("vant")&&!path.equals("veot")&&!path.equals("energy_storage")&&!path.equals("bunker_recycler");
    }

    static boolean retiredItem(Item item){
        if(item instanceof BlockItem block&&retired(block.getBlock()))return true;
        var id=BuiltInRegistries.ITEM.getKey(item);
        return id.getNamespace().equals(RaidFrontier.ID)&&(
                id.getPath().endsWith("_voltage_wire")||id.getPath().equals("repair_kit"));
    }

    static void interact(PlayerInteractEvent.RightClickBlock event){
        if(retired(event.getLevel().getBlockState(event.getPos()).getBlock())||retiredItem(event.getItemStack().getItem())){
            event.setCanceled(true);
            if(event.getEntity() instanceof ServerPlayer player)
                HudNotices.send(player,UiText.component("vant.legacy_block"));
        }
    }

    static void place(BlockEvent.EntityPlaceEvent event){
        if(event.getEntity() instanceof ServerPlayer&&retired(event.getPlacedBlock().getBlock()))event.setCanceled(true);
    }
}
