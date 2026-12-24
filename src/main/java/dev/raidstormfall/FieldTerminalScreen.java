package dev.raidstormfall;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

public final class FieldTerminalScreen extends Screen {
    private static final int COL_ROWS=4, DESKTOP_W=FieldTerminal.DESKTOP_WIDTH, DESKTOP_H=FieldTerminal.DESKTOP_HEIGHT,
            TILE_W=FieldTerminal.ICON_WIDTH, TILE_H=FieldTerminal.ICON_HEIGHT;
    private static final String[] APPS = {"raid", "identity", "radio", "memory", "settings", "peer", "map", "music", "hound", "group"};
    private static final int[] COLORS = {0x404040,0x325ad8,0x3c9859,0x36a5a7,0xc04b40,0xa65db5,0xe89c49,0xa8a5a0,
            0x746e64,0x7d9df5,0x78cd73,0x7ad4d7,0xf2776d,0xe69ae3,0xf0cd73,0xffe6bc};
    private static final int GOLD=VantScreen.GOLD, PALE=VantScreen.PALE, DIM=VantScreen.DIM;
    private static final String[] APP_ICONS={"depart","system","radio","folder","settings",
            "veot_connect","map","music","paint","group"};
    private static final KeyMapping OPEN = new KeyMapping("key.raidstormfall.vpft", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_P, "key.categories.raidstormfall");
    private static long showPortUntil;
    private CompoundTag view;
    private int selected, app = -1, archive = -1, color = 10, age = 18, ticks, left, top, panelWidth, panelHeight;
    private int scroll, teamIndex, trackIndex, musicVolume=55, memoryIndex, peerPage;
    private float interfaceScale=1f;
    private boolean repeat;
    private final int[] tuning={4,0,4};
    private final java.util.LinkedHashSet<String> playlist=new java.util.LinkedHashSet<>();
    private CompoundTag map=new CompoundTag();
    private String status = "";
    private EditBox entry, secondary, editingText;
    private WaveSlider editingWave;
    private final java.util.List<Control> controls=new ArrayList<>();
    private final java.util.Map<Integer,Position> icons=new java.util.HashMap<>();
    private final java.util.Map<Integer,Position> windowPositions=new java.util.HashMap<>();
    private final java.util.List<AppTile> desktopTiles=new ArrayList<>();
    private int desktopLeft,desktopTop,draggedApp=-1,dragX,dragY;
    private double dragStartX,dragStartY;
    private boolean draggingWindow,iconMoved,keyboardFocus;
    private net.minecraft.client.gui.components.AbstractWidget pressedWidget;

    private record Position(int x,int y){}
    private record AppTile(int id,int x,int y){
        boolean contains(double px,double py){return px>=x&&px<x+TILE_W&&py>=y&&py<y+TILE_H;}
    }
    private int controlIndex,controlPage=Integer.MIN_VALUE;

    private record Control(net.minecraft.client.gui.components.AbstractWidget widget,Runnable action) {}
    private final EditBox[] addressFields = new EditBox[5];

    private FieldTerminalScreen(CompoundTag view) {
        super(label("title"));
        this.view = view;
        status = view.getString("Status");
        for(Tag item:view.getList("Playlist",Tag.TAG_STRING))playlist.add(item.getAsString());
    }

    private static Component label(String key, Object... args) { return UiText.component("vpft." + key, args); }

