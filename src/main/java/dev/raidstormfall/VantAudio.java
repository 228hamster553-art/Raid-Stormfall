package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

final class VantAudio {
    private static final Map<MinecraftServer, Map<String, Track>> SERVERS = new WeakHashMap<>();

    private static final Map<MinecraftServer,Map<UUID,java.util.LinkedHashSet<String>>> SENT=new WeakHashMap<>();

    private record Track(ServerLevel level, Vec3 origin, UUID personal, List<CompoundTag> queue, int index,
                         int volume, int sequence, long start, boolean repeat) {
        String id(){return queue.get(index).getString("Sound");}
        int duration(){return queue.get(index).getInt("Ticks");}
    }

    private VantAudio(){}

    static CompoundTag file(String filename,String sound,int seconds){
        var id=ResourceLocation.tryParse(sound);
        filename=VantWorkspace.cleanName(filename);
        if(id==null||filename.isEmpty()||filename.length()>44||seconds<1||seconds>3600)return new CompoundTag();
        var file=VantFiles.file("music",filename,".MP3");
        file.putString("Sound",id.toString());
        file.putInt("Ticks",seconds*20);
        return file;
    }

    static void stop(MinecraftServer server,String source){
        var tracks=SERVERS.get(server);
        if(tracks!=null){
            var prior=tracks.remove(source);
            if(prior!=null)announcement(source,prior,true);
        }
    }

    static void control(ServerPlayer player,String source,Vec3 origin,boolean personal,CompoundTag file,List<CompoundTag> following,CompoundTag request){
        var tracks=SERVERS.computeIfAbsent(player.server,server->new HashMap<>());
        var prior=tracks.get(source);
        if(request.getBoolean("Stop")){
            if(prior!=null){announcement(source,prior,true);tracks.remove(source);}
            return;
        }
        if(request.getBoolean("Adjust")){
            if(prior!=null){
                var adjusted=new Track(prior.level(),prior.origin(),prior.personal(),prior.queue(),prior.index(),
                        Math.clamp(request.getInt("Volume"),0,100),prior.sequence(),prior.start(),prior.repeat());
                tracks.put(source,adjusted);
                announcement(source,adjusted,false);
            }
            return;
        }
        if(!file.getString("Kind").equals("music"))return;
        int duration=file.getInt("Ticks");
        if(duration<=0)return;
        long time=player.server.overworld().getGameTime();
        long offset=Math.clamp(request.getInt("Seek"),0,duration-1);
        var queue=new java.util.ArrayList<CompoundTag>();
        queue.add(file.copy());
        for(var next:following)if(next.getString("Kind").equals("music")&&next.getInt("Ticks")>0&&!next.equals(file))queue.add(next.copy());
        var track=new Track(player.serverLevel(),origin,personal?player.getUUID():null,List.copyOf(queue),0,
                Math.clamp(request.getInt("Volume"),0,100),player.getRandom().nextInt(),time-offset,request.getBoolean("Repeat"));
        if(prior!=null)announcement(source,prior,true);
        tracks.put(source,track);
        announcement(source,track,false);
    }

    static List<CompoundTag> queue(CompoundTag nodes,CompoundTag request){
        var files=new java.util.LinkedHashSet<CompoundTag>();
        for(var raw:request.getList("Queue",net.minecraft.nbt.Tag.TAG_STRING)){
            if(files.size()>=24)break;
            var file=nodes.getCompound(raw.getAsString());
            if(file.getString("Kind").equals("music")&&file.getInt("Ticks")>0)files.add(file);
        }
        return List.copyOf(files);
    }

    static void tick(MinecraftServer server){
        var sent=SENT.get(server);
        if(sent!=null)sent.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
        var tracks=SERVERS.get(server);
        if(tracks==null)return;
        long time=server.overworld().getGameTime();
        for(var iter=tracks.entrySet().iterator();iter.hasNext();){
            var entry=iter.next();
            var track=entry.getValue();
            if(time-track.start()>=track.duration()){
                announcement(entry.getKey(),track,true);
                if(track.index()+1<track.queue().size()||track.repeat()){
                    track=new Track(track.level(),track.origin(),track.personal(),track.queue(),(track.index()+1)%track.queue().size(),
                            track.volume(),track.sequence()+1,time,track.repeat());
                    entry.setValue(track);
                    announcement(entry.getKey(),track,false);
                }else iter.remove();
            }else if(time%20==0)announcement(entry.getKey(),track,false);
        }
    }

    private static boolean share(ServerPlayer player,String sound){
        var recipients=SENT.computeIfAbsent(player.server,server->new HashMap<>());
        var files=recipients.computeIfAbsent(player.getUUID(),id->new java.util.LinkedHashSet<>());
        if(files.contains(sound))return true;
        try{
            byte[] data=VantTrackFiles.read(player.server,sound);
            if(data.length==0)return false;
            for(int i=0;i<data.length;i+=VantTrackFiles.CHUNK){
                var chunk=new CompoundTag();
                chunk.putString("AudioFile",sound);
                chunk.putInt("Total",data.length);
                chunk.putInt("Start",i);
                chunk.putByteArray("Chunk",java.util.Arrays.copyOfRange(data,i,Math.min(i+VantTrackFiles.CHUNK,data.length)));
                PacketDistributor.sendToPlayer(player,new FieldTerminal.View(chunk));
            }
            files.add(sound);
            if(files.size()>12)files.removeFirst();
            return true;
        }catch(java.io.IOException error){return false;}
    }

    private static void announcement(String source,Track track,boolean stop){
        int range=3+47*track.volume()/100;
        long time=track.level().getServer().overworld().getGameTime();
        var view=new CompoundTag();
        view.putString("Audio",source);
        view.putString("Sound",stop?"":track.id());
        view.putString("Dimension",track.level().dimension().location().toString());
        view.putInt("Serial",track.sequence());
        view.putInt("Volume",track.volume());
        view.putInt("Range",range);
        view.putInt("Offset",(int)Math.max(0,time-track.start()));
        view.putBoolean("Personal",track.personal()!=null);
        view.putDouble("X",track.origin().x);
        view.putDouble("Y",track.origin().y);
        view.putDouble("Z",track.origin().z);
        for(var receiver:track.level().players()){
            if(track.personal()!=null?!track.personal().equals(receiver.getUUID()):
                    !stop&&receiver.position().distanceToSqr(track.origin())>(range+5)*(range+5))continue;
            if(!stop&&VantTrackFiles.imported(track.id())&&!share(receiver,track.id()))continue;
            PacketDistributor.sendToPlayer(receiver,new FieldTerminal.View(view));
        }
    }
}
