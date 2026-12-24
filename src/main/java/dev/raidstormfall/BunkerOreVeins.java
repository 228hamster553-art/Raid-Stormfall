package dev.raidstormfall;

import net.minecraft.commands.arguments.ResourceLocationArgument;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;

public final class BunkerOreVeins {
    static final ResourceKey<Biome> BIOME=ResourceKey.create(Registries.BIOME,
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"bunker_ore_vein"));
    static final int SIZE=2560;
    private static final int LIP=10;
    private static final int CACHE_SIZE=8;
    private static final Map<ServerLevel,PlanCache> CACHES=new WeakHashMap<>();
    private static final BlockState STONE=Blocks.STONE.defaultBlockState(), AIR=Blocks.CAVE_AIR.defaultBlockState();
    private static final TagKey<Block> COMMON_ORE=TagKey.create(Registries.BLOCK,ResourceLocation.parse("c:ores"));
    private static final TagKey<Block> FORGE_ORE=TagKey.create(Registries.BLOCK,ResourceLocation.parse("forge:ores"));

    record Vein(long salt,int x,int y,int z,int rx,int ry,int rz) {
        BlockPos center(){return new BlockPos(x,y,z);}
        double radial(int bx,int bz,int margin){
            double dx=(bx-x)/(double)(rx+margin),dz=(bz-z)/(double)(rz+margin);
            return dx*dx+dz*dz;
        }
        boolean contains(int bx,int by,int bz,int margin){
            double dy=(by-y)/(double)(ry+margin);
            return radial(bx,bz,margin)+dy*dy<=1;
        }
        boolean intersects(ChunkPos chunk,int margin){
            return radial(Math.clamp(x,chunk.getMinBlockX(),chunk.getMaxBlockX()),
                    Math.clamp(z,chunk.getMinBlockZ(),chunk.getMaxBlockZ()),margin)<=1;
        }
    }

    private record OrePalette(List<BlockState> representatives,java.util.Set<Block> all){}
    private record Site(long pos,int type){}
    private record Plan(Map<Long,List<Site>> sections){}

    private static final class PlanCache{
        final OrePalette palette;
        PlanCache(OrePalette palette){this.palette=palette;}
        final LinkedHashMap<Vein,Plan> plans=new LinkedHashMap<>(16,.75f,true);
        synchronized Plan plan(Vein vein){
            var value=plans.get(vein);
            if(value==null){
                value=layout(vein,palette.representatives.size());
                plans.put(vein,value);
                if(plans.size()>CACHE_SIZE)plans.pollFirstEntry();
            }
            return value;
        }
    }

    private static synchronized PlanCache cache(ServerLevel level){
        return CACHES.computeIfAbsent(level,unused->new PlanCache(loadPalette(level)));
    }

    private BunkerOreVeins(){}

    static void commands(RegisterCommandsEvent event){
        event.getDispatcher().register(Commands.literal("raidveins").requires(source->source.hasPermission(2))
                .then(Commands.literal("list").executes(context->editPalette(context.getSource(),"list","")))
                .then(Commands.literal("reset").executes(context->editPalette(context.getSource(),"reset","")))
                .then(Commands.literal("add").then(Commands.argument("block",ResourceLocationArgument.id())
                        .suggests((context,builder)->SharedSuggestionProvider.suggestResource(BuiltInRegistries.BLOCK.keySet(),builder))
                        .executes(context->editPalette(context.getSource(),"add",ResourceLocationArgument.getId(context,"block").toString()))))
                .then(Commands.literal("remove").then(Commands.argument("block",ResourceLocationArgument.id())
                        .suggests((context,builder)->{
                            ServerLevel level=context.getSource().getServer().getLevel(Bunkers.KEY);
                            return SharedSuggestionProvider.suggestResource(level==null?List.of():cache(level).palette.representatives.stream()
                                    .map(state->BuiltInRegistries.BLOCK.getKey(state.getBlock())).toList(),builder);
                        }).executes(context->editPalette(context.getSource(),"remove",ResourceLocationArgument.getId(context,"block").toString())))));
    }

    private static java.nio.file.Path paletteFile(ServerLevel level){
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("raidstormfall-vein-ores.txt");
    }

    private static OrePalette loadPalette(ServerLevel level){
        var defaults=ores();
        var file=paletteFile(level);
        if(!Files.exists(file))return defaults;
        try{
            var blocks=new java.util.LinkedHashSet<BlockState>();
            for(String line:Files.readAllLines(file)){
                if(line.isBlank())continue;
                Block block=paletteBlock(line.strip());
                if(block!=null)blocks.add(block.defaultBlockState());
            }
            return new OrePalette(List.copyOf(blocks),defaults.all);
        }catch(IOException exception){
            RaidStormfall.LOGGER.warn("Could not read the bunker vein palette",exception);
            return defaults;
        }
    }

    private static Block paletteBlock(String value){
        ResourceLocation id=ResourceLocation.tryParse(value);
        if(id==null||!BuiltInRegistries.BLOCK.containsKey(id))return null;
        Block block=BuiltInRegistries.BLOCK.get(id);
        var state=block.defaultBlockState();
        return state.isAir()||state.hasBlockEntity()||!state.getFluidState().isEmpty()?null:block;
    }

    private static synchronized int editPalette(CommandSourceStack source,String action,String value){
        ServerLevel level=source.getServer().getLevel(Bunkers.KEY);
        if(level==null){
            source.sendFailure(UiText.component("vein_palette.no_level"));
            return 0;
        }
        var palette=cache(level).palette;
        if(action.equals("list")){
            String ids=palette.representatives.stream().map(state->BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())
                    .collect(java.util.stream.Collectors.joining(", "));
            source.sendSuccess(()->UiText.component("vein_palette.list",palette.representatives.size(),ids),false);
            return 1;
        }
        var file=paletteFile(level);
        try{
            if(action.equals("reset")){
                Files.deleteIfExists(file);
                CACHES.remove(level);
            }else{
                Block block=paletteBlock(value);
                if(block==null){
                    source.sendFailure(UiText.component("vein_palette.invalid",value));
                    return 0;
                }
                var blocks=new ArrayList<>(palette.representatives);
                var state=block.defaultBlockState();
                boolean changed=action.equals("remove")?blocks.remove(state):!blocks.contains(state)&&blocks.add(state);
                if(!changed){
                    source.sendFailure(UiText.component("vein_palette.unchanged",value));
                    return 0;
                }
                var pending=file.resolveSibling(file.getFileName()+".tmp");
                Files.write(pending,blocks.stream().map(entry->BuiltInRegistries.BLOCK.getKey(entry.getBlock()).toString()).toList());
                Files.move(pending,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                CACHES.put(level,new PlanCache(new OrePalette(List.copyOf(blocks),palette.all)));
            }
        }catch(IOException exception){
            RaidStormfall.LOGGER.warn("Could not save the bunker vein palette",exception);
            source.sendFailure(UiText.component("vein_palette.save_error"));
            return 0;
        }
        source.sendSuccess(()->UiText.component("vein_palette.saved"),true);
        return 1;
    }


    static Vein inCell(long seed,int cellX,int cellZ){
        long key=hash(seed^0x492f7ce8c673ba1dL,cellX,0,cellZ);
        if(Math.floorMod(key,4)!=0)return null;
        int x=cellX*SIZE+160+Math.floorMod(mix(key+1),SIZE-320);
        int z=cellZ*SIZE+160+Math.floorMod(mix(key+2),SIZE-320);
        int y=-34+Math.floorMod(mix(key+3),125);
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var hall=BunkerFloodedCavern.chamber(seed,Math.floorDiv(x,BunkerFloodedCavern.CELL_SIZE)+dx,
                    Math.floorDiv(z,BunkerFloodedCavern.CELL_SIZE)+dz);
            if(hall!=null&&hall.within(x,z,116))return null;
        }
        return new Vein(key,x,y,z,32+Math.floorMod(mix(key+4),15),15+Math.floorMod(mix(key+5),7),32+Math.floorMod(mix(key+6),15));
    }

    static Vein at(long seed,int x,int z){return inCell(seed,Math.floorDiv(x,SIZE),Math.floorDiv(z,SIZE));}

    static List<Vein> candidates(ServerLevel level,BlockPos start){
        int cellX=Math.floorDiv(start.getX(),SIZE),cellZ=Math.floorDiv(start.getZ(),SIZE);
        var list=new ArrayList<Vein>();
        for(int dz=-5;dz<=5;dz++)for(int dx=-5;dx<=5;dx++){
            Vein vein=inCell(level.getSeed(),cellX+dx,cellZ+dz);
            if(vein!=null&&Math.abs(vein.x)<29_999_850&&Math.abs(vein.z)<29_999_850
                    &&level.getWorldBorder().isWithinBounds(vein.center()))list.add(vein);
        }
        list.sort(Comparator.comparingDouble(v->{
            double dx=v.x-start.getX(),dz=v.z-start.getZ();
            return dx*dx+dz*dz;
        }));
        return list;
    }

    public static void markBiome(WorldGenRegion region,ChunkAccess chunk){
        var level=region.getLevel();
        if(!level.dimension().equals(Bunkers.KEY)||!fresh(chunk))return;
        var pos=chunk.getPos();
        Vein vein=at(region.getSeed(),pos.getMinBlockX(),pos.getMinBlockZ());
        if(vein==null||!vein.intersects(pos,LIP+6))return;
        var biome=region.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(BIOME);
        chunk.fillBiomesFromNoise((x,y,z,sampler)->{
            if(vein.contains(QuartPos.toBlock(x)+2,QuartPos.toBlock(y)+2,QuartPos.toBlock(z)+2,LIP+4))return biome;
            return chunk.getNoiseBiome(x,y,z);
        },level.getChunkSource().randomState().sampler());
    }

    private static boolean fresh(ChunkAccess chunk){return chunk instanceof ProtoChunk&&!(chunk instanceof ImposterProtoChunk);}

    public static void finish(ServerLevel level,ChunkAccess chunk){
        if(!level.dimension().equals(Bunkers.KEY)||!fresh(chunk))return;
        var context=cache(level);
        var p=chunk.getPos();
        eraseDisallowed(chunk,context.palette);
        Vein vein=at(level.getSeed(),p.getMinBlockX(),p.getMinBlockZ());
        if(vein==null||!vein.intersects(p,LIP))return;
        var cursor=new BlockPos.MutableBlockPos();
        int bottom=Math.max(chunk.getMinBuildHeight()+5,vein.y-vein.ry-LIP);
        int top=Math.min(chunk.getMaxBuildHeight()-4,vein.y+vein.ry+LIP);
        for(int z=p.getMinBlockZ();z<=p.getMaxBlockZ();z++)for(int x=p.getMinBlockX();x<=p.getMaxBlockX();x++){
            if(vein.radial(x,z,LIP)>1)continue;
            for(int y=bottom;y<=top;y++){
                if(!vein.contains(x,y,z,LIP))continue;
                cursor.set(x,y,z);
                replace(chunk,cursor,inside(vein,x,y,z)?AIR:STONE);
            }
        }
        for(var site:context.plan(vein).sections.getOrDefault(p.toLong(),List.of())){
            cursor.set(BlockPos.of(site.pos));
            if(cursor.getY()>=bottom&&cursor.getY()<=top)
                replace(chunk,cursor,context.palette.representatives.get(site.type));
        }
    }

    private static boolean inside(Vein v,int x,int y,int z){
        double dy=(y-v.y)/(double)v.ry;
        double rough=(Math.sin(x*.17+z*.10)+Math.cos(z*.13-y*.21)+Math.sin(y*.19-x*.15))*.071;
        return v.radial(x,z,0)+dy*dy+rough<1;
    }

    private static Plan layout(Vein vein,int types){
        if(types==0)return new Plan(Map.of());
        var positions=new ArrayList<Long>();
        int bottom=Math.max(-59,vein.y-vein.ry-LIP),top=vein.y+vein.ry+LIP;
        for(int z=vein.z-vein.rz-LIP;z<=vein.z+vein.rz+LIP;z++){
            for(int x=vein.x-vein.rx-LIP;x<=vein.x+vein.rx+LIP;x++){
                if(vein.radial(x,z,LIP)>1)continue;
                for(int y=bottom;y<=top;y++){
                    if(!vein.contains(x,y,z,LIP)||inside(vein,x,y,z))continue;
                    if(Math.floorMod(hash(vein.salt,x,y,z),7)<2)positions.add(BlockPos.asLong(x,y,z));
                }
            }
        }
        // Shuffle across chunks so every family has the same quota without striping the walls.
        var random=new java.util.Random(vein.salt);
        java.util.Collections.shuffle(positions,random);
        int count=positions.size()-positions.size()%types;
        var map=new HashMap<Long,List<Site>>();
        int offset=random.nextInt(types);
        for(int i=0;i<count;i++){
            long pos=positions.get(i);
            var p=BlockPos.of(pos);
            map.computeIfAbsent(ChunkPos.asLong(p),k->new ArrayList<>()).add(new Site(pos,(i+offset)%types));
        }
        return new Plan(Map.copyOf(map));
    }

    private static long hash(long seed,int x,int y,int z){
        return mix(seed ^ x*0x9e3779b97f4a7c15L ^ y*0xd6e8feb86659fd93L ^ z*0xbf58476d1ce4e5b9L);
    }
    private static long mix(long bits){
        bits=(bits^(bits>>>30))*0xbf58476d1ce4e5b9L;
        bits=(bits^(bits>>>27))*0x94d049bb133111ebL;
        return bits^(bits>>>31);
    }

    private static OrePalette ores(){
        var families=new TreeMap<String,List<Block>>();
        var all=new java.util.HashSet<Block>();
        BuiltInRegistries.BLOCK.getTagNames().forEach(tag->{
            var key=tag.location();
            if(!(key.getNamespace().equals("c")||key.getNamespace().equals("forge"))||!key.getPath().startsWith("ores/"))return;
            String family=key.getPath().substring(5);
            if(family.contains("/"))return;
            BuiltInRegistries.BLOCK.getTag(tag).ifPresent(blocks->{
                for(var holder:blocks){
                    var block=holder.value();
                    var list=families.computeIfAbsent(family,k->new ArrayList<>());
                    if(!list.contains(block))list.add(block);
                    all.add(block);
                }
            });
        });
        for(Block block:BuiltInRegistries.BLOCK){
            if(all.contains(block))continue;
            var id=BuiltInRegistries.BLOCK.getKey(block);
            String path=id.getPath();
            if(!block.defaultBlockState().is(COMMON_ORE)&&!block.defaultBlockState().is(FORGE_ORE)
                    &&!path.endsWith("_ore"))continue;
            if(block==Blocks.ANCIENT_DEBRIS)continue;
            path=path.replaceFirst("^(deepslate_|nether_|end_)","").replaceFirst("_ore$","");
            families.computeIfAbsent(path,k->new ArrayList<>()).add(block);
            all.add(block);
        }
        var chosen=new ArrayList<BlockState>();
        var used=new java.util.HashSet<Block>();
        for(var family:families.values()){
            family.sort(Comparator.comparingInt(BunkerOreVeins::variantRank).thenComparing(b->BuiltInRegistries.BLOCK.getKey(b)));
            for(Block block:family)if(used.add(block)){chosen.add(block.defaultBlockState());break;}
        }
        return new OrePalette(List.copyOf(chosen),java.util.Set.copyOf(all));
    }

    private static int variantRank(Block block){
        var id=BuiltInRegistries.BLOCK.getKey(block);
        String path=id.getPath();
        return path.startsWith("deepslate_")||path.startsWith("nether_")||path.startsWith("end_")?2:path.endsWith("_ore")?0:1;
    }

    private static boolean sculk(BlockState state){
        return state.is(Blocks.SCULK)||state.is(Blocks.SCULK_VEIN)||state.is(Blocks.SCULK_CATALYST)
                ||state.is(Blocks.SCULK_SENSOR)||state.is(Blocks.SCULK_SHRIEKER)||state.is(Blocks.CALIBRATED_SCULK_SENSOR);
    }

    private static void eraseDisallowed(ChunkAccess chunk,OrePalette palette){
        Predicate<BlockState> disallowed=s->palette.all.contains(s.getBlock())||sculk(s);
        var sections=chunk.getSections();
        var cursor=new BlockPos.MutableBlockPos();
        int ox=chunk.getPos().getMinBlockX(),oz=chunk.getPos().getMinBlockZ();
        for(int i=0;i<sections.length;i++){
            var section=sections[i];
            if(!section.getStates().maybeHas(disallowed))continue;
            int oy=chunk.getMinBuildHeight()+i*16;
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                var block=section.getBlockState(x,y,z);
                if(!disallowed.test(block))continue;
                cursor.set(ox+x,oy+y,oz+z);
                var replacement=block.is(Blocks.SCULK_VEIN)?AIR:STONE;
                replace(chunk,cursor,replacement);
            }
        }
    }

    private static void replace(ChunkAccess chunk,BlockPos pos,BlockState next){
        var old=chunk.getBlockState(pos);
        if(old==next)return;
        if(old.hasBlockEntity())chunk.removeBlockEntity(pos);
        chunk.setBlockState(pos,next,false);
    }

    static boolean generated(LevelChunk chunk,Vein vein){
        return chunk.getNoiseBiome(QuartPos.fromBlock(vein.x),QuartPos.fromBlock(vein.y),QuartPos.fromBlock(vein.z)).is(BIOME);
    }
}
