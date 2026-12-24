package dev.raidstormfall;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

final class VantTrackFiles {
    static final int CHUNK=16_384, MAX=1_048_576, SECONDS=240;
    private static final String PREFIX="raidstormfall:uploaded/";
    private static final int LIMIT=64;

    static boolean imported(String sound){return sound.startsWith(PREFIX);}

    static final class Upload {
        final String name;
        final int length;
        final long expires;
        final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        Upload(String name,int length,long expires){
            this.name=name;this.length=length;this.expires=expires;
        }
    }

    private static Path directory(MinecraftServer server){
        return server.getWorldPath(LevelResource.ROOT).resolve("raidstormfall-music");
    }

    static String store(MinecraftServer server,byte[] audio)throws IOException{
        String id;
        try{id=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(audio));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        Path folder=Files.createDirectories(directory(server));
        Path track=folder.resolve(id+".ogg");
        if(Files.exists(track))return PREFIX+id;
        try(var files=Files.list(folder)){
            if(files.filter(path->path.getFileName().toString().matches("[a-f0-9]{64}[.]ogg")).limit(LIMIT).count()>=LIMIT)return "";
        }
        Path temporary=Files.createTempFile(folder,"upload-",".tmp");
        try{
            Files.write(temporary,audio);
            Files.move(temporary,track);
        }finally{Files.deleteIfExists(temporary);}
        return PREFIX+id;
    }

    static byte[] read(MinecraftServer server,String sound)throws IOException{
        if(!imported(sound))return new byte[0];
        String id=sound.substring(PREFIX.length());
        if(!id.matches("[a-f0-9]{64}"))return new byte[0];
        Path path=directory(server).resolve(id+".ogg");
        return Files.isRegularFile(path)&&Files.size(path)<=MAX?Files.readAllBytes(path):new byte[0];
    }

    static int duration(byte[] audio){
        if(audio.length<64||audio.length>MAX)return 0;
        var data=ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN);
        int position=0, serial=0;
        long samples=0;
        boolean ended=false;
        while(position<=audio.length-27){
            if(ended||data.getInt(position)!=0x5367674f||audio[position+4]!=0)return 0;
            int pageSerial=data.getInt(position+14);
            if(position==0)serial=pageSerial;
            else if(serial!=pageSerial)return 0;
            int flags=audio[position+5]&255;
            int segments=audio[position+26]&255,start=position+27+segments;
            if(segments==0||start>audio.length)return 0;
            int size=0;
            for(int i=position+27;i<start;i++)size+=audio[i]&255;
            if(size>audio.length-start)return 0;
            if(position==0&&(size<30||(flags&2)==0||audio[start]!=1
                    ||data.getInt(start+1)!=0x62726f76||data.getShort(start+5)!=0x7369
                    ||audio[start+11]!=1||data.getInt(start+12)!=22050))return 0;
            long granule=data.getLong(position+6);
            if(granule>=0)samples=Math.max(granule,samples);
            ended=(flags&4)!=0;
            position=start+size;
        }
        if(!ended||position!=audio.length||samples<=0||samples>22050L*SECONDS)return 0;
        return (int)Math.ceil(samples*20d/22050);
    }
}
