package dev.raidstormfall;

import com.mojang.blaze3d.pipeline.RenderTarget;
import java.io.IOException;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
public final class MedicalClient {
    private static LocalPlayer player;
    private static int clock,lastRescue=-1,left,effort,helperTick,illTick;
    private static boolean helper;
    private static int[] nearby={};
    private static net.minecraft.nbt.CompoundTag illnesses=new net.minecraft.nbt.CompoundTag();
    private static net.minecraft.nbt.CompoundTag guide=new net.minecraft.nbt.CompoundTag();
    private static int impactFlash;
    private static PostChain blur;
    private static RenderTarget blurTarget;
    private static int blurW,blurH;
    private static boolean shaderFailed;

    private static Minecraft client(){return Minecraft.getInstance();}
    private static void context(){
        var current=client().player;
        if(player==current)return;
        player=current;
        Knockout.clientPlayer=current;
        clock=0;left=effort=helperTick=illTick=impactFlash=0;
        lastRescue=-1;helper=false;nearby=new int[0];
        illnesses=new net.minecraft.nbt.CompoundTag();guide=new net.minecraft.nbt.CompoundTag();
        Knockout.clientDown=false;
    }

    static void down(Knockout.View view){
        context();
        var data=view.data();
        if(data.contains("Nearby")){nearby=data.getIntArray("Nearby");return;}
        left=data.getInt("Left");
        effort=data.getInt("Effort");
        helper=data.getBoolean("Helper");
        helperTick=clock;
        Knockout.clientDown=left>0;
    }
    static void ill(ToxinIllness.View view){context();illnesses=view.data();illTick=clock;}
    static void guide(VeinGuide.Reading view){context();guide=view.data();}
    static void flash(){
        context();
        if((illnesses.getInt("Mask")&ToxinIllness.Effect.EYES.bit())!=0)impactFlash=clock+220;
    }

    private static int lookedAt(){
        var hit=client().hitResult;
        if(hit instanceof EntityHitResult entity&&Arrays.stream(nearby).anyMatch(id->id==entity.getEntity().getId()))
            return entity.getEntity().getId();
        return -1;
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        context();
        if(player==null||client().getConnection()==null)return;
        clock++;
        int target=!Knockout.clientDown&&client().screen==null&&client().options.keyUse.isDown()&&!client().options.keyShift.isDown()?lookedAt():-1;
        if(target>=0&&(target!=lastRescue||clock%4==0))PacketDistributor.sendToServer(new Knockout.Hold(target));
        if(target<0&&lastRescue>=0)PacketDistributor.sendToServer(new Knockout.Hold(-1));
        lastRescue=target;
    }

    @SubscribeEvent public static void input(InputEvent.InteractionKeyMappingTriggered event){
        if(player==null)return;
        if(Knockout.clientDown&&(event.isAttack()||event.isUseItem())||event.isUseItem()&&lookedAt()>=0&&!client().options.keyShift.isDown()){
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent public static void movement(MovementInputUpdateEvent event){
        if(event.getEntity()==player&&Knockout.clientDown){
            event.getInput().jumping=false;
            player.setSprinting(false);
        }
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event){
        if(player==null||!player.isAlive())return;
        GuiGraphics g=event.getGuiGraphics();
        var font=client().font;
        int gw=g.guiWidth(),gh=g.guiHeight();
        int dark=illnesses.getInt("Dark");
        int flash=Math.max(remaining("Flash"),impactFlash-clock);
        if(dark>0)g.fill(0,0,gw,gh,dark<<24);
        if(flash>0){
            int alpha=Math.min(241,flash*3);
            g.fill(0,0,gw,gh,alpha<<24|0xFFF9E6);
        }
        if(client().options.hideGui)return;
        if(guide.getBoolean("Active")){
            int x=gw/2,y=15;
            var direction=OreScanner.direction(guide.getInt("Direction"));
            int turn=guide.getInt("Turn");
            String arrow=turn<-15?"◀":turn>15?"▶":"▲";
            var title=guide.getBoolean("AtVein")?UiText.component("vein_guide.near"):
                    UiText.component("vein_guide.title",arrow,direction,guide.getInt("Distance"));
            var elevation=OreScanner.elevation(guide.getInt("Vertical"));
            int width=Math.max(font.width(title),font.width(elevation))+24;
            g.fill(x-width/2,y-5,x+width/2,y+26,0xCC142421);
            g.drawCenteredString(font,title,x,y,0xFF91D6BE);
            g.drawCenteredString(font,elevation,x,y+12,0xFFE1EDE5);
        }
        boolean helping=helper&&effort>0&&clock-helperTick<=8;
        if(left>0||helping||lookedAt()>=0){
            String key=left>0?(effort>0?"knock.being_lifted":"knock.countdown"):helping?"knock.lifting":"knock.hold";
            var line=UiText.component(key,left>0&&effort==0?Math.ceilDiv(left,20):Math.ceilDiv(Math.max(0,Knockout.REVIVE-effort),20));
            int x=9,y=46,span=Math.max(128,font.width(line)+14);
            g.fill(x,y-5,x+span,y+11,0xCC211F20);
            if(left==0&&!helping)g.drawString(font,UiText.component("knock.loot_hint"),x+7,y+16,0xFFFFCF9D,false);
            g.drawString(font,line,x+7,y,left>0&&effort==0?0xFFFFB894:0xFFABDBCE,false);
            if(effort>0&&(left>0||helping)){
                g.fill(x,y+11,x+span,y+14,0xFF364747);
                g.fill(x,y+11,x+span*effort/Knockout.REVIVE,y+14,0xFF81CBB9);
            }
        }
        int warning=remaining("NumbDelay");
        if(warning>0&&remaining("Numb")>0){
            g.fillGradient(0,gh-25,gw,gh,0x0027997A,0x7044A784);
        }
    }

    private static int remaining(String key){return Math.max(0,illnesses.getInt(key)-(clock-illTick));}

    public static double mouseInterference(double phase){
        if(player==null||remaining("Numb")==0||remaining("NumbDelay")>0)return 0;
        double t=System.nanoTime()*1e-9;
        double strength=illnesses.getInt("Intensity")*8.6;
        return strength*(Math.sin(t*33+phase)+.42*Math.sin(t*53-phase));
    }

    @SubscribeEvent(priority=EventPriority.LOWEST) public static void blur(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
        if(player==null||remaining("Haze")==0||remaining("HazeDelay")>0||shaderFailed){clearBlur();return;}
        Minecraft mc=client();
        RenderTarget target=mc.getMainRenderTarget();
        if(blur!=null&&blurTarget!=target)clearBlur();
        if(blur==null){
            try{
                blur=new PostChain(mc.getTextureManager(),mc.getResourceManager(),target,
                        ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"shaders/post/toxic_haze.json"));
                blurTarget=target;
            }catch(IOException|com.google.gson.JsonSyntaxException e){
                shaderFailed=true;
                RaidStormfall.LOGGER.warn("Could not load toxic haze blur",e);
                return;
            }
        }
        if(blurW!=target.width||blurH!=target.height){blurW=target.width;blurH=target.height;blur.resize(blurW,blurH);}
        float radius=3.5f+Math.min(10f,remaining("Haze")*.1f);
        blur.setUniform("Radius",radius);
        try{blur.process(event.getPartialTick().getGameTimeDeltaPartialTick(true));}
        finally{target.bindWrite(false);}
    }

    private static void clearBlur(){
        if(blur!=null){blur.close();blur=null;blurTarget=null;blurW=blurH=0;}
    }
    private MedicalClient(){}
}
