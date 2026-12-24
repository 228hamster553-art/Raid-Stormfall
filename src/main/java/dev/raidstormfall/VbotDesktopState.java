package dev.raidstormfall;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

final class VbotDesktopState {
    private static final Set<String> AUXILIARY=Set.of("terminal_info","journal","dispatch_zone",
            "cart","vpft_link","vpft_upload","inspect","write");
    private static final Set<String> SAFE_DETAILS=Set.of("note","picture","music","folder","wallet");
    private VbotDesktopState(){}

    static CompoundTag validate(CompoundTag request,CompoundTag workspace){return validate(request,workspace,false);}

    static CompoundTag validate(CompoundTag request,CompoundTag workspace,boolean lift){
        return validate(request,id->lift?Veot.APPS.contains(id)||Set.of("veot_codes","veot_log").contains(id):isWindow(id,workspace));
    }

    static CompoundTag validate(CompoundTag request,java.util.function.Predicate<String> allowed){
        var result=new CompoundTag();
        var windows=new ListTag();
        var included=new HashSet<String>();
        for(Tag raw:request.getList("Windows",Tag.TAG_COMPOUND)){
            if(windows.size()==32)break;
            var input=(CompoundTag)raw;
            String id=input.getString("Id");
            if(!allowed.test(id)||!included.add(id))continue;
            var window=new CompoundTag();
            window.putString("Id",id);
            window.putInt("X",Math.clamp(input.getInt("X"),0,599));
            window.putInt("Y",Math.clamp(input.getInt("Y"),22,383));
            window.putInt("Width",Math.clamp(input.getInt("Width"),100,600));
            window.putInt("Height",Math.clamp(input.getInt("Height"),64,362));
            window.putInt("Page",Math.clamp(input.getInt("Page"),0,64));
            window.putInt("Tab",Math.clamp(input.getInt("Tab"),0,8));
            windows.add(window);
        }
        result.put("Windows",windows);
        String folder=request.getString("Folder");
        if(request.contains("Folder",Tag.TAG_STRING)&&folder.length()<=64&&folder.chars().noneMatch(Character::isISOControl))
            result.putString("Folder",folder);
        for(String key:Set.of("Inspected","SelectedDisk","WriteDisk")){
            String id=request.getString(key);
            if(id.matches("[a-f0-9-]{36}"))result.putString(key,id);
        }
        int[] sliders=request.getIntArray("SignalSliders");
        if(sliders.length==UesSignal.LIMITS.length){
            for(int i=0;i<sliders.length;i++)sliders[i]=Math.clamp(sliders[i],0,UesSignal.LIMITS[i]-1);
            result.putIntArray("SignalSliders",sliders);
        }
        String product=request.getString("Product");
        if(product.matches("[A-Z_]{1,48}"))result.putString("Product",product);
        var cart=new ListTag();
        for(Tag item:request.getList("Cart",Tag.TAG_STRING)){
            if(cart.size()>=32)break;
            if(item.getAsString().matches("[A-Z_]{1,48}"))cart.add(item.copy());
        }
        if(!cart.isEmpty())result.put("Cart",cart);
        result.putInt("Scroll",Math.clamp(request.getInt("Scroll"),0,64));
        return result;
    }

    private static boolean isWindow(String id,CompoundTag workspace){
        return VantWorkspace.APPS.contains(id)||AUXILIARY.contains(id)
                ||id.length()==41&&(id.startsWith("file-")||id.startsWith("draw-"))
                &&!VantWorkspace.node(workspace,id.substring(5)).isEmpty();
    }

    static CompoundTag publicView(CompoundTag workspace,CompoundTag session){
        var security=new VantWorkspace.Session();
        var view=new CompoundTag();
        var layout=session.copy();
        var original=layout.getList("Windows",Tag.TAG_COMPOUND);
        var visibleWindows=new ListTag();
        var openFiles=new HashSet<String>();
        for(Tag raw:original){
            var window=(CompoundTag)raw;
            String id=window.getString("Id");
            String app=switch(id){
                case "journal","dispatch_zone"->"settings";
                case "cart"->"shop";
                case "inspect","write"->"disks";
                default->id;
            };
            if(!isWindow(id,workspace)||!security.allowed(workspace,app))continue;
            if(id.startsWith("file-")||id.startsWith("draw-"))openFiles.add(id.substring(5));
            visibleWindows.add(window.copy());
        }
        layout.put("Windows",visibleWindows);
        view.put("WindowLayout",layout);
        VantWorkspace.snapshot(workspace,security,view);
        if(!visibleWindows.stream().map(CompoundTag.class::cast).anyMatch(window->window.getString("Id").equals("journal")))
            view.remove("Journal");
        if(view.getBoolean("Locked")){
            view.remove("WindowLayout");
            return view;
        }
        var nodes=view.getCompound("Nodes");
        var wallpaper=view.getString("Wallpaper");
        if(!wallpaper.isEmpty())openFiles.add(wallpaper);
        for(String id: nodes.getAllKeys()){
            var blob=nodes.getCompound(id);
            if(openFiles.contains(id)&&SAFE_DETAILS.contains(blob.getString("Kind")))continue;
            blob.getAllKeys().stream().filter(key->!Set.of("Id","Name","Kind","Parent","Extension").contains(key))
                    .toList().forEach(blob::remove);
        }
        return view;
    }
}
