package dev.raidstormfall;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

abstract class BunkerRepairScreen extends Screen {
    static final int WIDTH=350, HEIGHT=166;
    static final int TEXT=0xFFE3EBEA, MUTED=0xFFA8BCBA, GREEN=0xFFA2E0AA, AMBER=0xFFF9BD70, RED=0xFFF47E74;
    private CompoundTag view;
    CompoundTag board;
    private int x,y,w,h,top;
    private float scaleX,scaleY;
    int mouseX,mouseY;
    long clock;
    record Guide(BunkerRepair.Gesture tool,int tile,int left,int right,int y) {}
    private Guide stroke;
    private long strokeStart;
    private int nextMark, strokeX,strokeY;
    private long syncedAt=Util.getMillis();

    static BunkerRepairScreen create(CompoundTag view){
        return switch(view.getString("Puzzle")){
            case "PIPES"->new Pipes(view);
            case "FIBER"->new Fiber(view);
            case "SHORT"->new ShortCircuit(view);
            case "CONTACTS"->new Contacts(view);
            default->throw new IllegalArgumentException("Invalid repair puzzle");
        };
    }

    BunkerRepairScreen(CompoundTag view,String title){
        super(UiText.component("module.repair."+title));
        this.view=view;
        board=view.getCompound("Board");
    }

    final void update(CompoundTag incoming){
        var previous=board;
        view=incoming;
        syncedAt=Util.getMillis();
        if(!finished()){
            board=incoming.getCompound("Board");
            boardChanged(previous);
        }
        rebuildWidgets();
    }

    boolean finished(){return !view.contains("Puzzle");}
    static int accent(){
        var style=BunkerPanelScreen.style();
        return style.contains("color")?0xFF000000|style.getInt("color"):0xFF7CBAB1;
    }
    abstract String instructions();
    abstract void draw(GuiGraphics g);
    void boardChanged(CompoundTag previous) {}
    String progress(){return ""; }
    void controls() {}
    boolean click(int x,int y,int button){return false;}
    boolean release(int x,int y,int button){return false;}
    boolean drag(int x,int y,int button){return false;}

    @Override public void onClose(){
        if(view.getBoolean("Remote"))PacketDistributor.sendToServer(new BunkerPanel.Request("@repair_cancel"));
        super.onClose();
    }

    @Override protected final void init(){
        w=Math.min(394,width-14);
        h=Math.min(257,height-14);
        x=(width-w)/2;
        y=(height-h)/2;
        top=y+45;
        scaleX=Math.max(0.1f,(w-20f)/WIDTH);
        scaleY=Math.max(0.1f,(h-74f)/HEIGHT);
        addRenderableWidget(new FieldButton(x+w-30,y+5,20,16,"×",accent(),false,this::onClose));
        if(!finished())controls();
    }

