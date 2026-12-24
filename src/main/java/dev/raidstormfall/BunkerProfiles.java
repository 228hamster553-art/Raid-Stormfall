package dev.raidstormfall;

import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

final class BunkerProfiles {
    private static final String[] TABS={"raid","orders","heater","shop"};
    static final int UPGRADE_COST=2500;

    static String style(ServerPlayer player,String cmd,String args) {
        var row=BunkerPanel.profile(player);
        var settings=row.getCompound("Interface");
        var current=settings.getCompound("Current");
        switch(cmd) {
            case "color" -> {
                if(!args.matches("#?[0-9a-fA-F]{6}")) throw new IllegalArgumentException();
                current.putInt("color",Integer.parseInt(args.replace("#",""),16));
            }
            case "contrast", "text", "buttons" -> {
                int value=Integer.parseInt(args);
                current.putInt(cmd,cmd.equals("contrast")?Math.clamp(value,0,100):Math.clamp(value,75,125));
            }
            case "compact","sound","popup","energy" -> {
                if(!Set.of("on","off").contains(args)) throw new IllegalArgumentException();
                current.putBoolean(cmd,args.equals("on"));
            }
            case "rename_button" -> {
                var fields=args.split(" ",2);
                if(fields.length!=2||!TerminalAppearance.keys().contains(fields[0])||fields[1].isBlank()||fields[1].length()>30)
                    throw new IllegalArgumentException();
                var labels=current.getCompound("Labels");
                labels.putString(fields[0],fields[1]);
                current.put("Labels",labels);
            }
            case "reset_button" -> {
                if(!TerminalAppearance.keys().contains(args))throw new IllegalArgumentException();
                var labels=current.getCompound("Labels");
                labels.remove(args);
                current.put("Labels",labels);
            }
            case "dimming" -> current.putInt(cmd,Math.clamp(Integer.parseInt(args),0,100));
            case "tone","frame","align" -> {
                var options=switch(cmd){
                    case "tone"->Set.of("slate","forest","bronze","neutral");
                    case "frame"->Set.of("corners","line","outline");
                    default->Set.of("left","center");
                };
                if(!options.contains(args))throw new IllegalArgumentException();
                current.putString(cmd,args);
            }
            case "order","hide" -> {
                var values=args.isBlank()?List.<String>of():Arrays.stream(args.split(",")).map(String::strip).distinct().toList();
                if(!List.of(TABS).containsAll(values)) throw new IllegalArgumentException();
                current.putString(cmd,String.join(",",values));
            }
            case "profile" -> {
                var parts=args.split(" ",2);
                var profiles=settings.getCompound("Profiles");
                if(parts[0].equals("list")) return String.join(", ",new TreeSet<>(profiles.getAllKeys()));
                if(parts.length!=2||!name(parts[1])) throw new IllegalArgumentException();
                switch(parts[0]) {
                    case "save" -> {
                        if(profiles.size()>=12&&!profiles.contains(parts[1])) throw new IllegalArgumentException();
                        profiles.put(parts[1],current.copy());
                    }
                    case "load" -> {
                        if(!profiles.contains(parts[1])) throw new IllegalArgumentException();
                        current=profiles.getCompound(parts[1]).copy();
                    }
                    case "delete" -> profiles.remove(parts[1]);
                    default -> throw new IllegalArgumentException();
                }
                settings.put("Profiles",profiles);
            }
            case "show" -> { }
            default -> throw new IllegalArgumentException();
        }
        settings.put("Current",current);
        row.put("Interface",settings);
        PdaProfile.get(player).setDirty();
        sync(player);
        return "Interface  ·  "+current+"\nTabs: raid, orders, heater, shop";
    }

