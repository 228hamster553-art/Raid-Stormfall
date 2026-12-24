package dev.raidstormfall;

import com.mojang.math.Axis;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

final class EnergyInsertionScreen extends Screen {
    private static final int TEXT=0xFFE0E7DF, MUTED=0xFFABC0BA, METAL=0xA57A928A, CONTACT=0xB498AC9F;
    private static final int SEAT_Y=165, SEAT_MS=330, LATCH_MS=540, WAIT_MS=2600;
    private static final ResourceLocation CELL=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"textures/gui/energy_insertion_cell.png");
    private static final ResourceLocation POUCH=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"textures/gui/energy_insertion_pouch.png");
    private CompoundTag view;
    private int x,y,w,h,top,page,slot=-1,dragX,dragY,dragBay=-1;
    private int releaseX,releaseY,insertFromX,insertFromY,insertedBay=-1,enteredBay=-1;
    private long sampleAt,movedAt,lastScrape,waitingSince,insertedAt;
    private boolean latchSound;
    private float dragTilt,scaleX,scaleY;

    private EnergyInsertionScreen(CompoundTag view){
        super(UiText.component(view.getBoolean("Scanner")?"ore_scan.insertion":"cell.insert.title"));
        this.view=view;
    }

    static void show(CompoundTag view){
        var mc=Minecraft.getInstance();
        if(view.getBoolean("Open"))mc.setScreen(new EnergyInsertionScreen(view));
        else if(mc.screen instanceof EnergyInsertionScreen screen && screen.view.getLong("Id")==view.getLong("Id"))
            screen.update(view);
    }

    private void update(CompoundTag incoming){
        int[] old=view.getIntArray("Bays"),current=incoming.getIntArray("Bays");
        waitingSince=0;
        for(int i=0;i<Math.min(old.length,current.length);i++)if(old[i]==0&&current[i]>0){
            insertedBay=i;
            insertFromX=releaseX;
            insertFromY=releaseY;
            insertedAt=Util.getMillis();
            latchSound=false;
            sound(SoundEvents.COMPARATOR_CLICK,0.83f,0.3f);
        }
        if(!incoming.getString("Status").isEmpty()&&!incoming.getString("Status").equals("inserted"))
            sound(SoundEvents.DISPENSER_FAIL,0.9f,0.28f);
        view=incoming;
        page=Math.min(page,lastPage());
        rebuildWidgets();
    }

    @Override protected void init(){
        w=Math.min(424,width-16);
        h=Math.min(288,height-16);
        x=(width-w)/2;
        y=(height-h)/2;
        top=y+44;
        scaleX=Math.max(0.1f,(w-20f)/EnergyInsertion.WIDTH);
        scaleY=Math.max(0.1f,(h-70f)/EnergyInsertion.HEIGHT);
        button(w-30,"×",this::onClose);
        if(lastPage()>0){
            button(w-79,"‹",()->change(-1));
            button(w-56,"›",()->change(1));
        }
    }

    private void button(int offset,String label,Runnable action){
        addRenderableWidget(new FieldButton(x+offset,y+7,20,16,label,BunkerRepairScreen.accent(),false,action));
    }

    private int lastPage(){return Math.max(0,(view.getList("Inventory",10).size()-1)/4);}
    private void change(int step){if(slot<0)page=Math.clamp(page+step,0,lastPage());}
    private int bx(double raw){return Math.clamp((int)((raw-x-10)/scaleX),0,EnergyInsertion.WIDTH-1);}
    private int by(double raw){return Math.clamp((int)((raw-top)/scaleY),0,EnergyInsertion.HEIGHT-1);}
    private int bayCenter(int bay){return EnergyInsertion.center(bay,view.getBoolean("Scanner"));}
    private int bayAt(int x){return x<EnergyInsertion.POUCH_RIGHT?-1:EnergyInsertion.nearest(x,view.getBoolean("Scanner"));}
    private void send(int op,int x,int y){PacketDistributor.sendToServer(new EnergyInsertion.Move(view.getLong("Id"),op,slot,x,y));}

    @Override public void tick(){
        long now=Util.getMillis();
        if(waitingSince>0&&now-waitingSince>WAIT_MS)waitingSince=0;
        if(insertedBay>=0&&!latchSound&&now-insertedAt>=LATCH_MS){
            latchSound=true;
            sound(SoundEvents.IRON_TRAPDOOR_CLOSE,1.22f,0.25f);
            sound(SoundEvents.COPPER_BULB_TURN_ON,1.15f,0.35f);
        }
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        long now=Util.getMillis();
        int bottom=top+Math.round(EnergyInsertion.HEIGHT*scaleY);
        FieldUi.shade(g,width,height);
        FieldUi.terminalPanel(g,x,y,w,h);
        g.fill(x+10,y+8,x+13,y+20,BunkerRepairScreen.accent());
        g.drawString(font,title,x+18,y+10,BunkerRepairScreen.accent(),false);
        g.fill(x+10,y+22,x+w-10,y+23,0x546F8983);
        var help=font.split(UiText.component("cell.insert.hint"),w-24);
        for(int i=0;i<Math.min(2,help.size());i++)g.drawString(font,help.get(i),x+12,y+25+i*9,MUTED,false);
        g.enableScissor(x+10,top,x+w-10,bottom);
        g.pose().pushPose();
        g.pose().translate(x+10,top,0);
        g.pose().scale(scaleX,scaleY,1);
        draw(g,bx(mx),by(my),now);
        g.pose().popPose();
        g.disableScissor();
        footer(g);
        super.render(g,mx,my,partial);
    }

    private void footer(GuiGraphics g){
        String status=view.getString("Status");
        String key="";
        int color=MUTED;
        if(slot>=0){
            int bay=bayAt(dragX);
            int[] bays=view.getIntArray("Bays");
            if(bay<0)key="carry";
            else if(dragY>=EnergyInsertion.GATE_TOP&&enteredBay!=bay)key="top_only";
            else if(dragY>=EnergyInsertion.GATE_TOP&&Math.abs(dragX-bayCenter(bay))>=EnergyInsertion.WALL)key="wall_contact";
            else if(bay<bays.length&&bays[bay]>0&&dragY>=EnergyInsertion.GATE_TOP)key="occupied";
            else if(dragY>=EnergyInsertion.BAY_TOP&&Math.abs(dragX-bayCenter(bay))<=8){
                key="release";
                color=BunkerRepairScreen.accent();
            } else if(dragY>=EnergyInsertion.GATE_TOP&&Math.abs(dragX-bayCenter(bay))<=8){
                key="aligned";
                color=BunkerRepairScreen.accent();
            } else key=dragY<EnergyInsertion.GATE_TOP?"align":"center";
            if(color==MUTED)color=FieldButton.AMBER;
        } else if(waitingSince>0)key="seating";
        else if(!status.isEmpty()){
            key=status;
            color=status.equals("inserted")?BunkerRepairScreen.accent():FieldButton.AMBER;
        }
        if(key.isEmpty())return;
        g.fill(x+10,y+h-22,x+w-10,y+h-6,0x66202C2D);
        var statusText=UiText.component("cell.insert."+key,view.getInt("Charge"),view.getInt("Quality"));
        g.drawString(font,font.plainSubstrByWidth(statusText.getString(),w-28),x+14,y+h-18,color,false);
    }

    private void draw(GuiGraphics g,int mx,int my,long now){
        g.fill(98,19,EnergyInsertion.WIDTH,EnergyInsertion.HEIGHT,0x5410191B);
        g.fill(95,5,96,196,0x706A8279);
        g.drawString(font,UiText.text("cell.insert.bag"),8,5,MUTED,false);
        g.drawString(font,UiText.text("cell.insert.bays"),104,5,MUTED,false);
        g.fill(102,17,326,18,0x51677F78);
        rack(g,mx,my);
        var bays=view.getIntArray("Bays");
        int count=0,target=slot>=0?bayAt(dragX):waitingSince>0?bayAt(releaseX):-1;
        for(int i=0;i<bays.length;i++){
            int cx=bayCenter(i);
            boolean full=bays[i]>0,selected=i==target;
            if(full)count++;
            int signal=selected?full?0xFFC87970:Math.abs((slot>=0?dragX:releaseX)-cx)<=8
                    ?BunkerRepairScreen.accent():FieldButton.AMBER:full?0xFFA3B9AE:0x9E7C9B93;
            drawBay(g,cx,i,bays[i],signal,selected,now);
        }
        g.fill(102,195,326,196,0x4F64827B);
        g.drawCenteredString(font,UiText.text("cell.count",count,bays.length),212,199,MUTED);
        if(slot>=0){
            int center=target<0?dragX:bayCenter(target);
            boolean aligned=target>=0&&dragY>=EnergyInsertion.GATE_TOP&&enteredBay==target&&Math.abs(dragX-center)<EnergyInsertion.WALL;
            float tilt=dragTilt*(1-Math.clamp((now-movedAt)/180f,0f,1f));
            float riding=aligned?Math.min(0.45f,(dragY-EnergyInsertion.GATE_TOP)/90f):0f;
            float drawX=dragX+(center-dragX)*riding;
            drawCell(g,drawX,dragY,1.06f,dragY<129?tilt:tilt*0.36f,true);
        } else if(waitingSince>0){
            float settle=ease((now-waitingSince)/180f);
            int center=target<0?releaseX:bayCenter(target);
            drawCell(g,releaseX+(center-releaseX)*settle,releaseY+(SEAT_Y-releaseY)*settle,1.04f,0,true);
        }
    }

    private void rack(GuiGraphics g,int mx,int my){
        g.blit(POUCH,2,18,0,0,90,160,90,160);
        var cells=view.getList("Inventory",10);
        int start=page*4;
        if(cells.isEmpty())g.drawCenteredString(font,UiText.text("cell.insert.bag_empty"),47,47,MUTED);
        for(int i=start;i<Math.min(start+4,cells.size());i++){
            int index=i-start;
            int center=27+index%2*40, height=48+index/2*71;
            var row=cells.getCompound(i);
            boolean dragging=row.getInt("Slot")==slot;
            boolean hover=pocketAt(mx,my)==index;
            if(hover&&!dragging)BunkerRepairScreen.card(g,center-16,height-22,32,49,BunkerRepairScreen.accent());
            if(!dragging)drawCell(g,center,height,0.92f,0,false);
        }
        // The soft pocket walls cover the lower ends of the packed cells.
        g.pose().pushPose();
        g.pose().translate(0,0,42);
        g.blit(POUCH,2,65,0,47,90,19,90,160);
        g.blit(POUCH,2,136,0,118,90,19,90,160);
        for(int i=start;i<Math.min(start+4,cells.size());i++){
            int index=i-start;
            var row=cells.getCompound(i);
            if(row.getInt("Slot")!=slot)
                g.drawCenteredString(font,Integer.toString(row.getInt("Charge")),27+index%2*40,70+index/2*71,TEXT);
        }
        g.pose().popPose();
        if(lastPage()>0)g.drawCenteredString(font,(page+1)+" / "+(lastPage()+1),47,183,MUTED);
    }

    private static int pocketAt(int x,int y){
        int column=x>=10&&x<43?0:x>=50&&x<83?1:-1;
        int row=y>=23&&y<81?0:y>=94&&y<152?1:-1;
        return column<0||row<0?-1:row*2+column;
    }

    private void drawBay(GuiGraphics g,int cx,int bay,int charge,int signal,boolean selected,long now){
        int mouth=EnergyInsertion.BAY_TOP;
        boolean full=charge>0;
        boolean arriving=full&&bay==insertedBay&&now-insertedAt<LATCH_MS;
        float age=arriving?now-insertedAt:LATCH_MS;
        float latch=full?ease((age-SEAT_MS)/(LATCH_MS-SEAT_MS)):0f;
        boolean guided=selected&&!full;
        int lip=guided?signal:0x7F77938B;
        if(guided){
            g.fill(cx-23,69,cx+24,mouth,0x512A403D);
            rail(g,cx-13,lip,true);
            rail(g,cx+13,lip,true);
            for(int row=81;row<mouth-4;row+=16){
                int swatch=((now/75+row/16)%6)<2?signal:0x566C8A80;
                g.fill(cx-2,row,cx+3,row+1,swatch);
                g.fill(cx-1,row+1,cx+2,row+2,swatch);
                g.fill(cx,row+2,cx+1,row+3,swatch);
            }
        } else {
            g.fill(cx-13,70,cx-8,71,0x6E708B82);
            g.fill(cx+8,70,cx+13,71,0x6E708B82);
            g.fill(cx,76,cx+1,mouth-8,0x28466560);
        }
        if(guided&&slot>=0&&dragY>EnergyInsertion.GATE_TOP)meterAt(g,cx+22,dragY,signal);

        BunkerRepairScreen.card(g,cx-25,mouth,50,44,lip);
        g.fill(cx-12,mouth+3,cx+13,mouth+29,0x8511191B);
        g.fill(cx-9,mouth+25,cx-4,mouth+27,CONTACT);
        g.fill(cx+5,mouth+25,cx+10,mouth+27,CONTACT);
        g.fill(cx-14,mouth+29,cx+15,mouth+30,0x58738D86);

        if(full){
            float slide=arriving?ease(age/SEAT_MS):1f;
            drawCell(g,insertFromX+(cx-insertFromX)*slide,insertFromY+(SEAT_Y-insertFromY)*slide,1.04f-0.44f*slide,0,true);
            BunkerRepairScreen.meter(g,cx-15,mouth+34,30,2,charge/(float)EnergyCell.CAPACITY,BunkerRepairScreen.accent());
        }
        latch(g,cx,latch,guided?signal:METAL);
        g.fill(cx+16,mouth+5,cx+20,mouth+9,full&&latch>=0.95f?BunkerRepairScreen.accent():guided?signal:METAL);
        g.drawCenteredString(font,full?Integer.toString(charge):Integer.toString(bay+1),cx,mouth+36,full?TEXT:MUTED);

        if(arriving&&age>SEAT_MS){
            int alpha=Math.round(110*(1-(age-SEAT_MS)/(LATCH_MS-SEAT_MS)));
            g.fill(cx-9,mouth+25,cx+10,mouth+28,(alpha<<24)|(BunkerRepairScreen.accent()&0xFFFFFF));
        }
    }

    private static void rail(GuiGraphics g,int x,int lip,boolean guided){
        int top=EnergyInsertion.GATE_TOP, end=EnergyInsertion.BAY_TOP;
        g.fill(x,top,x+1,end,guided?(lip&0xFFFFFF)|0x9C000000:0x36587771);
        for(int y=top+7;y<end-3;y+=12)g.fill(x,y,x+2,y+2,lip);
        g.fill(x-2,top,x+3,top+1,lip);
    }

    private static void meterAt(GuiGraphics g,int x,int y,int signal){
        int clamped=Math.clamp(y,EnergyInsertion.GATE_TOP+3,EnergyInsertion.BAY_TOP-3);
        g.fill(x-2,clamped-3,x+1,clamped+4,(signal&0xFFFFFF)|0x7F000000);
        g.fill(x-4,clamped-1,x-1,clamped+2,signal);
    }

    private static void latch(GuiGraphics g,int cx,float amount,int signal){
        int left=cx-16+Math.round(7*amount),right=cx+12-Math.round(7*amount);
        g.pose().pushPose();
        g.pose().translate(0,0,225);
        for(int x:new int[]{left,right}){
            int lip=EnergyInsertion.BAY_TOP+11;
            g.fill(x,lip,x+4,lip+6,0x9A243834);
            g.fill(x,lip,x+4,lip+1,signal);
            g.fill(x,lip+1,x+1,lip+5,signal);
        }
        g.pose().popPose();
    }

    private void drawCell(GuiGraphics g,float cx,float cy,float scale,float angle,boolean floating){
        g.pose().pushPose();
        g.pose().translate(cx,cy,35);
        g.pose().scale(scale,scale,1);
        g.pose().mulPose(Axis.ZP.rotationDegrees(angle));
        if(floating){
            g.fill(-9,-25,10,26,0x7F071010);
        }
        g.blit(CELL,-12,-27,0,0,24,54,24,54);
        g.pose().popPose();
    }

    private static float ease(float value){
        value=Math.clamp(value,0f,1f);
        return value*value*(3-2*value);
    }

    private void sound(SoundEvent event,float pitch,float volume){
        var style=BunkerPanelScreen.style();
        if(style.contains("sound")&&!style.getBoolean("sound"))return;
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(event,pitch,volume));
    }

    @Override public boolean mouseClicked(double mx,double my,int button){
        if(super.mouseClicked(mx,my,button))return true;
        if(button!=0||waitingSince>0||my<top||mx<x+10||mx>=x+w-10)return false;
        int pocket=pocketAt(bx(mx),by(my));
        if(pocket<0)return false;
        int index=page*4+pocket;
        var inventory=view.getList("Inventory",10);
        if(index>=inventory.size())return false;
        slot=inventory.getCompound(index).getInt("Slot");
        dragX=bx(mx);
        dragY=by(my);
        dragBay=-1;
        enteredBay=-1;
        dragTilt=0f;
        sampleAt=0;
        sound(SoundEvents.LEVER_CLICK,0.95f,0.32f);
        send(0,dragX,dragY);
        setDragging(true);
        return true;
    }

    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        if(slot<0||button!=0)return super.mouseDragged(mx,my,button,dx,dy);
        int nextX=bx(mx),nextY=by(my);
        long now=Util.getMillis();
        dragTilt=Math.clamp((nextX-dragX)*1.25f,-18f,18f);
        int bay=bayAt(nextX);
        int previousBay=enteredBay;
        boolean wasTouching=previousBay>=0&&Math.abs(dragX-bayCenter(previousBay))>=EnergyInsertion.WALL;
        boolean crossing=(dragY<EnergyInsertion.GATE_TOP)!=(nextY<EnergyInsertion.GATE_TOP);
        if(crossing)send(1,dragX,dragY);
        if(nextY<EnergyInsertion.GATE_TOP)enteredBay=-1;
        else if(bay>=0&&dragY<EnergyInsertion.GATE_TOP&&nextY<=EnergyInsertion.GATE_TOP+16){
            int entryX=dragX+(nextX-dragX)*(EnergyInsertion.GATE_TOP-dragY)/(nextY-dragY);
            if(Math.abs(entryX-bayCenter(bay))<=EnergyInsertion.MOUTH)enteredBay=bay;
        }
        if(enteredBay>=0&&Math.abs(nextX-bayCenter(enteredBay))>EnergyInsertion.LANE)enteredBay=-1;
        if(nextY>=EnergyInsertion.GATE_TOP&&bay>=0&&enteredBay==bay){
            boolean aligned=Math.abs(nextX-bayCenter(bay))<EnergyInsertion.WALL;
            if(aligned&&dragBay!=bay)sound(SoundEvents.COMPARATOR_CLICK,1.3f,0.24f);
            if(!aligned&&now-lastScrape>=220){
                lastScrape=now;
                sound(SoundEvents.CHAIN_HIT,0.8f,0.24f);
            }
            dragBay=aligned?bay:-1;
        } else dragBay=-1;
        dragX=nextX;
        dragY=nextY;
        movedAt=now;
        boolean touching=enteredBay>=0&&Math.abs(dragX-bayCenter(enteredBay))>=EnergyInsertion.WALL;
        if(crossing||enteredBay!=previousBay||touching!=wasTouching||now-sampleAt>=40){
            sampleAt=now;
            send(1,dragX,dragY);
        }
        return true;
    }

    @Override public boolean mouseReleased(double mx,double my,int button){
        if(slot<0||button!=0)return super.mouseReleased(mx,my,button);
        releaseX=bx(mx);
        releaseY=my<top||my>top+EnergyInsertion.HEIGHT*scaleY||mx<x+10||mx>=x+w-10?0:by(my);
        waitingSince=Util.getMillis();
        send(2,releaseX,releaseY);
        slot=-1;
        setDragging(false);
        return true;
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        if(vertical!=0){change(vertical<0?1:-1);return true;}
        return super.mouseScrolled(x,y,horizontal,vertical);
    }
    @Override public void onClose(){send(3,0,0);super.onClose();}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){}
    @Override public boolean isPauseScreen(){return false;}
}
