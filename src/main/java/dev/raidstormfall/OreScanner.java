package dev.raidstormfall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class OreScanner extends SavedData {
    static final int DURATION=60*60, CLEANUPS=15;
    private static final int RANGE=7;
    private static final Factory<OreScanner> FACTORY=new Factory<>(OreScanner::new,OreScanner::load,null);
    private final Map<BlockPos,CompoundTag> jobs=new LinkedHashMap<>();
    private final Map<BlockPos,BlockPos> discoveries=new LinkedHashMap<>();
    private final Map<BlockPos,Resolution> resolutions=new HashMap<>();
    private final Map<UUID,Viewer> viewers=new HashMap<>();

    private record Viewer(long token,BlockPos pos){}
    private record Resolution(BunkerOreVeins.Vein vein,CompletableFuture<Boolean> allowed){}

    static OreScanner get(MinecraftServer server){
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY,"raidstormfall_ore_scanner");
    }

    static boolean block(BlockState state){
        return state.getBlock() instanceof BunkerSystems.Module module&&module.kind==BunkerSystems.Kind.ORE_SCANNER;
    }

    private static BlockPos connected(ServerLevel level,BlockPos module){
        if(!level.dimension().equals(Bunkers.KEY)||!level.hasChunkAt(module)||!block(level.getBlockState(module)))return null;
        var network=BunkerSystems.get(level.getServer());
        BlockPos source=network.source(module);
        if(source==null||!network.available(module)||!level.hasChunkAt(source)
                ||!level.getBlockState(source).is(RaidStormfall.TERMINAL.get()))return null;
        return source;
    }

    private static BlockPos authorized(ServerPlayer player,BlockPos pos){
        if(!player.isAlive()||player.isSpectator()||!pos.closerToCenterThan(player.position(),RANGE))return null;
        var source=connected(player.serverLevel(),pos);
        return source!=null&&Bunkers.ownsTerminal(player,source)?source:null;
    }

    static void open(ServerPlayer player,BlockPos pos){
        var level=player.serverLevel();
        if(!level.dimension().equals(Bunkers.KEY)||!pos.closerToCenterThan(player.position(),RANGE)
                ||!level.hasChunkAt(pos)||!block(level.getBlockState(pos)))return;
        var source=BunkerSystems.get(player.server).source(pos);
        if(source!=null&&!Bunkers.ownsTerminal(player,source)){BunkerPanel.hint(player,"module.denied");return;}
        player.closeContainer();
        var data=get(player.server);
        var viewer=new Viewer(player.getRandom().nextLong(),pos.immutable());
        data.viewers.put(player.getUUID(),viewer);
        data.send(player,viewer,true,"");
    }

    static boolean exists(ServerPlayer player,BlockPos pos){return authorized(player,pos)!=null;}

    static int[] bays(ServerPlayer player,BlockPos pos){
        if(!exists(player,pos))return new int[0];
        var job=get(player.server).jobs.get(pos);
        int charge=job!=null&&!finished(job)?job.getInt("Charge"):0;
        return new int[]{charge};
    }

    static int insert(ServerPlayer player,BlockPos pos,int inventorySlot,int quality){
        BlockPos source=authorized(player,pos);
        if(source==null||inventorySlot<0||inventorySlot>=36)return 0;
        var data=get(player.server);
        var existing=data.jobs.get(pos);
        if(existing!=null&&!finished(existing))return 0;
        var original=player.getInventory().getItem(inventorySlot);
        if(!EnergyCell.isCell(original))return 0;
        ItemStack cell=original.copyWithCount(1);
        EnergyCell.update(cell,EnergyCell.clock(player.serverLevel()),false);
        if(cell.isEmpty())return 0;
        int useful=Math.max(1,(EnergyCell.CAPACITY-cell.getDamageValue())*Math.clamp(quality,35,100)/100);
        var random=player.getRandom();
        int[] checkpoints=checkpoints(random.nextLong());
        var job=new CompoundTag();
        job.putLong("Terminal",source.asLong());
        job.putInt("Charge",useful);
        job.putIntArray("Checkpoints",checkpoints);
        job.putLong("Signal",random.nextLong());
        data.jobs.put(pos.immutable(),job);
        data.resolutions.remove(pos);
        player.getInventory().removeItem(inventorySlot,1);
        player.getInventory().setChanged();
        data.setDirty();
        return useful;
    }

    static void remove(ServerLevel level,BlockPos pos){
        if(!level.dimension().equals(Bunkers.KEY))return;
        var data=get(level.getServer());
        if(data.jobs.remove(pos)!=null)data.setDirty();
        data.resolutions.remove(pos);
    }

    static void tick(MinecraftServer server){
        var level=server.getLevel(Bunkers.KEY);
        if(level==null||server.overworld().getGameTime()%20!=0)return;
        var data=get(server);
        for(var entry:data.jobs.entrySet()){
            BlockPos pos=entry.getKey();
            var job=entry.getValue();
            if(finished(job))continue;
            BlockPos source=connected(level,pos);
            if(source==null||!source.equals(BlockPos.of(job.getLong("Terminal"))))continue;
            data.advance(level,source,pos,job);
        }
        for(var player:level.players()){
            if(player.isSpectator()||!player.isAlive())continue;
            BlockPos p=player.blockPosition();
            var vein=BunkerOreVeins.at(level.getSeed(),p.getX(),p.getZ());
            if(vein!=null&&vein.contains(p.getX(),p.getY(),p.getZ(),0)&&level.getBiome(p).is(BunkerOreVeins.BIOME)){
                var source=Bunkers.terminalFor(player);
                if(source!=null)data.discover(vein.center(),source);
            }
        }
        var online=server.getPlayerList();
        data.viewers.entrySet().removeIf(entry->{
            ServerPlayer user=online.getPlayer(entry.getKey());
            var viewer=entry.getValue();
            if(user==null||user.serverLevel()!=level||!viewer.pos.closerToCenterThan(user.position(),RANGE)
                    ||!level.hasChunkAt(viewer.pos)||!block(level.getBlockState(viewer.pos)))return true;
            data.send(user,viewer,false,"");
            return false;
        });
    }

    static int[] checkpoints(long seed){
        var random=new java.util.Random(seed);
        int[] points=new int[CLEANUPS];
        for(int i=0;i<points.length;i++)points[i]=i*240+55+random.nextInt(145);
        return points;
    }

    private static void upgrade(CompoundTag job){
        var old=job.getIntArray("Checkpoints");
        if(finished(job)||old.length==CLEANUPS)return;
        int passed=Math.clamp(job.getInt("Passed"),0,old.length);
        int elapsed=job.getInt("Elapsed");
        int[] points=checkpoints(job.getLong("Signal"));
        int preserved=passed+(job.getBoolean("Hold")&&passed<old.length?1:0);
        System.arraycopy(old,0,points,0,preserved);
        for(int i=preserved;i<points.length;i++)points[i]=Math.max(points[i],elapsed+30+(i-preserved)*30);
        job.putIntArray("Checkpoints",points);
    }

    private static boolean finished(CompoundTag job){return job.getBoolean("Done");}

    static boolean advanceSecond(CompoundTag job){
        if(finished(job)||job.getBoolean("Hold")||job.getInt("Elapsed")>=DURATION)return false;
        int elapsed=job.getInt("Elapsed")+1;
        int passed=job.getInt("Passed");
        int[] checkpoints=job.getIntArray("Checkpoints");
        if(passed<checkpoints.length&&elapsed>=checkpoints[passed])job.putBoolean("Hold",true);
        job.putInt("Elapsed",elapsed);
        return true;
    }

    private void advance(ServerLevel level,BlockPos source,BlockPos pos,CompoundTag job){
        if(advanceSecond(job)){setDirty();return;}
        if(job.getInt("Elapsed")<DURATION||job.getBoolean("Hold"))return;
        var resolution=resolutions.get(pos);
        if(resolution!=null){
            if(!resolution.allowed.isDone())return;
            BlockPos target=resolution.vein.center();
            if(resolution.allowed.getNow(false)&&!discoveries.containsKey(target)){
                discover(target,source);
                job.putLong("Result",target.asLong());
                job.putBoolean("Done",true);
                resolutions.remove(pos);
                setDirty();
                return;
            }
            resolutions.remove(pos);
            var rejected=job.getList("Rejected",Tag.TAG_LONG);
            rejected.add(net.minecraft.nbt.LongTag.valueOf(target.asLong()));
            job.put("Rejected",rejected);
            setDirty();
        }
        var rejected=new java.util.HashSet<Long>();
        for(var entry:job.getList("Rejected",Tag.TAG_LONG))
            rejected.add(((net.minecraft.nbt.LongTag)entry).getAsLong());
        for(var vein:BunkerOreVeins.candidates(level,pos)){
            var center=vein.center();
            if(discoveries.containsKey(center)||rejected.contains(center.asLong()))continue;
            resolutions.put(pos,new Resolution(vein,probe(level,vein)));
            return;
        }
        job.putBoolean("Done",true);
        setDirty();
    }

    private static CompletableFuture<Boolean> probe(ServerLevel level,BunkerOreVeins.Vein vein){
        var where=new ChunkPos(vein.center());
        var chunks=level.getChunkSource();
        var loaded=chunks.getChunkNow(where.x,where.z);
        if(loaded!=null)return CompletableFuture.completedFuture(BunkerOreVeins.generated(loaded,vein));
        // A planned cavern in a chunk still on the old generator is not a valid scanner target.
        return chunks.chunkMap.read(where).thenApply(result->result.map(OreScanner::existingCavern).orElse(true))
                .exceptionally(error->false);
    }

    private static boolean existingCavern(CompoundTag chunk){
        var status=ChunkStatus.byName(chunk.getString("Status"));
        if(status!=null&&!status.isOrAfter(ChunkStatus.INITIALIZE_LIGHT))return true;
        for(var raw:chunk.getList("sections",Tag.TAG_COMPOUND)){
            var section=(CompoundTag)raw;
            for(var biome:section.getCompound("biomes").getList("palette",Tag.TAG_STRING))
                if(biome.getAsString().equals(BunkerOreVeins.BIOME.location().toString()))return true;
        }
        return false;
    }

    private void discover(BlockPos pos,BlockPos terminal){
        if(discoveries.putIfAbsent(pos,terminal)==null)setDirty();
    }

    static int[] signal(CompoundTag job){
        var random=new java.util.Random(job.getLong("Signal") ^ job.getInt("Passed")*0x9e3779b97f4a7c15L ^ job.getInt("Sweep")*0x4f74430c22a54005L);
        return new int[]{2+random.nextInt(19),random.nextInt(24),2+random.nextInt(17)};
    }

    static boolean tune(CompoundTag job,int frequency,int phase,int filter){
        if(!job.getBoolean("Hold")||frequency<0||frequency>22||phase<0||phase>23||filter<0||filter>20)return false;
        int[] target=signal(job);
        if(!withinTolerance(0,frequency,target[0])||!withinTolerance(1,phase,target[1])
                ||!withinTolerance(2,filter,target[2]))return false;
        int sweep=job.getInt("Sweep")+1;
        if(sweep<sweeps(job.getInt("Passed"))){
            job.putInt("Sweep",sweep);
            return true;
        }
        job.remove("Sweep");
        job.putBoolean("Hold",false);
        job.putInt("Passed",job.getInt("Passed")+1);
        return true;
    }

    static boolean withinTolerance(int channel,int value,int target){
        int difference=Math.abs(value-target);
        if(channel==1)difference=Math.min(difference,24-difference);
        return difference<=1;
    }

    static int sweeps(int stage){return stage<5?1:2;}

    private static void bearing(CompoundTag report,BlockPos from,BlockPos to){
        int dx=to.getX()-from.getX(),dz=to.getZ()-from.getZ(),dy=to.getY()-from.getY();
        int heading=Math.floorMod((int)Math.round(Math.toDegrees(Math.atan2(dx,-dz))/45),8);
        int height=((Math.abs(dy)+8)/16)*16;
        int distance=(int)Math.round(Math.hypot(dx,dz)/250)*250;
        report.putIntArray("Bearing",new int[]{heading,Integer.signum(dy)*height,distance});
    }

    static net.minecraft.network.chat.Component direction(int code){
        return UiText.component("ore_scan.heading."+Math.floorMod(code,8));
    }
    static net.minecraft.network.chat.Component elevation(int height){
        return UiText.component(height==0?"ore_scan.level":height<0?"ore_scan.below":"ore_scan.above",Math.abs(height));
    }

    static String journal(ServerPlayer player,BlockPos terminal,String pageInput){
        var finds=new ArrayList<BlockPos>();
        get(player.server).discoveries.forEach((point,owner)->{if(owner.equals(terminal))finds.add(point);});
        if(pageInput.equals("stop")){
            VeinGuide.clear(player);
            return UiText.text("vein_guide.stopped");
        }
        if(pageInput.startsWith("track ")){
            try{
                int index=Integer.parseInt(pageInput.substring(6).strip())-1;
                if(index>=0&&index<finds.size()){
                    VeinGuide.select(player,finds.get(index));
                    return UiText.text("vein_guide.started",index+1);
                }
            }catch(NumberFormatException ignored){}
            return UiText.text("vein_guide.invalid");
        }
        if(finds.isEmpty())return UiText.text("ore_scan.journal_empty");
        int pages=Math.ceilDiv(finds.size(),7),page=1;
        if(!pageInput.isBlank()){
            try{page=Integer.parseInt(pageInput);}
            catch(NumberFormatException ignored){return "veins [1–"+pages+"]";}
        }
        page=Math.clamp(page,1,pages);
        var lines=new java.util.StringJoiner("\n");
        lines.add(UiText.text("ore_scan.journal_header",page,pages));
        lines.add(UiText.text("vein_guide.console"));
        for(int i=(page-1)*7;i<Math.min(page*7,finds.size());i++){
            var reading=new CompoundTag();
            bearing(reading,terminal,finds.get(i));
            int[] values=reading.getIntArray("Bearing");
            lines.add(UiText.text("ore_scan.journal_entry",i+1,direction(values[0]),elevation(values[1]),values[2]));
        }
        return lines.toString();
    }

    private void send(ServerPlayer player,Viewer viewer,boolean open,String status){
        var state=new CompoundTag();
        state.putLong("Token",viewer.token);
        state.putBoolean("Open",open);
        state.putString("Status",status);
        BlockPos source=authorized(player,viewer.pos);
        state.putBoolean("Connected",source!=null);
        var job=jobs.get(viewer.pos);
        if(job!=null&&(source==null?Bunkers.ownsTerminal(player,BlockPos.of(job.getLong("Terminal")))
                :source.equals(BlockPos.of(job.getLong("Terminal"))))){
            for(String key:List.of("Elapsed","Passed","Charge","Sweep"))state.putInt(key,job.getInt(key));
            for(String key:List.of("Hold","Done"))state.putBoolean(key,job.getBoolean(key));
            state.putBoolean("Active",!finished(job));
            if(job.getBoolean("Hold"))state.putIntArray("Signal",signal(job));
            if(job.contains("Result",Tag.TAG_LONG))bearing(state,viewer.pos,BlockPos.of(job.getLong("Result")));
        }
        PacketDistributor.sendToPlayer(player,new View(state));
    }

    private void answer(ServerPlayer player,Action action){
        var viewer=viewers.get(player.getUUID());
        if(viewer==null||viewer.token!=action.data.getLong("Token"))return;
        if(action.data.getBoolean("Close")){viewers.remove(player.getUUID());return;}
        BlockPos source=authorized(player,viewer.pos);
        if(source==null)return;
        var job=jobs.get(viewer.pos);
        if(job!=null&&action.data.getBoolean("Track")&&job.contains("Result",Tag.TAG_LONG)
                &&source.equals(BlockPos.of(job.getLong("Terminal")))){
            VeinGuide.select(player,BlockPos.of(job.getLong("Result")));
            HudNotices.send(player,UiText.component("vein_guide.scanner_started"));
            return;
        }
        if(Knockout.down(player)||ToxinIllness.interrupt(player))return;
        if(job==null||!job.getBoolean("Hold")||!source.equals(BlockPos.of(job.getLong("Terminal")))
                ||action.data.getInt("Stage")!=job.getInt("Passed")||action.data.getInt("Sweep")!=job.getInt("Sweep"))return;
        boolean passed=tune(job,action.data.getInt("Frequency"),action.data.getInt("Phase"),action.data.getInt("Filter"));
        if(passed)setDirty();
        send(player,viewer,false,passed?(job.getBoolean("Hold")?"":"clear"):"retry");
    }

    record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"ore_scanner_view"));
        static final StreamCodec<io.netty.buffer.ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data);
        @Override public Type<View> type(){return TYPE;}
    }
    record Action(CompoundTag data) implements CustomPacketPayload {
        static final Type<Action> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"ore_scanner_action"));
        static final StreamCodec<io.netty.buffer.ByteBuf,Action> CODEC=ByteBufCodecs.COMPOUND_TAG.map(Action::new,Action::data);
        @Override public Type<Action> type(){return TYPE;}
    }
    static void network(RegisterPayloadHandlersEvent event){
        var registrar=event.registrar("1");
        registrar.playToClient(View.TYPE,View.CODEC,(p,ctx)->ctx.enqueueWork(()->OreScannerScreen.show(p.data)));
        registrar.playToServer(Action.TYPE,Action.CODEC,(p,ctx)->ctx.enqueueWork(()->{
            if(ctx.player() instanceof ServerPlayer player)get(player.server).answer(player,p);
        }));
    }

    private static OreScanner load(CompoundTag tag,HolderLookup.Provider lookup){
        var data=new OreScanner();
        for(var entry:tag.getList("Jobs",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)entry;
            var job=row.getCompound("Job");
            upgrade(job);
            data.jobs.put(BlockPos.of(row.getLong("Pos")),job);
        }
        for(var entry:tag.getList("Discoveries",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)entry;
            data.discoveries.put(BlockPos.of(row.getLong("Vein")),BlockPos.of(row.getLong("Terminal")));
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider lookup){
        var entries=new ListTag();
        jobs.forEach((pos,job)->{
            var row=new CompoundTag();
            row.putLong("Pos",pos.asLong());
            row.put("Job",job.copy());
            entries.add(row);
        });
        tag.put("Jobs",entries);
        var opened=new ListTag();
        discoveries.forEach((pos,terminal)->{
            var row=new CompoundTag();
            row.putLong("Vein",pos.asLong());
            row.putLong("Terminal",terminal.asLong());
            opened.add(row);
        });
        tag.put("Discoveries",opened);
        return tag;
    }
}
