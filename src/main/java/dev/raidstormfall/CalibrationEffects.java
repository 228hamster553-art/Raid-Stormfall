package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

final class CalibrationEffects {
    private static final String BOOST="StormfallCalibrated";
    private static final String RESERVE="StormfallCalibrationEnergy";

    private CalibrationEffects(){}

    static int factor(BlockEntity unit){return unit.getPersistentData().getBoolean(BOOST)?2:1;}

    static void calibrate(BlockEntity unit){
        if(factor(unit)==2)return;
        unit.getPersistentData().putBoolean(BOOST,true);
        unit.setChanged();
    }

    static int duration(BlockEntity unit,int ticks){return Math.ceilDiv(ticks,factor(unit));}

    static int reserve(EnergyStorage.Unit storage){
        return factor(storage)==2?Math.clamp(storage.getPersistentData().getInt(RESERVE),0,1):0;
    }

    static int output(EnergyStorage.Unit storage){return storage.charge()*factor(storage)+reserve(storage);}

    static void reserve(EnergyStorage.Unit storage,int amount){
        storage.getPersistentData().putInt(RESERVE,amount);
        storage.setChanged();
    }

    private static String kind(BlockEntity entity){
        if(entity instanceof Vant.Machine)return "vb";
        if(entity instanceof EnergyStorage.Unit)return "storage";
        if(entity instanceof PhysicalRecycler.Unit)return "recycler";
        if(entity instanceof AuxiliaryDisplay.Unit)return "display";
        return "";
    }

    static boolean broken(BlockEntity unit){
        return unit.getLevel() instanceof ServerLevel level&&level.dimension().equals(Bunkers.KEY)
                &&BunkerSystems.get(level.getServer()).recordedFailure(unit.getBlockPos(),unit.getBlockState().getBlock());
    }

    record Module(BlockEntity entity,String kind,String status,int x,int y){
        boolean online(){return status.equals("ready")||status.equals("working");}
        boolean calibrated(){return factor(entity)==2;}
        CompoundTag row(boolean coordinate){
            var tag=new CompoundTag();
            tag.putLong("Pos",entity.getBlockPos().asLong());
            tag.putBoolean("Known",true);
            tag.putString("Kind",kind);
            tag.putString("Name",entity.getBlockState().getBlock().getDescriptionId());
            tag.putString("Status",status);
            tag.putInt("Factor",factor(entity));
            if(coordinate){tag.putInt("X",x);tag.putInt("Y",y);}
            return tag;
        }
    }

    static Module find(List<Module> modules,BlockPos pos){
        if(pos==null)return null;
        for(var module:modules)if(module.entity().getBlockPos().equals(pos))return module;
        return null;
    }

    static List<Module> modules(ServerLevel level,BlockPos origin){
        var graph=EnergyWires.get(level);
        var reachable=graph.component(level,origin,true);
        boolean energy=graph.displayStats(level,origin).energy()>0;
        var modules=new ArrayList<Module>();
        for(var pos:graph.component(level,origin,false)){
            if(pos.equals(origin)||!level.hasChunkAt(pos))continue;
            var entity=level.getBlockEntity(pos);
            if(entity==null)continue;
            String kind=kind(entity);
            if(kind.isEmpty())continue;
            String status;
            if(broken(entity))status="broken";
            else if(entity instanceof EnergyStorage.Unit storage&&!storage.enabled()
                    ||entity instanceof Vant.Machine terminal&&!terminal.powered
                    ||entity instanceof AuxiliaryDisplay.Unit screen&&!screen.powered())status="off";
            else if(!reachable.contains(pos))status="disconnected";
            else if(!energy)status="unpowered";
            else if(entity instanceof PhysicalRecycler.Unit recycler&&recycler.grindingSince>=0)status="working";
            else status="ready";
            var random=new java.util.Random(level.getSeed()^pos.asLong()^kind.hashCode());
            int x=random.nextInt(CalibrationAxis.MIN,CalibrationAxis.MAX+1);
            int y=random.nextInt(CalibrationAxis.MIN,CalibrationAxis.MAX+1);
            modules.add(new Module(entity,kind,status,x,y));
        }
        return List.copyOf(modules);
    }
}
