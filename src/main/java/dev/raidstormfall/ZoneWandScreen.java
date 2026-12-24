package dev.raidstormfall;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.network.PacketDistributor;

final class ZoneWandScreen extends Screen {
    private static final int TEXT=0xFFE2ECEB,MUTED=0xFFA8B5B5;
    private static final String[] AXES={"X","Y","Z"};
    private final ZoneWands.Kind kind;
    private final Map<String,EditBox> fields=new LinkedHashMap<>();
    private final Map<String,String> typed=new LinkedHashMap<>();
    private CompoundTag view,draft;
    private int x,y,w,h,listW,right,rightW,page,rowCount;
    private boolean enabled,confirm,waiting;
    private String status;
    private long waitUntil;

    private ZoneWandScreen(CompoundTag view,ZoneWands.Kind kind){
        super(UiText.component("zonewand."+kind.id()));
        this.kind=kind;
        update(view);
    }

    static void receive(CompoundTag view){
        var client=Minecraft.getInstance();
        int id=view.getInt("Kind");
        if(id<0||id>=ZoneWands.Kind.values().length)return;
        var kind=ZoneWands.Kind.values()[id];
        if(client.screen instanceof ZoneWandScreen screen&&screen.kind==kind)screen.update(view);
        else client.setScreen(new ZoneWandScreen(view,kind));
    }

    private void update(CompoundTag incoming){
        String result=incoming.getString("Status");
        boolean keep=waiting&&(result.equals("coords")||result.equals("invalid")||result.equals("name")
                ||result.equals("id")||result.equals("duplicate")||result.equals("map_size")
                ||result.equals("missile_size")||result.equals("previewed"));
        view=incoming;
        draft=incoming.getCompound("Draft");
        if(!keep){typed.clear();enabled=draft.getBoolean("Enabled");}
        status=result;
        waiting=false;confirm=false;
        if(minecraft!=null)rebuild();
    }

