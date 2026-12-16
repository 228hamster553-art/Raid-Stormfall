package dev.raidfrontier;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid=RaidFrontier.ID,value=Dist.CLIENT)
final class VantScreen extends Screen {
    private static final int BLACK=0xFF100B08, PANEL=0xFF22160D, TITLE=0xFF3B2414,
            GOLD=0xFFFFBD68, PALE=0xFFFFD798, DIM=0xFFB88A5C, BORDER=0xFF966132,
            RED=0xFFFF6B50, RED_BG=0xFF4A2118;
    private static final ResourceLocation CRT=ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID,"textures/gui/vant_crt.png");
    private static final String[] APPS={"depart","terrain","disks","shop"};
    private static final String[] WORDMARK={
            " __     __   ____    _   __   ______",
            "/ /    / /  / __ \\  / | / /  /_  __/",
            "\\ \\   / /  / /_/ / /  |/ /    / /",
            " \\ \\_/ /  / __  / / /|  /    / /",
            "  \\___/  /_/ /_/ /_/ |_/    /_/"
    };

    private static final String[] MODES={"location","groups","upgrades","credit"};
    private final Map<String,Window> windows=new LinkedHashMap<>();
    private final Map<String,Point> icons=new LinkedHashMap<>();
    private final List<Hit> hits=new ArrayList<>();
    private final List<Field> fields=new ArrayList<>();
    private final Set<String> cart=new LinkedHashSet<>(), adminProducts=new LinkedHashSet<>();
    private final Map<String,String> groups=new LinkedHashMap<>();
    private CompoundTag view;
    private Window draggingWindow;
    private String draggingIcon, folder, product="", selectedGroup="", selectedLocation="", status="";
    private EditBox focused;
    private int writeSlot=-1;
    private String writeId="";
    private int startX,startY, dragX,dragY, disk=-1, adminMode, tick, left,top,right,bottom, mx,my;
    private long syncedAt,statusAt;
    private boolean moved, progressHidden;
    private String result="", resultName="";
    private int resultCount;

    private record Point(int x,int y){}
    private record Hit(Window window,int x,int y,int w,int h,Runnable press){
        boolean at(double px,double py){return px>=x&&px<x+w&&py>=y&&py<y+h;}
    }
    private record Field(Window window,EditBox widget){}
    private static final class Window {
        final String id;
        final Map<String,EditBox> inputs=new LinkedHashMap<>();
        int x,y,w,h,page;
        Window(String id,int x,int y,int w,int h){this.id=id;this.x=x;this.y=y;this.w=w;this.h=h;}
        boolean at(double px,double py){return px>=x&&px<x+w&&py>=y&&py<y+h;}
    }

    private VantScreen(CompoundTag state){
        super(t("title"));
        update(state);
    }
    private static net.minecraft.network.chat.Component t(String key,Object... values){return UiText.component("vant."+key,values);}
    private static String label(String key,Object... values){return t(key,values).getString();}

    static void receive(CompoundTag state){
        var client=Minecraft.getInstance();
        if(state.contains("Catalog",Tag.TAG_LIST)){
            Vant.clientCatalog(state.getList("Catalog",Tag.TAG_COMPOUND));
            if(client.level!=null&&client.player!=null){
                CreativeModeTab.ItemDisplayParameters parameters=new CreativeModeTab.ItemDisplayParameters(
                        client.level.enabledFeatures(),client.player.hasPermissions(2),client.level.registryAccess());
                Vant.TAB.get().buildContents(parameters);
                CreativeModeTabs.searchTab().buildContents(parameters);
            }
            return;
        }
        if(state.getBoolean("Open"))client.setScreen(new VantScreen(state));
        else if(client.screen instanceof VantScreen screen&&screen.view.getLong("Token")==state.getLong("Token")){
            if(state.getBoolean("Close"))client.setScreen(null);
            else screen.update(state);
        }
    }

    @SubscribeEvent static void logout(ClientPlayerNetworkEvent.LoggingOut event){
        Vant.resetClientCatalog();
    }

    private void update(CompoundTag state){
        view=state;
        syncedAt=Util.getMillis();
        var message=state.getString("Status");
        if(!message.isEmpty()){status=message;statusAt=syncedAt;}
        if(state.getBoolean("ScanReady")&&disk>=rows("Disks").size())disk=-1;
        if(message.equals("written")||message.equals("ejected"))disk=-1;
        if(width>0)updateDialogs(message);
        if(status.equals("ordered")&&!message.isEmpty()){cart.clear();windows.remove("cart");}
        if(status.equals("created")&&!message.isEmpty()){
            adminProducts.clear();groups.clear();selectedGroup="";selectedLocation="";
        }
    }

    @Override protected void init(){
        int margin=Math.min(Math.max(4,width/10),Math.max(4,(width-320)/2));
        left=margin;right=width-margin;
        top=Math.min(Math.max(3,height/13),Math.max(3,(height-218)/2));bottom=height-top;
        if(view.getBoolean("Admin")&&windows.isEmpty())open("editor");
        windows.values().forEach(this::clamp);
        updateDialogs(view.getString("Status"));
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta){}
    @Override public void tick(){
        if(++tick%20==0&&!view.getBoolean("Admin"))send("sync",tag->{});
    }
    @Override public void onClose(){
        send("close",tag->{});
        super.onClose();
    }

    private void send(String action,Consumer<CompoundTag> fill){
        var tag=new CompoundTag();
        tag.putLong("Token",view.getLong("Token"));
        tag.putString("Action",action);
        fill.accept(tag);
        PacketDistributor.sendToServer(new Vant.Action(tag));
    }

    private ListTag rows(String key){return view.getList(key,Tag.TAG_COMPOUND);}
    private boolean busy(){return view.getLong("Remaining")>0;}
    private static String time(long ticks){
        long seconds=(ticks+19)/20;
        return String.format(java.util.Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
    }

    private void updateDialogs(String message){
        boolean wasLoading=windows.containsKey("progress")||progressHidden;
        if(busy()){
            if(!wasLoading)open("progress");
        }else{
            windows.remove("progress");
            progressHidden=false;
            if(message.equals("scanned")||message.equals("written")||message.equals("ejected")
                    ||wasLoading&&!message.isEmpty()){
                result=message;
                resultName=view.getString("CompletedName");
                resultCount=view.getInt("ScanCount");
                clearInputFocus();
                open("result");
            }
        }
    }

    private void toggleProgress(){
        if(!busy())return;
        if(!windows.isEmpty()&&windows.values().stream().reduce((previous,next)->next).orElseThrow().id.equals("progress")){
            hideProgress();
        }else{
            progressHidden=false;
            open("progress");
        }
    }

    private void hideProgress(){
        progressHidden=true;
        windows.remove("progress");
        clearInputFocus();
    }

    private void open(String id){
        var win=windows.remove(id);
        if(win==null){
            int offset=windows.size()%4*11;
            boolean dialog=id.equals("progress")||id.equals("result");
            int w=Math.min(dialog?236:id.equals("editor")?343:318,right-left-12);
            int h=Math.min(dialog?100:id.equals("editor")?202:192,bottom-top-39);
            int y=dialog?top+24:top+30+offset;
            win=new Window(id,(width-w)/2+(dialog?0:offset),y,w,h);
        }
        windows.put(id,win);
        clamp(win);
    }

    private void clamp(Window win){
        win.w=Math.min(win.w,right-left);
        win.h=Math.min(win.h,bottom-top-38);
        win.x=Math.clamp(win.x,left,right-win.w);
        win.y=Math.clamp(win.y,top+22,bottom-16-win.h);
    }

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float delta){
        mx=mouseX;my=mouseY;
        hits.clear();fields.clear();
        g.fill(0,0,width,height,BLACK);
        drawCrt(g);
        g.renderOutline(left,top,right-left,bottom-top,BORDER);
        g.fill(left+1,top+1,right-1,top+21,0xFF24160D);
        g.hLine(left, right-1,top+21,BORDER);
        button(g,null,left+7,top+4,56,label("exit"),false,this::onClose);
        text(g,view.getBoolean("Admin")?label("editor"):label("credits",view.getInt("Credits")),left+73,top+7,PALE,right-left-155);
        text(g,"VANT / 01",right-60,top+7,GOLD,60);
        if(!view.getBoolean("Admin"))drawDesktop(g);
        g.flush();
        int layer=0;
        Window active=windows.isEmpty()?null:new ArrayList<>(windows.values()).getLast();
        for(var window:windows.values()){
            g.pose().pushPose();
            g.pose().translate(0,0,40+70*layer++);
            drawWindow(g,window,window==active);
            g.flush();
            g.pose().popPose();
        }
        g.pose().pushPose();
        g.pose().translate(0,0,40+70*layer);
        g.fill(left+1,bottom-15,right-1,bottom-1,0xFF1F140D);
        g.hLine(left,right-1,bottom-16,BORDER);
        String bar=!status.isEmpty()&&Util.getMillis()-statusAt<6500?label(status)
                :view.getBoolean("Admin")?label("admin_help"):label("desktop_help");
        int taskWidth=busy()?Math.min(126,(right-left)/2):0;
        text(g,bar,left+6,bottom-11,DIM,right-left-12-taskWidth);
        if(taskWidth>0)button(g,null,right-taskWidth-2,bottom-15,taskWidth,
                label("task_progress",percent()),false,this::toggleProgress);
        g.pose().popPose();
    }

    private void drawCrt(GuiGraphics g){
        int w=right-left,h=bottom-top;
        g.blit(CRT,left,top,w,h,0f,0f,256,256,256,256);
        for(int y=top+1;y<bottom;y+=3)g.fill(left,y,right,y+1,0x14000000);
        long now=Util.getMillis();
        int sweep=top+(int)(now/29%h);
        int start=Math.max(top,sweep-12), end=Math.min(bottom,sweep+11);
        g.fillGradient(left,start,right,sweep,0x00FFAA58,0x17FFAA58);
        g.fillGradient(left,sweep,right,end,0x17FFAA58,0x00FFAA58);
        if(now%5300<520){
            int noise=top+22+(int)((now/5300*43)%Math.max(1,h-39));
            int phase=(int)(now/74);
            for(int i=0;i<19;i++){
                int x=left+Math.floorMod(i*61+phase*23,w);
                int y=Math.clamp(noise+Math.floorMod(i*17+phase,11)-5,top,bottom-1);
                int length=2+Math.floorMod(i*13+phase*7,18);
                g.fill(x,y,Math.min(right,x+length),y+1,i%3==0?0x55FFC079:0x77090000);
            }
        }
    }

    private void drawDesktop(GuiGraphics g){
        int center=(left+right)/2;
        int columns=WORDMARK[0].length();
        float scale=Math.min(1.38f,(right-left-36)/(columns*6f));
        int logoY=top+(int)((bottom-top)*.39f-WORDMARK.length*4*scale);
        g.pose().pushPose();
        g.pose().translate(center-columns*3*scale,logoY,0);
        g.pose().scale(scale,scale,1);
        for(int row=0;row<WORDMARK.length;row++){
            for(int column=0;column<WORDMARK[row].length();column++){
                char glyph=WORDMARK[row].charAt(column);
                if(glyph==' ')continue;
                int x=column*6;
                int y=row*8;
                String symbol=String.valueOf(glyph);
                g.drawString(font,symbol,x+1,y+1,0xFF77411F,false);
                g.drawString(font,symbol,x,y,GOLD,false);
            }
        }
        g.pose().popPose();
        for(int i=0;i<APPS.length;i++)icon(g,APPS[i],label(APPS[i]),i);
        var icons=rows("DiskIcons");
        for(int i=0;i<icons.size();i++)icon(g,"cd"+i,icons.getCompound(i).getString("Name"),4+i);
    }

    private Point iconPos(String key,int index){
        int cols=Math.max(4,Math.min(8,(right-left)/73));
        var stored=icons.get(key);
        if(stored!=null)return new Point(Math.clamp(left+stored.x(),left+4,right-72),Math.clamp(top+stored.y(),top+22,bottom-54));
        int[] layout=view.getCompound("Layout").getIntArray(key);
        if(layout.length==2)return new Point(left+Math.clamp(layout[0],4,right-left-72),
                top+Math.clamp(layout[1],22,bottom-top-54));
        int desktopHeight=bottom-top;
        if(index<4){
            int span=(right-left)/4;
            int y=top+Math.min((int)(desktopHeight*.59f),desktopHeight-98);
            return new Point(left+span*index+(span-72)/2,y);
        }
        int row=(index-4)/cols,column=(index-4)%cols;
        int span=(right-left)/cols;
        int y=top+Math.min((int)(desktopHeight*.76f)+row*42,desktopHeight-54);
        return new Point(left+span*column+(span-72)/2,y);
    }

    private void icon(GuiGraphics g,String key,String name,int index){
        Point point=iconPos(key,index);
        int x=point.x(),y=point.y();
        boolean hover=mx>=x&&mx<x+72&&my>=y&&my<y+41;
        if(hover||key.equals(draggingIcon)){
            g.fill(x,y,x+72,y+41,0x8B462A17);
            g.hLine(x+9,x+62,y+39,BORDER);
        }
        drawGlyph(g,key,x+28,y+1);
        var lines=font.split(net.minecraft.network.chat.Component.literal(name),70);
        for(int i=0;i<Math.min(2,lines.size());i++)g.drawCenteredString(font,lines.get(i),x+36,y+21+i*9,GOLD);
        hits.add(new Hit(null,x,y,72,41,()->{
            draggingIcon=key;
            startX=mx;startY=my;dragX=mx-x;dragY=my-y;moved=false;
        }));
    }

    private static final String[] DEPART_GLYPH={
            "##############","#............#","#........#...#","#.........#..#","#..########..#",
            "#.........#..#","#........#...#","#............#","##############"};
    private static final String[] FOLDER_GLYPH={
            "######........","#....#########","#............#","##############",
            "#............#","#............#","#............#","##############"};
    private static final String[] DRIVES_GLYPH={
            "##############","#............#","#.####....##.#","#............#","##############",
            "#............#","#.####....##.#","#............#","##############"};
    private static final String[] SHOP_GLYPH={
            "##############","#............#","#.....##.....#","#.....##.....#","#...######...#",
            "#.....##.....#","#.....##.....#","#............#","##############"};
    private static final String[] DISC_GLYPH={
            "##############","#.........##.#","#...######...#","#...#....#...#","#...#.##.#...#",
            "#...#....#...#","#...######...#","#.##.........#","##############"};

    private static void drawGlyph(GuiGraphics g,String key,int x,int y){
        String[] pixels=switch(key){
            case "depart"->DEPART_GLYPH;
            case "terrain"->FOLDER_GLYPH;
            case "disks"->DRIVES_GLYPH;
            case "shop"->SHOP_GLYPH;
            default->DISC_GLYPH;
        };
        g.fill(x-2,y+2,x+18,y+18,0x80381509);
        for(int row=0;row<pixels.length;row++){
            for(int col=0;col<pixels[row].length();col++){
                if(pixels[row].charAt(col)!='#')continue;
                g.fill(x+col+1,y+row*2+2,x+col+2,y+row*2+4,0xFF824517);
                g.fill(x+col,y+row*2+1,x+col+1,y+row*2+3,GOLD);
            }
        }
    }

    private void drawWindow(GuiGraphics g,Window win,boolean active){
        int x=win.x,y=win.y,w=win.w,h=win.h;
        int trim=active?GOLD:BORDER;
        g.fill(x+3,y+5,x+w+5,y+h+5,0xAA000000);
        g.fillGradient(x+1,y+1,x+w-1,y+h-1,0xFF3C2415,PANEL);
        g.fillGradient(x+1,y+1,x+w-1,y+19,active?0xFF6D3D21:0xFF463023,0xFF311D10);
        for(int row=y+23;row<y+h-1;row+=3)g.fill(x+2,row,x+w-2,row+1,0x1B000000);
        g.renderOutline(x,y,w,h,trim);
        g.hLine(x+1,x+w-2,y+19,trim);
        g.fill(x+7,y+6,x+9,y+13,trim);
        text(g,label(win.id),x+14,y+6,active?PALE:DIM,w-49);
        if(win.id.equals("progress"))button(g,win,x+w-23,y+2,17,"_",false,this::hideProgress);
        else button(g,win,x+w-23,y+2,17,"X",false,()->closeWindow(win));
        g.enableScissor(win.x+1,win.y+20,win.x+win.w-1,win.y+win.h-1);
        switch(win.id){
            case "depart"->depart(g,win);
            case "terrain"->terrain(g,win);
            case "disks"->disks(g,win);
            case "write"->writeDisk(g,win);
            case "shop"->shop(g,win);
            case "cart"->cart(g,win);
            case "editor"->editor(g,win);
            case "progress"->progress(g,win);
            case "result"->result(g,win);
            default->{}
        }
        g.disableScissor();
    }

    private void closeWindow(Window win){
        if(win.id.equals("editor")){onClose();return;}
        if(win.id.equals("disks")){
            windows.remove("write");
            view.putBoolean("ScanReady",false);
            view.remove("Disks");
            disk=-1;
            send("forget",tag->{});
        }
        windows.remove(win.id);
        clearInputFocus();
    }

    private void depart(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+27,w=win.w-18;
        text(g,label("path"),x,y,GOLD,w);
        EditBox route=input(g,win,"path",x,y+15,w,"",160);
        String path=route.getValue().strip();
        CompoundTag chosen=rows("Files").stream().map(raw->(CompoundTag)raw)
                .filter(row->row.getString("Path").equals(path)).findFirst().orElse(null);
        text(g,chosen==null?label(path.isEmpty()?"path_help":"invalid_path"):chosen.getString("Name"),x,y+39,chosen==null?DIM:PALE,w);
        if(chosen!=null){
            String price=chosen.getInt("Price")==0?label("free"):
                    label("travel_cost",chosen.getInt("Price"),itemName(chosen.getString("PriceItem")));
            text(g,price,x,y+55,DIM,w);
            button(g,win,x,y+72,w,label("launch"),true,()->send("depart",tag->tag.putString("Path",path)));
        }
        button(g,win,x,win.y+win.h-22,w,label("terrain"),false,()->open("terrain"));
    }

    private static String folderName(String name){return name.equals("ungrouped")?label("ungrouped"):name;}
    private void terrain(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+27,w=win.w-18;
        text(g,folder==null?"/terrain":"/terrain/"+folderName(folder),x,y,GOLD,w-60);
        if(folder!=null)button(g,win,x+w-53,y-4,53,label("back"),false,()->{folder=null;win.page=0;});
        var files=rows("Files");
        int capacity=Math.max(1,(win.h-70)/18);
        if(folder==null){
            var folders=files.stream().map(raw->((CompoundTag)raw).getString("Folder")).distinct().sorted().toList();
            if(folders.isEmpty())text(g,label("empty_terrain"),x,y+22,DIM,w);
            page(g,win,folders.size(),capacity);
            for(int i=0;i<capacity&&i+win.page*capacity<folders.size();i++){
                String key=folders.get(i+win.page*capacity);
                button(g,win,x,y+17+i*18,w,"[+] "+folderName(key),false,()->{folder=key;win.page=0;});
            }
        }else{
            var contents=files.stream().map(raw->(CompoundTag)raw).filter(row->row.getString("Folder").equals(folder)).toList();
            page(g,win,contents.size(),capacity);
            for(int i=0;i<capacity&&i+win.page*capacity<contents.size();i++){
                var file=contents.get(i+win.page*capacity);
                button(g,win,x,y+17+i*18,w,file.getString("Id")+".txt   "+file.getString("Name"),false,()->{
                    open("depart");
                    edit(windows.get("depart"),"path","",160).setValue(file.getString("Path"));
                    status="path_copied";statusAt=Util.getMillis();
                    if(minecraft!=null)minecraft.keyboardHandler.setClipboard(file.getString("Path"));
                });
            }
        }
    }

    private long remaining(){
        return Math.max(0,view.getLong("Remaining")-(Util.getMillis()-syncedAt)/50);
    }

    private int percent(){
        int duration=Math.max(1,view.getInt("Duration"));
        return Math.clamp((int)((duration-remaining())*100/duration),0,99);
    }

    private void progress(GuiGraphics g,Window win){
        int x=win.x+12,y=win.y+28,w=win.w-24;
        long remaining=remaining();
        int percent=percent();
        String operation=view.getString("Operation");
        String title=switch(operation){
            case "scan"->label("scanning",view.getInt("ScanCount"));
            case "eject"->label("ejecting",time(remaining));
            default->label("writing",time(remaining));
        };
        text(g,title,x,y,GOLD,w);
        String detail=operation.equals("scan")?label("scan_rate"):view.getString("PendingName");
        text(g,detail,x,y+14,DIM,w);
        g.fill(x,y+32,x+w,y+43,BLACK);
        g.renderOutline(x,y+32,w,11,BORDER);
        int cells=Math.max(1,(w-5)/6);
        for(int n=0;n<cells;n++){
            int sx=x+3+n*6;
            g.fill(sx,y+34,sx+4,y+41,n*100<percent*cells?GOLD:0xFF51341F);
        }
        text(g,percent+"%   "+time(remaining),x,y+49,PALE,w);
    }

    private void result(GuiGraphics g,Window win){
        int x=win.x+12,y=win.y+29,w=win.w-24;
        String description=switch(result){
            case "scanned"->label(resultCount==0?"scan_none":"scan_done",resultCount);
            case "written"->label("write_done",resultName);
            case "ejected"->label("eject_done",resultName);
            default->label(result);
        };
        boolean success=result.equals("scanned")||result.equals("written")||result.equals("ejected");
        text(g,label(success?"success":"failure"),x,y,success?GOLD:RED,w);
        int lineY=y+15;
        for(var line:font.split(net.minecraft.network.chat.Component.literal(description),w)){
            if(lineY+8>=win.y+win.h-23)break;
            g.drawString(font,line,x,lineY,PALE,false);
            lineY+=10;
        }
        button(g,win,win.x+win.w-59,win.y+win.h-23,47,label("ok"),false,()->closeWindow(win));
    }

    private void disks(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+26,w=win.w-18, list=Math.min(106,w/3), dx=x+list+8, dw=w-list-8;
        var drives=rows("Disks");
        button(g,win,x,y,w,label("scan_disks"),false,()->send("scan",tag->{}));
        if(!view.getBoolean("ScanReady")){
            text(g,label("scan_required"),x,y+26,DIM,w);
            return;
        }
        if(drives.isEmpty()){text(g,label("empty_disks"),x,y+26,DIM,w);return;}
        y+=20;
        int capacity=Math.max(1,(win.h-74)/16);
        page(g,win,drives.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<drives.size();i++){
            int index=i+win.page*capacity;
            button(g,win,x,y+i*16,list,(index+1)+". "+drives.getCompound(index).getString("Name"),disk==index,()->disk=index);
        }
        if(disk<0){text(g,label("pick_disk"),dx,y+4,DIM,dw);return;}
        var drive=drives.getCompound(disk);
        text(g,drive.getString("Name"),dx,y+3,GOLD,dw);
        if(drive.getBoolean("Credit")){
            text(g,label("disk_value",drive.getInt("Value")),dx,y+21,PALE,dw);
            var amount=input(g,win,"amount",dx,y+29,dw,label("amount"),5);
            button(g,win,dx,y+47,dw,label("fund"),false,()->diskAction("fund",disk,number(amount),0));
            var source=input(g,win,"source",dx,y+65,dw,label("from_disk"),2);
            button(g,win,dx,y+83,dw,label("transfer"),false,()->diskAction("transfer",disk,number(amount),number(source)-1));
        }else{
            text(g,label("disk_size",drive.getInt("Size"),Vant.MAX_SIZE),dx,y+22,DIM,dw);
            button(g,win,dx,y+40,dw,label("write"),false,()->{
                writeSlot=disk;writeId=drive.getString("Id");
                open("write");windows.get("write").page=0;
            });
        }
        button(g,win,dx,win.y+win.h-23,dw,label("eject"),false,()->diskAction("eject",disk,0,0));
    }

    private void diskAction(String action,int slot,int amount,int source){
        if(slot>=0)send(action,tag->{tag.putInt("Slot",slot);tag.putInt("Value",amount);tag.putInt("From",source);});
    }
    private void writeDisk(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+27,w=win.w-18;
        if(writeSlot<0||writeSlot>=rows("Disks").size())return;
        var row=rows("Disks").getCompound(writeSlot);
        if(row.getBoolean("Credit")||!row.getString("Id").equals(writeId)){
            text(g,label("invalid_disk"),x,y,RED,w);
            return;
        }
        text(g,row.getString("Name"),x,y,GOLD,w);
        text(g,label("disk_size",row.getInt("Size"),Vant.MAX_SIZE),x,y+14,DIM,w);
        var contents=new ArrayList<String>();
        for(Tag raw:row.getList("Files",Tag.TAG_COMPOUND)){
            var file=(CompoundTag)raw;
            contents.add(folderName(file.getString("Folder"))+" / "+file.getString("Name"));
        }
        for(Tag raw:row.getList("Products",Tag.TAG_STRING))contents.add("+ "+productName(raw.getAsString()));
        int perPage=Math.max(1,(win.h-104)/11);
        for(int i=0;i<perPage&&i+win.page*perPage<contents.size();i++)
            text(g,contents.get(i+win.page*perPage),x,y+30+i*11,PALE,w);
        text(g,label("consumed"),x,win.y+win.h-40,RED,w);
        page(g,win,contents.size(),perPage);
        button(g,win,x+103,win.y+win.h-22,win.w-121,label("confirm_write"),true,()->{
            if(!busy()){diskAction("write",writeSlot,0,0);closeWindow(win);}
        });
    }

    private static String itemName(String id){
        var key=ResourceLocation.tryParse(id);
        return key==null?id:BuiltInRegistries.ITEM.get(key).getDescription().getString();
    }
    private CompoundTag product(String id){
        return rows("Products").stream().map(raw->(CompoundTag)raw).filter(row->row.getString("Id").equals(id))
                .findFirst().orElseGet(CompoundTag::new);
    }
    private String productName(String id){
        if(id.equals("LOADOUT_EXTENDED"))return label("loadout_extended");
        var row=product(id);
        return row.isEmpty()?id:itemName(row.getString("Item"));
    }

    private void shop(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+26,w=win.w-18;
        text(g,label("credits",view.getInt("Credits")),x,y+3,GOLD,w-110);
        button(g,win,x+w-96,y,96,label("cart_count",cart.size()),!cart.isEmpty(),()->open("cart"));
        var allowed=view.getCompound("Unlocked");
        var available=rows("Products").stream().map(raw->(CompoundTag)raw)
                .filter(row->allowed.contains(row.getString("Id"))).toList();
        if(available.isEmpty()){text(g,label("shop_locked"),x,y+26,DIM,w);return;}
        int perPage=Math.max(1,(win.h-72)/17), list=Math.min(127,w/2), dx=x+list+8, dw=w-list-8;
        page(g,win,available.size(),perPage);
        for(int i=0;i<perPage&&i+win.page*perPage<available.size();i++){
            String id=available.get(i+win.page*perPage).getString("Id");
            button(g,win,x,y+20+i*17,list,productName(id),product.equals(id),()->product=id);
        }
        if(!allowed.contains(product))return;
        var row=product(product);
        g.renderOutline(dx,y+20,dw,Math.min(101,win.h-71),BORDER);
        g.pose().pushPose();
        g.pose().translate(0,0,-141);
        g.renderItem(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(row.getString("Item")))),dx+6,y+25);
        g.pose().popPose();
        text(g,productName(product),dx+26,y+29,PALE,dw-28);
        text(g,label("cost",row.getInt("Cost"),row.getInt("Count")),dx+5,y+46,GOLD,dw-10);
        if(win.h>=152){
            text(g,label("source_disk",allowed.getString(product)),dx+5,y+59,DIM,dw-10);
            int lineY=y+70;
            for(var line:font.split(t("product."+product.toLowerCase(java.util.Locale.ROOT)),dw-10)){
                if(lineY>win.y+win.h-44)break;
                g.drawString(font,line,dx+5,lineY,PALE,false);
                lineY+=10;
            }
        }
        button(g,win,dx,win.y+win.h-21,dw,label(cart.contains(product)?"remove_cart":"add_cart"),cart.contains(product),()->{
            if(!cart.remove(product))cart.add(product);
        });
    }

    private void cart(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+26,w=win.w-18;
        int total=0,seconds=180;
        for(String id:cart){
            int cost=product(id).getInt("Cost");
            total+=cost;
            seconds+=Vant.deliveryExtra(cost);
        }
        text(g,label("cart_total",total,time(Math.min(900,seconds)*20L)),x,y,PALE,w);
        var lines=new ArrayList<String>();
        for(String id:cart)lines.add("+ "+productName(id));
        for(Tag raw:rows("Orders")){
            var order=(CompoundTag)raw;
            long left=Math.max(0,order.getLong("Remaining")-(Util.getMillis()-syncedAt)/50);
            lines.add(label("shipment",order.getList("Items",Tag.TAG_STRING).size(),time(left)));
        }
        if(lines.isEmpty())text(g,label("no_orders"),x,y+16,DIM,w);
        int capacity=Math.max(1,(win.h-70)/11);
        page(g,win,lines.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<lines.size();i++)text(g,lines.get(i+win.page*capacity),x,y+17+i*11,GOLD,w);
        if(!cart.isEmpty())button(g,win,x+101,win.y+win.h-22,w-101,label("checkout"),true,()->{
            send("order",tag->tag.put("Products",strings(cart)));
        });
    }

    private void editor(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+26,w=win.w-18, tab=(w-9)/4;
        var name=input(g,win,"name",x,y,w,label("disk_name"),48);
        for(int i=0;i<MODES.length;i++){
            int mode=i;
            button(g,win,x+i*(tab+3),y+20,tab,label(MODES[i]),adminMode==i,()->{adminMode=mode;win.page=0;});
        }
        var amount=edit(win,"credits",label("amount"),5);
        if(adminMode==3){
            input(g,win,"credits",x,y+43,w,label("credit_limit",Vant.CAPACITY),5);
        }else{
            String key=adminMode==0?"Locations":adminMode==1?"Groups":"Products";
            ListTag choices=rows(key);
            int split=adminMode==1?Math.max(115,w/2):w;
            int capacity=Math.max(1,(win.h-94)/17);
            if(choices.isEmpty())text(g,label("no_entries"),x,y+46,DIM,w);
            page(g,win,choices.size(),capacity);
            for(int i=0;i<capacity&&i+win.page*capacity<choices.size();i++){
                var row=choices.getCompound(i+win.page*capacity);
                String id=row.getString("Id"), title=adminMode==2?productName(id):row.getString("Name");
                boolean selected=adminMode==0?selectedLocation.equals(id):adminMode==1?groups.containsKey(id):adminProducts.contains(id);
                button(g,win,x,y+40+i*17,split,(selected?"[+] ":"")+title,selected,()->{
                    if(adminMode==0){
                        selectedLocation=selectedLocation.equals(id)?"":id;
                        if(!selectedLocation.isBlank())groups.clear();
                    }
                    else if(adminMode==1){
                        selectedGroup=id;
                        var alias=edit(win,"alias",label("alias"),48);
                        alias.setValue(groups.getOrDefault(id,row.getString("Name")));
                    }else if(!adminProducts.remove(id))adminProducts.add(id);
                });
            }
            if(adminMode==1&&!selectedGroup.isEmpty()){
                int sx=x+split+6, sw=w-split-6;
                var alias=input(g,win,"alias",sx,y+40,sw,label("alias"),48);
                button(g,win,sx,y+60,sw,label("set_group"),groups.containsKey(selectedGroup),()->{selectedLocation="";groups.put(selectedGroup,alias.getValue());});
                if(groups.containsKey(selectedGroup))button(g,win,sx,y+78,sw,label("remove_group"),false,()->groups.remove(selectedGroup));
            }
        }
        int count=(selectedLocation.isBlank()?0:1)+groups.size()+adminProducts.size();
        button(g,win,x+100,win.y+win.h-22,w-100,
                adminMode==3?label("create_credit"):label("create_data",count),true,()->send("create",tag->{
                    tag.putString("Name",name.getValue());
                    tag.putBoolean("Credit",adminMode==3);
                    tag.putInt("Value",number(amount));
                    tag.putString("Location",groups.isEmpty()?selectedLocation:"");
                    CompoundTag aliases=new CompoundTag();
                    groups.forEach(aliases::putString);
                    tag.put("Groups",aliases);
                    tag.put("Products",strings(adminProducts));
                }));
    }

    private static ListTag strings(Iterable<String> values){
        var result=new ListTag();
        for(String value:values)result.add(StringTag.valueOf(value));
        return result;
    }

    private void page(GuiGraphics g,Window win,int size,int capacity){
        int last=Math.max(0,(size-1)/capacity);
        win.page=Math.min(last,win.page);
        if(last==0)return;
        int x=win.x+9,y=win.y+win.h-22;
        button(g,win,x,y,21,"<",false,()->win.page=Math.max(0,win.page-1));
        text(g,(win.page+1)+"/"+(last+1),x+25,y+4,DIM,45);
        button(g,win,x+70,y,21,">",false,()->win.page=Math.min(last,win.page+1));
    }

    private EditBox edit(Window win,String id,String hint,int max){
        return win.inputs.computeIfAbsent(id,key->{
            var field=new EditBox(font,0,0,120,16,net.minecraft.network.chat.Component.literal(hint));
            field.setMaxLength(max);
            field.setTextColor(PALE);
            return field;
        });
    }
    private EditBox input(GuiGraphics g,Window win,String id,int x,int y,int w,String hint,int max){
        var field=edit(win,id,hint,max);
        field.setX(x);field.setY(y);field.setWidth(w);
        field.setHint(net.minecraft.network.chat.Component.literal(hint));
        field.render(g,mx,my,0);
        fields.add(new Field(win,field));
        return field;
    }
    private static int number(EditBox box){
        try{return Integer.parseInt(box.getValue().strip());}catch(NumberFormatException ignored){return 0;}
    }
    private void text(GuiGraphics g,String text,int x,int y,int color,int w){
        if(w>0)g.drawString(font,font.plainSubstrByWidth(text,w),x,y,color,false);
    }
    private void button(GuiGraphics g,Window win,int x,int y,int w,String text,boolean red,Runnable action){
        if(w<=0)return;
        boolean hover=mx>=x&&mx<x+w&&my>=y&&my<y+15;
        g.fill(x,y,x+w,y+15,red?RED_BG:hover?TITLE:BLACK);
        g.renderOutline(x,y,w,15,red?RED:hover?GOLD:BORDER);
        text(g,text,x+4,y+4,red?RED:PALE,w-7);
        hits.add(new Hit(win,x,y,w,15,action));
    }

    private void clearInputFocus(){
        if(focused!=null)focused.setFocused(false);
        focused=null;
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(button!=0)return false;
        mx=(int)x;my=(int)y;
        Window win=null;
        for(var candidate:windows.values())if(candidate.at(x,y))win=candidate;
        if(win!=null){
            windows.remove(win.id);windows.put(win.id,win);
        }
        clearInputFocus();
        for(int i=fields.size()-1;i>=0;i--){
            var entry=fields.get(i);
            if(entry.window()==win&&entry.widget().mouseClicked(x,y,button)){
                focused=entry.widget();focused.setFocused(true);return true;
            }
        }
        for(int i=hits.size()-1;i>=0;i--){
            var hit=hits.get(i);
            if(hit.window()==win&&hit.at(x,y)){hit.press().run();return true;}
        }
        if(win!=null&&y<win.y+20){
            draggingWindow=win;
            dragX=(int)x-win.x;dragY=(int)y-win.y;
        }
        return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button!=0)return false;
        if(draggingWindow!=null){
            draggingWindow.x=(int)x-dragX;draggingWindow.y=(int)y-dragY;
            clamp(draggingWindow);return true;
        }
        if(draggingIcon!=null){
            if(Math.abs(x-startX)+Math.abs(y-startY)>=4)moved=true;
            if(moved)icons.put(draggingIcon,new Point(Math.clamp((int)x-dragX-left,4,right-left-72),
                    Math.clamp((int)y-dragY-top,22,bottom-top-54)));
            return true;
        }
        return focused!=null&&focused.mouseDragged(x,y,button,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button!=0)return false;
        draggingWindow=null;
        if(draggingIcon!=null){
            String id=draggingIcon;
            draggingIcon=null;
            if(moved){
                Point point=icons.get(id);
                send("layout",tag->{tag.putString("Icon",id);tag.putIntArray("Position",new int[]{point.x(),point.y()});});
            }else if(id.startsWith("cd")){disk=Integer.parseInt(id.substring(2));open("disks");}
            else open(id);
            return true;
        }
        return focused!=null&&focused.mouseReleased(x,y,button);
    }
    @Override public boolean charTyped(char value,int modifiers){return focused!=null&&focused.charTyped(value,modifiers);}
    @Override public boolean keyPressed(int code,int scan,int modifiers){
        if(code==256){
            if(!windows.isEmpty()&&!view.getBoolean("Admin")){
                var active=new ArrayList<>(windows.values()).getLast();
                if(active.id.equals("progress"))hideProgress();
                else closeWindow(active);
            }else onClose();
            return true;
        }
        return focused!=null&&focused.keyPressed(code,scan,modifiers);
    }
}
