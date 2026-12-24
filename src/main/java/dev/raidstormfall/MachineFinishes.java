package dev.raidstormfall;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

final class MachineFinishes {
    static final int COUNT=16;
    static final IntegerProperty SKIN=IntegerProperty.create("skin",0,COUNT-1);
    private static final List<String> VBOT=List.of("06-night","07-lab","09-polar","01-maintenance","02-expedition","03-emergency","04-rescue","05-hazmat","08-foundry","10-salvage","dye_magenta","dye_lime","dye_pink","dye_gray","dye_light_gray","dye_blue");

    enum Palette {
        VBOT(DyeColor.BLACK,DyeColor.PURPLE,DyeColor.WHITE,DyeColor.CYAN,DyeColor.GREEN,DyeColor.RED,DyeColor.ORANGE,DyeColor.YELLOW,DyeColor.BROWN,DyeColor.LIGHT_BLUE,DyeColor.MAGENTA,DyeColor.LIME,DyeColor.PINK,DyeColor.GRAY,DyeColor.LIGHT_GRAY,DyeColor.BLUE),
        RECYCLER(DyeColor.LIGHT_GRAY,DyeColor.GRAY,DyeColor.WHITE,DyeColor.BROWN,DyeColor.GREEN,DyeColor.BLUE,DyeColor.RED,DyeColor.YELLOW,DyeColor.CYAN,DyeColor.PURPLE,DyeColor.ORANGE,DyeColor.MAGENTA,DyeColor.LIGHT_BLUE,DyeColor.LIME,DyeColor.PINK,DyeColor.BLACK),
        VEOT(DyeColor.BLACK,DyeColor.CYAN,DyeColor.ORANGE,DyeColor.RED,DyeColor.PINK,DyeColor.BROWN,DyeColor.GRAY,DyeColor.WHITE,DyeColor.PURPLE,DyeColor.GREEN,DyeColor.MAGENTA,DyeColor.LIGHT_BLUE,DyeColor.YELLOW,DyeColor.LIME,DyeColor.LIGHT_GRAY,DyeColor.BLUE),
        AUXILIARY_DISPLAY(DyeColor.LIGHT_GRAY,DyeColor.GRAY,DyeColor.WHITE,DyeColor.BROWN,DyeColor.GREEN,DyeColor.BLUE,DyeColor.RED,DyeColor.YELLOW,DyeColor.CYAN,DyeColor.PURPLE,DyeColor.ORANGE,DyeColor.MAGENTA,DyeColor.LIGHT_BLUE,DyeColor.LIME,DyeColor.PINK,DyeColor.BLACK),
        CALIBRATION_CONSOLE(DyeColor.LIGHT_GRAY,DyeColor.GRAY,DyeColor.WHITE,DyeColor.BROWN,DyeColor.GREEN,DyeColor.BLUE,DyeColor.RED,DyeColor.YELLOW,DyeColor.CYAN,DyeColor.PURPLE,DyeColor.ORANGE,DyeColor.MAGENTA,DyeColor.LIGHT_BLUE,DyeColor.LIME,DyeColor.PINK,DyeColor.BLACK),
        CABLE_CLAMP(DyeColor.LIGHT_GRAY,DyeColor.GRAY,DyeColor.WHITE,DyeColor.BROWN,DyeColor.GREEN,DyeColor.BLUE,DyeColor.RED,DyeColor.YELLOW,DyeColor.CYAN,DyeColor.PURPLE,DyeColor.ORANGE,DyeColor.MAGENTA,DyeColor.LIGHT_BLUE,DyeColor.LIME,DyeColor.PINK,DyeColor.BLACK),
        ENERGY_STORAGE(DyeColor.LIGHT_GRAY,DyeColor.GRAY,DyeColor.WHITE,DyeColor.BROWN,DyeColor.LIME,DyeColor.BLUE,DyeColor.RED,DyeColor.YELLOW,DyeColor.GREEN,DyeColor.BLACK,DyeColor.ORANGE,DyeColor.MAGENTA,DyeColor.LIGHT_BLUE,DyeColor.PINK,DyeColor.CYAN,DyeColor.PURPLE),
        ENERGY_CELL(DyeColor.ORANGE,DyeColor.RED,DyeColor.LIGHT_GRAY,DyeColor.BROWN,DyeColor.LIGHT_BLUE,DyeColor.YELLOW,DyeColor.GRAY,DyeColor.BLACK,DyeColor.WHITE,DyeColor.GREEN,DyeColor.MAGENTA,DyeColor.LIME,DyeColor.PINK,DyeColor.CYAN,DyeColor.PURPLE,DyeColor.BLUE),
        CRATE(DyeColor.LIGHT_GRAY,DyeColor.WHITE,DyeColor.GRAY,DyeColor.ORANGE,DyeColor.MAGENTA,DyeColor.LIGHT_BLUE,DyeColor.YELLOW,DyeColor.LIME,DyeColor.PINK,DyeColor.CYAN,DyeColor.PURPLE,DyeColor.BLUE,DyeColor.BROWN,DyeColor.GREEN,DyeColor.RED,DyeColor.BLACK);

        private final List<DyeColor> dyes;
        Palette(DyeColor... dyes){this.dyes=List.of(dyes);}
        int index(DyeColor color){return dyes.indexOf(color);}
    }

    private MachineFinishes(){}
    static String vbotTextureFolder(int skin){return VBOT.get(skin);}
    static int vbot(DyeColor color){return Palette.VBOT.index(color);}
    static int recycler(DyeColor color){return Palette.RECYCLER.index(color);}

    static boolean dye(ServerPlayer player,BlockPos pos,BlockState state,ItemStack stack,int skin){
        if(state.getValue(SKIN)==skin||!player.serverLevel().setBlockAndUpdate(pos,state.setValue(SKIN,skin)))return false;
        if(!player.isCreative())stack.shrink(1);
        return true;
    }
}
