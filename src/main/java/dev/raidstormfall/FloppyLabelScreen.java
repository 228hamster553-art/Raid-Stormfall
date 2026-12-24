package dev.raidstormfall;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.Util;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import com.mojang.math.Axis;
import org.joml.Vector3f;

final class FloppyLabelScreen extends Screen {
    private static final long LOWER_MS=420, RETURN_MS=240;
    private static final Vector3f LABEL_LIGHT=new Vector3f(0,0,1);
    private final long token,openedAt=Util.getMillis();
    private final byte[] ink;
    private final ItemStack preview;
    private final CameraType originalCamera;
    private final HumanoidArm holdingArm;
    private final float startPitch,targetPitch;
    private int pixelX=-1,pixelY=-1,strokeButton=-1;
    private long closingAt=-1;
    private float closingFrom;

    private FloppyLabelScreen(FloppyItem.LabelOpen label,float pitch,CameraType originalCamera){
        super(UiText.component("floppy.label"));
        token=label.token();
        ink=label.ink().length==FloppyItem.INK_BYTES?label.ink().clone():new byte[FloppyItem.INK_BYTES];
        preview=FloppyItem.preview(label.color());
        startPitch=pitch;
        targetPitch=Math.max(pitch,61);
        this.originalCamera=originalCamera;
        holdingArm=label.arm();
    }

    static void open(FloppyItem.LabelOpen label){
        var client=Minecraft.getInstance();
        if(client.player==null)return;
        var previous=client.options.getCameraType();
        client.options.setCameraType(CameraType.FIRST_PERSON);
        client.setScreen(new FloppyLabelScreen(label,client.player.getXRot(),previous));
    }

    private static float smooth(long elapsed,long duration){
        return (float)Mth.smoothstep(Math.clamp(elapsed/(double)duration,0,1));
    }

    private float progress(){
        long now=Util.getMillis();
        if(closingAt>=0)return closingFrom*(1-smooth(now-closingAt,RETURN_MS));
        return smooth(now-openedAt,LOWER_MS);
    }

    static VbotVisuals.ViewPoint camera(Vec3 position,float yaw,float pitch){
        if(Minecraft.getInstance().screen instanceof FloppyLabelScreen label)
            return new VbotVisuals.ViewPoint(position,yaw,Mth.lerp(label.progress(),label.startPitch,label.targetPitch));
        return null;
    }

    private record Canvas(float centerX,float centerY,float modelScale,float handScale){
        float left(){return centerX-modelScale/8;}
        float top(){return centerY+modelScale/16;}
        float cell(){return modelScale/(4*FloppyItem.WIDTH);}
        boolean contains(double x,double y){
            return x>=left()&&y>=top()&&x<left()+FloppyItem.WIDTH*cell()&&y<top()+FloppyItem.HEIGHT*cell();
        }
    }

