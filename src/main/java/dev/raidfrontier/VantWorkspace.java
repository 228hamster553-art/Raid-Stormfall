package dev.raidfrontier;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

final class VantWorkspace {
    static final List<String> APPS=List.of("depart","terrain","disks","shop","settings","paint","trash");
    static final int GRID=16, MAX_NODES=48, LOG_CAPACITY=32;
    static final List<Grid> GRIDS=List.of(new Grid(16,16),new Grid(32,32),new Grid(64,64),
            new Grid(16,8),new Grid(32,16),new Grid(64,32));

    record Grid(int width,int height){
        int cells(){return width*height;}
        String label(){return width+"×"+height;}
        static Grid read(CompoundTag row){
            var grid=new Grid(row.getInt("Width"),row.getInt("Height"));
            return GRIDS.contains(grid)?grid:GRIDS.getFirst();
        }
    }

    private static final SecureRandom RANDOM=new SecureRandom();
    private static final String SYSTEM="desktop";

    private VantWorkspace(){}

    static CompoundTag branch(CompoundTag root,String key){
        if(!root.contains(key,Tag.TAG_COMPOUND))root.put(key,new CompoundTag());
        return root.getCompound(key);
    }

    static final class Session {
        final Set<String> apps=new HashSet<>();
        boolean desktop;
        int failures;
        long retryAt;

        boolean allowed(CompoundTag workspace,String app){
            return !passwords(workspace).contains(app)||apps.contains(app);
        }

        boolean open(CompoundTag workspace){
            return !passwords(workspace).contains(SYSTEM)||desktop;
        }

        String verify(CompoundTag workspace,String app,String password,long now){
            if(!app.equals(SYSTEM)&&!APPS.contains(app))return "bad_name";
            if(now<retryAt)return "password_wait";
            var entry=passwords(workspace).getCompound(app);
            if(!entry.isEmpty()&&!matches(entry,password)){
                if(++failures>=3){retryAt=now+100;failures=0;}
                return "bad_password";
            }
            if(app.equals(SYSTEM))desktop=true;
            else apps.add(app);
            failures=0;
            return "unlocked";
        }

        String setPassword(CompoundTag workspace,String app,String existing,String replacement,long now){
            if(!app.equals(SYSTEM)&&!APPS.contains(app))return "bad_name";
            if(replacement.length()>48)return "bad_password";
            if(now<retryAt)return "password_wait";
            var keys=branch(workspace,"Passwords");
            if(keys.contains(app)&&!matches(keys.getCompound(app),existing)){
                if(++failures>=3){retryAt=now+100;failures=0;}
                return "bad_password";
            }
            if(replacement.isEmpty())keys.remove(app);
            else{
                byte[] salt=new byte[16];
                RANDOM.nextBytes(salt);
                var value=new CompoundTag();
                value.putByteArray("Salt",salt);
                value.putByteArray("Hash",hash(replacement,salt));
                keys.put(app,value);
            }
            if(app.equals(SYSTEM))desktop=true;
            else apps.remove(app);
            failures=0;
            return "password_saved";
        }
    }

    private static CompoundTag passwords(CompoundTag workspace){return workspace.getCompound("Passwords");}
    static void resetPasswords(CompoundTag workspace){workspace.remove("Passwords");}

    private static boolean matches(CompoundTag entry,String candidate){
        byte[] salt=entry.getByteArray("Salt");
        return candidate.length()<=48&&salt.length==16
                &&MessageDigest.isEqual(entry.getByteArray("Hash"),hash(candidate,salt));
    }

    private static byte[] hash(String password,byte[] salt){
        var spec=new PBEKeySpec(password.toCharArray(),salt,40_000,256);
        try{
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        }catch(GeneralSecurityException error){
            throw new IllegalStateException("Could not derive a VANT password hash",error);
        }finally{spec.clearPassword();}
    }

    static void snapshot(CompoundTag workspace,Session security,CompoundTag out){
        CompoundTag locked=new CompoundTag(), protectedApps=new CompoundTag();
        for(String app:APPS){
            if(!security.allowed(workspace,app))locked.putBoolean(app,true);
            if(passwords(workspace).contains(app))protectedApps.putBoolean(app,true);
        }
        if(passwords(workspace).contains(SYSTEM))protectedApps.putBoolean(SYSTEM,true);
        out.put("LockedApps",locked);
        out.put("Protected",protectedApps);
        if(!security.open(workspace)){out.putBoolean("Locked",true);return;}
        out.put("Nodes",workspace.getCompound("Nodes").copy());
        out.put("Aliases",workspace.getCompound("Aliases").copy());
        out.putInt("Density",workspace.contains("Density")?Math.clamp(workspace.getInt("Density"),0,2):1);
        if(security.allowed(workspace,"settings"))out.put("Journal",workspace.getList("Journal",Tag.TAG_COMPOUND).copy());
        out.putBoolean("Sorted",workspace.getBoolean("Sorted"));
        out.putString("Wallpaper",workspace.getString("Wallpaper"));
        out.put("DiskFolders",workspace.getCompound("DiskFolders").copy());
    }

