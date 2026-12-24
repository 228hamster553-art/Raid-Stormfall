package dev.raidstormfall;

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
    private static final int GOLD=0xFFFFBE74, INK=0xFFF7D6AB, MUTED=0xFFD49D65;
    private static final int EDGE=0xFF935F30, HEADER=0xFF2C1B10, SELECTED=0xFFFFB754;
    private boolean consumeSelectionRelease;
    private static long flags;
    private static CraftQueue.Status craft;
    private static net.minecraft.client.multiplayer.ClientPacketListener connection;

    LockerScreen(DeathLocker.Menu menu,Inventory inv,Component title) {
        super(menu,inv,title);
        imageWidth=264;
        imageHeight=187;
    }
    static void selection(long mask){refresh();flags=mask;}
    static void craftStatus(CraftQueue.Status status){refresh();craft=status;}
    private static void refresh() {
        var current=Minecraft.getInstance().getConnection();
        if(connection!=current){connection=current;flags=0;craft=null;}
    }

    @EventBusSubscriber(modid=RaidStormfall.ID,bus=EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void register(RegisterMenuScreensEvent event){event.register(DeathLocker.MENU.get(),LockerScreen::new);}
    }
    @Override protected void init(){
        super.init();
        addRenderableWidget(new FieldButton(leftPos+188,topPos+144,63,18,UiText.text("locker.clear"),GOLD,false,()->button(1)){
            @Override protected void renderWidget(GuiGraphics g,int x,int y,float partial){
                boolean highlighted=isHoveredOrFocused();
                int left=getX(),top=getY();
                g.fill(left,top,left+getWidth(),top+getHeight(),highlighted?0xFF623820:0xFF2C1B10);
                g.renderOutline(left,top,getWidth(),getHeight(),highlighted?GOLD:EDGE);
                g.drawCenteredString(font,getMessage(),left+getWidth()/2,top+5,highlighted?GOLD:INK);
            }
        });
    }

    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==0){
            for(var slot:menu.slots){
                int sx=leftPos+slot.x,sy=topPos+slot.y;
                if(x>=sx-1&&x<sx+17&&y>=sy-1&&y<sy+17){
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
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){
        g.fill(0,0,width,height,0x650D0906);
        renderBg(g,partial,x,y);
    }

    @Override protected void renderBg(GuiGraphics g,float partial,int mouseX,int mouseY){
        VantScreen.drawCrt(g,leftPos,topPos,leftPos+imageWidth,topPos+imageHeight);
        g.fill(leftPos+1,topPos+1,leftPos+imageWidth-1,topPos+22,HEADER);
        g.renderOutline(leftPos,topPos,imageWidth,imageHeight,EDGE);
        g.hLine(leftPos+1,leftPos+imageWidth-2,topPos+21,EDGE);
        g.fill(leftPos+185,topPos+43,leftPos+252,topPos+133,0xE82B190F);
        g.renderOutline(leftPos+185,topPos+43,67,90,EDGE);
        for(var slot:menu.slots){
            int x=leftPos+slot.x,y=topPos+slot.y;
            boolean hovered=mouseX>=x-1&&mouseX<x+17&&mouseY>=y-1&&mouseY<y+17;
            g.fill(x-1,y-1,x+17,y+17,hovered?0xFF56331C:0xE921140D);
            g.renderOutline(x-1,y-1,18,18,hovered?GOLD:0xFF6F4929);
        }
    }

    @Override protected void renderLabels(GuiGraphics g,int x,int y){
        g.drawString(font,title,13,7,GOLD,false);
        g.drawString(font,UiText.text("locker.choose"),13,27,INK,false);
        g.drawString(font,UiText.text("locker.storage"),15,41,MUTED,false);
        g.drawString(font,UiText.text("locker.hotbar"),15,109,MUTED,false);
        g.drawString(font,UiText.text("locker.equipment"),15,145,MUTED,false);
        g.drawCenteredString(font,UiText.text("locker.energy"),218,55,MUTED);
        g.pose().pushPose();
        g.pose().translate(201,70,0);
        g.pose().scale(1.7f,1.7f,1);
        g.drawString(font,"30",0,0,GOLD,false);
        g.pose().popPose();
        g.hLine(193,243,92,EDGE);
        var selected=menu.selected.get();
        g.drawCenteredString(font,UiText.text(selected>=0?"locker.bound":"locker.unbound"),218,104,selected>=0?SELECTED:INK);
    }

    @Override public void render(GuiGraphics g,int x,int y,float p){
        super.render(g,x,y,p);
        for(int i=0;i<menu.slots.size();i++){
            var slot=menu.getSlot(i);
            if(slot.getContainerSlot()==menu.selected.get()||marked(slot.getContainerSlot()))box(g,leftPos+slot.x,topPos+slot.y);
        }
        renderTooltip(g,x,y);
    }
    private static boolean marked(int index){return index>=0&&index<41&&(flags&(1L<<index))!=0;}
    private static int inventoryIndex(net.minecraft.world.inventory.Slot slot,Inventory inventory,
                                      java.util.List<net.minecraft.world.inventory.Slot> wrappedSlots){
        if(!slot.isActive()||slot.container!=inventory)return -1;
        int index=slot.getContainerSlot();
        if(wrappedSlots==null)return index;
        // Creative wrappers keep the original menu position in getContainerSlot(). Their public index can be zero.
        if(index<0||index>=wrappedSlots.size())return -1;
        var original=wrappedSlots.get(index);
        return original.container==inventory?original.getContainerSlot():-1;
    }

    private static void box(GuiGraphics g,int x,int y){
        g.fill(x,y,x+16,y+16,0x30E6A137);
        g.renderOutline(x-1,y-1,18,18,SELECTED);
    }

    @EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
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
                    boolean creativeInventory=inv instanceof CreativeModeInventoryScreen creative&&creative.isInventoryOpen();
                    int index=inventoryIndex(slot,player.getInventory(),creativeInventory?player.inventoryMenu.slots:null);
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
