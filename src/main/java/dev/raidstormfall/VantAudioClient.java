package dev.raidstormfall;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

final class VantAudioClient {
    private static final Map<String, Music> ACTIVE = new HashMap<>();

    private static final java.util.LinkedHashMap<String,byte[]> FILES=new java.util.LinkedHashMap<>();
    private static java.io.ByteArrayOutputStream incoming;
    private static String incomingId="";
    private VantAudioClient(){}

    static void clear(){
        FILES.clear();incoming=null;incomingId="";
        ACTIVE.clear();
    }

    static void receiveFile(CompoundTag packet){
        String id=packet.getString("AudioFile");
        int total=packet.getInt("Total"),start=packet.getInt("Start");
        byte[] chunk=packet.getByteArray("Chunk");
        if(!VantTrackFiles.imported(id)||total<=0||total>VantTrackFiles.MAX||chunk.length>VantTrackFiles.CHUNK)return;
        if(start==0){incoming=new java.io.ByteArrayOutputStream(total);incomingId=id;}
        if(incoming==null||!id.equals(incomingId)||start!=incoming.size()||chunk.length>total-start)return;
        incoming.writeBytes(chunk);
        if(incoming.size()==total){
            FILES.put(id,incoming.toByteArray());
            incoming=null;
            if(FILES.size()>12)FILES.pollFirstEntry();
        }
    }

    static void receive(CompoundTag packet){
        var client=Minecraft.getInstance();
        if(client.level==null||client.player==null)return;
        String source=packet.getString("Audio");
        var prior=ACTIVE.get(source);
        if(packet.getString("Sound").isEmpty()){
            if(prior!=null&&prior.serial==packet.getInt("Serial")){
                client.getSoundManager().stop(prior);
                ACTIVE.remove(source);
            }
            return;
        }
        if(prior!=null&&prior.serial==packet.getInt("Serial")&&!prior.isStopped()){
            prior.lastRefresh=System.nanoTime();
            prior.levelVolume=packet.getInt("Volume")/100f;
            prior.range=packet.getInt("Range");
            return;
        }
        var id=ResourceLocation.tryParse(packet.getString("Sound"));
        if(id==null)return;
        ACTIVE.values().removeIf(Music::isStopped);
        if(prior!=null)client.getSoundManager().stop(prior);
        var sound=new Music(id,packet);
        ACTIVE.put(source,sound);
        client.getSoundManager().play(sound);
    }

    private static final class Music extends AbstractTickableSoundInstance {
        final String dimension;
        final boolean personal;
        final byte[] custom;
        final int serial,offset;
        int range;
        float levelVolume;
        long lastRefresh=System.nanoTime();

        Music(ResourceLocation id,CompoundTag packet){
            super(SoundEvent.createVariableRangeEvent(id),SoundSource.RECORDS,RandomSource.create());
            custom=FILES.get(id.toString());
            dimension=packet.getString("Dimension");
            serial=packet.getInt("Serial");
            personal=packet.getBoolean("Personal");
            offset=packet.getInt("Offset");
            range=packet.getInt("Range");
            levelVolume=packet.getInt("Volume")/100f;
            x=packet.getDouble("X");y=packet.getDouble("Y");z=packet.getDouble("Z");
            relative=personal;
            attenuation=Attenuation.NONE;
            tick();
        }

        @Override public boolean canStartSilent(){return true;}

        @Override public void tick(){
            var client=Minecraft.getInstance();
            if(client.player==null||client.level==null||!client.level.dimension().location().toString().equals(dimension)
                    ||System.nanoTime()-lastRefresh>3_000_000_000L){stop();return;}
            double distance=personal?0:Math.sqrt(client.player.distanceToSqr(x,y,z));
            volume=levelVolume*(float)Math.max(0,1-distance/Math.max(range,1));
        }

        @Override public net.minecraft.client.sounds.WeighedSoundEvents resolve(net.minecraft.client.sounds.SoundManager manager){
            if(custom==null)return super.resolve(manager);
            var unity=net.minecraft.util.valueproviders.ConstantFloat.of(1);
            sound=new Sound(location,unity,unity,1,Sound.Type.FILE,true,false,16);
            var event=new net.minecraft.client.sounds.WeighedSoundEvents(location,null);
            event.addSound(sound);
            return event;
        }

        @Override public CompletableFuture<AudioStream> getStream(SoundBufferLibrary library, Sound sound, boolean loop){
            CompletableFuture<AudioStream> stream=custom==null?library.getStream(sound.getPath(),false):CompletableFuture.supplyAsync(()->{
                try{return new net.minecraft.client.sounds.JOrbisAudioStream(new java.io.ByteArrayInputStream(custom));}
                catch(IOException error){throw new java.util.concurrent.CompletionException(error);}
            });
            return stream.thenApplyAsync(audio->{
                var format=audio.getFormat();
                long bytes=(long)(offset*format.getSampleRate()/20)*format.getFrameSize();
                try{
                    while(bytes>0){
                        int read=audio.read((int)Math.min(bytes,65536)).remaining();
                        if(read==0)break;
                        bytes-=read;
                    }
                    return audio;
                }catch(IOException error){
                    try{audio.close();}catch(IOException ignored){}
                    throw new java.util.concurrent.CompletionException(error);
                }
            });
        }
    }
}
