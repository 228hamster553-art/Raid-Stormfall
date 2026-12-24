package dev.raidstormfall;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.saveddata.SavedData;

final class CoveredWires extends SavedData {
    private static final Factory<CoveredWires> FACTORY = new Factory<>(CoveredWires::new, CoveredWires::load, null);
    private final Map<BlockPos,Integer> covered = new HashMap<>();

    static CoveredWires get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_covered_wires");
    }

    int mask(BlockPos pos) { return covered.getOrDefault(pos,0); }

    void cover(BlockPos pos,int mask) {
        if (mask == 0) return;
        covered.merge(pos.immutable(), mask, (a,b) -> a | b);
        setDirty();
    }

    static void tick(ServerLevel level) {
        var data=get(level);
        var iterator=data.covered.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry=iterator.next();
            BlockPos pos=entry.getKey();
            if (!level.hasChunkAt(pos) || !level.isEmptyBlock(pos)) continue;
            int bits=entry.getValue();
            iterator.remove();
            data.setDirty();
            PowerCables.restore(level,pos,bits);
        }
    }

    private static CoveredWires load(CompoundTag tag,HolderLookup.Provider lookup) {
        var data=new CoveredWires();
        for (Tag entry:tag.getList("Wires",Tag.TAG_COMPOUND)) {
            CompoundTag row=(CompoundTag)entry;
            data.covered.put(BlockPos.of(row.getLong("Pos")),row.getInt("Mask"));
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider lookup) {
        var list=new ListTag();
        covered.forEach((pos,mask)-> {
            var row=new CompoundTag();
            row.putLong("Pos",pos.asLong());
            row.putInt("Mask",mask);
            list.add(row);
        });
        tag.put("Wires",list);
        return tag;
    }
}
