package dev.raidfrontier;

import com.mojang.blaze3d.pipeline.TextureTarget;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11;

final class VbotStandby {
    private static final int CAPACITY=6;
    private static final Map<BlockPos,Display> SCREENS=new HashMap<>();
    private static final Set<net.minecraft.world.level.block.entity.BlockEntity> VISIBLE=new HashSet<>();
    private static Object world;
    private static int sequence;

    private static final class Display {
        final TextureTarget target=new TextureTarget(Vant.Machine.FRAME_W,Vant.Machine.FRAME_H,false,Minecraft.ON_OSX);
        final ResourceLocation texture=ResourceLocation.fromNamespaceAndPath(RaidFrontier.ID,"standby_vbot/"+sequence++);
        CompoundTag last;
        long lastDraw;

        Display(Minecraft client){
            target.setFilterMode(GL11.GL_LINEAR);
            client.getTextureManager().register(texture,new AbstractTexture(){
                @Override public int getId(){return target.getColorTextureId();}
                @Override public void releaseId(){}
                @Override public void load(ResourceManager resources){}
            });
        }

        void close(Minecraft client){
            client.getTextureManager().release(texture);
            target.destroyBuffers();
        }
    }

    private VbotStandby(){}

    static VbotMonitorCapture.Surface lookUp(net.minecraft.world.level.block.entity.BlockEntity machine){
        var client=Minecraft.getInstance();
        if(client.level!=world){clear();world=client.level;}
        var camera=client.gameRenderer.getMainCamera();
        if(!machine.getBlockPos().closerToCenterThan(camera.getPosition(),20))return null;
        VISIBLE.add(machine);
        var display=SCREENS.get(machine.getBlockPos());
        return display==null||display.last==null?null:new VbotMonitorCapture.Surface(display.texture,0,1,1,0);
    }

    static void render(GuiGraphics graphics){
        var client=Minecraft.getInstance();
        var candidates=new ArrayList<>(VISIBLE);
        VISIBLE.clear();
        // The interactive monitor uses the same workspace later in this frame.
        if(client.screen instanceof VantScreen screen&&screen.worldTerminalPos()!=null)return;
        var camera=client.gameRenderer.getMainCamera().getPosition();
        candidates.sort(Comparator.comparingDouble(machine->machine.getBlockPos().distToCenterSqr(camera)));
        if(candidates.size()>CAPACITY)candidates.subList(CAPACITY,candidates.size()).clear();
        SCREENS.entrySet().removeIf(entry->{
            if(candidates.stream().anyMatch(machine->machine.getBlockPos().equals(entry.getKey())))return false;
            entry.getValue().close(client);
            return true;
        });
        long now=Util.getMillis();
        for(var machine:candidates){
            var target=SCREENS.get(machine.getBlockPos());
            var state=((VantMonitor)machine).standby();
            if(target!=null&&state.equals(target.last)&&now-target.lastDraw<150)continue;
            if(target==null){
                graphics.flush();
                target=new Display(client);
                SCREENS.put(machine.getBlockPos(),target);
            }
            VantScreen.renderPassiveDesktop(client,graphics,state,target.target);
            target.last=state;
            target.lastDraw=now;
        }
    }

    static void clear(){
        var client=Minecraft.getInstance();
        for(var display:SCREENS.values())display.close(client);
        SCREENS.clear();
        VISIBLE.clear();
        world=null;
    }
}
