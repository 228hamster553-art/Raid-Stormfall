package dev.raidstormfall;

import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class CraftQueue {
    private static final String KEY="CraftQueue";
    static final int CAPACITY=32;
    private static final int HAND=0, BENCH=1, ENGINEER=2, FAST=3;
    private static final int[] TICKS={300,200,100,40};

    public static boolean resultClick(AbstractContainerMenu menu,int index,ClickType type,net.minecraft.world.entity.player.Player user) {
        if(index!=0 || !(menu instanceof InventoryMenu || menu instanceof CraftingMenu) || !(menu.getSlot(0) instanceof ResultSlot)) return false;
        if(type!=ClickType.PICKUP && type!=ClickType.QUICK_MOVE && type!=ClickType.SWAP && type!=ClickType.THROW) return true;
        if(user instanceof ServerPlayer player && menu==player.containerMenu && player.isAlive() && !player.isSpectator())
            enqueue(player,menu,type==ClickType.QUICK_MOVE);
        return true;
    }

    public static boolean benchValid(net.minecraft.world.level.Level level,BlockPos pos,net.minecraft.world.entity.player.Player player) {
        var state=level.getBlockState(pos);
        if(state.is(Blocks.CRAFTING_TABLE)) return pos.closerToCenterThan(player.position(),3.00001);
        if(state.is(PowerCables.ENGINEERING.get())) return pos.closerToCenterThan(player.position(),5.00001);
        return false;
    }

    private static ListTag jobs(ServerPlayer player) {
        return PdaProfile.get(player).player(player).getList(KEY,Tag.TAG_COMPOUND);
    }

    private static void store(ServerPlayer player,ListTag jobs) {
        var profile=PdaProfile.get(player);
        profile.player(player).put(KEY,jobs);
        profile.setDirty();
    }

    private static void enqueue(ServerPlayer player,AbstractContainerMenu menu,boolean repeat) {
        boolean hand=menu instanceof InventoryMenu;
        BlockPos pos=hand?null:((dev.raidstormfall.mixin.CraftingAccess)menu).raidstormfall$access()
                .evaluate((level,at)->at.immutable()).orElse(null);
        int mode=HAND;
        if(!hand) {
            if(pos==null||!benchValid(player.serverLevel(),pos,player))return;
            var state=player.level().getBlockState(pos);
            if(state.is(PowerCables.ENGINEERING.get())) {
                if(!Terminals.engineeringPower(player.serverLevel(),pos,0)) {
                    player.displayClientMessage(UiText.component("craft.no_power"),true);
                    return;
                }
                mode=state.getValue(EngineeringBench.FAST)?FAST:ENGINEER;
            } else mode=BENCH;
        }
        var queue=jobs(player);
        if(queue.size()>=CAPACITY) {
            player.displayClientMessage(UiText.component("craft.full",CAPACITY),true);
            return;
        }
        int width=hand?2:3;
        ItemStack original=menu.getSlot(0).getItem().copy();
        if(original.isEmpty())return;
        while(queue.size()<CAPACITY) {
            var cells=new ArrayList<ItemStack>(width*width);
            for(int i=1;i<=width*width;i++) cells.add(menu.getSlot(i).getItem().copyWithCount(1));
            // Use one complete recipe and retain its ingredients until delivery or refund.
            var input=CraftingInput.of(width,width,cells);
            var recipe=player.server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,input,player.level()).orElse(null);
            if(recipe==null)break;
            ItemStack output=recipe.value().assemble(input,player.registryAccess());
            if(output.isEmpty()||!ItemStack.isSameItemSameComponents(original,output)||!output.isItemEnabled(player.level().enabledFeatures()))break;
            var rest=recipe.value().getRemainingItems(input);
            var job=new CompoundTag();
            job.putUUID("Id",UUID.randomUUID());
            job.putInt("Mode",mode);
            job.putInt("Ticks",TICKS[mode]);
            if(pos!=null){job.putLong("Pos",pos.asLong());job.putString("World",player.level().dimension().location().toString());}
            job.putString("Recipe",recipe.id().toString());
            job.put("Output",output.save(player.registryAccess()));
            job.put("Inputs",encode(player,cells));
            job.put("Remainders",encode(player,rest));
            for(int i=0;i<cells.size();i++) if(!cells.get(i).isEmpty()) menu.getSlot(i+1).remove(1);
            queue.add(job);
            if(!repeat)break;
        }
        store(player,queue);
        menu.broadcastChanges();
        sync(player,queue,false);
    }

    private static ListTag encode(ServerPlayer player,List<ItemStack> items) {
        var list=new ListTag();
        for(var item:items)if(!item.isEmpty())list.add(item.save(player.registryAccess()));
        return list;
    }

    static void tick(MinecraftServer server) {
        long now=server.overworld().getGameTime();
        for(var player:server.getPlayerList().getPlayers()) {
            if(!player.isAlive()||player.isSpectator())continue;
            ListTag queue=jobs(player);
            if(queue.isEmpty())continue;
            var job=queue.getCompound(0);
            int mode=job.getInt("Mode");
            int remaining=job.getInt("Ticks");
            BlockPos pos=BlockPos.of(job.getLong("Pos"));
            boolean paused=false;
            if(mode!=HAND) {
                var level=player.serverLevel();
                boolean same=job.getString("World").equals(level.dimension().location().toString());
                if(same&&level.hasChunkAt(pos)) {
                    var state=level.getBlockState(pos);
                    if(!(mode==BENCH?state.is(Blocks.CRAFTING_TABLE):state.is(PowerCables.ENGINEERING.get()))) {
                        queue.remove(0);store(player,queue);
                        give(player,job.getList("Inputs",Tag.TAG_COMPOUND));
                        sync(player,queue,false);
                        continue;
                    }
                }
                paused=paused(player,job);
            }
            if(paused) {
                if(now%20==0) sync(player,queue,true);
                continue;
            }
            if(remaining>1) {
                job.putInt("Ticks",remaining-1);
                PdaProfile.get(player).setDirty();
                if(now%10==0)sync(player,queue,false);
                continue;
            }
            if(mode==FAST&&!Terminals.engineeringPower(player.serverLevel(),pos,1)) {
                if(now%20==0) sync(player,queue,true);
                continue;
            }
            var output=ItemStack.parseOptional(player.registryAccess(),job.getCompound("Output"));
            queue.remove(0);
            store(player,queue);
            if(!output.isEmpty()) {
                output.onCraftedBy(player.level(),player,output.getCount());
                var recipe=ResourceLocation.tryParse(job.getString("Recipe"));
                if(recipe!=null) player.server.getRecipeManager().byKey(recipe).ifPresent(r->player.awardRecipes(List.of(r)));
                player.getInventory().placeItemBackInInventory(output);
            }
            give(player,job.getList("Remainders",Tag.TAG_COMPOUND));
            sync(player,queue,false);
        }
    }

    private static void give(ServerPlayer player,ListTag items) {
        for(Tag item:items) {
            var stack=ItemStack.parseOptional(player.registryAccess(),(CompoundTag)item);
            if(!stack.isEmpty())player.getInventory().placeItemBackInInventory(stack);
        }
    }

    static void login(ServerPlayer player){sync(player,jobs(player),false);}
    static void cancel(ServerPlayer player) {
        var queue=jobs(player);
        store(player,new ListTag());
        for(Tag job:queue)give(player,((CompoundTag)job).getList("Inputs",Tag.TAG_COMPOUND));
        sync(player,new ListTag(),false);
    }

    private static void sync(ServerPlayer player,ListTag queue,boolean paused) {
        PacketDistributor.sendToPlayer(player,new Status(queue.size(),queue.isEmpty()?0:queue.getCompound(0).getInt("Ticks"),paused));
    }


    private static boolean paused(ServerPlayer player,CompoundTag job) {
        int mode=job.getInt("Mode");
        if(mode==HAND)return false;
        BlockPos pos=BlockPos.of(job.getLong("Pos"));
        var level=player.serverLevel();
        return !job.getString("World").equals(level.dimension().location().toString())
                ||!level.hasChunkAt(pos)||!benchValid(level,pos,player)
                ||mode>=ENGINEER&&!Terminals.engineeringPower(level,pos,0);
    }

    private static void manage(ServerPlayer player,Manage packet) {
        if(!player.isAlive()||player.isSpectator()
                ||!(player.containerMenu instanceof InventoryMenu||player.containerMenu instanceof CraftingMenu)) return;
        var queue=jobs(player);
        if(packet.cancel().isEmpty()) {
            long now=player.server.overworld().getGameTime();
            var data=player.getPersistentData();
            if(now<data.getLong("CraftQueueViewAfter"))return;
            data.putLong("CraftQueueViewAfter",now+5);
        } else {
            UUID id;
            try { id=UUID.fromString(packet.cancel()); } catch(IllegalArgumentException ignored) { return; }
            for(int i=0;i<queue.size();i++) {
                var job=queue.getCompound(i);
                if(!job.hasUUID("Id")||!id.equals(job.getUUID("Id")))continue;
                queue.remove(i);
                store(player,queue);
                give(player,job.getList("Inputs",Tag.TAG_COMPOUND));
                sync(player,queue,!queue.isEmpty()&&paused(player,queue.getCompound(0)));
                break;
            }
        }
        sendView(player,queue);
    }

    private static void sendView(ServerPlayer player,ListTag queue) {
        var list=new ArrayList<Entry>(queue.size());
        boolean migrated=false;
        for(int i=0;i<queue.size()&&i<CAPACITY;i++) {
            var job=queue.getCompound(i);
            if(!job.hasUUID("Id")) {
                job.putUUID("Id",UUID.randomUUID());
                migrated=true;
            }
            var output=ItemStack.parseOptional(player.registryAccess(),job.getCompound("Output"));
            boolean custom=output.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)
                    ||output.has(net.minecraft.core.component.DataComponents.ITEM_NAME);
            String name=custom?output.getHoverName().getString():"";
            if(name.length()>128) name=name.substring(0,128);
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(output.getItem());
            list.add(new Entry(job.getUUID("Id"),item,name,output.getCount(),
                    Math.clamp(job.getInt("Mode"),HAND,FAST),Math.max(0,job.getInt("Ticks"))));
        }
        if(migrated)store(player,queue);
        PacketDistributor.sendToPlayer(player,new View(list,!queue.isEmpty()&&paused(player,queue.getCompound(0))));
    }

    record Manage(String cancel) implements CustomPacketPayload {
        static final Type<Manage> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"craft_manage"));
        static final StreamCodec<ByteBuf,Manage> CODEC=ByteBufCodecs.stringUtf8(36).map(Manage::new,Manage::cancel);
        @Override public Type<Manage> type(){return TYPE;}
    }

    record Entry(UUID id,ResourceLocation item,String name,int count,int mode,int remaining) {
        static final StreamCodec<ByteBuf,Entry> CODEC=StreamCodec.composite(
                net.minecraft.core.UUIDUtil.STREAM_CODEC,Entry::id,ResourceLocation.STREAM_CODEC,Entry::item,
                ByteBufCodecs.stringUtf8(128),Entry::name,ByteBufCodecs.VAR_INT,Entry::count,
                ByteBufCodecs.VAR_INT,Entry::mode,ByteBufCodecs.VAR_INT,Entry::remaining,Entry::new);
    }

    record View(List<Entry> entries,boolean paused) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"craft_view"));
        static final StreamCodec<ByteBuf,View> CODEC=StreamCodec.composite(Entry.CODEC.apply(ByteBufCodecs.list(CAPACITY)),
                View::entries,ByteBufCodecs.BOOL,View::paused,View::new);
        @Override public Type<View> type(){return TYPE;}
    }

    record Status(int jobs,int remaining,boolean paused) implements CustomPacketPayload {
        static final Type<Status> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"craft_queue"));
        static final StreamCodec<ByteBuf,Status> CODEC=StreamCodec.composite(ByteBufCodecs.VAR_INT,Status::jobs,
                ByteBufCodecs.VAR_INT,Status::remaining,ByteBufCodecs.BOOL,Status::paused,Status::new);
        @Override public Type<Status> type(){return TYPE;}
    }
    static void network(RegisterPayloadHandlersEvent event) {
        var packets=event.registrar("1");
        packets.playToClient(Status.TYPE,Status.CODEC,(p,ctx)->LockerScreen.craftStatus(p));
        packets.playToClient(View.TYPE,View.CODEC,(p,ctx)->CraftQueuePanel.receive(p));
        packets.playToServer(Manage.TYPE,Manage.CODEC,(p,ctx)->{
            if(ctx.player() instanceof ServerPlayer player)manage(player,p);
        });
    }
    static void commands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("craftqueue")
                .then(net.minecraft.commands.Commands.literal("cancel").executes(c->{cancel(c.getSource().getPlayerOrException());return 1;})));
    }
}