    @Override public final void render(GuiGraphics g,int mx,int my,float partial){
        FieldUi.shade(g,width,height);
        clock=Util.getMillis();
        FieldUi.terminalPanel(g,x,y,w,h);
        g.fill(x+10,y+8,x+13,y+19,accent());
        g.fill(x+10,y+21,x+w-10,y+22,0x5F698079);
        g.drawString(font,font.plainSubstrByWidth(title.getString(),w-93),x+18,y+9,accent(),false);
        if(finished()){
            drawResult(g);
        } else {
            int ticks=remainingTicks();
            int seconds=Math.ceilDiv(ticks,20);
            String timer=String.format(java.util.Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
            g.drawString(font,timer,x+w-37-font.width(timer),y+9,ticks<=300?RED:accent(),false);
            var instructions=font.split(Component.literal(instructions()),w-24);
            for(int i=0;i<Math.min(2,instructions.size());i++)g.drawString(font,instructions.get(i),x+12,y+23+i*10,MUTED,false);
            mouseX=boardX(mx);
            mouseY=boardY(my);
            int base=top+Math.round(HEIGHT*scaleY);
            g.fill(x+8,top-1,x+w-8,base+1,0x3D10191B);
            g.fill(x+10,top-1,x+w-10,top,0x556A817B);
            g.fill(x+10,base,x+w-10,base+1,0x416A817B);
            g.enableScissor(x+10,top,x+w-10,base);
            g.pose().pushPose();
            g.pose().translate(x+10,top,0);
            g.pose().scale(scaleX,scaleY,1);
            draw(g);
            g.pose().popPose();
            g.disableScissor();
            String feedback=view.getString("Status");
            g.fill(x+9,y+h-22,x+w-9,y+h-6,0x52182727);
            String message=feedback.isEmpty()?progress():t("feedback."+feedback);
            g.drawString(font,font.plainSubstrByWidth(message,w-121),x+15,y+h-18,feedback.isEmpty()?accent():AMBER,false);
            String errors=t("errors",board.getInt("Errors"));
            g.drawString(font,errors,x+w-15-font.width(errors),y+h-18,MUTED,false);
        }
        super.render(g,mx,my,partial);
    }

    private int remainingTicks(){return Math.max(0,board.getInt("Ticks")-(int)((Util.getMillis()-syncedAt)/50));}

    private void drawResult(GuiGraphics g){
        int left=x+Math.max(14,w/7),right=x+w-Math.max(14,w/7),center=width/2,mid=y+h/2;
        FieldUi.panel(g,left,mid-45,right-left,90,0x88192727);
        if(view.getBoolean("Timeout")){
            lamp(g,center,mid-25,RED);
            g.drawCenteredString(font,t("timed_out"),center,mid-6,RED);
            g.drawCenteredString(font,t("try_again"),center,mid+14,TEXT);
            return;
        }
        lamp(g,center,mid-25,GREEN);
        g.drawCenteredString(font,t(view.getBoolean("Practice")?"practice_complete":"complete"),center,mid-11,GREEN);
        int quality=view.getInt("Quality");
        g.drawCenteredString(font,t("quality",quality),center,mid+8,TEXT);
        meter(g,left+16,mid+25,right-left-32,6,quality/100f,GREEN);
    }

    final void button(int x,int y,int width,String label,boolean enabled,Runnable run){
        int left=this.x+10+Math.round(x*scaleX),screenY=top+Math.round(y*scaleY);
        var button=new FieldButton(left,screenY,Math.round(width*scaleX),Math.max(14,Math.round(17*scaleY)),
                label,accent(),false,run);
        button.active=enabled;
        addRenderableWidget(button);
    }

    static void timing(GuiGraphics g,int x,int y,int width,long started,long now,int min,int max) {
        g.fill(x,y,x+width,y+5,0xCC0B1519);
        int target=x+width*min/(max+6),end=x+width*max/(max+6);
        g.fill(target,y,end,y+5,GREEN);
        int needle=x+Math.min(width-1,Math.max(0,(int)((now-started)*width/((max+6)*50L))));
        g.fill(needle,y-1,needle+2,y+6,TEXT);
    }

    final boolean startStroke(Guide guide,int x,int y,int button){
        if(button!=0||Math.abs(x-guide.left)>6||Math.abs(y-guide.y)>7)return false;
        stroke=guide;
        strokeX=Math.min(x,guide.left);
        strokeY=y;
        nextMark=1;
        strokeStart=Util.getMillis();
        send("startstroke "+(guide.tile+1)+" "+(guide.tool.ordinal()+1));
        return true;
    }

    private boolean strokeDrag(int x,int y,int button){
        if(stroke==null||button!=0)return false;
        if(Math.abs(y-stroke.y)>12||x<stroke.left-10||x>stroke.right+10){
            send("cancelstroke");
            stroke=null;
            return true;
        }
        // Mouse events may be coalesced by the OS or the client between frames.
        while(nextMark<=BunkerRepair.Puzzle.CHECKPOINTS){
            int mark=marker(stroke,nextMark);
            if(x+1<mark||x<=strokeX)break;
            float at=Math.min(1f,(mark-strokeX)/(float)(x-strokeX));
            if(at<0||Math.abs(strokeY+(y-strokeY)*at-stroke.y)>6)break;
            send("mark "+(stroke.tile+1)+" "+nextMark++);
        }
        strokeX=x;
        strokeY=y;
        return true;
    }

    private boolean strokeRelease(int x,int y,int button){
        if(stroke==null||button!=0)return false;
        if(!finished()){
            // The final cursor sample can arrive with the release rather than a drag event.
            strokeDrag(x,y,button);
            if(stroke!=null){
                if(Math.abs(x-stroke.right)<=7&&Math.abs(y-stroke.y)<=7)send("endstroke "+(stroke.tile+1));
                else send("cancelstroke");
            }
        }
        stroke=null;
        return true;
    }

    private static int marker(Guide guide,int checkpoint){
        return guide.left+(guide.right-guide.left)*checkpoint/BunkerRepair.Puzzle.CHECKPOINTS;
    }

    final void drawGuide(GuiGraphics g,Guide guide){
        boolean active=stroke!=null&&stroke.equals(guide);
        int color=guide.tool==BunkerRepair.Gesture.PASTE?0xFF96C5B3:
                guide.tool==BunkerRepair.Gesture.SOLDER?AMBER:accent();
        g.fill(guide.left-5,guide.y-5,guide.right+6,guide.y+6,0xB3132324);
        line(g,guide.left,guide.y,guide.right,guide.y,1,0xAA719085);
        g.renderOutline(guide.left-4,guide.y-4,9,9,color);
        if(active&&nextMark>1){
            int reached=marker(guide,nextMark-1);
            line(g,guide.left,guide.y,reached,guide.y,2,color);
        }
        for(int i=1;i<=BunkerRepair.Puzzle.CHECKPOINTS;i++){
            int x=marker(guide,i);
            g.fill(x-1,guide.y-2,x+2,guide.y+3,active&&i<nextMark?GREEN:color);
        }
        if(!active)return;
        if(guide.tool==BunkerRepair.Gesture.SOLDER)
            timing(g,guide.left,guide.y-11,guide.right-guide.left,strokeStart,clock,guide.tool.minTicks,BunkerRepair.Puzzle.SOLDER_MAX);
        int ink=guide.tool==BunkerRepair.Gesture.PASTE?0xFFE0DFCC:guide.tool==BunkerRepair.Gesture.SOLDER?AMBER:0xFFB2C7BD;
        switch(guide.tool){
            case CUT -> {
                line(g,strokeX+5,strokeY-5,strokeX+15,strokeY-14,6,0xFF394C47);
                line(g,strokeX,strokeY,strokeX+7,strokeY-6,3,ink);
            }
            case PASTE -> {
                line(g,strokeX+5,strokeY-5,strokeX+13,strokeY-13,7,0xFFC9D8D2);
                line(g,strokeX+10,strokeY-9,strokeX+16,strokeY-15,2,0xFF7DABA0);
                line(g,strokeX,strokeY,strokeX+5,strokeY-5,2,ink);
            }
            case SOLDER -> {
                line(g,strokeX+7,strokeY-7,strokeX+15,strokeY-15,6,0xFF394C47);
                line(g,strokeX,strokeY,strokeX+8,strokeY-8,2,ink);
                long elapsed=clock-strokeStart;
                if(elapsed>=guide.tool.minTicks*50L){
                    int heat=elapsed>BunkerRepair.Puzzle.SOLDER_MAX*50L?RED:AMBER;
                    g.fill(strokeX-3,strokeY-2,strokeX+4,strokeY+3,(heat&0xFFFFFF)|0x77000000);
                }
            }
            case SPLICE -> {
                line(g,strokeX+3,strokeY-3,strokeX+12,strokeY-13,6,0xFF394C47);
                line(g,strokeX,strokeY,strokeX+10,strokeY-11,2,ink);
            }
        }
        g.fill(strokeX-1,strokeY-1,strokeX+2,strokeY+2,ACTIVE_TIP);
    }

    private static final int ACTIVE_TIP=0xFFF9E6B9;
    static void send(String action){PacketDistributor.sendToServer(new BunkerPanel.Request(action));}
    static String t(String key,Object... values){return UiText.text("module.repair."+key,values);}
    static boolean inside(int x,int y,int left,int top,int width,int height){return x>=left&&x<left+width&&y>=top&&y<top+height;}

    final int boardX(double x){return (int)Math.floor((x-this.x-10)/scaleX);}
    final int boardY(double y){return (int)Math.floor((y-top)/scaleY);}

    final void grid(GuiGraphics g){
        g.fill(0,0,WIDTH,HEIGHT,0x5E101A1C);
        for(int x=0;x<WIDTH;x+=14)g.fill(x,0,x+1,HEIGHT,x%42==0?0x244D6B65:0x15526F68);
        for(int y=0;y<HEIGHT;y+=14)g.fill(0,y,WIDTH,y+1,y%42==0?0x244D6B65:0x15526F68);
    }

    static int shade(int color,int amount){
        int r=Math.max(0,(color>>16&255)-amount), g=Math.max(0,(color>>8&255)-amount), b=Math.max(0,(color&255)-amount);
        return (color&0xFF000000)|(r<<16)|(g<<8)|b;
    }

    static void card(GuiGraphics g,int x,int y,int w,int h,int trim){
        g.fill(x+1,y+1,x+w-1,y+h-1,0x85203030);
        g.fill(x,y,x+7,y+1,trim);
        g.fill(x,y+1,x+1,y+5,trim);
        g.fill(x+w-7,y+h-1,x+w,y+h,trim);
        g.fill(x+w-1,y+h-5,x+w,y+h-1,trim);
        g.fill(x+1,y+h-1,x+w-7,y+h,0x5E729088);
    }

    static void lamp(GuiGraphics g,int x,int y,int color){
        g.fill(x-4,y-4,x+5,y+5,shade(color,99));
        g.fill(x-2,y-2,x+3,y+3,color);
        g.fill(x-1,y-1,x+1,y+1,0x91FFFFFF);
    }

    static void meter(GuiGraphics g,int x,int y,int w,int h,float progress,int color){
        g.fill(x,y,x+w,y+h,0xA0091016);
        int filled=Math.round(w*Math.clamp(progress,0f,1f));
        if(filled==0)return;
        g.fillGradient(x,y,x+filled,y+h,color,shade(color,33));
        g.fill(x,y,x+filled,y+1,0x54FFFFFF);
    }

    static void line(GuiGraphics g,int x1,int y1,int x2,int y2,int width,int color){
        if(y1==y2)g.fill(Math.min(x1,x2),y1-width/2,Math.max(x1,x2)+1,y1+(width+1)/2,color);
        else if(x1==x2)g.fill(x1-width/2,Math.min(y1,y2),x1+(width+1)/2,Math.max(y1,y2)+1,color);
        else {
            int steps=Math.max(Math.abs(x2-x1),Math.abs(y2-y1));
            for(int i=0;i<=steps;i++){
                int x=x1+(x2-x1)*i/steps, y=y1+(y2-y1)*i/steps;
                g.fill(x-width/2,y-width/2,x+(width+1)/2,y+(width+1)/2,color);
            }
        }
    }

    final void center(GuiGraphics g,String text,int x,int y,int color){g.drawCenteredString(font,text,x,y,color);}
    final void text(GuiGraphics g,String text,int x,int y,int color){g.drawString(font,text,x,y,color,false);}

    @Override public final boolean mouseClicked(double x,double y,int button){
        if(super.mouseClicked(x,y,button))return true;
        boolean handled=!finished()&&click(boardX(x),boardY(y),button);
        if(handled&&button==0)setDragging(true);
        return handled;
    }

    @Override public final boolean mouseReleased(double x,double y,int button){
        boolean handled=strokeRelease(boardX(x),boardY(y),button)||release(boardX(x),boardY(y),button);
        return super.mouseReleased(x,y,button)||handled;
    }

    @Override public final boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(!finished()&&(strokeDrag(boardX(x),boardY(y),button)||drag(boardX(x),boardY(y),button)))return true;
        return super.mouseDragged(x,y,button,dx,dy);
    }

