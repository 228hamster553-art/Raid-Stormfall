package dev.raidstormfall;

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
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
final class VantScreen extends Screen {
    static final int BLACK=0xFF100B08,PANEL=0xFF22160D,TITLE=0xFF3B2414,
            GOLD=0xFFFFBD68,PALE=0xFFFFD798,DIM=0xFFB88A5C,BORDER=0xFF966132,
            RED=0xFFFF6B50,RED_BG=0xFF4A2118;
    private static final int DESKTOP_W=600, DESKTOP_H=400;
    private static final int CALIBRATION_WIDTH=366, CALIBRATION_HEIGHT=336;
    private static final ResourceLocation CRT=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"textures/gui/vant_crt.png");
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
    private static final String[] MODES={"location","groups","upgrades","credit","firmware"};
    private static final Map<String,DesktopState> DESKTOPS=new LinkedHashMap<>();
    private static final Set<String> AUXILIARY=Set.of("terminal_info","journal","dispatch_zone","cart","vpft_link","vpft_upload",
            "veot_codes","veot_log","inspect","write");
    private final Map<String,Window> windows=new LinkedHashMap<>();
    private final Map<String,WindowState> pendingWindows=new LinkedHashMap<>();
    private boolean restored;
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
    private int calibrationX,calibrationY;
    private record VeotSlider(int index,int x,int width){}
    private String inspected="", waitingApp="";
    private final java.util.Set<String> adminFirmware=new java.util.LinkedHashSet<>();
    private boolean adminWallet,musicRepeat;
    private int musicVolume=55;
    private String track="";
    private final java.util.LinkedHashSet<String> musicQueue=new java.util.LinkedHashSet<>();
    private float overlayScale=1f;
    private byte[] lastMonitor=new byte[0];
    private net.minecraft.client.CameraType priorCamera;

    net.minecraft.core.BlockPos worldTerminalPos(){
        return view.contains("TerminalPos")?net.minecraft.core.BlockPos.of(view.getLong("TerminalPos")):null;
    }

    private boolean worldTerminal(){return worldTerminalPos()!=null;}
    private float zoomTarget,zoomCurrent;
    private Vec2 zoomFocus=VbotVisuals.MONITOR_CENTER;
    private Vec2 zoomFocusTarget=VbotVisuals.MONITOR_CENTER;
    private final VbotCursor monitorCursor=new VbotCursor();
    private long zoomUpdated;
    private double monitorAspect(){
        var window=minecraft.getWindow();
        return window.getWidth()/(double)Math.max(1,window.getHeight());
    }

    float monitorZoom(){
        long now=Util.getMillis();
        double seconds=Math.min(100,now-zoomUpdated)/1000d;
        zoomUpdated=now;
        float easing=(float)(1-Math.exp(-seconds*13));
        zoomCurrent=smoothMonitorValue(zoomCurrent,zoomTarget,easing);
        zoomFocus=new Vec2(
                smoothMonitorValue(zoomFocus.x,zoomFocusTarget.x,easing),
                smoothMonitorValue(zoomFocus.y,zoomFocusTarget.y,easing));
        return zoomCurrent;
    }

    private static float smoothMonitorValue(float current,float target,float easing){
        return Math.abs(target-current)<.002f?target:net.minecraft.util.Mth.lerp(easing,current,target);
    }

    Vec2 monitorFocus(){return zoomFocus;}

    private Vec2 monitorPointer(double x,double y){
        return VbotVisuals.pointer(worldTerminalPos(),2*x/width-1,2*y/height-1,monitorAspect(),zoomCurrent,zoomFocus);
    }

    private Vec2 desktopPointer(Vec2 uv){
        return new Vec2((left+uv.x*(right-left))*overlayScale,(top+uv.y*(bottom-top))*overlayScale);
    }

    private Vec2 worldPointer(double x,double y){
        return desktopPointer(monitorPointer(x,y));
    }

    private static boolean onMonitor(Vec2 point){
        return point.x>=0&&point.x<1&&point.y>=0&&point.y<1;
    }
    private long nextMonitorCapture;
    private byte[] uploadAudio;
    private int uploadOffset;
    private boolean choosingTrack;
    private int surfaceW,surfaceH;
    private Form dialog;
    private Menu context;
    private PaintStroke stroke;
    private int ink=7;
    private Tool tool=Tool.PENCIL;

    private String selectedDisk="",writeId="";
    private int startX,startY, dragX,dragY, adminMode, tick, left,top,right,bottom, mx,my;
    private long syncedAt,statusAt;
    private boolean moved, progressHidden;
    private boolean passive;
    private boolean closeSent;
    private long nextActivity;
    private long nextKeyTap;
    private int activityX=Integer.MIN_VALUE, activityY=Integer.MIN_VALUE;
    private CompoundTag lastWindowLayout=new CompoundTag();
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
    private record WindowState(String id,Bounds bounds,int page,int tab){}
    private record DesktopState(List<WindowState> windows,String folder,String inspected,int scroll,
                                String selectedDisk,String writeDisk){}

    private static final class Window {
        final String id;
        final Map<String,EditBox> inputs=new LinkedHashMap<>();
        int x,y,w,h,page,lastPixel=-1,gridIndex,viewTab;
        byte[] art;
        boolean zoneInitialized,zoneVisible;
        VantWorkspace.Grid grid;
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
    static int inkColor(int index){return INKS[index];}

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
        if(state.getBoolean("VbotEffect")){VbotFanAudio.effect(state);return;}
        if(state.getBoolean("EnergyWires")){EnergyStorageClient.wires(state);return;}
        if(state.getBoolean("StorageLever")){EnergyStorageClient.receive(state);return;}
        if(state.getBoolean("RecyclerHold")){PhysicalRecyclerClient.receive(state);return;}
        if(state.getBoolean("CellFitObserver")){VbotCellFitClient.observe(state);return;}
        if(state.getBoolean("CellFit")){VbotCellFitClient.receive(state);return;}
        if(state.getBoolean("KeyboardStep")){TerminalKeyboardPose.step(state);return;}
        if(state.hasUUID("KeyboardActor")){TerminalKeyboardPose.receive(state);return;}
        if(state.contains("KeyboardTarget")){
            var pos=net.minecraft.core.BlockPos.of(state.getLong("KeyboardTarget"));
            if(state.getBoolean("KeyboardCancel"))VbotVisuals.cancelKeyboard(pos);
            else VbotVisuals.keyboard(pos);
            return;
        }
        if(state.getBoolean("Open"))client.setScreen(new VantScreen(state));
        else if(client.screen instanceof VantScreen screen&&screen.view.getLong("Token")==state.getLong("Token")){
            if(state.getBoolean("Close")){
                screen.closeSent=true;
                client.setScreen(null);
            }
            else screen.update(state);
        }
    }

    @SubscribeEvent static void logout(ClientPlayerNetworkEvent.LoggingOut event){
        Vant.resetClientCatalog();
        VantAudioClient.clear();
        VbotVisuals.cleanMonitorTextures();
        DESKTOPS.clear();
    }

    private void update(CompoundTag state){
        String routeKey=state.getBoolean("Veot")?"Code":"DispatchPath";
        boolean codeChanged=view!=null&&!view.getString(routeKey).equals(state.getString(routeKey));
        if(state.getBoolean("Calibration")&&state.getString("Page").equals("game")&&(view==null||!view.getString("Page").equals("game"))){
            calibrationX=0;
            calibrationY=0;
        }
        view=state;
        if(view.getBoolean("Calibration")){
            syncedAt=Util.getMillis();
            var notice=state.getString("Status");
            if(!notice.isEmpty()){status=notice;statusAt=syncedAt;}
            return;
        }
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
        if(message.equals("file_moved")||message.equals("device_moved")||message.equals("firmware_installed"))
            windows.keySet().removeIf(id->(id.startsWith("file-")||id.startsWith("draw-"))&&node(id.substring(5)).isEmpty());
        if(message.equals("desktop_saved"))for(var window:windows.values())
            if(window.id.startsWith("file-"))window.art=null;
        if(!state.getCompound("LockedApps").getBoolean("disks")&&drive(selectedDisk).isEmpty())selectedDisk="";
        if(width>0)updateDialogs(message);
        if(message.equals("unlocked")&&!waitingApp.isEmpty()){
            String app=waitingApp;
            waitingApp="";
            windows.remove("workspace_form");
            if(width>0){
                if(app.equals("desktop"))restoreDesktop();
                else{
                    openRaw(app);
                    if(app.equals("disks")&&pendingWindows.containsKey("write")&&canRestore("write"))openRaw("write");
                }
            }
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
            adminProducts.clear();adminFirmware.clear();groups.clear();adminWallet=false;selectedGroup="";selectedLocation="";
        }
    }

    @Override protected void init(){
        placeDesktop();
        if(view.getBoolean("Calibration")){
            restoreDesktop();
            return;
        }
        if(view.getBoolean("Admin")&&windows.isEmpty())open("editor");
        if(view.getBoolean("Locked")&&windows.isEmpty())showLogin("desktop");
        else restoreDesktop();
        windows.values().forEach(this::clamp);
        updateDialogs(view.getString("Status"));
    }
    private Bounds relative(Bounds value){
        return value==null?null:new Bounds(value.x-left,value.y-top,value.w,value.h);
    }

    private Bounds absolute(Bounds value){
        return value==null?null:new Bounds(value.x+left,value.y+top,value.w,value.h);
    }

    @Override public void removed(){
        if(worldTerminal())closeSession();
        if(priorCamera!=null&&minecraft!=null){minecraft.options.setCameraType(priorCamera);priorCamera=null;}
        if(worldTerminal()){
            monitorCursor.restore();
            VbotMonitorCapture.clearLocal();
        }
        super.removed();
        String key=view.getString("DesktopId");
        if(key.isEmpty()||!restored)return;
        var saved=desktopState();
        DESKTOPS.remove(key);
        DESKTOPS.put(key,saved);
        while(DESKTOPS.size()>32)DESKTOPS.remove(DESKTOPS.keySet().iterator().next());
    }

    private DesktopState desktopState(){
        var states=new ArrayList<>(pendingWindows.values());
        for(var window:windows.values()){
            String id=window.id;
            if(!(VantWorkspace.APPS.contains(id)||Veot.APPS.contains(id)||AUXILIARY.contains(id)
                    ||id.startsWith("file-")||id.startsWith("draw-")||CalibrationConsole.window(id)))continue;
            states.removeIf(saved->saved.id.equals(id));
            states.add(new WindowState(id,relative(new Bounds(window.x,window.y,window.w,window.h)),
                    window.page,window.viewTab));
        }
        return new DesktopState(List.copyOf(states),folder,inspected,desktopScroll,selectedDisk,writeId);
    }

    private CompoundTag encodeDesktop(){
        var state=desktopState();
        var layout=new CompoundTag();
        var list=new ListTag();
        for(var entry:state.windows){
            var row=new CompoundTag();
            row.putString("Id",entry.id);
            row.putInt("X",entry.bounds.x);
            row.putInt("Y",entry.bounds.y);
            row.putInt("Width",entry.bounds.w);
            row.putInt("Height",entry.bounds.h);
            row.putInt("Page",entry.page);
            row.putInt("Tab",entry.tab);
            list.add(row);
        }
        layout.put("Windows",list);
        if(state.folder!=null)layout.putString("Folder",state.folder);
        layout.putString("Inspected",state.inspected);
        layout.putString("SelectedDisk",state.selectedDisk);
        layout.putString("WriteDisk",state.writeDisk);
        layout.putInt("Scroll",state.scroll);
        layout.putIntArray("SignalSliders",veotTune.clone());
        layout.putString("Product",product);
        var order=new ListTag();
        for(String item:cart)order.add(StringTag.valueOf(item));
        layout.put("Cart",order);
        return layout;
    }

    private static DesktopState decodeDesktop(CompoundTag layout){
        var windows=new ArrayList<WindowState>();
        for(Tag raw:layout.getList("Windows",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)raw;
            var bounds=new Bounds(row.getInt("X"),row.getInt("Y"),row.getInt("Width"),row.getInt("Height"));
            windows.add(new WindowState(row.getString("Id"),bounds,row.getInt("Page"),row.getInt("Tab")));
        }
        return new DesktopState(List.copyOf(windows),layout.contains("Folder",Tag.TAG_STRING)?layout.getString("Folder"):null,
                layout.getString("Inspected"),layout.getInt("Scroll"),layout.getString("SelectedDisk"),layout.getString("WriteDisk"));
    }

    private void restoreDesktop(){
        if(restored||view.getBoolean("Locked")||view.getBoolean("Admin"))return;
        restored=true;
        var layout=view.getCompound("WindowLayout");
        var saved=layout.contains("Windows",Tag.TAG_LIST)?decodeDesktop(layout):passive?null:DESKTOPS.get(view.getString("DesktopId"));
        if(saved==null)return;
        folder=saved.folder;
        inspected=saved.inspected;
        desktopScroll=saved.scroll;
        selectedDisk=saved.selectedDisk;
        writeId=saved.writeDisk;
        var sliders=layout.getIntArray("SignalSliders");
        if(sliders.length==veotTune.length)System.arraycopy(sliders,0,veotTune,0,veotTune.length);
        product=layout.getString("Product");
        for(Tag item:layout.getList("Cart",Tag.TAG_STRING))cart.add(item.getAsString());
        for(var window:saved.windows){
            String app=window.id.equals("write")?"disks":window.id;
            if(view.getCompound("LockedApps").getBoolean(app)){
                pendingWindows.put(window.id,window);
            }else if(canRestore(window.id))restoreWindow(window);
        }
        if(windows.containsKey("inspect"))send("inspect",tag->tag.putString("Id",inspected));
    }

    private boolean canRestore(String id){
        if(view.getBoolean("Calibration"))return id.equals(CalibrationConsole.APP)||!calibrationModule(id).isEmpty();
        if(id.equals("veot_settings")||id.equals("veot_codes")||id.equals("veot_log"))return view.getBoolean("Creative");
        if(id.equals("vpft_link")||id.equals("vpft_upload"))return view.getBoolean("VpftLinked");
        if(id.equals("write"))return !drive(writeId).isEmpty();
        if(id.equals("inspect"))return rows("DiskIcons").stream().anyMatch(raw->((CompoundTag)raw).getString("Mount").equals(inspected));
        if(id.startsWith("draw-")||id.startsWith("file-"))return !node(id.substring(5)).isEmpty();
        if(id.equals("journal")||id.equals("dispatch_zone"))return !view.getCompound("LockedApps").getBoolean("settings");
        if(id.equals("cart"))return !view.getCompound("LockedApps").getBoolean("shop");
        return true;
    }

    private void restoreWindow(WindowState state){
        var b=absolute(state.bounds);
        var window=new Window(state.id,b.x,b.y,b.w,b.h);
        window.page=state.page;
        window.viewTab=state.tab;
        clamp(window);
        windows.put(state.id,window);
    }

    private boolean veot(){return view.getBoolean("Veot");}

    private void placeDesktop(){
        overlayScale=Math.max(.15f,Math.min(width*.60f/DESKTOP_W,height*.74f/DESKTOP_H));
        surfaceW=Math.round(width/overlayScale);
        surfaceH=Math.round(height/overlayScale);
        int desktopW=veot()?455:DESKTOP_W,desktopH=veot()?310:DESKTOP_H;
        left=(surfaceW-desktopW)/2;
        right=left+desktopW;
        top=(surfaceH-desktopH)/2;
        bottom=top+desktopH;
    }

    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta){}
    @Override public void tick(){
        tick++;
        for(int i=0;i<4&&uploadAudio!=null;i++){
            int next=Math.min(uploadAudio.length,uploadOffset+VantTrackFiles.CHUNK), start=uploadOffset;
            byte[] chunk=java.util.Arrays.copyOfRange(uploadAudio,start,next);
            send("track_upload",tag->{tag.putInt("Offset",start);tag.putByteArray("Chunk",chunk);});
            uploadOffset=next;
            if(next==uploadAudio.length)uploadAudio=null;
        }
        if(tick%5==0&&worldTerminal()&&restored&&!view.getBoolean("Locked")){
            var layout=encodeDesktop();
            if(!layout.equals(lastWindowLayout)){
                lastWindowLayout=layout;
                send("windows",tag->tag.put("WindowLayout",layout));
            }
        }
        if(tick%20==0&&!view.getBoolean("Admin"))send("sync",tag->{});
    }

    private void keyTap(){
        if(!worldTerminal()||Util.getMillis()<nextKeyTap)return;
        nextKeyTap=Util.getMillis()+85;
        send("key_tap",tag->{});
    }

    private void noteActivity(){
        if(!worldTerminal()||Util.getMillis()<nextActivity)return;
        nextActivity=Util.getMillis()+750;
        send("activity",tag->{});
    }

    @Override public void onClose(){
        closeSession();
        super.onClose();
    }

    private void closeSession(){
        if(closeSent||passive||minecraft==null||minecraft.getConnection()==null
                ||!minecraft.getConnection().getConnection().isConnected())return;
        closeSent=true;
        send("close",tag->{if(worldTerminal()&&restored&&!view.getBoolean("Locked"))tag.put("WindowLayout",encodeDesktop());});
    }

    private void send(String action,Consumer<CompoundTag> fill){
        if(passive)return;
        var tag=new CompoundTag();
        tag.putLong("Token",view.getLong("Token"));
        tag.putString("Action",action);
        if(view.getBoolean("Calibration")){
            tag.putBoolean("Calibration",true);
            tag.putLong("Console",view.getLong("TerminalPos"));
        }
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
            if(message.equals("scanned")||message.equals("written")||message.equals("file_copied")||message.equals("file_moved")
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
        if(view.getBoolean("Calibration")){
            openRaw(id);
            if(id.equals(CalibrationConsole.APP)){
                if(!view.getString("Page").equals("game"))send("begin",tag->{});
            }else{
                var module=calibrationModule(id);
                if(!module.isEmpty())inspectCalibration(module);
            }
            return;
        }
        if(VantWorkspace.APPS.contains(id)&&view.getCompound("Protected").getBoolean(id)&&!windows.containsKey(id)){
            showLogin(id);
            return;
        }
        if(VantWorkspace.APPS.contains(id)&&!windows.containsKey(id))
            send("open_app",tag->tag.putString("Id",id));
        openRaw(id);
    }

    private void openRaw(String id){
        var pending=pendingWindows.remove(id);
        if(pending!=null&&canRestore(id))restoreWindow(pending);
        var win=windows.remove(id);
        if(win==null){
            int offset=windows.size()%4*11;
            boolean compact=id.equals("progress")||id.equals("result");
            boolean form=id.equals("workspace_form");
            int w=Math.min(compact?240:form?280:id.equals("editor")?340:320,right-left-12);
            int h=Math.min(compact?100:form?148:id.equals("editor")?206:200,bottom-top-39);
            int y=compact?top+24:top+30+offset;
            win=new Window(id,(left+right-w)/2+(compact?0:offset),y,w,h);
        }
        windows.put(id,win);
        clamp(win);
    }

    private void clamp(Window win){
        if(win.id.equals(CalibrationConsole.APP)){
            win.w=Math.max(win.w,CALIBRATION_WIDTH);
            win.h=Math.max(win.h,CALIBRATION_HEIGHT);
        }
        win.w=Math.min(win.w,right-left);
        win.h=Math.min(win.h,bottom-top-38);
        win.x=Math.clamp(win.x,left,right-win.w);
        win.y=Math.clamp(win.y,top+22,bottom-16-win.h);
    }

    static void drawTerminalBackdrop(Minecraft client,GuiGraphics g,int width,int height,float delta){
        if(client.level!=null&&client.options.getMenuBackgroundBlurriness()>0){
            g.flush();
            com.mojang.blaze3d.systems.RenderSystem.disableDepthTest();
            try{
                client.gameRenderer.processBlurEffect(delta);
            }finally{
                client.getMainRenderTarget().bindWrite(false);
            }
        }
        g.fillGradient(0,0,width,height,0x38170f0a,0x551b120c);
        g.flush();
    }

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float delta){
        if(!worldTerminal()){
            drawTerminalBackdrop(minecraft,g,width,height,delta);
            renderPanel(g,mouseX,mouseY);
            return;
        }
        if(priorCamera==null){
            priorCamera=minecraft.options.getCameraType();
            minecraft.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
        }
        var point=monitorPointer(mouseX,mouseY);
        boolean overMonitor=onMonitor(point);
        if(overMonitor&&(mouseX!=activityX||mouseY!=activityY))noteActivity();
        activityX=mouseX;
        activityY=mouseY;
        monitorCursor.setVisibleOnMonitor(minecraft.getWindow().getWindow(),overMonitor);
        g.flush();
        VbotMonitorCapture.bindWorkspace(minecraft);
        try{
            var mouse=desktopPointer(point);
            int x=(int)mouse.x, y=(int)mouse.y;
            renderPanel(g,x,y);
            g.flush();
            VbotMonitorCapture.setBounds(width,height,left*overlayScale,top*overlayScale,right*overlayScale,bottom*overlayScale);
            transmitMonitor(g,x,y);
        }finally{
            VbotMonitorCapture.endWorkspace();
            minecraft.getMainRenderTarget().bindWrite(true);
        }
        if(overMonitor)monitorCursor.draw(g,mouseX,mouseY,minecraft.getWindow());
    }

    static void renderPassiveDesktop(Minecraft client,GuiGraphics g,CompoundTag snapshot,
                                     com.mojang.blaze3d.pipeline.TextureTarget target){
        var screen=new VantScreen(snapshot);
        screen.passive=true;
        screen.init(client,g.guiWidth(),g.guiHeight());
        VbotMonitorCapture.bindWorkspace(client);
        try{
            screen.renderPanel(g,-10_000,-10_000);
            g.flush();
            VbotMonitorCapture.copyWorkspaceTo(target,g.guiWidth(),g.guiHeight(),
                    screen.left*screen.overlayScale,screen.top*screen.overlayScale,
                    screen.right*screen.overlayScale,screen.bottom*screen.overlayScale);
        }finally{
            VbotMonitorCapture.endWorkspace();
            client.getMainRenderTarget().bindWrite(true);
        }
    }

    private void renderPanel(GuiGraphics g,int mouseX,int mouseY){
        mx=(int)(mouseX/overlayScale);my=(int)(mouseY/overlayScale);
        hits.clear();fields.clear();tileTargets.clear();
        g.pose().pushPose();
        g.pose().scale(overlayScale,overlayScale,1);
        drawCrt(g,left,top,right,bottom);
        g.renderOutline(left,top,right-left,bottom-top,BORDER);
        g.fill(left+1,top+1,right-1,top+21,PANEL);
        g.hLine(left, right-1,top+21,BORDER);
        boolean calibration=view.getBoolean("Calibration");
        text(g,calibration?"VANT / CAL":veot()?"VEOT / 1.04":"VBOT / 1.12",left+8,top+7,GOLD,100);
        String headline=calibration?calibrationLabel("title")
                :veot()?view.getString("Name"):view.getBoolean("Admin")?label("editor"):label("vsc_header",view.getInt("Credits"));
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
        String bar=!status.isEmpty()&&Util.getMillis()-statusAt<6500?(calibration?calibrationLabel(status):label(status))
                :calibration?(passive?calibrationLabel("standby"):rows("Modules").isEmpty()?calibrationLabel("no_modules"):label("desktop_help"))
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

    private static String calibrationLabel(String key,Object... values){
        return UiText.component("calibration."+key,values).getString();
    }

    private boolean calibrationInput(int code,boolean coarse){
        if(!view.getString("Page").equals("game")||windows.isEmpty()||
                !new ArrayList<>(windows.values()).getLast().id.equals(CalibrationConsole.APP))return false;
        int step=coarse?CalibrationAxis.COARSE:CalibrationAxis.FINE;
        switch(code){
            case 262->moveCalibration(1,0,step);
            case 263->moveCalibration(-1,0,step);
            case 264->moveCalibration(0,-1,step);
            case 265->moveCalibration(0,1,step);
            case 257,335->calibrationSubmit();
            default->{return false;}
        }
        keyTap();
        return true;
    }

    private void moveCalibration(int dx,int dy,int step){
        calibrationX=CalibrationAxis.move(calibrationX,dx,step);
        calibrationY=CalibrationAxis.move(calibrationY,dy,step);
    }

    private void calibrationSubmit(){
        send("submit",tag->{tag.putInt("X",calibrationX);tag.putInt("Y",calibrationY);});
    }

    private CompoundTag calibrationModule(String id){
        if(id.startsWith(CalibrationConsole.MODULE_PREFIX))
            for(Tag raw:rows("Modules")){
                var row=(CompoundTag)raw;
                if(id.equals(CalibrationConsole.moduleApp(row.getLong("Pos"))))return row;
            }
        return new CompoundTag();
    }

    private void inspectCalibration(CompoundTag module){
        send("inspect",tag->tag.putLong("Module",module.getLong("Pos")));
    }

    private void calibrationWindow(GuiGraphics g,Window win){
        int x=win.x+12,y=win.y+29,w=win.w-24;
        if(win.id.equals(CalibrationConsole.APP)){
            var module=view.getCompound("ModuleInfo");
            if(view.getString("Page").equals("game")){
                drawCalibrationGrid(g,win,x,y,w,win.h-40);
            }else{
                if(module.getBoolean("Known")){
                    text(g,Component.translatable(module.getString("Name")).getString(),x,y,GOLD,w);
                    text(g,calibrationLabel("state",calibrationLabel(module.getString("Status"))),x,y+18,PALE,w);
                    text(g,calibrationLabel("factor",module.getInt("Factor")),x,y+34,PALE,w);
                    if(module.getInt("Factor")<2)
                        button(g,win,x,y+55,w,calibrationLabel("begin"),false,()->send("begin",tag->{}));
                }else text(g,calibrationLabel(module.isEmpty()?"choose":"disconnected"),x,y,DIM,w);
            }
            return;
        }
        var module=calibrationModule(win.id);
        if(module.isEmpty()){
            text(g,calibrationLabel("disconnected"),x,y,RED,w);
            return;
        }
        var pos=net.minecraft.core.BlockPos.of(module.getLong("Pos"));
        text(g,calibrationLabel("location",pos.getX(),pos.getY(),pos.getZ()),x,y,DIM,w);
        text(g,calibrationLabel("state",calibrationLabel(module.getString("Status"))),x,y+17,PALE,w);
        text(g,calibrationLabel("factor",module.getInt("Factor")),x,y+34,PALE,w);
        var effect=Component.literal(calibrationLabel("effect."+module.getString("Kind")));
        var lines=font.split(effect,w);
        for(int i=0;i<Math.min(lines.size(),2);i++)g.drawString(font,lines.get(i),x,y+52+i*10,PALE,false);
        if(module.getBoolean("Coordinate")){
            text(g,calibrationLabel("target",module.getInt("X"),module.getInt("Y")),x,y+79,GOLD,w);
            text(g,calibrationLabel("remember"),x,y+97,DIM,w);
        }else if(!view.getString("Page").equals("game")){
            button(g,win,x,y+77,w,calibrationLabel("show_target"),false,()->inspectCalibration(module));
        }
    }

    private void drawCalibrationGrid(GuiGraphics g,Window win,int x,int y,int width,int height){
        int half=Math.min((width-60)/2,(height-90)/2);
        int centerX=x+width/2,centerY=y+half+4;
        int left=centerX-half,right=centerX+half,top=centerY-half,bottom=centerY+half;
        g.fill(left-20,top-4,right+17,bottom+15,BLACK);
        g.renderOutline(left-20,top-4,right-left+37,bottom-top+19,TITLE);
        for(int tick=CalibrationAxis.MIN;tick<=CalibrationAxis.MAX;tick+=CalibrationAxis.COARSE){
            int offset=CalibrationAxis.offset(tick,half);
            g.vLine(centerX+offset,top,bottom,tick==0?BORDER:TITLE);
            g.hLine(left,right,centerY-offset,tick==0?BORDER:TITLE);
            if(tick==0)continue;
            String label=Integer.toString(tick);
            g.drawString(font,label,centerX+offset-font.width(label)/2,centerY+4,DIM,false);
            g.drawString(font,label,centerX-5-font.width(label),centerY-offset-4,DIM,false);
        }
        g.drawString(font,"0",centerX-9,centerY+4,DIM,false);
        g.drawString(font,"X",right+6,centerY-4,GOLD,false);
        g.drawString(font,"Y",centerX+5,top,GOLD,false);

        int px=centerX+CalibrationAxis.offset(calibrationX,half);
        int py=centerY-CalibrationAxis.offset(calibrationY,half);
        calibrationDisc(g,px,py,4,PALE);
        calibrationDisc(g,px,py,3,GOLD);
        String coordinate="("+calibrationX+", "+calibrationY+")";
        int labelWidth=font.width(coordinate);
        int labelX=px+8+labelWidth<=right?px+8:px-labelWidth-8;
        int labelY=py-15>=top?py-15:py+6;
        g.fill(labelX-2,labelY-2,labelX+labelWidth+2,labelY+10,BLACK);
        g.drawString(font,coordinate,labelX,labelY,GOLD,false);

        int controlsY=bottom+20,cardWidth=(width-8)/2;
        drawCalibrationControl(g,win,x,controlsY,cardWidth,true);
        drawCalibrationControl(g,win,x+cardWidth+8,controlsY,cardWidth,false);
        int footer=y+height-16;
        text(g,calibrationLabel("arrow_help"),x,footer+3,DIM,width-88);
        button(g,win,x+width-84,footer,84,calibrationLabel("confirm"),false,this::calibrationSubmit);
    }

    private void drawCalibrationControl(GuiGraphics g,Window win,int x,int y,int width,boolean horizontal){
        int value=horizontal?calibrationX:calibrationY;
        g.fill(x,y,x+width,y+47,PANEL);
        g.renderOutline(x,y,width,47,TITLE);

        int knobX=x+19,knobY=y+23;
        calibrationDisc(g,knobX,knobY,11,BORDER);
        calibrationDisc(g,knobX,knobY,9,BLACK);
        calibrationDisc(g,knobX,knobY,7,TITLE);
        double angle=Math.toRadians(130.0*value/CalibrationAxis.MAX);
        for(int radius=5;radius<=10;radius++){
            int markX=knobX+(int)Math.round(Math.sin(angle)*radius);
            int markY=knobY+(int)Math.round(Math.cos(angle)*radius);
            g.fill(markX-1,markY-1,markX+1,markY+1,GOLD);
        }
        text(g,calibrationLabel(horizontal?"coil_x":"coil_y"),x+36,y+8,DIM,width-70);
        String number=value>0?"+"+value:Integer.toString(value);
        g.drawString(font,number,x+width-8-font.width(number),y+8,GOLD,false);
        int buttonSpace=(width-40)/4;
        calibrationStepButton(g,win,x+36,y+24,buttonSpace,horizontal,-1,CalibrationAxis.COARSE);
        calibrationStepButton(g,win,x+36+buttonSpace,y+24,buttonSpace,horizontal,-1,CalibrationAxis.FINE);
        calibrationStepButton(g,win,x+36+2*buttonSpace,y+24,buttonSpace,horizontal,1,CalibrationAxis.FINE);
        calibrationStepButton(g,win,x+36+3*buttonSpace,y+24,buttonSpace,horizontal,1,CalibrationAxis.COARSE);
    }

    private void calibrationStepButton(GuiGraphics g,Window win,int x,int y,int space,boolean horizontal,int direction,int step){
        String label=(direction>0?"+":"-")+step;
        button(g,win,x,y,Math.min(32,space-3),label,false,
                ()->moveCalibration(horizontal?direction:0,horizontal?0:direction,step));
    }

    private static void calibrationDisc(GuiGraphics g,int x,int y,int radius,int color){
        for(int row=-radius;row<=radius;row++){
            int span=(int)Math.sqrt(radius*radius-row*row);
            g.hLine(x-span,x+span,y+row,color);
        }
    }

    private void transmitMonitor(GuiGraphics g,int mouseX,int mouseY){
        if(view.getBoolean("Admin"))return;
        if(view.getBoolean("Locked")||dialog!=null&&windows.containsKey("workspace_form")&&(dialog.action().equals("unlock")||dialog.action().equals("password"))){
            if(lastMonitor.length!=0){
                lastMonitor=new byte[0];
                send("monitor",tag->{});
            }
            return;
        }
        long time=Util.getMillis();
        if(time<nextMonitorCapture)return;
        nextMonitorCapture=time+500;
        g.flush();
        byte[] frame=VbotMonitorCapture.capture(minecraft,width,height,
                left*overlayScale,top*overlayScale,right*overlayScale,bottom*overlayScale,mouseX,mouseY);
        if(frame.length>0&&!java.util.Arrays.equals(lastMonitor,frame)){
            lastMonitor=frame;
            send("monitor",tag->tag.putByteArray("Frame",frame));
        }
    }

    static void drawCrt(GuiGraphics g,int left,int top,int right,int bottom){
        int w=right-left,h=bottom-top;
        if(w<=0||h<=0)return;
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

    static void drawWordmark(GuiGraphics g,net.minecraft.client.gui.Font font,int left,int top,int right,int bottom){
        float scale=Math.min(1.38f,(right-left-36)/(WORDMARK[0].length()*6f));
        drawWordmarkAt(g,font,(left+right)/2,top+(int)((bottom-top)*.39f),scale,GOLD,0xff77411f);
    }

    static void drawWordmarkAt(GuiGraphics g,net.minecraft.client.gui.Font font,int center,int centerY,
                               float scale,int ink,int shadow){
        int columns=WORDMARK[0].length();
        float logoY=centerY-WORDMARK.length*4*scale;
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
                g.drawString(font,symbol,x+1,y+1,shadow,false);
                g.drawString(font,symbol,x,y,ink,false);
            }
        }
        g.pose().popPose();
    }

    private void drawDesktop(GuiGraphics g){
        drawWallpaper(g);
        drawWordmark(g,font,left,top,right,bottom);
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

    private int iconWidth(){return 96;}
    private int iconHeight(){return 58;}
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
        if(view.getBoolean("Calibration")){
            result.add(new Tile(CalibrationConsole.APP,"app",calibrationLabel("app"),""));
            for(Tag raw:rows("Modules")){
                var module=(CompoundTag)raw;
                result.add(new Tile(CalibrationConsole.moduleApp(module.getLong("Pos")),"app",
                        Component.translatable(module.getString("Name")).getString(),""));
            }
            return result;
        }
        if(veot()){
            for(String app:Veot.APPS)if(!app.equals("veot_settings")||view.getBoolean("Creative"))
                result.add(new Tile(app,"app",label(app),""));
            return result;
        }
        if(parent.isEmpty()){
            if(view.getBoolean("VpftLinked"))result.add(new Tile(VantFiles.LINK,"port",label("linked_vpft"),""));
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
        String glyph=tile.kind().equals("app")?tile.id():tile.kind();
        if(glyph.equals(CalibrationConsole.APP))glyph="settings";
        else if(glyph.startsWith(CalibrationConsole.MODULE_PREFIX))
            glyph=switch(calibrationModule(glyph).getString("Kind")){
                case "storage"->"bunker";
                case "recycler"->"shop";
                case "vb"->"disks";
                default->"record";
            };
        drawDesktopIcon(g,font,glyph,Component.literal(tile.name()),x,y,w,h,hover);
        tileTargets.add(new TileTarget(tile,win,x,y,w,h));
    }

    static void drawDesktopIcon(GuiGraphics g,net.minecraft.client.gui.Font font,String key,Component title,
                                int x,int y,int w,int h,boolean hover){
        if(hover){
            g.fill(x,y,x+w,y+h,0x8B462A17);
            g.hLine(x+9,x+w-10,y+h-2,BORDER);
        }
        float size=2.25f;
        g.pose().pushPose();
        g.pose().translate(x+w/2f-5.5f*size,y+1,0);
        g.pose().scale(size,size,1);
        drawGlyph(g,key,0,0);
        g.pose().popPose();
        var lines=font.split(title,w-2);
        for(int i=0;i<Math.min(2,lines.size());i++)
            g.drawCenteredString(font,lines.get(i),x+w/2,y+Math.round(12.5f*size)+i*9,GOLD);
    }

    private static final String[] DEPART_GLYPH={
            ".########..",".#......#..",".#...#..#..",".#...##.#..",".######.#..",".#...##.#..",
            ".#...#..#..",".#......#..",".#......#..",".########..","..........."};
    private static final String[] FOLDER_GLYPH={
            "...........","####.......","#..#######.","#........#.","##########.","#........#.",
            "#........#.","#........#.","#........#.","##########.","..........."};
    private static final String[] DRIVES_GLYPH={
            ".#########.",".#.......#.",".#.##..#.#.",".#.......#.",".#########.",".#.......#.",
            ".#.##..#.#.",".#.......#.",".#########.","...........","..........."};
    private static final String[] SHOP_GLYPH={
            "...#####...","...#...#...",".#########.",".#.......#.",".#...#...#.",".#...#...#.",
            ".#.#####.#.",".#...#...#.",".#...#...#.",".#.......#.",".#########."};
    private static final String[] SETTINGS_GLYPH={
            "...........","###########","#..#......#","#..###....#","#..#......#","#......#..#",
            "#....###..#","#......#..#","#..###....#","###########","..........."};
    private static final String[] PAINT_GLYPH={
            ".#########.",".#.......#.",".#.....#.#.",".#....##.#.",".#...##..#.",".#..##...#.",
            ".#.##....#.",".#.#.....#.",".#....##.#.",".#.......#.",".#########."};
    private static final String[] TRASH_GLYPH={
            "...#####...","..##...##..",".#########.","..#.....#..","..#.#.#.#..","..#.#.#.#..",
            "..#.#.#.#..","..#.#.#.#..","..#.....#..","..#######..","..........."};
    private static final String[] NOTE_GLYPH={
            ".######....",".#....##...",".#....###..",".#......#..",".#.####.#..",".#......#..",
            ".#.####.#..",".#......#..",".#.###..#..",".#......#..",".########.."};
    private static final String[] DISC_GLYPH={
            ".#######...",".#.#.#.##..",".#.#.#..##.",".#.....#.#.",".#########.",
            ".#.......#.",".#.#####.#.",".#.#...#.#.",".#.#...#.#.",".#########.","..........."};
    private static final String[] MUSIC_GLYPH={
            ".....####..",".....#..#..",".....#..#..",".....#..#..",".....#..#..",".....#..#..",
            "...###..#..","..####..#..","..###.###..","......###..","..........."};
    private static final String[] RADIO_GLYPH={
            ".........#.","........#..","..######...","..#....#...","..#.##.#...","..#....#...",
            "..#.##.#...","..#....#...","..#.##.#...","..#....#...","..######..."};
    private static final String[] GROUP_GLYPH={
            "..##...##..",".#..#.#..#.",".#..#.#..#.","..##...##..","...........","..##...##..",
            ".#..#.#..#.","#....#....#","#....#....#","#####.#####","..........."};
    private static final String[] MAP_GLYPH={
            "..##...##..",".#..###..#.","#...#.#...#","#...#.#...#","#.#.#.#...#","#.#.#.#.#.#",
            "#...#.#.#.#","#...#.#...#","#...#.#...#",".###...###.","..........."};

    static void drawGlyph(GuiGraphics g,String key,int x,int y){
        String[] pixels=switch(key){
            case "depart","veot_send"->DEPART_GLYPH;
            case "music"->MUSIC_GLYPH;
            case "radio"->RADIO_GLYPH;
            case "group"->GROUP_GLYPH;
            case "map"->MAP_GLYPH;
            case "terrain"->FOLDER_GLYPH;
            case "disks","connect","veot_connect","wallet","firmware","upgrades"->DRIVES_GLYPH;
            case "shop"->SHOP_GLYPH;
            case "settings","veot_settings"->SETTINGS_GLYPH;
            case "paint","picture"->PAINT_GLYPH;
            case "trash"->TRASH_GLYPH;
            case "folder"->FOLDER_GLYPH;
            case "note","system","veot_public"->NOTE_GLYPH;
            default->DISC_GLYPH;
        };
        g.fill(x-1,y,x+13,y+13,0x80381509);
        for(int row=0;row<pixels.length;row++){
            for(int col=0;col<pixels[row].length();col++){
                if(pixels[row].charAt(col)!='#')continue;
                g.fill(x+col+1,y+row+2,x+col+2,y+row+3,BORDER);
                g.fill(x+col,y+row+1,x+col+1,y+row+2,GOLD);
            }
        }
    }

    static void drawWindowFrame(GuiGraphics g,int x,int y,int w,int h,boolean active){
        int trim=active?GOLD:BORDER;
        g.fill(x+3,y+5,x+w+5,y+h+5,0xAA000000);
        g.fillGradient(x+1,y+1,x+w-1,y+h-1,TITLE,PANEL);
        g.fillGradient(x+1,y+1,x+w-1,y+19,active?blend(TITLE,BORDER,.38f):TITLE,PANEL);
        for(int row=y+23;row<y+h-1;row+=3)g.fill(x+2,row,x+w-2,row+1,0x1B000000);
        g.renderOutline(x,y,w,h,trim);
        g.hLine(x+1,x+w-2,y+19,trim);
        g.fill(x+7,y+6,x+9,y+13,trim);
    }

    private void drawWindow(GuiGraphics g,Window win,boolean active){
        int x=win.x,y=win.y,w=win.w,h=win.h;
        drawWindowFrame(g,x,y,w,h,active);
        text(g,windowTitle(win),x+14,y+6,active?PALE:DIM,w-39);
        if(win.id.equals("progress"))button(g,win,x+w-23,y+2,17,"_",false,this::hideProgress);
        else button(g,win,x+w-23,y+2,17,"X",false,()->closeWindow(win));
        clip(g,win.x+1,win.y+20,win.x+win.w-1,win.y+win.h-1);
        switch(win.id){
            case "depart"->depart(g,win);
            case "bunker"->bunker(g,win);
            case "connect"->connection(g,win,false);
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
            case "music"->music(g,win);
            case "trash"->trash(g,win);
            case "workspace_form"->form(g,win);
            case "inspect"->inspect(g,win);
            case "vpft_link"->deviceFolder(g,win);
            case "vpft_upload"->deviceUpload(g,win);
            case "terminal_info"->terminalInfo(g,win);
            case "journal"->journal(g,win);
            case "dispatch_zone"->departureZone(g,win);
            case "veot_send"->veotDispatch(g,win);
            case "veot_connect"->connection(g,win,true);
            case "veot_public"->veotPublic(g,win);
            case "veot_settings"->veotSettings(g,win);
            case "veot_codes"->veotCodes(g,win);
            case "veot_log"->veotLog(g,win);
            default->{
                if(view.getBoolean("Calibration")&&CalibrationConsole.window(win.id))calibrationWindow(g,win);
                else if(win.id.startsWith("file-"))openNode(g,win,win.id.substring(5),false);
                else if(win.id.startsWith("draw-"))openNode(g,win,win.id.substring(5),true);
            }
        }
        g.disableScissor();
    }

    private void closeWindow(Window win){
        if(win.id.equals("editor")||win.id.equals("workspace_form")&&view.getBoolean("Locked")){onClose();return;}
        if(win.id.equals("workspace_form"))waitingApp="";
        if(win.id.equals("write"))writeId="";
        if(win.id.equals("disks")){
            pendingWindows.remove("write");
            writeId="";
        }
        windows.remove(win.id);
        if(win.id.equals(CalibrationConsole.APP))send("home",tag->{});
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
            case "settings"->{windows.remove("journal");windows.remove("dispatch_zone");}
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
        if(win.id.equals(CalibrationConsole.APP))return calibrationLabel("app");
        if(win.id.startsWith(CalibrationConsole.MODULE_PREFIX)){
            var module=calibrationModule(win.id);
            return module.isEmpty()?calibrationLabel("disconnected"):Component.translatable(module.getString("Name")).getString();
        }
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
        button(g,win,x,y,w,label("sort_icons"),false,()->{
            icons.clear();desktopScroll=0;
            desk("sort",tag->{});
        });
        button(g,win,x,y+20,w,label(view.getCompound("Protected").getBoolean("desktop")?"change_password":"set_desktop_password"),
                false,()->passwordForm(new Tile("desktop","app",label("desktop_password"),"")));
        button(g,win,x,y+40,w,label("journal"),false,()->openRaw("journal"));
        button(g,win,x,y+60,w,label("dispatch_zone"),false,()->openRaw("dispatch_zone"));
        if(view.getBoolean("CanDetachCell"))
            button(g,win,x,y+80,w,label("cell_release_title"),false,()->send("cell_release_arm",tag->{}));
        if(!view.getString("Wallpaper").isEmpty())
            button(g,win,x,y+(view.getBoolean("CanDetachCell")?100:80),w,label("clear_wallpaper"),false,
                    ()->desk("wallpaper",tag->tag.putString("Id","")));
    }

    private void departureZone(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+26,w=win.w-20,span=(w-8)/3;
        String[] keys={"ZoneWidth","ZoneDepth","ZoneHeight"};
        String[] captions={"dispatch_width","dispatch_depth","dispatch_height"};
        text(g,label("dispatch_zone_help"),x,y,DIM,w);
        EditBox[] fields=new EditBox[3];
        for(int i=0;i<fields.length;i++){
            int left=x+i*(span+4);
            var field=input(g,win,keys[i],left,y+30,span,"",2);
            if(!win.inputs.containsKey(keys[i]+"Initial")){
                field.setValue(Integer.toString(view.getInt(keys[i])));
                win.inputs.put(keys[i]+"Initial",field);
            }
            text(g,label(captions[i]),left,y+20,GOLD,span);
            fields[i]=field;
        }
        if(!win.zoneInitialized){win.zoneInitialized=true;win.zoneVisible=view.getBoolean("ShowZone");}
        button(g,win,x,y+54,w,label(win.zoneVisible?"dispatch_outline_on":"dispatch_outline_off"),win.zoneVisible,
                ()->win.zoneVisible=!win.zoneVisible);
        button(g,win,x,win.y+win.h-23,w,label("save"),false,()->send("departure_zone",tag->{
            tag.putInt("ZoneWidth",number(fields[0]));tag.putInt("ZoneDepth",number(fields[1]));
            tag.putInt("ZoneHeight",number(fields[2]));tag.putBoolean("ShowZone",win.zoneVisible);
        }));
    }

    private void bunker(GuiGraphics g,Window win){
        int x=win.x+12,y=win.y+28,w=win.w-24;
        text(g,label(view.getBoolean("BunkerDimension")?"bunker_local":"bunker_remote"),x,y,GOLD,w);
        text(g,view.getBoolean("CellInstalled")?label("bunker_energy",view.getInt("CellEnergy"),EnergyCell.CAPACITY)
                :label("bunker_no_cell"),x,y+20,PALE,w);
        int charge=Math.clamp(view.getInt("CellEnergy"),0,EnergyCell.CAPACITY);
        g.fill(x,y+34,x+w,y+39,BLACK);
        g.fill(x,y+34,x+w*charge/EnergyCell.CAPACITY,y+39,GOLD);
        text(g,label("bunker_modules",view.getInt("ConnectedModules")),x,y+50,PALE,w);
        int capacity=view.getInt("StorageCapacity");
        if(capacity>0){
            text(g,label("storage.stored_energy",view.getInt("StoredEnergy"),capacity),x,y+66,PALE,w);
            text(g,label("storage.grid_energy",view.getInt("GridEnergy")),x,y+82,DIM,w);
        }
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
            case "wallet"->wallet(g,win,data);
            case "firmware","upgrades","route"->document(g,win,id,data);
            case "music"->{track=id;music(g,win);}
            default->text(g,label("desktop_missing"),win.x+9,win.y+29,DIM,win.w-18);
        }
    }

    private static boolean deviceCompatible(String kind){
        return Set.of("firmware","note","picture","music").contains(kind);
    }

    private void deviceFolder(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+28,w=win.w-20;
        if(!view.getBoolean("VpftLinked")){
            text(g,label("port_required"),x,y,DIM,w);
            return;
        }
        boolean drop=draggingTile!=null&&deviceCompatible(draggingTile.kind())&&win.at(mx,my);
        g.fill(x,y,x+w,y+30,drop?TITLE:BLACK);
        g.renderOutline(x,y,w,30,drop?GOLD:BORDER);
        text(g,label("drop_firmware"),x+7,y+11,drop?GOLD:PALE,w-14);
        var entries=rows("DeviceFiles");
        int capacity=Math.max(1,(win.h-108)/18);
        page(g,win,entries.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<entries.size();i++){
            var row=entries.getCompound(i+win.page*capacity);
            int next=y+37+i*18;
            String folder=switch(row.getString("Kind")){
                case "firmware"->label("firmware");
                case "music"->label("music");
                default->label("vpft_records");
            };
            text(g,row.getString("Name"),x,next,PALE,w-94);
            if(row.getString("Kind").equals("music"))
                button(g,win,x+w-90,next-3,90,label("copy_from_device_short"),false,
                        ()->send("get_device_file",tag->tag.putString("Id",row.getString("Id"))));
            else text(g,folder,x+w-90,next,DIM,90);
        }
        button(g,win,x+w-123,win.y+win.h-22,123,label("vpft_choose_file"),false,()->openRaw("vpft_upload"));
    }

    private void deviceUpload(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+28,w=win.w-20;
        if(!view.getBoolean("VpftLinked")){text(g,label("port_required"),x,y,DIM,w);return;}
        var nodes=view.getCompound("Nodes");
        var files=nodes.getAllKeys().stream().filter(id->deviceCompatible(nodes.getCompound(id).getString("Kind")))
                .sorted(java.util.Comparator.comparing(id->nodes.getCompound(id).getString("Name"))).toList();
        if(files.isEmpty())text(g,label("vpft_no_files"),x,y,DIM,w);
        int capacity=Math.max(1,(win.h-58)/18);
        page(g,win,files.size(),capacity);
        for(int i=0;i<capacity&&i+win.page*capacity<files.size();i++){
            String id=files.get(i+win.page*capacity);
            button(g,win,x,y+i*18,w,nodes.getCompound(id).getString("Name"),false,()->install(id));
        }
    }

    private void music(GuiGraphics g,Window win){
        int x=win.x+10,y=win.y+26,w=win.w-20;
        var stored=view.getCompound("Nodes");
        var tracks=stored.getAllKeys().stream().sorted().filter(id->stored.getCompound(id).getString("Kind").equals("music"))
                .map(id->new Tile(id,"music",stored.getCompound(id).getString("Name"),"")).toList();
        if(!node(track).getString("Kind").equals("music")&&!tracks.isEmpty())track=tracks.getFirst().id();
        text(g,node(track).getString("Name"),x,y,GOLD,w);
        button(g,win,x,y+16,70,label("prev_track"),false,()->stepTrack(tracks,-1));
        button(g,win,x+74,y+16,70,label("next_track"),false,()->stepTrack(tracks,1));
        if(!track.isEmpty())button(g,win,x+148,y+16,w-148,label("playlist"),musicQueue.contains(track),
                ()->{if(!musicQueue.remove(track))musicQueue.add(track);});
        int span=(w-8)/3;
        button(g,win,x,y+35,span,label("play"),true,()->play(false,0));
        button(g,win,x+span+4,y+35,span,label("stop"),false,()->play(true,0));
        button(g,win,x+2*(span+4),y+35,span,label("repeat"),musicRepeat,()->musicRepeat=!musicRepeat);
        button(g,win,x,y+54,span,"−",false,()->changeVolume(-5));
        text(g,musicVolume+"%",x+span+4,y+58,GOLD,span);
        button(g,win,x+2*(span+4),y+54,span,"+",false,()->changeVolume(5));
        var seek=input(g,win,"seek",x,y+73,span,label("seconds"),4);
        button(g,win,x+span+4,y+73,w-span-4,label("seek"),false,()->play(false,number(seek)*20));
        button(g,win,x,y+96,w,label(choosingTrack?"track_converting":uploadAudio!=null?"track_uploading":"track_import"),false,this::selectTrackFile);
        if(minecraft.player!=null&&minecraft.player.hasPermissions(2)&&win.h>=188){
            var name=input(g,win,"track_name",x,y+116,w,label("disk_name"),44);
            var id=input(g,win,"track_event",x,y+135,w,label("sound_event"),100);
            var seconds=input(g,win,"track_duration",x,y+154,span,label("seconds"),4);
            button(g,win,x+span+4,y+154,w-span-4,label("add_track"),false,()->send("track_add",tag->{
                tag.putString("Name",name.getValue());tag.putString("Sound",id.getValue());tag.putInt("Seconds",number(seconds));
            }));
        }
    }

    private void selectTrackFile(){
        if(choosingTrack||uploadAudio!=null)return;
        var client=Minecraft.getInstance();
        startTrackImport(VantTrackPicker.choose(client.gameDirectory.toPath(),label("track_import")));
    }

    @Override public void onFilesDrop(List<java.nio.file.Path> files){
        if(!veot()&&windows.containsKey("music")&&!choosingTrack&&uploadAudio==null&&files.size()==1)
            startTrackImport(VantTrackPicker.importFile(Minecraft.getInstance().gameDirectory.toPath(),files.getFirst()));
    }

    private void startTrackImport(java.util.concurrent.CompletableFuture<VantTrackPicker.Track> task){
        choosingTrack=true;
        var client=Minecraft.getInstance();
        task.whenComplete((selected,error)->client.execute(()->{
            choosingTrack=false;
            if(client.screen!=this)return;
            if(error!=null){
                status=error.getCause() instanceof java.io.FileNotFoundException?"track_ffmpeg":"track_invalid";
                statusAt=Util.getMillis();
                return;
            }
            if(selected==null)return;
            uploadAudio=selected.audio();
            uploadOffset=0;
            send("track_upload",tag->{tag.putBoolean("Begin",true);tag.putString("Name",selected.name());tag.putInt("Length",uploadAudio.length);});
        }));
    }

    private void stepTrack(List<Tile> tracks,int delta){
        if(tracks.isEmpty())return;
        int index=0;
        for(int i=0;i<tracks.size();i++)if(tracks.get(i).id().equals(track)){index=i;break;}
        track=tracks.get(Math.floorMod(index+delta,tracks.size())).id();
    }

    private void changeVolume(int delta){
        musicVolume=Math.clamp(musicVolume+delta,0,100);
        send("music",tag->{tag.putInt("Volume",musicVolume);tag.putBoolean("Adjust",true);});
    }

    private void play(boolean stop,int seek){
        send("music",tag->{tag.putString("Id",track);tag.putInt("Volume",musicVolume);tag.putInt("Seek",seek);
            tag.putBoolean("Repeat",musicRepeat);tag.putBoolean("Stop",stop);tag.put("Queue",strings(musicQueue));});
    }

    private void document(GuiGraphics g,Window win,String id,CompoundTag data){
        int x=win.x+10,y=win.y+28,w=win.w-20;
        String kind=data.getString("Kind");
        if(kind.equals("route")){
            var route=data.getCompound("Route");
            text(g,route.getString("Name"),x,y,GOLD,w);
            text(g,route.getString("Path"),x,y+15,DIM,w);
            button(g,win,x,y+34,w,label("copy_path"),false,()->minecraft.keyboardHandler.setClipboard(route.getString("Path")));
            return;
        }
        var entries=data.getList("Items",Tag.TAG_STRING);
        int cap=Math.max(1,(win.h-89)/16);
        page(g,win,entries.size(),cap);
        for(int i=0;i<cap&&win.page*cap+i<entries.size();i++){
            String value=entries.getString(win.page*cap+i);
            text(g,kind.equals("firmware")?label("firmware_"+value):productName(value),x,y+i*16,GOLD,w);
        }
        if(kind.equals("firmware")&&view.getBoolean("VpftLinked"))
            button(g,win,x+98,win.y+win.h-24,w-98,label("install_firmware"),true,()->install(id));
    }

    private void wallet(GuiGraphics g,Window win,CompoundTag file){
        int x=win.x+10,y=win.y+28,w=win.w-20;
        String code=file.getString("Wallet");
        text(g,code,x,y,GOLD,w);
        text(g,label("disk_value",view.getCompound("Balances").getInt(code)),x,y+15,PALE,w);
        var target=input(g,win,"wallet_target",x,y+31,w,label("wallet_target"),20);
        var amount=input(g,win,"wallet_amount",x,y+49,w,label("amount"),5);
        button(g,win,x,y+70,w,label("transfer"),true,()->send("wallet_transfer",tag->{
            tag.putString("From",code);tag.putString("To",target.getValue().strip().toUpperCase(java.util.Locale.ROOT));tag.putInt("Value",number(amount));
        }));
        button(g,win,x,y+89,w,label("fund"),false,()->send("wallet_transfer",tag->{
            tag.putString("To",code);tag.putInt("Value",number(amount));
        }));
    }

    private void install(String id){
        send("install_vpft",tag->tag.putString("Id",id));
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

    private void copyFile(Tile source,String mount){
        if(!node(source.id()).isEmpty()&&!source.kind().equals("folder")){
            icons.remove(source.layout());
            send("copy_file",tag->{tag.putString("Id",source.id());tag.putString("Mount",mount);});
        }
    }

    private void inspect(GuiGraphics g,Window win){
        var drive=view.getCompound("Inspect");
        int x=win.x+10,y=win.y+27,w=win.w-20;
        if(!drive.getString("Mount").equals(inspected)){text(g,label("reading_disc"),x,y,DIM,w);return;}
        text(g,drive.getString("Name"),x,y,GOLD,w);
        text(g,label("disk_size",drive.getInt("Size"),Vant.MAX_SIZE),x,y+16,PALE,w);
        var entries=drive.getList("Entries",Tag.TAG_COMPOUND);
        if(entries.isEmpty())text(g,label("blank_disc"),x,y+32,DIM,w);
        int cap=Math.max(1,(win.h-83)/17);
        page(g,win,entries.size(),cap);
        for(int i=0;i<cap&&i+win.page*cap<entries.size();i++){
            var entry=entries.getCompound(i+win.page*cap);
            int next=y+32+i*17;
            drawGlyph(g,entry.getString("Kind"),x,next-1);
            text(g,entry.getString("Name"),x+21,next,PALE,w-21);
        }
    }

    private void launch(Tile tile){
        if(tile.kind().equals("app"))open(tile.id());
        else if(tile.kind().equals("system"))openRaw("terminal_info");
        else if(tile.kind().equals("port"))openRaw("vpft_link");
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
        if(tile.kind().equals("system")||tile.kind().equals("port")){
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

    private void connection(GuiGraphics g,Window win,boolean lift){
        int x=win.x+10,y=win.y+25,w=win.w-20;
        var target=view.getIntArray("Signal");
        if(view.getBoolean("Broken")||target.length!=3){
            text(g,label(view.getBoolean("Broken")?"veot_broken":lift?"veot_need_code":"dispatch_need_location"),x,y+6,RED,w);
            return;
        }
        int graphH=Math.clamp(win.h-132,28,90);
        text(g,view.getString(lift?"Code":"DispatchPath"),x,y,GOLD,w);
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
                int max=UesSignal.LIMITS[i]-1;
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
                    ()->send(lift?"veot_tune":"tune_depart",tag->tag.putIntArray("Values",veotTune.clone())));
        }else if(holding){
            long left=veotRemaining("Calibration");
            text(g,label("veot_stabilizing",time(left)),x,rowY+5,GOLD,w);
            g.fill(x,rowY+19,x+w,rowY+26,BLACK);
            g.fill(x,rowY+19,x+(int)((UesSignal.HOLD_TICKS-left)*w/UesSignal.HOLD_TICKS),rowY+26,GOLD);
            g.renderOutline(x,rowY+19,w,7,BORDER);
        }else{
            text(g,label("veot_calibrated"),x,rowY+5,GOLD,w);
            String dispatch=lift?"veot_send":"depart";
            button(g,win,x,win.y+win.h-23,w,label(dispatch),false,()->open(dispatch));
        }
    }

    private void setVeotSlider(int x){
        var slider=veotSlider;
        int maximum=UesSignal.LIMITS[slider.index()]-1;
        veotTune[slider.index()]=Math.clamp(Math.round((x-slider.x())*maximum/(float)Math.max(1,slider.width()-1)),0,maximum);
    }

    static void plot(GuiGraphics g,int[] values,int x,int y,int w,int h,int color,boolean dashed){
        int prior=y+h/2;
        for(int i=0;i<w;i++){
            double position=i/(double)Math.max(1,w-1);
            double angle=2*Math.PI*(position*(1.15+values[0]*.155)+values[1]/(double)UesSignal.LIMITS[1]);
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
        String selected=view.getString("DispatchPath");
        if(!win.inputs.containsKey("path_initialized")){
            if(route.getValue().isBlank())route.setValue(selected);
            win.inputs.put("path_initialized",route);
        }
        String path=route.getValue().strip();
        CompoundTag chosen=rows("Routes").stream().map(raw->(CompoundTag)raw)
                .filter(row->row.getString("Path").equals(path)).findFirst().orElse(null);
        text(g,chosen==null?label(path.isEmpty()?"path_help":"invalid_path"):chosen.getString("Name"),x,y+38,chosen==null?DIM:PALE,w);
        int split=(w-4)/2;
        if(chosen!=null){
            String price=chosen.getInt("Price")==0?label("free"):
                    label("travel_cost",chosen.getInt("Price"),itemName(chosen.getString("PriceItem")));
            text(g,price,x,y+53,DIM,w);
            if(path.equals(selected)){
                text(g,label(view.getBoolean("Calibrated")?"veot_calibrated":"dispatch_tune_first"),x,y+68,DIM,w);
                if(view.getBoolean("Calibrated")){
                    text(g,label("dispatch_riders",view.getInt("DispatchRiders")),x,y+81,GOLD,w);
                    button(g,win,x,y+96,w,label("dispatch_launch"),true,()->send("depart",tag->tag.putString("Path",path)));
                }else button(g,win,x,y+88,w,label("connect"),false,()->open("connect"));
            }else button(g,win,x,y+70,w,label("dispatch_select"),true,()->{
                send("prepare_depart",tag->tag.putString("Path",path));
                open("connect");
            });
        }
        button(g,win,x,win.y+win.h-22,split,label("terrain"),false,()->open("terrain"));
        button(g,win,x+split+4,win.y+win.h-22,split,label("connect"),false,()->open("connect"));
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
            case "copy"->label("moving_file");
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
            case "file_copied"->label("file_copied");
            case "file_moved"->label("file_moved");
            default->label(result);
        };
        boolean success=result.equals("scanned")||result.equals("written")||result.equals("file_copied")||result.equals("file_moved");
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
        button(g,win,x,y,w,label("scan_disks"),false,()->{
            if(view.getInt("UnknownDisks")>0)send("scan",tag->{});
        });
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
            var row=drives.getCompound(index);
            String mount=row.getString("Mount");
            button(g,win,x,y+i*16,list,(index+1)+". "+row.getString("Name"),selectedDisk.equals(mount),()->selectedDisk=mount);
        }
        var drive=drive(selectedDisk);
        if(drive.isEmpty()){text(g,label("pick_disk"),dx,y+4,DIM,dw);return;}
        text(g,drive.getString("Name"),dx,y+3,GOLD,dw);
        text(g,drive.getInt("Size")==0?label("blank_disc"):label("disk_size",drive.getInt("Size"),Vant.MAX_SIZE),dx,y+22,DIM,dw);
        if(drive.getInt("Size")>0)button(g,win,dx,y+40,dw,label("extract"),false,()->{
            writeId=drive.getString("Mount");
            open("write");windows.get("write").page=0;
        });
        wrap(g,label("disk_quick_eject"),dx,win.y+win.h-30,dw,2,DIM);
    }

    private CompoundTag drive(String mount){
        if(!mount.isEmpty()){
            for(Tag raw:rows("Disks")){
                var row=(CompoundTag)raw;
                if(row.getString("Mount").equals(mount))return row;
            }
        }
        return new CompoundTag();
    }

    private void diskAction(String action,String mount){
        if(!mount.isEmpty())send(action,tag->tag.putString("Mount",mount));
    }
    private void writeDisk(GuiGraphics g,Window win){
        int x=win.x+9,y=win.y+27,w=win.w-18;
        var row=drive(writeId);
        if(row.isEmpty()){
            text(g,label("invalid_disk"),x,y,RED,w);
            return;
        }
        text(g,row.getString("Name"),x,y,GOLD,w);
        text(g,label("disk_size",row.getInt("Size"),Vant.MAX_SIZE),x,y+14,DIM,w);
        var contents=new ArrayList<String>();
        for(Tag raw:row.getList("Entries",Tag.TAG_COMPOUND))contents.add(((CompoundTag)raw).getString("Name"));
        int perPage=Math.max(1,(win.h-104)/11);
        for(int i=0;i<perPage&&i+win.page*perPage<contents.size();i++)
            text(g,contents.get(i+win.page*perPage),x,y+30+i*11,PALE,w);
        text(g,label("moves_to_desktop"),x,win.y+win.h-40,DIM,w);
        page(g,win,contents.size(),perPage);
        button(g,win,x+103,win.y+win.h-22,win.w-121,label("confirm_write"),true,()->{
            if(!busy()){diskAction("write",writeId);closeWindow(win);}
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
        if(row.getBoolean("Retired")){text(g,label("retired_upgrade"),dx,win.y+win.h-19,DIM,dw);return;}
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
        int x=win.x+9,y=win.y+26,w=win.w-18, tab=(w-12)/MODES.length;
        var name=input(g,win,"name",x,y,w,label("disk_name"),48);
        for(int i=0;i<MODES.length;i++){
            int mode=i;
            button(g,win,x+i*(tab+3),y+20,tab,label(MODES[i]),adminMode==i,()->{adminMode=mode;win.page=0;});
        }
        var amount=edit(win,"credits",label("amount"),5);
        if(adminMode==3){
            input(g,win,"credits",x,y+43,w,label("credit_limit",Vant.CAPACITY),5);
            button(g,win,x,y+66,w,label("include_wallet"),adminWallet,()->adminWallet=!adminWallet);
        }else if(adminMode==4){
            for(int i=0;i<VantFiles.FIRMWARE.size();i++){
                String id=VantFiles.FIRMWARE.get(i);
                button(g,win,x,y+42+i*19,w,label("firmware_"+id),adminFirmware.contains(id),
                        ()->{if(!adminFirmware.remove(id))adminFirmware.add(id);});
            }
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
        int count=(selectedLocation.isBlank()?0:1)+groups.size()+adminProducts.size()+adminFirmware.size()+(adminWallet?1:0);
        button(g,win,x+100,win.y+win.h-22,w-100,
                label("create_data",count),true,()->send("create",tag->{
                    tag.putString("Name",name.getValue());
                    tag.putBoolean("Credit",adminWallet);
                    tag.put("Firmware",strings(adminFirmware));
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
        int width=buttonWidth(font,text,w);
        boolean hover=mx>=x&&mx<x+width&&my>=y&&my<y+15;
        drawButtonFace(g,font,x,y,width,text,red,hover);
        hits.add(new Hit(win,x,y,width,15,action));
    }

    static int buttonWidth(net.minecraft.client.gui.Font font,String title,int available){
        if(available<=32)return available;
        return Math.min(available,Math.max(28,font.width(title)+15));
    }

    static void drawButtonFace(GuiGraphics g,net.minecraft.client.gui.Font font,int x,int y,int w,
                               String title,boolean red,boolean hover){
        g.fill(x,y,x+w,y+15,red?RED_BG:hover?TITLE:BLACK);
        g.renderOutline(x,y,w,15,red?RED:hover?GOLD:BORDER);
        if(w>7){
            String shown=font.plainSubstrByWidth(title,w-7);
            g.drawString(font,shown,x+(w-font.width(shown))/2,y+4,red?RED:PALE,false);
        }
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
        if(worldTerminal()){
            var point=monitorPointer(x,y);
            if(onMonitor(point)){noteActivity();keyTap();}
            var mouse=desktopPointer(point);
            x=mouse.x;y=mouse.y;
        }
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
            if(view.getBoolean("Locked")||view.getBoolean("Admin")||veot()||view.getBoolean("Calibration"))return true;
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
        if(win!=null&&y<win.y+20){
            draggingWindow=win;
            dragX=(int)x-win.x;dragY=(int)y-win.y;
        }
        return true;
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(worldTerminal()){
            var previous=worldPointer(x-dx,y-dy);
            var current=worldPointer(x,y);
            x=current.x;y=current.y;
            dx=current.x-previous.x;dy=current.y-previous.y;
        }
        if(button!=0)return false;
        x/=overlayScale;y/=overlayScale;dx/=overlayScale;dy/=overlayScale;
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
        if(worldTerminal()){var point=worldPointer(x,y);x=point.x;y=point.y;}
        if(button!=0)return false;
        x/=overlayScale;y/=overlayScale;
        draggingWindow=null;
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
            }else if(target!=null&&target.tile().kind().equals("disc")){
                copyFile(source,target.tile().id());
            }else if(win!=null&&win.id.equals("inspect")){
                copyFile(source,inspected);
            }else if(target!=null&&target.tile().kind().equals("port")||win!=null&&win.id.equals("vpft_link")){
                icons.remove(source.layout());
                if(deviceCompatible(source.kind()))install(source.id());
                else announce("device_file_unsupported");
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

    private void zoomAt(Vec2 point,double scroll){
        if(scroll<0)zoomTarget=0;
        else if(scroll>0&&onMonitor(point)&&zoomTarget==0){
            zoomFocusTarget=point;
            if(zoomCurrent==0)zoomFocus=point;
            zoomTarget=1;
        }
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        if(worldTerminal()){
            var point=monitorPointer(x,y);
            boolean onDisplay=onMonitor(point);
            if(onDisplay)noteActivity();
            if(hasControlDown()||!onDisplay){
                zoomAt(point,vertical);
                return true;
            }
            var mouse=desktopPointer(point);
            x=mouse.x;y=mouse.y;
        }
        double px=x/overlayScale,py=y/overlayScale;
        if(focused!=null&&focused.mouseScrolled(px,py,horizontal,vertical)){keyTap();return true;}
        if(at(px,py)==null&&px>=left&&px<right&&py>=top+22&&py<bottom-16&&desktopRows>visibleDesktopRows){
            keyTap();
            desktopWheel-=vertical;
            int scroll=(int)desktopWheel;
            desktopWheel-=scroll;
            desktopScroll=Math.clamp(desktopScroll+scroll,0,desktopRows-visibleDesktopRows);
            return true;
        }
        return false;
    }

    @Override public boolean charTyped(char value,int modifiers){
        if(focused==null)return false;
        noteActivity();
        keyTap();
        return focused.charTyped(value,modifiers);
    }
    @Override public boolean keyPressed(int code,int scan,int modifiers){
        if(view.getBoolean("Calibration")&&calibrationInput(code,(modifiers&org.lwjgl.glfw.GLFW.GLFW_MOD_SHIFT)!=0))return true;
        if(code!=256&&focused!=null){noteActivity();keyTap();}
        if(code==256){
            keyTap();
            if(worldTerminal()){
                onClose();
                return true;
            }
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