    @Override protected void init(){rebuild();}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta){}
    @Override public void tick(){
        if(waiting&&System.currentTimeMillis()>=waitUntil){waiting=false;status="stale";rebuild();}
    }

    private void rebuild(){
        clearWidgets();
        fields.clear();
        w=Math.min(428,width-14);
        h=Math.min(height-10,230);
        x=(width-w)/2;y=(height-h)/2;
        listW=Math.min(132,Math.max(76,w/3));
        right=x+listW+20;
        rightW=x+w-8-right;
        button(x+w-30,y+5,22,"×",false,this::onClose);
        if(kind==ZoneWands.Kind.DEBUG)return;
        var rows=view.getList("Rows",Tag.TAG_COMPOUND);
        rowCount=Math.max(1,(h-87)/19);
        page=Math.clamp(page,0,Math.max(0,(rows.size()-1)/rowCount));
        button(x+8,y+28,listW,tr("new"),false,()->send("new",new CompoundTag()));
        for(int i=0;i<rowCount&&page*rowCount+i<rows.size();i++){
            var row=rows.getCompound(page*rowCount+i);
            if(kind==ZoneWands.Kind.MISSILE&&!row.getBoolean("Enabled")){
                entry(row,i,"○ ");
            }else entry(row,i,"");
        }
        int nav=(listW-4)/2;
        if(page>0)button(x+8,y+h-25,nav,"‹",false,()->change(-1));
        if((page+1)*rowCount<rows.size())button(x+12+nav,y+h-25,nav,"›",false,()->change(1));

        boolean existing=draft.contains("Key");
        field("Name",right,y+29,rightW,kind==ZoneWands.Kind.MAP?48:kind==ZoneWands.Kind.BARRIER?32:40,draft.getString("Name"),
                !existing||kind==ZoneWands.Kind.MISSILE);
        coordinates("A",y+58);coordinates("B",y+86);
        if(kind==ZoneWands.Kind.BARRIER){
            int half=(rightW-5)/2;
            field("Margin",right,y+114,half,3,Integer.toString(draft.getInt("Margin")),true);
            field("Delay",right+half+5,y+114,rightW-half-5,3,Integer.toString(draft.getInt("Delay")),true);
        }
        if(kind==ZoneWands.Kind.TOXIN)field("Rate",right,y+114,rightW,5,rateText(draft.getInt("Rate")),true);
        if(kind==ZoneWands.Kind.MISSILE)
            button(right,y+116,rightW,tr(enabled?"on":"off"),enabled,()->{enabled=!enabled;rebuild();});
        if(h>=184){
            int tool=(rightW-8)/3;
            button(right,y+140,tool,tr("here_a"),false,()->setHere("A"));
            button(right+tool+4,y+140,tool,tr("here_b"),false,()->setHere("B"));
            button(right+2*(tool+4),y+140,rightW-2*(tool+4),tr("preview"),false,this::preview);
        }
        boolean remove=existing&&kind!=ZoneWands.Kind.MAP;
        int gap=4,units=remove?3:2, bw=(rightW-(units-1)*gap)/units;
        int bottom=y+h-25;
        button(right,bottom,bw,tr("save"),false,this::save);
        button(right+bw+gap,bottom,remove?bw:rightW-bw-gap,tr("pick"),false,this::onClose);
        if(remove)button(right+2*(bw+gap),bottom,rightW-2*(bw+gap),tr(confirm?"confirm":"delete"),false,()->{
            if(confirm)send("delete",new CompoundTag());
            else{confirm=true;rebuild();}
        });
    }

    private void entry(CompoundTag row,int index,String prefix){
        String key=row.getString("Key");
        button(x+8,y+49+index*19,listW,prefix+row.getString("Name"),key.equals(draft.getString("Key")),()->{
            var input=new CompoundTag();
            input.putString("Key",key);
            send("load",input);
        });
    }

    private void change(int step){
        page+=step;
        rebuild();
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        if(!waiting&&vertical!=0&&x>=this.x&&x<this.x+listW+14&&y>=this.y+27&&y<this.y+h-25){
            change(vertical<0?1:-1);
            return true;
        }
        return super.mouseScrolled(x,y,horizontal,vertical);
    }

    private static String rateText(int rate){
        return java.math.BigDecimal.valueOf(rate,2).stripTrailingZeros().toPlainString();
    }

    private void coordinates(String prefix,int top){
        boolean has=draft.contains(prefix,Tag.TAG_LONG);
        var p=BlockPos.of(draft.getLong(prefix));
        int[] values={p.getX(),p.getY(),p.getZ()};
        int available=rightW-17-2*4;
        for(int i=0;i<3;i++){
            int left=right+17+i*4+available*i/3;
            int width=available*(i+1)/3-available*i/3;
            field(prefix+AXES[i],left,top,width,10,has?Integer.toString(values[i]):"",true);
        }
    }

    private void field(String key,int left,int top,int width,int limit,String value,boolean editable){
        if(width<12)return;
        var input=new EditBox(font,left,top,width,16,UiText.component("zonewand.field."+key));
        input.setMaxLength(limit);
        input.setValue(typed.getOrDefault(key,value));
        input.setEditable(editable&&!waiting);
        input.setResponder(next->typed.put(key,next));
        fields.put(key,input);
        addRenderableWidget(input);
    }

    private void setHere(String corner){
        if(!view.contains("Here",Tag.TAG_LONG))return;
        var pos=BlockPos.of(view.getLong("Here"));
        typed.put(corner+"X",Integer.toString(pos.getX()));
        typed.put(corner+"Y",Integer.toString(pos.getY()));
        typed.put(corner+"Z",Integer.toString(pos.getZ()));
        rebuild();
    }

    private void preview(){
        var values=new CompoundTag();
        try{readCorners(values);}
        catch(NumberFormatException invalid){status="coords";return;}
        send("preview",values);
    }

    private void readCorners(CompoundTag values){
        for(String point:new String[]{"A","B"})for(String axis:AXES)
            values.putInt(point+axis,Integer.parseInt(value(point+axis).strip()));
    }

    private void save(){
        var values=new CompoundTag();
        values.putString("Name",value("Name"));
        values.putBoolean("Enabled",enabled);
        try{
            readCorners(values);
            if(kind==ZoneWands.Kind.BARRIER){
                values.putInt("Margin",Integer.parseInt(value("Margin").strip()));
                values.putInt("Delay",Integer.parseInt(value("Delay").strip()));
            }
            if(kind==ZoneWands.Kind.TOXIN){
                String rate=value("Rate").strip().replace(',','.');
                if(!rate.matches("[0-9]{1,3}(\\.[0-9]{1,2})?"))throw new NumberFormatException();
                values.putInt("Rate",new java.math.BigDecimal(rate).movePointRight(2).intValueExact());
            }
        }catch(NumberFormatException|ArithmeticException invalid){status="coords";return;}
        send("save",values);
    }

    private String value(String key){
        EditBox field=fields.get(key);
        return field==null?"":field.getValue();
    }

    private void send(String operation,CompoundTag input){
        if(waiting)return;
        input.putString("World",view.getString("World"));
        PacketDistributor.sendToServer(new ZoneWands.Edit(kind.ordinal(),operation,input));
        waiting=true;
        waitUntil=System.currentTimeMillis()+4500;
        rebuild();
    }

    private void button(int x,int y,int width,String label,boolean selected,Runnable run){
        if(width<=12)return;
        var button=new FieldButton(x,y,width,16,font.plainSubstrByWidth(label,width-8),0xFF000000|kind.color,selected,run);
        button.active=!waiting||label.equals("×");
        addRenderableWidget(button);
    }

    @Override public void render(GuiGraphics g,int mx,int my,float tick){
        FieldUi.shade(g,width,height);
        FieldUi.terminalPanel(g,x,y,w,h);
        g.drawString(font,title,x+9,y+8,0xFF000000|kind.color,false);
        if(kind==ZoneWands.Kind.DEBUG){
            g.drawString(font,tr("debug_hint"),x+10,y+33,TEXT,false);
        }else{
            g.fill(right-7,y+24,right-6,y+h-26,0xFF344A4B);
            g.drawString(font,tr("field.Name"),right,y+18,MUTED,false);
            axes(g,"A",y+48,0xFF72E4E2);axes(g,"B",y+76,0xFFFFD47E);
            if(kind==ZoneWands.Kind.BARRIER){
                g.drawString(font,tr("field.Margin"),right,y+104,MUTED,false);
                g.drawString(font,tr("field.Delay"),right+(rightW-5)/2+5,y+104,MUTED,false);
            }
            if(kind==ZoneWands.Kind.TOXIN)g.drawString(font,tr("field.Rate"),right,y+104,MUTED,false);
            if(h>=212){
                try{
                    var coords=new CompoundTag();
                    readCorners(coords);
                    long sx=Math.abs((long)coords.getInt("AX")-coords.getInt("BX"))+1;
                    long sy=Math.abs((long)coords.getInt("AY")-coords.getInt("BY"))+1;
                    long sz=Math.abs((long)coords.getInt("AZ")-coords.getInt("BZ"))+1;
                    var size=UiText.component("zonewand.size",sx,sy,sz);
                    g.drawString(font,font.plainSubstrByWidth(size.getString(),rightW),right,y+161,MUTED,false);
                }catch(NumberFormatException incomplete){}
            }
            int messageY=y+h-39;
            if(messageY>=y+133){
                String message=waiting?tr("waiting"):status.isEmpty()?tr("hotkeys"):tr("status."+status);
                g.drawString(font,font.plainSubstrByWidth(message,rightW),right,messageY,waiting||status.isEmpty()?MUTED:TEXT,false);
            }
            if(view.getList("Rows",Tag.TAG_COMPOUND).isEmpty())
                g.drawString(font,font.plainSubstrByWidth(tr("empty"),listW),x+8,y+50,MUTED,false);
        }
        super.render(g,mx,my,tick);
    }

    private void axes(GuiGraphics g,String prefix,int top,int color){
        g.drawString(font,prefix,right,top+14,color,false);
        for(String ax:AXES){
            var field=fields.get(prefix+ax);
            if(field!=null)g.drawString(font,ax,field.getX()+3,top,color,false);
        }
    }

    private static String tr(String key){return UiText.text("zonewand."+key);}
}
