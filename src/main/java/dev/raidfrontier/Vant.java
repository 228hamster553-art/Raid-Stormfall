package dev.raidfrontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

final class Vant extends SavedData {
    static final int CAPACITY=10_000, BAYS=8, MAX_SIZE=584;
    private static final String PROFILE="Vant";
    private static final String UNGROUPED="ungrouped";
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidFrontier.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidFrontier.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidFrontier.ID);
    private static final DeferredRegister<CreativeModeTab> TABS=DeferredRegister.create(Registries.CREATIVE_MODE_TAB,RaidFrontier.ID);

    static final net.neoforged.neoforge.registries.DeferredBlock<Computer> COMPUTER=BLOCKS.register("vant",Computer::new);
    private static final net.neoforged.neoforge.registries.DeferredHolder<Item,net.minecraft.world.item.BlockItem> COMPUTER_ITEM=ITEMS.registerSimpleBlockItem(COMPUTER);
    static final net.neoforged.neoforge.registries.DeferredItem<Item> DATA=ITEMS.registerSimpleItem("vant_data_cd",new Item.Properties().stacksTo(1));
    static final net.neoforged.neoforge.registries.DeferredItem<Item> CREDIT=ITEMS.registerSimpleItem("vant_credit_cd",new Item.Properties().stacksTo(1));
    private static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Machine>> ENTITY=
            ENTITIES.register("vant",()->BlockEntityType.Builder.of(Machine::new,COMPUTER.get()).build(null));
    static final net.neoforged.neoforge.registries.DeferredHolder<CreativeModeTab,CreativeModeTab> TAB=TABS.register("vant_disks",()->
            CreativeModeTab.builder().title(UiText.component("vant.tab")).icon(()->new ItemStack(DATA.get()))
                    .displayItems((parameters,output)->{
                        output.accept(CREDIT.get());
                        for(Tag entry:Vant.clientCatalog)output.accept(disk((CompoundTag)entry));
                    }).build());
    private static ListTag clientCatalog=new ListTag();
    private static final Factory<Vant> FACTORY=new Factory<>(Vant::new,Vant::load,null);
    private final Map<UUID,Viewer> viewers=new HashMap<>();
    private final CompoundTag catalog=new CompoundTag();
    private final CompoundTag terminalCodes=new CompoundTag();
    private static final String CODE_ALPHABET="23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private record Viewer(long token,ServerLevel level,BlockPos pos,boolean admin,Discovery discovery,VantWorkspace.Session security){}
    private static final class Discovery {
        int revision=-1, startingRevision, duration, count;
        long ready;
        String completedName="", inspected="";

        boolean scanned(Machine machine){return revision==machine.revision;}
    }
    private static final int CATALOG_LIMIT=128;

    static void register(IEventBus bus){
        BLOCKS.register(bus);ITEMS.register(bus);ENTITIES.register(bus);TABS.register(bus);
        bus.addListener(Vant::network);
    }

    private static Vant get(MinecraftServer server){
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY,"raidfrontier_vant");
    }
    private static Vant load(CompoundTag tag,HolderLookup.Provider access){
        var result=new Vant();
        result.catalog.merge(tag.getCompound("Catalog"));
        result.terminalCodes.merge(tag.getCompound("TerminalCodes"));
        return result;
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider access){
        tag.put("Catalog",catalog.copy());
        tag.put("TerminalCodes",terminalCodes.copy());
        return tag;
    }

    private static CompoundTag branch(CompoundTag root,String key){
        if(!root.contains(key,Tag.TAG_COMPOUND))root.put(key,new CompoundTag());
        return root.getCompound(key);
    }
    private static CompoundTag profile(ServerPlayer player){
        return branch(PdaProfile.get(player).player(player),PROFILE);
    }
    private static void dirty(ServerPlayer player){PdaProfile.get(player).setDirty();}
    private static long now(ServerPlayer player){return player.server.overworld().getGameTime();}

    private static ListTag list(CompoundTag root){
        var rows=new ListTag();
        for(String key:root.getAllKeys().stream().sorted().toList())rows.add(root.getCompound(key).copy());
        return rows;
    }
    static void login(ServerPlayer player){
        get(player.server).sendCatalog(player);
    }
    static void logout(ServerPlayer player){get(player.server).viewers.remove(player.getUUID());}
    static void creativeDiscs(Consumer<ItemStack> output){
        for(Tag item:clientCatalog)output.accept(disk((CompoundTag)item));
    }

    record Destination(ServerLevel level,BlockPos pos){}

    static boolean hasTerminalCode(MinecraftServer server,String code){
        return get(server).terminalCodes.contains(code);
    }

    static ListTag knownCodes(MinecraftServer server){
        var rows=new ListTag();
        for(String code:get(server).terminalCodes.getAllKeys().stream().sorted().toList())
            rows.add(net.minecraft.nbt.StringTag.valueOf(code));
        return rows;
    }

    static Destination destination(MinecraftServer server,String code){
        String address=get(server).terminalCodes.getString(code);
        int separator=address.lastIndexOf(':');
        if(separator<0)return null;
        var dimension=ResourceLocation.tryParse(address.substring(0,separator));
        if(dimension==null)return null;
        var level=server.getLevel(net.minecraft.resources.ResourceKey.create(Registries.DIMENSION,dimension));
        if(level==null)return null;
        BlockPos pos;
        try{pos=BlockPos.of(Long.parseLong(address.substring(separator+1)));}
        catch(NumberFormatException error){return null;}
        if(!level.getWorldBorder().isWithinBounds(pos))return null;
        level.getChunkAt(pos);
        if(!(level.getBlockEntity(pos) instanceof Machine unit)||!code.equals(unit.terminalCode))return null;
        return new Destination(level,pos);
    }

    private static String address(BlockEntity block){
        return block.getLevel().dimension().location()+":"+block.getBlockPos().asLong();
    }

    private void removeTerminalCode(Machine machine){
        String code=machine.terminalCode;
        if(!code.isEmpty()&&terminalCodes.getString(code).equals(address(machine))){
            terminalCodes.remove(code);
            setDirty();
        }
    }

    private String terminalCode(Machine machine){
        String address=address(machine);
        String code=machine.terminalCode;
        if(!code.isEmpty()&&(!terminalCodes.contains(code)||terminalCodes.getString(code).equals(address))){
            if(!terminalCodes.contains(code)){
                terminalCodes.putString(code,address);
                setDirty();
            }
            return code;
        }
        var random=java.util.concurrent.ThreadLocalRandom.current();
        do {
            StringBuilder generated=new StringBuilder("UESC-");
            for(int index=0;index<6;index++){
                if(index==3)generated.append('-');
                generated.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
            }
            code=generated.toString();
        }while(terminalCodes.contains(code));
        machine.terminalCode=code;
        machine.setChanged();
        terminalCodes.putString(code,address);
        setDirty();
        return code;
    }

    private static void log(ServerPlayer player,Machine machine,String event,String detail){
        VantWorkspace.log(workspace(machine),now(player),event,detail);
        machine.setChanged();
    }

    private void sendCatalog(ServerPlayer player){
        var tag=new CompoundTag();
        tag.put("Catalog",list(catalog));
        PacketDistributor.sendToPlayer(player,new View(tag));
    }
    static void clientCatalog(ListTag rows){clientCatalog=rows;}
    static void resetClientCatalog(){clientCatalog=new ListTag();}
    private static boolean isDisc(ItemStack stack){return stack.is(DATA.get())||stack.is(CREDIT.get());}
    private static CompoundTag data(ItemStack stack){
        return stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
    }
    private static ItemStack disk(CompoundTag row){
        var stack=new ItemStack(row.getBoolean("Credit")?CREDIT.get():DATA.get());
        stack.set(DataComponents.CUSTOM_NAME,Component.literal(row.getString("Name")));
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->{
            tag.putString("Id",row.getString("Id"));
            if(row.getBoolean("Credit"))tag.putInt("Value",row.getInt("Value"));
        });
        return stack;
    }
    private static String mount(ItemStack stack){return data(stack).getString("Mount");}
    private static void assignMount(ItemStack stack){
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.putString("Mount",UUID.randomUUID().toString()));
    }
    private static CompoundTag workspace(Machine machine){return branch(machine.desktop,"Workspace");}
    private static void migrate(ServerPlayer player,Machine machine){
        var profile=profile(player);
        if(profile.getBoolean("DesktopMigrated"))return;
        // Versions before 0.17.23 kept these entries in the player's profile.
        for(String key:List.of("Files","Products","Layout","Credits","Deliveries")){
            Tag entry=profile.get(key);
            if(entry!=null&&!machine.desktop.contains(key))machine.desktop.put(key,entry.copy());
            profile.remove(key);
        }
        profile.putBoolean("DesktopMigrated",true);
        dirty(player);
        machine.setChanged();
    }
    private static void forgetMount(Machine machine,ItemStack stack){
        var mount=mount(stack);
        branch(workspace(machine),"DiskFolders").remove(mount);
        branch(machine.desktop,"Layout").remove("mount-"+mount);
        machine.setChanged();
    }

    private static int value(ItemStack stack){return stack.is(CREDIT.get())?Math.clamp(data(stack).getInt("Value"),0,CAPACITY):0;}
    private static void value(ItemStack stack,int amount){
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.putInt("Value",amount));
    }

    static final class Computer extends Block implements EntityBlock {
        Computer(){
            super(BlockBehaviour.Properties.of().strength(3).sound(SoundType.METAL));
            registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,net.minecraft.core.Direction.NORTH));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
            builder.add(BlockStateProperties.HORIZONTAL_FACING);
        }
        @Override public BlockState getStateForPlacement(BlockPlaceContext context){
            return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,context.getHorizontalDirection().getOpposite());
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Machine(pos,state);}
        @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity entity,ItemStack stack){
            if(entity instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine){
                machine.owner=player.getUUID();
                get(player.server).terminalCode(machine);
                machine.setChanged();
            }
        }
        @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,Player user,InteractionHand hand,BlockHitResult hit){
            if(!isDisc(stack))return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine){
                if(!machine.claim(player))notice(player,"denied");
                else if(stack.is(DATA.get())&&!data(stack).getString("Id").isEmpty()
                        &&!get(player.server).catalog.contains(data(stack).getString("Id")))notice(player,"invalid_disk");
                else if(machine.disks.size()>=BAYS)notice(player,"full");
                else{
                    var inserted=stack.copyWithCount(1);
                    assignMount(inserted);
                    machine.disks.add(inserted);
                    machine.revision++;
                    if(!player.isCreative())stack.shrink(1);
                    log(player,machine,"insert",inserted.getHoverName().getString());
                    notice(player,"inserted");
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player user,BlockHitResult hit){
            if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine){
                if(machine.claim(player))get(player.server).open(player,pos,false);
                else notice(player,"denied");
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState replacement,boolean moving){
            if(!state.is(replacement.getBlock())&&level instanceof ServerLevel world&&level.getBlockEntity(pos) instanceof Machine machine){
                get(world.getServer()).removeTerminalCode(machine);
                for(var stack:machine.disks)Block.popResource(level,pos,stack);
                machine.disks.clear();
            }
            super.onRemove(state,level,pos,replacement,moving);
        }
    }

    static final class Machine extends BlockEntity {
        private UUID owner;
        private String terminalCode="";
        private final CompoundTag desktop=new CompoundTag();
        private final List<ItemStack> disks=new ArrayList<>();
        private long ready;
        private int pendingSlot=-1, duration, revision;
        private String operation="";
        Machine(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);}
        @Override public void onLoad(){
            super.onLoad();
            if(getLevel() instanceof ServerLevel world&&world.getServer().overworld()!=null)
                get(world.getServer()).terminalCode(this);
        }

        boolean claim(ServerPlayer player){
            if(owner==null){owner=player.getUUID();setChanged();}
            return owner.equals(player.getUUID());
        }
        boolean owns(ServerPlayer player){return player.getUUID().equals(owner);}
        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.saveAdditional(tag,access);
            if(owner!=null)tag.putUUID("Owner",owner);
            var contents=new ListTag();
            for(ItemStack item:disks)contents.add(item.save(access));
            tag.put("Disks",contents);
            tag.put("Desktop",desktop.copy());
            if(!terminalCode.isEmpty())tag.putString("TerminalCode",terminalCode);
            tag.putLong("Ready",ready);
            tag.putInt("Duration",duration);
            tag.putInt("Slot",pendingSlot);
            tag.putString("Operation",operation);
        }
        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.loadAdditional(tag,access);
            owner=tag.hasUUID("Owner")?tag.getUUID("Owner"):null;
            disks.clear();
            for(String key:List.copyOf(desktop.getAllKeys()))desktop.remove(key);
            desktop.merge(tag.getCompound("Desktop"));
            terminalCode=tag.getString("TerminalCode");
            for(Tag raw:tag.getList("Disks",Tag.TAG_COMPOUND))
                ItemStack.parse(access,raw).filter(Vant::isDisc).ifPresent(stack->{
                    if(mount(stack).isEmpty())assignMount(stack);
                    if(disks.size()<BAYS)disks.add(stack);
                });
            ready=tag.getLong("Ready");
            pendingSlot=tag.getInt("Slot");
            operation=tag.getString("Operation");
            duration=tag.contains("Duration")?tag.getInt("Duration"):operation.equals("eject")?60:100;
            if(pendingSlot<0||pendingSlot>=disks.size())ready=0;
        }
    }

    private static void notice(ServerPlayer player,String message){
        HudNotices.send(player,UiText.component("vant."+message));
    }
    private void open(ServerPlayer player,BlockPos pos,boolean admin){
        player.closeContainer();
        var viewer=new Viewer(player.getRandom().nextLong(),player.serverLevel(),pos==null?null:pos.immutable(),admin,new Discovery(),new VantWorkspace.Session());
        viewers.put(player.getUUID(),viewer);
        send(player,viewer,true,"");
    }
    private static Machine machine(ServerPlayer player,Viewer viewer){
        if(viewer.admin()||player.serverLevel()!=viewer.level()||!player.isAlive()||player.isSpectator()||Knockout.down(player)
                ||!viewer.pos().closerToCenterThan(player.position(),7)||!viewer.level().hasChunkAt(viewer.pos()))return null;
        return viewer.level().getBlockEntity(viewer.pos()) instanceof Machine machine&&machine.owns(player)?machine:null;
    }

    static String folder(String name){return name.replaceAll("[/\\\\\\p{Cntrl}]","_").strip();}
    private static String path(String folder,String id){
        return "/terrain/"+folder+"/"+id+".txt";
    }
    private static CompoundTag liveLocation(RaidLocations locations,CompoundTag file){
        var found=locations.find(file.getString("Id"));
        return found!=null&&file.hasUUID("AccessId")&&found.getUUID("AccessId").equals(file.getUUID("AccessId"))?found:null;
    }

    private ListTag recordLocations(ServerPlayer player,CompoundTag definition){
        var files=new ListTag();
        var locations=RaidLocations.get(player.server);
        var aliases=definition.getCompound("Groups");
        for(Tag raw:locations.zoneOptions(player)){
            var location=(CompoundTag)raw;
            String group=location.getString("Group"),key=RaidLocations.key(group);
            if(definition.getString("Location").equals(location.getString("Id"))
                    &&definition.hasUUID("LocationAccess")&&definition.getUUID("LocationAccess").equals(location.getUUID("AccessId"))
                    ||!key.isEmpty()&&aliases.contains(key)){
                var file=location.copy();
                String folderName=aliases.contains(key)?aliases.getString(key):group.isBlank()?UNGROUPED:folder(group);
                file.putString("Folder",folderName);
                file.putString("Path",path(folderName,location.getString("Id")));
                files.add(file);
            }
        }
        return files;
    }

    private static int size(CompoundTag definition,int locations){
        return 36+locations*4+definition.getList("Products",Tag.TAG_STRING).size()*16;
    }
    private static BunkerEconomy.Product product(String key){
        try{return BunkerEconomy.Product.valueOf(key);}catch(IllegalArgumentException error){return null;}
    }
    private static ListTag products(){
        var result=new ListTag();
        for(var product:BunkerEconomy.Product.values()){
            var row=new CompoundTag();
            row.putString("Id",product.name());
            row.putString("Item",net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(product.item()).toString());
            row.putInt("Cost",product.cost);
            row.putInt("Count",product.count);
            result.add(row);
        }
        return result;
    }

    private String create(ServerPlayer player,CompoundTag request){
        String name=folder(request.getString("Name"));
        if(name.isBlank()||name.length()>48)return "invalid_name";
        boolean credit=request.getBoolean("Credit");
        if(catalog.size()>=CATALOG_LIMIT)return "catalog_full";
        var row=new CompoundTag();
        row.putString("Id",UUID.randomUUID().toString());
        row.putString("Name",name);
        row.putBoolean("Credit",credit);
        if(credit){
            int amount=request.getInt("Value");
            if(amount<0||amount>CAPACITY)return "invalid_amount";
            row.putInt("Value",amount);
        }else{
            var locations=RaidLocations.get(player.server);
            String location=request.getString("Location");
            if(!location.isEmpty()){
                var found=locations.find(location);
                if(found==null)return "invalid_path";
                row.putString("Location",location);
                row.putUUID("LocationAccess",found.getUUID("AccessId"));
            }
            var aliases=new CompoundTag();
            for(String key:request.getCompound("Groups").getAllKeys()){
                var group=locations.findGroup(key);
                if(group==null)return "invalid_path";
                String alias=folder(request.getCompound("Groups").getString(key));
                if(alias.isBlank())alias=folder(group.getString("Name"));
                if(alias.length()>48)return "invalid_name";
                aliases.putString(key,alias);
            }
            row.put("Groups",aliases);
            var selected=new ListTag();
            var unique=new HashSet<String>();
            for(Tag raw:request.getList("Products",Tag.TAG_STRING)){
                if(product(raw.getAsString())==null)return "invalid_disk";
                if(unique.add(raw.getAsString()))selected.add(raw.copy());
            }
            row.put("Products",selected);
            int files=recordLocations(player,row).size();
            if(files==0&&selected.isEmpty())return "empty_disk";
            if(size(row,files)>MAX_SIZE)return "too_large";
        }
        catalog.put(row.getString("Id"),row);
        setDirty();
        player.getInventory().placeItemBackInInventory(disk(row));
        for(var online:player.server.getPlayerList().getPlayers())sendCatalog(online);
        return "created";
    }

    private String finish(ServerPlayer player,Machine machine,Discovery scan){
        if(scan.ready>0&&scan.ready<=now(player)){
            scan.ready=0;
            if(scan.startingRevision!=machine.revision)return "scan_changed";
            scan.revision=machine.revision;
            scan.count=machine.disks.size();
            log(player,machine,"scan",Integer.toString(scan.count));
            return "scanned";
        }
        if(machine.ready<=0||machine.ready>now(player))return "";
        int slot=machine.pendingSlot;
        String action=machine.operation;
        machine.ready=0;machine.pendingSlot=-1;machine.operation="";
        machine.setChanged();
        if(slot<0||slot>=machine.disks.size())return "invalid_disk";
        var stack=machine.disks.get(slot);
        scan.completedName=stack.getHoverName().getString();
        if(action.equals("eject")){
            forgetMount(machine,stack);
            player.getInventory().placeItemBackInInventory(machine.disks.remove(slot));
            updateScanAfterRemoval(machine,scan);
            log(player,machine,"eject",scan.completedName);
            return "ejected";
        }
        var id=data(stack).getString("Id");
        var disk=catalog.getCompound(id);
        var files=recordLocations(player,disk);
        if(!stack.is(DATA.get())||disk.isEmpty()||size(disk,files.size())>MAX_SIZE
                ||files.isEmpty()&&disk.getList("Products",Tag.TAG_STRING).isEmpty())return "invalid_disk";
        var desktop=machine.desktop;
        var stored=branch(desktop,"Files");
        for(Tag raw:files){
            var file=(CompoundTag)raw;
            stored.put(file.getString("Path"),file);
        }
        var allowed=branch(desktop,"Products");
        for(Tag raw:disk.getList("Products",Tag.TAG_STRING))allowed.putString(raw.getAsString(),disk.getString("Name"));
        forgetMount(machine,stack);
        machine.disks.remove(slot);
        updateScanAfterRemoval(machine,scan);
        log(player,machine,"write",scan.completedName);
        return "written";
    }

    private static void updateScanAfterRemoval(Machine machine,Discovery scan){
        boolean known=scan.scanned(machine);
        machine.revision++;
        if(known)scan.revision=machine.revision;
    }

    private static int credits(ServerPlayer player,Machine machine){
        return machine.desktop.getInt("Credits")+machine.disks.stream().mapToInt(Vant::value).sum();
    }

    private static String order(ServerPlayer player,Machine machine,ListTag requested){
        var account=machine.desktop;
        var allowed=branch(account,"Products");
        var unique=new HashSet<String>();
        var deliveries=account.getList("Deliveries",Tag.TAG_COMPOUND);
        var items=new ListTag();
        int cost=0,seconds=180;
        for(Tag entry:requested){
            String key=entry.getAsString();
            var product=product(key);
            if(product==null||!allowed.contains(key)||!unique.add(key))return "invalid_order";
            if(product==BunkerEconomy.Product.LOADOUT_EXTENDED){
                if(BunkerPanel.profile(player).getBoolean("LoadoutUpgrade"))return "invalid_order";
                for(Tag existing:deliveries)if(((CompoundTag)existing).getList("Items",Tag.TAG_STRING).contains(entry))return "invalid_order";
            }
            cost+=product.cost;
            seconds+=deliveryExtra(product.cost);
            items.add(entry.copy());
        }
        if(items.isEmpty()||deliveries.size()>=16)return "invalid_order";
        if(credits(player,machine)<cost)return "insufficient";
        int wallet=account.getInt("Credits");
        int paid=Math.min(wallet,cost);
        account.putInt("Credits",wallet-paid);
        int remainder=cost-paid;
        for(var stack:machine.disks){
            if(remainder==0)break;
            int amount=value(stack), debit=Math.min(amount,remainder);
            if(debit>0){value(stack,amount-debit);remainder-=debit;}
        }
        var delivery=new CompoundTag();
        delivery.put("Items",items);
        delivery.putLong("Due",Math.min(seconds,900)*20L+now(player));
        deliveries.add(delivery);
        account.put("Deliveries",deliveries);
        log(player,machine,"order",Integer.toString(cost));
        return "ordered";
    }
    static int deliveryExtra(int price){return Math.max(0,Math.min(720,(price-500)/35));}

    private static void deliver(ServerPlayer player,Machine machine,boolean force){
        var deliveries=machine.desktop.getList("Deliveries",Tag.TAG_COMPOUND);
        boolean changed=false;
        for(int i=deliveries.size()-1;i>=0;i--){
            var delivery=deliveries.getCompound(i);
            if(!force&&delivery.getLong("Due")>now(player))continue;
            for(Tag raw:delivery.getList("Items",Tag.TAG_STRING)){
                var product=product(raw.getAsString());
                if(product==null)continue;
                if(product==BunkerEconomy.Product.LOADOUT_EXTENDED)BunkerPanel.profile(player).putBoolean("LoadoutUpgrade",true);
                else player.getInventory().placeItemBackInInventory(new ItemStack(product.item(),product.count));
            }
            deliveries.remove(i);
            changed=true;
        }
        if(changed){dirty(player);log(player,machine,"delivery","");notice(player,"delivered");}
    }

    static void tick(MinecraftServer server){
        boolean second=server.overworld().getGameTime()%20==0;
        var vant=get(server);
        for(var player:server.getPlayerList().getPlayers()){
            var viewer=vant.viewers.get(player.getUUID());
            if(viewer==null||viewer.admin())continue;
            var machine=machine(player,viewer);
            if(machine==null){vant.sendClose(player,viewer);continue;}
            if(second&&viewer.security().open(workspace(machine)))deliver(player,machine,false);
            var scan=viewer.discovery();
            if(machine.ready>0&&machine.ready<=now(player)||scan.ready>0&&scan.ready<=now(player)){
                String status=vant.finish(player,machine,scan);
                vant.send(player,viewer,false,status);
            }
        }
    }

    private void sendClose(ServerPlayer player,Viewer viewer){
        viewers.remove(player.getUUID());
        var data=new CompoundTag();
        data.putLong("Token",viewer.token());
        data.putBoolean("Close",true);
        PacketDistributor.sendToPlayer(player,new View(data));
    }

    private void send(ServerPlayer player,Viewer viewer,boolean opening,String status){
        var response=new CompoundTag();
        response.putBoolean("Open",opening);
        response.putLong("Token",viewer.token());
        response.putBoolean("Admin",viewer.admin());
        response.putString("Status",status);
        response.put("Products",products());
        var locations=RaidLocations.get(player.server);
        if(viewer.admin()){
            response.put("Locations",locations.zoneOptions(player));
            response.put("Groups",locations.groups());
        }else{
            Machine machine=machine(player,viewer);
            if(machine==null){sendClose(player,viewer);return;}
            if(opening)migrate(player,machine);
            var workspace=workspace(machine);
            VantWorkspace.snapshot(workspace,viewer.security(),response);
            if(!viewer.security().open(workspace)){
                response.remove("Products");
                PacketDistributor.sendToPlayer(player,new View(response));
                return;
            }
            response.putString("TerminalCode",terminalCode(machine));
            response.putLong("Now",now(player));
            var windows=machine.desktop;
            var scan=viewer.discovery();
            if(opening&&machine.ready>0&&machine.ready<=now(player))response.putString("Status",finish(player,machine,scan));
            response.putString("CompletedName",scan.completedName);
            response.putInt("ScanCount",scan.count);
            response.putBoolean("ScanReady",scan.scanned(machine));
            var files=list(windows.getCompound("Files"));
            files.removeIf(entry->liveLocation(locations,(CompoundTag)entry)==null);
            if(viewer.security().allowed(workspace,"terrain"))response.put("Files",files);
            if(viewer.security().allowed(workspace,"depart"))response.put("Routes",files.copy());
            response.put("Layout",windows.getCompound("Layout").copy());
            if(viewer.security().allowed(workspace,"shop")){
                response.put("Unlocked",windows.getCompound("Products").copy());
                response.put("Orders",orders(player,machine));
            }
            response.putInt("Credits",credits(player,machine));
            response.putInt("Wallet",machine.desktop.getInt("Credits"));
            boolean searching=scan.ready>0;
            response.putLong("Remaining",Math.max(0,(searching?scan.ready:machine.ready)-now(player)));
            response.putInt("Duration",searching?scan.duration:machine.duration);
            response.putString("Operation",searching?"scan":machine.operation);
            if(machine.pendingSlot>=0&&machine.pendingSlot<machine.disks.size())
                response.putString("PendingName",machine.disks.get(machine.pendingSlot).getHoverName().getString());
            var icons=new ListTag();
            var drives=new ListTag();
            for(var stack:machine.disks){
                var icon=new CompoundTag();
                icon.putString("Name",stack.getHoverName().getString());
                icon.putBoolean("Credit",stack.is(CREDIT.get()));
                icon.putString("Mount",mount(stack));
                icons.add(icon);
                if(scan.scanned(machine)&&viewer.security().allowed(workspace,"disks"))
                    drives.add(driveData(player,stack,icon));
                if(mount(stack).equals(scan.inspected))
                    response.put("Inspect",driveData(player,stack,icon));
            }
            response.put("DiskIcons",icons);
            response.put("Disks",drives);
        }
        PacketDistributor.sendToPlayer(player,new View(response));
    }

    private CompoundTag driveData(ServerPlayer player,ItemStack stack,CompoundTag icon){
        var definition=catalog.getCompound(data(stack).getString("Id"));
        var drive=definition.copy();
        drive.merge(icon);
        drive.putInt("Value",value(stack));
        var contents=recordLocations(player,definition);
        drive.put("Files",contents);
        drive.putInt("Size",definition.isEmpty()?0:size(definition,contents.size()));
        return drive;
    }

    private static ListTag orders(ServerPlayer player,Machine machine){
        var orders=new ListTag();
        for(Tag raw:machine.desktop.getList("Deliveries",Tag.TAG_COMPOUND)){
            var row=((CompoundTag)raw).copy();
            row.putLong("Remaining",Math.max(0,row.getLong("Due")-now(player)));
            orders.add(row);
        }
        return orders;
    }

    private void answer(ServerPlayer player,CompoundTag request){
        var viewer=viewers.get(player.getUUID());
        if(viewer==null||request.getLong("Token")!=viewer.token())return;
        String action=request.getString("Action");
        if(action.equals("close")){viewers.remove(player.getUUID());return;}
        if(viewer.admin()){
            if(!player.hasPermissions(2)){sendClose(player,viewer);return;}
            send(player,viewer,false,action.equals("create")?create(player,request):"");
            return;
        }
        var machine=machine(player,viewer);
        if(machine==null){sendClose(player,viewer);return;}
        var workspace=workspace(machine);
        var security=viewer.security();
        if(action.equals("unlock")){
            String app=request.getString("Id");
            if(!security.open(workspace)&&!app.equals("desktop"))return;
            String result=security.verify(workspace,app,request.getString("Password"),now(player));
            if(result.equals("unlocked")&&VantWorkspace.APPS.contains(app))log(player,machine,"app_open",app);
            send(player,viewer,false,result);
            return;
        }
        if(!security.open(workspace)){send(player,viewer,false,"password_required");return;}
        if(action.equals("open_app")){
            String app=request.getString("Id");
            if(VantWorkspace.APPS.contains(app)&&security.allowed(workspace,app))log(player,machine,"app_open",app);
            return;
        }
        if(action.equals("close_app")){
            security.apps.remove(request.getString("Id"));
            send(player,viewer,false,"");
            return;
        }
        var scan=viewer.discovery();
        if(action.equals("password")){
            String result=security.setPassword(workspace,request.getString("Id"),request.getString("Old"),
                    request.getString("New"),now(player));
            if(result.equals("password_saved")){
                log(player,machine,"password","");
            }
            send(player,viewer,false,result);
            return;
        }
        if(action.startsWith("desktop_")){
            String operation=action.substring(8);
            if((operation.equals("density")||operation.equals("sort"))&&!security.allowed(workspace,"settings")
                    ||operation.equals("delete")&&!security.allowed(workspace,"trash")
                    ||((operation.equals("edit")&&VantWorkspace.node(workspace,request.getString("Id")).getString("Kind").equals("picture"))
                        ||(operation.equals("make")&&request.getString("Kind").equals("picture")))&&!security.allowed(workspace,"paint")){
                send(player,viewer,false,"password_required");
                return;
            }
            var edit=request.copy();
            edit.putString("Action",operation);
            String name=edit.getString("Name");
            if(name.isBlank())name=VantWorkspace.node(workspace,edit.getString("Id")).getString("Name");
            String outcome=VantWorkspace.apply(machine.desktop,workspace,edit);
            if(outcome.equals("desktop_saved"))log(player,machine,operation,name);
            send(player,viewer,false,outcome);
            return;
        }
        if(action.equals("inspect")||action.equals("move_cd")||action.equals("trash_cd")){
            String id=request.getString("Id");
            var item=machine.disks.stream().filter(stack->mount(stack).equals(id)).findFirst().orElse(ItemStack.EMPTY);
            String message="desktop_missing";
            if(!item.isEmpty()){
                switch(action){
                    case "inspect"->{scan.inspected=id;message="";}
                    case "move_cd"->{
                        String parent=request.getString("Parent");
                        if(VantWorkspace.folder(workspace,parent)){
                            var mounts=branch(workspace,"DiskFolders");
                            if(parent.isEmpty())mounts.remove(id);else mounts.putString(id,parent);
                            log(player,machine,"relocate",item.getHoverName().getString());
                            message="desktop_saved";
                        }
                    }
                    case "trash_cd"->{
                        if(!security.allowed(workspace,"trash"))message="password_required";
                        else if(machine.ready>0||scan.ready>0)message="busy";
                        else{
                            ItemStack empty=new ItemStack(item.getItem());
                            forgetMount(machine,item);
                            machine.disks.remove(item);
                            updateScanAfterRemoval(machine,scan);
                            log(player,machine,"erase",item.getHoverName().getString());
                            player.getInventory().placeItemBackInInventory(empty);
                            message="blank_returned";
                        }
                    }
                    default->{}
                }
            }
            send(player,viewer,false,message);
            return;
        }
        if((Set.of("scan","write","eject","fund","transfer").contains(action)&&!security.allowed(workspace,"disks"))
                ||action.equals("order")&&!security.allowed(workspace,"shop")
                ||action.equals("depart")&&!security.allowed(workspace,"depart")){
            send(player,viewer,false,"password_required");
            return;
        }
        String status=finish(player,machine,scan);
        if(action.equals("sync")){send(player,viewer,false,status);return;}
        if(action.equals("layout")){
            String id=request.getString("Icon");
            int[] position=request.getIntArray("Position");
            if((VantWorkspace.APPS.contains(id)||id.equals("terminal_info")||id.matches("(file|mount)-[0-9a-f-]{36}"))&&position.length==2
                    &&position[0]>=0&&position[1]>=0&&position[0]<=8192&&position[1]<=8192){
                branch(machine.desktop,"Layout").putIntArray(id,position);
                machine.setChanged();
            }
            return;
        }
        if(action.equals("forget")){
            scan.revision=-1;
            return;
        }
        if(machine.ready>0||scan.ready>0){send(player,viewer,false,"busy");return;}
        if(action.equals("scan")){
            scan.revision=-1;
            scan.startingRevision=machine.revision;
            scan.count=machine.disks.size();
            scan.duration=scan.count*20;
            if(scan.duration==0){
                scan.revision=machine.revision;
                log(player,machine,"scan","0");
                send(player,viewer,false,"scanned");
            }else{
                scan.ready=now(player)+scan.duration;
                send(player,viewer,false,"");
            }
            return;
        }
        if((action.equals("write")||action.equals("eject")||action.equals("fund")||action.equals("transfer"))
                &&!scan.scanned(machine)){
            send(player,viewer,false,"scan_required");
            return;
        }
        int slot=request.getInt("Slot");
        ItemStack stack=slot>=0&&slot<machine.disks.size()?machine.disks.get(slot):ItemStack.EMPTY;
        switch(action){
            case "write","eject"->{
                var def=catalog.getCompound(data(stack).getString("Id"));
                if(stack.isEmpty()||action.equals("write")&&(!stack.is(DATA.get())||def.isEmpty()
                        ||size(def,recordLocations(player,def).size())>MAX_SIZE)){status="invalid_disk";break;}
                machine.pendingSlot=slot;
                machine.operation=action;
                machine.duration=action.equals("eject")?60:40+player.getRandom().nextInt(61);
                machine.ready=now(player)+machine.duration;
                machine.setChanged();
            }
            case "fund","transfer"->{
                status=moveCredits(player,machine,stack,request,action.equals("transfer"));
                if(status.equals("transferred"))log(player,machine,"transfer",Integer.toString(request.getInt("Value")));
            }
            case "order"->status=order(player,machine,request.getList("Products",Tag.TAG_STRING));
            case "depart"->{
                var locations=RaidLocations.get(player.server);
                var file=machine.desktop.getCompound("Files").getCompound(request.getString("Path"));
                var destination=liveLocation(locations,file);
                if(destination==null)status="invalid_path";
                else if(ToxinIllness.interrupt(player))status="busy";
                else{
                    Raids.deployFromVant(player,destination);
                    if(player.serverLevel()!=viewer.level()){sendClose(player,viewer);return;}
                    status="departure_failed";
                }
            }
            default->status="invalid_disk";
        }
        send(player,viewer,false,status);
    }

    private static String moveCredits(ServerPlayer player,Machine machine,ItemStack target,CompoundTag request,boolean transfer){
        int amount=request.getInt("Value");
        if(!target.is(CREDIT.get())||amount<=0||amount>CAPACITY-value(target))return "invalid_amount";
        if(transfer){
            int source=request.getInt("From");
            if(source<0||source>=machine.disks.size())return "invalid_disk";
            var origin=machine.disks.get(source);
            if(origin==target||value(origin)<amount)return "insufficient";
            value(origin,value(origin)-amount);
        }else{
            var account=machine.desktop;
            if(account.getInt("Credits")<amount)return "insufficient";
            account.putInt("Credits",account.getInt("Credits")-amount);
        }
        value(target,value(target)+amount);
        machine.setChanged();
        return "transferred";
    }

    static void commands(RegisterCommandsEvent event){
        event.getDispatcher().register(Commands.literal("raidvant").requires(source->source.hasPermission(2))
                .then(Commands.literal("disks").executes(c->{var p=c.getSource().getPlayerOrException();get(p.server).open(p,null,true);return 1;}))
                .then(Commands.literal("give").executes(c->{
                    var p=c.getSource().getPlayerOrException();
                    p.getInventory().placeItemBackInInventory(new ItemStack(COMPUTER.get()));
                    p.getInventory().placeItemBackInInventory(new ItemStack(CREDIT.get()));
                    return 1;
                }))
                .then(Commands.literal("credits").then(Commands.argument("amount",IntegerArgumentType.integer(0,BunkerEconomy.LIMIT))
                        .executes(c->{
                            var player=c.getSource().getPlayerOrException();
                            Machine machine=aimedMachine(player);
                            if(machine==null)return 0;
                            migrate(player,machine);
                            machine.desktop.putInt("Credits",IntegerArgumentType.getInteger(c,"amount"));
                            log(player,machine,"credits",Integer.toString(machine.desktop.getInt("Credits")));
                            return 1;
                        })))
                .then(Commands.literal("unlock").executes(c->resetPasswords(c.getSource().getPlayerOrException())))
                .then(Commands.literal("deliver").executes(c->{
                    var player=c.getSource().getPlayerOrException();
                    var machine=aimedMachine(player);
                    if(machine==null||!machine.owns(player))return 0;
                    deliver(player,machine,true);return 1;
                })));
    }

    private static int resetPasswords(ServerPlayer player){
        var machine=aimedMachine(player);
        if(machine==null)return 0;
        VantWorkspace.resetPasswords(workspace(machine));machine.setChanged();notice(player,"password_saved");return 1;
    }

    private static Machine aimedMachine(ServerPlayer player){
        if(player.pick(7,0,false) instanceof BlockHitResult hit&&hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK
                &&player.serverLevel().getBlockEntity(hit.getBlockPos()) instanceof Machine machine)return machine;
        notice(player,"look_at_vant");
        return null;
    }

    record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID,"vant_view"));
        static final StreamCodec<io.netty.buffer.ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data);
        @Override public Type<View> type(){return TYPE;}
    }
    record Action(CompoundTag data) implements CustomPacketPayload {
        static final Type<Action> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID,"vant_action"));
        static final StreamCodec<io.netty.buffer.ByteBuf,Action> CODEC=ByteBufCodecs.COMPOUND_TAG.map(Action::new,Action::data);
        @Override public Type<Action> type(){return TYPE;}
    }
    static void network(RegisterPayloadHandlersEvent event){
        var registrar=event.registrar("1");
        registrar.playToClient(View.TYPE,View.CODEC,(p,ctx)->ctx.enqueueWork(()->VantScreen.receive(p.data())));
        registrar.playToServer(Action.TYPE,Action.CODEC,(p,ctx)->ctx.enqueueWork(()->{
            if(ctx.player() instanceof ServerPlayer player&&!Veot.receive(player,p.data()))get(player.server).answer(player,p.data());
        }));
    }
}
