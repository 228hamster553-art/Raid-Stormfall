package dev.raidstormfall;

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
    private static final int DRAW_BUDGET=3;
    private static final Map<BlockPos,Display> SCREENS=new HashMap<>();
    private static final Set<net.minecraft.world.level.block.entity.BlockEntity> VISIBLE=new HashSet<>();
    private static Object world;
    private static int sequence;

    private static final class Display {
        final TextureTarget target=new TextureTarget(768,512,false,Minecraft.ON_OSX);
        final ResourceLocation texture=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"standby_vbot/"+sequence++);
        CompoundTag last;
        long lastDraw,lastSeen;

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
        VISIBLE.add(machine);
        var display=SCREENS.get(machine.getBlockPos());
        if(display!=null)display.lastSeen=Util.getMillis();
        return display==null||display.last==null?null:new VbotMonitorCapture.Surface(display.texture,0,1,1,0);
    }

    static void render(GuiGraphics graphics){
        var client=Minecraft.getInstance();
        var candidates=new ArrayList<>(VISIBLE);
        VISIBLE.clear();
        var camera=client.gameRenderer.getMainCamera().getPosition();
        long now=Util.getMillis();
        SCREENS.entrySet().removeIf(entry->{
            if(now-entry.getValue().lastSeen<500)return false;
            entry.getValue().close(client);
            return true;
        });
        candidates.sort(Comparator.comparingLong((net.minecraft.world.level.block.entity.BlockEntity machine)->{
            var display=SCREENS.get(machine.getBlockPos());
            return display==null?Long.MIN_VALUE:display.lastDraw;
        }).thenComparingDouble(machine->machine.getBlockPos().distToCenterSqr(camera)));
        int drawn=0;
        for(var machine:candidates){
            var target=SCREENS.get(machine.getBlockPos());
            var state=((VantMonitor)machine).standby();
            if(target!=null&&state.equals(target.last)&&now-target.lastDraw<250)continue;
            if(drawn++>=DRAW_BUDGET)break;
            if(target==null){
                graphics.flush();
                target=new Display(client);
                SCREENS.put(machine.getBlockPos(),target);
            }
            VantScreen.renderPassiveDesktop(client,graphics,state,target.target);
            target.last=state;
            target.lastDraw=now;
            target.lastSeen=now;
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