    @Override public final void renderBackground(GuiGraphics g,int mx,int my,float partial){}
    @Override public final boolean isPauseScreen(){return false;}

    private static final class Pipes extends BunkerRepairScreen {
        private static final int[] OUTLETS={28,77,125,174,222,271,320};
        private static final int[] PATCH={0,0xFF63C4DA,0xFFDAAA66,0xFFA392EE,0xFFB2D986,
                0xFFE88E87,0xFF81A5E7,0xFFD8B180,0xFF98D4CD};
        private int selected,dragging,clamping=-1;
        private long clampStarted;
        Pipes(CompoundTag view){super(view,"pipes");}
        @Override String instructions(){return t("pipes_hint");}
        @Override String progress(){
            int count=java.util.Arrays.stream(board.getIntArray("Patched")).sum();
            return t("sealed_count",count,BunkerRepair.Puzzle.LEAKS);
        }
        private static int end(int i){return i%2==0?52:92;}

        @Override void draw(GuiGraphics g){
            grid(g);
            var patched=board.getIntArray("Patched");
            var shapes=board.getIntArray("Shapes");
            var stock=board.getIntArray("Stock");
            if(patched.length!=OUTLETS.length||shapes.length!=OUTLETS.length||stock.length!=PATCH.length-1)return;
            boolean valve=board.getBoolean("Valve");
            int seated=board.getInt("Seated");
            int flow=valve?0xFF43717B:0xFF69C9EE;
            card(g,13,64,324,20,0xAA8CA29E);
            for(int i=22;i<333;i+=7)g.fill(i,66,i+1,82,0x35D7E8DE);
            g.fill(12,69,338,78,0xBF1A2F35);
            g.fillGradient(13,71,337,76,flow,shade(flow,38));
            for(int x:new int[]{16,334}){
                card(g,x-5,61,10,26,0xAAB1C2BC);

            }
            if(!valve){
                int phase=(int)(clock/23%22);
                for(int pos=24+phase;pos<325;pos+=22){
                    g.fill(pos,72,pos+5,73,0xFFC2F3F4);
                    g.fill(pos+1,74,pos+3,76,0xDAE2FAFC);
                }
            }
            for(int i=0;i<OUTLETS.length;i++){
                int x=OUTLETS[i],out=end(i);
                line(g,x,out,x,73,12,0xFF2A4753);
                line(g,x,out,x,73,8,0xFF7B9699);
                line(g,x,out,x,73,4,flow);
                boolean sealed=patched[i]>0, holding=clamping==i, placed=seated==i;
                boolean hover=socket(mouseX,mouseY)==i;
                int edge=sealed?GREEN:placed?AMBER:hover?0xFFF0ABA1:0xFFD37975;
                card(g,x-14,out-12,28,24,edge);

                shape(g,shapes[i],x,out,sealed?GREEN:placed?AMBER:PATCH[shapes[i]]);
                if(placed){
                    g.renderOutline(x-17,out-15,34,30,0xB4FFD280);
                    if(holding)timing(g,x-18,out+15,36,clampStarted,clock,board.getInt("ClampMin"),board.getInt("ClampMax"));
                }
                if(!sealed&&!valve&&!placed){
                    int pulse=(int)(clock/40+i*7)%17;
                    int dropY=out+2+pulse;
                    g.fill(x+14+pulse/6,dropY,x+17+pulse/6,dropY+3,0xCB79D9F9);
                    if(pulse>5)g.fill(x+18,dropY-5,x+20,dropY-3,0x8379D9F9);
                }
            }
            card(g,13,9,119,23,0x94678984);
            lamp(g,24,20,valve?GREEN:board.getBoolean("HighFlow")?RED:flow);
            text(g,t(board.getBoolean("HighFlow")?"high_flow":"low_flow"),34,16,MUTED);
            text(g,t("pressure"),154,12,MUTED);
            for(int i=0;i<5;i++){
                int color=i<board.getInt("Pressure")?RED:0xFF365661;
                g.fillGradient(154+i*13,23,165+i*13,28,color,shade(color,44));
            }
            card(g,244,10,93,19,valve?GREEN:accent());
            g.fill(249,16,254,23,valve?GREEN:flow);
            center(g,t(valve?"valve_closed":"valve_open"),293,15,TEXT);
            for(int type=1;type<PATCH.length;type++){
                int left=7+(type-1)*42;
                int color=stock[type-1]==0?shade(PATCH[type],70):PATCH[type];
                card(g,left,125,39,33,selected==type?accent():0xA46B857E);
                shape(g,type,left+19,137,color);
                center(g,"×"+stock[type-1],left+19,147,stock[type-1]==0?MUTED:TEXT);
            }
            if(dragging>0&&inside(mouseX,mouseY,0,0,WIDTH,HEIGHT)){
                g.fill(mouseX-10,mouseY-10,mouseX+11,mouseY+11,0xD0142731);
                shape(g,dragging,mouseX,mouseY,PATCH[dragging]);
            }
        }

