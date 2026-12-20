package dev.raidfrontier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

final class RecyclerControl {
    static final int HOLD=60;
    private static final Map<UUID,Hold> ACTIVE=new HashMap<>();
    private static final class Hold {
        final PhysicalRecycler.Unit machine;
        final long token,start;
        long last;
        Hold(ServerPlayer player,PhysicalRecycler.Unit machine){
            this.machine=machine;
            token=player.getRandom().nextLong();
            start=last=player.serverLevel().getGameTime();
        }
    }

    private RecyclerControl(){}

    static boolean busy(PhysicalRecycler.Unit machine){
        for(var hold:ACTIVE.values())if(hold.machine==machine)return true;
        return false;
    }

    static void start(ServerPlayer player,PhysicalRecycler.Unit machine){
        if(ACTIVE.containsKey(player.getUUID())||busy(machine)||Knockout.down(player))return;
        if(!machine.canProcess()){EnergyStorage.hint(player,"recycler.no_input");return;}
        var hold=new Hold(player,machine);
        ACTIVE.put(player.getUUID(),hold);
        machine.grinding(hold.start);
        send(player,hold,false);
    }

    static void receive(ServerPlayer player,CompoundTag data){
        var hold=ACTIVE.get(player.getUUID());
        if(hold==null||hold.token!=data.getLong("Token"))return;
        if(data.getBoolean("Held"))hold.last=player.serverLevel().getGameTime();
        else end(player,hold);
    }

    static void tick(ServerPlayer player){
        var hold=ACTIVE.get(player.getUUID());
        if(hold==null)return;
        long now=player.serverLevel().getGameTime();
        if(!player.isAlive()||player.isSpectator()||Knockout.down(player)||hold.machine.isRemoved()
                ||hold.machine.getLevel()!=player.serverLevel()||!hold.machine.getBlockPos().closerToCenterThan(player.position(),5)
                ||now-hold.last>(hold.last==hold.start?20:9)){
            end(player,hold);
        }else if(now-hold.start>=HOLD){
            hold.machine.process(player);
            end(player,hold);

        }
    }

    static void logout(ServerPlayer player){
        var hold=ACTIVE.remove(player.getUUID());
        if(hold!=null&&!hold.machine.isRemoved())hold.machine.grinding(-1);
    }

    private static void end(ServerPlayer player,Hold hold){
        logout(player);
        send(player,hold,true);
    }
    private static void send(ServerPlayer player,Hold hold,boolean finish){
        var data=new CompoundTag();
        data.putBoolean("RecyclerHold",true);
        data.putBoolean("Finish",finish);
        data.putLong("Token",hold.token);
        PacketDistributor.sendToPlayer(player,new Vant.View(data));
    }
}
