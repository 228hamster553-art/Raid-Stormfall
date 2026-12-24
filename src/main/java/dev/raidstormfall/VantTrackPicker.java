package dev.raidstormfall;

import java.awt.EventQueue;
import java.awt.FileDialog;
import java.awt.Frame;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

final class VantTrackPicker {
    record Track(String name,byte[] audio){}

    static CompletableFuture<Track> choose(Path directory,String title){
        var selected=new CompletableFuture<Path>();
        EventQueue.invokeLater(()->{
            try{
                var dialog=new FileDialog((Frame)null,title,FileDialog.LOAD);
                dialog.setFile("*.mp3");
                dialog.setVisible(true);
                var files=dialog.getFiles();
                dialog.dispose();
                selected.complete(files.length==0?null:files[0].toPath());
            }catch(RuntimeException error){selected.completeExceptionally(error);}
        });
        return selected.thenCompose(file->file==null?CompletableFuture.completedFuture(null):importFile(directory,file));
    }

    static CompletableFuture<Track> importFile(Path directory,Path file){
        return CompletableFuture.supplyAsync(()->{
            try{return convert(directory,file);}
            catch(IOException|InterruptedException error){throw new CompletionException(error);}
        });
    }

    private static Track convert(Path directory,Path file)throws IOException,InterruptedException{
        String name=file.getFileName().toString();
        if(!name.toLowerCase(Locale.ROOT).endsWith(".mp3")||!Files.isRegularFile(file)||Files.size(file)>32L*1024*1024)
            throw new IOException("MP3 required");
        name=VantWorkspace.cleanName(name.substring(0,name.length()-4));
        if(name.isBlank())throw new IOException("Missing name");
        String binary=System.getenv("RAID_STORMFALL_FFMPEG");
        if(binary==null||binary.isBlank()){
            var local=directory.resolve(System.getProperty("os.name").startsWith("Windows")?"ffmpeg.exe":"ffmpeg");
            binary=Files.isRegularFile(local)?local.toAbsolutePath().toString():"ffmpeg";
        }
        Path output=Files.createTempFile("stormfall-track-",".ogg");
        try{
            Process process;
            try{
                process=new ProcessBuilder(binary,"-nostdin","-v","error","-y","-i",file.toAbsolutePath().toString(),
                        "-vn","-map_metadata","-1","-ac","1","-ar","22050","-c:a","libvorbis","-b:a","24k",
                        "-t",Integer.toString(VantTrackFiles.SECONDS),output.toString())
                        .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            }catch(IOException unavailable){throw new FileNotFoundException("FFmpeg");}
            try{
                if(!process.waitFor(45,TimeUnit.SECONDS)||process.exitValue()!=0
                        ||Files.size(output)>VantTrackFiles.MAX)throw new IOException("Could not encode MP3");
                byte[] audio=Files.readAllBytes(output);
                if(VantTrackFiles.duration(audio)<=0)throw new IOException("Invalid duration");
                return new Track(name,audio);
            }finally{if(process.isAlive())process.destroyForcibly();}
        }finally{Files.deleteIfExists(output);}
    }
}