        private void shape(GuiGraphics g,int type,int x,int y,int color){
            switch(type){
                case 1->{
                    g.fill(x-3,y-6,x+4,y+7,shade(color,34));
                    g.fill(x-6,y-3,x+7,y+4,shade(color,34));
                    g.fill(x-2,y-5,x+3,y+5,color);
                    g.fill(x-5,y-2,x+6,y+3,color);
                }
                case 2->{
                    g.renderOutline(x-6,y-6,13,13,shade(color,34));
                    g.renderOutline(x-5,y-5,11,11,color);
                }
                case 3->{
                    for(int i=0;i<6;i++)g.fill(x-i,y-5+i*2,x+i+1,y-3+i*2,i%2==0?color:shade(color,28));
                }
                case 4->{line(g,x-6,y,x,y-6,2,color);line(g,x,y-6,x+6,y,2,color);line(g,x+6,y,x,y+6,2,color);line(g,x,y+6,x-6,y,2,color);}
                case 5->{line(g,x-6,y-6,x+6,y+6,3,color);line(g,x+6,y-6,x-6,y+6,3,color);}
                case 6->{g.fill(x-6,y-5,x+7,y-2,color);g.fill(x-1,y-2,x+2,y+6,color);}
                case 7->{g.fill(x-6,y-5,x-3,y+6,color);g.fill(x+4,y-5,x+7,y+6,color);g.fill(x-3,y+3,x+4,y+6,color);}
                case 8->{line(g,x-6,y-5,x+6,y-5,2,color);line(g,x+6,y-5,x-6,y+5,2,color);line(g,x-6,y+5,x+6,y+5,2,color);}
                default->{}
            }
        }

        @Override boolean click(int x,int y,int button){
            if(button!=0)return false;
            if(inside(x,y,244,10,93,19)){send("valve");return true;}
            for(int i=0;i<BunkerRepair.Puzzle.SHAPES;i++)if(inside(x,y,7+i*42,125,39,33)){
                selected=i+1;dragging=selected;return true;
            }
            int target=socket(x,y);
            if(target<0)return false;
            if(target==board.getInt("Seated")){
                clamping=target;
                mouseX=x;mouseY=y;
                clampStarted=Util.getMillis();
                send("clamp "+(target+1));
                return true;
            }
            if(selected>0)send("seat "+(target+1)+" "+selected);
            return true;
        }

        @Override boolean release(int x,int y,int button){
            if(button!=0)return false;
            boolean held=clamping>=0;
            if(held&&socket(x,y)==clamping&&!finished()){
                send("seal "+(clamping+1));
                clamping=-1;
            } else cancelClamp();
            int shape=dragging;
            dragging=0;
            int target=socket(x,y);
            if(shape>0&&target>=0&&!finished())send("seat "+(target+1)+" "+shape);
            return held||shape>0;
        }

        @Override boolean drag(int x,int y,int button){
            if(button!=0)return false;
            if(clamping>=0&&socket(x,y)!=clamping)cancelClamp();
            return clamping>=0||dragging>0;
        }

        @Override void boardChanged(CompoundTag previous){
            if(clamping>=0&&board.getInt("Seated")!=clamping)clamping=-1;
        }

        private void cancelClamp(){
            if(clamping<0)return;
            clamping=-1;
            if(!finished())send("unclamp");
        }

        private static int socket(int x,int y){
            for(int i=0;i<OUTLETS.length;i++)
                if(inside(x,y,OUTLETS[i]-15,end(i)-14,31,29))return i;
            return -1;
        }
    }

    private static final class Fiber extends BunkerRepairScreen {
        private record Point(int x,int y) {}
        private static final int LEFT=102, TOP=5, STEP=29, COLS=BunkerRepair.Puzzle.WIDTH;
        private static final int BLUE=0xFF88C8FF, GOLD=0xFFFFCD84;
        private java.util.List<Point> blue=java.util.List.of(), gold=java.util.List.of();
        private int lastTile=-1;
        private long turnedAt,pulseStart=-1;
        private boolean sent;

        Fiber(CompoundTag view){super(view,"fiber");}
        @Override String instructions(){return t("fiber_hint");}
        @Override String progress(){
            return t(pulseStart>=0?"pulse_travel":board.getBoolean("BlueReady")&&board.getBoolean("GoldReady")
                    ?"receiver_linked":"receiver_idle");
        }
        @Override void controls(){button(117,131,116,t("action.pulse"),pulseStart<0,this::pulse);}

