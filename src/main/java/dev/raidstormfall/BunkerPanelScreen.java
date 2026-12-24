package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

final class BunkerPanelScreen extends Screen {
    private static CompoundTag style=new CompoundTag();
    private static Object connection;
    private static final int LIMIT=40;

    private record Entry(String command,String response) {}
    private record Line(FormattedCharSequence text,int color) {}

    private final String welcome;
    private final List<Entry> transcript=new ArrayList<>();
    private final List<String> recall=new ArrayList<>();
    private List<Line> lines;
    private EditBox input;
    private int x,y,w,h,scroll,historyIndex;
    private String draft="";
    private boolean cleared;

    BunkerPanelScreen(CompoundTag view) {
        super(UiText.component("module.bunker_control"));
        welcome=view.getString("Text");
    }

    static CompoundTag style() {
        var current=Minecraft.getInstance().getConnection();
        if(current!=connection){connection=current;style=new CompoundTag();}
        return style;
    }

    static boolean styledScreen() {
        var screen=Minecraft.getInstance().screen;
        return screen instanceof BunkerPanelScreen || screen instanceof BunkerRepairScreen || screen instanceof BunkerModuleScreen || screen instanceof EnergyInsertionScreen
                ||screen instanceof TerminalsScreen terminal&&terminal.customStyle()
                ||screen instanceof LockerScreen||screen instanceof RecyclerScreen;
    }

    static void show(CompoundTag view) {
        if(view.contains("RepairMarks")){ZoneWandClient.repairMarks(view.getLongArray("RepairMarks"));return;}
        style();
        if(view.contains("Style"))style=view.getCompound("Style");
        var mc=Minecraft.getInstance();
        String kind=view.getString("Kind");
        if(view.getBoolean("Open")){
            if(view.contains("Form"))mc.setScreen(BunkerModuleScreen.create(view));
            else if(kind.equals("repair"))mc.setScreen(BunkerRepairScreen.create(view));
            else if(kind.equals("bunker_control"))mc.setScreen(new BunkerPanelScreen(view));
        } else if(mc.screen instanceof BunkerModuleScreen screen&&view.contains("Form")){
            screen.update(view);
        } else if(mc.screen instanceof BunkerRepairScreen repair&&kind.equals("repair")){
            repair.update(view);
        } else if(mc.screen instanceof BunkerPanelScreen panel&&kind.equals("bunker_control")){
            panel.reply(view);
        }
    }

    @Override protected void init(){
        w=Math.min(width-16,440); h=Math.min(height-16,238);
        x=(width-w)/2; y=(height-h)/2;
        String old=input==null?"":input.getValue();
        input=new EditBox(font,x+20,y+h-25,w-31,17,UiText.component("module.command"));
        input.setMaxLength(256);
        input.setHint(UiText.component("module.console_hint"));
        input.setValue(old);
        addRenderableWidget(input);
        setInitialFocus(input);
        lines=null;
    }

    private void submit(){
        String command=input.getValue().strip();
        if(command.isEmpty())return;
        if(recall.isEmpty()||!recall.getLast().equals(command))append(recall,command);
        historyIndex=recall.size();
        draft="";
        input.setValue("");
        scroll=0;
        if(command.equalsIgnoreCase("clear")){
            transcript.clear();
            cleared=true;
        } else{
            append(transcript,new Entry(command,null));
            PacketDistributor.sendToServer(new BunkerPanel.Request(command));
        }
        lines=null;
    }

    private static <T> void append(List<T> list,T entry){
        if(list.size()==LIMIT) list.removeFirst();
        list.add(entry);
    }

    private void reply(CompoundTag view){
        String command=view.getString("Command");
        if(command.isEmpty())return;
        for(int i=0;i<transcript.size();i++){
            var entry=transcript.get(i);
            if(entry.response()==null&&entry.command().equals(command)){
                String answer=view.getString("Text");
                transcript.set(i,new Entry(command,answer.length()>12_000?answer.substring(0,12_000)+"\n…":answer));
                lines=null;
                return;
            }
        }
    }

    private void recall(int delta){
        if(recall.isEmpty())return;
        if(historyIndex==recall.size()&&delta<0)draft=input.getValue();
        historyIndex=Math.clamp(historyIndex+delta,0,recall.size());
        input.setValue(historyIndex==recall.size()?draft:recall.get(historyIndex));
        input.moveCursorToEnd(false);
    }

    @Override public boolean keyPressed(int key,int scan,int mods){
        if(key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER){submit();return true;}
        if(key==GLFW.GLFW_KEY_UP||key==GLFW.GLFW_KEY_DOWN){recall(key==GLFW.GLFW_KEY_UP?-1:1);return true;}
        if(key==GLFW.GLFW_KEY_PAGE_UP||key==GLFW.GLFW_KEY_PAGE_DOWN){
            scroll=Math.max(0,scroll+(key==GLFW.GLFW_KEY_PAGE_UP?8:-8));return true;
        }
        return super.keyPressed(key,scan,mods);
    }

    private List<Line> output(){
        if(lines!=null)return lines;
        lines=new ArrayList<>();
        if(transcript.isEmpty()&&!cleared){
            wrap(UiText.text("module.console_welcome"),0xFF9FB5B7);
            wrap(welcome,0xFF78929A);
        } else for(var entry:transcript){
            wrap("> "+entry.command(),0xFFA8E1AF);
            if(entry.response()!=null&&!entry.response().isEmpty())wrap(entry.response(),0xFFDFE8DD);
        }
        return lines;
    }

    private void wrap(String text,int color){
        for(String row:text.split("\n",-1)){
            if(row.isEmpty())lines.add(new Line(FormattedCharSequence.EMPTY,color));
            else for(var line:font.split(Component.literal(row),w-32))lines.add(new Line(line,color));
        }
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        FieldUi.shade(g,width,height);
        FieldUi.terminalPanel(g,x,y,w,h);
        g.drawString(font,title,x+12,y+9,0xFF98D0BE,false);
        int bodyY=y+25, bodyBottom=y+h-31;
        g.fill(x+8,bodyY-2,x+w-8,bodyBottom,0xE00B1418);
        var rows=output();
        int visible=Math.max(1,(bodyBottom-bodyY)/11);
        scroll=Math.clamp(scroll,0,Math.max(0,rows.size()-visible));
        int end=rows.size()-scroll, start=Math.max(0,end-visible);
        g.enableScissor(x+10,bodyY,x+w-10,bodyBottom);
        for(int i=start;i<end;i++){
            var row=rows.get(i);
            g.drawString(font,row.text(),x+14,bodyY+(i-start)*11,row.color(),false);
        }
        g.disableScissor();
        if(scroll>0)g.drawString(font,"▲",x+w-15,bodyY+2,0xFF98D0BE,false);
        g.drawString(font,">",x+10,y+h-21,0xFFA8E1AF,false);
        super.render(g,mx,my,partial);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        if(vertical!=0){scroll=Math.max(0,scroll+(vertical>0?3:-3));return true;}
        return super.mouseScrolled(x,y,horizontal,vertical);
    }

    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial) {}
    @Override public boolean isPauseScreen(){return false;}
}
