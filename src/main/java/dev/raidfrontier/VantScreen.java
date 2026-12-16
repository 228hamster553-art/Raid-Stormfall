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
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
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
    private static final int BLACK=0xFF100B08,PANEL=0xFF22160D,TITLE=0xFF3B2414,
            GOLD=0xFFFFBD68,PALE=0xFFFFD798,DIM=0xFFB88A5C,BORDER=0xFF966132,
            RED=0xFFFF6B50,RED_BG=0xFF4A2118;
    private static final int DESKTOP_W=640, DESKTOP_H=400;
    private static final ResourceLocation CRT=ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID,"textures/gui/vant_crt.png");
    private static final int[] INKS={0xFF17131D,0xFFFAEFD9,0xFF9E98AB,0xFF4A414E,0xFFFF3F49,0xFFB32D53,
            0xFFFF923F,0xFFFFDB55,0xFFB5E34E,0xFF37A456,0xFF51E1AA,0xFF30BEDA,0xFF4381E2,0xFF2D398A,0xFF783FBE,0xFFFF80C8};
    private enum Tool { ERASER, BRUSH, PENCIL, SPRAY, PICKER }
    private static final String[] WORDMARK={
            " __      __    ___    _   __  ______",
            " \\ \\    / /   / _ |  / | / / /_  __/",
            "  \\ \\  / /   / __ | /  |/ /   / /",
            "   \\ \\/ /   / / | |/ /|  /   / /",
            "    \\__/   /_/  |_/_/ |_/   /_/"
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
    private Tile draggingTile;
    private String folder, product="", selectedGroup="", selectedLocation="", status="";
    private AbstractWidget focused;
    private final List<TileTarget> tileTargets=new ArrayList<>();
    private int desktopScroll,desktopRows,visibleDesktopRows;
    private double desktopWheel;
    private final int[] veotTune={12,12,8};
    private VeotSlider veotSlider;
    private record VeotSlider(int index,int x,int width){}
    private String inspected="", waitingApp="";
    private float overlayScale=1f;
    private int surfaceW,surfaceH;
    private ResizeDrag resizeDrag;
    private Form dialog;
    private Menu context;
    private PaintStroke stroke;
    private int ink=7;
    private Tool tool=Tool.PENCIL;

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
    private record Field(Window window,AbstractWidget widget){}
    private record Tile(String id,String kind,String name,String parent){
        String layout(){return kind.equals("disc")?"mount-"+id:kind.equals("app")?id:"file-"+id;}
    }
    private record TileTarget(Tile tile,Window window,int x,int y,int w,int h){
        boolean at(double px,double py){return px>=x&&px<x+w&&py>=y&&py<y+h;}
    }
    private record Entry(String label,Runnable action){}
    private record Menu(int x,int y,List<Entry> entries){}
    private record Form(String action,String title,Tile tile,String parent){}
    private record PaintStroke(Window window,int x,int y,int size){}
    private record Bounds(int x,int y,int w,int h){}
    private record ResizeDrag(Window window,int startX,int startY,int width,int height){}

    private static final class Window {
        final String id;
        final Map<String,EditBox> inputs=new LinkedHashMap<>();
        int x,y,w,h,page,lastPixel=-1,gridIndex,viewTab;
        byte[] art;
        VantWorkspace.Grid grid;
        Bounds restore;
        MultiLineEditBox note;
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
                StormfallCreative.TAB.get().buildContents(parameters);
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
        boolean codeChanged=view!=null&&state.getBoolean("Veot")&&!view.getString("Code").equals(state.getString("Code"));
        view=state;
        if(codeChanged){
            veotTune[0]=12;veotTune[1]=12;veotTune[2]=8;
            var dispatch=windows.get("veot_send");
            if(dispatch!=null){
                dispatch.inputs.remove("veot_code");
                dispatch.inputs.remove("veot_code_init");
            }
            clearInputFocus();
            veotSlider=null;
        }
        if(state.getBoolean("Veot")&&!state.getBoolean("Creative")){
            windows.remove("veot_settings");
            windows.remove("veot_codes");
            windows.remove("veot_log");
        }
        syncedAt=Util.getMillis();
        var message=state.getString("Status");
        if(!message.isEmpty()){status=message;statusAt=syncedAt;}
        if(message.equals("desktop_saved"))for(var window:windows.values())
            if(window.id.startsWith("file-"))window.art=null;
        if(state.getBoolean("ScanReady")&&disk>=rows("Disks").size())disk=-1;
        if(message.equals("written")||message.equals("ejected"))disk=-1;
        if(width>0)updateDialogs(message);
        if(message.equals("unlocked")&&!waitingApp.isEmpty()){
            String app=waitingApp;
            waitingApp="";
            windows.remove("workspace_form");
            if(width>0&&!app.equals("desktop"))openRaw(app);
        }
        if(message.equals("password_saved")){
            if(dialog!=null&&dialog.tile()!=null){
                String app=dialog.tile().id();
                if(state.getCompound("LockedApps").getBoolean(app)){
                    windows.remove(app);
                    removeAppWindows(app);
                }
            }
            windows.remove("workspace_form");
            clearInputFocus();
        }
        if(status.equals("ordered")&&!message.isEmpty()){cart.clear();windows.remove("cart");}
        if(status.equals("created")&&!message.isEmpty()){
            adminProducts.clear();groups.clear();selectedGroup="";selectedLocation="";
        }
    }

    @Override protected void init(){
        placeDesktop();
        if(view.getBoolean("Admin")&&windows.isEmpty())open("editor");
        if(view.getBoolean("Locked")&&windows.isEmpty())showLogin("desktop");
        windows.values().forEach(this::clamp);
        updateDialogs(view.getString("Status"));
    }
    private boolean veot(){return view.getBoolean("Veot");}

    private void placeDesktop(){
        overlayScale=Math.max(.15f,Math.min(width*.74f/DESKTOP_W,height*.85f/DESKTOP_H));
        surfaceW=Math.round(width/overlayScale);
        surfaceH=Math.round(height/overlayScale);
        int desktopW=veot()?500:DESKTOP_W,desktopH=veot()?310:DESKTOP_H;
        left=(surfaceW-desktopW)/2;
        right=left+desktopW;
        top=(surfaceH-desktopH)/2;
        bottom=top+desktopH;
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
        if(VantWorkspace.APPS.contains(id)&&view.getCompound("Protected").getBoolean(id)&&!windows.containsKey(id)){
            showLogin(id);
            return;
        }
        if(VantWorkspace.APPS.contains(id)&&!windows.containsKey(id))
            send("open_app",tag->tag.putString("Id",id));
        openRaw(id);
    }

    private void openRaw(String id){
        var win=windows.remove(id);
        if(win==null){
            int offset=windows.size()%4*11;
            boolean compact=id.equals("progress")||id.equals("result");
            boolean form=id.equals("workspace_form");
            int w=Math.min(compact?240:form?280:id.equals("editor")?360:344,right-left-12);
            int h=Math.min(compact?100:form?148:id.equals("editor")?206:200,bottom-top-39);
            int y=compact?top+24:top+30+offset;
            win=new Window(id,(left+right-w)/2+(compact?0:offset),y,w,h);
        }
        windows.put(id,win);
        clamp(win);
    }

    private boolean resizable(Window win){return !win.id.equals("progress")&&!win.id.equals("result")&&!win.id.equals("workspace_form");}

    private void clamp(Window win){
        if(win.restore!=null){
            win.x=left;win.y=top+22;win.w=right-left;win.h=bottom-top-38;
            return;
        }
        win.w=Math.clamp(win.w,Math.min(260,right-left),right-left);
        win.h=Math.clamp(win.h,Math.min(resizable(win)?164:90,bottom-top-38),bottom-top-38);
        win.x=Math.clamp(win.x,left,right-win.w);
        win.y=Math.clamp(win.y,top+22,bottom-16-win.h);
    }

    private void maximize(Window win){
        if(win.restore==null)win.restore=new Bounds(win.x,win.y,win.w,win.h);
        else{
            var b=win.restore;
            win.restore=null;
            win.x=b.x();win.y=b.y();win.w=b.w();win.h=b.h();
        }
        clamp(win);
    }

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float delta){
        mx=(int)(mouseX/overlayScale);my=(int)(mouseY/overlayScale);
        hits.clear();fields.clear();tileTargets.clear();
        g.pose().pushPose();
        g.pose().scale(overlayScale,overlayScale,1);
        drawCrt(g);
        g.renderOutline(left,top,right-left,bottom-top,BORDER);
        g.fill(left+1,top+1,right-1,top+21,PANEL);
        g.hLine(left, right-1,top+21,BORDER);
        text(g,veot()?"VEOT / 1.04":"VBOT / 1.12",left+8,top+7,GOLD,100);
        String headline=veot()?view.getString("Name"):view.getBoolean("Admin")?label("editor"):label("credits",view.getInt("Credits"));
        text(g,headline,left+105,top+7,PALE,right-left-171);
        button(g,null,right-62,top+4,56,label("exit"),false,this::onClose);
        if(!view.getBoolean("Admin")&&!view.getBoolean("Locked"))drawDesktop(g);
        if(view.getBoolean("Locked"))g.drawCenteredString(font,label("locked_desktop"),(left+right)/2,top+24,GOLD);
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
        g.fill(left+1,bottom-15,right-1,bottom-1,PANEL);
        g.hLine(left,right-1,bottom-16,BORDER);
        String bar=!status.isEmpty()&&Util.getMillis()-statusAt<6500?label(status)
                :veot()?label("veot_help"):view.getBoolean("Admin")?label("admin_help"):label("desktop_help");
        int taskWidth=busy()?Math.min(126,(right-left)/2):0;
        text(g,bar,left+6,bottom-11,DIM,right-left-12-taskWidth);
        if(taskWidth>0)button(g,null,right-taskWidth-2,bottom-15,taskWidth,
                label("task_progress",percent()),false,this::toggleProgress);
        g.pose().popPose();
        if(context!=null){
            g.pose().pushPose();
            g.pose().translate(0,0,60+70*layer);
            drawContext(g);
            g.pose().popPose();
        }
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
        drawWallpaper(g);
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
        var tiles=tiles("");
        visibleDesktopRows=Math.max(1,(bottom-top-56)/(iconHeight()+3));
        desktopRows=Math.max(visibleDesktopRows,Math.ceilDiv(tiles.size(),columns()));
        desktopScroll=Math.clamp(desktopScroll,0,desktopRows-visibleDesktopRows);
        for(int i=0;i<tiles.size();i++){
            var tile=tiles.get(i);
            Point point=iconPos(tile.layout(),i);
            if(point.y()<top+24||point.y()+iconHeight()>bottom-17)continue;
            icon(g,tile,null,point.x(),point.y());
        }
        if(desktopRows>visibleDesktopRows){
            int x=right-6,y=top+24,h=bottom-y-18,thumb=Math.max(12,h*visibleDesktopRows/desktopRows);
            int shift=(h-thumb)*desktopScroll/(desktopRows-visibleDesktopRows);
            g.fill(x,y,x+3,y+h,BLACK);
            g.fill(x,y+shift,x+3,y+shift+thumb,BORDER);
        }
    }

    private int iconWidth(){return switch(view.getInt("Density")){case 0->60;case 2->94;default->72;};}
    private int iconHeight(){return switch(view.getInt("Density")){case 0->36;case 2->53;default->41;};}
    private int columns(){return Math.max(1,Math.min(10,(right-left)/(iconWidth()+4)));}
    private Point iconPos(String key,int index){
        int w=iconWidth(),h=iconHeight(),maxY=bottom-h-17;
        var stored=icons.get(key);
        if(stored!=null)return new Point(Math.clamp(left+stored.x(),left+4,right-w),Math.clamp(top+stored.y(),top+22,maxY));
        int[] layout=view.getCompound("Layout").getIntArray(key);
        if(layout.length==2)return new Point(left+Math.clamp(layout[0],4,right-left-w),
                top+Math.clamp(layout[1],22,maxY-top));
        int rows=Math.max(1,desktopRows);
        int col=index/rows,row=index%rows,span=(right-left-12)/columns();
        return new Point(left+6+span*col+(span-w)/2,top+30+(row-desktopScroll)*(h+3));
    }

    private List<Tile> tiles(String parent){
        List<Tile> result=new ArrayList<>();
        if(veot()){
            for(String app:Veot.APPS)if(!app.equals("veot_settings")||view.getBoolean("Creative"))
                result.add(new Tile(app,"app",label(app),""));
            return result;
        }
        if(parent.isEmpty()){
            for(String app:VantWorkspace.APPS)result.add(new Tile(app,"app",appName(app),""));
            if(!view.getString("TerminalCode").isEmpty())
                result.add(new Tile("terminal_info","system",label("terminal_info"),""));
        }
        var nodes=view.getCompound("Nodes");
        for(String id:nodes.getAllKeys().stream().sorted().toList()){
            var row=nodes.getCompound(id);
            if(row.getString("Parent").equals(parent))result.add(new Tile(id,row.getString("Kind"),row.getString("Name"),parent));
        }
        var diskFolders=view.getCompound("DiskFolders");
        for(Tag raw:rows("DiskIcons")){
            var row=(CompoundTag)raw;
            String id=row.getString("Mount");
            if(!id.isEmpty()&&diskFolders.getString(id).equals(parent))result.add(new Tile(id,"disc",row.getString("Name"),parent));
        }
        if(view.getBoolean("Sorted"))result.sort(java.util.Comparator.comparing(Tile::name,String.CASE_INSENSITIVE_ORDER).thenComparing(Tile::id));
        return result;
    }

    private String appName(String id){
        String alias=view.getCompound("Aliases").getString(id);
        return alias.isEmpty()?label(id):alias;
    }

    private void icon(GuiGraphics g,Tile tile,Window win,int x,int y){
        int w=iconWidth(),h=iconHeight();
        boolean hover=mx>=x&&mx<x+w&&my>=y&&my<y+h;
        if(hover){
            g.fill(x,y,x+w,y+h,0x8B462A17);
            g.hLine(x+9,x+w-10,y+h-2,BORDER);
        }
        String glyph=tile.kind().equals("app")?tile.id():tile.kind();
        float size=switch(view.getInt("Density")){case 0->.82f;case 2->1.45f;default->1f;};
        g.pose().pushPose();
        g.pose().translate(x+w/2f-7*size,y+1,0);
        g.pose().scale(size,size,1);
        drawGlyph(g,glyph,0,0);
        g.pose().popPose();
        var lines=font.split(Component.literal(tile.name()),w-2);
        for(int i=0;i<Math.min(2,lines.size());i++)
            g.drawCenteredString(font,lines.get(i),x+w/2,y+Math.round(20*size)+i*9,GOLD);
        tileTargets.add(new TileTarget(tile,win,x,y,w,h));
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

    private static final String[] SETTINGS_GLYPH={
            "##############","#.##.........#","#.##########.#","#............#","#........##..#",
            "#.##########.#","#............#","#.#####......#","##############"};
    private static final String[] PAINT_GLYPH={
            "##############","#.#.#.#.#.#..#","#............#","#.....##.....#","#....####....#",
            "#...##.......#","#..##........#","#............#","##############"};
    private static final String[] TRASH_GLYPH={
            "....######....","##############","##############","..#.#.#.#.#...",
            "..#.#.#.#.#...","..#.#.#.#.#...","..#.#.#.#.#...","..#########..."};
    private static final String[] NOTE_GLYPH={
            "..##########..","..#........#..","..#.######.#..","..#........#..",
            "..#.######.#..","..#........#..","..#.####...#..","..##########.."};

    private void drawGlyph(GuiGraphics g,String key,int x,int y){
        String[] pixels=switch(key){
            case "depart","veot_send"->DEPART_GLYPH;
            case "terrain"->FOLDER_GLYPH;
            case "disks","veot_connect"->DRIVES_GLYPH;
            case "shop"->SHOP_GLYPH;
            case "settings","veot_settings"->SETTINGS_GLYPH;
            case "paint","picture"->PAINT_GLYPH;
            case "trash"->TRASH_GLYPH;
            case "folder"->FOLDER_GLYPH;
            case "note","system","veot_public"->NOTE_GLYPH;
            default->DISC_GLYPH;
        };
        g.fill(x-2,y+2,x+18,y+18,0x80381509);
        for(int row=0;row<pixels.length;row++){
            for(int col=0;col<pixels[row].length();col++){
                if(pixels[row].charAt(col)!='#')continue;
                g.fill(x+col+1,y+row*2+2,x+col+2,y+row*2+4,BORDER);
                g.fill(x+col,y+row*2+1,x+col+1,y+row*2+3,GOLD);
            }
        }
    }

    private void drawWindow(GuiGraphics g,Window win,boolean active){
        int x=win.x,y=win.y,w=win.w,h=win.h;
        int trim=active?GOLD:BORDER;
        g.fill(x+3,y+5,x+w+5,y+h+5,0xAA000000);
        g.fillGradient(x+1,y+1,x+w-1,y+h-1,TITLE,PANEL);
        g.fillGradient(x+1,y+1,x+w-1,y+19,active?blend(TITLE,BORDER,.38f):TITLE,PANEL);
        for(int row=y+23;row<y+h-1;row+=3)g.fill(x+2,row,x+w-2,row+1,0x1B000000);
        g.renderOutline(x,y,w,h,trim);
        g.hLine(x+1,x+w-2,y+19,trim);
        g.fill(x+7,y+6,x+9,y+13,trim);
        text(g,windowTitle(win),x+14,y+6,active?PALE:DIM,w-65);
        if(win.id.equals("progress"))button(g,win,x+w-23,y+2,17,"_",false,this::hideProgress);
        else button(g,win,x+w-23,y+2,17,"X",false,()->closeWindow(win));
        if(resizable(win)){
            button(g,win,x+w-46,y+2,19,win.restore==null?"[ ]":"<>",false,()->maximize(win));
            if(win.restore==null){
                for(int i=0;i<3;i++)g.hLine(x+w-4-i*2,x+w-3,y+h-4-i*2,BORDER);
                hits.add(new Hit(win,x+w-10,y+h-10,10,10,
                        ()->resizeDrag=new ResizeDrag(win,mx,my,win.w,win.h)));
            }
        }
        clip(g,win.x+1,win.y+20,win.x+win.w-1,win.y+win.h-1);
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
            case "settings"->settings(g,win);
            case "paint"->paintHome(g,win);
            case "trash"->trash(g,win);
            case "workspace_form"->form(g,win);
            case "inspect"->inspect(g,win);
            case "terminal_info"->terminalInfo(g,win);
            case "journal"->journal(g,win);
            case "veot_send"->veotDispatch(g,win);
            case "veot_connect"->veotConnect(g,win);
            case "veot_public"->veotPublic(g,win);
            case "veot_settings"->veotSettings(g,win);
            case "veot_codes"->veotCodes(g,win);
            case "veot_log"->veotLog(g,win);
            default->{
                if(win.id.startsWith("file-"))openNode(g,win,win.id.substring(5),false);
                else if(win.id.startsWith("draw-"))openNode(g,win,win.id.substring(5),true);
            }
        }
        g.disableScissor();
    }

    private void closeWindow(Window win){
        if(win.id.equals("editor")||win.id.equals("workspace_form")&&view.getBoolean("Locked")){onClose();return;}
        if(win.id.equals("workspace_form"))waitingApp="";
        if(win.id.equals("disks")){
            windows.remove("write");
            view.putBoolean("ScanReady",false);
            view.remove("Disks");
            disk=-1;
            send("forget",tag->{});
        }
        windows.remove(win.id);
        if(VantWorkspace.APPS.contains(win.id)){
            removeAppWindows(win.id);
            closeAppAccess(win.id);
        }else if(win.id.startsWith("draw-")&&!windows.containsKey("paint")&&windows.keySet().stream().noneMatch(key->key.startsWith("draw-"))){
            closeAppAccess("paint");
        }
        clearInputFocus();
    }

    private void removeAppWindows(String app){
        switch(app){
            case "settings"->windows.remove("journal");
            case "shop"->windows.remove("cart");
            case "disks"->windows.remove("write");
            case "paint"->windows.keySet().removeIf(key->key.startsWith("draw-"));
            default->{}
        }
    }

    private void closeAppAccess(String app){
        if(view.getCompound("Protected").getBoolean(app)){
            view.getCompound("LockedApps").putBoolean(app,true);
            send("close_app",tag->tag.putString("Id",app));
        }
    }

    private CompoundTag node(String id){return view.getCompound("Nodes").getCompound(id);}

    private String windowTitle(Window win){
        if(win.id.equals("workspace_form")&&dialog!=null)return dialog.title();
        if(win.id.startsWith("file-")||win.id.startsWith("draw-"))return node(win.id.substring(5)).getString("Name");
        if(VantWorkspace.APPS.contains(win.id))return appName(win.id);
        return label(win.id);
    }

    private void drawWallpaper(GuiGraphics g){
        var picture=node(view.getString("Wallpaper"));
        var grid=VantWorkspace.Grid.read(picture);
        byte[] art=picture.getByteArray("Pixels");
        if(!VantWorkspace.validPixels(art,grid))return;
        int pixel=Math.max(1,Math.min((right-left-30)/grid.width(),(bottom-top-50)/grid.height()));
        drawArt(g,art,grid,(left+right-pixel*grid.width())/2,(top+bottom-pixel*grid.height())/2,pixel,false,0xA8);
    }

    private void desk(String action,Consumer<CompoundTag> fill){send("desktop_"+action,fill);}

    private void settings(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+26,w=win.w-20;
        text(g,label("density"),x,y,GOLD,w);
        String[] scales={"density_small","density_normal","density_large"};
        int span=(w-8)/3;
        for(int i=0;i<scales.length;i++){
            int density=i;
            button(g,win,x+i*(span+4),y+14,span,label(scales[i]),view.getInt("Density")==i,
                    ()->desk("density",tag->tag.putInt("Value",density)));
        }
        button(g,win,x,y+38,w,label("sort_icons"),false,()->{
            icons.clear();desktopScroll=0;
            desk("sort",tag->{});
        });
        button(g,win,x,y+58,w,label(view.getCompound("Protected").getBoolean("desktop")?"change_password":"set_desktop_password"),
                false,()->passwordForm(new Tile("desktop","app",label("desktop_password"),"")));
        button(g,win,x,y+78,w,label("journal"),false,()->openRaw("journal"));
        if(!view.getString("Wallpaper").isEmpty())
            button(g,win,x,y+98,w,label("clear_wallpaper"),false,()->desk("wallpaper",tag->tag.putString("Id","")));
    }

    private void terminalInfo(GuiGraphics g,Window win){
        int x=win.x+12,y=win.y+28,w=win.w-24;
        var code=view.getString("TerminalCode");
        text(g,label("terminal_code"),x,y,DIM,w);
        text(g,code,x,y+16,GOLD,w);
        wrap(g,label("terminal_info_body"),x,y+34,w,4,PALE);
        button(g,win,x,win.y+win.h-23,w,label("copy_code"),false,()->{
            minecraft.keyboardHandler.setClipboard(code);
            announce("code_copied");
        });
    }

    private void journal(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+27,w=win.w-20;
        var entries=rows("Journal");
        if(entries.isEmpty()){text(g,label("empty_journal"),x,y,DIM,w);return;}
        int capacity=Math.max(1,(win.h-55)/15);
        page(g,win,entries.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<entries.size();i++){
            var entry=entries.getCompound(i+win.page*capacity);
            long ago=Math.max(0,view.getLong("Now")-entry.getLong("Time"))/20;
            String event=entry.getString("Action"), detail=entry.getString("Detail"),action=label("audit."+event);
            if(event.equals("app_open")&&VantWorkspace.APPS.contains(detail))detail=appName(detail);
            int yy=y+i*15;
            if(i%2==0)g.fill(x,yy-2,x+w,yy+11,TITLE);
            text(g,action+(detail.isBlank()?"":"  "+detail),x+4,yy,PALE,w-72);
            text(g,label("journal_age",time(ago*20)),x+w-62,yy,DIM,60);
        }
    }

    private void showLogin(String app){
        waitingApp=app;
        String name=app.equals("desktop")?label("desktop_password"):appName(app);
        showForm(new Form("unlock",name,new Tile(app,"app",name,""),""));
    }

    private void passwordForm(Tile tile){
        showForm(new Form("password",label("password_title",tile.name()),tile,""));
    }

    private void showForm(Form next){
        clearInputFocus();
        context=null;
        dialog=next;
        windows.remove("workspace_form");
        openRaw("workspace_form");
    }

    private void createFile(String kind,String parent){
        if(kind.equals("picture")&&view.getCompound("LockedApps").getBoolean("paint")){showLogin("paint");return;}
        showForm(new Form("make_"+kind,label("new_"+kind),null,parent));
    }

    private void askDelete(Tile tile){
        if(tile.kind().equals("system")){announce("protected_file");return;}
        if(tile.kind().equals("app")){announce("cannot_delete_app");return;}
        if(view.getCompound("LockedApps").getBoolean("trash")){showLogin("trash");return;}
        showForm(new Form("delete",label("delete_title"),tile,tile.parent()));
    }

    private void announce(String key){
        status=key;
        statusAt=Util.getMillis();
    }

    private void form(GuiGraphics g,Window win){
        if(dialog==null)return;
        var form=dialog;
        int x=win.x+10,y=win.y+26,w=win.w-20;
        switch(form.action()){
            case "unlock"->{
                text(g,label("enter_password"),x,y,GOLD,w);
                var password=masked(g,win,"login",x,y+14,w,label("password"),48);
                button(g,win,x,win.y+win.h-23,w,label("unlock_action"),false,
                        ()->send("unlock",tag->{tag.putString("Id",form.tile().id());tag.putString("Password",password.getValue());}));
            }
            case "password"->{
                boolean existing=view.getCompound("Protected").getBoolean(form.tile().id());
                var old=edit(win,"old","",48);
                if(existing)masked(g,win,"old",x,y,w,label("old_password"),48);
                var next=masked(g,win,"new",x,y+(existing?20:0),w,label("new_password"),48);
                text(g,label("password_hint"),x,y+(existing?39:19),DIM,w);
                button(g,win,x,win.y+win.h-23,w,label("save"),false,
                        ()->send("password",tag->{tag.putString("Id",form.tile().id());
                            tag.putString("Old",old.getValue());tag.putString("New",next.getValue());}));
            }
            case "grid"->{
                var drawing=windows.get("draw-"+form.tile().id());
                if(drawing==null||drawing.grid==null)return;
                gridButtons(g,win,x,y,w,VantWorkspace.GRIDS.indexOf(drawing.grid),index->{
                    changeGrid(drawing,VantWorkspace.GRIDS.get(index));
                    closeWindow(win);
                });
                wrap(g,label("grid_crop_hint"),x,y+45,w,2,DIM);
            }
            case "properties"->{
                text(g,form.tile().name(),x,y,GOLD,w);
                wrap(g,label("description."+form.tile().id()),x,y+14,w,4,PALE);
            }
            case "delete"->{
                text(g,form.tile().name(),x,y,GOLD,w);
                wrap(g,label("delete_"+form.tile().kind()),x,y+15,w,3,PALE);
                button(g,win,x,win.y+win.h-23,w,label("confirm_delete"),true,()->{
                    var tile=form.tile();
                    if(tile.kind().equals("disc"))send("trash_cd",tag->tag.putString("Id",tile.id()));
                    else desk("delete",tag->tag.putString("Id",tile.id()));
                    closeWindow(win);
                });
            }
            default->{
                var field=edit(win,"file_name",label("file_name"),48);
                if(form.tile()!=null&&!win.inputs.containsKey("name_init")){
                    field.setValue(form.tile().name());
                    win.inputs.put("name_init",field);
                }
                input(g,win,"file_name",x,y,w,label("file_name"),48);
                if(form.action().equals("make_picture"))gridButtons(g,win,x,y+22,w,win.gridIndex,index->win.gridIndex=index);
                button(g,win,x,win.y+win.h-23,w,label("save"),false,()->{
                    String name=VantWorkspace.cleanName(field.getValue());
                    if(name.isEmpty()){announce("bad_name");return;}
                    if(form.action().equals("rename"))desk("rename",tag->{tag.putString("Id",form.tile().id());tag.putString("Name",name);});
                    else desk("make",tag->{tag.putString("Name",name);tag.putString("Parent",form.parent());
                        tag.putString("Kind",form.action().substring(5));
                        var grid=VantWorkspace.GRIDS.get(win.gridIndex);
                        tag.putInt("Width",grid.width());tag.putInt("Height",grid.height());});
                    closeWindow(win);
                });
            }
        }
        if(!status.isEmpty()&&Set.of("bad_name","bad_password","password_wait","password_required").contains(status)
                &&Util.getMillis()-statusAt<6500)
            text(g,label(status),x,win.y+win.h-38,RED,w);
    }

    private EditBox masked(GuiGraphics g,Window win,String key,int x,int y,int w,String hint,int max){
        var field=edit(win,key,hint,max);
        field.setFormatter((value,offset)->FormattedCharSequence.forward("*".repeat(value.length()),Style.EMPTY));
        return input(g,win,key,x,y,w,hint,max);
    }

    private void wrap(GuiGraphics g,String value,int x,int y,int width,int lines,int color){
        var parts=font.split(Component.literal(value),Math.max(1,width));
        for(int i=0;i<Math.min(lines,parts.size());i++)g.drawString(font,parts.get(i),x,y+i*10,color,false);
    }

    private void paintHome(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+26,w=win.w-18;
        button(g,win,x,y,w,label("new_picture"),false,()->createFile("picture",""));
        var nodes=view.getCompound("Nodes");
        var pictures=nodes.getAllKeys().stream().filter(id->node(id).getString("Kind").equals("picture"))
                .sorted(java.util.Comparator.comparing(id->node(id).getString("Name"))).toList();
        if(pictures.isEmpty()){text(g,label("empty_paint"),x,y+23,DIM,w);return;}
        int capacity=Math.max(1,(win.h-75)/17);
        page(g,win,pictures.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<pictures.size();i++){
            String id=pictures.get(i+win.page*capacity);
            button(g,win,x,y+22+i*17,w,node(id).getString("Name"),false,()->openRaw("draw-"+id));
        }
    }

    private void trash(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+28,w=win.w-20;
        wrap(g,label("trash_help"),x,y,w,4,PALE);
        var candidates=tiles("").stream().filter(tile->!tile.kind().equals("app")&&!tile.kind().equals("system")).toList();
        int cap=Math.max(1,(win.h-94)/17);
        page(g,win,candidates.size(),cap);
        for(int i=0;i<cap&&i+win.page*cap<candidates.size();i++){
            var tile=candidates.get(i+win.page*cap);
            button(g,win,x,y+37+i*17,w,label("trash_item",tile.name()),false,()->askDelete(tile));
        }
    }

    private void openNode(GuiGraphics g,Window win,String id,boolean drawing){
        var data=node(id);
        switch(data.getString("Kind")){
            case "folder"->folderWindow(g,win,id);
            case "note"->note(g,win,id,data);
            case "picture"->picture(g,win,id,data,drawing);
            default->text(g,label("desktop_missing"),win.x+9,win.y+29,DIM,win.w-18);
        }
    }

    private void folderWindow(GuiGraphics g,Window win,String id){
        var entries=tiles(id);
        int x=win.x+8,y=win.y+27,w=win.w-16;
        text(g,label(entries.isEmpty()?"empty_folder":"folder_count",entries.size()),x,y,DIM,w);
        int columns=Math.max(1,w/(iconWidth()+3)),rows=Math.max(1,(win.h-64)/(iconHeight()+2)),capacity=columns*rows;
        page(g,win,entries.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<entries.size();i++)
            icon(g,entries.get(i+win.page*capacity),win,x+(i%columns)*(iconWidth()+3),y+14+(i/columns)*(iconHeight()+2));
        button(g,win,x+w-105,win.y+win.h-22,105,label("new_file"),false,()->folderMenu(id,mx,my));
    }

    private void clip(GuiGraphics g,int x1,int y1,int x2,int y2){
        g.enableScissor((int)Math.floor(x1*overlayScale),(int)Math.floor(y1*overlayScale),
                (int)Math.ceil(x2*overlayScale),(int)Math.ceil(y2*overlayScale));
    }

    private final class NoteEditor extends MultiLineEditBox {
        NoteEditor(int x,int y,int w,int h){super(VantScreen.this.font,x,y,w,h,t("note_hint"),t("note"));}

        @Override public void renderWidget(GuiGraphics g,int mx,int my,float delta){
            if(!visible)return;
            g.fill(getX(),getY(),getX()+getWidth(),getY()+getHeight(),PANEL);
            g.renderOutline(getX(),getY(),getWidth(),getHeight(),isFocused()?GOLD:BORDER);
            clip(g,getX()+1,getY()+1,getX()+getWidth()-1,getY()+getHeight()-1);
            g.pose().pushPose();
            g.pose().translate(0,-scrollAmount(),0);
            renderContents(g,mx,my,delta);
            g.pose().popPose();
            g.disableScissor();
            renderDecorations(g);
        }
    }

    private void note(GuiGraphics g,Window win,String id,CompoundTag data){
        int x=win.x+9,y=win.y+26,w=win.w-18,h=win.h-54;
        if(win.note==null){
            win.note=new NoteEditor(x,y,w,h);
            win.note.setCharacterLimit(4000);
            win.note.setValue(data.getString("Text"));
        }
        win.note.setX(x);win.note.setY(y);win.note.setSize(w,h);
        win.note.render(g,mx,my,0);
        fields.add(new Field(win,win.note));
        button(g,win,x,win.y+win.h-23,w,label("save"),false,()->desk("edit",tag->{
            tag.putString("Id",id);tag.putString("Text",win.note.getValue());
        }));
    }

    private void gridButtons(GuiGraphics g,Window win,int x,int y,int w,int selected,java.util.function.IntConsumer choose){
        int span=(w-8)/3;
        for(int i=0;i<VantWorkspace.GRIDS.size();i++){
            int index=i;
            button(g,win,x+i%3*(span+4),y+i/3*20,span,VantWorkspace.GRIDS.get(i).label(),selected==i,()->choose.accept(index));
        }
    }

    private void changeGrid(Window win,VantWorkspace.Grid grid){
        if(grid.equals(win.grid))return;
        byte[] result=VantWorkspace.blank(grid);
        int width=Math.min(grid.width(),win.grid.width());
        for(int y=0;y<Math.min(grid.height(),win.grid.height());y++)
            System.arraycopy(win.art,y*win.grid.width(),result,y*grid.width(),width);
        win.grid=grid;
        win.art=result;
    }

    private void picture(GuiGraphics g,Window win,String id,CompoundTag data,boolean editing){
        int x=win.x+10,y=win.y+28;
        if(win.art==null){
            win.grid=VantWorkspace.Grid.read(data);
            byte[] stored=data.getByteArray("Pixels");
            win.art=VantWorkspace.validPixels(stored,win.grid)?stored:VantWorkspace.blank(win.grid);
        }
        int pixel=Math.max(1,Math.min((win.w-127)/win.grid.width(),(win.h-57)/win.grid.height()));
        int canvasW=pixel*win.grid.width(),canvasH=pixel*win.grid.height();
        drawArt(g,win.art,win.grid,x,y,pixel,true,255);
        g.renderOutline(x-1,y-1,canvasW+2,canvasH+2,GOLD);
        int sx=x+canvasW+11,sw=win.x+win.w-sx-8;
        if(editing){
            hits.add(new Hit(win,x,y,canvasW,canvasH,()->{
                stroke=new PaintStroke(win,x,y,pixel);
                win.lastPixel=-1;
                markPaint(mx,my);
            }));
            button(g,win,sx,y,sw,label("grid_size",win.grid.label()),false,()->
                    showForm(new Form("grid",label("select_grid"),new Tile(id,"picture",data.getString("Name"),""),"")));
            int step=Math.max(6,Math.min(16,(sw-3)/8));
            for(int i=0;i<INKS.length;i++){
                int color=i,px=sx+(i%8)*step,py=y+18+(i/8)*12;
                g.fill(px,py,px+step-2,py+10,INKS[i]);
                g.renderOutline(px-1,py-1,step,12,ink==i?PALE:BORDER);
                hits.add(new Hit(win,px,py,step-1,11,()->ink=color));
            }
            int top=y+44;
            for(var item:Tool.values()){
                button(g,win,sx,top,sw,label(item.name().toLowerCase(java.util.Locale.ROOT)),tool==item,()->tool=item);
                top+=15;
            }
            button(g,win,x,win.y+win.h-23,Math.min(97,canvasW),label("save"),false,()->desk("edit",tag->{
                tag.putString("Id",id);tag.putByteArray("Pixels",win.art.clone());
                tag.putInt("Width",win.grid.width());tag.putInt("Height",win.grid.height());
            }));
        }else{
            button(g,win,sx,y,sw,label("edit_picture"),false,()->{
                if(view.getCompound("LockedApps").getBoolean("paint"))showLogin("paint");
                else openRaw("draw-"+id);
            });
        }
        button(g,win,sx,win.y+win.h-23,sw,label("wallpaper"),false,()->desk("wallpaper",tag->tag.putString("Id",id)));
    }

    private void drawArt(GuiGraphics g,byte[] pixels,VantWorkspace.Grid grid,int x,int y,int step,boolean checker,int alpha){
        int w=grid.width();
        for(int i=0;i<pixels.length;i++){
            int px=x+(i%w)*step,py=y+(i/w)*step, index=pixels[i];
            if(index>=0){
                int color=(INKS[index]&0xFFFFFF)|(alpha<<24);
                g.fill(px,py,px+step,py+step,color);
            }else if(checker){
                g.fill(px,py,px+step,py+step,((i%w+i/w)&1)==0?0xFF40373B:0xFF282329);
            }
        }
    }

    private void markPaint(double px,double py){
        if(stroke==null)return;
        int col=(int)Math.floor((px-stroke.x())/stroke.size()),row=(int)Math.floor((py-stroke.y())/stroke.size());
        var win=stroke.window();
        int w=win.grid.width(),h=win.grid.height();
        if(col<0||row<0||col>=w||row>=h){win.lastPixel=-1;return;}
        int target=row*w+col;
        if(win.lastPixel==target)return;
        int previous=win.lastPixel;
        win.lastPixel=target;
        if(tool==Tool.PICKER){
            if(win.art[target]>=0)ink=win.art[target];
            return;
        }
        int x0=previous<0?col:previous%w,y0=previous<0?row:previous/w;
        int length=Math.max(1,Math.max(Math.abs(col-x0),Math.abs(row-y0)));
        for(int n=0;n<=length;n++){
            int xx=Math.round(x0+(col-x0)*n/(float)length),yy=Math.round(y0+(row-y0)*n/(float)length);
            if(tool==Tool.SPRAY){
                var rng=java.util.concurrent.ThreadLocalRandom.current();
                for(int dot=0;dot<4;dot++)paintCell(win,xx+rng.nextInt(-2,3),yy+rng.nextInt(-2,3),ink);
            }else{
                int radius=tool==Tool.PENCIL?0:1;
                for(int dy=-radius;dy<=radius;dy++)for(int dx=-radius;dx<=radius;dx++)
                    if(Math.abs(dx)+Math.abs(dy)<=radius)paintCell(win,xx+dx,yy+dy,tool==Tool.ERASER?-1:ink);
            }
        }
    }

    private static void paintCell(Window win,int x,int y,int color){
        if(x>=0&&y>=0&&x<win.grid.width()&&y<win.grid.height())win.art[y*win.grid.width()+x]=(byte)color;
    }

    private void inspect(GuiGraphics g,Window win){
        var drive=view.getCompound("Inspect");
        int x=win.x+10,y=win.y+27,w=win.w-20;
        if(!drive.getString("Mount").equals(inspected)){text(g,label("reading_disc"),x,y,DIM,w);return;}
        text(g,drive.getString("Name"),x,y,GOLD,w);
        if(drive.getBoolean("Credit")){
            text(g,label("disk_value",drive.getInt("Value")),x,y+16,PALE,w);
            return;
        }
        text(g,label("disk_size",drive.getInt("Size"),Vant.MAX_SIZE),x,y+16,PALE,w);
        var contents=new ArrayList<String>();
        for(Tag raw:drive.getList("Files",Tag.TAG_COMPOUND)){
            var file=(CompoundTag)raw;
            contents.add(folderName(file.getString("Folder"))+" / "+file.getString("Name"));
        }
        for(Tag raw:drive.getList("Products",Tag.TAG_STRING))contents.add("+ "+productName(raw.getAsString()));
        if(contents.isEmpty())text(g,label("blank_disc"),x,y+32,DIM,w);
        int cap=Math.max(1,(win.h-83)/12);
        page(g,win,contents.size(),cap);
        for(int i=0;i<cap&&i+win.page*cap<contents.size();i++)text(g,contents.get(i+win.page*cap),x,y+32+i*12,PALE,w);
    }

    private void launch(Tile tile){
        if(tile.kind().equals("app"))open(tile.id());
        else if(tile.kind().equals("system"))openRaw("terminal_info");
        else if(tile.kind().equals("disc")){
            inspected=tile.id();
            send("inspect",tag->tag.putString("Id",inspected));
            openRaw("inspect");
        }else openRaw("file-"+tile.id());
    }

    private void folderMenu(String parent,int x,int y){
        screenMenu(x,y,List.of(new Entry(label("new_folder"),()->createFile("folder",parent)),
                new Entry(label("new_note"),()->createFile("note",parent)),
                new Entry(label("new_picture"),()->createFile("picture",parent))));
    }

    private void tileMenu(Tile tile,int x,int y){
        var entries=new ArrayList<Entry>();
        entries.add(new Entry(label("open_file"),()->launch(tile)));
        if(tile.kind().equals("system")){
            screenMenu(x,y,entries);
            return;
        }
        if(!tile.kind().equals("disc"))
            entries.add(new Entry(label("rename"),()->showForm(new Form("rename",label("rename"),tile,tile.parent()))));
        if(tile.kind().equals("app")){
            entries.add(new Entry(label("properties"),()->showForm(new Form("properties",label("properties"),tile,""))));
            entries.add(new Entry(label("set_app_password"),()->passwordForm(tile)));
        }else{
            if(!tile.parent().isEmpty())entries.add(new Entry(label("move_root"),()->move(tile,"")));
            if(tile.kind().equals("picture"))entries.add(new Entry(label("wallpaper"),()->desk("wallpaper",tag->tag.putString("Id",tile.id()))));
            entries.add(new Entry(label("to_trash"),()->askDelete(tile)));
        }
        screenMenu(x,y,entries);
    }

    private void screenMenu(int x,int y,List<Entry> entries){
        clearInputFocus();
        context=new Menu(Math.clamp(x,left,right-151),Math.clamp(y,top+22,bottom-18-entries.size()*17),entries);
    }

    private void drawContext(GuiGraphics g){
        var menu=context;
        int x=menu.x(),y=menu.y(),h=menu.entries().size()*17+4;
        g.fill(x+3,y+3,x+153,y+h+3,0xA0000000);
        g.fill(x,y,x+151,y+h,PANEL);
        g.renderOutline(x,y,151,h,GOLD);
        for(int i=0;i<menu.entries().size();i++){
            var entry=menu.entries().get(i);
            int py=y+2+i*17;
            if(mx>=x&&mx<x+151&&my>=py&&my<py+17)g.fill(x+1,py,x+150,py+17,TITLE);
            text(g,entry.label(),x+6,py+4,PALE,140);
        }
    }

    private void move(Tile tile,String parent){
        if(tile.kind().equals("app")||tile.kind().equals("system")||tile.parent().equals(parent))return;
        Consumer<CompoundTag> fill=tag->{tag.putString("Id",tile.id());tag.putString("Parent",parent);};
        if(tile.kind().equals("disc"))send("move_cd",fill);
        else desk("relocate",fill);
    }

    private long veotRemaining(String key){
        return Math.max(0,view.getLong(key)-(Util.getMillis()-syncedAt)/50);
    }

    private void veotDispatch(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+27,w=win.w-20;
        String code=view.getString("Code");
        text(g,label("veot_destination"),x,y,GOLD,w);
        if(view.getBoolean("Broken")){
            wrap(g,label("veot_broken"),x,y+21,w,3,RED);
            return;
        }
        if(view.getBoolean("Called")){
            text(g,code,x,y+19,PALE,w);
            boolean arrived=view.getBoolean("Arrived");
            text(g,label(arrived?"veot_accept_time":"veot_wait_time",
                    time(veotRemaining(arrived?"AcceptTicks":"WaitTicks"))),x,y+36,GOLD,w);
            wrap(g,label(arrived?"veot_zone_hint":"veot_return_hint"),x,y+53,w,4,DIM);
            if(arrived)button(g,win,x,win.y+win.h-23,w,label("veot_confirm_group"),true,()->send("veot_transfer",tag->{}));
            return;
        }
        var input=input(g,win,"veot_code",x,y+15,w,"UESC-XXX-XXX",12);
        if(!win.inputs.containsKey("veot_code_init")){
            input.setValue(code);
            win.inputs.put("veot_code_init",input);
        }
        String proposed=input.getValue().strip().toUpperCase(java.util.Locale.ROOT);
        boolean selected=!code.isEmpty()&&code.equals(proposed);
        button(g,win,x,y+35,w,label("veot_set_code"),false,()->send("veot_code",tag->tag.putString("Code",proposed)));
        text(g,label(selected&&view.getBoolean("Calibrated")?"veot_calibrated":"veot_needs_connection"),x,y+56,DIM,w);
        if(selected&&view.getBoolean("Calibrated"))
            button(g,win,x,win.y+win.h-23,w,label("veot_call"),true,()->send("veot_call",tag->{}));
        else button(g,win,x,win.y+win.h-23,w,label("veot_connect"),false,()->open("veot_connect"));
    }

    private void veotConnect(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+25,w=win.w-20;
        var target=view.getIntArray("Signal");
        if(view.getBoolean("Broken")||target.length!=3){
            text(g,label(view.getBoolean("Broken")?"veot_broken":"veot_need_code"),x,y+6,RED,w);
            return;
        }
        int graphH=Math.clamp(win.h-132,28,90);
        text(g,view.getString("Code"),x,y,GOLD,w);
        int gy=y+13,span=(w-8)/3;
        g.fill(x,gy,x+w,gy+graphH,BLACK);
        g.renderOutline(x,gy,w,graphH,BORDER);
        for(int by=gy+6;by<gy+graphH;by+=6)g.hLine(x+1,x+w-2,by,0x36694929);
        for(int bx=x+12;bx<x+w-1;bx+=12)g.vLine(bx,gy+1,gy+graphH-2,0x36694929);
        plot(g,target,x+2,gy+2,w-4,graphH-4,DIM,true);
        plot(g,veotTune,x+2,gy+2,w-4,graphH-4,GOLD,false);
        boolean holding=view.getLong("Calibration")>0;
        boolean calibrated=view.getBoolean("Calibrated");
        int rowY=gy+graphH+7;
        if(!holding&&!calibrated){
            String[] labels={"veot_frequency","veot_phase","veot_gain"};
            for(int i=0;i<3;i++){
                int index=i,sx=x+i*(span+4);
                int max=Veot.LIMITS[i]-1;
                g.fill(sx,rowY,sx+span,rowY+18,BLACK);
                g.renderOutline(sx,rowY,span,18,BORDER);
                g.fill(sx+1,rowY+14,sx+1+(span-2)*veotTune[i]/max,rowY+17,GOLD);
                text(g,label(labels[i],veotTune[i]),sx+4,rowY+3,PALE,span-7);
                hits.add(new Hit(win,sx,rowY,span,18,()->{
                    veotSlider=new VeotSlider(index,sx,span);
                    setVeotSlider(mx);
                }));
            }
            text(g,label("veot_match_hint"),x,rowY+24,DIM,w);
            button(g,win,x,win.y+win.h-23,w,label("veot_lock_signal"),true,
                    ()->send("veot_tune",tag->tag.putIntArray("Values",veotTune.clone())));
        }else if(holding){
            long left=veotRemaining("Calibration");
            text(g,label("veot_stabilizing",time(left)),x,rowY+5,GOLD,w);
            g.fill(x,rowY+19,x+w,rowY+26,BLACK);
            g.fill(x,rowY+19,x+(int)((Veot.HOLD_TICKS-left)*w/Veot.HOLD_TICKS),rowY+26,GOLD);
            g.renderOutline(x,rowY+19,w,7,BORDER);
        }else{
            text(g,label("veot_calibrated"),x,rowY+5,GOLD,w);
            button(g,win,x,win.y+win.h-23,w,label("veot_send"),false,()->open("veot_send"));
        }
    }

    private void setVeotSlider(int x){
        var slider=veotSlider;
        int maximum=Veot.LIMITS[slider.index()]-1;
        veotTune[slider.index()]=Math.clamp(Math.round((x-slider.x())*maximum/(float)Math.max(1,slider.width()-1)),0,maximum);
    }

    private static void plot(GuiGraphics g,int[] values,int x,int y,int w,int h,int color,boolean dashed){
        int prior=y+h/2;
        for(int i=0;i<w;i++){
            double position=i/(double)Math.max(1,w-1);
            double angle=2*Math.PI*(position*(1.15+values[0]*.155)+values[1]/(double)Veot.LIMITS[1]);
            double height=Math.sin(angle)*(.24+values[2]*.039)+.14*Math.sin(angle*2.7+.3);
            int next=y+h/2+(int)Math.round(height*h*.51);
            if(i>0&&(!dashed||i%8<5))g.vLine(x+i,Math.min(prior,next)-1,Math.max(prior,next)+1,color);
            prior=next;
        }
    }

    private void veotPublic(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+26,w=win.w-20;
        button(g,win,x,y,(w-5)/2,label("veot_pinned"),win.viewTab==0,()->{win.viewTab=0;win.note=null;win.page=0;});
        button(g,win,x+(w+5)/2,y,(w-5)/2,label("veot_notes"),win.viewTab==1,()->{win.viewTab=1;win.note=null;win.page=0;});
        boolean pinned=win.viewTab==0;
        String value=view.getString(pinned?"Pinned":"Public");
        if(pinned&&!view.getBoolean("Creative")){
            List<FormattedCharSequence> lines=font.split(Component.literal(value),w);
            int capacity=Math.max(1,(win.h-77)/12);
            page(g,win,lines.size(),capacity);
            if(lines.isEmpty())text(g,label("veot_empty_codes"),x,y+25,DIM,w);
            for(int i=0;i<capacity&&i+win.page*capacity<lines.size();i++)
                g.drawString(font,lines.get(i+win.page*capacity),x,y+23+i*12,PALE,false);
            button(g,win,x+w-103,win.y+win.h-23,103,label("veot_copy_text"),false,()->minecraft.keyboardHandler.setClipboard(value));
            return;
        }
        int h=win.h-75;
        if(win.note==null){
            win.note=new NoteEditor(x,y+21,w,h);
            win.note.setCharacterLimit(4000);
            win.note.setValue(value);
        }
        win.note.setX(x);win.note.setY(y+21);win.note.setSize(w,h);
        win.note.render(g,mx,my,0);
        fields.add(new Field(win,win.note));
        button(g,win,x,win.y+win.h-23,w,label("save"),false,
                ()->send(pinned?"veot_pinned":"veot_public",tag->tag.putString("Text",win.note.getValue())));
    }

    private void veotSettings(GuiGraphics g,Window win){
        if(!view.getBoolean("Creative"))return;
        int x=win.x+10,y=win.y+25,w=win.w-20,span=(w-4)/2;
        button(g,win,x,y,span,label("veot_general"),win.viewTab==0,()->win.viewTab=0);
        button(g,win,x+span+4,y,span,label("veot_zone"),win.viewTab==1,()->win.viewTab=1);
        y+=22;
        int[] zone=view.getIntArray("Zone");
        if(zone.length!=6)return;
        var name=edit(win,"veot_name",label("veot_name"),40);
        var wait=edit(win,"veot_wait",label("veot_wait_setting"),5);
        var accept=edit(win,"veot_accept",label("veot_accept_setting"),5);
        var failure=edit(win,"veot_failure",label("veot_failure_setting"),5);
        if(!win.inputs.containsKey("veot_settings_init")){
            name.setValue(view.getString("Name"));
            wait.setValue(Integer.toString(view.getInt("Wait")));
            accept.setValue(Integer.toString(view.getInt("Accept")));
            failure.setValue(Integer.toString(view.getInt("Failure")));
            win.inputs.put("veot_settings_init",name);
            for(int i=0;i<6;i++)edit(win,"veot_zone"+i,"",4).setValue(Integer.toString(zone[i]));
        }
        if(win.viewTab==0){
            input(g,win,"veot_name",x,y,w,label("veot_name"),40);
            String[] labels={"veot_wait_setting","veot_accept_setting","veot_failure_setting"};
            String[] keys={"veot_wait","veot_accept","veot_failure"};
            int slot=(w-8)/3;
            for(int i=0;i<3;i++){
                int fieldX=x+i*(slot+4);
                text(g,label(labels[i]),fieldX,y+23,DIM,slot);
                input(g,win,keys[i],fieldX,y+34,slot,"",5);
            }
            text(g,label("veot_failure_hint"),x,y+53,DIM,w);
            button(g,win,x,y+66,span,label("veot_all_codes"),false,()->openRaw("veot_codes"));
            button(g,win,x+span+4,y+66,span,label("journal"),false,()->openRaw("veot_log"));
            button(g,win,x,y+84,span,label("veot_repair"),false,()->send("veot_repair",tag->{}));
        }else{
            text(g,label("veot_zone_hint_settings"),x,y,DIM,w);
            int slot=(w-93)/3;
            for(int row=0;row<2;row++){
                int start=row*3, yy=y+19+row*21;
                for(int col=0;col<3;col++)
                    input(g,win,"veot_zone"+(start+col),x+col*(slot+3),yy,slot,"XYZ".substring(col,col+1),4);
                button(g,win,x+w-83,yy,83,label(row==0?"veot_corner_a":"veot_corner_b"),false,()->{
                    int[] here=view.getIntArray("Here");
                    if(here.length==3)for(int col=0;col<3;col++)
                        win.inputs.get("veot_zone"+(start+col)).setValue(Integer.toString(here[col]));
                });
            }
        }
        button(g,win,x+w-90,win.y+win.h-23,90,label("save"),true,()->{
            int[] next=new int[6];
            try{
                for(int i=0;i<6;i++)next[i]=Integer.parseInt(win.inputs.get("veot_zone"+i).getValue().strip());
                int wSeconds=Integer.parseInt(wait.getValue().strip());
                int aSeconds=Integer.parseInt(accept.getValue().strip());
                int bSeconds=Integer.parseInt(failure.getValue().strip());
                send("veot_config",tag->{
                    tag.putString("Name",name.getValue());tag.putInt("Wait",wSeconds);tag.putInt("Accept",aSeconds);
                    tag.putInt("Failure",bSeconds);tag.putIntArray("Zone",next);
                });
            }catch(NumberFormatException error){announce("veot_bad_settings");}
        });
    }

    private void veotCodes(GuiGraphics g,Window win){
        if(!view.getBoolean("Creative"))return;
        int x=win.x+10,y=win.y+26,w=win.w-20;
        var codes=view.getList("Codes",Tag.TAG_STRING);
        if(codes.isEmpty())text(g,label("veot_empty_codes"),x,y,DIM,w);
        int capacity=Math.max(1,(win.h-53)/17);
        page(g,win,codes.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<codes.size();i++){
            String code=codes.getString(i+win.page*capacity);
            button(g,win,x,y+i*17,w,code,false,()->{
                minecraft.keyboardHandler.setClipboard(code);
                announce("code_copied");
            });
        }
    }

    private void veotLog(GuiGraphics g,Window win){
        if(!view.getBoolean("Creative"))return;
        int x=win.x+10,y=win.y+26,w=win.w-20;
        var log=view.getList("Log",Tag.TAG_COMPOUND);
        if(log.isEmpty())text(g,label("empty_journal"),x,y,DIM,w);
        int capacity=Math.max(1,(win.h-53)/15);
        page(g,win,log.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<log.size();i++){
            var row=log.getCompound(i+win.page*capacity);
            String detail=row.getString("Detail");
            text(g,label("audit."+row.getString("Action"))+(detail.isEmpty()?"":"  "+detail),x,y+i*15,PALE,w-54);
            text(g,time(Math.max(0,view.getLong("Now")-row.getLong("Time"))),x+w-49,y+i*15,DIM,48);
        }
    }

    private void depart(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+27,w=win.w-18;
        text(g,label("path"),x,y,GOLD,w);
        EditBox route=input(g,win,"path",x,y+15,w,"",160);
        String path=route.getValue().strip();
        CompoundTag chosen=rows("Routes").stream().map(raw->(CompoundTag)raw)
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
            text(g,drive.getInt("Size")==0?label("blank_disc"):label("disk_size",drive.getInt("Size"),Vant.MAX_SIZE),dx,y+22,DIM,dw);
            if(drive.getInt("Size")>0)button(g,win,dx,y+40,dw,label("write"),false,()->{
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
    private static int blend(int first,int second,float mix){
        int r=Math.round((first>>16&255)*(1-mix)+(second>>16&255)*mix);
        int g=Math.round((first>>8&255)*(1-mix)+(second>>8&255)*mix);
        int b=Math.round((first&255)*(1-mix)+(second&255)*mix);
        return 0xFF000000|r<<16|g<<8|b;
    }

    private Window at(double x,double y){
        Window win=null;
        for(var candidate:windows.values())if(candidate.at(x,y))win=candidate;
        return win;
    }

    private TileTarget tileAt(Window win,double x,double y){
        for(int i=tileTargets.size()-1;i>=0;i--){
            var item=tileTargets.get(i);
            if(item.window()==win&&item.at(x,y))return item;
        }
        return null;
    }

    @Override public boolean mouseClicked(double x,double y,int button){
        x/=overlayScale;y/=overlayScale;
        mx=(int)x;my=(int)y;
        if(context!=null){
            Menu menu=context;
            context=null;
            if(button==0&&x>=menu.x()&&x<menu.x()+151&&y>=menu.y()+2){
                int index=((int)y-menu.y()-2)/17;
                if(index<menu.entries().size()){menu.entries().get(index).action().run();return true;}
            }
        }
        if(button!=0&&button!=1)return false;
        Window win=at(x,y);
        TileTarget tile=tileAt(win,x,y);
        if(button==1){
            if(view.getBoolean("Locked")||view.getBoolean("Admin")||veot())return true;
            if(tile!=null)tileMenu(tile.tile(),mx,my);
            else if(win!=null&&win.id.startsWith("file-")&&node(win.id.substring(5)).getString("Kind").equals("folder"))
                folderMenu(win.id.substring(5),mx,my);
            else if(win==null&&x>=left&&x<right&&y>=top+22&&y<bottom-16)folderMenu("",mx,my);
            return true;
        }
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
        if(tile!=null){
            draggingTile=tile.tile();
            startX=mx;startY=my;dragX=mx-tile.x();dragY=my-tile.y();moved=false;
            return true;
        }
        if(win!=null&&win.restore==null&&y<win.y+20){
            draggingWindow=win;
            dragX=(int)x-win.x;dragY=(int)y-win.y;
        }
        return true;
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button!=0)return false;
        x/=overlayScale;y/=overlayScale;dx/=overlayScale;dy/=overlayScale;
        if(resizeDrag!=null){
            var resize=resizeDrag;
            var win=resize.window();
            int minWidth=win.id.startsWith("draw-")?282:260;
            win.w=Math.clamp(resize.width()+(int)x-resize.startX(),minWidth,Math.max(minWidth,right-win.x));
            int minHeight=win.id.startsWith("draw-")?176:164;
            win.h=Math.clamp(resize.height()+(int)y-resize.startY(),minHeight,Math.max(minHeight,bottom-16-win.y));
            clamp(win);
            return true;
        }
        if(veotSlider!=null){setVeotSlider((int)x);return true;}
        if(stroke!=null){markPaint(x,y);return true;}
        if(draggingWindow!=null){
            draggingWindow.x=(int)x-dragX;draggingWindow.y=(int)y-dragY;
            clamp(draggingWindow);return true;
        }
        if(draggingTile!=null){
            if(Math.abs(x-startX)+Math.abs(y-startY)>=4)moved=true;
            if(moved&&draggingTile.parent().isEmpty()){
                icons.put(draggingTile.layout(),new Point(Math.clamp((int)x-dragX-left,4,right-left-iconWidth()),
                        Math.clamp((int)y-dragY-top,22,bottom-top-iconHeight()-17)));
            }
            return true;
        }
        return focused!=null&&focused.mouseDragged(x,y,button,dx,dy);
    }

    @Override public boolean mouseReleased(double x,double y,int button){
        if(button!=0)return false;
        x/=overlayScale;y/=overlayScale;
        draggingWindow=null;
        resizeDrag=null;
        veotSlider=null;
        if(stroke!=null){
            stroke.window().lastPixel=-1;stroke=null;return true;
        }
        if(draggingTile!=null){
            Tile source=draggingTile;
            draggingTile=null;
            if(!moved){launch(source);return true;}
            var win=at(x,y);
            TileTarget target=null;
            for(int i=tileTargets.size()-1;i>=0;i--){
                var item=tileTargets.get(i);
                if(item.window()==win&&!item.tile().equals(source)&&item.at(x,y)){
                    target=item;break;
                }
            }
            if(target!=null&&target.tile().id().equals("trash")&&target.tile().kind().equals("app")){
                icons.remove(source.layout());
                askDelete(source);
            }else if(target!=null&&target.tile().kind().equals("folder")){
                icons.remove(source.layout());
                move(source,target.tile().id());
            }else if(win!=null&&win.id.startsWith("file-")&&node(win.id.substring(5)).getString("Kind").equals("folder")){
                icons.remove(source.layout());
                move(source,win.id.substring(5));
            }else if(!source.parent().isEmpty()&&win==null)move(source,"");
            else if(source.parent().isEmpty()){
                Point point=icons.get(source.layout());
                if(point!=null&&!veot())send("layout",tag->{tag.putString("Icon",source.layout());
                    tag.putIntArray("Position",new int[]{point.x(),point.y()});});
            }
            return true;
        }
        return focused!=null&&focused.mouseReleased(x,y,button);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        double px=x/overlayScale,py=y/overlayScale;
        if(focused!=null&&focused.mouseScrolled(px,py,horizontal,vertical))return true;
        if(at(px,py)==null&&px>=left&&px<right&&py>=top+22&&py<bottom-16&&desktopRows>visibleDesktopRows){
            desktopWheel-=vertical;
            int scroll=(int)desktopWheel;
            desktopWheel-=scroll;
            desktopScroll=Math.clamp(desktopScroll+scroll,0,desktopRows-visibleDesktopRows);
            return true;
        }
        return false;
    }

    @Override public boolean charTyped(char value,int modifiers){return focused!=null&&focused.charTyped(value,modifiers);}
    @Override public boolean keyPressed(int code,int scan,int modifiers){
        if(code==256){
            if(context!=null){context=null;return true;}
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