        @Override void draw(GuiGraphics g){
            grid(g);
            var tiles=board.getIntArray("Tiles");
            var channelA=board.getIntArray("Blue");
            var channelB=board.getIntArray("Gold");
            var repair=board.getIntArray("FiberRepair");
            var calibration=board.getIntArray("Calibration");
            var target=board.getIntArray("CalibrationTarget");
            if(tiles.length!=BunkerRepair.Puzzle.FIBER_TILES||repair.length!=tiles.length)return;
            lane(g,1,BLUE,board.getBoolean("BlueReady"));
            lane(g,2,GOLD,board.getBoolean("GoldReady"));
            for(int i=0;i<tiles.length;i++){
                int x=LEFT+i%COLS*STEP,y=TOP+i/COLS*STEP,cx=x+STEP/2,cy=y+STEP/2;
                boolean hover=inside(mouseX,mouseY,x,y,STEP,STEP);
                boolean flash=i==lastTile&&clock-turnedAt<180;
                card(g,x+1,y+1,STEP-2,STEP-2,repair[i]==1?RED:repair[i]==2?AMBER:flash||hover?accent():0x8B6B837E);
                if(repair[i]==2){
                    for(int side=0;side<4;side++){
                        int px=cx+(side==1?8:side==3?-8:0),py=cy+(side==0?-8:side==2?8:0);
                        g.fill(px-2,py-2,px+3,py+3,side==target[i]?GREEN:0xFF536963);
                        if(side==calibration[i])g.renderOutline(px-4,py-4,9,9,AMBER);
                    }
                    continue;
                }
                int color=channelA[i]>0?BLUE:channelB[i]>0?GOLD:0xFF83938F;
                int mask=tiles[i];
                if((mask&1)!=0)drawSignal(g,cx,y,cx,cy,color);
                if((mask&2)!=0)drawSignal(g,cx,cy,x+STEP,cy,color);
                if((mask&4)!=0)drawSignal(g,cx,cy,cx,y+STEP,color);
                if((mask&8)!=0)drawSignal(g,x,cy,cx,cy,color);
                if(repair[i]==1)drawGuide(g,spliceGuide(i));
                else g.fill(cx-2,cy-2,cx+3,cy+3,color);
            }
            if(pulseStart>=0){drawPulse(g,blue,BLUE);drawPulse(g,gold,GOLD);}
        }

        private void lane(GuiGraphics g,int row,int color,boolean ready){
            int mid=TOP+row*STEP+STEP/2;
            card(g,14,mid-10,52,21,0x956F8680);
            card(g,284,mid-10,52,21,0x956F8680);
            drawSignal(g,37,mid,LEFT,mid,color);
            drawSignal(g,LEFT+STEP*COLS,mid,312,mid,ready?color:0xFF526660);
            lamp(g,40,mid,color);
            lamp(g,310,mid,ready?color:0xFF526660);
        }

        private void drawSignal(GuiGraphics g,int x1,int y1,int x2,int y2,int color){
            line(g,x1,y1,x2,y2,7,shade(color,61));
            line(g,x1,y1,x2,y2,3,color);
            line(g,x1,y1,x2,y2,1,0x93FFFFFF);
        }

        private void drawPulse(GuiGraphics g,java.util.List<Point> route,int color){
            float remaining=(clock-pulseStart)/4f;
            for(int i=1;i<route.size();i++){
                var from=route.get(i-1);var to=route.get(i);
                int length=length(from,to);
                if(remaining>length&&i+1<route.size()){remaining-=length;continue;}
                float fraction=Math.clamp(remaining/Math.max(1,length),0f,1f);
                int x=Math.round(from.x+(to.x-from.x)*fraction),y=Math.round(from.y+(to.y-from.y)*fraction);
                g.fill(x-5,y-5,x+6,y+6,(color&0xFFFFFF)|0x77000000);
                g.fill(x-3,y-3,x+4,y+4,color);
                g.fill(x-1,y-1,x+2,y+2,0xFFFFFFFF);
                return;
            }
        }

        private static int length(Point a,Point b){return Math.abs(b.x-a.x)+Math.abs(b.y-a.y);}
        private static int distance(java.util.List<Point> points){
            int sum=0;
            for(int i=1;i<points.size();i++)sum+=length(points.get(i-1),points.get(i));
            return sum;
        }
        private static Point center(int tile){return new Point(LEFT+tile%COLS*STEP+STEP/2,TOP+tile/COLS*STEP+STEP/2);}

        private java.util.List<Point> route(int row,int[] live,boolean connected){
            int mid=TOP+row*STEP+STEP/2;
            var points=new java.util.ArrayList<Point>();
            points.add(new Point(40,mid));
            for(int ordinal=1;ordinal<=live.length;ordinal++) {
                int tile=-1;
                for(int i=0;i<live.length;i++) if(live[i]==ordinal){tile=i;break;}
                if(tile<0)break;
                points.add(center(tile));
            }
            if(connected)points.add(new Point(310,mid));
            else if(points.size()==1)points.add(new Point(LEFT,mid));
            return java.util.List.copyOf(points);
        }

        private void routes(){
            blue=route(1,board.getIntArray("Blue"),board.getBoolean("BlueReady"));
            gold=route(2,board.getIntArray("Gold"),board.getBoolean("GoldReady"));
        }

        private void pulse(){
            if(pulseStart>=0)return;
            routes();
            pulseStart=Util.getMillis();
            sent=false;
            rebuildWidgets();
        }

        @Override void boardChanged(CompoundTag previous){
            if(pulseStart<0)return;
            if(sent){pulseStart=-1;sent=false;}
            else routes();
        }

        @Override public void tick(){
            if(pulseStart<0||sent||finished())return;
            if(Util.getMillis()-pulseStart>=Math.max(distance(blue),distance(gold))*4L+100){
                sent=true;
                send("pulse");
            }
        }

        private Guide spliceGuide(int tile){
            var point=center(tile);
            return new Guide(BunkerRepair.Gesture.SPLICE,tile,point.x-10,point.x+10,point.y);
        }

        @Override boolean click(int x,int y,int button){
            if(pulseStart>=0||!inside(x,y,LEFT,TOP,COLS*STEP,4*STEP)||(button!=0&&button!=1))return false;
            int tile=(y-TOP)/STEP*COLS+(x-LEFT)/STEP;
            int[] repair=board.getIntArray("FiberRepair");
            if(tile>=repair.length)return false;
            lastTile=tile;
            turnedAt=Util.getMillis();
            if(repair[tile]==1)return startStroke(spliceGuide(tile),x,y,button);
            String action=repair[tile]==2?(button==1?"tune ":"lock "):button==1?"rotate_back ":"rotate ";
            send(action+(tile+1));
            return true;
        }
    }