    private Canvas canvas(){
        float progress=progress();
        float scale=Math.min(width*.66f,height*.69f)*(16/6f);
        int side=holdingArm==HumanoidArm.LEFT?-1:1;
        return new Canvas(width*(.5f+side*.22f*(1-progress)),height*(.465f+.225f*(1-progress)),
                scale*(.62f+.38f*progress),scale);
    }

    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta){}
    @Override public void removed(){minecraft.options.setCameraType(originalCamera);}

    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        var canvas=canvas();
        drawHoldingHand(g,canvas);
        var pose=g.pose();
        pose.pushPose();
        pose.translate(canvas.centerX(),canvas.centerY(),160);
        pose.scale(canvas.modelScale(),-canvas.modelScale(),64);
        RenderSystem.setShaderLights(LABEL_LIGHT,LABEL_LIGHT);
        try{
            minecraft.getItemRenderer().renderStatic(preview,ItemDisplayContext.NONE,LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY,pose,g.bufferSource(),minecraft.level,0);
            g.flush();
        }finally{
            Lighting.setupFor3DItems();
            pose.popPose();
        }

        pose.pushPose();
        pose.translate(canvas.left(),canvas.top(),250);
        pose.scale(canvas.cell(),canvas.cell(),1);
        for(int row=0;row<FloppyItem.HEIGHT;row++){
            for(int col=0;col<FloppyItem.WIDTH;col++){
                if(FloppyItem.marked(ink,col,row))g.fill(col,row,col+1,row+1,0xFF17120F);
            }
        }
        pose.popPose();

        long elapsed=Util.getMillis()-openedAt;
        if(closingAt<0&&elapsed<4200){
            int alpha=(int)(255*(1-Mth.clamp((elapsed-3200)/1000f,0,1)));
            if(alpha>=25)g.drawCenteredString(font,UiText.component("floppy.inspect_hint"),width/2,height-15,
                    (alpha<<24)|0xF5E9CE);
        }
    }

    private void drawHoldingHand(GuiGraphics g,Canvas canvas){
        var player=minecraft.player;
        if(player==null||!(minecraft.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer))return;
        boolean left=holdingArm==HumanoidArm.LEFT;
        drawGrip(g,canvas,renderer.getModel(),player.getSkin().texture(),left,
                player.isModelPartShown(left?PlayerModelPart.LEFT_SLEEVE:PlayerModelPart.RIGHT_SLEEVE));
    }

    private static void drawGrip(GuiGraphics g,Canvas canvas,PlayerModel<?> model,ResourceLocation skin,boolean left,boolean sleeve){
        int side=left?-1:1;
        float scale=canvas.modelScale();
        float handScale=canvas.handScale()*.39f;
        float gripX=canvas.centerX()+side*.165f*scale;
        float gripY=canvas.centerY()+.169f*scale;
        var pose=g.pose();
        pose.pushPose();
        pose.translate(gripX,gripY,128);
        pose.scale(handScale,handScale,72);
        pose.mulPose(Axis.ZP.rotationDegrees(side*148));
        pose.mulPose(Axis.XP.rotationDegrees(19));
        pose.mulPose(Axis.YP.rotationDegrees(side*28));
        // Align the end of the player model's hand with the lower corner of the shell.
        pose.translate(side/16f,-10/16f,0);
        var buffers=g.bufferSource();
        RenderSystem.setShaderLights(LABEL_LIGHT,LABEL_LIGHT);
        try{
            VbotVisuals.drawLimb(left?model.leftArm:model.rightArm,pose,
                    buffers.getBuffer(RenderType.entitySolid(skin)),LightTexture.FULL_BRIGHT);
            if(sleeve){
                VbotVisuals.drawLimb(left?model.leftSleeve:model.rightSleeve,pose,
                        buffers.getBuffer(RenderType.entityCutoutNoCull(skin)),LightTexture.FULL_BRIGHT);
            }
            g.flush();
        }finally{
            Lighting.setupFor3DItems();
            pose.popPose();
        }
    }

    @Override public void onClose(){
        if(closingAt>=0)return;
        closingFrom=progress();
        closingAt=Util.getMillis();
        strokeButton=-1;
        PacketDistributor.sendToServer(new FloppyItem.LabelSave(token,ink.clone()));
    }

    @Override public void tick(){
        if(closingAt>=0&&Util.getMillis()-closingAt>=RETURN_MS)super.onClose();
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER){onClose();return true;}
        return super.keyPressed(key,scan,modifiers);
    }

    @Override public boolean mouseClicked(double mx,double my,int button){
        var canvas=canvas();
        if(closingAt>=0||progress()<.95f||!canvas.contains(mx,my)||(button!=0&&button!=1))return false;
        strokeButton=button;
        pixelX=pixelY=-1;
        mark(canvas,mx,my,button==0);
        return true;
    }

    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        if(button!=strokeButton)return false;
        var canvas=canvas();
        if(!canvas.contains(mx,my)){pixelX=pixelY=-1;return false;}
        mark(canvas,mx,my,button==0);
        return true;
    }

    @Override public boolean mouseReleased(double mx,double my,int button){
        pixelX=pixelY=-1;
        strokeButton=-1;
        return true;
    }

    private void mark(Canvas canvas,double mx,double my,boolean draw){
        int endX=Math.clamp((int)((mx-canvas.left())/canvas.cell()),0,FloppyItem.WIDTH-1);
        int endY=Math.clamp((int)((my-canvas.top())/canvas.cell()),0,FloppyItem.HEIGHT-1);
        int col=pixelX<0?endX:pixelX,row=pixelY<0?endY:pixelY;
        int dx=Math.abs(endX-col),dy=-Math.abs(endY-row),stepX=Integer.signum(endX-col),stepY=Integer.signum(endY-row);
        int error=dx+dy;
        while(true){
            int index=row*FloppyItem.WIDTH+col,mask=1<<(index&7);
            if(draw)ink[index>>>3]|=(byte)mask;
            else ink[index>>>3]&=(byte)~mask;
            if(col==endX&&row==endY)break;
            int twice=2*error;
            if(twice>=dy){error+=dy;col+=stepX;}
            if(twice<=dx){error+=dx;row+=stepY;}
        }
        pixelX=endX;
        pixelY=endY;
    }
}
