package dev.raidstormfall;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.network.PacketDistributor;

final class OreScannerScreen extends Screen {
    private static final int PANEL=0xE2142026, ACCENT=0xFF81CBB9, AMBER=0xFFE9B968, ALERT=0xFFFF9C80, INK=0xFFE4EDEA;
    private static final String[] KEYS={"frequency","phase","filter"};
    private static final int[] MAX={22,23,20};
    private final int[] tuning={4,5,4};
    private CompoundTag view;
    private String response="";
    private int x,y,w,h,body,waveHeight;

    private OreScannerScreen(CompoundTag view){
        super(UiText.component("ore_scan.title"));
        this.view=view;
    }

    static void show(CompoundTag incoming){
        var client=Minecraft.getInstance();
        if(incoming.getBoolean("Open"))client.setScreen(new OreScannerScreen(incoming));
        else if(client.screen instanceof OreScannerScreen screen&&screen.view.getLong("Token")==incoming.getLong("Token"))
            screen.update(incoming);
    }

    private void update(CompoundTag incoming){
        boolean changed=view.getBoolean("Hold")!=incoming.getBoolean("Hold")
                ||view.getInt("Passed")!=incoming.getInt("Passed")
                ||view.getBoolean("Connected")!=incoming.getBoolean("Connected")
                ||view.contains("Bearing")!=incoming.contains("Bearing");
        int sweep=view.getInt("Sweep");
        view=incoming;
        String status=view.getString("Status");
        if(!status.isEmpty()||incoming.getInt("Sweep")!=sweep)response=status;
        if(changed){
            if(view.getBoolean("Hold"))response="";
            rebuildWidgets();
        }
    }

    @Override protected void init(){
        w=Math.min(width-12,382);h=Math.min(height-12,207);
        x=(width-w)/2;y=(height-h)/2;
        body=y+41;waveHeight=Math.max(26,h-149);
        addRenderableWidget(new FieldButton(x+w-30,y+6,21,15,"×",ACCENT,false,this::onClose));
        if(view.contains("Bearing")){
            addRenderableWidget(new FieldButton(x+13,y+h-24,w-26,15,UiText.text("vein_guide.track"),ACCENT,false,()->{
                var request=new CompoundTag();
                request.putLong("Token",view.getLong("Token"));request.putBoolean("Track",true);
                PacketDistributor.sendToServer(new OreScanner.Action(request));
                onClose();
            }));
        }
        if(!view.getBoolean("Hold")||!view.getBoolean("Connected"))return;
        int left=x+13,top=body+waveHeight+24;
        int each=(w-34)/3;
        for(int i=0;i<3;i++)addRenderableWidget(new TuneSlider(left+i*(each+4),top,each,i));
        addRenderableWidget(new FieldButton(x+13,y+h-24,w-26,15,UiText.text("ore_scan.confirm"),ACCENT,false,this::sendTuning));
    }

    private void sendTuning(){
        var data=new CompoundTag();
        data.putLong("Token",view.getLong("Token"));
        data.putInt("Stage",view.getInt("Passed"));
        data.putInt("Sweep",view.getInt("Sweep"));
        data.putInt("Frequency",tuning[0]);
        data.putInt("Phase",tuning[1]);
        data.putInt("Filter",tuning[2]);
        PacketDistributor.sendToServer(new OreScanner.Action(data));
    }