    private static final class ShortCircuit extends BunkerRepairScreen {
        private int selected=-1,measuring=-1;
        private long measurementStart,nextReading;
        private int breaker=-1, breakerStartY;
        private boolean dragging;

        ShortCircuit(CompoundTag view){super(view,"short");}
        @Override String instructions(){return t("short_hint");}
        @Override String progress(){
            int stage=board.getInt("FuseStage");
            return t(stage==1?"fuse_cut":stage==2?"fuse_ready":stage==3?"fuse_solder":measuring>=0?"meter_sampling":
                    board.getInt("Lead")>=0?"probe_attached":"probe_disconnected");
        }

        @Override void controls(){
            boolean isolated=board.getInt("Isolated")>=0;
            int lead=board.getInt("Lead");
            button(207,135,104,t("action.probe"),lead>=0&&!isolated&&measuring<0&&board.getInt("Meter")>0,this::measure);
        }

        private void connect(int branch){
            selected=branch;
            measuring=-1;
            send("connect "+(branch+1));
        }

        private void measure(){
            measuring=board.getInt("Lead");
            if(measuring<0)return;
            measurementStart=Util.getMillis();
            nextReading=measurementStart+BunkerRepair.Puzzle.METER_HOLD_TICKS*50L+100;
            send("measure "+(measuring+1));
            rebuildWidgets();
        }

        @Override void boardChanged(CompoundTag previous){
            if(measuring>=0&&(board.getInt("Lead")!=measuring||
                    previous.getBoolean("Measuring")&&!board.getBoolean("Measuring")))measuring=-1;
        }

        @Override public void tick(){
            if(measuring<0||finished()||!board.getBoolean("Measuring"))return;
            long now=Util.getMillis();
            if(now>=nextReading){
                nextReading=now+250;
                send("probe "+(measuring+1));
            }
        }

        @Override void draw(GuiGraphics g){
            grid(g);
            var reading=board.getIntArray("Readings");
            var previous=board.getIntArray("Previous");
            var samples=board.getIntArray("Samples");
            if(reading.length!=6||previous.length!=6||samples.length!=6)return;
            int isolated=board.getInt("Isolated"), lead=board.getInt("Lead");
            g.fill(23,16,31,127,0x865F6D5E);
            g.fill(25,16,28,127,0xB9AAAC86);
            for(int i=0;i<6;i++){
                int row=15+i*19;
                int color=isolated==i?0xFF686555:0xB99C9C7D;
                line(g,26,row+8,124,row+8,3,color);
                card(g,39,row,84,16,i==selected?accent():0x956F8680);
                text(g,t("branch",i+1),45,row+4,TEXT);
                right(g,reading[i]==0?"··":reading[i]+"V",112,row+4,reading[i]>40?RED:MUTED);
                for(int n=0;n<3;n++)g.fill(48+n*5,row+1,51+n*5,row+2,n<samples[i]?accent():0x6C52726B);
                if(lead==i||isolated==i)lamp(g,123,row+8,isolated==i?GREEN:RED);
                if(isolated<0&&samples[i]>=3){
                    int y=row+7+(breaker==i?Math.clamp(mouseY-breakerStartY,0,9):0);
                    g.fill(29,row+1,39,row+18,0xCC2B3E3A);
                    g.fill(30,y-2,38,y+3,breaker==i?AMBER:accent());
                }
            }
            card(g,128,9,211,116,0x956F8680);
            g.fillGradient(135,15,332,100,0xA2223D34,0xB2172824);
            g.renderOutline(135,15,197,85,0x78678378);
            text(g,t("meter",board.getInt("Meter")),142,20,GREEN);
            for(int i=0;i<7;i++)g.fill(143+i*27,36,144+i*27,95,0x60547868);
            for(int i=0;i<5;i++)g.fill(141,39+i*13,326,40+i*13,0x60547868);
            int visible=lead>=0?lead:selected;
            if(measuring>=0){
                float progress=Math.clamp((clock-measurementStart)/500f,0f,1f);
                int scan=142+(int)(183*progress);
                g.fill(scan-4,38,scan+5,95,0x607AD696);
                g.fill(scan,37,scan+1,96,0xFFD8FFC8);
                meter(g,142,107,112,4,progress,GREEN);
            } else if(visible>=0&&reading[visible]>0){
                int value=reading[visible],old=previous[visible]==0?value:previous[visible];
                int x1=143,y1=90-old/2;
                for(int i=1;i<=27;i++){
                    int a=i<12?old:value;
                    int x2=143+i*6,y2=90-a/2+(int)((clock/120+i)%3)-1;
                    line(g,x1,y1,x2,y2,3,shade(a>40?RED:GREEN,52));
                    line(g,x1,y1,x2,y2,1,a>40?RED:GREEN);
                    x1=x2;y1=y2;
                }
                text(g,old+"V  →  "+value+"V",143,105,TEXT);
            } else center(g,t("probe_branch"),231,65,MUTED);

            g.fill(277,105,327,121,0x96293934);

            int stage=board.getInt("FuseStage");
            if(stage==1||stage==3){
                drawGuide(g,joint(isolated,stage));
                line(g,316,110,301,117,5,0xFF58635F);
                line(g,308,113,296,119,2,stage==1?accent():AMBER);
            } else if(stage==2){
                if(!dragging)fuse(g,314,113);
                else fuse(g,mouseX,mouseY);
            } else{
                int tx=dragging?mouseX:lead>=0?123:312;
                int ty=dragging?mouseY:lead>=0?23+lead*19:112;
                cable(g,304,119,tx,ty);
                probe(g,tx,ty);
            }
        }

        private void cable(GuiGraphics g,int x,int y,int tx,int ty){
            int bendX=(x+tx)/2;
            int bendY=Math.min(129,Math.max(y,ty)+8);
            for(int color:new int[]{0xFF24191C,0xFFD56E67}){
                int width=color==0xFF24191C?5:2;
                line(g,x,y,x-9,bendY,width,color);
                line(g,x-9,bendY,bendX,bendY,width,color);
                line(g,bendX,bendY,tx+9,ty+4,width,color);
                line(g,tx+9,ty+4,tx,ty,width,color);
            }
        }

        private void probe(GuiGraphics g,int x,int y){
            g.fill(x-4,y,x+12,y+4,0xFF21191B);
            g.fill(x,y-2,x+10,y+3,0xFFE78172);
            g.fill(x-4,y,x,y+1,0xFFF6D6AF);
            g.fill(x+4,y-2,x+6,y+2,0xFFFFB69B);
        }

