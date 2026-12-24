package dev.raidstormfall;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

final class KnockoutLoot extends AbstractContainerMenu {
    private static final int TARGET_SLOTS=45;
    private final ServerPlayer target;

    static void open(ServerPlayer viewer,ServerPlayer target){
        viewer.openMenu(new SimpleMenuProvider((id,inventory,player)->new KnockoutLoot(id,inventory,target),
                UiText.component("knock.loot_title",target.getDisplayName())));
    }

    private KnockoutLoot(int id,Inventory viewer,ServerPlayer target){
        super(MenuType.GENERIC_9x5,id);
        this.target=target;
        var empty=new SimpleContainer(4);
        for(int i=0;i<TARGET_SLOTS;i++){
            int index=i;
            addSlot(new Slot(i<41?target.getInventory():empty,i<41?i:i-41,8+i%9*18,18+i/9*18){
                @Override public boolean mayPlace(ItemStack stack){return false;}
                @Override public boolean mayPickup(Player player){return index<41&&KnockoutLoot.this.stillValid(player);}
            });
        }
        for(int row=0;row<3;row++)for(int col=0;col<9;col++)
            addSlot(new Slot(viewer,9+row*9+col,8+col*18,121+row*18));
        for(int col=0;col<9;col++)addSlot(new Slot(viewer,col,8+col*18,179));
    }

    @Override public boolean stillValid(Player viewer){
        return viewer instanceof ServerPlayer helper&&Knockout.down(target)&&Knockout.valid(helper,target);
    }

    @Override public void clicked(int index,int button,net.minecraft.world.inventory.ClickType type,Player player){
        if(!stillValid(player))return;
        if(index>=0&&index<TARGET_SLOTS&&(type==net.minecraft.world.inventory.ClickType.SWAP
                ||type==net.minecraft.world.inventory.ClickType.CLONE))return;
        super.clicked(index,button,type,player);
    }

    @Override public ItemStack quickMoveStack(Player viewer,int index){
        if(index<0||index>=41||!stillValid(viewer))return ItemStack.EMPTY;
        var slot=getSlot(index);
        var stack=slot.getItem();
        if(stack.isEmpty())return ItemStack.EMPTY;
        var original=stack.copy();
        if(!moveItemStackTo(stack,TARGET_SLOTS,slots.size(),true))return ItemStack.EMPTY;
        if(stack.isEmpty())slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(viewer,stack);
        return original;
    }
}
