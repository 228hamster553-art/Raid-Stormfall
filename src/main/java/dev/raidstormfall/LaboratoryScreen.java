package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.network.PacketDistributor;

final class LaboratoryScreen extends Screen {
    private static final int MINT=0xFF8ACDBA, TEXT=0xFFE2ECE6, GOLD=0xFFF0BD73, RED=0xFFF1847D, SUB=0xFF9FB5B0;
    private CompoundTag view;
    private int x,y,w,h,body,fieldW,fieldH,last=-1,clientTicks;
    private int token=-1,screenMode=-2;
    private boolean drawing,sampling;
    private int soundedBeat=-1;
    private long synced;
    private final int[] levels={50,50,50};
    private final List<LabSlider> sliders=new ArrayList<>();

    private LaboratoryScreen(CompoundTag view){
        super(UiText.component("lab.title"));
        this.view=view;
        synced=System.currentTimeMillis();
    }

    static void receive(CompoundTag data){
        var client=Minecraft.getInstance();
        if(data.getBoolean("Open"))client.setScreen(new LaboratoryScreen(data));
        else if(client.screen instanceof LaboratoryScreen screen&&screen.view.getLong("Id")==data.getLong("Id")){
            String oldProduction=screen.view.getString("Production"),oldResult=screen.view.getString("Result");
            screen.view=data;
            screen.synced=System.currentTimeMillis();
            int state=screen.puzzle()?screen.type().ordinal():-1;
            if(state!=screen.screenMode||screen.token!=data.getInt("Token")
                    ||!oldProduction.equals(data.getString("Production"))||!oldResult.equals(data.getString("Result"))&&state<0)screen.rebuildWidgets();
        }
    }

    private boolean puzzle(){return view.contains("Puzzle",10);}
    private CompoundTag state(){return view.getCompound("Puzzle");}
    private LabPuzzle.Type type(){return LabPuzzle.Type.values()[state().getInt("Mode")];}
    private String tr(String key){return UiText.text("lab."+key);}
    private String recipeName(Laboratory.Recipe recipe){
        return recipe==Laboratory.Recipe.CRUDE?tr("crude"):UiText.text("illness."+recipe.id());
    }

    @Override protected void init(){
        x=(width-Math.min(width-12,382))/2;
        y=(height-Math.min(height-10,230))/2;
        w=width-2*x;h=height-2*y;
        body=y+55;fieldW=w-26;fieldH=Math.max(58,h-105);
        sliders.clear();
        if(view.getInt("Token")!=token){levels[0]=levels[1]=levels[2]=50;}
        soundedBeat=-1;
        token=view.getInt("Token");screenMode=puzzle()?type().ordinal():-1;
        drawing=false;sampling=false;last=-1;
        button(x+w-30,y+6,21,"×",this::onClose);
        if(!puzzle()){
            String production=view.getString("Production");
            if(production.equals("collect")){
                button(x+13,y+h-24,w-26,tr("collect_action"),()->send("collect",0,0,0));
            }else if(!production.isEmpty()){
                return;
            }else if(view.getString("Result").isEmpty()){
                var options=Laboratory.Recipe.values();
                int half=(w-32)/2;
                for(int i=0;i<options.length;i++){
                    var option=options[i];
                    int id=i;
                    button(x+13+(i%2)*(half+6),body+(i/2)*24,half,recipeName(option),()->send("select",id,0,0));
                }
            }else button(x+13,y+h-24,w-26,tr("recipes"),()->send("list",0,0,0));
            return;
        }
        var mode=type();
        int bottom=y+h-24;
        if(LabPuzzle.ratio(mode)){
            for(int i=0;i<3;i++)slider(x+13,body+40+i*22,w-26,i);
            button(x+13,bottom,w-26,tr("apply"),()->send("mix",levels[0],levels[1],levels[2]));
        }else if(LabPuzzle.slider(mode)){
            slider(x+13,body+67,w-26,0);
        }else if(LabPuzzle.optic(mode)){
            int each=(w-34)/3;
            for(int i=0;i<3;i++){
                int cell=i;
                button(x+13+i*(each+4),body+64,each,tr("turn")+" "+(i+1),()->send("turn",cell,0,0));
            }
            button(x+13,bottom,w-26,tr("test"),()->send("optic",0,0,0));
        }else if(mode==LabPuzzle.Type.CIRCUIT||mode==LabPuzzle.Type.RHYTHM){
            int count=mode==LabPuzzle.Type.CIRCUIT?6:3;
            int each=(w-26-(count-1)*4)/count;
            for(int i=0;i<count;i++){
                int a=i;
                button(x+13+i*(each+4),body+62,each,Integer.toString(i+1),()->send("step",a,0,0));
            }
        }
    }

