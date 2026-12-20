package dev.raidfrontier;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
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
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.DeferredRegister;

final class EnergyStorage extends Block implements EntityBlock {
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidFrontier.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidFrontier.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidFrontier.ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<EnergyStorage> BLOCK=BLOCKS.register("energy_storage",EnergyStorage::new);
    static final net.neoforged.neoforge.registries.DeferredItem<EnergyWires.WireItem> WIRE=ITEMS.register("energy_wire",EnergyWires.WireItem::new);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Unit>> ENTITY=ENTITIES.register("energy_storage",()->BlockEntityType.Builder.of(Unit::new,BLOCK.get()).build(null));
    static final int SLOTS=8, CONTACTS=6;

    static void register(IEventBus bus){
        BLOCKS.register(bus);
        ITEMS.registerSimpleBlockItem(BLOCK);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(EnergyWires::interact);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(EnergyWires::cutAtBlock);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(EnergyWires::cutInAir);
    }

    private EnergyStorage(){
        super(BlockBehaviour.Properties.of().strength(3,8).sound(SoundType.METAL).noOcclusion());
        registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH)
                .setValue(BlockStateProperties.POWERED,false).setValue(Vant.Computer.SKIN,0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
        builder.add(BlockStateProperties.HORIZONTAL_FACING,BlockStateProperties.POWERED,Vant.Computer.SKIN);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context){
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,context.getHorizontalDirection().getOpposite());
    }

    @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
        double y=level.getBlockEntity(pos) instanceof Unit unit?leverY(unit.leverPosition()):leverY(state.getValue(BlockStateProperties.POWERED)?1:0);
        return switch(state.getValue(BlockStateProperties.HORIZONTAL_FACING)){
            case NORTH->Shapes.or(box(0,0,8,16,16,16),box(2,y-.5,4.95,6,y+.5,8));
            case SOUTH->Shapes.or(box(0,0,0,16,16,8),box(10,y-.5,8,14,y+.5,11.05));
            case EAST->Shapes.or(box(0,0,0,8,16,16),box(8,y-.5,2,11.05,y+.5,6));
            default->Shapes.or(box(8,0,0,16,16,16),box(4.95,y-.5,10,8,y+.5,14));
        };
    }

    private static double leverY(float position){return 11+1.55*Math.sin(Math.toRadians((position-.5)*60))/.5;}

    static Vec3 local(BlockState state,BlockHitResult hit){
        var front=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        var point=hit.getLocation().subtract(Vec3.atCenterOf(hit.getBlockPos()));
        return new Vec3(.5+point.dot(Vec3.atLowerCornerOf(front.getClockWise().getNormal())),
                .5+point.y,.5-point.dot(Vec3.atLowerCornerOf(front.getNormal()))).scale(16);
    }

    static Vec3 facePoint(BlockPos pos,BlockState state,double x,double y,double z){
        var front=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        var normal=Vec3.atLowerCornerOf(front.getNormal());
        var side=Vec3.atLowerCornerOf(front.getClockWise().getNormal());
        return Vec3.atCenterOf(pos).add(side.scale(x-.5)).add(0,y-.5,0).add(normal.scale(.5-z));
    }

    static Vec3 socket(int slot){return new Vec3((slot<4?9:13)/16d,(4+3*(slot%4))/16d,.497);}
    static Vec3 contact(int port){return new Vec3((port%2==0?3.5:5.5)/16d,(2.5+2*(port/2))/16d,.497);}

    private static int slot(Vec3 hit){
        if(hit.z>8.08)return -1;
        for(int i=0;i<SLOTS;i++){
            Vec3 point=socket(i).scale(16);
            if(Math.abs(hit.x-point.x)<=1&&Math.abs(hit.y-point.y)<=1)return i;
        }
        return -1;
    }

    static int contactAt(BlockState state,BlockHitResult hit){
        Vec3 point=local(state,hit);
        if(point.z>8.08)return -1;
        for(int i=0;i<CONTACTS;i++){
            Vec3 contact=contact(i).scale(16);
            if(Math.abs(point.x-contact.x)<=.6&&Math.abs(point.y-contact.y)<=.6)return i;
        }
        return -1;
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                         Player player,InteractionHand hand,BlockHitResult hit){
        int slot=slot(local(state,hit));
        if(stack.getItem() instanceof DyeItem dye){
            if(player instanceof ServerPlayer server){
                int skin=switch(dye.getDyeColor()){case BLACK,GRAY->1;case WHITE,LIGHT_GRAY->2;default->0;};
                if(level.setBlockAndUpdate(pos,state.setValue(Vant.Computer.SKIN,skin))&&!server.isCreative())stack.shrink(1);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if(slot<0||!EnergyCell.isCell(stack)||player.isShiftKeyDown())return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if(player instanceof ServerPlayer server&&level.getBlockEntity(pos) instanceof Unit unit){
            if(!unit.cell(slot).isEmpty())hint(server,"vant.cell_occupied");
            else if(!Vant.startStorageFit(server,unit,slot,hand,stack))hint(server,"vant.terminal_busy");
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit){
        Vec3 point=local(state,hit);
        int slot=slot(point);
        double leverY=level.getBlockEntity(pos) instanceof Unit unit?leverY(unit.leverPosition()):leverY(state.getValue(BlockStateProperties.POWERED)?1:0);
        boolean lever=point.z<=8.08&&point.x>=1.8&&point.x<=6.2&&Math.abs(point.y-leverY)<=1.2;
        if(slot<0&&!lever)return InteractionResult.PASS;
        if(player instanceof ServerPlayer server&&level.getBlockEntity(pos) instanceof Unit unit){
            if(lever)EnergyStorageControl.begin(server,unit);
            else if(server.isShiftKeyDown()&&!unit.cell(slot).isEmpty())unit.extract(server,slot);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Unit(pos,state);}
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type){
        return level.isClientSide||type!=ENTITY.get()?null:(world,pos,block,unit)->((Unit)unit).tick();
    }
    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState replacement,boolean moving){
        if(!state.is(replacement.getBlock())&&level instanceof ServerLevel server){
            if(level.getBlockEntity(pos) instanceof Unit unit)
                for(var cell:unit.cells)Block.popResource(level,pos,cell);
            EnergyWires.get(server).removeBlock(server,pos);
        }
        super.onRemove(state,level,pos,replacement,moving);
    }

    static void hint(ServerPlayer player,String key,Object... values){HudNotices.send(player,UiText.component(key,values));}

    static final class Unit extends BlockEntity {
        private final ItemStack[] cells=new ItemStack[SLOTS];
        private float lever=Float.NaN;
        Unit(BlockPos pos,BlockState state){
            super(ENTITY.get(),pos,state);
            java.util.Arrays.fill(cells,ItemStack.EMPTY);
        }
        ItemStack cell(int slot){return cells[slot];}
        int first(){
            for(int i=0;i<SLOTS;i++)if(!cells[i].isEmpty())return i;
            return -1;
        }
        int charge(){
            int total=0;
            for(var cell:cells)if(!cell.isEmpty())total+=EnergyCell.CAPACITY-cell.getDamageValue();
            return total;
        }
        boolean enabled(){return getBlockState().getValue(BlockStateProperties.POWERED);}
        float leverPosition(){return Float.isNaN(lever)?(enabled()?1f:0f):lever;}

        void turnLever(float position){
            if(!Float.isFinite(position))return;
            float next=Math.clamp(position,0f,1f);
            if(next==leverPosition())return;
            lever=next;
            boolean supplied=next==1f||next>0f&&enabled();
            if(supplied!=enabled()&&level instanceof ServerLevel server){
                server.setBlockAndUpdate(worldPosition,getBlockState().setValue(BlockStateProperties.POWERED,supplied));
                server.playSound(null,worldPosition,net.minecraft.sounds.SoundEvents.LEVER_CLICK,
                        net.minecraft.sounds.SoundSource.BLOCKS,.38f,supplied?1f:.82f);
            }
            sync();
        }
        void sync(){
            setChanged();
            var state=getBlockState();
            level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
        }
        void seat(ServerPlayer player,int slot,ItemStack held){
            if(!cell(slot).isEmpty())return;
            long time=EnergyCell.clock(player.serverLevel());
            EnergyCell.update(held,time,false);
            if(held.isEmpty())return;
            cells[slot]=held.split(1);
            EnergyCell.activate(cell(slot),time,0);
            sync();
        }
        private void extract(ServerPlayer player,int slot){
            var cell=cells[slot];
            cells[slot]=ItemStack.EMPTY;
            EnergyCell.returnRemoved(player,cell);
            sync();
        }
        private void tick(){
            if(!(level instanceof ServerLevel server)||level.getGameTime()%20!=0||first()<0)return;
            int load=enabled()?EnergyWires.get(server).load(server,this):0;
            int active=load>0?first():-1;
            long time=EnergyCell.clock(server);
            boolean changed=false;
            for(int i=0;i<SLOTS;i++){
                var cell=cells[i];
                if(cell.isEmpty())continue;
                if(i==active)changed|=EnergyCell.update(cell,time,true,load-1);
                else EnergyCell.park(cell,time);
            }
            if(changed)sync();else setChanged();
        }

        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.saveAdditional(tag,access);
            var contents=new ListTag();
            for(int i=0;i<SLOTS;i++){
                if(cells[i].isEmpty())continue;
                var entry=new CompoundTag();
                entry.putInt("Slot",i);
                entry.put("Item",cells[i].save(access));
                contents.add(entry);
            }
            tag.put("Cells",contents);
            tag.putFloat("LeverPosition",leverPosition());
        }
        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.loadAdditional(tag,access);
            float position=tag.getFloat("LeverPosition");
            lever=tag.contains("LeverPosition",Tag.TAG_ANY_NUMERIC)&&Float.isFinite(position)
                    ?Math.clamp(position,0f,1f):Float.NaN;
            java.util.Arrays.fill(cells,ItemStack.EMPTY);
            for(Tag raw:tag.getList("Cells",Tag.TAG_COMPOUND)){
                var entry=(CompoundTag)raw;
                int slot=entry.getInt("Slot");
                if(slot<0||slot>=SLOTS)continue;
                var cell=ItemStack.parseOptional(access,entry.getCompound("Item"));
                if(EnergyCell.isCell(cell))cells[slot]=cell.copyWithCount(1);
            }
        }
        @Override public CompoundTag getUpdateTag(HolderLookup.Provider access){return saveWithoutMetadata(access);}
        @Override public void handleUpdateTag(CompoundTag tag,HolderLookup.Provider access){loadWithComponents(tag,access);}
        @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket(){
            return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
        }
        @Override public void onDataPacket(net.minecraft.network.Connection connection,
                net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket packet,HolderLookup.Provider access){
            handleUpdateTag(packet.getTag(),access);
        }
    }
}
