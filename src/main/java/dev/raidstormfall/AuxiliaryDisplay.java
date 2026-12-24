package dev.raidstormfall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class AuxiliaryDisplay extends Block implements EntityBlock {
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidStormfall.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<AuxiliaryDisplay> BLOCK=BLOCKS.register("auxiliary_display",AuxiliaryDisplay::new);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Unit>> ENTITY=
            ENTITIES.register("auxiliary_display",()->BlockEntityType.Builder.of(Unit::new,BLOCK.get()).build(null));

    static void register(IEventBus bus){
        BLOCKS.register(bus);
        ITEMS.registerSimpleBlockItem(BLOCK);
        ITEMS.register(bus);
        ENTITIES.register(bus);
    }

    private AuxiliaryDisplay(){
        super(BlockBehaviour.Properties.of().strength(2,5).sound(SoundType.METAL).noOcclusion());
        registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH)
                .setValue(BlockStateProperties.POWERED,true).setValue(MachineFinishes.SKIN,0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
        builder.add(BlockStateProperties.HORIZONTAL_FACING,BlockStateProperties.POWERED,MachineFinishes.SKIN);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context){
        var face=context.getClickedFace();
        var front=face.getAxis().isHorizontal()?face:context.getHorizontalDirection().getOpposite();
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,front);
    }

    @Override protected net.minecraft.world.level.block.RenderShape getRenderShape(BlockState state){
        return net.minecraft.world.level.block.RenderShape.MODEL;
    }

    @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
        return switch(state.getValue(BlockStateProperties.HORIZONTAL_FACING)){
            case NORTH->Shapes.or(box(4,5,14.9,12,10.06,16),box(4,9.8,13,12,10,15));
            case SOUTH->Shapes.or(box(4,5,0,12,10.06,1.1),box(4,9.8,1,12,10,3));
            case EAST->Shapes.or(box(0,5,4,1.1,10.06,12),box(1,9.8,4,3,10,12));
            default->Shapes.or(box(14.9,5,4,16,10.06,12),box(13,9.8,4,15,10,12));
        };
    }

    static Vec3 contact(int port){return new Vec3((port==0?5.5:10.5)/16d,10.08/16,15.5/16);}

    static int contactAt(BlockState state,BlockHitResult hit){
        var p=EnergyStorage.local(state,hit);
        if(p.y<9.96||p.z<14.95||p.z>16.05)return -1;
        if(p.x>=4.96&&p.x<=6.04)return 0;
        return p.x>=9.96&&p.x<=11.04?1:-1;
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                         Player player,InteractionHand hand,BlockHitResult hit){
        if(stack.getItem() instanceof DyeItem dye){
            if(player instanceof ServerPlayer server){
                int skin=MachineFinishes.Palette.AUXILIARY_DISPLAY.index(dye.getDyeColor());
                if(skin!=state.getValue(MachineFinishes.SKIN)){
                    level.setBlockAndUpdate(pos,state.setValue(MachineFinishes.SKIN,skin));
                    if(!server.isCreative())stack.shrink(1);
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        // Handle the empty-hand path explicitly for both vanilla and NeoForge callers.
        if(stack.isEmpty()&&useWithoutItem(state,level,pos,player,hit).consumesAction()){
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit){
        var p=EnergyStorage.local(state,hit);
        if(p.x<5||p.x>6||p.y<6||p.y>7||p.z>14.94)return InteractionResult.PASS;
        if(level instanceof ServerLevel server){
            boolean enabled=!state.getValue(BlockStateProperties.POWERED);
            level.setBlockAndUpdate(pos,state.setValue(BlockStateProperties.POWERED,enabled));
            server.playSound(null,pos,enabled?SoundEvents.STONE_BUTTON_CLICK_ON:SoundEvents.STONE_BUTTON_CLICK_OFF,SoundSource.BLOCKS,.24f,1);
            if(level.getBlockEntity(pos) instanceof Unit unit)unit.refresh(server);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moving){
        if(!next.is(this)&&level instanceof ServerLevel server)EnergyWires.get(server).removeBlock(server,pos);
        super.onRemove(state,level,pos,next,moving);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Unit(pos,state);}

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type){
        if(!(level instanceof ServerLevel server)||type!=ENTITY.get())return null;
        return (world,pos,block,entity)->{
            int interval=CalibrationEffects.duration(entity,10);
            if(block.getValue(BlockStateProperties.POWERED)&&(server.getGameTime()+pos.asLong())%interval==0)((Unit)entity).refresh(server);
        };
    }

    static final class Unit extends BlockEntity {
        private EnergyWires.DisplayStats stats=new EnergyWires.DisplayStats(0,0,0);
        Unit(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);}
        boolean powered(){return getBlockState().getValue(BlockStateProperties.POWERED);}
        EnergyWires.DisplayStats stats(){return stats;}

        void refresh(ServerLevel server){
            if(!powered())return;
            var next=EnergyWires.get(server).displayStats(server,worldPosition);
            if(next.equals(stats))return;
            stats=next;
            var state=getBlockState();
            server.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
        }

        @Override public CompoundTag getUpdateTag(HolderLookup.Provider access){
            var tag=super.getUpdateTag(access);
            tag.putInt("Energy",stats.energy());
            tag.putInt("Capacity",stats.capacity());
            tag.putInt("Modules",stats.modules());
            return tag;
        }
        @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
        @Override public void handleUpdateTag(CompoundTag tag,HolderLookup.Provider access){
            super.handleUpdateTag(tag,access);
            stats=new EnergyWires.DisplayStats(tag.getInt("Energy"),tag.getInt("Capacity"),tag.getInt("Modules"));
        }
        @Override public void onDataPacket(net.minecraft.network.Connection connection,ClientboundBlockEntityDataPacket packet,HolderLookup.Provider access){
            handleUpdateTag(packet.getTag(),access);
        }
    }
}
