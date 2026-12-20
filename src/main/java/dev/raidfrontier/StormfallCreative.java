package dev.raidfrontier;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Locale;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ItemLike;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class StormfallCreative {
    private static final String MARKER="RaidStormfallCreativeSection";
    private static final DeferredRegister<CreativeModeTab> TABS=DeferredRegister.create(Registries.CREATIVE_MODE_TAB,RaidFrontier.ID);
    public static final DeferredHolder<CreativeModeTab,CreativeModeTab> TAB=TABS.register("stormfall",()->
            CreativeModeTab.builder().title(UiText.component("creative.title")).icon(()->new ItemStack(Vant.COMPUTER.get()))
                    .displayItems(StormfallCreative::fill).build());

    private enum Section {
        VBOT(0xFF795332), PDA(0xFF755B36), BUNKER(0xFF6D6941),
        FIELD_BLOCKS(0xFF7F6047), FIELD_GEAR(0xFF867449), ADMIN(0xFF805048);
        final int color;
        Section(int color){this.color=color;}
        String key(){return name().toLowerCase(Locale.ROOT);}
    }

    private StormfallCreative(){}
    static void register(IEventBus bus){TABS.register(bus);}

    private static void fill(CreativeModeTab.ItemDisplayParameters parameters,CreativeModeTab.Output output){
        var sections=new EnumMap<Section,ArrayList<ItemStack>>(Section.class);
        for(Section section:Section.values())sections.put(section,new ArrayList<>());
        BuiltInRegistries.ITEM.keySet().stream().filter(id->id.getNamespace().equals(RaidFrontier.ID)).sorted().forEach(id->{
            var item=BuiltInRegistries.ITEM.get(id);
            if(!item.isEnabled(parameters.enabledFeatures())||LegacyAccess.retiredItem(item)||item==Vant.CREDIT.get()
                    ||!LegacyAccess.PDA_ENABLED&&item instanceof FlashDrive)return;
            sections.get(classify(item,id.getPath())).add(new ItemStack(item));
        });
        Vant.creativeDiscs(sections.get(Section.VBOT)::add);
        for(Section section:Section.values()){
            var items=sections.get(section);
            if(items.isEmpty())continue;
            for(int col=0;col<9;col++)output.accept(marker(section,col,false),CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
            for(ItemStack item:items)output.accept(item);
            int pad=(9-items.size()%9)%9;
            for(int col=0;col<pad;col++)output.accept(marker(section,col,true),CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
        }
    }

    private static Section classify(ItemLike item,String id){
        if(id.equals("veot")||id.equals("vant")||id.startsWith("vant_")||id.equals("data_drive")||id.equals("credit_chip"))return Section.VBOT;
        if(id.startsWith("zone_")||id.endsWith("_wand")||id.contains("debug")||id.startsWith("admin_"))return Section.ADMIN;
        if(item instanceof FlashDrive)return Section.PDA;
        if(item instanceof BlockItem){
            if(id.equals("terminal")||id.equals("elevator")||id.contains("crate"))return Section.FIELD_BLOCKS;
            return Section.BUNKER;
        }
        if(id.contains("cable")||id.contains("wire")||id.contains("repair")||id.contains("energy_cell")||id.equals("energy_storage"))return Section.BUNKER;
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
