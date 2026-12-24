package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

final class EnergyStorageControl {
    private static final Map<UUID,Pending> PENDING=new HashMap<>();
    private record Pending(net.minecraft.world.level.block.entity.BlockEntity storage,long token,long deadline){}
    private EnergyStorageControl(){}

    static void begin(ServerPlayer player,EnergyStorage.Unit storage){
        begin(player,(net.minecraft.world.level.block.entity.BlockEntity)storage);
    }

    static void begin(ServerPlayer player,net.minecraft.world.level.block.entity.BlockEntity storage){
        var old=PENDING.get(player.getUUID());
        if(old!=null&&old.storage()==storage&&valid(player,old))return;
        long now=player.serverLevel().getGameTime();
        for(var held:PENDING.values())
            if(held.storage()==storage&&held.deadline()>=now)return;
        var pending=new Pending(storage,player.getRandom().nextLong(),now+30);
        PENDING.put(player.getUUID(),pending);
        var packet=new CompoundTag();
        packet.putBoolean("StorageLever",true);
        packet.putLong("Pos",storage.getBlockPos().asLong());
        boolean locker=storage instanceof DeathLocker.Box;
        packet.putBoolean("LockerDoor",locker);
        if(locker)packet.putInt("Cabinet",((DeathLocker.Box)storage).number());
        packet.putFloat("Progress",locker?((DeathLocker.Box)storage).position():((EnergyStorage.Unit)storage).leverPosition());
        packet.putFloat("Pitch",player.getXRot());
        packet.putLong("Token",pending.token());
        PacketDistributor.sendToPlayer(player,new Vant.View(packet));
    }

    private static boolean valid(ServerPlayer player,Pending pending){
        var storage=pending.storage();
        return player.isAlive()&&!player.isSpectator()&&!Knockout.down(player)
                &&!storage.isRemoved()&&(!(storage instanceof DeathLocker.Box box)||box.attached())&&storage.getLevel()==player.serverLevel()
                &&storage.getBlockPos().closerToCenterThan(player.position(),5)
                &&pending.deadline()>=player.serverLevel().getGameTime();
    }

    static void answer(ServerPlayer player,CompoundTag request){
        var pending=PENDING.get(player.getUUID());
        if(pending==null||pending.token()!=request.getLong("Token"))return;
        if(!valid(player,pending)){logout(player);return;}
        var storage=pending.storage();
        if(request.contains("Progress",net.minecraft.nbt.Tag.TAG_FLOAT)){
            float progress=request.getFloat("Progress");
            if(storage instanceof DeathLocker.Box box&&player.getUUID().equals(box.owner))box.turn(progress);
            else if(storage instanceof EnergyStorage.Unit unit)unit.turnLever(progress);
        }
        if(request.getBoolean("Finish"))logout(player);
        else PENDING.put(player.getUUID(),new Pending(storage,pending.token(),player.serverLevel().getGameTime()+30));
    }

    static void logout(ServerPlayer player){PENDING.remove(player.getUUID());}
    static void tick(ServerPlayer player){
        var pending=PENDING.get(player.getUUID());
        if(pending!=null&&!valid(player,pending))logout(player);
    }
}
