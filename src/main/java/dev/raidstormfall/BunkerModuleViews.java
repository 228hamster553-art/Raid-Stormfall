package dev.raidstormfall;

import java.util.TreeSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

final class BunkerModuleViews {
    static boolean hasForm(BunkerSystems.Kind kind) {
        return kind==BunkerSystems.Kind.INTERFACE || kind==BunkerSystems.Kind.ACCESS
                || kind==BunkerSystems.Kind.ENERGY || kind==BunkerSystems.Kind.LOADOUT;
    }

    static CompoundTag snapshot(ServerPlayer player,BunkerPanel.Session session) {
        var result=new CompoundTag();
        var profile=BunkerPanel.profile(player);
        var data=BunkerSystems.get(player.server);
        var station=data.station(session.source());
        switch(session.kind()) {
            case INTERFACE -> result.put("Profiles",names(profile.getCompound("Interface").getCompound("Profiles")));
            case ACCESS -> {
                result.put("Passes",station.getList("Passes",10).copy());
                result.put("History",station.getList("History",8).copy());
            }
            case ENERGY -> {
                int charge=Terminals.charge(player.serverLevel(),session.source());
                result.putInt("Charge",charge);
                result.putInt("Capacity",Terminals.TOTAL_CHARGE);
                result.putInt("Cells",Terminals.cellCount(player.server,session.source()));
                result.putBoolean("Shedding",station.getBoolean("Shedding"));
            }
            case LOADOUT -> loadout(player,profile,result);
            default -> {}
        }
        return result;
    }

    private static void loadout(ServerPlayer player,CompoundTag profile,CompoundTag result) {
        var templates=profile.getCompound("Loadouts");
        var selected=profile.getString("Loadout");
        var kit=templates.getCompound(selected);
        result.putString("Selected",selected);
        result.put("Templates",names(templates));
        result.putInt("Limit",profile.getBoolean("LoadoutUpgrade")?12:4);
        result.putInt("WantedDrivers",kit.getInt("Drivers"));
        result.putInt("InstalledDrivers",PdaProfile.get(player).drivers(player));
        var reserve=profile.getList("ReservedLoadout",10);
        var stored=new ListTag();
        for(int i=0;i<reserve.size();i++) {
            var stack=net.minecraft.world.item.ItemStack.parseOptional(player.registryAccess(),reserve.getCompound(i));
            if(stack.isEmpty()) continue;
            var row=new CompoundTag();
            row.putString("Item",BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            row.putInt("Count",stack.getCount());
            stored.add(row);
        }
        result.put("Reserved",stored);
        var wanted=kit.getCompound("Items");
        var items=new ListTag();
        for(var id:new TreeSet<>(wanted.getAllKeys())) {
            var key=ResourceLocation.tryParse(id);
            if(key==null || !BuiltInRegistries.ITEM.containsKey(key)) continue;
            var row=new CompoundTag();
            row.putString("Item",id);
            row.putInt("Need",wanted.getInt(id));
            row.putInt("Have",BunkerProfiles.count(player,BuiltInRegistries.ITEM.get(key)));
            items.add(row);
        }
        result.put("Items",items);
    }

    private static ListTag names(CompoundTag entries) {
        var names=new ListTag();
        for(String name:new TreeSet<>(entries.getAllKeys())) names.add(StringTag.valueOf(name));
        return names;
    }

    private BunkerModuleViews() {}
}
