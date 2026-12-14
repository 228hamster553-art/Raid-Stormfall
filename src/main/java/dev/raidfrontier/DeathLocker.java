package dev.raidfrontier;

import com.mojang.serialization.MapCodec;
import io.netty.buffer.ByteBuf;
import java.util.Arrays;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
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
    private static final String INDEX = "DeathLockers";
    private static final String PLACEMENTS = "PlacedDeathLockers";
    private static final int LIMIT = 3;
    private static final MapCodec<DeathLocker> CODEC = MapCodec.unit(DeathLocker::new);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidFrontier.ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU,RaidFrontier.ID);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Box>> ENTITY =
            ENTITIES.register("locker",()->BlockEntityType.Builder.of(Box::new,PowerCables.LOCKER.get()).build(null));
    static final net.neoforged.neoforge.registries.DeferredHolder<MenuType<?>,MenuType<Menu>> MENU =
            MENUS.register("locker",()->new MenuType<>((id,inv)->new Menu(id,inv,null),net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS));

    DeathLocker() { super(BlockBehaviour.Properties.of().strength(2).sound(SoundType.METAL)); }
    @Override protected MapCodec<? extends BaseEntityBlock> codec(){return CODEC;}
    @Override protected RenderShape getRenderShape(BlockState state){return RenderShape.MODEL;}
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Box(pos,state);}
    static void register(IEventBus bus){ENTITIES.register(bus);MENUS.register(bus);bus.addListener(DeathLocker::network);}

    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity entity,ItemStack stack) {
        if (entity instanceof ServerPlayer player && level.getBlockEntity(pos) instanceof Box box) {
            box.owner=player.getUUID();
            box.setChanged();
            rememberPlacement(player,pos);
        }
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player user,BlockHitResult hit) {
        if (user instanceof ServerPlayer player && level.getBlockEntity(pos) instanceof Box box) {
            if (box.owner==null){
                if (level.dimension().equals(Bunkers.KEY) && placements(player).length>=LIMIT) {
                    player.sendSystemMessage(UiText.component("locker.limit"));
                    return InteractionResult.CONSUME;
                }
                box.owner=player.getUUID();box.setChanged();
            }
            if (box.owner.equals(player.getUUID()) && player.level().dimension().equals(Bunkers.KEY)) rememberPlacement(player,pos);
            if (box.owner.equals(player.getUUID())) player.openMenu(box);
            else player.displayClientMessage(UiText.component("locker.private"),true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moved) {
        if (level instanceof ServerLevel server && !state.is(next.getBlock()) && level.getBlockEntity(pos) instanceof Box box) {
            Containers.dropContents(level,pos,box.contents);
            if (box.owner!=null) {
                var player=server.getServer().getPlayerList().getPlayer(box.owner);
                if (player!=null) {
                    index(player,pos,false);
                    var profile=PdaProfile.get(player);
                    var row=profile.player(player);
                    row.putLongArray(PLACEMENTS,Arrays.stream(row.getLongArray(PLACEMENTS)).filter(n->n!=pos.asLong()).toArray());
                    profile.setDirty();
                    sync(player);
                }
            }
        }
        super.onRemove(state,level,pos,next,moved);
    }

    static final class LockerItem extends net.minecraft.world.item.BlockItem {
        LockerItem() { super(PowerCables.LOCKER.get(), new net.minecraft.world.item.Item.Properties()); }
        @Override public InteractionResult place(net.minecraft.world.item.context.BlockPlaceContext context) {
            if (context.getPlayer() instanceof ServerPlayer player && context.getLevel().dimension().equals(Bunkers.KEY)
                    && placements(player).length >= LIMIT) {
                player.sendSystemMessage(UiText.component("locker.limit"));
                return InteractionResult.FAIL;
            }
            return super.place(context);
        }
    }

    private static long[] placements(ServerPlayer owner) {
        var row=PdaProfile.get(owner).player(owner);
        var level=owner.server.getLevel(Bunkers.KEY);
        return java.util.stream.LongStream.concat(Arrays.stream(row.getLongArray(PLACEMENTS)), Arrays.stream(row.getLongArray(INDEX)))
                .distinct().filter(raw->{
                    var pos=BlockPos.of(raw);
                    return level!=null && (!level.hasChunkAt(pos) || level.getBlockEntity(pos) instanceof Box box && owner.getUUID().equals(box.owner));
                }).toArray();
    }

    private static void rememberPlacement(ServerPlayer owner,BlockPos pos) {
        if (!owner.level().dimension().equals(Bunkers.KEY)) return;
        long[] active=placements(owner);
        if (Arrays.stream(active).anyMatch(raw->raw==pos.asLong())) return;
        long[] next=Arrays.copyOf(active,active.length+1);
        next[active.length]=pos.asLong();
        var profile=PdaProfile.get(owner);
        profile.player(owner).putLongArray(PLACEMENTS,next);
        profile.setDirty();
    }

    private static void index(ServerPlayer owner,BlockPos pos,boolean active) {
        var profile=PdaProfile.get(owner);
        var row=profile.player(owner);
        long value=pos.asLong();
        long[] old=row.getLongArray(INDEX);
        if (!active) row.putLongArray(INDEX,Arrays.stream(old).filter(n->n!=value).toArray());
        else if (Arrays.stream(old).noneMatch(n->n==value)) {
            long[] next=Arrays.copyOf(old,old.length+1);
            next[old.length]=value;
            row.putLongArray(INDEX,next);
        }
        profile.setDirty();
    }

    static void capture(ServerPlayer player) {
        ServerLevel level=player.server.getLevel(Bunkers.KEY);
        if(level==null) return;
        long[] lockers=PdaProfile.get(player).player(player).getLongArray(INDEX);
        if(lockers.length==0)return;
        var seen=new HashSet<Integer>();
        var bunkTerminal=Bunkers.terminalFor(player);
        if(bunkTerminal==null) return;
        var modules=Terminals.ownerModules(player,1);
        for(long raw:lockers) {
            var pos=BlockPos.of(raw);
            if(seen.size()>=LIMIT) break;
            if(!modules.contains(pos) || !(level.getBlockEntity(pos) instanceof Box box)
                    || !player.getUUID().equals(box.owner) || box.selected<0 || box.selected>=player.getInventory().getContainerSize()
                    || seen.contains(box.selected) || !box.contents.isEmpty()) continue;
            var stack=player.getInventory().getItem(box.selected);
            if(stack.isEmpty() || !Terminals.spend(level,bunkTerminal,5)) continue;
            box.contents.setItem(0,player.getInventory().removeItem(box.selected,1));
            seen.add(box.selected);
        }
    }

    static void sync(ServerPlayer player) {
        long mask=0;
        var level=player.server.getLevel(Bunkers.KEY);
        var row=PdaProfile.get(player).player(player);
        // Keep the selection visible after the bunker chunks unload or a player respawns.
        var flags=row.getCompound("LockerSelections");
        for(long raw:row.getLongArray(INDEX)){
            String key=Long.toString(raw);
            if(level!=null && level.hasChunkAt(BlockPos.of(raw))) {
                if(level.getBlockEntity(BlockPos.of(raw)) instanceof Box box && player.getUUID().equals(box.owner)) {
                    flags.putInt(key,box.selected);
                } else {
                    index(player,BlockPos.of(raw),false);
                    flags.remove(key);
                }
            }
            if(flags.contains(key)) {
                int slot=flags.getInt(key);
                if(slot>=0 && slot<41 && Long.bitCount(mask)<LIMIT) mask|=1L<<slot;
            }
        }
        row.put("LockerSelections",flags);
        PdaProfile.get(player).setDirty();
        PacketDistributor.sendToPlayer(player,new Selection(mask));
    }

    record Selection(long mask) implements CustomPacketPayload {
        static final Type<Selection> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID,"locker_selection"));
        static final StreamCodec<ByteBuf,Selection> CODEC=ByteBufCodecs.VAR_LONG.map(Selection::new,Selection::mask);
        @Override public Type<Selection> type(){return TYPE;}
    }
    private static void network(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Selection.TYPE,Selection.CODEC,(p,ctx)->ctx.enqueueWork(()->LockerScreen.selection(p.mask)));
    }

    static final class Box extends BlockEntity implements MenuProvider {
        UUID owner;
        int selected=-1;
        final SimpleContainer contents=new SimpleContainer(1);
        Box(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);contents.addListener(ignored->setChanged());}
        @Override public Component getDisplayName(){return UiText.component("locker.title");}
        @Override public AbstractContainerMenu createMenu(int id,Inventory inv,Player player){return new Menu(id,inv,this);}
        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider look) {
            super.saveAdditional(tag,look);
            if(owner!=null) tag.putUUID("Owner",owner);
            tag.putInt("Selected",selected);
            if(!contents.isEmpty()) tag.put("Item",contents.getItem(0).save(look));
        }
        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider look) {
            super.loadAdditional(tag,look);
            owner=tag.hasUUID("Owner")?tag.getUUID("Owner"):null;
            selected=tag.contains("Selected")?tag.getInt("Selected"):-1;
            contents.setItem(0,ItemStack.parseOptional(look,tag.getCompound("Item")));
        }
    }

    static final class Menu extends AbstractContainerMenu {
        final DataSlot armed=DataSlot.standalone(), selected=DataSlot.standalone();
        private final Box box;
        Menu(int id,Inventory inv,Box box) {
            super(MENU.get(),id);
            this.box=box;
            selected.set(box==null?-1:box.selected);
            addDataSlot(armed);addDataSlot(selected);
            addSlot(new Slot(box==null?new SimpleContainer(1):box.contents,0,124,39) {
                @Override public boolean mayPlace(ItemStack stack){return false;}
                @Override public int getMaxStackSize(){return 1;}
            });
            for(int i=0;i<27;i++) addSlot(new Slot(inv,9+i,50+18*(i%9),91+18*(i/9)));
            for(int i=0;i<9;i++) addSlot(new Slot(inv,i,50+18*i,149));
            for(int i=0;i<5;i++) {
                final int index=36+i;
                addSlot(new Slot(inv,index,85+18*i,177) {
                    @Override public boolean mayPlace(ItemStack stack){return false;}
                    @Override public boolean mayPickup(Player player){return false;}
                });
            }
        }
        @Override public boolean stillValid(Player player) {
            return box==null || !box.isRemoved() && player.getUUID().equals(box.owner)
                    && box.getBlockPos().closerToCenterThan(player.position(),6);
        }
        @Override public boolean clickMenuButton(Player player,int action) {
            if(!(player instanceof ServerPlayer owner)||box==null||!stillValid(player)) return false;
            if(action==0) {armed.set(1);return true;}
            if(action==1) {choose(owner,-1);return true;}
            if(armed.get()==0||action<2||action>=43)return false;
            choose(owner,action-2);
            return true;
        }
        @Override public void clicked(int id,int button,ClickType type,Player player) {
            if(armed.get()!=0&&id>0&&id<slots.size()) {
                if(player instanceof ServerPlayer owner&&stillValid(player)) choose(owner,getSlot(id).getContainerSlot());
                return;
            }
            super.clicked(id,button,type,player);
        }
        private void choose(ServerPlayer owner,int slot) {
            if(box==null)return;
            if (slot>=0) {
                if (!owner.level().dimension().equals(Bunkers.KEY)) {
                    owner.sendSystemMessage(UiText.component("locker.bunker_only"));
                    armed.set(0);
                    return;
                }
                var row=PdaProfile.get(owner).player(owner);
                long pos=box.getBlockPos().asLong();
                long[] already=Arrays.stream(row.getLongArray(INDEX)).filter(raw->raw!=pos).toArray();
                var selections=row.getCompound("LockerSelections");
                boolean duplicate=Arrays.stream(already).anyMatch(raw->{
                    var key=Long.toString(raw);
                    return selections.contains(key) && selections.getInt(key)==slot;
                });
                if (already.length>=LIMIT || duplicate) {
                    owner.sendSystemMessage(UiText.component(duplicate?"locker.duplicate":"locker.limit"));
                    armed.set(0);
                    return;
                }
            }
            box.selected=slot;selected.set(slot);armed.set(0);box.setChanged();
            if(owner.level().dimension().equals(Bunkers.KEY)) index(owner,box.getBlockPos(),slot>=0);
            sync(owner);
        }
        @Override public ItemStack quickMoveStack(Player player,int index) {
            if(index!=0||!stillValid(player))return ItemStack.EMPTY;
            var slot=getSlot(0);var item=slot.getItem();if(item.isEmpty())return ItemStack.EMPTY;
            var copy=item.copy();
            if(!moveItemStackTo(item,1,37,true))return ItemStack.EMPTY;
            slot.setByPlayer(ItemStack.EMPTY);
            return copy;
        }
    }
}
