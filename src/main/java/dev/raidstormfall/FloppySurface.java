package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.joml.Vector3f;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class FloppySurface extends Block implements EntityBlock {
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<FloppySurface> BLOCK=BLOCKS.register("placed_floppies",FloppySurface::new);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Unit>> ENTITY=
            ENTITIES.register("placed_floppies",()->BlockEntityType.Builder.of(Unit::new,BLOCK.get()).build(null));

    private static final int LIMIT=36, MAX_LAYERS=12;
    private static final double STEP=1.28/16;

    FloppySurface(){super(BlockBehaviour.Properties.of().strength(.17f).noCollission().noOcclusion().sound(SoundType.WOOD));}

    static void register(IEventBus bus){
        BLOCKS.register(bus);
        ENTITIES.register(bus);
    }

    static InteractionResult place(UseOnContext context){
        var player=context.getPlayer();
        if(player==null)return InteractionResult.PASS;
        var level=context.getLevel();
        var face=context.getClickedFace();
        if(face.getAxis().isHorizontal())return InteractionResult.PASS;
        var target=context.getClickedPos().relative(face);
        var state=level.getBlockState(target);
        var block=BLOCK.get();
        if(!supported(level,target,face))return InteractionResult.PASS;
        if(!state.is(block)&&!state.canBeReplaced())return InteractionResult.PASS;
        if(!player.mayUseItemAt(target,face,context.getItemInHand()))return InteractionResult.FAIL;
        if(level.isClientSide)return InteractionResult.SUCCESS;
        boolean created=!state.is(block);
        if(created&&!level.setBlockAndUpdate(target,block.defaultBlockState()))return InteractionResult.FAIL;
        if(level.getBlockEntity(target) instanceof Unit unit&&unit.add(player,context.getItemInHand(),context.getClickLocation(),face,null))
            return InteractionResult.CONSUME;
        if(created)level.setBlockAndUpdate(target,state);
        return InteractionResult.FAIL;
    }

    private static boolean supported(LevelReader level,BlockPos pos,Direction face){
        var neighbor=pos.relative(face.getOpposite());
        return level.getBlockState(neighbor).isFaceSturdy(level,neighbor,face);
    }

    @Override protected void neighborChanged(BlockState state,Level level,BlockPos pos,Block neighbor,
                                               BlockPos neighborPos,boolean moved){
        if(!level.isClientSide&&level.getBlockEntity(pos) instanceof Unit unit)unit.dropUnsupported();
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Unit(pos,state);}
    @Override protected RenderShape getRenderShape(BlockState state){return RenderShape.INVISIBLE;}

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
        return level.getBlockEntity(pos) instanceof Unit unit&&!unit.disks.isEmpty()
                ?unit.shape():Block.box(5,0,5,11,1.3,11);
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                         Player player,InteractionHand hand,BlockHitResult hit){
        if(!(level.getBlockEntity(pos) instanceof Unit unit))return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        if(FloppyItem.isFloppy(stack)){
            var disk=unit.pick(hit.getLocation());
            if(disk!=null&&disk.face().getAxis().isVertical()
                    &&(level.isClientSide||unit.add(player,stack,hit.getLocation(),disk.face(),disk)))
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            return ItemInteractionResult.FAIL;
        }
        if(stack.getItem() instanceof DyeItem){
            if(!level.isClientSide){
                var disk=unit.pick(hit.getLocation());
                if(disk!=null&&FloppyItem.dye(disk.item(),stack,player))unit.sync();
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return stack.isEmpty()?ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION
                :ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit){
        if(!(level.getBlockEntity(pos) instanceof Unit unit))return InteractionResult.PASS;
        if(!level.isClientSide){
            var disk=unit.pick(hit.getLocation());
            if(disk==null)return InteractionResult.PASS;
            if(player.isShiftKeyDown())unit.rotate(disk);
            else{
                unit.disks.remove(disk);
                player.getInventory().placeItemBackInInventory(disk.item());
                if(unit.disks.isEmpty())level.removeBlock(pos,false);
                else unit.sync();
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState replacement,boolean moving){
        if(!level.isClientSide&&!state.is(replacement.getBlock())&&level.getBlockEntity(pos) instanceof Unit unit){
            for(var disk:unit.disks)popResource(level,pos,disk.item());
            unit.disks.clear();
        }
        super.onRemove(state,level,pos,replacement,moving);
    }

    private static Vec3 fromPlane(Direction face,double x,double y,double z){
        var point=face.getRotation().transform(new Vector3f((float)x-.5f,(float)y-.5f,(float)z-.5f));
        return new Vec3(point.x+.5,point.y+.5,point.z+.5);
    }

    private static Vec3 toPlane(Direction face,Vec3 local){
        var point=face.getRotation().conjugate().transform(new Vector3f((float)local.x-.5f,(float)local.y-.5f,(float)local.z-.5f));
        return new Vec3(point.x+.5,point.y+.5,point.z+.5);
    }

    private static double radius(float yaw){
        double angle=Math.toRadians(yaw);
        return (3/16d)*(Math.abs(Math.sin(angle))+Math.abs(Math.cos(angle)))+.004;
    }

    record Disc(ItemStack item,float x,float z,int layer,float yaw,Direction face){
        double centerY(){return layer*STEP+.047;}
        Vec3 fromPlane(double x,double y,double z){return FloppySurface.fromPlane(face,x,y,z);}
    }

    static final class Unit extends BlockEntity {
        private final List<Disc> disks=new ArrayList<>();

        Unit(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);}

        List<Disc> disks(){return disks;}

        boolean add(Player player,ItemStack stack,Vec3 hit,Direction face,Disc target){
            if(face.getAxis().isHorizontal()||disks.size()>=LIMIT||!supported(level,worldPosition,face))return false;
            Vec3 local=toPlane(face,hit.subtract(Vec3.atLowerCornerOf(worldPosition)));
            float yaw=target==null?net.minecraft.util.Mth.wrapDegrees(player.getYRot()):target.yaw();
            double radius=radius(yaw);
            float x=(float)Math.clamp(target==null?local.x:target.x(),radius,1-radius);
            float z=(float)Math.clamp(target==null?local.z:target.z(),radius,1-radius);
            int layer=0;
            for(var disk:disks){
                if(disk.face()==face&&Math.hypot(disk.x()-x,disk.z()-z)<.33)layer=Math.max(layer,disk.layer()+1);
            }
            if(layer>=MAX_LAYERS)return false;
            disks.add(new Disc(stack.copyWithCount(1),x,z,layer,yaw,face));
            if(!player.getAbilities().instabuild)stack.shrink(1);
            sync();
            return true;
        }

        Disc pick(Vec3 hit){
            var local=hit.subtract(Vec3.atLowerCornerOf(worldPosition));
            Disc best=null;
            double distance=Double.MAX_VALUE;
            for(var disk:disks){
                var plane=toPlane(disk.face(),local);
                double dx=Math.abs(disk.x()-plane.x),dz=Math.abs(disk.z()-plane.z);
                double radius=radius(disk.yaw())+.003;
                if(dx>radius||dz>radius)continue;
                double perpendicular=Math.abs(disk.centerY()-plane.y);
                if(perpendicular>STEP*.66)continue;
                double candidate=dx*dx+dz*dz+perpendicular*1.5;
                if(candidate<distance){best=disk;distance=candidate;}
            }
            return best;
        }

        void rotate(Disc disk){
            float yaw=net.minecraft.util.Mth.wrapDegrees(disk.yaw()+15);
            double radius=radius(yaw);
            float x=(float)Math.clamp(disk.x(),radius,1-radius),z=(float)Math.clamp(disk.z(),radius,1-radius);
            disks.set(disks.indexOf(disk),new Disc(disk.item(),x,z,disk.layer(),yaw,disk.face()));
            sync();
        }

        void dropUnsupported(){
            boolean changed=false;
            for(var iterator=disks.iterator();iterator.hasNext();){
                var disk=iterator.next();
                if(supported(level,worldPosition,disk.face()))continue;
                popResource(level,worldPosition,disk.item());
                iterator.remove();
                changed=true;
            }
            if(!changed)return;
            if(disks.isEmpty())level.removeBlock(worldPosition,false);
            else sync();
        }

        VoxelShape shape(){
            var shape=Shapes.empty();
            for(var disk:disks){
                double y=disk.layer()*STEP,radius=radius(disk.yaw());
                var a=disk.fromPlane(disk.x()-radius,y,disk.z()-radius);
                var b=disk.fromPlane(disk.x()+radius,y+STEP,disk.z()+radius);
                shape=Shapes.or(shape,Shapes.create(new net.minecraft.world.phys.AABB(a,b)));
            }
            return shape;
        }

        void sync(){
            setChanged();
            var state=getBlockState();
            level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
        }

        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider registries){
            super.saveAdditional(tag,registries);
            var rows=new ListTag();
            for(var disk:disks){
                var row=new CompoundTag();
                row.put("Item",disk.item().save(registries));
                row.putFloat("X",disk.x());
                row.putFloat("Z",disk.z());
                row.putInt("Layer",disk.layer());
                row.putFloat("Yaw",disk.yaw());
                row.putString("Face",disk.face().getName());
                rows.add(row);
            }
            tag.put("Floppies",rows);
        }

        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider registries){
            super.loadAdditional(tag,registries);
            disks.clear();
            for(var raw:tag.getList("Floppies",Tag.TAG_COMPOUND)){
                if(disks.size()>=LIMIT)break;
                var row=(CompoundTag)raw;
                var item=ItemStack.parseOptional(registries,row.getCompound("Item"));
                float x=row.getFloat("X"),z=row.getFloat("Z"),yaw=row.getFloat("Yaw");
                if(!FloppyItem.isFloppy(item)||!Float.isFinite(x)||!Float.isFinite(z)||!Float.isFinite(yaw))continue;
                var face=Direction.byName(row.getString("Face"));
                double radius=radius(yaw);
                disks.add(new Disc(item.copyWithCount(1),(float)Math.clamp(x,radius,1-radius),
                        (float)Math.clamp(z,radius,1-radius),Math.clamp(row.getInt("Layer"),0,MAX_LAYERS-1),
                        yaw,face==null?Direction.UP:face));
            }
        }

        @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries){return saveWithoutMetadata(registries);}
        @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
    }
}
