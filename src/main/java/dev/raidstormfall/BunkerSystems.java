package dev.raidstormfall;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class BunkerSystems extends SavedData {
    static final int CHECK_INTERVAL = 20 * 60 * 20;
    static final int BROKEN_DRAIN_INTERVAL = 60 * 20;
    private static final Factory<BunkerSystems> FACTORY = new Factory<>(BunkerSystems::new, BunkerSystems::load, null);
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(RaidStormfall.ID);

    enum Kind {
        INTERFACE("interface_configurator"), ACCESS("access_system"), ENERGY("power_controller"),
        LOADOUT("loadout_planner"), CONTROL("bunker_control"), LAMP("bunker_lamp"), ORE_SCANNER("ore_scanner"), LABORATORY("laboratory");
        final String id;
        Kind(String id) { this.id = id; }
        int voltage() { return this==LABORATORY?1:this==ENERGY || this==CONTROL || this==ORE_SCANNER?2:0; }
    }

    private static final Map<Kind, java.util.function.Supplier<? extends Block>> MODULES = new EnumMap<>(Kind.class);
    static {
        for (var kind : Kind.values()) {
            var block = BLOCKS.register(kind.id, () -> new Module(kind));
            ITEMS.registerSimpleBlockItem(block);
            MODULES.put(kind, block);
        }
    }
    static final java.util.function.Supplier<Item> KIT = ITEMS.register("repair_kit",
            () -> new Item(new Item.Properties().stacksTo(16)));
    private final Map<BlockPos, CompoundTag> devices = new HashMap<>();
    private final Map<BlockPos, CompoundTag> stations = new HashMap<>();
    private final Map<BlockPos, BlockPos> network = new HashMap<>();
    private final Set<BlockPos> litLamps=new HashSet<>();
    private final Map<UUID, BunkerPanel.Session> sessions = new HashMap<>();

    static class Module extends Block {
        final Kind kind;
        Module(Kind kind) {
            super(BlockBehaviour.Properties.of().strength(2).sound(SoundType.METAL)
                    .lightLevel(state -> state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT) ? 14 : 0));
            this.kind = kind;
            registerDefaultState(stateDefinition.any().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT,false));
        }
        @Override protected void createBlockStateDefinition(net.minecraft.world.level.block.state.StateDefinition.Builder<Block,BlockState> builder) {
            builder.add(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT);
        }
        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (player instanceof ServerPlayer serverPlayer && kind != Kind.LAMP) {
                if(kind==Kind.ORE_SCANNER)OreScanner.open(serverPlayer,pos);
                else if(kind==Kind.LABORATORY)Laboratory.open(serverPlayer,pos);
                else BunkerPanel.open(serverPlayer, pos, kind);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override protected net.minecraft.world.ItemInteractionResult useItemOn(net.minecraft.world.item.ItemStack stack,
                BlockState state,Level level,BlockPos pos,Player player,net.minecraft.world.InteractionHand hand,BlockHitResult hit){
            if(kind==Kind.ORE_SCANNER&&EnergyCell.isCell(stack)){
                if(player instanceof ServerPlayer owner)EnergyInsertion.openScanner(owner,pos);
                return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return super.useItemOn(stack,state,level,pos,player,hand,hit);
        }
        @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moved){
            if(kind==Kind.ORE_SCANNER&&level instanceof ServerLevel server&&!next.is(this))OreScanner.remove(server,pos);
            super.onRemove(state,level,pos,next,moved);
        }
    }

    static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        bus.addListener(BunkerPanel::register);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(BunkerRepair::interact);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(BunkerSystems::brokenBlock);
    }

    static void creative(net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent event) {
        for (var kind : Kind.values()) event.accept(item(kind));
        event.accept(KIT.get());
    }

    static Item item(Kind kind) { return MODULES.get(kind).get().asItem(); }

    static BunkerSystems get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_bunker_network");
    }

    static boolean module(BlockState state) { return state.getBlock() instanceof Module; }
    static boolean module(BlockState state,int voltage) {
        return state.getBlock() instanceof Module module && module.kind.voltage()==voltage;
    }

    private static void brokenBlock(net.neoforged.neoforge.event.level.BlockEvent.BreakEvent event) {
        if (event.isCanceled()) return;
        if (!(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(Bunkers.KEY)) return;
        // Reconcile on the next scan. The server may cancel or restore a block break.
        var data=get(level.getServer());
        BlockPos pos=event.getPos().immutable();
        level.getServer().execute(()->{
            if (level.getBlockState(pos).getBlock()!=event.getState().getBlock()) {
                data.devices.remove(pos);
                data.network.remove(pos);
                data.setDirty();
            }
        });
    }

    CompoundTag station(BlockPos pos) { return stations.computeIfAbsent(pos.immutable(), ignored -> new CompoundTag()); }
    CompoundTag device(BlockPos pos) { return devices.computeIfAbsent(pos.immutable(), ignored -> new CompoundTag()); }
    Map<UUID, BunkerPanel.Session> sessions() { return sessions; }
    BlockPos source(BlockPos pos) { return network.get(pos); }

    boolean recordedFailure(BlockPos pos,Block block){
        var state=devices.get(pos);
        return state!=null&&state.getBoolean("Broken")
                &&state.getString("Type").equals(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).toString());
    }

    List<BlockPos> devices(BlockPos source) {
        return network.entrySet().stream().filter(entry->entry.getValue().equals(source))
                .map(Map.Entry::getKey).sorted(Comparator.comparingLong(BlockPos::asLong)).toList();
    }

    void beginScan(MinecraftServer server) {
        network.clear();
        BunkerRepair.expire(server,sessions);
        sessions.entrySet().removeIf(entry -> entry.getValue().expires() < server.overworld().getGameTime()
                || server.getPlayerList().getPlayer(entry.getKey()) == null);
    }

    boolean available(BlockPos pos) {
        var row=devices.get(pos);
        return row==null || !row.getBoolean("Broken") && !row.getBoolean("Off") && !row.getBoolean("Shed");
    }

    void attach(ServerLevel level, BlockPos source, Collection<BlockPos> connected, long now) {
        var previous=station(source);
        int charge=Terminals.charge(level,source);
        int previousCharge=previous.getInt("LastCharge");
        if (charge==0 && previousCharge>0) log(source,"power_exhausted","");
        if (charge<=10 && (previousCharge>10 || previousCharge!=charge && charge==0)) {
            for(var player:level.players()) if(Bunkers.ownsTerminal(player,source)) BunkerProfiles.energyNotice(player,charge);
        }
        if (charge!=previous.getInt("LastCharge")) {
            previous.putInt("LastCharge",charge);
            setDirty();
        }
        for (BlockPos pos : connected) {
            if (network.putIfAbsent(pos,source)!=null) continue;
            tickDevice(level,source,pos,now);
        }
        if (station(source).getBoolean("Shedding")) shed(level, source, connected);
    }

    private void tickDevice(ServerLevel level,BlockPos source,BlockPos pos,long now) {
        var row=device(pos);
        String type=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
        if (!type.equals(row.getString("Type"))) {
            row=new CompoundTag();
            row.putString("Type",type);
            row.putLong("Check",now+CHECK_INTERVAL);
            devices.put(pos,row);
            setDirty();
        }
        if (row.getBoolean("Broken") && now>=row.getLong("Drain")) {
            long periods=(now-row.getLong("Drain"))/BROKEN_DRAIN_INTERVAL+1;
            drainBroken(level,source,pos,now,periods);
        } else if (!row.getBoolean("Broken") && now>=row.getLong("Check")) {
            checkFailure(level,source,pos,now);
        }
    }

    boolean checkFailure(ServerLevel level,BlockPos source,BlockPos pos,long now) {
        var row=device(pos);
        if(row.getBoolean("Broken")) return false;
        int chance=Math.clamp(row.getInt("Chance"),10,100);
        if(level.random.nextInt(100)<chance) return fail(source,pos,now);
        row.putLong("Check",now+CHECK_INTERVAL);
        row.putInt("Chance",Math.min(100,chance+10));
        setDirty();
        return false;
    }

    boolean fail(BlockPos source,BlockPos pos,long now) {
        var row=device(pos);
        if(row.getBoolean("Broken")) return false;
        row.putBoolean("Broken",true);
        row.putLong("Drain",now+BROKEN_DRAIN_INTERVAL);
        log(source,"device_broken",label(pos));
        return true;
    }

    int drainBroken(ServerLevel level,BlockPos source,BlockPos pos,long now,long periods) {
        var row=device(pos);
        if(!row.getBoolean("Broken")) return 0;
        row.putLong("Drain",now+BROKEN_DRAIN_INTERVAL);
        setDirty();
        Terminals.spend(level,source,0);
        int cost=(int)Math.min(periods*3,Terminals.charge(level,source));
        return cost>0 && Terminals.spend(level,source,cost)?cost:0;
    }

    private void shed(ServerLevel level,BlockPos source,Collection<BlockPos> connected) {
        int remaining=Terminals.charge(level,source);
        List<BlockPos> ordered=connected.stream().filter(pos->source.equals(network.get(pos)))
                .filter(pos->!device(pos).getBoolean("Off")&&!device(pos).getBoolean("Broken"))
                .sorted(Comparator.<BlockPos>comparingInt(pos->device(pos).getInt("Priority")).reversed()
                        .thenComparingLong(BlockPos::asLong)).toList();
        for (BlockPos pos : ordered) {
            var block=level.getBlockState(pos).getBlock();
            int cost=block==PowerCables.HEATER.get()?1:block==PowerCables.LOCKER.get()?5:
                    block==Recycler.BLOCK.get()?1:block==PowerCables.ENGINEERING.get() &&
                            level.getBlockState(pos).getValue(EngineeringBench.FAST)?1:0;
            boolean off=cost>remaining;
            if (off!=device(pos).getBoolean("Shed")) {
                device(pos).putBoolean("Shed",off);
                if (off) log(source,"power_shed",label(pos));
                setDirty();
            }
            if (!off) remaining-=cost;
        }
    }

    void updateLamps(ServerLevel level,Collection<BlockPos> connected,BlockPos source) {
        boolean powered=Terminals.charge(level,source)>0;
        var lit=net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;
        for (var pos : connected) {
            if (!source.equals(network.get(pos))) continue;
            var state=level.getBlockState(pos);
            if (!(state.getBlock() instanceof Module module) || module.kind!=Kind.LAMP) continue;
            boolean on=powered&&available(pos);
            if (on?litLamps.add(pos):litLamps.remove(pos)) setDirty();
            if (state.getValue(lit)!=on) level.setBlockAndUpdate(pos,state.setValue(lit,on));
        }
    }

    void finishScan(ServerLevel level) {
        var lit=net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;
        boolean changed=litLamps.removeIf(pos->{
            if(network.containsKey(pos) || !level.hasChunkAt(pos)) return false;
            var state=level.getBlockState(pos);
            if(state.getBlock() instanceof Module module && module.kind==Kind.LAMP && state.getValue(lit))
                level.setBlockAndUpdate(pos,state.setValue(lit,false));
            return true;
        });
        if(changed) setDirty();
    }

    boolean repaired(BlockPos pos,int quality,long now) {
        var row=device(pos);
        if (!row.getBoolean("Broken")) return false;
        row.putBoolean("Broken",false);
        row.putInt("Chance",10);
        row.putInt("Quality",quality);
        row.putLong("Check",now+CHECK_INTERVAL+(long)CHECK_INTERVAL*quality/100);
        var source=source(pos);
        if (source!=null) log(source,"device_repaired",label(pos)+" "+quality+"%");
        setDirty();
        return true;
    }

    static String label(BlockPos pos) { return pos.getX()+","+pos.getY()+","+pos.getZ(); }

    void log(BlockPos source,String action,String detail) {
        var row=station(source);
        var log=row.getList("History",8);
        if (log.size()==48) log.removeFirst();
        log.add(StringTag.valueOf(java.time.Instant.now()+" "+action+" "+detail));
        row.put("History",log);
        setDirty();
    }

    private static BunkerSystems load(CompoundTag root,HolderLookup.Provider lookup) {
        var data=new BunkerSystems();
        read(root,"Devices",data.devices);
        read(root,"Stations",data.stations);
        for(long raw:root.getLongArray("LitLamps")) data.litLamps.add(BlockPos.of(raw));
        return data;
    }

    private static void read(CompoundTag root,String key,Map<BlockPos,CompoundTag> map) {
        var rows=root.getList(key,10);
        for (int i=0;i<rows.size();i++) {
            var row=rows.getCompound(i);
            map.put(BlockPos.of(row.getLong("Pos")),row.getCompound("Data"));
        }
    }

    @Override public CompoundTag save(CompoundTag root,HolderLookup.Provider lookup) {
        write(root,"Devices",devices);
        write(root,"Stations",stations);
        root.putLongArray("LitLamps",litLamps.stream().mapToLong(BlockPos::asLong).toArray());
        return root;
    }

    private static void write(CompoundTag root,String key,Map<BlockPos,CompoundTag> map) {
        var rows=new ListTag();
        map.forEach((pos,value)->{
            var row=new CompoundTag();
            row.putLong("Pos",pos.asLong());
            row.put("Data",value);
            rows.add(row);
        });
        root.put(key,rows);
    }
}