        private void fuse(GuiGraphics g,int x,int y){
            card(g,x-10,y-4,20,8,0xFFD0D7AC);
            g.fill(x-6,y-2,x+7,y+2,0xFFC6E4BD);
            g.fill(x-8,y-3,x-5,y+3,0xFFC3A678);
            g.fill(x+6,y-3,x+9,y+3,0xFFC3A678);
        }

        private void right(GuiGraphics g,String value,int x,int y,int color){text(g,value,x-font.width(value),y,color);}
        private static int branch(int x,int y){return inside(x,y,39,15,90,6*19)?(y-15)/19:-1;}

        private Guide joint(int tile,int stage){
            return new Guide(stage==1?BunkerRepair.Gesture.CUT:BunkerRepair.Gesture.SOLDER,tile,51,108,23+tile*19);
        }

        @Override boolean click(int x,int y,int button){
            if(button==1&&inside(x,y,20,10,110,115)){
                measuring=-1;
                send("disconnect");
                return true;
            }
            if(button!=0)return false;
            int stage=board.getInt("FuseStage");
            if(stage==1||stage==3)return startStroke(joint(board.getInt("Isolated"),stage),x,y,button);
            if(inside(x,y,291,102,45,24)){
                if(stage==2)send("lift");
                dragging=true;
                mouseX=x;mouseY=y;
                return true;
            }
            if(stage>0)return false;
            if(inside(x,y,28,15,12,6*19)){
                int row=(y-15)/19;
                var samples=board.getIntArray("Samples");
                if(samples.length==6&&samples[row]>=3){
                    breaker=row;
                    breakerStartY=y;
                    mouseY=y;
                    return true;
                }
            }
            int target=branch(x,y);
            if(target<0)return false;
            selected=target;
            if(x>=116&&board.getInt("Lead")==target){
                dragging=true;mouseX=x;mouseY=y;
            }
            rebuildWidgets();
            return true;
        }

        @Override boolean release(int x,int y,int button){
            if(button!=0)return false;
            if(breaker>=0){
                int row=breaker;
                breaker=-1;
                int top=15+row*19;
                boolean click=inside(x,y,28,top,12,19)&&Math.abs(y-breakerStartY)<5;
                boolean pulled=x>=20&&x<=49&&y>=breakerStartY+5;
                if(!finished()&&(click||pulled))send("isolate "+(row+1));
                return true;
            }
            if(!dragging)return false;
            dragging=false;
            if(finished())return true;
            int target=branch(x,y),isolated=board.getInt("Isolated");
            if(isolated>=0){
                if(target==isolated&&board.getInt("FuseStage")==2)send("fit "+(target+1));
                else send("discard");
            } else if(target>=0)connect(target);
            return true;
        }
    }

    private static final class Contacts extends BunkerRepairScreen {
        private record Fleck(int x,int y,long start,int color) {}
        private static final int[] X={58,171,287,113,232},Y={37,52,34,101,108};
        private static final int[] DX={-15,-4,8,-11,0,13},DY={-6,-6,-6,5,5,5};
        private static final int[] FORCE={0,0xFF91CDE6,0xFFF5CB73,0xFFEE9078};
        private final java.util.List<Fleck> flecks=new java.util.ArrayList<>();
        private boolean scrub;
        private int tool=1,lastX,lastY;
        private long next;
        private boolean spare;
        Contacts(CompoundTag view){super(view,"contacts");}
        @Override String instructions(){return t("contacts_hint");}
        @Override String progress(){
            int clean=0;
            var condition=board.getIntArray("Corrosion");
            var stages=board.getIntArray("ContactStage");
            for(int i=0;i<Math.min(condition.length,stages.length);i++)
                if(condition[i]==0&&(stages[i]==0||stages[i]==4))clean++;
            return t("contacts_count",clean,5);
        }
        @Override void controls(){
            for(int i=1;i<=5;i++){
                int strength=i;
                String label=i==4?t("action.paste"):i==5?t("action.iron"):t("brush",i);
                button(10+(i-1)*68,137,61,(tool==i?"• ":"")+label,true,()->{tool=strength;rebuildWidgets();});
            }
        }

        @Override void boardChanged(CompoundTag old){
            var before=old.getIntArray("Spots");
            var after=board.getIntArray("Spots");
            var oldCorrosion=old.getIntArray("Corrosion");
            var corrosion=board.getIntArray("Corrosion");
            if(before.length!=5||after.length!=5||oldCorrosion.length!=5||corrosion.length!=5)return;
            long time=Util.getMillis();
            for(int i=0;i<5;i++){
                int removed=before[i]&~after[i];
                for(int spot=0;spot<6;spot++)if((removed&(1<<spot))!=0)
                    flecks.add(new Fleck(X[i]+DX[spot],Y[i]+DY[spot],time,0xFFD29560));
                if(oldCorrosion[i]<0&&corrosion[i]>0)flecks.add(new Fleck(X[i],Y[i],time,GREEN));
            }
        }

