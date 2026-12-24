package dev.raidstormfall;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.IIOImage;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

public final class VbotMonitorCapture {
    private static TextureTarget sample,workspace;
    private static final int WIDTH=Vant.Machine.FRAME_W, HEIGHT=Vant.Machine.FRAME_H;
    private static final ResourceLocation LOCAL=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"live_vbot");
    private static boolean registered,drawing;
    public static double scissorScale(boolean horizontal){
        if(!drawing||workspace==null)return 1;
        var main=Minecraft.getInstance().getMainRenderTarget();
        return horizontal?workspace.viewWidth/(double)main.viewWidth:workspace.viewHeight/(double)main.viewHeight;
    }
    private static Surface visible;
    record Surface(ResourceLocation id,float u0,float v0,float u1,float v1){}

    static void bindWorkspace(Minecraft client){
        var main=client.getMainRenderTarget();
        double quality=Math.max(1,Math.min(1.40,Math.min(2880d/main.width,1800d/main.height)));
        int w=(int)Math.round(main.width*quality),h=(int)Math.round(main.height*quality);
        if(workspace==null||workspace.width!=w||workspace.height!=h){
            if(workspace!=null)workspace.destroyBuffers();
            workspace=new TextureTarget(w,h,true,Minecraft.ON_OSX);
            workspace.setClearColor(0,0,0,1);
            workspace.setFilterMode(GL11.GL_LINEAR);
        }
        if(!registered){
            client.getTextureManager().register(LOCAL,new AbstractTexture(){
                @Override public int getId(){return workspace.getColorTextureId();}
                @Override public void releaseId(){}
                @Override public void load(ResourceManager resources){}
            });
            registered=true;
        }
        workspace.clear(Minecraft.ON_OSX);
        workspace.bindWrite(true);
        drawing=true;
    }

    static void setBounds(int guiW,int guiH,float left,float top,float right,float bottom){
        visible=new Surface(LOCAL,left/guiW,1-top/guiH,right/guiW,1-bottom/guiH);
    }

    static Surface local(net.minecraft.world.level.block.entity.BlockEntity machine){
        if(visible!=null&&Minecraft.getInstance().screen instanceof VantScreen screen
                &&machine.getBlockPos().equals(screen.worldTerminalPos()))return visible;
        return null;
    }

    static byte[] capture(Minecraft client,int guiW,int guiH,float left,float top,float right,float bottom,int mouseX,int mouseY){
        if(workspace==null)return new byte[0];
        int x0=Math.clamp(Math.round(left*workspace.viewWidth/guiW),0,workspace.viewWidth);
        int x1=Math.clamp(Math.round(right*workspace.viewWidth/guiW),0,workspace.viewWidth);
        int y0=Math.clamp(workspace.viewHeight-Math.round(bottom*workspace.viewHeight/guiH),0,workspace.viewHeight);
        int y1=Math.clamp(workspace.viewHeight-Math.round(top*workspace.viewHeight/guiH),0,workspace.viewHeight);
        if(x1<=x0||y1<=y0)return new byte[0];
        if(sample==null)sample=new TextureTarget(WIDTH,HEIGHT,false,Minecraft.ON_OSX);
        int cursorX=(int)((mouseX-left)*WIDTH/(right-left)),cursorY=(int)((mouseY-top)*HEIGHT/(bottom-top));
        boolean pointer=mouseX>=left&&mouseX<right&&mouseY>=top&&mouseY<bottom;
        var image=new BufferedImage(WIDTH,HEIGHT,BufferedImage.TYPE_INT_RGB);
        try(var pixels=new NativeImage(WIDTH,HEIGHT,false)){
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,workspace.frameBufferId);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,sample.frameBufferId);
            GlStateManager._glBlitFrameBuffer(x0,y0,x1,y1,0,0,WIDTH,HEIGHT,GL11.GL_COLOR_BUFFER_BIT,GL11.GL_LINEAR);
            GlStateManager._bindTexture(sample.getColorTextureId());
            pixels.downloadTexture(0,true);
            for(int y=0;y<HEIGHT;y++)for(int x=0;x<WIDTH;x++){
                int color=pixels.getPixelRGBA(x,HEIGHT-y-1);
                int rgb=(color&255)<<16|(color&0xff00)|((color>>>16)&255);
                image.setRGB(x,y,rgb);
            }
        }finally{client.getMainRenderTarget().bindWrite(true);}
        if(pointer)VbotCursor.draw(image,cursorX,cursorY);
        return compress(image);
    }

    static void copyWorkspaceTo(TextureTarget target,int guiW,int guiH,float left,float top,float right,float bottom){
        int x0=Math.clamp(Math.round(left*workspace.viewWidth/guiW),0,workspace.viewWidth);
        int x1=Math.clamp(Math.round(right*workspace.viewWidth/guiW),0,workspace.viewWidth);
        int y0=Math.clamp(workspace.viewHeight-Math.round(bottom*workspace.viewHeight/guiH),0,workspace.viewHeight);
        int y1=Math.clamp(workspace.viewHeight-Math.round(top*workspace.viewHeight/guiH),0,workspace.viewHeight);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,workspace.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,target.frameBufferId);
        GlStateManager._glBlitFrameBuffer(x0,y0,x1,y1,0,0,target.viewWidth,target.viewHeight,GL11.GL_COLOR_BUFFER_BIT,GL11.GL_LINEAR);
    }

    private static byte[] compress(BufferedImage image){
        var writer=ImageIO.getImageWritersByFormatName("jpeg").next();
        try{
            for(float quality:new float[]{.90f,.77f,.60f}){
                var data=new ByteArrayOutputStream();
                try(var output=new MemoryCacheImageOutputStream(data)){
                    writer.setOutput(output);
                    var parameters=writer.getDefaultWriteParam();
                    parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    parameters.setCompressionQuality(quality);
                    writer.write(null,new IIOImage(image,null,null),parameters);
                }
                byte[] encoded=data.toByteArray();
                if(VbotMonitorFrame.valid(encoded))return encoded;
            }
        }catch(IOException ignored){}
        finally{writer.dispose();}
        return new byte[0];
    }

    static void endWorkspace(){drawing=false;}

    static void clearLocal(){visible=null;}

    static void close(){
        clearLocal();
        if(sample!=null){sample.destroyBuffers();sample=null;}
        if(registered){Minecraft.getInstance().getTextureManager().release(LOCAL);registered=false;}
        if(workspace!=null){workspace.destroyBuffers();workspace=null;}
    }
}
