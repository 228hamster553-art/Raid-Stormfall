package dev.raidstormfall;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class PhysicalRecycler extends Block implements EntityBlock {
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidStormfall.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<PhysicalRecycler> BLOCK=BLOCKS.register("bunker_recycler",PhysicalRecycler::new);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Unit>> ENTITY=
            ENTITIES.register("bunker_recycler",()->BlockEntityType.Builder.of(Unit::new,BLOCK.get()).build(null));
    private static final BooleanProperty RIGHT=BooleanProperty.create("right");
    static final int SLOTS=4, CONTACTS=4;
    private static final double[] CONTACT_X={1.5,3.5,4.5,6.5};
    private enum Part { CASE, WHEELS, BUTTON, DRIVE }

    static void register(IEventBus bus){
        BLOCKS.register(bus);
        ITEMS.registerSimpleBlockItem(BLOCK);
        ITEMS.register(bus);
        ENTITIES.register(bus);
    }

    private PhysicalRecycler(){
        super(BlockBehaviour.Properties.of().strength(3,8).sound(SoundType.METAL).noOcclusion()
                .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK));
        registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH)
                .setValue(RIGHT,false).setValue(MachineFinishes.SKIN,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
        builder.add(BlockStateProperties.HORIZONTAL_FACING,RIGHT,MachineFinishes.SKIN);
    }
    static BlockPos main(BlockState state,BlockPos pos){
        return state.getValue(RIGHT)?pos.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING).getCounterClockWise()):pos;
    }
    private static BlockPos other(BlockState state,BlockPos pos){
        var direction=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        return pos.relative(state.getValue(RIGHT)?direction.getCounterClockWise():direction.getClockWise());
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context){
        var state=defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,context.getHorizontalDirection().getOpposite());
        var pos=other(state,context.getClickedPos());
        var level=context.getLevel();
        return level.isInWorldBounds(pos)&&level.getWorldBorder().isWithinBounds(pos)&&level.getBlockState(pos).isAir()
                &&(context.getPlayer()==null||context.getPlayer().mayUseItemAt(pos,context.getClickedFace(),context.getItemInHand()))
                &&level.isUnobstructed(state.setValue(RIGHT,true),pos,CollisionContext.empty())?state:null;
    }
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity placer,ItemStack stack){
        if(!level.isClientSide)level.setBlockAndUpdate(other(state,pos),state.setValue(RIGHT,true));
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){
        return state.getValue(RIGHT)?null:new Unit(pos,state);
    }
    @Override protected RenderShape getRenderShape(BlockState state){return RenderShape.MODEL;}

    @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
        var face=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        VoxelShape shell=Shapes.or(box(0,0,0,16,8,16),rotate(face,0,8,13,16,16,16),
                rotate(face,0,15,7,16,16,13));
        if(!state.getValue(RIGHT))shell=Shapes.or(shell,rotate(face,.25,16,7.25,7.75,16.55,9.75));
        if(state.getValue(RIGHT))return Shapes.or(shell,rotate(face,14,8,1,16,15,13),rotate(face,0,8,4,14,14,10));
        return Shapes.or(shell,rotate(face,0,8,1,8,12,13),rotate(face,0,12,6,8,16,13),
                rotate(face,3.5,10,2.8,6.5,14.8,7.8),rotate(face,8,8,4,16,14,10));
    }
    private static VoxelShape rotate(Direction facing,double x,double y,double z,double X,double Y,double Z){
        return switch(facing){
            case NORTH->box(x,y,z,X,Y,Z);
            case SOUTH->box(16-X,y,16-Z,16-x,Y,16-z);
            case EAST->box(16-Z,y,x,16-z,Y,X);
            default->box(z,y,16-X,Z,Y,16-x);
        };
    }

    private static Vec3 local(BlockState state,BlockHitResult hit){
        return EnergyStorage.local(state,hit).add(state.getValue(RIGHT)?16:0,0,0);
    }
    static Vec3 socket(int slot){return new Vec3((2+slot*4)/16d,1.003,11/16d);}
    private static int slot(Vec3 point){
        if(point.y<15.72)return -1;
        for(int i=0;i<SLOTS;i++){
            var socket=socket(i).scale(16);
            if(Math.abs(point.x-socket.x)<=1&&Math.abs(point.z-socket.z)<=1)return i;
        }
        return -1;
    }
    static Vec3 contact(int port){return new Vec3(CONTACT_X[port]/16,1.006,14.5/16);}
    static int contactAt(BlockState state,BlockHitResult hit){
        Vec3 point=local(state,hit);
        if(point.y<15.72||Math.abs(point.z-14.5)>.64)return -1;
        for(int i=0;i<CONTACTS;i++)if(Math.abs(point.x-CONTACT_X[i])<=.54)return i;
        return -1;
    }
    static boolean hitsButton(BlockState state,BlockHitResult hit){return part(local(state,hit))==Part.BUTTON;}

    private static Part part(Vec3 p){
        if(p.x>=3.4&&p.x<=6.6&&p.y>=9.7&&p.y<=15&&p.z>=2.7&&p.z<=7.9)return Part.BUTTON;
        if(p.x>=.2&&p.x<=7.8&&p.y>=15.85&&p.y<=16.65&&p.z>=7.2&&p.z<=9.8)return Part.DRIVE;
        if(p.x>=8&&p.x<=30&&p.y>=7.9&&p.y<=14.1&&p.z>=3.9&&p.z<=10.1)return Part.WHEELS;
        return Part.CASE;
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                         Player player,InteractionHand hand,BlockHitResult hit){
        if(stack.isEmpty()){
            var interaction=useWithoutItem(state,level,pos,player,hit);
            return interaction.consumesAction()?ItemInteractionResult.sidedSuccess(level.isClientSide)
                    :ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        var local=local(state,hit);
        var part=part(local);
        int slot=slot(local);
        var origin=main(state,pos);
        if(stack.getItem() instanceof DyeItem dye){
            if(player instanceof ServerPlayer server&&level.getBlockEntity(origin) instanceof Unit unit){
                int skin=MachineFinishes.recycler(dye.getDyeColor());
                if(skin!=unit.getBlockState().getValue(MachineFinishes.SKIN)){
                    var main=unit.getBlockState().setValue(MachineFinishes.SKIN,skin);
                    level.setBlockAndUpdate(origin,main);
                    level.setBlockAndUpdate(other(main,origin),main.setValue(RIGHT,true));
                    if(!server.isCreative())stack.shrink(1);
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if(part==Part.CASE&&slot<0)return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if(player instanceof ServerPlayer server&&level.getBlockEntity(origin) instanceof Unit unit){
            if(part==Part.WHEELS)unit.feed(server,stack);
            else if(part==Part.BUTTON)RecyclerControl.start(server,unit);
            else if(part==Part.DRIVE)unit.writeDisc(server,stack);
            else if(player.isShiftKeyDown())unit.extract(server,slot);
            else if(EnergyCell.isCell(stack)){
                if(!unit.cell(slot).isEmpty())EnergyStorage.hint(server,"vant.cell_occupied");
                else if(!Vant.startRecyclerFit(server,unit,slot,hand,stack))EnergyStorage.hint(server,"vant.terminal_busy");
            }else return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit){
        var local=local(state,hit);
        var part=part(local);
        int slot=slot(local);
        if(part==Part.CASE&&slot<0)return InteractionResult.PASS;
        if(player instanceof ServerPlayer server&&level.getBlockEntity(main(state,pos)) instanceof Unit unit){
            if(part==Part.BUTTON)RecyclerControl.start(server,unit);
            else if(part==Part.WHEELS)unit.unload(server);
            else if(part==Part.DRIVE)unit.eject(server);
            else if(player.isShiftKeyDown())unit.extract(server,slot);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moving){
        if(!state.is(next.getBlock())&&level instanceof ServerLevel server){
            if(level.getBlockEntity(pos) instanceof Unit unit){
                EnergyWires.get(server).removeBlock(server,pos);
                for(var cell:unit.cells)popResource(level,pos,cell);
                popResource(level,pos,unit.input);
                popResource(level,pos,unit.disc);
            }
            var other=other(state,pos);
            var pair=level.getBlockState(other);
            if(pair.is(this)&&pair.getValue(RIGHT)!=state.getValue(RIGHT)
                    &&pair.getValue(BlockStateProperties.HORIZONTAL_FACING)==state.getValue(BlockStateProperties.HORIZONTAL_FACING))
                level.removeBlock(other,false);
        }
        super.onRemove(state,level,pos,next,moving);
    }

    static final class Unit extends BlockEntity {
        private final ItemStack[] cells=new ItemStack[SLOTS];
        ItemStack input=ItemStack.EMPTY,disc=ItemStack.EMPTY;
        private int credits;
        long grindingSince=-1;
        void grinding(long start){grindingSince=start;sync();}
        Unit(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);Arrays.fill(cells,ItemStack.EMPTY);}
        ItemStack cell(int slot){return cells[slot];}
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
            EnergyCell.park(cell(slot),time);
            sync();
        }
        private void extract(ServerPlayer player,int slot){
            if(cell(slot).isEmpty())return;
            var cell=cells[slot];
            cells[slot]=ItemStack.EMPTY;
            EnergyCell.returnRemoved(player,cell);
            sync();
        }
        void feed(ServerPlayer player,ItemStack stack){
            if(RecyclerControl.busy(this)){EnergyStorage.hint(player,"recycler.busy");return;}
            if(BunkerEconomy.salvage(stack)==0){EnergyStorage.hint(player,"recycler.no_value");return;}
            if(!input.isEmpty()&&!ItemStack.isSameItemSameComponents(input,stack)){EnergyStorage.hint(player,"recycler.wrong_stack");return;}
            int count=Math.min(stack.getCount(),stack.getMaxStackSize()-input.getCount());
            if(count<=0){EnergyStorage.hint(player,"recycler.full");return;}
            if(input.isEmpty())input=stack.copyWithCount(count);else input.grow(count);
            stack.shrink(count);
            sync();
            EnergyStorage.hint(player,"recycler.estimate",value());
        }
        void unload(ServerPlayer player){
            if(input.isEmpty()||RecyclerControl.busy(this))return;
            var taken=input;
            input=ItemStack.EMPTY;
            player.getInventory().placeItemBackInInventory(taken);
            sync();
        }
        void writeDisc(ServerPlayer player,ItemStack stack){
            if(!disc.isEmpty()){EnergyStorage.hint(player,"recycler.drive_full");return;}
            if(credits<=0){EnergyStorage.hint(player,"recycler.no_credits");return;}
            var deposit=Vant.depositRecyclerCredits(player,stack,credits);
            if(deposit==null){EnergyStorage.hint(player,"recycler.blank_disc");return;}
            int amount=deposit.amount();
            if(amount==0){EnergyStorage.hint(player,"recycler.wallet_full");return;}
            disc=deposit.disc();
            stack.shrink(1);
            credits-=amount;
            sync();
            EnergyStorage.hint(player,"recycler.written",amount);
        }
        void eject(ServerPlayer player){
            if(disc.isEmpty()){EnergyStorage.hint(player,"recycler.balance",credits);return;}
            var output=disc;
            disc=ItemStack.EMPTY;
            player.getInventory().placeItemBackInInventory(output);
            sync();
        }
        private int value(){
            return BunkerEconomy.salvage(input)*input.getCount()*CalibrationEffects.factor(this);
        }

        boolean canProcess(ServerPlayer player){
            String issue=null;
            if(CalibrationEffects.broken(this))issue="recycler.broken";
            else if(input.isEmpty())issue="recycler.no_input";
            else if(value()==0)issue="recycler.no_value_unload";
            else if((long)credits+value()>BunkerEconomy.LIMIT)issue="recycler.balance_full";
            if(issue==null)return true;
            EnergyStorage.hint(player,issue);
            return false;
        }

        boolean process(ServerPlayer player){
            if(!canProcess(player))return false;
            var world=player.serverLevel();
            var grid=EnergyWires.get(world);
            boolean supplied=grid.wired(worldPosition)?grid.spend(world,worldPosition,15):EnergyCell.spend(Arrays.asList(cells),30);
            if(!supplied){EnergyStorage.hint(player,"recycler.no_power");return false;}
            int earned=value();
            credits+=earned;
            input=ItemStack.EMPTY;
            sync();
            EnergyStorage.hint(player,"recycler.done",earned,credits);
            world.playSound(null,worldPosition,net.minecraft.sounds.SoundEvents.STONE_BREAK,net.minecraft.sounds.SoundSource.BLOCKS,.5f,.78f);
            return true;
        }

        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.saveAdditional(tag,access);
            tag.putInt("Credits",credits);
            if(!input.isEmpty())tag.put("Input",input.save(access));
            if(!disc.isEmpty())tag.put("Disc",disc.save(access));
            for(int i=0;i<SLOTS;i++)if(!cells[i].isEmpty())tag.put("Cell"+i,cells[i].save(access));
        }
        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.loadAdditional(tag,access);
            credits=Math.clamp(tag.getInt("Credits"),0,BunkerEconomy.LIMIT);
            input=ItemStack.parseOptional(access,tag.getCompound("Input"));
            disc=ItemStack.parseOptional(access,tag.getCompound("Disc"));
            for(int i=0;i<SLOTS;i++)cells[i]=ItemStack.parseOptional(access,tag.getCompound("Cell"+i));
        }
        @Override public CompoundTag getUpdateTag(HolderLookup.Provider access){
            var tag=saveWithoutMetadata(access);
            tag.putLong("GrindingSince",grindingSince);
            tag.remove("Disc");
            if(!disc.isEmpty())tag.put("DriveModel",FloppyItem.eraseFiles(disc).save(access));
            return tag;
        }
        @Override public void handleUpdateTag(CompoundTag tag,HolderLookup.Provider access){
            loadWithComponents(tag,access);
            disc=ItemStack.parseOptional(access,tag.getCompound("DriveModel"));
            grindingSince=tag.getLong("GrindingSince");
        }
        @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket(){
            return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
        }
        @Override public void onDataPacket(net.minecraft.network.Connection connection,
                net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket packet,HolderLookup.Provider access){
            handleUpdateTag(packet.getTag(),access);
        }
    }
}