    static void sync(ServerPlayer player) {
        var tag=new CompoundTag();
        tag.put("Style",BunkerPanel.profile(player).getCompound("Interface").getCompound("Current").copy());
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,new BunkerPanel.View(tag));
    }

    static void energyNotice(ServerPlayer player,int charge) {
        var style=BunkerPanel.profile(player).getCompound("Interface").getCompound("Current");
        if(style.contains("energy")&&!style.getBoolean("energy")) return;
        if(!style.contains("popup")||style.getBoolean("popup")) HudNotices.send(player,UiText.component("module.energy_warning",charge));
        if(!style.contains("sound")||style.getBoolean("sound")) {
            var sound=net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BASS.value();
            player.playNotifySound(sound,net.minecraft.sounds.SoundSource.PLAYERS,0.75f,0.85f);
        }
    }

    static boolean upgrade(ServerPlayer player) {
        var profile=BunkerPanel.profile(player);
        if (profile.getBoolean("LoadoutUpgrade") || !BunkerEconomy.debit(player,UPGRADE_COST)) return false;
        profile.putBoolean("LoadoutUpgrade",true);
        PdaProfile.get(player).setDirty();
        return true;
    }

    static String loadout(ServerPlayer player,String cmd,String args) {
        var profile=BunkerPanel.profile(player);
        var setups=profile.getCompound("Loadouts");
        var name=profile.getString("Loadout");
        var kit=setups.getCompound(name);
        var items=kit.getCompound("Items");
        switch(cmd) {
            case "list" -> { return String.join(", ",new TreeSet<>(setups.getAllKeys())); }
            case "new" -> {
                if (!name(args)||setups.contains(args)||setups.size()>=(profile.getBoolean("LoadoutUpgrade")?12:4)) throw new IllegalArgumentException();
                name=args;
                kit=new CompoundTag();
                items=new CompoundTag();
                profile.putString("Loadout",name);
            }
            case "select" -> {
                if(!setups.contains(args)) throw new IllegalArgumentException();
                profile.putString("Loadout",args);
                PdaProfile.get(player).setDirty();
                return checklist(player,true);
            }
            case "delete" -> {
                setups.remove(args);
                if (name.equals(args)) profile.remove("Loadout");
                profile.put("Loadouts",setups);
                PdaProfile.get(player).setDirty();
                return String.join(", ",new TreeSet<>(setups.getAllKeys()));
            }
            case "reserve" -> { return reserve(player,profile,args); }
            case "claim" -> { return claim(player,profile); }
            case "check" -> { return checklist(player,true); }
            case "add" -> {
                if(name.isEmpty() || items.size()>=20) throw new IllegalArgumentException();
                var fields=args.split("\\s+");
                var stack=hotbar(player,fields[0]);
                if(stack.isEmpty()) throw new IllegalArgumentException();
                String key=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                items.putInt(key,fields.length==2?Math.clamp(Integer.parseInt(fields[1]),1,2304):stack.getCount());
            }
            case "remove" -> {
                if(name.isEmpty()) throw new IllegalArgumentException();
                items.remove(args);
            }
            case "driver" -> {
                if(name.isEmpty()) throw new IllegalArgumentException();
                var driver=Arrays.stream(FlashDrive.Driver.values()).filter(d->d.id.equalsIgnoreCase(args)).findFirst().orElse(null);
                if (driver==null) return Arrays.stream(FlashDrive.Driver.values()).map(d->d.id).sorted()
                        .collect(java.util.stream.Collectors.joining(", "));
                kit.putInt("Drivers",kit.getInt("Drivers")^driver.bit());
            }
            default -> throw new IllegalArgumentException();
        }
        kit.put("Items",items);
        setups.put(name,kit);
        profile.put("Loadouts",setups);
        PdaProfile.get(player).setDirty();
        return checklist(player,true);
    }

    private static boolean name(String value) { return !value.isBlank() && value.length()<=30; }

    private static ItemStack hotbar(ServerPlayer player,String arg) {
        int slot=Integer.parseInt(arg)-1;
        if(slot<0||slot>=9) throw new IllegalArgumentException();
        return player.getInventory().getItem(slot);
    }

    private static String reserve(ServerPlayer player,CompoundTag profile,String args) {
        var storage=profile.getList("ReservedLoadout",10);
        if(storage.size()>=18) return UiText.component("module.reserved_full").getString();
        var fields=args.split("\\s+");
        var stack=hotbar(player,fields[0]);
        if(stack.isEmpty()) throw new IllegalArgumentException();
        int count=fields.length==2?Math.clamp(Integer.parseInt(fields[1]),1,stack.getCount()):stack.getCount();
        storage.add(stack.copyWithCount(count).save(player.registryAccess()));
        profile.put("ReservedLoadout",storage);
        stack.shrink(count);
        player.getInventory().setChanged();
        PdaProfile.get(player).setDirty();
        return checklist(player,true);
    }

    private static String claim(ServerPlayer player,CompoundTag profile) {
        var storage=profile.getList("ReservedLoadout",10);
        var remaining=new ListTag();
        for(int i=0;i<storage.size();i++) {
            var stack=ItemStack.parseOptional(player.registryAccess(),storage.getCompound(i));
            if(stack.isEmpty()) continue;
            player.getInventory().add(stack);
            if(!stack.isEmpty()) remaining.add(stack.save(player.registryAccess()));
        }
        profile.put("ReservedLoadout",remaining);
        PdaProfile.get(player).setDirty();
        return checklist(player,true);
    }

    static int count(ServerPlayer player,net.minecraft.world.item.Item item) {
        int have=0;
        for(int i=0;i<player.getInventory().getContainerSize();i++) {
            var stack=player.getInventory().getItem(i);
            if(stack.is(item)) have+=stack.getCount();
        }
        return have;
    }

    static String checklist(ServerPlayer player,boolean detailed) {
        var profile=BunkerPanel.profile(player);
        String name=profile.getString("Loadout");
        var setups=profile.getCompound("Loadouts");
        if(name.isEmpty()||!setups.contains(name)) return "";
        var kit=setups.getCompound(name);
        var items=kit.getCompound("Items");
        var rows=new StringJoiner(detailed?"\n":", ");
        if(detailed) rows.add(name);
        for(String key:new TreeSet<>(items.getAllKeys())){
            var id=ResourceLocation.tryParse(key);
            if(id==null||!BuiltInRegistries.ITEM.containsKey(id)) continue;
            var item=BuiltInRegistries.ITEM.get(id);
            int have=count(player,item);
            int need=items.getInt(key);
            if(detailed||have<need) rows.add(item.getDescription().getString()+" "+have+"/"+need);
        }
        int flags=PdaProfile.get(player).drivers(player);
        for(var driver:FlashDrive.Driver.values()) if((kit.getInt("Drivers")&driver.bit())!=0) {
            boolean installed=(flags&driver.bit())!=0;
            if(detailed||!installed) rows.add(driver.id+(installed?" ✓":" ×"));
        }
        if(detailed) rows.add(UiText.component("module.reserved",profile.getList("ReservedLoadout",10).size()).getString());
        return rows.toString();
    }
}
