package dev.raidstormfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;

public final class BunkerFloodedCavern {
    static final ResourceKey<Biome> BIOME=ResourceKey.create(Registries.BIOME,
            ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"bunker_flooded_cavern"));
    static final int FLOOR=16, WATER=FLOOR+1, CEILING=WATER+200;
    static final int CELL_SIZE=6144;
    private static final int RIM=12, COLUMN_SPACING=208, INSET=540;
    private static final int BOTTOM=FLOOR-8, TOP=CEILING+9;
    private static final BlockState STONE=Blocks.STONE.defaultBlockState();
    private static final BlockState STILL_WATER=Blocks.WATER.defaultBlockState();
    private static final BlockState AIR=Blocks.CAVE_AIR.defaultBlockState();

    record Chamber(long salt,int x,int z,int radiusX,int radiusZ){
        boolean within(int bx,int bz,int margin){
            double dx=(bx-x)/(double)(radiusX+margin);
            double dz=(bz-z)/(double)(radiusZ+margin);
            return dx*dx+dz*dz<=1.0;
        }

        boolean intersects(ChunkPos chunk,int margin){
            int nearX=Math.clamp(x,chunk.getMinBlockX(),chunk.getMaxBlockX());
            int nearZ=Math.clamp(z,chunk.getMinBlockZ(),chunk.getMaxBlockZ());
            return within(nearX,nearZ,margin);
        }

        boolean column(int bx,int bz){
            int columnX=Math.floorDiv(bx-x,COLUMN_SPACING);
            int columnZ=Math.floorDiv(bz-z,COLUMN_SPACING);
            long bits=hash(salt ^ 0xfcd27aadbb981a1dL, columnX,columnZ);
            if(Math.floorMod(bits,10)>=7)return false;
            int centerX=x+columnX*COLUMN_SPACING+34+Math.floorMod(mix(bits+1),COLUMN_SPACING-68);
            int centerZ=z+columnZ*COLUMN_SPACING+34+Math.floorMod(mix(bits+2),COLUMN_SPACING-68);
            int radius=3+Math.floorMod(mix(bits+3),3);
            int dx=bx-centerX,dz=bz-centerZ;
            return dx*dx+dz*dz<=radius*radius&&within(centerX,centerZ,-22);
        }
    }

    private BunkerFloodedCavern(){}

    static Chamber chamber(long seed,int cellX,int cellZ){
        long bits=hash(seed ^ 0x78dde6e5fd29f055L,cellX,cellZ);
        if(Math.floorMod(bits,5)>1)return null;
        int x=cellX*CELL_SIZE+INSET+Math.floorMod(mix(bits+1),CELL_SIZE-2*INSET);
        int z=cellZ*CELL_SIZE+INSET+Math.floorMod(mix(bits+2),CELL_SIZE-2*INSET);
        return new Chamber(bits,x,z,450+Math.floorMod(mix(bits+3),50),450+Math.floorMod(mix(bits+4),50));
    }

    private static long hash(long seed,int x,int z){
        return mix(seed ^ x*0x9e3779b97f4a7c15L ^ z*0xbf58476d1ce4e5b9L);
    }
    private static long mix(long bits){
        bits=(bits^(bits>>>30))*0xbf58476d1ce4e5b9L;
        bits=(bits^(bits>>>27))*0x94d049bb133111ebL;
        return bits^(bits>>>31);
    }

    private static Chamber forChunk(WorldGenRegion region,ChunkAccess chunk,int margin){
        if(!region.getLevel().dimension().equals(Bunkers.KEY)||!(chunk instanceof ProtoChunk)
                ||chunk instanceof ImposterProtoChunk)return null;
        var pos=chunk.getPos();
        Chamber hall=chamber(region.getSeed(),Math.floorDiv(pos.getMinBlockX(),CELL_SIZE),Math.floorDiv(pos.getMinBlockZ(),CELL_SIZE));
        return hall!=null&&hall.intersects(pos,margin)?hall:null;
    }

    public static void markBiome(WorldGenRegion region,ChunkAccess chunk){
        Chamber hall=forChunk(region,chunk,RIM+12);
        if(hall==null)return;
        var biome=region.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(BIOME);
        // Keep the original biome resolution and blending outside this cavern.
        chunk.fillBiomesFromNoise((x,y,z,sampler)->{
            int bx=QuartPos.toBlock(x)+2,by=QuartPos.toBlock(y)+2,bz=QuartPos.toBlock(z)+2;
            if(by>=BOTTOM-12&&by<TOP+12&&hall.within(bx,bz,RIM+9))return biome;
            return chunk.getNoiseBiome(x,y,z);
        },region.getLevel().getChunkSource().randomState().sampler());
    }

    public static void carve(WorldGenRegion region,ChunkAccess chunk){
        Chamber hall=forChunk(region,chunk,RIM);
        if(hall==null)return;
        carve(chunk,hall);
    }

    static void carve(ChunkAccess chunk,Chamber hall){
        var pos=chunk.getPos();
        var cursor=new BlockPos.MutableBlockPos();
        for(int z=pos.getMinBlockZ();z<=pos.getMaxBlockZ();z++){
            for(int x=pos.getMinBlockX();x<=pos.getMaxBlockX();x++){
                if(!hall.within(x,z,RIM))continue;
                boolean emptyHall=hall.within(x,z,0)&&!hall.column(x,z);
                for(int y=BOTTOM;y<TOP;y++){
                    BlockState desired=STONE;
                    if(emptyHall&&y>=WATER&&y<CEILING)desired=y==WATER?STILL_WATER:AIR;
                    cursor.set(x,y,z);
                    BlockState original=chunk.getBlockState(cursor);
                    if(original==desired)continue;
                    if(original.hasBlockEntity())chunk.removeBlockEntity(cursor);
                    chunk.setBlockState(cursor,desired,false);
                }
            }
        }
        chunk.setUnsaved(true);
    }

    static Chamber nearest(long seed,int x,int z){
        int cellX=Math.floorDiv(x,CELL_SIZE),cellZ=Math.floorDiv(z,CELL_SIZE);
        Chamber chosen=null;
        double best=Double.POSITIVE_INFINITY;
        for(int dz=-4;dz<=4;dz++)for(int dx=-4;dx<=4;dx++){
            Chamber hall=chamber(seed,cellX+dx,cellZ+dz);
            if(hall==null||Math.abs(hall.x)>29_999_400||Math.abs(hall.z)>29_999_400)continue;
            double distance=Math.hypot((double)hall.x-x,(double)hall.z-z);
            if(distance<best){best=distance;chosen=hall;}
        }
        return chosen;
    }

    static LiteralArgumentBuilder<CommandSourceStack> locator(){
        return Commands.literal("raidbunkercavern").requires(source->source.hasPermission(2)).executes(ctx->{
            var source=ctx.getSource();
            var world=source.getLevel();
            if(!world.dimension().equals(Bunkers.KEY)){
                source.sendFailure(Component.translatable("raidstormfall.cavern.wrong_dimension"));
                return 0;
            }
            var p=BlockPos.containing(source.getPosition());
            Chamber hall=nearest(world.getSeed(),p.getX(),p.getZ());
            if(hall==null){
                source.sendFailure(Component.translatable("raidstormfall.cavern.not_found"));
                return 0;
            }
            int width=hall.radiusX*2+1,length=hall.radiusZ*2+1;
            source.sendSuccess(()->Component.translatable("raidstormfall.cavern.found",hall.x,WATER+1,hall.z,width,length),false);
            return 1;
        });
    }
}
