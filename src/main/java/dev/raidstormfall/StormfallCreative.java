package dev.raidstormfall;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.EnumMap;
import java.util.Locale;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class StormfallCreative {
    private static final String MARKER="RaidStormfallCreativeSection";
    private static final DeferredRegister<CreativeModeTab> TABS=DeferredRegister.create(Registries.CREATIVE_MODE_TAB,RaidStormfall.ID);
    public static final DeferredHolder<CreativeModeTab,CreativeModeTab> TAB=TABS.register("stormfall",()->
            CreativeModeTab.builder().title(UiText.component("creative.title")).icon(()->new ItemStack(Vant.COMPUTER.get()))
                    .displayItems(StormfallCreative::fill).build());

    private enum Section {
        TERMINALS(0xFF795332), BUNKER(0xFF6D6941), POWER(0xFF77603E), PDA(0xFF755B36),
        FIELD_BLOCKS(0xFF7F6047), FIELD_GEAR(0xFF867449), MEDICAL(0xFF6C6250), ADMIN(0xFF805048),
        DISK_BLANK(0xFF795332), DISK_LOCATIONS(0xFF69684A), DISK_UPGRADES(0xFF7E5F3C),
        DISK_FIRMWARE(0xFF70543D), DISK_CREDITS(0xFF82683A), DISK_MIXED(0xFF69594A);
        final int color;
        Section(int color){this.color=color;}
        String key(){return name().toLowerCase(Locale.ROOT);}
    }

    private StormfallCreative(){}
    static void register(IEventBus bus){TABS.register(bus);}

    private static void fill(CreativeModeTab.ItemDisplayParameters parameters,CreativeModeTab.Output output){
        var sections=new EnumMap<Section,ArrayList<ItemStack>>(Section.class);
        for(Section section:Section.values())sections.put(section,new ArrayList<>());
        BuiltInRegistries.ITEM.keySet().stream().filter(id->id.getNamespace().equals(RaidStormfall.ID)).sorted().forEach(id->{
            var item=BuiltInRegistries.ITEM.get(id);
            if(!item.isEnabled(parameters.enabledFeatures())||LegacyAccess.retiredItem(item)
                    ||item==Vant.DATA.get()||item==Vant.CREDIT.get()||!LegacyAccess.PDA_ENABLED&&item instanceof FlashDrive)return;
            sections.get(classify(item,id.getPath())).add(new ItemStack(item));
        });
        for(var entry:sections.entrySet())writeSection(output,entry.getKey(),entry.getValue());
    }

    static void fillDiscs(ListTag catalog,Function<CompoundTag,ItemStack> disk,CreativeModeTab.Output output){
        var sections=new EnumMap<Section,ArrayList<ItemStack>>(Section.class);
        sections.put(Section.DISK_BLANK,new ArrayList<>(List.of(new ItemStack(Vant.DATA.get()))));
        catalog.stream().map(CompoundTag.class::cast)
                .sorted(Comparator.comparing(row->row.getString("Name"),String.CASE_INSENSITIVE_ORDER))
                .forEach(row->sections.computeIfAbsent(discSection(row),ignored->new ArrayList<>()).add(disk.apply(row)));
        for(var entry:sections.entrySet())writeSection(output,entry.getKey(),entry.getValue());
    }

    private static Section discSection(CompoundTag row){
        boolean locations=!row.getString("Location").isEmpty()||!row.getCompound("Groups").isEmpty();
        boolean upgrades=!row.getList("Products",Tag.TAG_STRING).isEmpty();
        boolean firmware=!row.getList("Firmware",Tag.TAG_STRING).isEmpty();
        boolean credits=row.getBoolean("Credit");
        int types=(locations?1:0)+(upgrades?1:0)+(firmware?1:0)+(credits?1:0);
        if(types!=1)return Section.DISK_MIXED;
        if(locations)return Section.DISK_LOCATIONS;
        if(upgrades)return Section.DISK_UPGRADES;
        return firmware?Section.DISK_FIRMWARE:Section.DISK_CREDITS;
    }

    private static void writeSection(CreativeModeTab.Output output,Section section,List<ItemStack> items){
        if(items.isEmpty())return;
        for(int col=0;col<9;col++)output.accept(marker(section,col,false),CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
        for(ItemStack item:items)output.accept(item);
        int pad=(9-items.size()%9)%9;
        for(int col=0;col<pad;col++)output.accept(marker(section,col,true),CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
    }

    private static Section classify(Item item,String id){
        if(id.equals("vant")||id.equals("veot"))return Section.TERMINALS;
        if(id.startsWith("zone_")||id.endsWith("_wand")||id.contains("debug")||id.startsWith("admin_"))return Section.ADMIN;
        if(item instanceof FlashDrive)return Section.PDA;
        if(id.equals("energy_storage")||id.equals("energy_cell")||id.contains("cable")||id.contains("wire"))return Section.POWER;
        if(id.startsWith("antidote_")||id.endsWith("inhibitor"))return Section.MEDICAL;
        if(item instanceof BlockItem){
            if(id.equals("terminal")||id.equals("elevator")||id.contains("crate"))return Section.FIELD_BLOCKS;
            return Section.BUNKER;
        }
        return Section.FIELD_GEAR;
    }

    private static ItemStack marker(Section section,int column,boolean padding){
        var item=new ItemStack(Items.PAPER);
        var tag=new CompoundTag();
        tag.putInt("Section",section.ordinal());
        tag.putInt("Column",column);
        tag.putBoolean("Padding",padding);
        var data=new CompoundTag();
        data.put(MARKER,tag);
        item.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
        item.set(DataComponents.HIDE_TOOLTIP,net.minecraft.util.Unit.INSTANCE);
        return item;
    }

    private static CompoundTag marker(ItemStack stack){
        if(!stack.is(Items.PAPER))return new CompoundTag();
        return stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound(MARKER);
    }

    public static boolean decorative(ItemStack stack){return !marker(stack).isEmpty();}
    public static boolean header(ItemStack stack){
        var data=marker(stack);
        return !data.isEmpty()&&!data.getBoolean("Padding")&&data.getInt("Column")==0;
    }
    private static Section section(ItemStack stack){return Section.values()[Math.clamp(marker(stack).getInt("Section"),0,Section.values().length-1)];}
    public static int color(ItemStack stack){return section(stack).color;}
    public static Component label(ItemStack stack){return UiText.component("creative."+section(stack).key());}
}
