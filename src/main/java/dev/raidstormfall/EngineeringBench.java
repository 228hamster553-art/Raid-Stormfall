package dev.raidstormfall;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;

final class EngineeringBench extends CraftingTableBlock {
    private static final MapCodec<EngineeringBench> CODEC=MapCodec.unit(EngineeringBench::new);
    static final BooleanProperty FAST=BooleanProperty.create("fast");
    EngineeringBench(){
        super(BlockBehaviour.Properties.of().strength(2.5F).sound(SoundType.METAL));
        registerDefaultState(stateDefinition.any().setValue(FAST,false));
    }
    @Override public MapCodec<? extends CraftingTableBlock> codec(){return CODEC;}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){builder.add(FAST);}
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player user,BlockHitResult hit){
        if(user instanceof ServerPlayer player&&!BunkerPanel.useDevice(player,pos,true)){
            BunkerPanel.hint(player,"module.denied");
            return InteractionResult.CONSUME;
        }
        if(user.isShiftKeyDown()){
            if(!level.isClientSide){
                boolean fast=!state.getValue(FAST);
                level.setBlock(pos,state.setValue(FAST,fast),Block.UPDATE_ALL);
                if(user instanceof ServerPlayer player) player.displayClientMessage(UiText.component(fast?"craft.fast":"craft.standard"),true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.useWithoutItem(state,level,pos,user,hit);
    }
}
