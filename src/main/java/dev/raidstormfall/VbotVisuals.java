package dev.raidstormfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.GlobalPos;
import java.util.LinkedHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
public final class VbotVisuals {
    private static long reachStarted;
    private static BlockPos target;
    static final double DISTANCE=.58, FOV=55, MONITOR_WIDTH=.585, MONITOR_HEIGHT=.390;
    static final Vec2 MONITOR_CENTER=new Vec2(.5f,.5f);
    private static final double FOV_SLOPE=Math.tan(Math.toRadians(FOV/2));

    private record Panel(float left,float right,float bottom,float top,float depth){
        double width(){return right-left;}
        double height(){return top-bottom;}
    }
    private static final Panel STANDARD=new Panel(4.32f/16,13.68f/16,7.38f/16,13.62f/16,.174f);
    private static final Panel CALIBRATION=new Panel(2.12f/16,13.88f/16,6.12f/16,13.88f/16,7.91f/16);

    private static double distance(double aspect,double zoom,Panel panel){
        double closest=Math.max(.405,panel.width()/(2*.88*aspect*FOV_SLOPE));
        return Mth.lerp(zoom,Math.max(DISTANCE,closest),closest);
    }

    private static Vec3 monitorCenter(BlockPos pos,Direction front,Panel panel){
        return EnergyStorage.facePoint(pos,net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING,front),
                (panel.left()+panel.right())*.5,(panel.bottom()+panel.top())*.5,panel.depth());
    }

    private static Vec3 viewRay(float yaw,float pitch,double x,double y,double aspect){
        var look=Vec3.directionFromRotation(pitch,yaw);
        var right=look.cross(new Vec3(0,1,0)).normalize();
        var up=right.cross(look);
        return look.add(right.scale(x*aspect*FOV_SLOPE)).add(up.scale(-y*FOV_SLOPE));
    }

    static ViewPoint framing(BlockPos pos,Direction front,double aspect,double zoom,Vec2 focus){
        return framing(pos,front,aspect,zoom,focus,STANDARD);
    }

    private static ViewPoint framing(BlockPos pos,Direction front,double aspect,double zoom,Vec2 focus,Panel panel){
        var center=monitorCenter(pos,front,panel);
        var normal=Vec3.atLowerCornerOf(front.getNormal());
        var right=Vec3.atLowerCornerOf(front.getCounterClockWise().getNormal());
        double depth=distance(aspect,zoom,panel);
        double slide=1-depth/distance(aspect,0,panel);
        double x=(focus.x-.5)*panel.width(), y=(focus.y-.5)*panel.height();
        var eye=center.add(normal.scale(depth)).add(right.scale(x*slide)).add(0,-y*slide,0);
        return new ViewPoint(eye,front.getOpposite().toYRot(),0);
    }

    static Vec2 pointer(BlockPos pos,double x,double y,double aspect,double zoom,Vec2 focus){
        var level=Minecraft.getInstance().level;
        if(level==null)return new Vec2(-1,-1);
        var state=level.getBlockState(pos);
        if(!terminal(state))return new Vec2(-1,-1);
        return pointer(pos,state.getValue(BlockStateProperties.HORIZONTAL_FACING),x,y,aspect,zoom,focus,
                state.is(CalibrationConsole.BLOCK.get())?CALIBRATION:STANDARD);
    }

    static Vec2 pointer(BlockPos pos,Direction front,double x,double y,double aspect,double zoom,Vec2 focus){
        return pointer(pos,front,x,y,aspect,zoom,focus,STANDARD);
    }

    private static Vec2 pointer(BlockPos pos,Direction front,double x,double y,double aspect,double zoom,Vec2 focus,Panel panel){
        var frame=framing(pos,front,aspect,zoom,focus,panel);
        var ray=viewRay(frame.yaw(),frame.pitch(),x,y,aspect);
        var center=monitorCenter(pos,front,panel);
        var normal=Vec3.atLowerCornerOf(front.getNormal());
        var hit=frame.pos().add(ray.scale(center.subtract(frame.pos()).dot(normal)/ray.dot(normal))).subtract(center);
        var right=Vec3.atLowerCornerOf(front.getCounterClockWise().getNormal());
        return new Vec2((float)(.5+hit.dot(right)/panel.width()),(float)(.5-hit.y/panel.height()));
    }
    public record ViewPoint(Vec3 pos,float yaw,float pitch){}
    private static final LinkedHashMap<GlobalPos,FrameTexture> TEXTURES=new LinkedHashMap<>(16,.75f,true);
    private record FrameTexture(ResourceLocation id,DynamicTexture texture,byte[] last){}

    static void cleanMonitorTextures(){
        var manager=Minecraft.getInstance().getTextureManager();
        for(var frame:TEXTURES.values())manager.release(frame.id());
        TEXTURES.clear();
        VbotStandby.clear();
        VbotMonitorCapture.close();
    }

    private static boolean terminal(net.minecraft.world.level.block.state.BlockState state){
        return state.is(Vant.COMPUTER.get())||state.is(Veot.BLOCK.get())||state.is(CalibrationConsole.BLOCK.get());
    }

    private static ResourceLocation monitorTexture(BlockEntity machine){
        var level=machine.getLevel();
        var key=GlobalPos.of(level.dimension(),machine.getBlockPos());
        var manager=Minecraft.getInstance().getTextureManager();
        var frame=TEXTURES.get(key);
        byte[] bytes=((VantMonitor)machine).frame();
        if(!VbotMonitorFrame.valid(bytes)){
            if(frame!=null){TEXTURES.remove(key); manager.release(frame.id());}
            return null;
        }
        if(frame!=null&&frame.last()==bytes)return frame.id();
        try{
            var decoded=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            if(decoded==null||decoded.getWidth()!=Vant.Machine.FRAME_W||decoded.getHeight()!=Vant.Machine.FRAME_H)return null;
            var pixels=new com.mojang.blaze3d.platform.NativeImage(decoded.getWidth(),decoded.getHeight(),false);
            for(int y=0;y<decoded.getHeight();y++)for(int x=0;x<decoded.getWidth();x++){
                int color=decoded.getRGB(x,y);
                pixels.setPixelRGBA(x,y,0xff000000|((color&255)<<16)|(color&0xff00)|((color>>>16)&255));
            }
            if(frame==null){
                var texture=new DynamicTexture(pixels);
                var id=manager.register("stormfall_vbot_monitor",texture);
                frame=new FrameTexture(id,texture,bytes);
            }else{
                frame.texture().setPixels(pixels);
                frame.texture().upload();
                frame=new FrameTexture(frame.id(),frame.texture(),bytes);
            }
        }catch(java.io.IOException|RuntimeException invalid){return null;}
        TEXTURES.put(key,frame);
        if(TEXTURES.size()>16){
            var removed=TEXTURES.pollFirstEntry();
            manager.release(removed.getValue().id());
        }
        return frame.id();
    }
    private static final ResourceLocation SCREEN_PIXEL=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"textures/block/vbot/pixel.png");

    public static ViewPoint camera(Vec3 position,float yaw,float pitch){
        var client=Minecraft.getInstance();
        if(VbotCellFitClient.active())return VbotCellFitClient.camera(position,yaw,pitch);
        var floppy=FloppyLabelScreen.camera(position,yaw,pitch);
        if(floppy!=null)return floppy;
        BlockPos stationary=client.screen instanceof VantScreen screen?screen.worldTerminalPos():null;
        float progress=stationary!=null?1:client.screen==null?reach():0;
        var pos=stationary!=null?stationary:target;
        if(progress<=0||pos==null||client.level==null)return null;
        var state=client.level.getBlockState(pos);
        if(!terminal(state))return null;
        var front=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        var window=client.getWindow();
        double aspect=window.getWidth()/(double)Math.max(1,window.getHeight());
        double zoom=0;
        var focus=MONITOR_CENTER;
        if(stationary!=null&&client.screen instanceof VantScreen screen){
            zoom=screen.monitorZoom();
            focus=screen.monitorFocus();
        }
        var frame=framing(pos,front,aspect,zoom,focus,state.is(CalibrationConsole.BLOCK.get())?CALIBRATION:STANDARD);
        return new ViewPoint(position.lerp(frame.pos(),progress),Mth.rotLerp(progress,yaw,frame.yaw()),Mth.lerp(progress,pitch,frame.pitch()));
    }
    private VbotVisuals(){}

    @EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void colors(RegisterColorHandlersEvent.Block event){
            event.register((state,level,pos,tint)->level!=null&&pos!=null&&level.getBlockEntity(pos) instanceof VantMonitor machine
                    ?machine.tint():0xffffff,Vant.COMPUTER.get(),Veot.BLOCK.get());
        }

        @SubscribeEvent public static void liftDisplay(EntityRenderersEvent.RegisterRenderers event){
            event.registerBlockEntityRenderer(Veot.ENTITY.get(),context->(unit,partial,pose,buffer,light,overlay)->
                    liftRenderer.render(unit,pose,buffer));
        }

        @SubscribeEvent public static void calibrationDisplay(EntityRenderersEvent.RegisterRenderers event){
            event.registerBlockEntityRenderer(CalibrationConsole.ENTITY.get(),context->(unit,partial,pose,buffer,light,overlay)->
                    liftRenderer.render(unit,pose,buffer));
        }

        private static final Display liftRenderer=new Display();
    }

    static void cancelKeyboard(BlockPos pos){
        if(pos.equals(target)){target=null;reachStarted=0;}
    }

    static void keyboard(BlockPos pos){
        target=pos;
        reachStarted=System.nanoTime();
    }

    private static float reach(){
        if(target==null||Minecraft.getInstance().player==null
                ||!target.closerToCenterThan(Minecraft.getInstance().player.position(),5))return 0;
        long elapsed=System.nanoTime()-reachStarted;
        if(elapsed>2_000_000_000L)return 0;
        return (float)Mth.smoothstep(Mth.clamp(elapsed/560_000_000f,0,1));
    }

    @SubscribeEvent public static void hud(net.neoforged.neoforge.client.event.RenderGuiEvent.Pre event){
        var current=Minecraft.getInstance().screen;
        VbotStandby.render(event.getGuiGraphics());
        if(current instanceof FloppyLabelScreen||current instanceof VantScreen screen&&screen.worldTerminalPos()!=null)event.setCanceled(true);
    }

    @SubscribeEvent public static void zoom(ViewportEvent.ComputeFov event){
        var client=Minecraft.getInstance();
        if(!event.usedConfiguredFov())return;
        if(VbotCellFitClient.active())event.setFOV(49);
        else if(client.screen instanceof VantScreen screen&&screen.worldTerminalPos()!=null)event.setFOV(FOV);
        else if(client.screen==null&&client.options.getCameraType().isFirstPerson())event.setFOV(Mth.lerp(reach(),event.getFOV(),FOV));
    }

    @SubscribeEvent public static void hands(RenderHandEvent event){
        var client=Minecraft.getInstance();
        if(VbotCellFitClient.active()||client.screen instanceof FloppyLabelScreen
                ||client.screen instanceof VantScreen screen&&screen.worldTerminalPos()!=null){event.setCanceled(true);return;}
        if(client.screen==null&&reach()>0)event.setCanceled(true);
    }

    @SubscribeEvent public static void keyboardHands(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
        var client=Minecraft.getInstance();
        if(client.player==null||client.level==null||event.getCamera().isDetached()||VbotCellFitClient.active())return;
        var screen=client.screen instanceof VantScreen terminalScreen?terminalScreen:null;
        var pos=screen!=null?screen.worldTerminalPos():client.screen==null&&reach()>0?target:null;
        if(pos==null||!terminal(client.level.getBlockState(pos)))return;
        if(!(client.getEntityRenderDispatcher().getRenderer(client.player) instanceof PlayerRenderer renderer))return;
        var state=client.level.getBlockState(pos);
        var facing=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        var forward=Vec3.atLowerCornerOf(facing.getNormal());
        var side=Vec3.atLowerCornerOf(facing.getClockWise().getNormal());
        boolean calibration=state.is(CalibrationConsole.BLOCK.get());
        double center=state.is(Veot.BLOCK.get())||calibration?.0625:.125;
        Vec3 keyboard=calibration?EnergyStorage.facePoint(pos,state,9/16d,3.35/16,6.9/16)
                :Vec3.atCenterOf(pos).add(side.scale(center)).add(forward.scale(.46)).add(0,-.17,0);
        double spread=calibration?.14:.165;
        Vec3 camera=event.getCamera().getPosition();
        var pose=new PoseStack();
        pose.mulPose(event.getModelViewMatrix());
        var buffers=client.renderBuffers().bufferSource();
        var model=renderer.getModel();
        var skin=client.player.getSkin().texture();
        int light=net.minecraft.client.renderer.LevelRenderer.getLightColor(client.level,pos.relative(facing));
        float openness=screen==null?reach():1;
        drawRestingHand(model.leftArm,model.leftSleeve,pose,buffers,skin,light,
                keyboard.add(side.scale(spread)).subtract(camera),forward,side,true,openness,
                TerminalKeyboardPose.handTap(client.player,true));
        drawRestingHand(model.rightArm,model.rightSleeve,pose,buffers,skin,light,
                keyboard.subtract(side.scale(spread)).subtract(camera),forward,side,false,openness,
                TerminalKeyboardPose.handTap(client.player,false));
        buffers.endBatch(RenderType.entitySolid(skin));
        buffers.endBatch(RenderType.entityCutoutNoCull(skin));
    }

    private static void drawRestingHand(net.minecraft.client.model.geom.ModelPart arm,
                                       net.minecraft.client.model.geom.ModelPart sleeve,PoseStack pose,
                                       MultiBufferSource buffers,ResourceLocation skin,int light,Vec3 key,
                                       Vec3 forward,Vec3 side,boolean left,float openness,float tap){
        Vec3 wrist=key.add(forward.scale(.10*(1-openness))).add(0,.01-tap-.08*(1-openness),0);
        Vec3 elbow=wrist.add(forward.scale(.25)).add(side.scale(left?.048:-.048)).add(0,-.061,0);
        Vec3 direction=wrist.subtract(elbow);
        Vec3 axis=direction.normalize();
        pose.pushPose();
        pose.translate(elbow.x,elbow.y,elbow.z);
        pose.mulPose(new org.joml.Quaternionf().rotationTo(0,1,0,(float)axis.x,(float)axis.y,(float)axis.z));
        pose.scale(.67f,(float)(direction.length()/(10d/16)),.67f);
        pose.translate(left?-.055:.055,0,0);
        drawLimb(arm,pose,buffers.getBuffer(RenderType.entitySolid(skin)),light);
        drawLimb(sleeve,pose,buffers.getBuffer(RenderType.entityCutoutNoCull(skin)),light);
        pose.popPose();
    }

    static void drawLimb(net.minecraft.client.model.geom.ModelPart part,PoseStack pose,VertexConsumer buffer,int light){
        var prior=part.storePose();
        part.setPos(0,0,0);
        part.setRotation(0,0,0);
        part.render(pose,buffer,light,OverlayTexture.NO_OVERLAY);
        part.loadPose(prior);
    }

    public static boolean hideHeldCell(net.minecraft.world.entity.LivingEntity entity,
                                       net.minecraft.world.item.ItemStack stack,net.minecraft.world.entity.HumanoidArm arm){
        return entity instanceof net.minecraft.world.entity.player.Player player&&EnergyCell.isCell(stack)
                &&VbotCellFitClient.hidesHeldCell(player,arm);
    }

    static final class Display {
        void render(Vant.Machine terminal,PoseStack pose,MultiBufferSource buffer){
            render((BlockEntity)terminal,pose,buffer);
        }

        void render(BlockEntity machine,PoseStack pose,MultiBufferSource buffer){
            var monitor=(VantMonitor)machine;
            pose.pushPose();
            pose.translate(.5,0,.5);
            switch(machine.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING)){
                case EAST->pose.mulPose(Axis.YP.rotationDegrees(-90));
                case SOUTH->pose.mulPose(Axis.YP.rotationDegrees(180));
                case WEST->pose.mulPose(Axis.YP.rotationDegrees(90));
                default->{}
            }
            pose.translate(-.5,0,-.5);
            var matrix=pose.last().pose();
            boolean calibration=machine instanceof CalibrationConsole.Unit;
            drawPowerButton(machine,monitor.powered(),buffer,matrix);
            if(machine instanceof Vant.Machine terminal){
                drawDrive(terminal,pose,buffer);
                if(!terminal.cell.isEmpty())drawCell(terminal,terminal.cell,0,0,VbotCellFit.SEATED,pose,buffer);
                else if(VbotCellFitClient.at(terminal.getBlockPos())){
                    var p=VbotCellFitClient.position();
                    drawCell(terminal,VbotCellFitClient.cell(Minecraft.getInstance()),p.x,p.y,p.z,pose,buffer);
                }else{
                    var p=VbotCellFitClient.observedPosition(terminal.getBlockPos());
                    if(p!=null)drawCell(terminal,VbotCellFitClient.observedModel(),p.x,p.y,p.z,pose,buffer);
                }
            }
            VbotMonitorCapture.Surface surface=null;
            if(monitor.powered()){
                surface=VbotMonitorCapture.local(machine);
                if(surface==null){
                    var remote=monitorTexture(machine);
                    surface=remote==null?VbotStandby.lookUp(machine):new VbotMonitorCapture.Surface(remote,0,0,1,1);
                }
            }
            if(surface!=null){
                var live=buffer.getBuffer(RenderType.entityCutoutNoCull(surface.id()));
                var size=calibration?CALIBRATION:STANDARD;
                float left=size.left(),right=size.right(),top=size.top(),bottom=size.bottom(),z=size.depth();
                vertex(live,matrix,right,top,z,surface.u0(),surface.v0(),0xffffffff);
                vertex(live,matrix,left,top,z,surface.u1(),surface.v0(),0xffffffff);
                vertex(live,matrix,left,bottom,z,surface.u1(),surface.v1(),0xffffffff);
                vertex(live,matrix,right,bottom,z,surface.u0(),surface.v1(),0xffffffff);
                pose.popPose();
                return;
            }
            if(!calibration){
                var vertices=buffer.getBuffer(RenderType.entityCutoutNoCull(SCREEN_PIXEL));
                panel(vertices,matrix,0,0,100,100,0,0xff060606);
            }
            pose.popPose();
        }

        private static void drawDrive(Vant.Machine terminal,PoseStack pose,MultiBufferSource buffer){
            if(terminal.driveModel.isEmpty())return;
            pose.pushPose();
            pose.translate(2/16d,10.5/16d,3.5/16d);
            pose.mulPose(Axis.YP.rotationDegrees(90));
            pose.mulPose(Axis.ZP.rotationDegrees(90));
            int light=net.minecraft.client.renderer.LevelRenderer.getLightColor(terminal.getLevel(),terminal.getBlockPos().relative(
                    terminal.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING)));
            Minecraft.getInstance().getItemRenderer().renderStatic(terminal.driveModel,ItemDisplayContext.NONE,
                    light,OverlayTexture.NO_OVERLAY,pose,buffer,terminal.getLevel(),0);
            pose.popPose();
        }

        private static void drawCell(Vant.Machine terminal,net.minecraft.world.item.ItemStack cell,
                                     double x,double y,double z,PoseStack pose,MultiBufferSource buffer){
            if(cell.isEmpty())return;
            var client=Minecraft.getInstance();
            pose.pushPose();
            pose.translate(.25-x,.3125+y,z);
            pose.mulPose(Axis.XP.rotationDegrees(90));
            pose.scale(.8f,.8f,.8f);
            int light=net.minecraft.client.renderer.LevelRenderer.getLightColor(terminal.getLevel(),terminal.getBlockPos().relative(
                    terminal.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING)));
            client.getItemRenderer().renderStatic(cell,ItemDisplayContext.NONE,light,OverlayTexture.NO_OVERLAY,
                    pose,buffer,terminal.getLevel(),terminal.getBlockPos().hashCode());
            pose.popPose();
        }

        private static void drawPowerButton(BlockEntity machine,boolean powered,MultiBufferSource buffer,org.joml.Matrix4f matrix){
            if(machine instanceof CalibrationConsole.Unit){
                if(!powered)return;
                int skin=machine.getBlockState().getValue(MachineFinishes.SKIN);
                var texture=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"textures/block/machine_finishes/calibration_console/"+skin+"/on_off.png");
                var lit=buffer.getBuffer(RenderType.entityTranslucentEmissive(texture));
                float z=9.925f/16;
                vertex(lit,matrix,3f/16,3f/16,z,12f/16,10f/16,0x33ffffff);
                vertex(lit,matrix,1f/16,3f/16,z,14f/16,10f/16,0x33ffffff);
                vertex(lit,matrix,1f/16,1f/16,z,14f/16,12f/16,0x33ffffff);
                vertex(lit,matrix,3f/16,1f/16,z,12f/16,12f/16,0x33ffffff);
                return;
            }
            if(machine instanceof Veot.Unit){
                if(!powered)return;
                int skin=machine.getBlockState().getValue(MachineFinishes.SKIN);
                var texture=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"textures/block/machine_finishes/veot/"+skin+"/on_off.png");
                var glow=buffer.getBuffer(RenderType.entityTranslucentEmissive(texture));
                float z=.1805f,uv=.5f/16;
                vertex(glow,matrix,4f/16,5f/16,z,uv,uv,0x44ffffff);
                vertex(glow,matrix,2f/16,5f/16,z,uv,uv,0x44ffffff);
                vertex(glow,matrix,2f/16,3f/16,z,uv,uv,0x44ffffff);
                vertex(glow,matrix,4f/16,3f/16,z,uv,uv,0x44ffffff);
                return;
            }
            String skin=MachineFinishes.vbotTextureFolder(machine.getBlockState().getValue(MachineFinishes.SKIN));
            var texture=ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,
                    "textures/block/flat_drives/vbot/"+skin+(powered?"/on.png":"/off.png"));
            var glow=buffer.getBuffer(RenderType.entityTranslucentEmissive(texture));
            float low=(powered?5:4)/16f, high=low+1f/16f;
            float left=1f/16f,right=2f/16f,z=.1805f,uv=.5f/16;
            int color=0x44ffffff;
            vertex(glow,matrix,right,high,z,uv,uv,color);
            vertex(glow,matrix,left,high,z,uv,uv,color);
            vertex(glow,matrix,left,low,z,uv,uv,color);
            vertex(glow,matrix,right,low,z,uv,uv,color);
        }

        private static void panel(VertexConsumer vertices,org.joml.Matrix4f matrix,float x,float y,float right,float bottom,
                                  int layer,int color){
            if(right<=x||bottom<=y)return;
            float leftX=(13.68f-9.36f*x/100)/16,rightX=(13.68f-9.36f*right/100)/16;
            float topY=(13.74f-6.48f*y/100)/16,bottomY=(13.74f-6.48f*bottom/100)/16;
            float z=.174f-layer*.00014f;
            pixel(vertices,matrix,leftX,topY,z,color);
            pixel(vertices,matrix,rightX,topY,z,color);
            pixel(vertices,matrix,rightX,bottomY,z,color);
            pixel(vertices,matrix,leftX,bottomY,z,color);
        }

        private static void pixel(VertexConsumer out,org.joml.Matrix4f matrix,float x,float y,float z,int color){
            vertex(out,matrix,x,y,z,.5f,.5f,color);
        }

        private static void vertex(VertexConsumer out,org.joml.Matrix4f matrix,float x,float y,float z,float u,float v,int color){
            out.addVertex(matrix,x,y,z).setColor(color).setUv(u,v)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,0,-1);
        }
    }
}