        @Override void draw(GuiGraphics g){
            grid(g);
            var corrosion=board.getIntArray("Corrosion");
            var force=board.getIntArray("Force");
            var spots=board.getIntArray("Spots");
            var stages=board.getIntArray("ContactStage");
            if(corrosion.length!=5||force.length!=5||spots.length!=5||stages.length!=5)return;
            for(int i=0;i<5;i++){
                int x=X[i],y=Y[i];
                boolean broken=corrosion[i]<0, clean=corrosion[i]==0&&(stages[i]==0||stages[i]==4);
                int copper=broken?0xFFAA6055:clean?0xFFD4B682:0xFFAA7D4F;
                trace(g,x-43,y+13,x-43,y,copper);
                trace(g,x-43,y,x+42,y,copper);
                trace(g,x+42,y,x+42,y-16,copper);

                card(g,x-24,y-14,49,29,clean?GREEN:FORCE[force[i]]);
                g.fill(x-20,y-10,x+21,y+12,0x8F192826);
                for(int pin=0;pin<6;pin++){
                    int px=x-18+pin*6;
                    g.fillGradient(px,y-9,px+4,y+11,copper,shade(copper,50));
                    g.fill(px+1,y-7,px+2,y+7,0x4FFCE8A6);
                }
                for(int spot=0;spot<6;spot++)if((spots[i]&(1<<spot))!=0){
                    int rx=x+DX[spot],ry=y+DY[spot];
                    g.fill(rx-4,ry-3,rx+5,ry+4,0xFF4F3528);
                    g.fill(rx-3,ry-2,rx+4,ry+3,0xFF9E5235);
                    g.fill(rx-2,ry-2,rx+1,ry,0xFFC27D51);
                    g.fill(rx+2,ry+1,rx+4,ry+3,0xFFCD8760);
                }
                if(broken){
                    line(g,x-6,y-5,x+6,y+5,4,0xFF4C332D);
                    line(g,x-6,y-5,x+6,y+5,2,RED);
                }
                                String condition=broken?"trace_broken":clean?"clean":corrosion[i]>0?"force":"contact_stage."+stages[i];
                center(g,t(condition,force[i]),x,y+18,broken?RED:clean?GREEN:corrosion[i]>0?FORCE[force[i]]:AMBER);
                if(tool>=4){
                    Guide guide=guide(i,corrosion,stages);
                    if(guide!=null)drawGuide(g,guide);
                }
            }
            if(tool==5&&java.util.Arrays.stream(stages).anyMatch(stage->stage==2)){
                card(g,298,94,42,30,accent());
                if(!spare)replacement(g,318,108);
                else replacement(g,mouseX,mouseY);
            }
            flecks.removeIf(fleck->clock-fleck.start>350);
            for(var fleck:flecks){
                float age=Math.clamp((clock-fleck.start)/350f,0f,1f);
                for(int p=0;p<4;p++){
                    int x=fleck.x+Math.round(age*(p*9-13));
                    int y=fleck.y-Math.round(age*(12+p*2))+Math.round(age*age*10);
                    int color=(Math.round(255*(1-age))<<24)|(fleck.color&0xFFFFFF);
                    g.fill(x,y,x+2,y+2,color);
                }
            }
            if(!spare&&inside(mouseX,mouseY,0,0,WIDTH,131))brush(g,mouseX,mouseY);
        }

        private void trace(GuiGraphics g,int x1,int y1,int x2,int y2,int copper){
            line(g,x1,y1,x2,y2,5,shade(copper,59));
            line(g,x1,y1,x2,y2,3,copper);
            line(g,x1,y1,x2,y2,1,0x8FAF8260);
        }

        private void brush(GuiGraphics g,int x,int y){
            if(tool>=4){
                line(g,x+1,y,x+10,y-8,3,tool==4?0xFFD6DCD8:AMBER);
                line(g,x+10,y-8,x+19,y-17,7,0xFF9AAEAA);
                line(g,x+12,y-10,x+17,y-15,4,GREEN);
                return;
            }
            int color=FORCE[tool];
            line(g,x+4,y-4,x+17,y-17,5,shade(color,61));
            line(g,x+6,y-6,x+18,y-18,2,color);
            line(g,x-4,y-3,x+4,y+5,3,scrub?color:shade(color,25));
            line(g,x-4,y-1,x+2,y+5,1,0xFFE0D9B3);
        }

        private Guide guide(int i,int[] corrosion,int[] stages){
            if(tool==4&&corrosion[i]<0)return new Guide(BunkerRepair.Gesture.PASTE,i,X[i]-19,X[i]+19,Y[i]);
            if(tool==5&&corrosion[i]==0&&(stages[i]==1||stages[i]==3))
                return new Guide(stages[i]==1?BunkerRepair.Gesture.CUT:BunkerRepair.Gesture.SOLDER,i,X[i]-19,X[i]+19,Y[i]);
            return null;
        }

        private void replacement(GuiGraphics g,int x,int y){
            card(g,x-10,y-7,20,14,accent());
            g.fill(x-6,y-4,x+7,y+5,0xFF32443A);
            for(int i=0;i<4;i++)g.fill(x-5+i*3,y-4,x-4+i*3,y+5,0xFFD8BA7D);
        }

        @Override boolean click(int x,int y,int button){
            if(button!=0||!inside(x,y,0,0,WIDTH,130))return false;
            lastX=x;lastY=y;
            scrub=tool<=3;
            if(scrub)return true;
            var stages=board.getIntArray("ContactStage");
            var corrosion=board.getIntArray("Corrosion");
            if(stages.length!=5||corrosion.length!=5)return false;
            if(tool==5&&inside(x,y,298,94,42,30)&&java.util.Arrays.stream(stages).anyMatch(stage->stage==2)){
                spare=true;
                send("lift");
                return true;
            }
            for(int i=0;i<X.length;i++){
                Guide guide=guide(i,corrosion,stages);
                if(guide!=null&&startStroke(guide,x,y,button))return true;
            }
            return false;
        }

        @Override boolean drag(int x,int y,int button){
            if(button!=0||!scrub)return false;
            int dx=x-lastX,dy=y-lastY;
            int length=Math.max(Math.abs(dx),Math.abs(dy));
            if(length<2)return true;
            if(Util.getMillis()<next)return true;
            var corrosion=board.getIntArray("Corrosion");
            var spots=board.getIntArray("Spots");
            if(corrosion.length!=5||spots.length!=5)return true;
            int samples=Math.min(64,length);
            for(int sample=1;sample<=samples;sample++){
                int px=lastX+dx*sample/samples, py=lastY+dy*sample/samples;
                if(scrape(px,py,corrosion,spots))break;
            }
            lastX=x;lastY=y;
            return true;
        }

        private boolean scrape(int x,int y,int[] corrosion,int[] spots){
            for(int tile=0;tile<5;tile++) if(corrosion[tile]>0) {
                for(int spot=0;spot<6;spot++) if((spots[tile]&(1<<spot))!=0
                        &&inside(x,y,X[tile]+DX[spot]-4,Y[tile]+DY[spot]-4,9,9)){
                    next=Util.getMillis()+switch(tool){case 1->270;case 2->170;default->120;};
                    send("clean "+(tile+1)+" "+tool+" "+(spot+1));
                    return true;
                }
            }
            return false;
        }

        @Override boolean release(int x,int y,int button){
            if(button!=0)return false;
            boolean wasScrubbing=scrub;
            scrub=false;
            if(!spare)return wasScrubbing;
            spare=false;
            if(finished())return true;
            var stages=board.getIntArray("ContactStage");
            for(int i=0;i<X.length;i++)if(stages.length==5&&stages[i]==2&&inside(x,y,X[i]-12,Y[i]-9,25,19)){
                send("fit "+(i+1));
                return true;
            }
            send("discard");
            return true;
        }
    }
}
