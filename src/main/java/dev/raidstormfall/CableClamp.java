package dev.raidstormfall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class CableClamp extends Block {
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<CableClamp> BLOCK=BLOCKS.register("cable_clamp",CableClamp::new);
    static final int LANES=4;
    private static final double LIFT=.2;
    private static final BooleanProperty SIDEWAYS=BooleanProperty.create("sideways");

    static void register(IEventBus bus){
        BLOCKS.register(bus);
        ITEMS.registerSimpleBlockItem(BLOCK);
        ITEMS.register(bus);
    }

    private CableClamp(){
        super(BlockBehaviour.Properties.of().strength(.6f).sound(SoundType.METAL).noOcclusion().noCollission());
        registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.FACING,Direction.UP).setValue(SIDEWAYS,false).setValue(MachineFinishes.SKIN,0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
        builder.add(BlockStateProperties.FACING,SIDEWAYS,MachineFinishes.SKIN);
    }

    @Override protected net.minecraft.world.ItemInteractionResult useItemOn(net.minecraft.world.item.ItemStack stack,
            BlockState state,Level level,BlockPos pos,net.minecraft.world.entity.player.Player player,
            net.minecraft.world.InteractionHand hand,BlockHitResult hit){
        if(stack.getItem() instanceof net.minecraft.world.item.DyeItem dye){
            if(player instanceof net.minecraft.server.level.ServerPlayer server)
                MachineFinishes.dye(server,pos,state,stack,MachineFinishes.Palette.CABLE_CLAMP.index(dye.getDyeColor()));
            return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.useItemOn(stack,state,level,pos,player,hand,hit);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context){
        var face=context.getClickedFace();
        var player=context.getPlayer();
        boolean sideways;
        if(face.getAxis().isVertical()){
            sideways=context.getHorizontalDirection().getAxis()==Direction.Axis.X;
        }else if(player!=null&&player.isShiftKeyDown()){
            sideways=true;
        }else{
            // A central hit puts the tray upright, and clicking near either side turns it along the wall.
            var click=context.getClickLocation().subtract(Vec3.atCenterOf(context.getClickedPos().relative(face.getOpposite())));
            double horizontal=face.getAxis()==Direction.Axis.X?click.z:click.x;
            sideways=Math.abs(horizontal)>Math.abs(click.y)+.08;
        }
        var state=defaultBlockState().setValue(BlockStateProperties.FACING,face).setValue(SIDEWAYS,sideways);
        return state.canSurvive(context.getLevel(),context.getClickedPos())?state:null;
    }

    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos){
        var face=state.getValue(BlockStateProperties.FACING);
        return Block.canSupportCenter(level,pos.relative(face.getOpposite()),face);
    }

    @Override protected BlockState updateShape(BlockState state,Direction direction,BlockState neighbor,LevelAccessor world,
                                               BlockPos pos,BlockPos neighborPos){
        return direction==state.getValue(BlockStateProperties.FACING).getOpposite()&&!state.canSurvive(world,pos)
                ?Blocks.AIR.defaultBlockState():super.updateShape(state,direction,neighbor,world,pos,neighborPos);
    }

    @Override public VoxelShape getShape(BlockState state,BlockGetter world,BlockPos pos,CollisionContext context){
        var face=state.getValue(BlockStateProperties.FACING);
        boolean horizontal=state.getValue(SIDEWAYS);
        int start=horizontal?0:2,end=horizontal?16:14;
        int otherStart=horizontal?2:0,otherEnd=horizontal?14:16;
        return switch(face){
            case UP -> box(start,LIFT,otherStart,end,2+LIFT,otherEnd);
            case DOWN -> box(start,14-LIFT,otherStart,end,16-LIFT,otherEnd);
            case NORTH -> box(start,otherStart,14-LIFT,end,otherEnd,16-LIFT);
            case SOUTH -> box(start,otherStart,LIFT,end,otherEnd,2+LIFT);
            case EAST -> box(LIFT,otherStart,start,2+LIFT,otherEnd,end);
            case WEST -> box(14-LIFT,otherStart,start,16-LIFT,otherEnd,end);
        };
    }

    static void align(ServerLevel level,BlockPos pos,Direction.Axis run){
        var state=level.getBlockState(pos);
        if(!state.is(BLOCK.get()))return;
        var face=state.getValue(BlockStateProperties.FACING);
        if(run==face.getAxis())return;
        boolean sideways=face.getAxis().isVertical()?run==Direction.Axis.X:run.isHorizontal();
        if(state.getValue(SIDEWAYS)!=sideways)level.setBlock(pos,state.setValue(SIDEWAYS,sideways),Block.UPDATE_CLIENTS);
    }

    static int laneAt(BlockState state,BlockHitResult hit){
        var relative=hit.getLocation().subtract(Vec3.atCenterOf(hit.getBlockPos()));
        return Math.clamp((int)Math.floor((relative.dot(across(state))*16+6)/3),0,LANES-1);
    }

    static Vec3 cablePoint(BlockPos pos,BlockState state,int lane){
        var face=state.getValue(BlockStateProperties.FACING);
        var center=Vec3.atCenterOf(pos).subtract(Vec3.atLowerCornerOf(face.getNormal()).scale((7-LIFT)/16));
        return center.add(across(state).scale((lane*3-4.5)/16));
    }

    private static Vec3 across(BlockState state){
        var face=state.getValue(BlockStateProperties.FACING);
        var lateral=state.getValue(SIDEWAYS)
                ?switch(face){case UP->Direction.SOUTH;case DOWN->Direction.NORTH;default->Direction.UP;}
                :switch(face){case EAST->Direction.SOUTH;case SOUTH->Direction.WEST;case WEST->Direction.NORTH;default->Direction.EAST;};
        return Vec3.atLowerCornerOf(lateral.getNormal());
    }

    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moving){
        if(!next.is(this)&&level instanceof ServerLevel server)EnergyWires.get(server).removeBlock(server,pos);
        super.onRemove(state,level,pos,next,moving);
    }
}