    static void receive(CompoundTag view) {
        var client = Minecraft.getInstance();
        if(view.contains("AudioFile")){VantAudioClient.receiveFile(view);return;}
        if(view.contains("Audio")){VantAudioClient.receive(view);return;}
        if(view.contains("Cables")){FieldCableClient.receive(view);return;}
        if(view.contains("ShowPort")){showPortUntil=view.getBoolean("ShowPort")?System.nanoTime()+30_000_000_000L:0L;return;}
        if (view.getString("Status").equals("radio_received")) {
            int volume = view.getInt("Volume");
            if (volume > 0) client.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                    net.minecraft.sounds.SoundEvents.NOTE_BLOCK_CHIME.value(), 1.4f, volume / 200f));
            view.remove("Status");
        }
        if (client.screen instanceof FieldTerminalScreen screen) {
            var old = screen.view;
            screen.view = view;
            if(view.contains("Map"))screen.map=view.getCompound("Map");
            String result = view.getString("Status");
            if (!result.isEmpty()&&!result.equals("map_data")) screen.status = result;
            if(result.equals("peer_invited")||result.equals("peer_connected")){screen.app=5;screen.init();}
            else if(screen.app==5&&(old.getBoolean("PeerAccess")!=view.getBoolean("PeerAccess")||
                    old.getBoolean("CanInvitePeer")!=view.getBoolean("CanInvitePeer")||old.getBoolean("PeerInvite")!=view.getBoolean("PeerInvite")||!old.getCompound("PeerFirmware").equals(view.getCompound("PeerFirmware"))))screen.init();
            else if(screen.app==8&&old.getInt("HoundStage")!=view.getInt("HoundStage"))screen.init();
            else if(screen.app==9&&!old.getCompound("Team").equals(view.getCompound("Team")))screen.init();
            if (old.getBoolean("Register") && !view.getBoolean("Register")) client.setScreen(new FieldTerminalScreen(view));
            else if (!old.getBoolean("Register") && view.getBoolean("Register")) client.setScreen(new FieldTerminalScreen(view));
            else if (screen.app == 2 && old.getInt("Channel") != view.getInt("Channel") && screen.secondary != null)
                screen.secondary.setValue(frequency(view.getInt("Channel")));
        } else if (view.getBoolean("Open")) {
            var screen=new FieldTerminalScreen(view);
            if(screen.status.equals("peer_invited")||screen.status.equals("peer_connected"))screen.app=5;
            client.setScreen(screen);
        }
    }

    private static void send(String action, Consumer<CompoundTag> fill) {
        var request = new CompoundTag();
        request.putString("Action", action);
        fill.accept(request);
        PacketDistributor.sendToServer(new FieldTerminal.Action(request));
    }

    private static String frequency(int value) { return String.format(java.util.Locale.ROOT, "%.2f", value / 100.0); }

    @EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Keys {
        @SubscribeEvent public static void register(RegisterKeyMappingsEvent event) { event.register(OPEN); }
    }

    @EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
    public static final class Client {
        private static final net.minecraft.world.item.ItemStack PORT_ITEM=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.TRIPWIRE_HOOK);

        @SubscribeEvent public static void hand(net.neoforged.neoforge.client.event.RenderHandEvent event){
            var client=Minecraft.getInstance();
            if(System.nanoTime()>=showPortUntil||client.player==null||event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND)return;
            event.setCanceled(true);
            var pose=event.getPoseStack();
            boolean left=client.player.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT;
            pose.pushPose();
            pose.translate(left?-.58:.58,-.54,-.74);
            var mode=left?net.minecraft.world.item.ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                    :net.minecraft.world.item.ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
            client.gameRenderer.itemInHandRenderer.renderItem(client.player,PORT_ITEM,mode,left,pose,event.getMultiBufferSource(),event.getPackedLight());
            pose.popPose();
        }

        @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
            var client = Minecraft.getInstance();
            if (client.player == null || client.screen != null) return;
            if (OPEN.consumeClick()) send("open", request -> {});
        }
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return !view.getBoolean("Register"); }
    @Override public void onClose() { if (shouldCloseOnEsc()) super.onClose(); }
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float delta) {}

    @Override protected void init() {
        clearWidgets();
        controls.clear();
        pressedWidget=null;
        editingText=null;
        editingWave=null;
        setFocused(null);
        int page=view.getBoolean("Register")?-2:app;
        if(page!=controlPage)controlIndex=0;
        controlPage=page;
        entry = null;
        secondary = null;
        interfaceScale=Math.min(width*.375f/DESKTOP_W,height*.51f/DESKTOP_H);
        desktopLeft=(Math.round(width/interfaceScale)-DESKTOP_W)/2;
        desktopTop=(Math.round(height/interfaceScale)-DESKTOP_H)/2;
        panelWidth=308;
        panelHeight=view.getBoolean("Register")?145:app==0?105:202;
        var pos=view.getBoolean("Register")?new Position((DESKTOP_W-panelWidth)/2,(DESKTOP_H-panelHeight)/2):
                windowPositions.getOrDefault(app,new Position(DESKTOP_W-panelWidth-13,(DESKTOP_H-panelHeight)/2+4));
        left=desktopLeft+Math.clamp(pos.x(),0,DESKTOP_W-panelWidth);
        top=desktopTop+Math.clamp(pos.y(),22,DESKTOP_H-panelHeight-12);
        if(view.getBoolean("Register")){
            int x=left+14,w=panelWidth-28;
            entry=field(x,top+50,w,24,view.getString("Name"));
            if(!view.getBoolean("HasAge")){
                button(x,top+79,24,Component.literal("−"),()->age=Math.max(15,age-1));
                button(x+w-24,top+79,24,Component.literal("+"),()->age=Math.min(40,age+1));
            }
            button(x,top+panelHeight-26,w,label("confirm"),this::register);
            return;
        }
        int x=left+13,w=panelWidth-24,y=top+48;
        if (app == 1) {
            var addresses = view.getList("Addresses", Tag.TAG_STRING);
            for (int i = 0; i < addressFields.length; i++) {
                int row=y+32+i*17;
                var field=field(x+27,row,w-27,12,i<addresses.size()?addresses.getString(i):"");
                field.setHint(Component.literal("UESC-___-___"));
                field.setFilter(value->value.matches("[A-Za-z0-9-]*"));
                addressFields[i]=field;
            }
            button(x+27,top+panelHeight-32,w-27,label("save"),this::saveAddresses);
        } else if (app == 2) {
            secondary = field(x, y - 14, 54, 6, frequency(view.getInt("Channel")));
            button(x + 57, y - 14, 32, label("ok"), this::tune);
            button(x+92,y-14,w-134,label("archive"),()->send("archive",data->{}));
            scrollButtons(x+w-40,y-14);
            entry = field(x, top + panelHeight - 53, w, 200, "");
            button(x, top + panelHeight - 30, w / 3, label("send"), () -> message(false));
            button(x + w / 3 + 2, top + panelHeight - 30, w / 3, label("global"), () -> message(true));
            button(x + 2 * (w / 3) + 4, top + panelHeight - 30, w - 2 * (w / 3) - 4,
                    label("color"), () -> color = (color + 1) % COLORS.length);
        } else if (app == 3 && archive == -1) {
            button(x, y + 19, w, label("archives"), () -> { archive = 0; init(); });
            button(x, y + 42, w, label("records"), () -> { archive = -2; init(); });
            button(x, y + 65, w, label("firmware"), () -> { archive = -3; init(); });
        } else if (app==3&&archive==-3){
            int index=0;
            var files=view.getCompound("FirmwareFiles");
            for(String id:files.getAllKeys().stream().sorted().toList()){
                var file=files.getCompound(id);
                button(x,y+15+index++*18,w,Component.literal(file.getString("Name")),()->{
                    var parts=new ArrayList<String>();
                    for(Tag raw:file.getList("Items",Tag.TAG_STRING))parts.add(label("firmware_"+raw.getAsString()).getString());
                    status=String.join(" · ",parts);
                });
                if(index>=5)break;
            }
        } else if (app == 3 && archive == -2) {
            int section=(w-44)/2;
            button(x,y+15,section,label("older"),()->{memoryIndex++;scroll=0;});
            button(x+section+2,y+15,section,label("newer"),()->{memoryIndex=Math.max(0,memoryIndex-1);scroll=0;});
            scrollButtons(x+w-40,y+15);
        } else if (app == 3 && archive >= 0) {
            int section=(w-44)/2;
            button(x,y+5,section,label("older"),()->{archive++;scroll=0;});
            button(x+section+2,y+5,section,label("newer"),()->{archive=Math.max(0,archive-1);scroll=0;});
            scrollButtons(x+w-40,y+5);
        } else if (app == 4) {
            button(x, y + 28, w / 2, label("volume", "−"), () -> setting("Volume", -10));
            button(x + w / 2 + 2, y + 28, w / 2 - 2, label("volume", "+"), () -> setting("Volume", 10));
            button(x,y+52,w/2,label("font","−"),()->setting("Font",-5));
            button(x+w/2+2,y+52,w/2-2,label("font","+"),()->setting("Font",5));
            if (view.getBoolean("Booster")) {
                entry = field(x, y + 87, w, 24, view.getString("Alias"));
                button(x, y + 108, w, label("alias"), () -> send("alias", data -> data.putString("Text", entry.getValue())));
            }
        } else if(app==5){
            if(view.getBoolean("PeerInvite")){
                button(x,y+12,w,label("peer_accept"),()->send("peer_accept",data->{}));
            }else if(view.getBoolean("PeerAccess")){
                button(x,y,w/3,label("firmware"),()->{peerPage=0;init();});
                button(x+w/3+2,y,w/3-2,label("radio"),()->{peerPage=1;init();});
                button(x+2*(w/3)+2,y,w/3-2,label("records"),()->{peerPage=2;init();});
                int index=1;
                if(peerPage==0)for(String id:VantFiles.FIRMWARE){
                    if(!view.getCompound("PeerFirmware").contains(id))continue;
                    button(x,y+index++*19,w,label("take_firmware",label("firmware_"+id)),
                            ()->send("peer_extract",data->data.putString("Id",id)));
                }
                if(peerPage==1)scrollButtons(x+w-40,y+21);
                if(view.getBoolean("CanInvitePeer"))button(x,top+panelHeight-39,w,label("invite_team"),()->team("invite_peer",""));
                if(peerPage==2){
                    button(x,y+21,w/2,label("older"),()->memoryIndex++);
                    button(x+w/2+2,y+21,w/2-2,label("newer"),()->memoryIndex=Math.max(0,memoryIndex-1));
                }
            }else if(view.getBoolean("PeerDown")){
                entry=field(x,y+18,75,3,"");
                button(x+79,y+18,Math.max(35,w-79),label("unlock"),()->send("peer_hack",data->data.putString("Text",entry.getValue())));
            }
        } else if(app==7){
            var tracks=tracks();
            if(!tracks.isEmpty()){
                button(x,y+13,32,Component.literal("‹"),()->trackIndex=Math.floorMod(trackIndex-1,tracks().size()));
                button(x+35,y+13,32,Component.literal("›"),()->trackIndex=Math.floorMod(trackIndex+1,tracks().size()));
                button(x+71,y+13,w-71,label("playlist"),()->{
                    var id=tracks().get(Math.floorMod(trackIndex,tracks().size()));
                    if(!playlist.remove(id))playlist.add(id);
                });
                button(x,y+35,w/2,label("play"),()->music(false,0));
                button(x+w/2+2,y+35,w/2-2,label("stop"),()->music(true,0));
                button(x,y+56,w/2,label("repeat"),()->repeat=!repeat);
                button(x+w/2+2,y+56,w/4-2,Component.literal("−"),()->changeVolume(-5));
                button(x+3*w/4+2,y+56,w/4-2,Component.literal("+"),()->changeVolume(5));
                entry=field(x,y+78,50,4,"0");
                button(x+53,y+78,w-53,label("seek"),()->{
                    try{music(false,Math.clamp(Integer.parseInt(entry.getValue()),0,3600)*20);}
                    catch(NumberFormatException ignored){status="bad_frequency";}
                });
            }
        } else if(app==8&&!view.getBoolean("HoundSpent")){
            int stage=view.getInt("HoundStage");
            if(stage==0)button(x,y+12,w,label("hound_start"),()->send("hound_start",data->{}));
            else if(stage<=3){
                int slider=(w-8)/3;
                for(int i=0;i<3;i++){
                    var control=new WaveSlider(i,x+i*(slider+4),y+61,slider);
                    addRenderableWidget(control);
                    controls.add(new Control(control,()->editingWave=control));
                }
                button(x,y+84,w,label("wave_lock"),()->send("hound_tune",data->data.putIntArray("Values",tuning.clone())));
            }else if(stage==4){
                entry=field(x,y+19,w/2,3,"");
                button(x+w/2+3,y+19,w/2-3,label("confirm"),()->send("hound_charge",data->data.putString("Text",entry.getValue())));
            }
        } else if(app==9){
            var team=view.getCompound("Team");
            var roster=team.getList("Members",Tag.TAG_COMPOUND);
            if(!team.getString("Invite").isEmpty())
                button(x,y+13,w,label("accept_team",team.getString("Invite")),()->team("accept",""));
            if(roster.isEmpty()){
                button(x,y+36,w,label("create_team"),()->team("create",""));
            }else{
                button(x,y+22,w/2,label("leave_team"),()->team("leave",""));
                button(x+w/2+2,y+22,w/2-2,label("next_member"),()->teamIndex=Math.floorMod(teamIndex+1,roster.size()));
                if(team.getBoolean("Leader")){
                    entry=field(x,y+47,w,17,"");
                    button(x,y+69,w,label("invite_team"),()->team("invite",entry.getValue()));
                    button(x,y+91,w/2,label("kick"),()->team("kick",roster.getCompound(Math.floorMod(teamIndex,roster.size())).getString("Id")));
                    button(x+w/2+2,y+91,w/2-2,label("leader"),()->team("leader",roster.getCompound(Math.floorMod(teamIndex,roster.size())).getString("Id")));
                }
            }
        }
    }

    @Override public void tick() {
        if (!view.getBoolean("Register") && ++ticks % (app==6?40:20) == 0) send(app==6?"map":"sync", data -> {});
    }

    private EditBox field(int x, int y, int w, int maxLength, String value) {
        var box=new EditBox(font,x,y,w,16,Component.empty());
        box.setMaxLength(maxLength);
        box.setValue(value);
        box.setTextColor(PALE);
        addRenderableWidget(box);
        controls.add(new Control(box,()->editText(box)));
        return box;
    }

    private void button(int x,int y,int w,Component label,Runnable action){
        if(w<=0)return;
        var widget=new PanelButton(x,y,w,label,action);
        addRenderableWidget(widget);
        controls.add(new Control(widget,action));
    }

    private void scrollButtons(int x,int y){
        button(x,y,18,label("up_short"),()->scroll++);
        button(x+21,y,18,label("down_short"),()->scroll=Math.max(0,scroll-1));
    }

    private final class PanelButton extends Button {
        PanelButton(int x,int y,int width,Component title,Runnable run){
            super(x,y,VantScreen.buttonWidth(font,title.getString(),width),15,title,ignored->run.run(),java.util.function.Supplier::get);
        }

        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float delta){
            VantScreen.drawButtonFace(g,font,getX(),getY(),getWidth(),getMessage().getString(),false,
                    isHovered()||keyboardFocus&&isSelected(this));
        }
    }

    private final class WaveSlider extends net.minecraft.client.gui.components.AbstractSliderButton {
        private final int axis;

        WaveSlider(int axis,int x,int y,int width){
            super(x,y,width,18,Component.literal(Integer.toString(tuning[axis])),tuning[axis]/(double)(UesSignal.LIMITS[axis]-1));
            this.axis=axis;
        }

        void step(int direction){
            int max=UesSignal.LIMITS[axis]-1;
            tuning[axis]=Math.clamp(tuning[axis]+direction,0,max);
            value=tuning[axis]/(double)max;
            updateMessage();
        }

        @Override protected void updateMessage(){setMessage(Component.literal(Integer.toString(tuning[axis])));}
        @Override protected void applyValue(){tuning[axis]=(int)Math.round(value*(UesSignal.LIMITS[axis]-1));}
        @Override public void renderWidget(GuiGraphics g,int mx,int my,float delta){
            int x=getX(),y=getY(),w=getWidth();
            g.fill(x,y,x+w,y+18,VantScreen.BLACK);
            g.fill(x+2,y+13,x+2+(int)((w-4)*value),y+16,editingWave==this?PALE:GOLD);
            g.renderOutline(x,y,w,18,isSelected(this)?GOLD:VantScreen.BORDER);
            g.drawString(font,getMessage(),x+4,y+3,PALE,false);
        }
    }

    private void saveAddresses(){
        var values=new ArrayList<String>();
        for(var field:addressFields){
            String value=field.getValue().strip().toUpperCase(java.util.Locale.ROOT);
            if(value.isEmpty())continue;
            if(!value.matches("UESC-[A-Z0-9]{3}-[A-Z0-9]{3}")){
                status="bad_address";
                for(int i=0;i<controls.size();i++)if(controls.get(i).widget()==field){controlIndex=i;break;}
                editText(field);
                return;
            }
            values.add(value);
        }
        send("addresses",data->data.putString("Text",String.join(" ",values)));
    }

    private void register() {
        send("register", data -> { data.putString("Name", entry.getValue()); data.putInt("Age", age); });
    }

    private java.util.List<Integer> apps(){
        var available=new ArrayList<Integer>(java.util.List.of(0,1,2,3,4,5));
        String[] extensions={"map","music","hound","group"};
        for(int i=0;i<extensions.length;i++)if(view.getCompound("Firmware").contains(extensions[i]))available.add(6+i);
        return available;
    }

    private void select(){
        if(app>=0)return;
        var available=apps();
        openApp(available.get(Math.floorMod(selected,available.size())));
    }

    private void openApp(int id){
        if(app==id)return;
        app=id;
        archive=-1;
        peerPage=0;
        scroll=0;
        if(app==6)send("map",data->{});
        init();
    }

    private void armPort(){
        send("arm_port",data->{});
        super.onClose();
    }

    private boolean isSelected(net.minecraft.client.gui.components.AbstractWidget widget){
        return !controls.isEmpty()&&controls.get(Math.min(controlIndex,controls.size()-1)).widget()==widget;
    }

    private void editText(EditBox box){
        finishEditing();
        editingText=box;
        box.setFocused(true);
        box.moveCursorToEnd(false);
    }

    private boolean finishEditing(){
        boolean changed=editingText!=null||editingWave!=null;
        if(editingText!=null)editingText.setFocused(false);
        editingText=null;
        editingWave=null;
        return changed;
    }

    private void accept(){
        if(finishEditing())return;
        if(app<0&&!view.getBoolean("Register")){select();return;}
        if(!controls.isEmpty())controls.get(Math.min(controlIndex,controls.size()-1)).action().run();
    }

    private void navigate(int horizontal,int vertical){
        keyboardFocus=true;
        if(editingText!=null&&horizontal!=0){
            editingText.keyPressed(horizontal<0?GLFW.GLFW_KEY_LEFT:GLFW.GLFW_KEY_RIGHT,0,0);
            return;
        }
        if(editingWave!=null&&horizontal!=0){editingWave.step(horizontal);return;}
        if(vertical!=0)finishEditing();
        if(app<0&&!view.getBoolean("Register")){
            selected=nextTile(selected,apps().size(),horizontal,vertical);
            return;
        }
        if(controls.isEmpty()){
            scroll=Math.max(0,scroll-vertical);
            return;
        }
        controlIndex=Math.min(controlIndex,controls.size()-1);
        var current=controls.get(controlIndex).widget();
        double cx=current.getX()+current.getWidth()/2.0,cy=current.getY()+current.getHeight()/2.0;
        int next=controlIndex;
        double best=Double.POSITIVE_INFINITY;
        for(int i=0;i<controls.size();i++){
            var candidate=controls.get(i).widget();
            double dx=candidate.getX()+candidate.getWidth()/2.0-cx,dy=candidate.getY()+candidate.getHeight()/2.0-cy;
            double forward=dx*horizontal+dy*vertical;
            if(forward<=(horizontal==0?8:1))continue;
            double side=Math.abs(dx*vertical+dy*horizontal);
            if(horizontal!=0&&side>12)continue;
            double score=horizontal==0?forward*100+side:forward+side*2;
            if(score<best){best=score;next=i;}
        }
        controlIndex=next;
    }

    static int nextTile(int selected,int count,int horizontal,int vertical){
        if(count<=0)return 0;
        selected=Math.clamp(selected,0,count-1);
        int column=selected/COL_ROWS,row=selected%COL_ROWS;
        if(horizontal!=0){
            int nextStart=(column+horizontal)*COL_ROWS;
            return nextStart<0||nextStart>=count?selected:Math.min(count-1,nextStart+row);
        }
        int start=column*COL_ROWS;
        int length=Math.min(COL_ROWS,count-start);
        return start+Math.floorMod(row+vertical,length);
    }

    private void team(String op,String text){
        send("team",data->{data.putString("Op",op);data.putString("Text",text);});
    }

    private java.util.List<String> tracks(){
        var files=view.getCompound("Music");
        return files.getAllKeys().stream().filter(id->files.getCompound(id).getString("Kind").equals("music")).sorted().toList();
    }

    private void changeVolume(int delta){
        musicVolume=Math.clamp(musicVolume+delta,0,100);
        send("music",data->{data.putInt("Volume",musicVolume);data.putBoolean("Adjust",true);});
    }

    private void music(boolean stop,int seek){
        var tracks=tracks();
        if(tracks.isEmpty())return;
        send("music",data->{
            data.putString("Id",tracks.get(Math.floorMod(trackIndex,tracks.size())));
            data.putInt("Volume",musicVolume);data.putInt("Seek",seek);
            data.putBoolean("Repeat",repeat);data.putBoolean("Stop",stop);
            var ids=new net.minecraft.nbt.ListTag();
            for(String id:playlist)ids.add(net.minecraft.nbt.StringTag.valueOf(id));
            data.put("Queue",ids);
        });
    }
    private void back() {
        if(finishEditing()||view.getBoolean("Register"))return;
        if (app == 3 && archive != -1) archive = -1;
        else app = -1;
        scroll = 0;
        init();
    }

    private void setting(String key, int delta) {
        send("settings", tag -> {
            for (String field : new String[]{"Volume", "Font"}) tag.putInt(field, view.getInt(field) + (field.equals(key) ? delta : 0));
        });
    }

    private void tune() {
        try {
            var scaled = new java.math.BigDecimal(secondary.getValue().strip().replace(',', '.')).movePointRight(2);
            int value = scaled.intValueExact();
            send("channel", data -> data.putInt("Value", value));
        } catch (IllegalArgumentException | ArithmeticException error) { status = "bad_frequency"; }
    }

    private void message(boolean global) {
        String text = entry.getValue();
        if (text.isBlank()) return;
        send("message", data -> { data.putString("Text", text); data.putBoolean("Global", global); data.putInt("Color", color); });
        entry.setValue("");
        scroll = 0;
    }

    @Override public boolean mouseClicked(double x,double y,int button){
        if(button!=0)return false;
        keyboardFocus=false;
        x/=interfaceScale;
        y/=interfaceScale;
        int right=desktopLeft+DESKTOP_W;
        if(!view.getBoolean("Register")&&y>=desktopTop+4&&y<desktopTop+19){
            if(x>=right-55&&x<right-5){onClose();return true;}
            if(x>=right-112&&x<right-59){armPort();return true;}
        }
        boolean inside=app>=0||view.getBoolean("Register");
        if(inside&&x>=left&&x<left+panelWidth&&y>=top&&y<top+panelHeight){
            if(app>=0&&y<top+20){
                if(x>=left+panelWidth-23){finishEditing();app=-1;init();return true;}
                if(app==3&&archive!=-1&&x<left+24){finishEditing();back();return true;}
                draggingWindow=true;
                dragX=(int)x-left;
                dragY=(int)y-top;
                return true;
            }
            for(int i=0;i<controls.size();i++){
                var widget=controls.get(i).widget();
                if(!widget.isMouseOver(x,y))continue;
                finishEditing();
                controlIndex=i;
                if(widget instanceof EditBox box){editingText=box;box.setFocused(true);}
                else if(widget instanceof WaveSlider slider)editingWave=slider;
                pressedWidget=widget;
                return widget.mouseClicked(x,y,button);
            }
            finishEditing();
            return true;
        }
        if(!view.getBoolean("Register"))for(int i=desktopTiles.size()-1;i>=0;i--){
            var tile=desktopTiles.get(i);
            if(!tile.contains(x,y))continue;
            draggedApp=tile.id();
            dragStartX=x;
            dragStartY=y;
            dragX=(int)x-tile.x();
            dragY=(int)y-tile.y();
            iconMoved=false;
            return true;
        }
        return false;
    }

    @Override public boolean mouseReleased(double x,double y,int button){
        if(button!=0)return false;
        if(draggingWindow){draggingWindow=false;return true;}
        if(draggedApp>=0){
            int id=draggedApp;
            draggedApp=-1;
            if(iconMoved){
                var pos=icons.get(id);
                send("desktop_layout",data->{data.putInt("App",id);data.putInt("X",pos.x());data.putInt("Y",pos.y());});
            }else{
                selected=Math.max(0,apps().indexOf(id));
                openApp(id);
            }
            return true;
        }
        var widget=pressedWidget;
        pressedWidget=null;
        return widget!=null&&widget.mouseReleased(x/interfaceScale,y/interfaceScale,button);
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button!=0)return false;
        x/=interfaceScale;
        y/=interfaceScale;
        if(draggingWindow){
            int nx=Math.clamp((int)x-dragX,desktopLeft,desktopLeft+DESKTOP_W-panelWidth);
            int ny=Math.clamp((int)y-dragY,desktopTop+22,desktopTop+DESKTOP_H-panelHeight-12);
            for(var control:controls){
                var widget=control.widget();
                widget.setX(widget.getX()+nx-left);
                widget.setY(widget.getY()+ny-top);
            }
            left=nx;
            top=ny;
            windowPositions.put(app,new Position(left-desktopLeft,top-desktopTop));
            return true;
        }
        if(draggedApp>=0){
            if(Math.abs(x-dragStartX)+Math.abs(y-dragStartY)>=4)iconMoved=true;
            if(iconMoved)icons.put(draggedApp,new Position(
                    Math.clamp((int)x-dragX-desktopLeft,3,DESKTOP_W-TILE_W-3),
                    Math.clamp((int)y-dragY-desktopTop,23,DESKTOP_H-TILE_H-13)));
            return true;
        }
        return pressedWidget!=null&&pressedWidget.mouseDragged(x,y,button,dx/interfaceScale,dy/interfaceScale);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        x/=interfaceScale;
        y/=interfaceScale;
        if(app<0||x<left||x>=left+panelWidth||y<top||y>=top+panelHeight)return false;
        scroll=Math.max(0,scroll+(vertical<0?1:vertical>0?-1:0));
        return true;
    }

    @Override public boolean charTyped(char character,int modifiers){
        return editingText!=null&&editingText.charTyped(character,modifiers);
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(key==GLFW.GLFW_KEY_UP){navigate(0,-1);return true;}
        if(key==GLFW.GLFW_KEY_DOWN){navigate(0,1);return true;}
        if(key==GLFW.GLFW_KEY_LEFT||key==GLFW.GLFW_KEY_RIGHT){
            if(editingText!=null)editingText.keyPressed(key,scan,modifiers);
            else navigate(key==GLFW.GLFW_KEY_LEFT?-1:1,0);
            return true;
        }
        if(key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER){accept();return true;}
        if(key==GLFW.GLFW_KEY_ESCAPE){
            if(editingText!=null||editingWave!=null||app>=0)back();
            else onClose();
            return true;
        }
        if(editingText!=null)return editingText.keyPressed(key,scan,modifiers);
        if(key==GLFW.GLFW_KEY_BACKSPACE&&app>=0)back();
        return true;
    }

    @Override public void render(GuiGraphics g, int mx, int my, float delta) {
        VantScreen.drawTerminalBackdrop(minecraft,g,width,height,delta);
        g.pose().pushPose();
        g.pose().scale(interfaceScale,interfaceScale,1f);
        mx=(int)(mx/interfaceScale);
        my=(int)(my/interfaceScale);
        int right=left+panelWidth,bottom=top+panelHeight,x=left+13,y=top+32;
        boolean register=view.getBoolean("Register");
        int displayRight=right;
        if(!register)drawDesktop(g,mx,my);
        if(!register&&app<0){g.pose().popPose();return;}
        g.pose().pushPose();
        g.pose().translate(0,0,20);
        drawWindow(g,right,bottom,mx,my,register);
        if (view.getBoolean("Register")) {
            g.drawString(font, label(view.getBoolean("HasAge") ? "rename" : "register"), x, y, PALE, false);
            if (!view.getBoolean("HasAge")) g.drawCenteredString(font, label("age", age), (left + displayRight) / 2, top + 83, GOLD);
        } else if (app == 0) {
            long seconds = view.getLong("Remaining") / 20;
            g.drawString(font, label(view.getBoolean("InRaid") ? "raid_time" : "outside_raid",
                    String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)), x, y + 14, PALE, false);
            if (view.contains("Lift")) g.drawString(font, label(view.getBoolean("LiftBroken") ? "lift_broken" : "lift_ready",
                    view.getInt("Lift")), x, y + 31, GOLD, false);
            else g.drawString(font, label("no_lift"), x, y + 31, DIM, false);
        } else if (app == 1) {
            g.drawString(font, view.getString("Name") + "    " + view.getString("Code"), x, y + 3, GOLD, false);
            g.drawString(font, label("age", view.getInt("Age")), x, y + 20, PALE, false);
            g.drawString(font,label("addresses"),x,y+34,DIM,false);
            for(int i=0;i<addressFields.length;i++){
                int row=y+48+i*17;
                var field=addressFields[i];
                boolean valid=field!=null&&field.getValue().toUpperCase(java.util.Locale.ROOT).matches("UESC-[A-Z0-9]{3}-[A-Z0-9]{3}");
                g.fill(x,row,x+21,row+16,valid?0xff594327:0xff302016);
                g.hLine(x,x+20,row,valid?0xffdaa865:0xff7c5537);
                g.drawCenteredString(font,"0"+(i+1),x+10,row+4,valid?GOLD:DIM);
            }
        } else if (app == 2) {
            g.fill(displayRight - 19, bottom - 37, displayRight - 8, bottom - 32, 0xff000000 | COLORS[color]);
            messages(g, view, x, y + 25, displayRight - 6, bottom - 57);
        } else if (app == 3 && archive >= 0) {
            var files = view.getList("Archives", Tag.TAG_COMPOUND);
            if (files.isEmpty()) g.drawString(font, label("empty"), x, y, DIM, false);
            else {
                archive = Math.min(archive, files.size() - 1);
                g.drawString(font, label("archive_number", files.size() - archive), x, y, GOLD, false);
                messages(g, files.getCompound(files.size() - 1 - archive), x, y + 43, displayRight - 6, bottom - 21);
            }
        } else if(app==3&&archive==-2){
            var files=view.getCompound("Records");
            var notes=files.getAllKeys().stream().sorted().toList();
            if(notes.isEmpty())g.drawString(font,label("empty"),x,y,DIM,false);
            else{
                memoryIndex=Math.min(memoryIndex,notes.size()-1);
                var note=files.getCompound(notes.get(memoryIndex));
                g.drawString(font,note.getString("Name"),x,y,GOLD,false);
                if(note.getString("Kind").equals("picture"))drawRecordPicture(g,note,x,y+50,displayRight-7-x,bottom-y-66);
                else {
                    var lines=font.split(Component.literal(note.getString("Text")),displayRight-7-x);
                    int capacity=Math.max(1,(bottom-y-66)/10);
                    int start=Math.min(scroll,Math.max(0,lines.size()-capacity));
                    for(int i=0;i<capacity&&i+start<lines.size();i++)
                        g.drawString(font,lines.get(i+start),x,y+51+i*10,PALE,false);
                }
            }
        }else if(app==3&&archive==-3){
            g.drawString(font,label(view.getCompound("FirmwareFiles").isEmpty()?"empty":"firmware"),x,y,DIM,false);
        }else if(app==4){
            g.drawString(font,"♪ "+view.getInt("Volume")+"%   Aa "+view.getInt("Font")+"%",x,y+9,GOLD,false);
        }else if(app==5){
            if(view.getBoolean("PeerAccess")&&peerPage==1)messages(g,view.getCompound("PeerMessages"),x,y+39,displayRight-6,bottom-18);
            else if(view.getBoolean("PeerAccess")&&peerPage==2){
                var notes=view.getList("PeerNotes",Tag.TAG_COMPOUND);
                if(notes.isEmpty())g.drawString(font,label("empty"),x,y+59,DIM,false);
                else{
                    memoryIndex=Math.min(memoryIndex,notes.size()-1);
                    var note=notes.getCompound(memoryIndex);
                    g.drawString(font,note.getString("Name"),x,y+58,GOLD,false);
                    g.drawWordWrap(font,Component.literal(note.getString("Text")),x,y+72,displayRight-7-x,PALE);
                }
            }else if(view.getBoolean("PeerDown")&&!view.getBoolean("PeerAccess")){
                g.drawString(font,label("hack_hint"),x,y,GOLD,false);
                g.drawString(font,label("hack_attempts",view.getInt("GuessesLeft")),x,y+38,GOLD,false);
                var hints=view.getList("Hints",Tag.TAG_COMPOUND);
                for(int i=0;i<hints.size();i++){
                    var hint=hints.getCompound(i);
                    g.drawString(font,label("hack_row",hint.getString("Guess"),hint.getInt("Exact"),hint.getInt("Partial")),
                            x,y+52+i*12,i==hints.size()-1?GOLD:DIM,false);
                }
            }else if(view.getBoolean("Peer")&&!view.getBoolean("PeerAccess"))g.drawString(font,label("peer_wait"),x,y,DIM,false);
            else if(!view.getBoolean("Peer")&&!view.getBoolean("PeerInvite"))g.drawString(font,label("peer_instruction"),x,y,DIM,false);
        }else if(app==6){
            renderMap(g,x,y,displayRight-6,bottom-19);
        }else if(app==7){
            var tracks=tracks();
            if(tracks.isEmpty())g.drawString(font,label("empty"),x,y,DIM,false);
            else{
                String id=tracks.get(Math.floorMod(trackIndex,tracks.size()));
                g.drawString(font,(playlist.contains(id)?"+ ":"")+view.getCompound("Music").getCompound(id).getString("Name"),x,y,GOLD,false);
                g.drawString(font,musicVolume+"%  "+(repeat?"↻":""),x,y+118,DIM,false);
            }
        }else if(app==8){
            int stage=view.getInt("HoundStage");
            if(view.getBoolean("HoundSpent"))g.drawString(font,label("hound_spent"),x,y,GOLD,false);
            else if(stage==5)g.drawString(font,label("hound_armed"),x,y,GOLD,false);
            else if(stage==4)g.drawString(font,label("hound_pin",view.getInt("Pin")),x,y,GOLD,false);
            else if(stage>0){
                int w=displayRight-7-x;
                g.drawString(font,label("hound_stage",stage),x,y,GOLD,false);
                var target=view.getIntArray("Wave");
                if(target.length==3){
                    g.fill(x,y+13,x+w,y+69,0xff291b12);
                    VantScreen.plot(g,target,x,y+14,w,54,DIM,true);
                    VantScreen.plot(g,tuning,x,y+14,w,54,GOLD,false);
                }
            }
        }else if(app==9){
            var roster=view.getCompound("Team").getList("Members",Tag.TAG_COMPOUND);
            if(!roster.isEmpty()){
                var member=roster.getCompound(Math.floorMod(teamIndex,roster.size()));
                g.drawString(font,(member.getBoolean("Leader")?"★ ":"")+member.getString("Name"),x,y+2,GOLD,false);
            }
        }
        if(!status.isEmpty()||editingText!=null||editingWave!=null){
            String hint=editingText!=null?label("editing_text").getString():editingWave!=null?label("editing_wave").getString():label(status).getString();
            g.drawString(font,font.plainSubstrByWidth(hint,displayRight-x-6),x,bottom-10,DIM,false);
        }
        super.render(g,mx,my,delta);
        g.pose().popPose();
        g.pose().popPose();
    }

    private void renderMap(GuiGraphics g,int x,int y,int right,int bottom){
        var colors=map.getIntArray("Colors");
        int cells=(int)Math.sqrt(colors.length);
        if(cells<1){g.drawString(font,label("no_map"),x,y,DIM,false);return;}
        g.drawString(font,map.getString("Name"),x,y,GOLD,false);
        y+=13;
        int w=right-x,h=bottom-y;
        int rows=Math.min(49,Math.min(w,h));
        if(rows<1)return;
        int mw=w,mh=h;
        int worldWidth=map.getInt("Width"),worldHeight=map.getInt("Height");
        if(worldWidth>0&&worldHeight>0){
            if((long)worldWidth*h>(long)worldHeight*w)mh=Math.max(1,(int)((long)w*worldHeight/worldWidth));
            else mw=Math.max(1,(int)((long)h*worldWidth/worldHeight));
        }
        for(int i=0;i<rows;i++)for(int j=0;j<rows;j++){
            int color=colors[(i*cells/rows)*cells+j*cells/rows];
            g.fill(x+j*mw/rows,y+i*mh/rows,x+(j+1)*mw/rows,y+(i+1)*mh/rows,0xff000000|color);
        }
        if(worldWidth<=0||worldHeight<=0)return;
        for(var item:map.getList("Markers",Tag.TAG_COMPOUND)){
            var mark=(CompoundTag)item;
            var pos=net.minecraft.core.BlockPos.of(mark.getLong("Pos"));
            int px=x+(int)((pos.getX()-map.getInt("X"))/(double)worldWidth*mw);
            int py=y+(int)((pos.getZ()-map.getInt("Z"))/(double)worldHeight*mh);
            g.fill(px-1,py-1,px+2,py+2,0xffffbf5c);
        }
        if(map.contains("PlayerX")){
            double px=map.getDouble("PlayerX"),py=map.getDouble("PlayerY");
            if(px>=0&&px<1&&py>=0&&py<1){
                int xx=x+(int)(px*mw),yy=y+(int)(py*mh);
                g.fill(xx-2,yy-2,xx+3,yy+3,0xffff6743);
            }
        }
    }

    private void drawDesktop(GuiGraphics g,int mx,int my){
        int right=desktopLeft+DESKTOP_W,bottom=desktopTop+DESKTOP_H;
        VantScreen.drawCrt(g,desktopLeft,desktopTop,right,bottom);
        g.renderOutline(desktopLeft,desktopTop,DESKTOP_W,DESKTOP_H,VantScreen.BORDER);
        g.fill(desktopLeft+1,desktopTop+1,right-1,desktopTop+21,VantScreen.PANEL);
        g.hLine(desktopLeft+1,right-2,desktopTop+21,VantScreen.BORDER);
        g.drawString(font,"VPFT / VANT",desktopLeft+8,desktopTop+7,GOLD,false);
        g.drawString(font,view.getBoolean("Connected")?"● LINK":"● READY",desktopLeft+86,desktopTop+7,DIM,false);
        titleButton(g,right-112,desktopTop+4,53,label("port"),mx,my);
        titleButton(g,right-55,desktopTop+4,50,label("exit"),mx,my);
        VantScreen.drawWordmarkAt(g,font,(desktopLeft+right)/2,(desktopTop+22+bottom-12)/2,
                1.10f,0xbbc9915c,0x996d3e21);
        desktopTiles.clear();
        var available=apps();
        for(int i=0;i<available.size();i++){
            int id=available.get(i);
            int[] stored=view.getCompound("IconLayout").getIntArray(Integer.toString(id));
            Position initial=stored.length==2?new Position(stored[0],stored[1]):new Position(8+i/COL_ROWS*82,29+i%COL_ROWS*56);
            var position=icons.getOrDefault(id,initial);
            int x=desktopLeft+position.x(),y=desktopTop+position.y();
            var tile=new AppTile(id,x,y);
            desktopTiles.add(tile);
            boolean hot=tile.contains(mx,my)||draggedApp==id;
            VantScreen.drawDesktopIcon(g,font,APP_ICONS[id],label(APPS[id]),x,y,TILE_W,TILE_H,hot);
        }
        g.fill(desktopLeft+1,bottom-12,right-1,bottom-1,VantScreen.PANEL);
        if(!status.isEmpty()&&app<0)g.drawString(font,font.plainSubstrByWidth(label(status).getString(),DESKTOP_W-14),desktopLeft+7,bottom-10,DIM,false);
    }

    private void drawWindow(GuiGraphics g,int right,int bottom,int mx,int my,boolean register){
        VantScreen.drawWindowFrame(g,left,top,panelWidth,panelHeight,true);
        boolean subfolder=app==3&&archive!=-1;
        if(subfolder)titleButton(g,left+4,top+3,17,Component.literal("‹"),mx,my);
        g.drawString(font,register?title:label(APPS[app]),left+(subfolder?26:14),top+6,PALE,false);
        if(!register)titleButton(g,right-22,top+3,17,Component.literal("X"),mx,my);
    }

    private void titleButton(GuiGraphics g,int x,int y,int width,Component name,int mx,int my){
        VantScreen.drawButtonFace(g,font,x,y,width,name.getString(),false,mx>=x&&mx<x+width&&my>=y&&my<y+15);
    }

    private void drawRecordPicture(GuiGraphics g,CompoundTag picture,int x,int y,int width,int height){
        var pixels=picture.getByteArray("Pixels");
        var grid=VantWorkspace.Grid.read(picture);
        if(!VantWorkspace.validPixels(pixels,grid))return;
        int size=Math.max(1,Math.min(width/grid.width(),height/grid.height()));
        for(int row=0;row<grid.height();row++)for(int col=0;col<grid.width();col++){
            int ink=pixels[row*grid.width()+col];
            if(ink>=0)g.fill(x+col*size,y+row*size,x+(col+1)*size,y+(row+1)*size,VantScreen.inkColor(ink));
        }
    }

    private void scaledText(GuiGraphics g,String value,int x,int y,int maxWidth,int color){
        float scale=Math.clamp(view.getInt("Font"),80,125)/100f;
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().scale(scale,scale,1);
        g.drawString(font,font.plainSubstrByWidth(value,(int)(maxWidth/scale)),0,0,color,false);
        g.pose().popPose();
    }

    private void messages(GuiGraphics g, CompoundTag snapshot, int x, int y, int right, int bottom) {
        var messages = snapshot.getList("Messages", Tag.TAG_COMPOUND);
        int capacity = Math.max(1, (bottom - y) / 12);
        int end = Math.max(0, messages.size() - Math.min(scroll, Math.max(0, messages.size() - capacity)));
        int line = y;
        for (int i = Math.max(0, end - capacity); i < end; i++) {
            var message = messages.getCompound(i);
            String prefix = message.getBoolean("Global") ? "[*] " : "[" + frequency(message.getInt("Channel")) + "] ";
            scaledText(g,prefix+message.getString("From")+"  "+message.getString("Text"),x,line,right-x,
                    0xff000000 | COLORS[Math.clamp(message.getInt("Color"),0,15)]);
            line += 12;
        }
    }
}
