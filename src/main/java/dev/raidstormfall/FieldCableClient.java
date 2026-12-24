package dev.raidstormfall;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

@EventBusSubscriber(modid=RaidStormfall.ID,value=Dist.CLIENT)
public final class FieldCableClient {
    private static final int PIECES=16, FACES=6;
    private static final double RADIUS=1.0/32.0;
    private static final int[] JACKET={0xff303030,0xff121212,0xff080808,0xff0a0a0a,0xff161616,0xff252525};
    private static final Map<Integer,List<Vector3f>> modelSockets=new HashMap<>();
    private static ClientLevel world;
    private static List<Cable> cables=List.of();

    private record Cable(int wearer,int target,Vec3 socket){}
    private record Span(Vec3 start,Vec3 end,Integer wireColor,boolean straight){}

    private FieldCableClient(){}

    static void receive(CompoundTag packet){
        var level=Minecraft.getInstance().level;
        if(level==null||!level.dimension().location().toString().equals(packet.getString("CableLevel")))return;
        world=level;
        var entries=new ArrayList<Cable>();
        for(Tag raw:packet.getList("Cables",Tag.TAG_COMPOUND)){
            var cable=(CompoundTag)raw;
            int wearer=cable.getInt("Wearer");
            if(cable.contains("Target",Tag.TAG_INT)){
                entries.add(new Cable(wearer,cable.getInt("Target"),null));
            }else if(cable.contains("Block",Tag.TAG_LONG)){
                var pos=BlockPos.of(cable.getLong("Block"));
                var face=Direction.from3DDataValue(cable.getInt("Face"));
                var state=level.getBlockState(pos);
                double depth=state.is(Vant.COMPUTER.get())&&state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING)==face?.318:.498;
                var socket=Vec3.atCenterOf(pos).add(face.getStepX()*depth,face.getStepY()*depth,face.getStepZ()*depth);
                entries.add(new Cable(wearer,-1,socket));
            }
        }
        cables=List.copyOf(entries);
    }

    static void captureSocket(Player player,PoseStack pose,ModelPart body){
        if(player.level()!=world||cables.stream().noneMatch(cable->cable.wearer()==player.getId()||cable.target()==player.getId()))return;
        pose.pushPose();
        try{
            body.translateAndRotate(pose);
            var matrix=pose.last().pose();
            modelSockets.put(player.getId(),List.of(
                    matrix.transformPosition(new Vector3f(-.24f,.46f,0)),
                    matrix.transformPosition(new Vector3f(.24f,.46f,0)),
                    matrix.transformPosition(new Vector3f(0,.46f,-.12f)),
                    matrix.transformPosition(new Vector3f(0,.46f,.12f))));
        }finally{
            pose.popPose();
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
        var client=Minecraft.getInstance();
        if(client.level!=world){cables=List.of();modelSockets.clear();world=null;}
        if(client.level==null){modelSockets.clear();return;}
        Camera camera=event.getCamera();
        var inverseView=new Matrix4f(event.getModelViewMatrix()).invert();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var spans=new ArrayList<Span>();
        for(var wire:EnergyStorageClient.wires())if(wire.start().distanceToSqr(wire.end())>.001)spans.add(new Span(wire.start(),wire.end(),wire.color(),wire.straight()));
        for(var cable:world==null?List.<Cable>of():cables){
            if(!(world.getEntity(cable.wearer()) instanceof Player wearer)||wearer.isInvisible()
                    ||wearer.distanceToSqr(camera.getPosition())>48*48)continue;
            Player target=null;
            Vec3 end=cable.socket();
            if(end==null){
                if(!(world.getEntity(cable.target()) instanceof Player other)||other.isInvisible())continue;
                target=other;
                end=center(other,partial);
            }
            Vec3 start=anchor(wearer,end,partial,camera.getPosition(),inverseView);
            if(target!=null)end=anchor(target,start,partial,camera.getPosition(),inverseView);
            if(start.distanceToSqr(end)>.008)spans.add(new Span(start,end,null,false));
        }
        modelSockets.clear();
        if(spans.isEmpty())return;
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try{
            var mesh=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
            Matrix4f view=event.getModelViewMatrix();
            for(var span:spans)drawCable(mesh,view,camera.getPosition(),span);
            var vertices=mesh.build();
            if(vertices!=null)BufferUploader.drawWithShader(vertices);
        }finally{
            RenderSystem.enableCull();
        }
    }

    private static Vec3 center(Player player,float partial){
        return player.getPosition(partial).add(0,player.getBbHeight()*.57,0);
    }

    private static Vec3 anchor(Player player,Vec3 toward,float partial,Vec3 camera,Matrix4f inverseView){
        Vec3 body=center(player,partial);
        Vec3 closest=null;
        double distance=Double.POSITIVE_INFINITY;
        var sockets=modelSockets.get(player.getId());
        if(sockets!=null)for(var socket:sockets){
            var transformed=inverseView.transformPosition(new Vector3f(socket));
            var position=camera.add(transformed.x(),transformed.y(),transformed.z());
            double next=position.distanceToSqr(toward);
            if(position.distanceToSqr(body)<.32&&next<distance){closest=position;distance=next;}
        }
        if(closest!=null)return closest;
        float yaw=net.minecraft.util.Mth.rotLerp(partial,player.yBodyRotO,player.yBodyRot);
        Vec3 forward=Vec3.directionFromRotation(0,yaw);
        Vec3 side=Vec3.directionFromRotation(0,yaw+90);
        Vec3 direction=toward.subtract(body);
        double across=direction.dot(side),ahead=direction.dot(forward);
        return Math.abs(across)>Math.abs(ahead)*1.6
                ?body.add(side.scale(Math.copySign(.24,across)))
                :body.add(forward.scale(Math.copySign(.12,ahead)));
    }

    private static void drawCable(BufferBuilder mesh,Matrix4f view,Vec3 camera,Span span){
        Vec3 direction=span.end().subtract(span.start());
        double sag=span.straight()?0:Math.min(.29,direction.horizontalDistance()*.12);
        Vec3 axis=direction.normalize();
        Vec3 side=axis.cross(new Vec3(0,1,0)).normalize();
        if(side.lengthSqr()<.5)side=axis.cross(new Vec3(1,0,0)).normalize();
        Vec3 up=axis.cross(side).normalize();
        boolean wire=span.wireColor()!=null;
        int faces=wire?4:FACES;
        var offsets=new Vec3[faces];
        for(int face=0;face<faces;face++){
            double angle=face*(2*Math.PI/faces)+(wire?Math.PI/4:0);
            offsets[face]=side.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
        }
        int pieces=span.straight()?1:PIECES;
        for(int i=0;i<pieces;i++){
            double t1=i/(double)pieces,t2=(i+1)/(double)pieces;
            Vec3 first=point(span,t1,sag).subtract(camera),second=point(span,t2,sag).subtract(camera);
            for(int face=0;face<faces;face++){
                Vec3 a=offsets[face].scale(RADIUS),b=offsets[(face+1)%faces].scale(RADIUS);
                int color=wire?wireShade(span.wireColor(),face):JACKET[face];
                vertex(mesh,view,first.add(a),color);
                vertex(mesh,view,first.add(b),color);
                vertex(mesh,view,second.add(b),color);
                vertex(mesh,view,second.add(a),color);
            }
        }
    }

    private static int wireShade(int color,int face){
        float light=switch(face){case 0->1;case 1->.8f;case 2->.55f;default->.72f;};
        return 0xff000000|((int)((color>>16&255)*light)<<16)|((int)((color>>8&255)*light)<<8)|(int)((color&255)*light);
    }

    private static Vec3 point(Span span,double t,double sag){
        return span.start().lerp(span.end(),t).add(0,-4*sag*t*(1-t),0);
    }

    private static void vertex(BufferBuilder mesh,Matrix4f view,Vec3 point,int color){
        mesh.addVertex(view,(float)point.x,(float)point.y,(float)point.z).setColor(color);
    }
}
