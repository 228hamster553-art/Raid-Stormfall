package dev.raidstormfall;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid=RaidStormfall.ID,bus=EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class RecyclerScreen extends AbstractContainerScreen<Recycler.Menu> {
    private int holding=Recycler.STOP;
    private int repeat;
    private static final int ACCENT=0xFF79C6BA;
    RecyclerScreen(Recycler.Menu menu,Inventory inv,Component title){
        super(menu,inv,title); imageWidth=192;imageHeight=215;
    }
    @SubscribeEvent public static void register(RegisterMenuScreensEvent event){event.register(Recycler.MENU.get(),RecyclerScreen::new);}
    private void send(int id){if(minecraft.gameMode!=null)minecraft.gameMode.handleInventoryButtonClick(menu.containerId,id);}
    @Override protected void containerTick(){
        super.containerTick();
        if(active() && GLFW.glfwGetMouseButton(minecraft.getWindow().getWindow(),GLFW.GLFW_MOUSE_BUTTON_LEFT)!=GLFW.GLFW_PRESS) stop();
        if(active()&&++repeat>=4){repeat=0;send(holding);}
    }
    private boolean active(){return holding!=Recycler.STOP;}
    private void stop(){if(active()){holding=Recycler.STOP;send(Recycler.STOP);}}
    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==0&&x>=leftPos+12&&x<leftPos+180&&y>=topPos+102&&y<topPos+120){
            if(x>=leftPos+93&&x<leftPos+99)return false;
            holding=x<leftPos+96?Recycler.GRID:Recycler.MANUAL;
            repeat=0;
            send(holding);
            return true;
        }
        return super.mouseClicked(x,y,button);
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==0&&active()){stop();return true;}
        return super.mouseReleased(x,y,button);
    }
    @Override public void removed(){stop();super.removed();}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float p){FieldUi.shade(g,width,height);renderBg(g,p,x,y);}
    @Override protected void renderBg(GuiGraphics g,float p,int x,int y){
        FieldUi.terminalPanel(g,leftPos,topPos,imageWidth,imageHeight);
        for(var slot:menu.slots)FieldUi.slot(g,leftPos+slot.x,topPos+slot.y);
        recycleButton(g,12,Recycler.GRID,"economy.recycle_grid",Recycler.yield(menu.contents));
        recycleButton(g,99,Recycler.MANUAL,"economy.recycle_manual",Recycler.yield(menu.contents,true));
    }
    private void recycleButton(GuiGraphics g,int left,int mode,String key,int value) {
        int x=leftPos+left,y=topPos+102;
        g.fill(x,y,x+81,y+18,holding==mode?0xFF2C493E:0xFF16282A);
        g.renderOutline(x,y,81,18,ACCENT);
        int pixels=79*menu.progress.get()/Recycler.DURATION;
        if(holding==mode)g.fill(x+1,y+15,x+1+pixels,y+17,ACCENT);
        g.drawCenteredString(font,UiText.text(key),x+40,y+4,value>0?0xFFE1EDE5:0xFF8A9B97);
    }

    @Override protected void renderLabels(GuiGraphics g,int x,int y){
        g.drawString(font,title,12,8,ACCENT,false);
        g.drawString(font,UiText.text("economy.recycler_modes",Recycler.yield(menu.contents),Recycler.yield(menu.contents,true),Recycler.chargeCost(menu.contents)),12,89,0xFFE1EDE5,false);
        if(menu.powered.get()!=1)g.drawString(font,UiText.text(menu.powered.get()==0?
                "economy.recycler_power":"economy.recycler_charge"),12,121,0xFFFFB390,false);
    }
    @Override public void render(GuiGraphics g,int x,int y,float p){
        super.render(g,x,y,p);
        renderTooltip(g,x,y);
        if(y>=topPos+102&&y<topPos+120){
            if(x>=leftPos+12&&x<leftPos+93)
                g.renderTooltip(font,UiText.component("economy.recycler_grid_tip"),x,y);
            if(x>=leftPos+99&&x<leftPos+180)
                g.renderTooltip(font,UiText.component("economy.recycler_manual_tip"),x,y);
        }
    }
}
