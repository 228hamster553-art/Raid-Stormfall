package dev.raidstormfall;

import com.mojang.serialization.MapCodec;
import io.netty.buffer.ByteBuf;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

final class DeathLocker extends BaseEntityBlock {
    private static final String INDEX="FieldLockerBindings";
    static final int FINISHES=10;
    static final IntegerProperty SKIN=IntegerProperty.create("skin",0,FINISHES-1);
    private static final int COST=30;
    private static final double HINGE_X=12,HINGE_Z=7.5;
    private static final int LIMIT = 3;
    private static final MapCodec<DeathLocker> CODEC = MapCodec.unit(DeathLocker::new);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidStormfall.ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU,RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Box>> ENTITY =
            ENTITIES.register("locker",()->BlockEntityType.Builder.of(Box::new,PowerCables.LOCKER.get()).build(null));
    static final net.neoforged.neoforge.registries.DeferredHolder<MenuType<?>,MenuType<Menu>> MENU =
            MENUS.register("locker",()->new MenuType<>((id,inv)->new Menu(id,inv,null),net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS));

    DeathLocker() {
        super(BlockBehaviour.Properties.of().strength(2).sound(SoundType.METAL).noOcclusion());
        registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH).setValue(SKIN,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
        builder.add(BlockStateProperties.HORIZONTAL_FACING,SKIN);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context){
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,context.getHorizontalDirection().getOpposite());
    }

    static Vec3 contact(int port){return new Vec3(5.5/16,8.05/16,(11.5+2*(port&1))/16);}

    static Vec3 contactAt(BlockGetter level,BlockState state,BlockPos pos,int port){
        if(!(level.getBlockEntity(pos) instanceof Box root)||port<0)return null;
        var box=root.cabinet(port/2);
        if(box==null)return null;
        var point=contact(port);
        return EnergyStorage.facePoint(pos,state,point.x+box.offsetX()/16d,point.y+box.offsetY()/16d,point.z);
    }

    static int contactAt(BlockGetter level,BlockState state,BlockHitResult hit){
        if(!(level.getBlockEntity(hit.getBlockPos()) instanceof Box root))return -1;
        var world=EnergyStorage.local(state,hit);
        for(var box:root.cabinets()){
            var point=world.add(-box.offsetX(),-box.offsetY(),0);
            if(Math.abs(point.y-8)<.22&&point.x>=4.8&&point.x<=6.2){
                for(int port=0;port<2;port++)if(Math.abs(point.z-contact(port).z*16)<.72)return box.number()*2+port;
            }
        }
        return -1;
    }

    static float angle(float door){return -88*door;}
    static double hingeX(){return HINGE_X/16;}
    static double hingeZ(){return HINGE_Z/16;}

    private static Vec3 doorPoint(double x,double y,double z,float door){
        double radians=Math.toRadians(angle(door));
        double dx=x-HINGE_X,dz=z-HINGE_Z;
        return new Vec3(HINGE_X+dx*Math.cos(radians)+dz*Math.sin(radians),y,HINGE_Z-dx*Math.sin(radians)+dz*Math.cos(radians));
    }

    private static VoxelShape shape(BlockState state,BlockPos pos,double x0,double y0,double z0,double x1,double y1,double z1,float door){
        double minX=Double.MAX_VALUE,minZ=Double.MAX_VALUE,maxX=-Double.MAX_VALUE,maxZ=-Double.MAX_VALUE;
        for(double x:new double[]{x0,x1})for(double z:new double[]{z0,z1}){
            var p=doorPoint(x,y0,z,door).scale(1/16d);
            var point=EnergyStorage.facePoint(pos,state,p.x,p.y,p.z).subtract(Vec3.atLowerCornerOf(pos));
            minX=Math.min(minX,point.x);maxX=Math.max(maxX,point.x);
            minZ=Math.min(minZ,point.z);maxZ=Math.max(maxZ,point.z);
        }
        return Shapes.box(minX,y0/16,minZ,maxX,y1/16,maxZ);
    }

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
        if(!(level.getBlockEntity(pos) instanceof Box root))return shape(state,pos,4,0,7,12,8,15,0);
        var visible=Shapes.empty();
        for(var cabinet:root.cabinets())visible=Shapes.or(visible,move(state,pos,cabinet,cabinetShape(state,pos,cabinet)));
        return visible;
    }

    private static VoxelShape move(BlockState state,BlockPos pos,Box box,VoxelShape shape){
        var offset=EnergyStorage.facePoint(pos,state,.5+box.offsetX()/16d,.5+box.offsetY()/16d,.5).subtract(Vec3.atCenterOf(pos));
        return shape.move(offset.x,offset.y,offset.z);
    }

    private static VoxelShape cabinetShape(BlockState state,BlockPos pos,Box box){
        var body=housing(state,pos);
        float door=box.door;
        var panel=Shapes.empty();
        for(int x=4;x<12;x++)
            panel=Shapes.or(panel,shape(state,pos,x,0,7,x+1,8,8,door));
        var handle=shape(state,pos,5,2,6,6,6,7,door);
        var item=box.accessible()&&!box.contents.isEmpty()
                ?shape(state,pos,6,1,8,10,5,12,0):Shapes.empty();
        return Shapes.or(body,panel,handle,item);
    }

    private static VoxelShape housing(BlockState state,BlockPos pos){
        return Shapes.or(shape(state,pos,4,0,8,12,1,15,0),shape(state,pos,4,7,8,12,8,15,0),
                shape(state,pos,4,1,8,5,7,15,0),shape(state,pos,11,1,8,12,7,15,0),
                shape(state,pos,5,1,14,11,7,15,0));
    }

    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
        var solid=shape(state,pos,4,0,7,12,8,15,0);
        if(!(level.getBlockEntity(pos) instanceof Box root))return solid;
        var collision=Shapes.empty();
        for(var box:root.cabinets())collision=Shapes.or(collision,move(state,pos,box,solid));
        return collision;
    }

    static Vec3 handlePoint(BlockState state,BlockPos pos,float door,Box box){
        var point=doorPoint(5.5,4,6.45,door).add(box.offsetX(),box.offsetY(),0).scale(1/16d);
        return EnergyStorage.facePoint(pos,state,point.x,point.y,point.z);
    }

    private static boolean handle(BlockState state,BlockHitResult hit,Box box){
        var point=EnergyStorage.local(state,hit);
        var local=doorPoint(point.x-box.offsetX(),point.y-box.offsetY(),point.z,-box.door);
        return local.x>=4.75&&local.x<=6.25&&local.y>=1.8&&local.y<=6.2&&local.z>=5.75&&local.z<=7.25;
    }

    @Override protected MapCodec<? extends BaseEntityBlock> codec(){return CODEC;}
    @Override protected RenderShape getRenderShape(BlockState state){return RenderShape.INVISIBLE;}
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Box(pos,state);}
    static void register(IEventBus bus){ENTITIES.register(bus);MENUS.register(bus);bus.addListener(DeathLocker::network);}

    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity entity,ItemStack stack) {
        if (entity instanceof ServerPlayer player && level.getBlockEntity(pos) instanceof Box box) {
            box.owner=player.getUUID();
            box.setChanged();

        }
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,
            BlockPos pos,Player user,InteractionHand hand,BlockHitResult hit){
        if(stack.getItem() instanceof LockerItem)return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        if(stack.getItem() instanceof DyeItem dye){
            if(user instanceof ServerPlayer player){
                int skin=switch(dye.getDyeColor()){
                    case BROWN->0;
                    case LIGHT_GRAY->1;
                    case GRAY,BLACK->2;
                    case WHITE->3;
                    case GREEN,LIME->4;
                    case BLUE,LIGHT_BLUE->5;
                    case RED,ORANGE->6;
                    case YELLOW->7;
                    case CYAN->8;
                    case PURPLE,MAGENTA,PINK->9;
                };
                if(level.getBlockEntity(pos) instanceof Box root){
                    var box=root.pick(hit);
                    if(box!=null&&box.skin()!=skin){
                        if(box==root)level.setBlockAndUpdate(pos,state.setValue(SKIN,skin));
                        else box.finish=skin;
                        box.sync();
                        if(!player.isCreative())stack.shrink(1);
                    }
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        var result=interact(level,pos,user,hit);
        return result.consumesAction()?ItemInteractionResult.sidedSuccess(level.isClientSide)
                :ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player user,BlockHitResult hit){
        return interact(level,pos,user,hit);
    }

    private InteractionResult interact(Level level,BlockPos pos,Player user,BlockHitResult hit){
        if(!(level.getBlockEntity(pos) instanceof Box root))return InteractionResult.PASS;
        var box=root.pick(hit);
        if(box==null)return InteractionResult.PASS;
        var state=root.getBlockState();
        if(!user.isShiftKeyDown()&&!handle(state,hit,box)&&!box.accessible())return InteractionResult.PASS;
        if(user instanceof ServerPlayer player&&!Knockout.down(player)){
            if(box.owner==null){box.owner=player.getUUID();box.setChanged();}
            if(!box.owner.equals(player.getUUID())){
                EnergyStorage.hint(player,"locker.private");
            }else if(player.isShiftKeyDown()){
                player.openMenu(box);
            }else if(handle(state,hit,box)){
                EnergyStorageControl.begin(player,box);
            }else if(box.accessible()&&!box.contents.isEmpty()){
                var local=EnergyStorage.local(state,hit).add(-box.offsetX(),-box.offsetY(),0);
                if(local.x>=5&&local.x<=11&&local.y>=1&&local.y<=7&&local.z>=7.8){
                    player.getInventory().placeItemBackInInventory(box.contents.removeItemNoUpdate(0));
                    box.sync();
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moved){
        if(level instanceof ServerLevel server&&!state.is(next.getBlock())&&level.getBlockEntity(pos) instanceof Box box){
            EnergyWires.get(server).removeBlock(server,pos);
            for(var cabinet:box.cabinets()){
                Containers.dropContents(level,pos,cabinet.contents);
                if(cabinet!=box)popResource(level,pos,new ItemStack(PowerCables.LOCKER.get()));
                if(cabinet.owner!=null){
                    var player=server.getServer().getPlayerList().getPlayer(cabinet.owner);
                    if(player!=null){saveSelection(player,server.dimension(),pos,cabinet.number(),-1);sync(player);}
                }
            }
        }
        super.onRemove(state,level,pos,next,moved);
    }

    static final class LockerItem extends net.minecraft.world.item.BlockItem {
        LockerItem(){super(PowerCables.LOCKER.get(),new net.minecraft.world.item.Item.Properties());}

        @Override public InteractionResult useOn(net.minecraft.world.item.context.UseOnContext context){
            var level=context.getLevel();
            var player=context.getPlayer();
            if(player!=null){
                var pos=context.getClickedPos();
                if(level.getBlockEntity(pos) instanceof Box root){
                    int target=root.placement(new BlockHitResult(context.getClickLocation(),context.getClickedFace(),pos,false),true);
                    if(target>=0)return add(context,player,root,target);
                }
                if(context.getClickedFace()==Direction.UP&&level.getBlockEntity(pos.above()) instanceof Box root){
                    var target=pos.above();
                    var point=context.getClickLocation().add(0,1,0);
                    int slot=root.placement(new BlockHitResult(point,Direction.UP,target,false),false);
                    if(slot>=0)return add(context,player,root,slot);
                }
            }
            return super.useOn(context);
        }

        private InteractionResult add(net.minecraft.world.item.context.UseOnContext context,Player player,Box root,int target){
            if(!player.mayUseItemAt(root.getBlockPos(),context.getClickedFace(),context.getItemInHand()))return InteractionResult.FAIL;
            if(context.getLevel().isClientSide)return InteractionResult.SUCCESS;
            if(!root.addCabinet(target,player.getUUID()))return InteractionResult.FAIL;
            if(!player.isCreative())context.getItemInHand().shrink(1);
            var pos=root.getBlockPos();
            context.getLevel().playSound(null,pos,net.minecraft.sounds.SoundEvents.METAL_PLACE,
                    net.minecraft.sounds.SoundSource.BLOCKS,.8f,1);
            return InteractionResult.CONSUME;
        }
    }

    private static ListTag bindings(ServerPlayer player){
        var profile=PdaProfile.get(player);
        var row=profile.player(player);
        if(!row.contains(INDEX,Tag.TAG_LIST)){
            var entries=new ListTag();
            var selections=row.getCompound("LockerSelections");
            for(long pos:row.getLongArray("DeathLockers")){
                String key=Long.toString(pos);
                if(selections.contains(key,Tag.TAG_INT)&&entries.size()<LIMIT)
                    entries.add(binding(Bunkers.KEY,pos,0,selections.getInt(key)));
            }
            row.put(INDEX,entries);
            profile.setDirty();
        }
        return row.getList(INDEX,Tag.TAG_COMPOUND);
    }

    private static CompoundTag binding(ResourceKey<Level> level,long pos,int cabinet,int slot){
        var tag=new CompoundTag();
        tag.putString("Level",level.location().toString());
        tag.putLong("Pos",pos);
        tag.putInt("Cabinet",cabinet);
        tag.putInt("Slot",slot);
        return tag;
    }

    private static ServerLevel level(ServerPlayer player,CompoundTag binding){
        var id=ResourceLocation.tryParse(binding.getString("Level"));
        return id==null?null:player.server.getLevel(ResourceKey.create(Registries.DIMENSION,id));
    }

    private static boolean here(ServerPlayer player,BlockPos pos,int cabinet,CompoundTag binding){
        return binding.getLong("Pos")==pos.asLong()&&binding.getInt("Cabinet")==cabinet
                &&binding.getString("Level").equals(player.level().dimension().location().toString());
    }

    private static void saveSelection(ServerPlayer player,ResourceKey<Level> dimension,BlockPos pos,int cabinet,int slot){
        // Keep the list attached to the profile even when an empty tag was read.
        var entries=bindings(player);
        entries.removeIf(raw->{
            var entry=(CompoundTag)raw;
            return entry.getLong("Pos")==pos.asLong()&&entry.getInt("Cabinet")==cabinet
                    &&entry.getString("Level").equals(dimension.location().toString());
        });
        if(slot>=0)entries.add(binding(dimension,pos.asLong(),cabinet,slot));
        var profile=PdaProfile.get(player);
        profile.player(player).put(INDEX,entries);
        profile.setDirty();
    }

    static void capture(ServerPlayer player){
        if(player.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)||player.isSpectator())return;
        var seen=new HashSet<Integer>();
        for(Tag raw:bindings(player)){
            var entry=(CompoundTag)raw;
            int slot=entry.getInt("Slot");
            if(slot<0||slot>=player.getInventory().getContainerSize()||seen.contains(slot))continue;
            var stack=player.getInventory().getItem(slot);
            if(stack.isEmpty())continue;
            var server=level(player,entry);
            if(server==null)continue;
            var pos=BlockPos.of(entry.getLong("Pos"));
            server.getChunkAt(pos);
            if(!(server.getBlockEntity(pos) instanceof Box root))continue;
            var box=root.cabinet(entry.getInt("Cabinet"));
            if(box==null||!player.getUUID().equals(box.owner)||box.selected!=slot||!box.contents.isEmpty()||box.door!=0f)continue;
            var grid=EnergyWires.get(server);
            for(BlockPos connected:grid.component(server,pos,false))server.getChunkAt(connected);
            if(!grid.spend(server,pos,COST))continue;
            box.contents.setItem(0,player.getInventory().removeItemNoUpdate(slot));
            box.sync();
            seen.add(slot);
        }
    }

    static void sync(ServerPlayer player){
        long mask=0;
        var entries=bindings(player);
        boolean removed=entries.removeIf(raw->{
            var entry=(CompoundTag)raw;
            var server=level(player,entry);
            var pos=BlockPos.of(entry.getLong("Pos"));
            if(server==null)return true;
            if(!server.hasChunkAt(pos))return false;
            var box=server.getBlockEntity(pos) instanceof Box root?root.cabinet(entry.getInt("Cabinet")):null;
            return box==null||!player.getUUID().equals(box.owner)||box.selected!=entry.getInt("Slot");
        });
        if(removed)PdaProfile.get(player).setDirty();
        for(var raw:entries){
            int slot=((CompoundTag)raw).getInt("Slot");
            if(slot>=0&&slot<41)mask|=1L<<slot;
        }
        PacketDistributor.sendToPlayer(player,new Selection(mask));
    }

    record Selection(long mask) implements CustomPacketPayload {
        static final Type<Selection> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"locker_selection"));
        static final StreamCodec<ByteBuf,Selection> CODEC=ByteBufCodecs.VAR_LONG.map(Selection::new,Selection::mask);
        @Override public Type<Selection> type(){return TYPE;}
    }
    private static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Selection.TYPE,Selection.CODEC,(p,ctx)->ctx.enqueueWork(()->LockerScreen.selection(p.mask)));
    }

    static final class Box extends BlockEntity implements MenuProvider {
        final Box root;
        private final Box[] neighbors=new Box[4];
        private int grid=-1;
        int finish;
        UUID owner;
        int selected=-1;
        float door;
        final SimpleContainer contents=new SimpleContainer(1);
        Box(BlockPos pos,BlockState state){this(pos,state,null,-1);}
        private Box(BlockPos pos,BlockState state,Box parent,int grid){
            super(ENTITY.get(),pos,state);
            root=parent==null?this:parent;
            this.grid=grid;
            contents.addListener(ignored->root.setChanged());
        }

        int number(){return root==this?0:grid+1;}
        int offsetX(){return grid<0?0:(grid&1)==0?-4:4;}
        int offsetY(){return grid<2?0:8;}
        int skin(){return root==this?root.getBlockState().getValue(SKIN):finish;}
        boolean attached(){return !root.isRemoved()&&root.cabinet(number())==this;}

        Box cabinet(int number){
            if(number==0)return this;
            return number<=0||number>neighbors.length?null:neighbors[number-1];
        }

        java.util.List<Box> cabinets(){
            var boxes=new java.util.ArrayList<Box>(4);
            boxes.add(this);
            for(var box:neighbors)if(box!=null)boxes.add(box);
            return boxes;
        }

        private Box atGrid(int location){
            if(grid==location)return this;
            return neighbors[location];
        }

        private boolean addCabinet(int location,UUID owner){
            if(location<0||location>=neighbors.length||atGrid(location)!=null)return false;
            if(grid<0)grid=location>=2?location-2:location^1;
            if(atGrid(location)!=null)return false;
            if(location>=2&&atGrid(location-2)==null)return false;
            var box=new Box(worldPosition,getBlockState(),this,location);
            box.setLevel(level);
            box.owner=owner;
            neighbors[location]=box;
            sync();
            return true;
        }

        private int placement(BlockHitResult hit,boolean onCabinet){
            var point=EnergyStorage.local(getBlockState(),hit);
            if(!onCabinet){
                int column=point.x<8?0:1;
                return atGrid(column)==null?column:-1;
            }
            var under=pick(hit);
            if(under==null)return -1;
            if(hit.getDirection()==Direction.UP){
                int lower=under.grid<0?(point.x<8?0:1):under.grid;
                if(lower>=2)return -1;
                if(grid<0)return lower==0?2:3;
                return atGrid(lower+2)==null?lower+2:-1;
            }
            if(hit.getDirection().getAxis()==getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING).getAxis())return -1;
            int adjacent=under.grid<0?(point.x<8?0:1):under.grid^1;
            return atGrid(adjacent)==null?adjacent:-1;
        }

        private Box pick(BlockHitResult hit){
            var state=getBlockState();
            for(var box:cabinets())if(handle(state,hit,box))return box;
            var point=EnergyStorage.local(state,hit);
            return grid<0?this:atGrid((point.x<8?0:1)+(point.y>8?2:0));
        }

        private void writeNeighbors(CompoundTag tag,HolderLookup.Provider access,boolean visible){
            tag.putInt("Grid",grid);
            var rows=new ListTag();
            for(var box:neighbors){
                if(box==null)continue;
                var row=new CompoundTag();
                row.putInt("Grid",box.grid);
                row.putInt("Finish",box.finish);
                if(visible)box.writeVisible(row,access);
                else box.writeContents(row,access);
                rows.add(row);
            }
            tag.put("Cabinets",rows);
        }

        private void readNeighbors(CompoundTag tag,HolderLookup.Provider access,boolean visible){
            grid=tag.contains("Grid",Tag.TAG_INT)?Math.clamp(tag.getInt("Grid"),-1,1):-1;
            var next=new Box[4];
            for(var raw:tag.getList("Cabinets",Tag.TAG_COMPOUND)){
                var row=(CompoundTag)raw;
                int index=row.getInt("Grid");
                if(index<0||index>=next.length||index==grid||next[index]!=null)continue;
                var box=neighbors[index];
                if(box==null)box=new Box(worldPosition,getBlockState(),this,index);
                if(level!=null)box.setLevel(level);
                box.finish=Math.clamp(row.getInt("Finish"),0,FINISHES-1);
                if(visible)box.readVisible(row,access);
                else box.readContents(row,access);
                next[index]=box;
            }
            System.arraycopy(next,0,neighbors,0,next.length);
        }

        @Override public void setLevel(Level level){
            super.setLevel(level);
            if(root==this)for(var box:neighbors)if(box!=null)box.setLevel(level);
        }

        boolean accessible(){return door>=.64f;}
        float position(){return door;}
        void turn(float value){
            if(!Float.isFinite(value))return;
            float next=Math.clamp(value,0f,1f);
            if(next==door)return;
            door=next;
            sync();
        }
        void sync(){
            if(root!=this){root.sync();return;}
            setChanged();
            var state=getBlockState();
            if(level!=null)level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
        }
        @Override public CompoundTag getUpdateTag(HolderLookup.Provider access){
            var tag=new CompoundTag();
            writeVisible(tag,access);
            writeNeighbors(tag,access,true);
            return tag;
        }
        private void writeVisible(CompoundTag tag,HolderLookup.Provider access){
            tag.putFloat("Door",door);
            var item=contents.getItem(0);
            if(!item.isEmpty())tag.put("VisibleItem",(FloppyItem.isFloppy(item)?FloppyItem.eraseFiles(item):item).save(access));
        }
        @Override public void handleUpdateTag(CompoundTag tag,HolderLookup.Provider access){
            readVisible(tag,access);
            readNeighbors(tag,access,true);
        }
        private void readVisible(CompoundTag tag,HolderLookup.Provider access){
            door=Math.clamp(tag.getFloat("Door"),0f,1f);
            contents.setItem(0,ItemStack.parseOptional(access,tag.getCompound("VisibleItem")));
        }
        @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket(){
            return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
        }
        @Override public void onDataPacket(net.minecraft.network.Connection connection,
                net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket packet,HolderLookup.Provider access){
            handleUpdateTag(packet.getTag(),access);
        }
        @Override public Component getDisplayName(){return UiText.component("locker.title");}
        @Override public AbstractContainerMenu createMenu(int id,Inventory inv,Player player){return new Menu(id,inv,this);}
        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider look) {
            super.saveAdditional(tag,look);
            writeContents(tag,look);
            writeNeighbors(tag,look,false);
        }
        private void writeContents(CompoundTag tag,HolderLookup.Provider look){
            if(owner!=null) tag.putUUID("Owner",owner);
            tag.putInt("Selected",selected);
            tag.putFloat("Door",door);
            if(!contents.isEmpty()) tag.put("Item",contents.getItem(0).save(look));
        }
        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider look) {
            super.loadAdditional(tag,look);
            readContents(tag,look);
            readNeighbors(tag,look,false);
        }
        private void readContents(CompoundTag tag,HolderLookup.Provider look){
            owner=tag.hasUUID("Owner")?tag.getUUID("Owner"):null;
            door=Math.clamp(tag.getFloat("Door"),0f,1f);
            selected=tag.contains("Selected")?tag.getInt("Selected"):-1;
            contents.setItem(0,ItemStack.parseOptional(look,tag.getCompound("Item")));
        }
    }

    static final class Menu extends AbstractContainerMenu {
        final DataSlot selected=DataSlot.standalone();
        private final Box box;
        Menu(int id,Inventory inv,Box box) {
            super(MENU.get(),id);
            this.box=box;
            selected.set(box==null?-1:box.selected);
            addDataSlot(selected);
            for(int i=0;i<27;i++) addSlot(new Slot(inv,9+i,15+18*(i%9),53+18*(i/9)));
            for(int i=0;i<9;i++) addSlot(new Slot(inv,i,15+18*i,121));
            for(int i=0;i<5;i++) {
                final int index=36+i;
                addSlot(new Slot(inv,index,15+18*i,157) {
                    @Override public boolean mayPlace(ItemStack stack){return false;}
                    @Override public boolean mayPickup(Player player){return false;}
                });
            }
        }
        @Override public boolean stillValid(Player player) {
            return box==null || box.attached() && player.getUUID().equals(box.owner)
                    && box.getLevel()==player.level() && box.getBlockPos().closerToCenterThan(player.position(),6);
        }
        @Override public boolean clickMenuButton(Player player,int action) {
            if(!(player instanceof ServerPlayer owner)||box==null||!stillValid(player)) return false;
            if(action==1) {choose(owner,-1);return true;}
            if(action<2||action>=43)return false;
            choose(owner,action-2);
            return true;
        }
        @Override public void clicked(int id,int button,ClickType type,Player player) {
            if(id>=0&&id<slots.size()) {
                if(player instanceof ServerPlayer owner&&stillValid(player)) choose(owner,getSlot(id).getContainerSlot());
                return;
            }
            super.clicked(id,button,type,player);
        }
        private void choose(ServerPlayer owner,int slot) {
            if(box==null)return;
            if(slot>=0){
                int other=0;
                for(var raw:bindings(owner)){
                    var entry=(CompoundTag)raw;
                    if(here(owner,box.getBlockPos(),box.number(),entry))continue;
                    if(entry.getInt("Slot")==slot){EnergyStorage.hint(owner,"locker.duplicate");return;}
                    other++;
                }
                if(other>=LIMIT){EnergyStorage.hint(owner,"locker.limit");return;}
            }
            box.selected=slot;selected.set(slot);box.setChanged();
            saveSelection(owner,owner.level().dimension(),box.getBlockPos(),box.number(),slot);
            sync(owner);
        }
        @Override public ItemStack quickMoveStack(Player player,int index){return ItemStack.EMPTY;}
    }
}
