package dev.raidstormfall.mixin;

import dev.raidstormfall.BunkerFloodedCavern;
import dev.raidstormfall.BunkerOreVeins;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkGenerator.class)
abstract class BunkerFloodedCavernMixin {
    @Inject(method="applyBiomeDecoration",at=@At("HEAD"))
    private void raidstormfall$chooseFloodedBiome(WorldGenLevel level,ChunkAccess chunk,StructureManager structures,CallbackInfo callback){
        if(level instanceof WorldGenRegion region){
            BunkerFloodedCavern.markBiome(region,chunk);
            BunkerOreVeins.markBiome(region,chunk);
        }
    }

    @Inject(method="applyBiomeDecoration",at=@At("RETURN"))
    private void raidstormfall$finishFloodedCavern(WorldGenLevel level,ChunkAccess chunk,StructureManager structures,CallbackInfo callback){
        if(level instanceof WorldGenRegion region)BunkerFloodedCavern.carve(region,chunk);
    }
}
