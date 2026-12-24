package dev.raidstormfall;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

final class Vant extends SavedData {
    static final int CAPACITY=10_000, MAX_SIZE=584;
    private static final int LEGACY_BAYS=8;
    private static final String PROFILE="Vant";
    private static final String UNGROUPED="ungrouped";
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidStormfall.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidStormfall.ID);
    private static final DeferredRegister<CreativeModeTab> TABS=DeferredRegister.create(Registries.CREATIVE_MODE_TAB,RaidStormfall.ID);

    static final net.neoforged.neoforge.registries.DeferredBlock<Computer> COMPUTER=BLOCKS.register("vant",Computer::new);
    private static final net.neoforged.neoforge.registries.DeferredHolder<Item,net.minecraft.world.item.BlockItem> COMPUTER_ITEM=ITEMS.registerSimpleBlockItem(COMPUTER);
    static final net.neoforged.neoforge.registries.DeferredItem<Item> DATA=ITEMS.register("vant_data_cd",()->new FloppyItem(new Item.Properties().stacksTo(1)));
    static final net.neoforged.neoforge.registries.DeferredItem<Item> CREDIT=ITEMS.register("vant_credit_cd",()->new FloppyItem(new Item.Properties().stacksTo(1)));
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Machine>> ENTITY=
            ENTITIES.register("vant",()->BlockEntityType.Builder.of(Machine::new,COMPUTER.get()).build(null));
    static final net.neoforged.neoforge.registries.DeferredHolder<CreativeModeTab,CreativeModeTab> TAB=TABS.register("vant_disks",()->
            CreativeModeTab.builder().title(UiText.component("vant.tab")).icon(()->new ItemStack(DATA.get()))
                    .displayItems((parameters,output)->StormfallCreative.fillDiscs(Vant.clientCatalog,Vant::disk,output)).build());
    private static ListTag clientCatalog=new ListTag();
    private static final Factory<Vant> FACTORY=new Factory<>(Vant::new,Vant::load,null);
    private final VbotCellFit cellFit=new VbotCellFit();
    private final Map<UUID,Viewer> viewers=new HashMap<>();
    private final CompoundTag catalog=new CompoundTag();
    private final CompoundTag terminalCodes=new CompoundTag();
    private final CompoundTag wallets=new CompoundTag();
    private static final String CODE_ALPHABET="23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private record Viewer(long token,ServerLevel level,BlockPos pos,boolean admin,Discovery discovery,VantWorkspace.Session security){}
    private static final class Discovery {
        int startingRevision, duration, count, copyDuration;
        int copyRevision;
        long copyReady;
        String copyMount="", copyNode="";
        long ready;
        VantTrackFiles.Upload upload;
        long nextMonitor;
        String completedName="", inspected="";

    }
    private static final int CATALOG_LIMIT=128;

    static void register(IEventBus bus){
        BLOCKS.register(bus);ITEMS.register(bus);ENTITIES.register(bus);TABS.register(bus);
        VbotSounds.register(bus);
        bus.addListener(Vant::network);
    }

    private static Vant get(MinecraftServer server){
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY,"raidstormfall_vant");
    }
    private static Vant load(CompoundTag tag,HolderLookup.Provider access){
        var result=new Vant();
        result.catalog.merge(tag.getCompound("Catalog"));
        result.terminalCodes.merge(tag.getCompound("TerminalCodes"));
        result.wallets.merge(tag.getCompound("Wallets"));
        return result;
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider access){
        tag.put("Catalog",catalog.copy());
        tag.put("TerminalCodes",terminalCodes.copy());
        tag.put("Wallets",wallets.copy());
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
    static void logout(ServerPlayer player){
        var vant=get(player.server);
        vant.cellFit.logout(player);
        EnergyStorageControl.logout(player);
        RecyclerControl.logout(player);
        TerminalKeyboard.stop(player);
        vant.releaseViewer(player,vant.viewers.remove(player.getUUID()));
    }

    private void releaseViewer(ServerPlayer player,Viewer viewer){
        if(viewer!=null&&viewer.pos()!=null&&viewer.level().getBlockEntity(viewer.pos()) instanceof Machine terminal
                &&terminal.activeViewer==viewer){
            TerminalKeyboard.stop(player,terminal);
            terminal.activeViewer=null;
            terminal.monitorFrame=new byte[0];
            terminal.syncAppearance();
        }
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
        var stack=new ItemStack(DATA.get());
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
        machine.knownDisks.remove(mount);
        machine.revision++;
        branch(workspace(machine),"DiskFolders").remove(mount);
        branch(machine.desktop,"Layout").remove("mount-"+mount);
        machine.setChanged();
    }

    private ItemStack mountDisk(ServerPlayer player, ItemStack origin){
        var metadata=data(origin);
        var inserted=new ItemStack(DATA.get());
        inserted.set(DataComponents.CUSTOM_NAME, origin.getHoverName());
        var definition=catalog.getCompound(metadata.getString("Id"));
        if(!metadata.getBoolean("Materialized")){
            var files = new ListTag();
            for(Tag raw:recordLocations(player,definition)){
                var route=(CompoundTag)raw;
                var file=VantFiles.file("route",route.getString("Name"),".LOC");
                file.put("Route",route.copy());
                files.add(file);
            }
            var upgrades=definition.getList("Products",Tag.TAG_STRING);
            if(!upgrades.isEmpty()){
                var file=VantFiles.file("upgrades",upgrades.size()==1?upgrades.getString(0):"Upgrades",".VBOU");
                file.put("Items",upgrades.copy());
                files.add(file);
            }
            var firmware=VantFiles.firmware(definition);
            if(!firmware.isEmpty()){
                var file=VantFiles.file("firmware",firmware.size()==1?VantFiles.firmwareTitle(firmware.getString(0)):"Firmware",".VPFT");
                file.put("Items",firmware);
                files.add(file);
            }
            if(origin.is(CREDIT.get())||definition.getBoolean("Credit")){
                String id=createWallet(definition.getString("Id"),metadata.getInt("Value"));
                files.add(VantFiles.wallet(id));
            }
            metadata.put("Contents",files);
            metadata.putBoolean("Materialized",true);
            metadata.remove("Value");
            metadata.remove("Id");
        }
        inserted.set(DataComponents.CUSTOM_DATA,CustomData.of(metadata));
        return inserted;
    }

    static boolean emptyDataDisc(ItemStack stack){
        if(!stack.is(DATA.get()))return false;
        var tag=data(stack);
        return tag.getString("Id").isEmpty()&&!tag.contains("Value")&&VantFiles.contents(tag).isEmpty();
    }

    record RecyclerDeposit(ItemStack disc,int amount) {}

    static RecyclerDeposit depositRecyclerCredits(ServerPlayer player,ItemStack source,int credits){
        if(!source.is(DATA.get()))return null;
        var store=get(player.server);
        var metadata=data(source);
        if(emptyDataDisc(source)){
            int amount=Math.min(credits,CAPACITY);
            var files=new ListTag();
            files.add(VantFiles.wallet(store.createWallet("",amount)));
            var disk=source.copyWithCount(1);
            CustomData.update(DataComponents.CUSTOM_DATA,disk,tag->{
                tag.put("Contents",files);
                tag.putBoolean("Materialized",true);
            });
            return new RecyclerDeposit(disk,amount);
        }

        int remaining=credits;
        var seen=new java.util.HashSet<String>();
        for(Tag raw:VantFiles.contents(metadata)){
            var file=(CompoundTag)raw;
            if(!file.getString("Kind").equals("wallet"))continue;
            String code=file.getString("Wallet");
            if(!store.wallets.contains(code,Tag.TAG_INT)||!seen.add(code))continue;
            int balance=store.wallets.getInt(code);
            int amount=Math.min(remaining,CAPACITY-balance);
            if(amount<=0)continue;
            store.wallets.putInt(code,balance+amount);
            remaining-=amount;
            if(remaining==0)break;
        }
        if(seen.isEmpty())return null;
        if(remaining<credits)store.setDirty();
        return new RecyclerDeposit(source.copyWithCount(1),credits-remaining);
    }

    private String createWallet(String definition,int credits){
        if(!definition.isEmpty()&&wallets.contains(definition))return wallets.getCompound(definition).getString("Code");
        String code;
        do { code="W-"+UUID.randomUUID().toString().substring(0,8).toUpperCase(java.util.Locale.ROOT); }
        while(wallets.contains(code));
        wallets.putInt(code,Math.clamp(credits,0,CAPACITY));
        if(!definition.isEmpty()){
            var existing=new CompoundTag();existing.putString("Code",code);wallets.put(definition,existing);
        }
        setDirty();
        return code;
    }

    private Set<String> walletFiles(Machine machine){
        var ids=new java.util.LinkedHashSet<String>();
        var nodes=workspace(machine).getCompound("Nodes");
        for(String key:nodes.getAllKeys()){
            var file=nodes.getCompound(key);
            if(file.getString("Kind").equals("wallet"))ids.add(file.getString("Wallet"));
        }
        ids.removeIf(code->!wallets.contains(code, Tag.TAG_INT));
        return ids;
    }

    private static void setContents(ItemStack disk,ListTag files){
        CustomData.update(DataComponents.CUSTOM_DATA,disk,tag->tag.put("Contents",files.copy()));
    }

    private String importFiles(ServerPlayer player,Machine machine,ItemStack disk){
        var files=VantFiles.contents(data(disk));
        if(files.isEmpty())return "blank_disc";
        var nodes=branch(workspace(machine),"Nodes");
        long count=files.stream().map(raw->((CompoundTag)raw).getString("Id")).distinct().filter(id->!nodes.contains(id)).count();
        if(nodes.size()+count>VantWorkspace.MAX_NODES)return "desktop_full";
        var locations=RaidLocations.get(player.server);
        var desktop=machine.desktop;
        for(Tag raw:files){
            var file=((CompoundTag)raw).copy();
            String id=file.getString("Id");
            if(nodes.contains(id))continue;
            file.remove("Parent");
            nodes.put(id,file);
            if(file.getString("Kind").equals("route")){
                var route=file.getCompound("Route");
                if(liveLocation(locations,route)!=null)branch(desktop,"Files").put(route.getString("Path"),route.copy());
            }
            if(file.getString("Kind").equals("upgrades"))
                for(Tag upgrade:file.getList("Items",Tag.TAG_STRING))
                    if(product(upgrade.getAsString())!=null)branch(desktop,"Products").putString(upgrade.getAsString(),file.getString("Name"));
        }
        setContents(disk,new ListTag());
        machine.setChanged();
        return "written";
    }

    private String copyFile(ServerPlayer player,Machine machine,Discovery scan){
        if(scan.copyRevision!=machine.revision)return "scan_changed";
        var file=VantWorkspace.node(workspace(machine),scan.copyNode).copy();
        if(file.isEmpty()||file.getString("Kind").equals("folder"))return "desktop_missing";
        for(var disk:machine.disks){
            if(!mount(disk).equals(scan.copyMount))continue;
            var files=VantFiles.contents(data(disk));
            file.putString("Id",scan.copyNode);
            file.remove("Parent");
            files.removeIf(entry->((CompoundTag)entry).getString("Id").equals(scan.copyNode));
            files.add(file);
            if(!VantFiles.fits(files))return "too_large";
            setContents(disk,files);
            removeFile(machine,scan.copyNode,file);
            log(player,machine,"file_move",file.getString("Name"));
            return "file_moved";
        }
        return "invalid_disk";
    }

    private static void removeFile(Machine machine,String id,CompoundTag file){
        var workspace=workspace(machine);
        var nodes=branch(workspace,"Nodes");
        nodes.remove(id);
        branch(machine.desktop,"Layout").remove("file-"+id);
        if(id.equals(workspace.getString("Wallpaper")))workspace.remove("Wallpaper");
        if(file.getString("Kind").equals("route")){
            String path=file.getCompound("Route").getString("Path");
            boolean stillHere=nodes.getAllKeys().stream().anyMatch(key->path.equals(nodes.getCompound(key).getCompound("Route").getString("Path")));
            if(!stillHere)branch(machine.desktop,"Files").remove(path);
        }
        if(file.getString("Kind").equals("upgrades")){
            for(Tag raw:file.getList("Items",Tag.TAG_STRING)){
                boolean stillHere=nodes.getAllKeys().stream().anyMatch(key->nodes.getCompound(key).getList("Items",Tag.TAG_STRING).contains(raw));
                if(!stillHere)branch(machine.desktop,"Products").remove(raw.getAsString());
            }
        }
        machine.setChanged();
    }

    static final class Computer extends Block implements EntityBlock {
        static final net.minecraft.world.level.block.state.properties.IntegerProperty SKIN=
                net.minecraft.world.level.block.state.properties.IntegerProperty.create("skin",0,2);
        private enum Part { CASE, KEYBOARD, DRIVE, CELL, ON, OFF }

        static boolean energyWirePort(BlockState state,BlockHitResult hit){
            return state.is(COMPUTER.get())&&part(state,hit)==Part.CELL;
        }

        private static Part part(BlockState state,BlockHitResult hit){
            Direction front=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            var delta=hit.getLocation().subtract(net.minecraft.world.phys.Vec3.atCenterOf(hit.getBlockPos()));
            Direction side=front.getClockWise();
            double x=8+16*(delta.x*side.getStepX()+delta.z*side.getStepZ());
            double y=8+16*delta.y;
            double z=8-16*(delta.x*front.getStepX()+delta.z*front.getStepZ());
            if(z>3.04)return Part.CASE;
            if(x>=.85&&x<=2.15){
                if(y>=5&&y<=6.12)return Part.ON;
                if(y>=3.88&&y<5)return Part.OFF;
            }
            if(x>=2.9&&x<=5.1&&y>=3.9&&y<=6.1)return Part.CELL;
            if(x>=.7&&x<=3.3&&y>=6.7&&y<=14.3)return Part.DRIVE;
            if(x>=5.85&&x<=14.15&&y>=.95&&y<=5.7)return Part.KEYBOARD;
            return Part.CASE;
        }

        @Override public net.minecraft.world.phys.shapes.VoxelShape getShape(BlockState state,
                net.minecraft.world.level.BlockGetter level,BlockPos pos,net.minecraft.world.phys.shapes.CollisionContext context){
            var facing=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            var main=switch(facing){
                case EAST->box(0,0,0,13.1,16,16);
                case SOUTH->box(0,0,0,16,16,13.1);
                case WEST->box(2.9,0,0,16,16,16);
                default->box(0,0,2.9,16,16,16);
            };
            var keyboard=switch(facing){
                case EAST->box(13,1,6,15.5,5.6,14);
                case SOUTH->box(2,1,13,10,5.6,15.5);
                case WEST->box(.5,1,2,3,5.6,10);
                default->box(6,1,.5,14,5.6,3);
            };
            return net.minecraft.world.phys.shapes.Shapes.or(main,keyboard);
        }

        InteractionResult connectPort(ServerPlayer player,Machine machine){
            if(machine.powered){notice(player,"port_connected");return InteractionResult.SUCCESS;}
            notice(player,"powered_off");
            return InteractionResult.FAIL;
        }
        Computer(){
            super(BlockBehaviour.Properties.of().strength(3).sound(SoundType.METAL));
            registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH).setValue(MachineFinishes.SKIN,0));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
            builder.add(BlockStateProperties.HORIZONTAL_FACING,MachineFinishes.SKIN);
        }
        @Override public BlockState getStateForPlacement(BlockPlaceContext context){
            return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,context.getHorizontalDirection().getOpposite());
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Machine(pos,state);}
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type){
            if(type!=ENTITY.get())return null;
            if(level.isClientSide)return (world,pos,block,value)->VbotFanAudio.tick((Machine)value);
            return (world,pos,block,value)->((Machine)value).tickPower();
        }
        @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity entity,ItemStack stack){
            if(entity instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine){
                get(player.server).terminalCode(machine);
                machine.setChanged();
            }
        }
        @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,Player user,InteractionHand hand,BlockHitResult hit){
            Part hitPart=part(state,hit);
            if(hitPart==Part.CELL&&user.isShiftKeyDown()&&!(stack.getItem() instanceof net.minecraft.world.item.DyeItem)){
                if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine)
                    machine.takeAuthorizedCell(player);
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if(stack.getItem() instanceof net.minecraft.world.item.DyeItem dye){
                if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine){
                    int skin=MachineFinishes.vbot(dye.getDyeColor());
                    if(state.getValue(MachineFinishes.SKIN)!=skin){
                        machine.tint=0xffffff;
                        level.setBlock(pos,state.setValue(MachineFinishes.SKIN,skin),Block.UPDATE_ALL);
                        machine.syncAppearance();
                        if(!player.isCreative())stack.shrink(1);
                    }
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if(EnergyCell.isCell(stack)&&hitPart==Part.CELL){
                if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine){
                    if(!machine.cell.isEmpty())notice(player,"cell_occupied");
                    else{
                        var vant=get(player.server);
                        if(TerminalKeyboard.active(player)||vant.viewers.containsKey(player.getUUID())
                                ||!vant.cellFit.begin(player,machine,hand,stack))notice(player,"terminal_busy");
                    }
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if(!isDisc(stack)||hitPart!=Part.DRIVE)return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine){
                if(!machine.powered)notice(player,"powered_off");
                else if(stack.is(DATA.get())&&!data(stack).getString("Id").isEmpty()
                        &&!get(player.server).catalog.contains(data(stack).getString("Id")))notice(player,"invalid_disk");
                else if(!machine.disks.isEmpty())notice(player,"full");
                else{
                    var inserted=get(player.server).mountDisk(player,stack);
                    if(!VantFiles.fits(VantFiles.contents(data(inserted)))){notice(player,"too_large");return ItemInteractionResult.sidedSuccess(level.isClientSide);}
                    assignMount(inserted);
                    machine.disks.add(inserted);
                    machine.revision++;
                    machine.touch();
                    machine.syncAppearance();
                    stack.shrink(1);
                    VbotSounds.play(player.serverLevel(),pos,VbotSounds.CD_INSERT.get(),VbotSounds.DRIVE_VOLUME);
                    log(player,machine,"insert",inserted.getHoverName().getString());
                    notice(player,"inserted");
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player user,BlockHitResult hit){
            if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine){
                Part part=part(state,hit);
                if(part==Part.CASE)return InteractionResult.PASS;
                var vant=get(player.server);
                if(part==Part.KEYBOARD&&(vant.menuInUse(machine)||vant.cellFit.active(player)||TerminalKeyboard.active(player))){
                    notice(player,"terminal_busy");
                    return InteractionResult.FAIL;
                }
                switch(part){
                    case ON,OFF->{
                        machine.setPower(part==Part.ON);
                        VbotSounds.play(player.serverLevel(),pos,VbotSounds.CLICK.get(),VbotSounds.CLICK_VOLUME);
                    }
                    case KEYBOARD->{
                        if(!machine.powered)notice(player,"powered_off");
                        else if(TerminalKeyboard.begin(player,machine,()->vant.open(player,pos,false)))machine.touch();
                        else notice(player,"keyboard_blocked");
                    }
                    case DRIVE->{
                        if(!player.isShiftKeyDown())return InteractionResult.PASS;
                        vant.takeDisk(player,machine);
                    }
                    case CELL->{if(player.isShiftKeyDown())machine.takeAuthorizedCell(player);}
                    default->{}
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState replacement,boolean moving){
            if(!state.is(replacement.getBlock())&&level instanceof ServerLevel world&&level.getBlockEntity(pos) instanceof Machine machine){
                get(world.getServer()).removeTerminalCode(machine);
                EnergyWires.get(world).removeBlock(world,pos);
                for(var stack:machine.disks)Block.popResource(level,pos,stack);
                machine.disks.clear();
                Block.popResource(level,pos,machine.cell);
                machine.cell=ItemStack.EMPTY;
            }
            super.onRemove(state,level,pos,replacement,moving);
        }
    }

    static final class Machine extends BlockEntity implements VantMonitor {
        boolean powered=true;
        int tint=0xffffff;
        static final int FRAME_W=384, FRAME_H=256;
        static final long IDLE_TICKS=5*60*20;
        @Override public boolean powered(){return powered;}
        @Override public long audioPowerOn(){return audioPowerOn;}
        @Override public int tint(){return tint;}
        @Override public byte[] frame(){return monitorFrame;}
        @Override public CompoundTag standby(){return passiveDesktop;}
        byte[] monitorFrame=new byte[0];
        ItemStack cell=ItemStack.EMPTY;
        long cellInserted;
        long audioPowerOn=-1;
        private int modules;

        void seatCell(ServerPlayer player,ItemStack held){
            if(!cell.isEmpty()){notice(player,"cell_occupied");return;}
            long time=EnergyCell.clock(player.serverLevel());
            EnergyCell.update(held,time,false);
            if(held.isEmpty())return;
            cell=held.split(1);
            EnergyCell.activate(cell,time,0);
            cellInserted=player.serverLevel().getGameTime()-28;
            touch();
            syncAppearance();
        }

        private UUID cellReleasePlayer;
        private ItemStack cellReleaseStack=ItemStack.EMPTY;
        private long cellReleaseUntil;

        private void authorizeCellRelease(ServerPlayer player){
            cellReleasePlayer=player.getUUID();
            cellReleaseStack=cell;
            cellReleaseUntil=player.serverLevel().getGameTime()+30*20L;
        }

        private void takeAuthorizedCell(ServerPlayer player){
            if(cell.isEmpty())return;
            if(!player.getUUID().equals(cellReleasePlayer)||cellReleaseStack!=cell
                    ||player.serverLevel().getGameTime()>=cellReleaseUntil){
                notice(player,"cell_release_required");
                return;
            }
            cellReleasePlayer=null;
            cellReleaseStack=ItemStack.EMPTY;
            removeCell(player);
            notice(player,"cell_released");
        }

        private void removeCell(ServerPlayer player){
            if(cell.isEmpty())return;
            var removed=cell;
            cell=ItemStack.EMPTY;
            EnergyCell.update(removed,EnergyCell.clock(player.serverLevel()),false);
            if(!removed.isEmpty()){
                int remaining=EnergyCell.CAPACITY-removed.getDamageValue();
                if(remaining>=2){
                    removed.setDamageValue(EnergyCell.CAPACITY-remaining/2);
                    player.getInventory().placeItemBackInInventory(removed);
                }
            }
            touch();
            syncAppearance();
        }

        private void bunkerView(CompoundTag view){
            view.putBoolean("BunkerDimension",level!=null&&level.dimension().equals(Bunkers.KEY));
            view.putInt("CellEnergy",cell.isEmpty()?0:EnergyCell.CAPACITY-cell.getDamageValue());
            view.putBoolean("CellInstalled",!cell.isEmpty());
            view.putInt("ConnectedModules",modules);
            if(level instanceof ServerLevel server){
                var storage=EnergyWires.get(server).storageStats(server,worldPosition);
                view.putInt("ConnectedModules",modules+storage.count()+storage.recyclers()+storage.displays()+storage.calibrators());
                view.putInt("StorageCapacity",storage.capacity());
                view.putInt("StoredEnergy",storage.stored());
                view.putInt("GridEnergy",storage.available());
            }
        }

        CompoundTag passiveDesktop=new CompoundTag();
        private CompoundTag windowLayout=new CompoundTag();
        private Viewer activeViewer;
        private long idleUntil;
        private String preparedMount="";

        void touch(){
            if(!powered||level==null)return;
            long deadline=level.getGameTime()+IDLE_TICKS;
            if(idleUntil!=deadline){
                idleUntil=deadline;
                setChanged();
            }
        }

        void setPower(boolean value){
            if(value==powered){
                if(value)touch();
                return;
            }
            powered=value;
            audioPowerOn=value&&level!=null?level.getGameTime():-1;
            if(value)touch();
            else{
                idleUntil=0;
                monitorFrame=new byte[0];
                if(level instanceof ServerLevel world)VantAudio.stop(world.getServer(),audioId(world,worldPosition));
            }
            syncAppearance();
        }

        private void tickPower(){
            if(level instanceof ServerLevel world&&world.getGameTime()%20==0){
                if(EnergyCell.update(cell,EnergyCell.clock(world),true))syncAppearance();
                if(powered&&activeViewer==null){
                    advanceDeparture(world.getServer().overworld().getGameTime());
                    refreshPassiveDesktop();
                }
                if(activeViewer!=null&&world.getGameTime()%100==0){
                    var connected=new HashSet<BlockPos>();
                    for(int i=0;i<3;i++)connected.addAll(PowerCables.connectedDevices(world,worldPosition,i,false));
                    if(modules!=connected.size()){modules=connected.size();syncAppearance();}
                }
            }
            if(!powered||level==null)return;
            if(idleUntil==0)touch();
            else if(level.getGameTime()>=idleUntil)setPower(false);
        }

        private CompoundTag passiveView(){
            var out=VbotDesktopState.publicView(workspace(this),windowLayout);
            if(out.getBoolean("Locked"))return out;
            var locked=out.getCompound("LockedApps");
            if(!locked.getBoolean("bunker"))bunkerView(out);
            out.putString("TerminalCode",terminalCode);
            out.putInt("Credits",desktop.getInt("Credits"));
            out.put("Layout",desktop.getCompound("Layout").copy());
            if(!locked.getBoolean("terrain"))out.put("Files",list(desktop.getCompound("Files")));
            if(!locked.getBoolean("depart"))out.put("Routes",list(desktop.getCompound("Files")));
            if(!locked.getBoolean("shop")){
                out.put("Products",products(false,null));
                out.put("Unlocked",desktop.getCompound("Products").copy());
            }
            if(!locked.getBoolean("settings")){
                writeZone(out);
                out.putBoolean("CanDetachCell",!cell.isEmpty());
            }
            if(level instanceof ServerLevel server){
                var vant=Vant.get(server.getServer());
                long time=server.getServer().overworld().getGameTime();
                if(out.contains("Journal",Tag.TAG_LIST))out.putLong("Now",time);
                out.putInt("Credits",vant.credits(this));
                if(!locked.getBoolean("shop"))out.put("Orders",orders(this,time));
                vant.walletView(this,out);
                var visibleWallets=out.getCompound("Balances");
                var visibleCodes=new HashSet<String>();
                for(String id:out.getCompound("Nodes").getAllKeys()){
                    var file=out.getCompound("Nodes").getCompound(id);
                    if(file.contains("Wallet",Tag.TAG_STRING))visibleCodes.add(file.getString("Wallet"));
                }
                for(String code:List.copyOf(visibleWallets.getAllKeys()))if(!visibleCodes.contains(code))visibleWallets.remove(code);
                if(!locked.getBoolean("depart")||!locked.getBoolean("connect"))departureView(out,time);
                if(!locked.getBoolean("disks"))diskOperationView(out,time,null);
            }
            diskView(out,!locked.getBoolean("disks"),windowLayout.getString("Inspected"));
            return out;
        }

        private void departureView(CompoundTag out,long time){
            out.putString("DispatchPath",departurePath);
            out.putLong("Calibration",Math.max(0,departureReady-time));
            out.putBoolean("Calibrated",departureCalibrated);
            out.putIntArray("Signal",departurePath.isEmpty()?new int[0]:UesSignal.target(departureSeed));
        }

        private void diskOperationView(CompoundTag out,long time,Discovery scan){
            boolean searching=scan!=null&&scan.ready>0;
            boolean copying=scan!=null&&scan.copyReady>0;
            long deadline=searching?scan.ready:copying?scan.copyReady:ready;
            out.putLong("Remaining",Math.max(0,deadline-time));
            out.putInt("Duration",searching?scan.duration:copying?scan.copyDuration:duration);
            out.putString("Operation",searching?"scan":copying?"copy":operation);
            if(pendingSlot>=0&&pendingSlot<disks.size())
                out.putString("PendingName",disks.get(pendingSlot).getHoverName().getString());
        }

        private void diskView(CompoundTag out,boolean unlocked,String inspected){
            out.putBoolean("ScanReady",!knownDisks.isEmpty()||disks.isEmpty());
            out.putInt("UnknownDisks",unknownDisks());
            var icons=new ListTag();
            var drives=new ListTag();
            for(var stack:disks){
                var row=new CompoundTag();
                row.putString("Name",stack.getHoverName().getString());
                String id=mount(stack);
                row.putString("Mount",id);
                icons.add(row);
                if(!unlocked)continue;
                if(id.equals(inspected)||knownDisks.contains(id)){
                    var details=VantFiles.names(VantFiles.contents(data(stack)));
                    details.merge(row);
                    if(knownDisks.contains(id))drives.add(details);
                    if(id.equals(inspected))out.put("Inspect",details.copy());
                }
            }
            out.put("DiskIcons",icons);
            out.put("Disks",drives);
        }

        void refreshPassiveDesktop(){
            var current=passiveView();
            if(!current.equals(passiveDesktop)){
                passiveDesktop=current;
                var state=getBlockState();
                if(level!=null)level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
            }
        }

        void syncAppearance(){
            if(level instanceof ServerLevel)passiveDesktop=passiveView();
            setChanged();
            var state=getBlockState();
            if(level!=null)level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
        }

        private void writeAppearance(CompoundTag tag){
            tag.putBoolean("Powered",powered);
            tag.putInt("Tint",tint);
        }

        private void readAppearance(CompoundTag tag){
            powered=!tag.contains("Powered")||tag.getBoolean("Powered");
            tint=tag.contains("Tint")?tag.getInt("Tint"):0xffffff;
        }
        private String terminalCode="",departurePath="";
        private long departureSeed,departureReady;
        private boolean departureCalibrated;
        private int zoneWidth=3,zoneDepth=3,zoneHeight=3;
        private boolean showZone;
        private final CompoundTag desktop=new CompoundTag();
        private final List<ItemStack> disks=new ArrayList<>();
        private final Set<String> knownDisks=new HashSet<>();
        ItemStack driveModel=ItemStack.EMPTY;
        private long ready;
        private int pendingSlot=-1, duration, revision;
        private String operation="";
        Machine(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);}
        AABB departureArea(){
            Direction forward=getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
            Direction side=forward.getClockWise();
            BlockPos start=worldPosition.relative(forward).relative(side,-zoneWidth/2);
            BlockPos end=worldPosition.relative(forward,zoneDepth).relative(side,(zoneWidth-1)/2);
            return new AABB(Math.min(start.getX(),end.getX()),worldPosition.getY(),Math.min(start.getZ(),end.getZ()),
                    Math.max(start.getX(),end.getX())+1,worldPosition.getY()+zoneHeight,Math.max(start.getZ(),end.getZ())+1);
        }

        boolean showDepartureZone(){return showZone;}

        private void writeZone(CompoundTag tag){
            tag.putInt("ZoneWidth",zoneWidth);tag.putInt("ZoneDepth",zoneDepth);tag.putInt("ZoneHeight",zoneHeight);
            tag.putBoolean("ShowZone",showZone);
        }

        private void readZone(CompoundTag tag){
            zoneWidth=tag.contains("ZoneWidth")?Math.clamp(tag.getInt("ZoneWidth"),1,11):3;
            zoneDepth=tag.contains("ZoneDepth")?Math.clamp(tag.getInt("ZoneDepth"),1,11):3;
            zoneHeight=tag.contains("ZoneHeight")?Math.clamp(tag.getInt("ZoneHeight"),1,8):3;
            showZone=tag.getBoolean("ShowZone");
        }

        void configureZone(int width,int depth,int height,boolean visible){
            zoneWidth=width;zoneDepth=depth;zoneHeight=height;showZone=visible;
            setChanged();
            var state=getBlockState();
            if(level!=null)level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
        }

        private int unknownDisks(){
            return disks.size()-knownDisks.size();
        }

        private void discoverDisks(){
            for(var disk:disks)knownDisks.add(mount(disk));
            setChanged();
        }

        private int diskSlot(String id){
            if(id.isEmpty())return -1;
            for(int i=0;i<disks.size();i++)if(mount(disks.get(i)).equals(id))return i;
            return -1;
        }

        private int removalSlot(){
            int selected=diskSlot(preparedMount);
            return selected>=0?selected:disks.size()-1;
        }

        private ItemStack visibleDisk(){
            int slot=removalSlot();
            return slot<0?ItemStack.EMPTY:disks.get(slot);
        }

        @Override public CompoundTag getUpdateTag(HolderLookup.Provider access){
            var tag=new CompoundTag();
            writeZone(tag);
            writeAppearance(tag);
            tag.putLong("AudioPowerOn",audioPowerOn);
            if(!cell.isEmpty())tag.put("Cell",cell.save(access));
            tag.putLong("CellInserted",cellInserted);
            ItemStack visibleDisk=visibleDisk();
            if(!visibleDisk.isEmpty())tag.put("DriveModel",FloppyItem.eraseFiles(visibleDisk).save(access));
            tag.putByteArray("Monitor",monitorFrame);
            tag.put("PassiveDesktop",passiveDesktop.isEmpty()&&level instanceof ServerLevel?passiveView():passiveDesktop.copy());
            return tag;
        }

        @Override public void handleUpdateTag(CompoundTag tag,HolderLookup.Provider access){
            readZone(tag);
            readAppearance(tag);
            audioPowerOn=tag.contains("AudioPowerOn")?tag.getLong("AudioPowerOn"):-1;
            cell=ItemStack.parseOptional(access,tag.getCompound("Cell"));
            cellInserted=tag.getLong("CellInserted");
            driveModel=ItemStack.parseOptional(access,tag.getCompound("DriveModel"));
            monitorFrame=tag.getByteArray("Monitor");
            passiveDesktop=tag.getCompound("PassiveDesktop");
        }

        @Override public void onDataPacket(net.minecraft.network.Connection connection,
                net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket packet,HolderLookup.Provider access){
            handleUpdateTag(packet.getTag(),access);
        }

        @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket(){
            return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
        }

        private void selectDeparture(String path,long seed){
            departurePath=path;
            departureSeed=seed;
            departureReady=0;
            departureCalibrated=false;
            setChanged();
        }

        private void advanceDeparture(long now){
            if(departureReady>0&&now>=departureReady){
                departureCalibrated=true;
                departureReady=0;
                VantWorkspace.log(workspace(this),now,"departure_calibrated",departurePath);
                setChanged();
            }
        }

        @Override public void onLoad(){
            super.onLoad();
            if(getLevel() instanceof ServerLevel world&&world.getServer().overworld()!=null)
                get(world.getServer()).terminalCode(this);
        }

        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.saveAdditional(tag,access);
            writeAppearance(tag);
            if(!cell.isEmpty())tag.put("Cell",cell.save(access));
            tag.putLong("CellInserted",cellInserted);
            tag.putLong("IdleUntil",idleUntil);
            tag.put("WindowLayout",windowLayout.copy());
            tag.putString("PreparedMount",preparedMount);
            var contents=new ListTag();
            for(ItemStack item:disks)contents.add(item.save(access));
            tag.put("Disks",contents);
            var known=new ListTag();
            for(var disk:disks){
                String id=mount(disk);
                if(knownDisks.contains(id))known.add(StringTag.valueOf(id));
            }
            tag.put("KnownDisks",known);
            tag.put("Desktop",desktop.copy());
            writeZone(tag);
            tag.putString("DeparturePath",departurePath);
            tag.putLong("DepartureSeed",departureSeed);
            tag.putLong("DepartureReady",departureReady);
            tag.putBoolean("DepartureCalibrated",departureCalibrated);
            if(!terminalCode.isEmpty())tag.putString("TerminalCode",terminalCode);
            tag.putLong("Ready",ready);
            tag.putInt("Duration",duration);
            tag.putInt("Slot",pendingSlot);
            tag.putString("Operation",operation);
        }
        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.loadAdditional(tag,access);
            readAppearance(tag);
            cell=ItemStack.parseOptional(access,tag.getCompound("Cell"));
            cellInserted=tag.getLong("CellInserted");
            idleUntil=tag.getLong("IdleUntil");
            windowLayout=tag.getCompound("WindowLayout");
            preparedMount=tag.getString("PreparedMount");
            disks.clear();
            for(String key:List.copyOf(desktop.getAllKeys()))desktop.remove(key);
            desktop.merge(tag.getCompound("Desktop"));
            readZone(tag);
            departurePath=tag.getString("DeparturePath");
            departureSeed=tag.getLong("DepartureSeed");
            departureReady=tag.getLong("DepartureReady");
            departureCalibrated=tag.getBoolean("DepartureCalibrated");
            terminalCode=tag.getString("TerminalCode");
            for(Tag raw:tag.getList("Disks",Tag.TAG_COMPOUND))
                ItemStack.parse(access,raw).filter(Vant::isDisc).ifPresent(stack->{
                    if(mount(stack).isEmpty())assignMount(stack);
                    if(disks.size()<LEGACY_BAYS)disks.add(stack);
                });
            knownDisks.clear();
            for(Tag raw:tag.getList("KnownDisks",Tag.TAG_STRING)){
                String id=raw.getAsString();
                if(diskSlot(id)>=0)knownDisks.add(id);
            }
            ready=tag.getLong("Ready");
            pendingSlot=tag.getInt("Slot");
            operation=tag.getString("Operation");
            duration=tag.contains("Duration")?tag.getInt("Duration"):100;
            if(operation.equals("eject")){
                if(pendingSlot>=0&&pendingSlot<disks.size())preparedMount=mount(disks.get(pendingSlot));
                ready=0;pendingSlot=-1;operation="";
            }
            if(pendingSlot<0||pendingSlot>=disks.size())ready=0;
        }
    }

    private static void notice(ServerPlayer player,String message){
        HudNotices.send(player,UiText.component("vant."+message));
    }
    private boolean menuInUse(Machine machine){
        return machine.activeViewer!=null||TerminalKeyboard.reserved(machine);
    }

    private void open(ServerPlayer player,BlockPos pos,boolean admin){
        var terminal=!admin&&player.serverLevel().getBlockEntity(pos) instanceof Machine machine?machine:null;
        if(!admin&&(terminal==null||!terminal.powered))return;
        if(terminal!=null&&(menuInUse(terminal)||cellFit.active(player))){
            TerminalKeyboard.stop(player,terminal);
            notice(player,"terminal_busy");return;
        }
        player.closeContainer();
        var viewer=new Viewer(player.getRandom().nextLong(),player.serverLevel(),pos==null?null:pos.immutable(),admin,new Discovery(),new VantWorkspace.Session());
        releaseViewer(player,viewers.put(player.getUUID(),viewer));
        if(terminal!=null){
            terminal.activeViewer=viewer;
            terminal.touch();
        }
        send(player,viewer,true,"");
    }
    private static Machine machine(ServerPlayer player,Viewer viewer){
        if(viewer.admin()||player.serverLevel()!=viewer.level()||!player.isAlive()||player.isSpectator()||Knockout.down(player)
                ||!viewer.pos().closerToCenterThan(player.position(),7)||!viewer.level().hasChunkAt(viewer.pos()))return null;
        return viewer.level().getBlockEntity(viewer.pos()) instanceof Machine machine&&machine.powered&&machine.activeViewer==viewer?machine:null;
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
    private static ListTag products(boolean activeOnly,ServerPlayer buyer){
        var result=new ListTag();
        for(var product:BunkerEconomy.Product.values()){
            var item=product.item();
            boolean retired=LegacyAccess.retiredItem(item);
            if(activeOnly&&retired)continue;
            var row=new CompoundTag();
            row.putString("Id",product.name());
            row.putString("Item",net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString());
            row.putInt("Cost",buyer==null?product.cost:product.priceFor(buyer));
            row.putInt("Count",product.count);
            row.putBoolean("Retired",retired);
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
        }
        {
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
                var selectedProduct=product(raw.getAsString());
                if(selectedProduct==null||LegacyAccess.retiredItem(selectedProduct.item()))return "invalid_disk";
                if(unique.add(raw.getAsString()))selected.add(raw.copy());
            }
            row.put("Products",selected);
            var firmware=VantFiles.firmware(request);
            row.put("Firmware",firmware);
            int files=recordLocations(player,row).size();
            if(files==0&&selected.isEmpty()&&firmware.isEmpty()&&!credit)return "empty_disk";
            if(size(row,files)>MAX_SIZE || files+(credit?1:0)+(selected.isEmpty()?0:1)+(firmware.isEmpty()?0:1)>VantFiles.MAX_FILES)return "too_large";
        }
        catalog.put(row.getString("Id"),row);
        setDirty();
        player.getInventory().placeItemBackInInventory(disk(row));
        for(var online:player.server.getPlayerList().getPlayers())sendCatalog(online);
        return "created";
    }

    private String finish(ServerPlayer player,Machine machine,Discovery scan){
        if(scan.copyReady>0&&scan.copyReady<=now(player)){
            scan.copyReady=0;
            return copyFile(player,machine,scan);
        }
        if(scan.ready>0&&scan.ready<=now(player)){
            scan.ready=0;
            if(scan.startingRevision!=machine.revision)return "scan_changed";
            machine.discoverDisks();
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
        if(!action.equals("write"))return "";
        String result=importFiles(player,machine,stack);
        if(result.equals("written"))log(player,machine,"write",scan.completedName);
        return result;
    }

    static void quickEject(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event){
        var user=event.getEntity();
        if(!user.isShiftKeyDown()||user.isSpectator())return;
        var level=event.getLevel();
        var pos=event.getPos();
        var state=level.getBlockState(pos);
        if(!state.is(COMPUTER.get())||Computer.part(state,event.getHitVec())!=Computer.Part.DRIVE)return;
        if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Machine machine)
            get(player.server).takeDisk(player,machine);
        event.setCancellationResult(InteractionResult.sidedSuccess(level.isClientSide));
        event.setCanceled(true);
    }

    private void takeDisk(ServerPlayer player,Machine machine){
        if(machine.activeViewer==null&&machine.ready>0&&machine.ready<=now(player))
            finish(player,machine,new Discovery());
        if(machine.ready>0||machine.activeViewer!=null&&machine.activeViewer.discovery().copyReady>0){
            notice(player,"busy");
            return;
        }
        int slot=machine.removalSlot();
        if(slot<0){notice(player,"empty_disks");return;}
        var disk=machine.disks.remove(slot);
        machine.preparedMount="";
        forgetMount(machine,disk);
        player.getInventory().placeItemBackInInventory(disk);
        machine.touch();
        machine.syncAppearance();
        VbotSounds.play(player.serverLevel(),machine.getBlockPos(),VbotSounds.CD_EJECT.get(),VbotSounds.DRIVE_VOLUME);
        log(player,machine,"eject",disk.getHoverName().getString());
        notice(player,"ejected");
    }

    private static String audioId(ServerLevel level,BlockPos pos){
        return "VBOT:"+level.dimension().location()+":"+pos.asLong();
    }

    private int credits(Machine machine){
        long total=machine.desktop.getInt("Credits");
        for(String id:walletFiles(machine))total+=wallets.getInt(id);
        return (int)Math.min(Integer.MAX_VALUE,total);
    }

    private String order(ServerPlayer player,Machine machine,ListTag requested){
        var account=machine.desktop;
        var allowed=branch(account,"Products");
        var unique=new HashSet<String>();
        var deliveries=account.getList("Deliveries",Tag.TAG_COMPOUND);
        var items=new ListTag();
        int cost=0,seconds=180;
        boolean includesRecycler=false;
        for(Tag entry:requested){
            String key=entry.getAsString();
            var product=product(key);
            if(product==null||LegacyAccess.retiredItem(product.item())||!allowed.contains(key)||!unique.add(key))return "invalid_order";
            if(product==BunkerEconomy.Product.LOADOUT_EXTENDED){
                if(BunkerPanel.profile(player).getBoolean("LoadoutUpgrade"))return "invalid_order";
                for(Tag existing:deliveries)if(((CompoundTag)existing).getList("Items",Tag.TAG_STRING).contains(entry))return "invalid_order";
            }
            int price=product.priceFor(player);
            cost+=price;
            seconds+=deliveryExtra(price);
            includesRecycler|=product==BunkerEconomy.Product.RECYCLER;
            items.add(entry.copy());
        }
        if(items.isEmpty()||deliveries.size()>=16)return "invalid_order";
        if(credits(machine)<cost)return "insufficient";
        int wallet=account.getInt("Credits");
        int paid=Math.min(wallet,cost);
        account.putInt("Credits",wallet-paid);
        int remainder=cost-paid;
        for(String id:walletFiles(machine)){
            if(remainder==0)break;
            int amount=wallets.getInt(id),debit=Math.min(amount,remainder);
            if(debit>0){wallets.putInt(id,amount-debit);remainder-=debit;setDirty();}
        }
        var delivery=new CompoundTag();
        delivery.put("Items",items);
        delivery.putLong("Due",Math.min(seconds,900)*20L+now(player));
        deliveries.add(delivery);
        account.put("Deliveries",deliveries);
        if(includesRecycler)BunkerEconomy.claimRecycler(player);
        log(player,machine,"order",Integer.toString(cost));
        return "ordered";
    }
    static int deliveryExtra(int price){return Math.max(0,Math.min(720,(price-500)/35));}

    private static void deliver(ServerPlayer player,Machine machine,boolean force){
        var deliveries=machine.desktop.getList("Deliveries",Tag.TAG_COMPOUND);
        int refunded=0;
        boolean changed=false;
        for(int i=deliveries.size()-1;i>=0;i--){
            var delivery=deliveries.getCompound(i);
            if(!force&&delivery.getLong("Due")>now(player))continue;
            for(Tag raw:delivery.getList("Items",Tag.TAG_STRING)){
                var product=product(raw.getAsString());
                if(product==null)continue;
                if(LegacyAccess.retiredItem(product.item()))refunded+=product.cost;
                else if(product==BunkerEconomy.Product.LOADOUT_EXTENDED)BunkerPanel.profile(player).putBoolean("LoadoutUpgrade",true);
                else player.getInventory().placeItemBackInInventory(new ItemStack(product.item(),product.count));
            }
            deliveries.remove(i);
            changed=true;
        }
        if(refunded>0){
            machine.desktop.putInt("Credits",machine.desktop.getInt("Credits")+refunded);
            log(player,machine,"legacy_refunded",Integer.toString(refunded));
        }
        if(changed){machine.setChanged();dirty(player);log(player,machine,"delivery","");notice(player,refunded>0?"legacy_refunded":"delivered");}
    }

    static boolean startStorageFit(ServerPlayer player,EnergyStorage.Unit storage,int slot,InteractionHand hand,ItemStack held){
        var vant=get(player.server);
        return !TerminalKeyboard.active(player)&&!vant.viewers.containsKey(player.getUUID())
                &&vant.cellFit.begin(player,storage,slot,hand,held);
    }

    static boolean startRecyclerFit(ServerPlayer player,PhysicalRecycler.Unit recycler,int slot,InteractionHand hand,ItemStack held){
        var vant=get(player.server);
        return !TerminalKeyboard.active(player)&&!vant.viewers.containsKey(player.getUUID())
                &&vant.cellFit.begin(player,recycler,slot,hand,held);
    }

    static void tick(MinecraftServer server){
        boolean second=server.overworld().getGameTime()%20==0;
        var vant=get(server);
        for(var player:server.getPlayerList().getPlayers()){
            vant.cellFit.tick(player);
            EnergyStorageControl.tick(player);
            RecyclerControl.tick(player);
            if(second)EnergyWires.get(player.serverLevel()).snapshot(player);
            TerminalKeyboard.tick(player);
            var viewer=vant.viewers.get(player.getUUID());
            if(viewer==null||viewer.admin())continue;
            var machine=machine(player,viewer);
            if(machine==null){vant.sendClose(player,viewer);continue;}
            if(second&&viewer.security().open(workspace(machine)))deliver(player,machine,false);
            var scan=viewer.discovery();
            if(machine.ready>0&&machine.ready<=now(player)||scan.ready>0&&scan.ready<=now(player)||scan.copyReady>0&&scan.copyReady<=now(player)){
                String status=vant.finish(player,machine,scan);
                vant.send(player,viewer,false,status);
            }
        }
    }

    private void sendClose(ServerPlayer player,Viewer viewer){
        releaseViewer(player,viewers.remove(player.getUUID()));
        var data=new CompoundTag();
        data.putLong("Token",viewer.token());
        data.putBoolean("Close",true);
        PacketDistributor.sendToPlayer(player,new View(data));
    }

    static String desktopId(ServerLevel level,BlockPos pos,String kind){
        var key=kind+":"+level.dimension().location()+":"+pos.asLong();
        return UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    private void send(ServerPlayer player,Viewer viewer,boolean opening,String status){
        var response=new CompoundTag();
        response.putBoolean("Open",opening);
        response.putLong("Token",viewer.token());
        response.putBoolean("Admin",viewer.admin());
        if(!viewer.admin()){
            response.putString("DesktopId",desktopId(viewer.level(),viewer.pos(),"vb"));
            response.putLong("TerminalPos",viewer.pos().asLong());
        }

        response.putString("Status",status);
        response.put("Products",products(viewer.admin(),viewer.admin()?null:player));
        var locations=RaidLocations.get(player.server);
        if(viewer.admin()){
            response.put("Locations",locations.zoneOptions(player));
            response.put("Groups",locations.groups());
        }else{
            Machine machine=machine(player,viewer);
            if(machine==null){sendClose(player,viewer);return;}
            if(opening)migrate(player,machine);
            var workspace=workspace(machine);
            response.put("WindowLayout",machine.windowLayout.copy());
            VantWorkspace.snapshot(workspace,viewer.security(),response);
            if(!viewer.security().open(workspace)){
                response.remove("Products");
                PacketDistributor.sendToPlayer(player,new View(response));
                return;
            }
            if(viewer.security().allowed(workspace,"bunker"))machine.bunkerView(response);
            response.putBoolean("CanDetachCell",!machine.cell.isEmpty()
                    &&viewer.security().allowed(workspace,"settings"));
            response.putString("TerminalCode",terminalCode(machine));
            response.putLong("Now",now(player));
            machine.advanceDeparture(now(player));
            for(int i=0;i<machine.disks.size();i++){
                var disk=machine.disks.get(i);
                if(!data(disk).getBoolean("Materialized")){
                    machine.disks.set(i,mountDisk(player,disk));
                    machine.setChanged();
                }
            }
            machine.writeZone(response);
            var area=machine.departureArea();
            response.putInt("DispatchRiders",(int)viewer.level().players().stream()
                    .filter(rider->rider.isAlive()&&!rider.isSpectator()&&area.contains(rider.position())).count());
            var windows=machine.desktop;
            if(viewer.security().allowed(workspace,"depart")||viewer.security().allowed(workspace,"connect")){
                machine.departureView(response,now(player));
            }
            var scan=viewer.discovery();
            if(opening&&machine.ready>0&&machine.ready<=now(player))response.putString("Status",finish(player,machine,scan));
            response.putString("CompletedName",scan.completedName);
            response.putInt("ScanCount",scan.count);

            var files=list(windows.getCompound("Files"));
            files.removeIf(entry->liveLocation(locations,(CompoundTag)entry)==null);
            if(viewer.security().allowed(workspace,"terrain"))response.put("Files",files);
            if(viewer.security().allowed(workspace,"depart"))response.put("Routes",files.copy());
            response.put("Layout",windows.getCompound("Layout").copy());
            if(viewer.security().allowed(workspace,"shop")){
                response.put("Unlocked",windows.getCompound("Products").copy());
                response.put("Orders",orders(machine,now(player)));
            }
            response.putInt("Credits",credits(machine));
            walletView(machine,response);
            machine.diskOperationView(response,now(player),scan);
            response.putBoolean("VpftLinked",FieldTerminal.connected(player,viewer.pos()));
            response.put("DeviceFiles",FieldTerminal.deviceFiles(player,viewer.pos()));
            machine.diskView(response,viewer.security().allowed(workspace,"disks"),scan.inspected);
        }
        PacketDistributor.sendToPlayer(player,new View(response));
        if(!viewer.admin()&&viewer.level().getBlockEntity(viewer.pos()) instanceof Machine terminal)
            terminal.refreshPassiveDesktop();
    }

    private void walletView(Machine machine,CompoundTag out){
        var balances=new CompoundTag();
        for(String code:walletFiles(machine))balances.putInt(code,wallets.getInt(code));
        out.put("Balances",balances);
        out.putInt("Wallet",machine.desktop.getInt("Credits"));
    }

    private static ListTag orders(Machine machine,long time){
        var orders=new ListTag();
        for(Tag raw:machine.desktop.getList("Deliveries",Tag.TAG_COMPOUND)){
            var row=((CompoundTag)raw).copy();
            row.putLong("Remaining",Math.max(0,row.getLong("Due")-time));
            orders.add(row);
        }
        return orders;
    }

    private void uploadTrack(ServerPlayer player,Viewer viewer,Machine machine,CompoundTag request){
        var scan=viewer.discovery();
        if(request.getBoolean("Begin")){
            String name=VantWorkspace.cleanName(request.getString("Name"));
            int length=request.getInt("Length");
            if(name.isBlank()||name.length()>44||length<64||length>VantTrackFiles.MAX){send(player,viewer,false,"track_invalid");return;}
            scan.upload=new VantTrackFiles.Upload(name,length,now(player)+600);
            return;
        }
        var upload=scan.upload;
        if(upload==null)return;
        byte[] chunk=request.getByteArray("Chunk");
        if(now(player)>upload.expires||chunk.length==0||chunk.length>VantTrackFiles.CHUNK
                ||request.getInt("Offset")!=upload.bytes.size()||chunk.length>upload.length-upload.bytes.size()){
            scan.upload=null;
            send(player,viewer,false,"track_invalid");
            return;
        }
        upload.bytes.writeBytes(chunk);
        if(upload.bytes.size()!=upload.length)return;
        scan.upload=null;
        var nodes=branch(workspace(machine),"Nodes");
        if(nodes.size()>=VantWorkspace.MAX_NODES){send(player,viewer,false,"desktop_full");return;}
        byte[] bytes=upload.bytes.toByteArray();
        int duration=VantTrackFiles.duration(bytes);
        if(duration<=0){send(player,viewer,false,"track_invalid");return;}
        try{
            String id=VantTrackFiles.store(player.server,bytes);
            if(id.isEmpty()){send(player,viewer,false,"track_storage_full");return;}
            var file=VantAudio.file(upload.name,id,(duration+19)/20);
            if(file.isEmpty()){send(player,viewer,false,"track_invalid");return;}
            file.putInt("Ticks",duration);
            nodes.put(file.getString("Id"),file);
            log(player,machine,"file_copy",file.getString("Name"));
            send(player,viewer,false,"track_imported");
        }catch(java.io.IOException error){send(player,viewer,false,"track_invalid");}
    }

    private static void rememberWindows(Machine machine,CompoundTag request){
        if(!request.contains("WindowLayout",Tag.TAG_COMPOUND))return;
        var layout=VbotDesktopState.validate(request.getCompound("WindowLayout"),workspace(machine));
        if(!layout.equals(machine.windowLayout)){
            machine.windowLayout=layout;
            machine.syncAppearance();
        }
    }

    private void answer(ServerPlayer player,CompoundTag request){
        var viewer=viewers.get(player.getUUID());
        if(viewer==null||request.getLong("Token")!=viewer.token())return;
        String action=request.getString("Action");
        if(action.equals("close")){
            var terminal=machine(player,viewer);
            if(terminal!=null&&viewer.security().open(workspace(terminal)))
                rememberWindows(terminal,request);
            releaseViewer(player,viewers.remove(player.getUUID()));
            return;
        }
        if(viewer.admin()){
            if(!player.hasPermissions(2)){sendClose(player,viewer);return;}
            send(player,viewer,false,action.equals("create")?create(player,request):"");
            return;
        }
        var machine=machine(player,viewer);
        if(machine==null){sendClose(player,viewer);return;}
        var workspace=workspace(machine);
        var security=viewer.security();
        if(action.equals("key_tap")){
            if(TerminalKeyboard.press(player,machine))
                VbotSounds.play(player.serverLevel(),machine.getBlockPos(),VbotSounds.CLICK.get(),VbotSounds.CLICK_VOLUME);
            machine.touch();
            return;
        }
        if(action.equals("activity")){
            machine.touch();
            return;
        }
        if(!action.equals("monitor")&&!action.equals("sync")&&!action.equals("windows"))machine.touch();
        if(action.equals("windows")){
            if(security.open(workspace))rememberWindows(machine,request);
            return;
        }
        if(action.equals("unlock")){
            String app=request.getString("Id");
            if(!security.open(workspace)&&!app.equals("desktop"))return;
            String result=security.verify(workspace,app,request.getString("Password"),now(player));
            if(result.equals("unlocked")&&VantWorkspace.APPS.contains(app))log(player,machine,"app_open",app);
            send(player,viewer,false,result);
            return;
        }
        if(action.equals("monitor")){
            byte[] frame=request.getByteArray("Frame");
            if(frame.length!=0&&(!security.open(workspace)||!VbotMonitorFrame.valid(frame)
                    ||viewer.discovery().nextMonitor>now(player)))return;
            if(!java.util.Arrays.equals(frame,machine.monitorFrame)){
                machine.monitorFrame=frame;
                machine.syncAppearance();
            }
            if(frame.length!=0)viewer.discovery().nextMonitor=now(player)+8;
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
                if(request.getString("Id").equals("desktop"))machine.monitorFrame=new byte[0];
                machine.syncAppearance();
                log(player,machine,"password","");
            }
            send(player,viewer,false,result);
            return;
        }
        if(action.equals("cell_release_arm")){
            if(!security.allowed(workspace,"settings")){
                send(player,viewer,false,"denied");
            }else if(machine.cell.isEmpty()){
                send(player,viewer,false,"cell_release_missing");
            }else{
                machine.authorizeCellRelease(player);
                send(player,viewer,false,"cell_release_armed");
                notice(player,"cell_release_armed");
            }
            return;
        }
        if(action.equals("departure_zone")){
            if(!security.allowed(workspace,"settings")){send(player,viewer,false,"password_required");return;}
            int width=request.getInt("ZoneWidth"),depth=request.getInt("ZoneDepth"),height=request.getInt("ZoneHeight");
            if(width<1||width>11||depth<1||depth>11||height<1||height>8){
                send(player,viewer,false,"dispatch_bad_zone");
                return;
            }
            machine.configureZone(width,depth,height,request.getBoolean("ShowZone"));
            log(player,machine,"departure_zone",width+"×"+depth+"×"+height);
            send(player,viewer,false,"desktop_saved");
            return;
        }
        if(action.startsWith("desktop_")){
            String operation=action.substring(8);
            if(operation.equals("sort")&&!security.allowed(workspace,"settings")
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
                            ItemStack empty=FloppyItem.eraseFiles(item);
                            forgetMount(machine,item);
                            machine.disks.remove(item);
                            if(machine.preparedMount.equals(id))machine.preparedMount="";
                            machine.syncAppearance();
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
        if((Set.of("scan","write","fund","transfer","copy_file").contains(action)&&!security.allowed(workspace,"disks"))
                ||action.equals("order")&&!security.allowed(workspace,"shop")
                ||(action.equals("depart")||action.equals("prepare_depart"))&&!security.allowed(workspace,"depart")
                ||action.equals("tune_depart")&&!security.allowed(workspace,"connect")
                ||(action.equals("music")||action.equals("track_add")||action.equals("track_upload"))&&!security.allowed(workspace,"music")){
            send(player,viewer,false,"password_required");
            return;
        }
        if(action.equals("track_upload")){
            uploadTrack(player,viewer,machine,request);
            return;
        }
        machine.advanceDeparture(now(player));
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
        if(machine.ready>0||scan.ready>0||scan.copyReady>0){send(player,viewer,false,"busy");return;}
        if(action.equals("scan")){
            scan.startingRevision=machine.revision;
            scan.count=machine.unknownDisks();
            scan.duration=CalibrationEffects.duration(machine,scan.count*20);
            if(scan.duration==0){
                machine.discoverDisks();
                log(player,machine,"scan",Integer.toString(scan.count));
                send(player,viewer,false,"scanned");
            }else{
                scan.ready=now(player)+scan.duration;
                send(player,viewer,false,"");
            }
            return;
        }
        switch(action){
            case "write"->{
                String id=request.getString("Mount");
                int slot=machine.diskSlot(id);
                if(slot<0){status="invalid_disk";break;}
                if(!machine.knownDisks.contains(id)){status="scan_required";break;}
                if(VantFiles.contents(data(machine.disks.get(slot))).isEmpty()){
                    status="invalid_disk";break;
                }
                machine.pendingSlot=slot;
                machine.operation=action;
                machine.duration=CalibrationEffects.duration(machine,40+player.getRandom().nextInt(61));
                machine.ready=now(player)+machine.duration;
                machine.setChanged();
            }
            case "copy_file"->{
                String id=request.getString("Id"),mount=request.getString("Mount");
                var file=VantWorkspace.node(workspace,id);
                if(file.isEmpty()||file.getString("Kind").equals("folder")||
                        machine.disks.stream().noneMatch(disk->mount(disk).equals(mount))){status="invalid_disk";break;}
                scan.copyNode=id;scan.copyMount=mount;scan.copyRevision=machine.revision;
                scan.copyDuration=CalibrationEffects.duration(machine,30);
                scan.copyReady=now(player)+scan.copyDuration;
                status="";
            }
            case "wallet_transfer"->status=moveCredits(machine,request);
            case "track_add"->{
                if(!player.hasPermissions(2)){status="denied";break;}
                var nodes=branch(workspace,"Nodes");
                if(nodes.size()>=VantWorkspace.MAX_NODES){status="desktop_full";break;}
                var file=VantAudio.file(request.getString("Name"),request.getString("Sound"),request.getInt("Seconds"));
                if(file.isEmpty()){status="bad_name";break;}
                nodes.put(file.getString("Id"),file);
                log(player,machine,"file_copy",file.getString("Name"));
                status="desktop_saved";
            }
            case "music"->{
                var file=VantWorkspace.node(workspace,request.getString("Id"));
                VantAudio.control(player,audioId(viewer.level(),viewer.pos()),
                        net.minecraft.world.phys.Vec3.atCenterOf(viewer.pos()),false,file,VantAudio.queue(workspace.getCompound("Nodes"),request),request);
            }
            case "get_device_file"->{
                var nodes=branch(workspace,"Nodes");
                var file=FieldTerminal.fromDevice(player,viewer.pos(),request.getString("Id"));
                if(file.isEmpty()){status="port_required";break;}
                if(!nodes.contains(file.getString("Id"))&&nodes.size()>=VantWorkspace.MAX_NODES){status="desktop_full";break;}
                file.remove("Parent");
                nodes.put(file.getString("Id"),file);
                log(player,machine,"file_copy",file.getString("Name"));
                status="file_copied";
            }
            case "install_vpft"->{
                String id=request.getString("Id");
                var original=VantWorkspace.node(workspace,id);
                if(!FieldTerminal.connected(player,viewer.pos())){status="port_required";break;}
                if(original.isEmpty()){status="desktop_missing";break;}
                var file=original.copy();
                file.putString("Id",id);
                if(file.getString("Kind").equals("firmware")){
                    if(!FieldTerminal.install(player,viewer.pos(),file)){status="already_installed";break;}
                    status="firmware_installed";
                }else if(FieldTerminal.receiveFile(player,viewer.pos(),file)){
                    status="device_moved";
                }else{status="device_file_unsupported";break;}
                removeFile(machine,id,file);
                log(player,machine,"file_move",file.getString("Name"));
            }
            case "order"->status=order(player,machine,request.getList("Products",Tag.TAG_STRING));
            case "prepare_depart"->{
                String path=request.getString("Path");
                var file=machine.desktop.getCompound("Files").getCompound(path);
                if(liveLocation(RaidLocations.get(player.server),file)==null){
                    machine.selectDeparture("",0);
                    status="invalid_path";
                }else if(!path.equals(machine.departurePath)){
                    machine.selectDeparture(path,player.getRandom().nextLong());
                    status="dispatch_selected";
                }
            }
            case "tune_depart"->{
                if(machine.departurePath.isEmpty())status="dispatch_need_location";
                else if(machine.departureCalibrated||machine.departureReady>0)status="veot_busy";
                else if(!UesSignal.matches(machine.departureSeed,request.getIntArray("Values")))status="veot_retry";
                else{
                    machine.departureReady=now(player)+UesSignal.HOLD_TICKS;
                    machine.setChanged();
                    status="";
                }
            }
            case "depart"->{
                String path=request.getString("Path");
                var locations=RaidLocations.get(player.server);
                var file=machine.desktop.getCompound("Files").getCompound(path);
                var destination=liveLocation(locations,file);
                var zone=machine.departureArea();
                if(destination==null)status="invalid_path";
                else if(!machine.departureCalibrated||!path.equals(machine.departurePath))status="veot_need_calibration";
                else if(!zone.contains(player.position()))status="dispatch_stand_in_zone";
                else if(ToxinIllness.interrupt(player))status="busy";
                else{
                    var group=player.serverLevel().players().stream().filter(member->member.isAlive()&&!member.isSpectator()
                            &&zone.contains(member.position())).toList();
                    int sent=Raids.deployGroup(player,group,destination);
                    if(sent>0){
                        machine.selectDeparture("",0);
                        log(player,machine,"departure",path+" / "+sent);
                    }
                    if(player.serverLevel()!=viewer.level()){sendClose(player,viewer);return;}
                    status=sent>0?"dispatch_partial":"departure_failed";
                }
            }
            default->status="invalid_disk";
        }
        send(player,viewer,false,status);
    }

    private String moveCredits(Machine machine,CompoundTag request){
        String source=request.getString("From"),target=request.getString("To");
        int amount=request.getInt("Value");
        var available=walletFiles(machine);
        if(!available.contains(target)||(!source.isEmpty()&&!available.contains(source))||source.equals(target))return "invalid_disk";
        if(amount<=0||amount>CAPACITY-wallets.getInt(target))return "invalid_amount";
        int balance=source.isEmpty()?machine.desktop.getInt("Credits"):wallets.getInt(source);
        if(balance<amount)return "insufficient";
        if(source.isEmpty())machine.desktop.putInt("Credits",balance-amount);
        else wallets.putInt(source,balance-amount);
        wallets.putInt(target,wallets.getInt(target)+amount);
        setDirty();
        machine.setChanged();
        return "transferred";
    }

    static void commands(RegisterCommandsEvent event){
        var root=event.getDispatcher().register(Commands.literal("raidvant").requires(source->source.hasPermission(2))
                .then(Commands.literal("disks").executes(c->{var p=c.getSource().getPlayerOrException();get(p.server).open(p,null,true);return 1;}))
                .then(Commands.literal("give").executes(c->{
                    var p=c.getSource().getPlayerOrException();
                    p.getInventory().placeItemBackInInventory(new ItemStack(COMPUTER.get()));
                    p.getInventory().placeItemBackInInventory(new ItemStack(CREDIT.get()));
                    return 1;
                }))
                .then(Commands.literal("vsc").then(Commands.argument("amount",IntegerArgumentType.integer(0,BunkerEconomy.LIMIT))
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
                    if(machine==null)return 0;
                    deliver(player,machine,true);return 1;
                })));
        root.addChild(Commands.literal("credits").redirect(root.getChild("vsc")).build());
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
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"vant_view"));
        static final StreamCodec<io.netty.buffer.ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data);
        @Override public Type<View> type(){return TYPE;}
    }
    record Action(CompoundTag data) implements CustomPacketPayload {
        static final Type<Action> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"vant_action"));
        static final StreamCodec<io.netty.buffer.ByteBuf,Action> CODEC=ByteBufCodecs.COMPOUND_TAG.map(Action::new,Action::data);
        @Override public Type<Action> type(){return TYPE;}
    }
    static void network(RegisterPayloadHandlersEvent event){
        var registrar=event.registrar("1");
        registrar.playToClient(View.TYPE,View.CODEC,(p,ctx)->ctx.enqueueWork(()->VantScreen.receive(p.data())));
        registrar.playToServer(Action.TYPE,Action.CODEC,(p,ctx)->ctx.enqueueWork(()->{
            if(ctx.player() instanceof ServerPlayer player){
                var data=p.data();
                var vant=get(player.server);
                if(data.getBoolean("CellFit"))vant.cellFit.input(player,data);
                else if(data.getBoolean("StorageAction"))EnergyStorageControl.answer(player,data);
                else if(data.getBoolean("RecyclerInput"))RecyclerControl.receive(player,data);
                else if(data.getBoolean("Calibration"))CalibrationConsole.receive(player,data);
                else if(!Veot.receive(player,data))vant.answer(player,data);
            }
        }));
    }
}