    private void button(int x,int y,int w,String label,Runnable action){
        addRenderableWidget(new FieldButton(x,y,w,16,font.plainSubstrByWidth(label,w-7),MINT,false,action));
    }
    private void slider(int x,int y,int w,int index){
        var control=new LabSlider(x,y,w,index);
        sliders.add(control);
        addRenderableWidget(control);
    }

    private void send(String operation,int a,int b,int c){
        var msg=new CompoundTag();
        msg.putLong("Id",view.getLong("Id"));msg.putInt("Token",token);
        msg.putString("Op",operation);
        msg.putInt("A",a);msg.putInt("B",b);msg.putInt("C",c);
        PacketDistributor.sendToServer(new Laboratory.Action(msg));
    }

    @Override public void tick(){
        clientTicks++;
        if(puzzle()&&type()==LabPuzzle.Type.RHYTHM){
            int stage=state().getInt("Position");
            int beat=state().getInt("Beat")-(int)((System.currentTimeMillis()-synced)/50);
            if(beat>8)soundedBeat=-1;
            if(beat>=-2&&beat<=2&&soundedBeat!=stage){
                soundedBeat=stage;
                tone(1.05f+stage*.06f);
            }
        }
        if(sampling&&puzzle()&&LabPuzzle.slider(type())&&clientTicks%4==0)send("sample",levels[0],0,0);
    }
    private void tone(float pitch){
        minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                net.minecraft.sounds.SoundEvents.NOTE_BLOCK_HAT.value(),pitch,.28f));
    }

    @Override public void onClose(){send("close",0,0,0);super.onClose();}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta){}

    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==0&&puzzle()){
            if(LabPuzzle.slider(type())&&!sliders.isEmpty()&&sliders.getFirst().isMouseOver(x,y))
                sampling=true;
            if(LabPuzzle.grid(type())&&inside(x,y)>=0){
                drawing=true;setDragging(true);last=-1;
                cell(x,y);
                return true;
            }
        }
        return super.mouseClicked(x,y,button);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button==0&&drawing){
            int steps=Math.max(1,(int)Math.ceil(Math.hypot(dx,dy)/5));
            for(int i=1;i<=Math.min(steps,60);i++)cell(x-dx+dx*i/steps,y-dy+dy*i/steps);
            return true;
        }
        return super.mouseDragged(x,y,button,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==0){
            sampling=false;
            if(drawing){drawing=false;last=-1;setDragging(false);if(puzzle()&&type()==LabPuzzle.Type.CLEAN)send("lift",0,0,0);return true;}
        }
        return super.mouseReleased(x,y,button);
    }

    private int inside(double mx,double my){
        int left=x+13,top=body,cellW=fieldW/LabPuzzle.COLS,cellH=Math.min(19,fieldH/LabPuzzle.ROWS);
        if(mx<left||my<top||mx>=left+cellW*LabPuzzle.COLS||my>=top+cellH*LabPuzzle.ROWS)return -1;
        return (int)((my-top)/cellH)*LabPuzzle.COLS+(int)((mx-left)/cellW);
    }
    private void cell(double x,double y){
        int id=inside(x,y);
        if(id>=0&&id!=last){last=id;send("grid",id,0,0);}
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        FieldUi.shade(g,width,height);
        FieldUi.terminalPanel(g,x,y,w,h);
        g.drawString(font,title,x+13,y+10,MINT,false);
        if(view.getBoolean("Practice"))g.drawString(font,tr("practice"),x+13,y+24,GOLD,false);
        if(puzzle()){
            var mode=type();
            String key=mode.name().toLowerCase(java.util.Locale.ROOT);
            String step=UiText.text("lab.stage",view.getInt("Stage")+1,view.getInt("Stages"),tr(key));
            String timer=time(Math.ceilDiv(Math.max(0,state().getInt("Ticks")-(int)((System.currentTimeMillis()-synced)/50)),20));
            g.drawString(font,font.plainSubstrByWidth(step,w-68),x+13,y+24,TEXT,false);
            g.drawString(font,timer,x+w-14-font.width(timer),y+24,GOLD,false);
            var hint=tr("hint."+key);
            g.drawString(font,font.plainSubstrByWidth(hint,w-28),x+13,y+39,SUB,false);
            if(LabPuzzle.grid(mode))drawGrid(g,mode);
            else if(LabPuzzle.ratio(mode))drawMix(g,mode);
            else if(LabPuzzle.slider(mode))drawDosage(g,mode);
            else if(LabPuzzle.optic(mode))drawOptics(g,mode);
            else drawPulses(g,mode);
            String feedback=state().getString("Feedback");
            if(!view.getString("Result").isEmpty())feedback=view.getString("Result");
            if(!feedback.isEmpty()){
                int yText=y+h-38;
                g.drawString(font,font.plainSubstrByWidth(tr(feedback),w-28),x+13,yText,RED,false);
            }
        }else{
            String result=view.getString("Result");
            String production=view.getString("Production");
            if(!production.isEmpty()){
                var message=UiText.text("lab."+production,time(view.getInt("Wait")));
                g.drawString(font,font.plainSubstrByWidth(message,w-26),x+13,body,MINT,false);
            }else if(result.isEmpty()){
                g.drawString(font,UiText.text("lab.choose_cost",Laboratory.ENERGY_COST),x+13,y+39,TEXT,false);
                var list=new ArrayList<String>();
                int mask=view.getInt("Active");
                for(var effect:ToxinIllness.Effect.values())if((mask&effect.bit())!=0)list.add(UiText.text("illness."+effect.key()));
                String diagnosis=UiText.text("lab.diagnosis",list.isEmpty()?tr("none"):String.join(" · ",list));
                var lines=font.split(net.minecraft.network.chat.Component.literal(diagnosis),w-26);
                for(int i=0;i<Math.min(lines.size(),3);i++)g.drawString(font,lines.get(i),x+13,y+h-45+i*11,SUB,false);
            }else{
                g.drawString(font,tr(result),x+13,body,result.equals("done")||result.equals("practice_done")?MINT:RED,false);
                int recipe=view.getInt("Recipe");
                if(recipe>=0)g.drawString(font,recipeName(Laboratory.Recipe.values()[recipe]),x+13,body+18,SUB,false);
            }
        }
        super.render(g,mx,my,partial);
    }

    private static String time(int seconds){return String.format(java.util.Locale.ROOT,"%02d:%02d",seconds/60,seconds%60);}

    private void drawGrid(GuiGraphics g,LabPuzzle.Type mode){
        int[] tiles=state().getIntArray("Board");
        int selected=state().getInt("Position");
        int sw=fieldW/LabPuzzle.COLS,sh=Math.min(19,fieldH/LabPuzzle.ROWS);
        for(int i=0;i<tiles.length;i++){
            int xx=x+13+i%LabPuzzle.COLS*sw,yy=body+i/LabPuzzle.COLS*sh;
            int fill;
            if(mode==LabPuzzle.Type.CLEAN)fill=tiles[i]==1?0xFF745248:tiles[i]==2?0xFF39584C:0xFF1E2D32;
            else fill=i==selected?0xFF639E96:switch(tiles[i]){
                case 1->0xFF253439;case 2,3->0xFF416D61;case 4->0xFF674540;default->0xFF375659;
            };
            g.fill(xx+1,yy+1,xx+sw-1,yy+sh-1,fill);
            if(mode!=LabPuzzle.Type.CLEAN&&i==selected)
                g.drawCenteredString(font,"●",xx+sw/2,yy+(sh-8)/2,TEXT);
            else if(tiles[i]==1&&mode==LabPuzzle.Type.CLEAN||tiles[i]==4)
                g.drawCenteredString(font,"×",xx+sw/2,yy+(sh-8)/2,GOLD);
            else if(mode!=LabPuzzle.Type.CLEAN&&(tiles[i]==2||tiles[i]==3))
                g.drawCenteredString(font,tiles[i]==2?"A":"B",xx+sw/2,yy+(sh-8)/2,MINT);
        }
    }

    private void drawMix(GuiGraphics g,LabPuzzle.Type mode){
        int[] goals=state().getIntArray("Goals");
        if(goals.length!=3)return;
        long timer=System.currentTimeMillis()/115;
        for(int i=0;i<3;i++){
            int error=Math.abs(levels[i]-goals[i]),color=error<=3?MINT:error<=13?GOLD:RED;
            int start=x+13+i*(w-26)/3;
            int size=(w-26)/3-6;
            g.fill(start,body+2,start+size,body+30,0xC2233235);
            g.fill(start+3,body+24,start+size-3,body+27,color);
            g.drawCenteredString(font,tr("reagent")+" "+(i+1),start+size/2,body+6,TEXT);
            for(int b=0;b<3;b++){
                int px=start+8+b*9;
                int py=body+16+(int)((timer*(1+error/10)+b*2)%7);
                g.fill(px,py,px+2,py+2,color);
            }
        }
    }

    private void drawDosage(GuiGraphics g,LabPuzzle.Type mode){
        var board=state();
        int target=board.getInt("Target");
        int left=x+13,span=w-26;
        g.fill(left,body+9,left+span,body+29,0xDD263B3D);
        int start=left+span*Math.max(0,target-5)/100,end=left+span*Math.min(100,target+5)/100;
        g.fill(start,body+9,end,body+29,0xAA598E73);
        int needle=left+span*levels[0]/100;
        if(mode==LabPuzzle.Type.DOSE)needle+=(int)Math.round(Math.sin(System.currentTimeMillis()*.014)*3);
        g.fill(needle-1,body+6,needle+2,body+32,TEXT);
        g.fill(left,body+38,left+span,body+44,0xFF25393A);
        int progress=(int)(span*board.getInt("Progress")/(double)Math.max(1,board.getInt("Need")));
        g.fill(left,body+38,left+Math.clamp(progress,0,span),body+44,MINT);
        if(mode==LabPuzzle.Type.DOSE)g.drawString(font,UiText.text("lab.doses",board.getInt("Position"),3),left,body+51,TEXT,false);
    }

    private void drawOptics(GuiGraphics g,LabPuzzle.Type mode){
        int[] values=state().getIntArray("Values"),goals=state().getIntArray("Goals");
        if(values.length<3||goals.length<3)return;
        int left=x+13,span=w-26,each=span/3;
        int[] colors={0xFFDB8C7A,0xFF86C9A6,0xFF8BAFDE};
        for(int i=0;i<3;i++){
            int xx=left+i*each,mid=xx+each/2;
            int height=13+values[i]*9,target=13+goals[i]*9;
            int color=mode==LabPuzzle.Type.SPECTRUM?colors[i]:MINT;
            g.fill(xx+2,body,xx+each-3,body+57,0xCC192A2E);
            g.renderOutline(mid-5,body+15,11,26,0xFF81968C);
            BunkerRepairScreen.line(g,xx+4,body+28,mid,body+28,2,color);
            BunkerRepairScreen.line(g,mid,body+28,xx+each-10,body+height,2,color);
            g.renderOutline(xx+each-14,body+target-4,9,9,values[i]==goals[i]?MINT:GOLD);
        }
    }

    private void drawPulses(GuiGraphics g,LabPuzzle.Type mode){
        int[] order=state().getIntArray("Order");
        if(order.length==0)return;
        int current=state().getInt("Position");
        int preview=state().getInt("Preview")-(int)((System.currentTimeMillis()-synced)/50);
        int step=Math.clamp((185-preview)/18,0,order.length-1);
        int beat=state().getInt("Beat")-(int)((System.currentTimeMillis()-synced)/50);
        int chosen=mode==LabPuzzle.Type.RHYTHM?order[Math.min(current,order.length-1)]:preview>0?order[step]:-1;
        int total=mode==LabPuzzle.Type.RHYTHM?3:6;
        int left=x+13,cell=(w-26)/total;
        for(int i=0;i<total;i++){
            int xx=left+i*cell+5;
            boolean bright=i==chosen&&(mode!=LabPuzzle.Type.RHYTHM||Math.abs(beat)<=4);
            g.fill(xx,body+7,xx+cell-10,body+45,bright?0xFF426B60:0xFF253739);
            g.renderOutline(xx,body+7,cell-10,38,bright?MINT:0xFF547068);
            g.drawCenteredString(font,Integer.toString(i+1),xx+(cell-10)/2,body+20,bright?TEXT:SUB);
        }
        g.drawString(font,UiText.text("lab.series",current,order.length),left,body+49,TEXT,false);
    }

    private final class LabSlider extends AbstractSliderButton{
        final int index;
        LabSlider(int x,int y,int w,int index){
            super(x,y,w,16,net.minecraft.network.chat.Component.empty(),levels[index]/100d);
            this.index=index;
            updateMessage();
        }
        @Override protected void updateMessage(){
            setMessage(net.minecraft.network.chat.Component.literal(Integer.toString(levels[index])));
        }
        @Override protected void applyValue(){
            int old=levels[index];
            levels[index]=(int)Math.round(value*100);updateMessage();
            if(puzzle()&&LabPuzzle.ratio(type())){
                int[] targets=state().getIntArray("Goals");
                if(targets.length==3&&Math.abs(old-targets[index])>3&&Math.abs(levels[index]-targets[index])<=3)
                    tone(1.45f+index*.17f);
            }
        }
        @Override public void renderWidget(GuiGraphics g,int mx,int my,float dt){
            int x=getX(),y=getY();
            g.fill(x,y,x+width,y+height,0xFF203332);
            g.renderOutline(x,y,width,height,isHoveredOrFocused()?MINT:0xFF50726A);
            g.fill(x+3,y+height-5,x+width-3,y+height-2,0xFF39534F);
            g.fill(x+3,y+height-5,x+3+(int)((width-6)*value),y+height-2,MINT);
            g.drawCenteredString(font,getMessage(),x+width/2,y+2,TEXT);
        }
    }
}
