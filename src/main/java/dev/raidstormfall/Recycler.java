package dev.raidstormfall;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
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
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class Recycler extends BaseEntityBlock {
    private static final MapCodec<Recycler> CODEC=MapCodec.unit(Recycler::new);
    private static final DirectionProperty FACING=BlockStateProperties.HORIZONTAL_FACING;
    private static final BooleanProperty RIGHT=BooleanProperty.create("right");
    static final int INPUTS=18, DURATION=50;
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidStormfall.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidStormfall.ID);
    private static final DeferredRegister<MenuType<?>> MENUS=DeferredRegister.create(Registries.MENU,RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<Recycler> BLOCK=BLOCKS.register("recycler",Recycler::new);
    static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.BlockItem> ITEM=ITEMS.registerSimpleBlockItem(BLOCK);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Machine>> ENTITY=
            ENTITIES.register("recycler",()->BlockEntityType.Builder.of(Machine::new,BLOCK.get()).build(null));
    static final net.neoforged.neoforge.registries.DeferredHolder<MenuType<?>,MenuType<Menu>> MENU=
            MENUS.register("recycler",()->new MenuType<>((id,inv)->new Menu(id,inv,null),net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS));

    static void register(IEventBus bus){BLOCKS.register(bus);ITEMS.register(bus);ENTITIES.register(bus);MENUS.register(bus);}
    Recycler(){
        super(BlockBehaviour.Properties.of().strength(2.5F).sound(SoundType.METAL)
                .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK));
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(RIGHT,false));
    }
    @Override protected MapCodec<? extends BaseEntityBlock> codec(){return CODEC;}
    @Override protected RenderShape getRenderShape(BlockState state){return RenderShape.MODEL;}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){builder.add(FACING,RIGHT);}
    static BlockPos main(BlockState state,BlockPos pos){
        return state.getValue(RIGHT)?pos.relative(state.getValue(FACING).getCounterClockWise()):pos;
    }
    private static BlockPos other(BlockState state,BlockPos pos){
        return pos.relative(state.getValue(RIGHT)?state.getValue(FACING).getCounterClockWise():state.getValue(FACING).getClockWise());
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState first=defaultBlockState().setValue(FACING,context.getHorizontalDirection().getOpposite());
        BlockPos second=other(first,context.getClickedPos());
        Level level=context.getLevel();
        return level.isInWorldBounds(second)&&level.getWorldBorder().isWithinBounds(second)
                &&(context.getPlayer()==null||context.getPlayer().mayUseItemAt(second,context.getClickedFace(),context.getItemInHand()))
                &&(level.getBlockState(second).isAir()||level.getBlockState(second).is(PowerCables.WIRE.get()))
                &&level.isUnobstructed(first,second,CollisionContext.empty())?first:null;
    }
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity placer,ItemStack stack) {
        if(!level.isClientSide)level.setBlock(other(state,pos),state.setValue(RIGHT,true),Block.UPDATE_ALL);
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return state.getValue(RIGHT)?null:new Machine(pos,state);}
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player user,BlockHitResult hit) {
        if(user instanceof ServerPlayer player && level.getBlockEntity(main(state,pos)) instanceof Machine machine) {
            if(BunkerPanel.useDevice(player,machine.getBlockPos(),true)) player.openMenu(machine);
            else BunkerPanel.hint(player,"module.denied");
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moving) {
        if(!state.is(next.getBlock())&&!level.isClientSide) {
            if(level.getBlockEntity(pos) instanceof Machine machine) Containers.dropContents(level,pos,machine.items);
            BlockPos neighbor=other(state,pos);
            var pair=level.getBlockState(neighbor);
            if(pair.is(this)&&pair.getValue(RIGHT)!=state.getValue(RIGHT)&&pair.getValue(FACING)==state.getValue(FACING))
                level.removeBlock(neighbor,false);
        }
        super.onRemove(state,level,pos,next,moving);
    }

    static final int GRID=0, STOP=1, MANUAL=2;

    static int yield(SimpleContainer items) { return Recycler.yield(items,false); }

    static int yield(SimpleContainer items,boolean manual) {
        long value=0;
        for(int i=0;i<INPUTS;i++) {
            var stack=items.getItem(i);
            value+=(long)BunkerEconomy.salvage(stack)*stack.getCount();
        }
        return (int)Math.min(BunkerEconomy.LIMIT,manual?value/2:value);
    }

    static int chargeCost(SimpleContainer items) {
        int stacks=0;
        for(int i=0;i<INPUTS;i++)if(BunkerEconomy.salvage(items.getItem(i))>0)stacks++;
        return stacks;
    }

    static final class Machine extends BlockEntity implements MenuProvider {
        final SimpleContainer items=new SimpleContainer(INPUTS+1);
        Menu operator;
        Machine(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);items.addListener(ignored->setChanged());}
        @Override public Component getDisplayName(){return UiText.component("economy.recycler");}
        @Override public AbstractContainerMenu createMenu(int id,Inventory inv,Player player){return new Menu(id,inv,this);}
        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider look) {
            super.saveAdditional(tag,look);
            for(int i=0;i<items.getContainerSize();i++) if(!items.getItem(i).isEmpty())tag.put("Stack"+i,items.getItem(i).save(look));
        }
        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider look) {
            super.loadAdditional(tag,look);
            for(int i=0;i<items.getContainerSize();i++)items.setItem(i,ItemStack.parseOptional(look,tag.getCompound("Stack"+i)));
        }
    }

    static final class Menu extends AbstractContainerMenu {
        final DataSlot progress=DataSlot.standalone(), powered=DataSlot.standalone();
        final SimpleContainer contents;
        private final Machine machine;
        private final Player player;
        private long holdingUntil,lastTick=-1;
        private boolean manual;
        Menu(int id,Inventory inv,Machine machine){
            super(MENU.get(),id);
            this.machine=machine;
            player=inv.player;
            contents=machine==null?new SimpleContainer(INPUTS+1):machine.items;
            addDataSlot(progress);addDataSlot(powered);
            for(int i=0;i<INPUTS;i++)addSlot(new Slot(contents,i,16+i%9*18,23+i/9*18){
                @Override public boolean mayPlace(ItemStack stack){return !BunkerEconomy.isMoney(stack);}
            });
            addSlot(new Slot(contents,INPUTS,88,68){
                @Override public boolean mayPlace(ItemStack stack){return false;}
            });
            for(int i=0;i<27;i++)addSlot(new Slot(inv,9+i,16+i%9*18,133+i/9*18));
            for(int i=0;i<9;i++)addSlot(new Slot(inv,i,16+i*18,191));
        }
        @Override public boolean stillValid(Player player){
            return machine==null || !machine.isRemoved()&&player.level()==machine.getLevel()
                    &&machine.getBlockPos().closerToCenterThan(player.position(),7)
                    &&(!(player instanceof ServerPlayer owner)||BunkerPanel.useDevice(owner,machine.getBlockPos(),false));
        }
        @Override public boolean clickMenuButton(Player player,int id){
            if(machine==null||!(player instanceof ServerPlayer owner)||!stillValid(player))return false;
            if(id==STOP){
                holdingUntil=0;
                if(machine.operator==this){
                    progress.set(0);
                    machine.operator=null;
                }
                return true;
            }
            if((id!=GRID&&id!=MANUAL)||machine.operator!=null&&machine.operator!=this)return false;
            boolean requestedManual=id==MANUAL;
            if(machine.operator!=this||requestedManual!=manual)progress.set(0);
            manual=requestedManual;
            machine.operator=this;
            holdingUntil=owner.serverLevel().getGameTime()+8;
            return true;
        }
        @Override public void broadcastChanges(){
            if(machine!=null&&player instanceof ServerPlayer owner&&stillValid(owner)){
                long now=owner.serverLevel().getGameTime();
                if(now!=lastTick){
                    lastTick=now;
                    int charge=Terminals.recyclerCharge(owner.serverLevel(),machine.getBlockPos());
                    int cost=chargeCost(contents);
                    powered.set(charge==0?0:charge<cost?2:1);
                    if(machine.operator==this){
                        int value=Recycler.yield(contents,manual),existing=BunkerEconomy.value(contents.getItem(INPUTS));
                        if(now>=holdingUntil||!manual&&charge<cost||value==0||value>BunkerEconomy.LIMIT-existing){
                            progress.set(0);
                            machine.operator=null;
                        } else {
                            progress.set(progress.get()+1);
                            if(progress.get()>=DURATION){
                                if(!manual&&!Terminals.spendRecycler(owner.serverLevel(),machine.getBlockPos(),cost)){
                                    progress.set(0);
                                    machine.operator=null;
                                    powered.set(2);
                                    super.broadcastChanges();
                                    return;
                                }
                                for(int i=0;i<INPUTS;i++)if(BunkerEconomy.salvage(contents.getItem(i))>0)contents.removeItemNoUpdate(i);
                                contents.setItem(INPUTS,BunkerEconomy.credit(existing+value));
                                progress.set(0);
                            }
                        }
                    }
                }
            }
            super.broadcastChanges();
        }
        @Override public void removed(Player player){
            if(machine!=null&&machine.operator==this)machine.operator=null;
            super.removed(player);
        }
        @Override public ItemStack quickMoveStack(Player player,int index){
            if(index<0||index>=slots.size())return ItemStack.EMPTY;
            Slot slot=slots.get(index);
            var item=slot.getItem();
            if(item.isEmpty())return ItemStack.EMPTY;
            var copy=item.copy();
            boolean moved=index<=INPUTS?moveItemStackTo(item,INPUTS+1,slots.size(),true):moveItemStackTo(item,0,INPUTS,false);
            if(!moved)return ItemStack.EMPTY;
            if(item.isEmpty())slot.setByPlayer(ItemStack.EMPTY);else slot.setChanged();
            slot.onTake(player,item);
            return copy;
        }
    }
}
