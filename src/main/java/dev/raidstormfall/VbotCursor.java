package dev.raidstormfall;

import com.mojang.blaze3d.platform.Window;
import java.awt.image.BufferedImage;
import net.minecraft.client.gui.GuiGraphics;
import org.lwjgl.glfw.GLFW;

final class VbotCursor {
    private static final String[] ARROW={
            "##...........",
            "#o#..........",
            "#oo#.........",
            "#ooo#........",
            "#oooo#.......",
            "#ooooo#......",
            "#oooooo#.....",
            "#ooooooo#....",
            "#oooooooo#...",
            "#ooooooooo#..",
            "#oooooooooo#.",
            "#oooooo######",
            "#ooo#oo#.....",
            "#oo##ooo#....",
            "#o#..#oo#....",
            "##...#ooo#...",
            ".....#ooo#...",
            "......####..."
    };
    private static final int OUTLINE=0xffffbf63, INTERIOR=0xff22130c;
    private long hiddenWindow;

    void setVisibleOnMonitor(long window,boolean visible){
        if(!visible){restore();return;}
        if(hiddenWindow==window)return;
        restore();
        if(GLFW.glfwGetInputMode(window,GLFW.GLFW_CURSOR)==GLFW.GLFW_CURSOR_NORMAL){
            GLFW.glfwSetInputMode(window,GLFW.GLFW_CURSOR,GLFW.GLFW_CURSOR_HIDDEN);
            hiddenWindow=window;
        }
    }

    void restore(){
        if(hiddenWindow==0)return;
        if(GLFW.glfwGetInputMode(hiddenWindow,GLFW.GLFW_CURSOR)==GLFW.GLFW_CURSOR_HIDDEN)
            GLFW.glfwSetInputMode(hiddenWindow,GLFW.GLFW_CURSOR,GLFW.GLFW_CURSOR_NORMAL);
        hiddenWindow=0;
    }

    void draw(GuiGraphics g,int x,int y,Window window){
        if(hiddenWindow==0)return;
        float pixel=(float)((.75*Math.clamp(window.getWidth()/950d,1.20,2.40))/window.getGuiScale());
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().scale(pixel,pixel,1);
        for(int row=0;row<ARROW.length;row++)for(int col=0;col<ARROW[row].length();col++){
            char point=ARROW[row].charAt(col);
            if(point!='.')g.fill(col,row,col+1,row+1,point=='#'?OUTLINE:INTERIOR);
        }
        g.pose().popPose();
    }

    static void draw(BufferedImage image,int x,int y){
        int height=Math.ceilDiv(ARROW.length*3,4);
        int width=Math.ceilDiv(ARROW[0].length()*3,4);
        for(int row=0;row<height&&y+row<image.getHeight();row++)
            for(int col=0;col<width&&x+col<image.getWidth();col++){
                char point=ARROW[row*4/3].charAt(col*4/3);
                if(point!='.')image.setRGB(x+col,y+row,point=='#'?OUTLINE:INTERIOR);
            }
    }
}