    @Override public void onClose(){
        var data=new CompoundTag();
        data.putLong("Token",view.getLong("Token"));
        data.putBoolean("Close",true);
        PacketDistributor.sendToServer(new OreScanner.Action(data));
        super.onClose();
    }

    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta){}

    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        FieldUi.shade(g,width,height);
        FieldUi.terminalPanel(g,x,y,w,h);
        g.drawString(font,title,x+12,y+10,ACCENT,false);
        var status=view.getBoolean("Hold")&&view.getBoolean("Connected")?UiText.component("ore_scan.sweep",
                view.getInt("Passed")+1,OreScanner.CLEANUPS,view.getInt("Sweep")+1,Math.max(view.getInt("Sweep")+1,OreScanner.sweeps(view.getInt("Passed")))):UiText.component("ore_scan."+state());
        g.drawString(font,status,x+12,y+25,view.getBoolean("Hold")||!view.getBoolean("Connected")?AMBER:INK,false);
        int elapsed=view.getInt("Elapsed");
        if(view.getBoolean("Active")||view.getBoolean("Done")){
            String time=String.format(Locale.ROOT,"%02d:%02d",Math.max(0,OreScanner.DURATION-elapsed)/60,Math.max(0,OreScanner.DURATION-elapsed)%60);
            g.drawString(font,time,x+w-12-font.width(time),y+25,ACCENT,false);
        }
        drawGraph(g);
        if(view.getBoolean("Hold")&&view.getBoolean("Connected")){
            int textY=body+waveHeight+8;
            g.drawString(font,UiText.component(response.equals("retry")?"ore_scan.retry":"ore_scan.align"),
                    x+13,textY,response.equals("retry")?ALERT:INK,false);
        }else drawReadout(g);
        super.render(g,mx,my,delta);
    }

    private String state(){
        if(view.getBoolean("Hold"))return view.getBoolean("Connected")?"paused":"disconnected";
        if(view.getBoolean("Done"))return view.contains("Bearing")?"found":"exhausted";
        if(!view.getBoolean("Connected"))return "disconnected";
        if(view.getInt("Elapsed")>=OreScanner.DURATION)return "resolving";
        return view.getBoolean("Active")?"scanning":"insert_prompt";
    }

    private void drawReadout(GuiGraphics g){
        int left=x+13,top=body+waveHeight+9;
        var bearing=view.getIntArray("Bearing");
        if(bearing.length==3){
            g.drawString(font,UiText.component("ore_scan.result_direction",OreScanner.direction(bearing[0])),left,top,ACCENT,false);
            g.drawString(font,OreScanner.elevation(bearing[1]),left,top+14,INK,false);
            g.drawString(font,UiText.component("ore_scan.journal_hint"),left,top+28,INK,false);
        }else if(view.getBoolean("Active")){
            g.drawString(font,UiText.component("ore_scan.stages",view.getInt("Passed"),OreScanner.CLEANUPS),left,top,ACCENT,false);
            int meterWidth=w-26;
            g.fill(left,top+14,left+meterWidth,top+18,0xFF24353B);
            g.fill(left,top+14,left+(int)(meterWidth*view.getInt("Elapsed")/(double)OreScanner.DURATION),top+18,ACCENT);
        }else if(!view.getBoolean("Done")){
            g.drawString(font,UiText.component("ore_scan.cell_hint"),left,top,INK,false);
        }
    }

    private void drawGraph(GuiGraphics g){
        int left=x+13,right=x+w-13,bottom=body+waveHeight,mid=(body+bottom)/2;
        g.fill(left,body,right,bottom,PANEL);
        g.renderOutline(left,body,right-left,bottom-body,0xFF375451);
        for(int i=left+12;i<right-2;i+=12)g.fill(i,body+1,i+1,bottom-1,0x344D806F);
        for(int i=body+9;i<bottom-1;i+=9)g.fill(left+1,i,right-1,i+1,0x344D806F);
        g.fill(left+2,mid,right-2,mid+1,0x66528175);
        int[] target=view.getIntArray("Signal");
        double clock=(System.currentTimeMillis()%6000)/6000d;
        if(view.getBoolean("Hold")&&target.length==3){
            double drift=0;
            trace(g,left+4,right-4,mid,target,AMBER,true,drift);
            trace(g,left+4,right-4,mid,tuning,ACCENT,false,drift);
        }else if(view.getBoolean("Active")&&view.getBoolean("Connected")){
            trace(g,left+4,right-4,mid,new int[]{4,3,7},ACCENT,false,clock);
            int cursor=left+2+(int)((right-left-4)*clock);
            g.fill(cursor,body+2,cursor+1,bottom-2,0xCC80C8BA);
        }
    }

    private void trace(GuiGraphics g,int left,int right,int middle,int[] values,int color,boolean dashed,double clock){
        int prior=middle;
        for(int px=left;px<right;px+=2){
            double t=(px-left)/(double)(right-left);
            double angle=2*Math.PI*(t*(1+values[0]*.23)+values[1]/24d+clock);
            double ripple=Math.sin(3*angle+t*13)*(20-values[2])*.029;
            double amplitude=(.52+values[2]*.019)*Math.sin(angle)+ripple;
            int y=middle+(int)Math.round(amplitude*(waveHeight*.42));
            if(px>left&&(!dashed||((px-left)/4)%2==0))
                BunkerRepairScreen.line(g,px-2,prior,px,y,dashed?1:2,color);
            prior=y;
        }
    }

    private final class TuneSlider extends AbstractSliderButton {
        final int index;
        TuneSlider(int x,int y,int width,int index){
            super(x,y,width,17,UiText.component("ore_scan."+KEYS[index]),tuning[index]/(double)MAX[index]);
            this.index=index;
            updateMessage();
        }
        @Override protected void updateMessage(){
            setMessage(UiText.component("ore_scan.adjust",UiText.component("ore_scan."+KEYS[index]),tuning[index]));
        }
        @Override protected void applyValue(){
            tuning[index]=(int)Math.round(value*MAX[index]);
            updateMessage();
        }
        @Override public void renderWidget(GuiGraphics g,int mx,int my,float delta){
            int left=getX(),top=getY();
            g.fill(left,top,left+width,top+height,0xFF192A2E);
            g.renderOutline(left,top,width,height,isHoveredOrFocused()?ACCENT:0xFF46655D);
            int pixels=(int)((width-4)*value);
            g.fill(left+2,top+height-5,left+width-2,top+height-2,0xFF334746);
            g.fill(left+2,top+height-5,left+2+pixels,top+height-2,ACCENT);
            int[] target=view.getIntArray("Signal");
            boolean aligned=target.length==3&&OreScanner.withinTolerance(index,tuning[index],target[index]);
            g.drawCenteredString(font,getMessage(),left+width/2,top+3,aligned?0xFFAFF3A2:INK);
        }
    }
}