    static CompoundTag node(CompoundTag workspace,String id){return workspace.getCompound("Nodes").getCompound(id);}
    static boolean folder(CompoundTag workspace,String id){return id.isEmpty()||node(workspace,id).getString("Kind").equals("folder");}

    static String apply(CompoundTag profile,CompoundTag workspace,CompoundTag request){
        String action=request.getString("Action"), id=request.getString("Id");
        String parent=request.getString("Parent");
        var nodes=branch(workspace,"Nodes");
        var node=nodes.getCompound(id);
        switch(action){
            case "density"->{
                int density=request.getInt("Value");
                if(density<0||density>2)return "bad_name";
                workspace.putInt("Density",density);
                workspace.remove("Theme");
            }
            case "sort"->{
                profile.remove("Layout");
                workspace.putBoolean("Sorted",true);
            }
            case "rename"->{
                String name=cleanName(request.getString("Name"));
                if(name.isEmpty())return "bad_name";
                if(APPS.contains(id))branch(workspace,"Aliases").putString(id,name);
                else if(!node.isEmpty())node.putString("Name",name);
                else return "desktop_missing";
            }
            case "make"->{
                if(nodes.size()>=MAX_NODES)return "desktop_full";
                String name=cleanName(request.getString("Name")), kind=request.getString("Kind");
                if(name.isEmpty()||!Set.of("folder","note","picture").contains(kind)||!folder(workspace,parent))
                    return "bad_name";
                var item=new CompoundTag();
                item.putString("Name",name);item.putString("Kind",kind);item.putString("Parent",parent);
                if(kind.equals("picture")){
                    var grid=Grid.read(request);
                    item.putInt("Width",grid.width());item.putInt("Height",grid.height());
                    item.putByteArray("Pixels",blank(grid));
                }
                nodes.put(UUID.randomUUID().toString(),item);
            }
            case "edit"->{
                if(node.getString("Kind").equals("note")){
                    String text=request.getString("Text");
                    if(text.length()>4000)return "desktop_full";
                    node.putString("Text",text);
                }else if(node.getString("Kind").equals("picture")){
                    byte[] pixels=request.getByteArray("Pixels");
                    var grid=request.contains("Width")?Grid.read(request):Grid.read(node);
                    if(!validPixels(pixels,grid))return "desktop_missing";
                    node.putInt("Width",grid.width());node.putInt("Height",grid.height());
                    node.putByteArray("Pixels",pixels);
                }else return "desktop_missing";
            }
            case "relocate"->{
                if(node.isEmpty()||!folder(workspace,parent)||inside(nodes,parent,id))return "desktop_move_error";
                node.putString("Parent",parent);
            }
            case "delete"->{
                if(node.isEmpty())return "desktop_missing";
                var removed=new ArrayList<String>();
                for(String key:nodes.getAllKeys())if(inside(nodes,key,id))removed.add(key);
                var diskFolders=branch(workspace,"DiskFolders");
                for(String mount:List.copyOf(diskFolders.getAllKeys()))
                    if(removed.contains(diskFolders.getString(mount)))diskFolders.remove(mount);
                var layout=branch(profile,"Layout");
                for(String key:removed){nodes.remove(key);layout.remove("file-"+key);}
                if(removed.contains(workspace.getString("Wallpaper")))workspace.remove("Wallpaper");
            }
            case "wallpaper"->{
                if(id.isEmpty())workspace.remove("Wallpaper");
                else if(node.getString("Kind").equals("picture"))workspace.putString("Wallpaper",id);
                else return "desktop_missing";
            }
            default->{return "desktop_missing";}
        }
        return "desktop_saved";
    }

    private static boolean inside(CompoundTag nodes,String cursor,String ancestor){
        for(int steps=0;!cursor.isEmpty()&&steps<=MAX_NODES;steps++){
            if(cursor.equals(ancestor))return true;
            cursor=nodes.getCompound(cursor).getString("Parent");
        }
        return false;
    }

    static String cleanName(String name){
        name=name.strip();
        return name.isBlank()||name.length()>48||name.chars().anyMatch(Character::isISOControl)?"":name;
    }

    static void log(CompoundTag workspace,long time,String action,String detail){
        var journal=workspace.getList("Journal",Tag.TAG_COMPOUND);
        var row=new CompoundTag();
        row.putLong("Time",time);
        row.putString("Action",action);
        if(!detail.isBlank())row.putString("Detail",detail.substring(0,Math.min(96,detail.length())));
        journal.addFirst(row);
        while(journal.size()>LOG_CAPACITY)journal.removeLast();
        workspace.put("Journal",journal);
    }

    static byte[] blank(Grid grid){
        byte[] pixels=new byte[grid.cells()];
        java.util.Arrays.fill(pixels,(byte)-1);
        return pixels;
    }

    static boolean validPixels(byte[] pixels,Grid grid){
        if(pixels.length!=grid.cells())return false;
        for(byte pixel:pixels)if(pixel< -1||pixel>15)return false;
        return true;
    }
}
