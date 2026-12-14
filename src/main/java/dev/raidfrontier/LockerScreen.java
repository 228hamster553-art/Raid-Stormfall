package dev.raidfrontier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.event.ScreenEvent;

public final class LockerScreen extends AbstractContainerScreen<DeathLocker.Menu> {
    private boolean selecting, consumeSelectionRelease;
    private static long flags;
    private static CraftQueue.Status craft;
    private static net.minecraft.client.multiplayer.ClientPacketListener connection;

    LockerScreen(DeathLocker.Menu menu,Inventory inv,Component title) {
        super(menu,inv,title);
        imageWidth=264;
        imageHeight=204;
    }
    static void selection(long mask){refresh();flags=mask;}
    static void craftStatus(CraftQueue.Status status){refresh();craft=status;}
    private static void refresh() {
        var current=Minecraft.getInstance().getConnection();
        if(connection!=current){connection=current;flags=0;craft=null;}
    }

    @EventBusSubscriber(modid=RaidFrontier.ID,bus=EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void register(RegisterMenuScreensEvent event){event.register(DeathLocker.MENU.get(),LockerScreen::new);}
    }
    @Override protected void init(){
        super.init();
        addRenderableWidget(new FieldButton(leftPos+12,topPos+60,144,16,UiText.text("locker.select"),0xFF66B8FF,false,()->{selecting=true;button(0);}));
        addRenderableWidget(new FieldButton(leftPos+161,topPos+60,91,16,UiText.text("locker.clear"),0xFF66B8FF,false,()->{selecting=false;button(1);}));
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        if(selecting&&button==0){
            for(int i=1;i<menu.slots.size();i++){
                var slot=menu.getSlot(i);
                int sx=leftPos+slot.x,sy=topPos+slot.y;
                if(x>=sx-1&&x<sx+17&&y>=sy-1&&y<sy+17){
                    selecting=false;
                    consumeSelectionRelease=true;
                    button(2+slot.getContainerSlot());
                    return true;
                }
            }
        }
        return super.mouseClicked(x,y,button);
    }

    @Override public boolean mouseReleased(double x,double y,int button) {
        if(button==0&&consumeSelectionRelease){
            consumeSelectionRelease=false;
            return true;
        }
        return super.mouseReleased(x,y,button);
    }

    private void button(int id){if(minecraft.gameMode!=null)minecraft.gameMode.handleInventoryButtonClick(menu.containerId,id);}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float p){FieldUi.shade(g,width,height);renderBg(g,p,x,y);}
    @Override protected void renderBg(GuiGraphics g,float p,int x,int y){
        FieldUi.terminalPanel(g,leftPos,topPos,imageWidth,imageHeight);
        for(var slot:menu.slots) FieldUi.slot(g,leftPos+slot.x,topPos+slot.y);
    }
    @Override protected void renderLabels(GuiGraphics g,int x,int y){
        g.drawString(font,title,12,10,0xFFBDE6DA,false);
        g.drawString(font,UiText.text(selecting?"locker.choose":"locker.hint"),12,24,0xFFBDE6DA,false);
        g.drawString(font,UiText.text("locker.equipment"),12,181,0xFFBDE6DA,false);
    }
    @Override public void render(GuiGraphics g,int x,int y,float p){
        super.render(g,x,y,p);
        for(int i=1;i<menu.slots.size();i++){
            var slot=menu.getSlot(i);
            if(slot.getContainerSlot()==menu.selected.get()||marked(slot.getContainerSlot()))box(g,leftPos+slot.x,topPos+slot.y);
        }
        renderTooltip(g,x,y);
    }
    private static boolean marked(int index){return index>=0&&index<41&&(flags&(1L<<index))!=0;}
    private static void box(GuiGraphics g,int x,int y){
        g.fill(x,y,x+16,y+16,0x382C87FF);
        g.renderOutline(x-1,y-1,18,18,0xFF65BAFF);
    }

    @EventBusSubscriber(modid=RaidFrontier.ID,value=Dist.CLIENT)
    public static final class Hud {
        @SubscribeEvent public static void screen(ScreenEvent.Render.Post event) {
            refresh();
            var screen=event.getScreen();
            var g=event.getGuiGraphics();
            if(screen instanceof AbstractContainerScreen<?> inv && !(screen instanceof LockerScreen)) {
                var player=Minecraft.getInstance().player;
                if(player==null)return;
                g.pose().pushPose();
                g.pose().translate(0,0,350);
                for(var slot:inv.getMenu().slots) {
                    if(!slot.isActive()||slot.container!=player.getInventory())continue;
                    int index=slot.getContainerSlot();
                    if(inv instanceof CreativeModeInventoryScreen creative && creative.isInventoryOpen()
                            && slot.index>=0 && slot.index<player.inventoryMenu.slots.size())
                        index=player.inventoryMenu.getSlot(slot.index).getContainerSlot();
                    if(marked(index))box(g,inv.getGuiLeft()+slot.x,inv.getGuiTop()+slot.y);
                }
                g.pose().popPose();
            }
        }
        @SubscribeEvent public static void hud(RenderGuiLayerEvent.Post event) {
            if(!event.getName().equals(VanillaGuiLayers.HOTBAR))return;
            refresh();
            var mc=Minecraft.getInstance();
            if(mc.player==null||mc.options.hideGui||mc.player.isSpectator())return;
            GuiGraphics g=event.getGuiGraphics();
            int middle=g.guiWidth()/2;
            for(int i=0;i<9;i++) if(marked(i))box(g,middle-88+i*20,g.guiHeight()-19);
            if(marked(40)&&!mc.player.getOffhandItem().isEmpty()){
                boolean right=mc.player.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT;
                box(g,middle+(right?98:-114),g.guiHeight()-19);
            }

        }
    }

    static Component craftNotice(){
        refresh();
        return craft==null||craft.jobs()==0?Component.empty()
                : UiText.component(craft.paused()?"craft.paused":"craft.queue",craft.jobs(),(craft.remaining()+19)/20);
    }
}
