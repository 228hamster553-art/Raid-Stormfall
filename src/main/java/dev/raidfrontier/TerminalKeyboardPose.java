package dev.raidfrontier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid=RaidFrontier.ID,value=Dist.CLIENT)
public final class TerminalKeyboardPose {
    private static final Map<UUID,Pose> POSES=new HashMap<>();
    private static ClientLevel level;

    private record Pose(int stage,long started,long updated,long tap,int side,Vec3 keyboard,Vec3 across) {}
    private TerminalKeyboardPose(){}

    static void receive(CompoundTag data){
        updateWorld();
        if(level==null)return;
        var actor=data.getUUID("KeyboardActor");
        int stage=data.getInt("Stage");
        if(stage==0){POSES.remove(actor);return;}
        long now=Util.getMillis();
        var last=POSES.get(actor);
        long started=last==null?now:last.started();
        int side=data.contains("TapSide")?data.getInt("TapSide"):last==null?0:last.side();
        long tap=data.contains("TapSide")?now:last==null?0:last.tap();
        var keyboard=new Vec3(data.getDouble("KeyX"),data.getDouble("KeyY"),data.getDouble("KeyZ"));
        var across=new Vec3(data.getDouble("SideX"),0,data.getDouble("SideZ"));
        POSES.put(actor,new Pose(stage,started,now,tap,side,keyboard,across));
    }

    private static void updateWorld(){
        var current=Minecraft.getInstance().level;
        if(current!=level){POSES.clear();level=current;}
    }

    @SubscribeEvent static void tick(ClientTickEvent.Post event){
        updateWorld();
        long now=Util.getMillis();
        POSES.values().removeIf(pose->now-pose.updated()>1050);
    }

    public static boolean anchored(Player player){
        var pose=POSES.get(player.getUUID());
        return pose!=null&&Util.getMillis()-pose.updated()<=1050;
    }

    static float handTap(Player player,boolean left){
        var pose=POSES.get(player.getUUID());
        if(pose==null||pose.stage()!=2||(left?pose.side()>=0:pose.side()<=0))return 0;
        long elapsed=Util.getMillis()-pose.tap();
        return elapsed>=0&&elapsed<220?Mth.sin(elapsed/220f*(float)Math.PI)*.035f:0;
    }

    public static void apply(PlayerModel<?> model,LivingEntity entity,float age){
        if(!(entity instanceof Player player))return;
        var pose=POSES.get(player.getUUID());
        if(pose==null)return;
        long now=Util.getMillis();
        if(now-pose.updated()>1050)return;
        float reach=pose.stage()==2?1:Mth.clamp((now-pose.started())/480f,0,1);
        reach=reach*reach*(3-2*reach);
        float idle=Mth.sin(age*.12f)*.018f*reach;
        float stroke=pose.stage()==2&&now-pose.tap()<220
                ?Mth.sin((now-pose.tap())/220f*(float)Math.PI)*.035f:0;
        float partial=Mth.clamp(age-player.tickCount,0,1);
        double yaw=Math.toRadians(Mth.rotLerp(partial,player.yBodyRotO,player.yBodyRot));
        var playerPosition=new Vec3(Mth.lerp(partial,player.xo,player.getX()),
                Mth.lerp(partial,player.yo,player.getY()),Mth.lerp(partial,player.zo,player.getZ()));
        var modelSide=new Vec3(Math.cos(yaw),0,Math.sin(yaw));
        var backward=new Vec3(Math.sin(yaw),0,-Math.cos(yaw));
        var delta=pose.keyboard().subtract(playerPosition);
        float drop=Math.clamp(1.23f-(float)delta.y,0f,1f)*2.6f*reach;
        model.body.xRot=.30f*reach+idle;
        model.body.yRot=0;
        model.head.xRot=Mth.lerp(reach,model.head.xRot,.30f+idle);
        model.hat.copyFrom(model.head);

        var spacing=pose.across().scale(.165);
        aim(model.leftArm,delta.add(spacing).add(0,pose.side()<0?-stroke:0,0),modelSide,backward,reach,drop);
        aim(model.rightArm,delta.subtract(spacing).add(0,pose.side()>0?-stroke:0,0),modelSide,backward,reach,drop);
        model.leftSleeve.copyFrom(model.leftArm);
        model.rightSleeve.copyFrom(model.rightArm);
        model.jacket.copyFrom(model.body);
    }

    private static void aim(ModelPart arm,Vec3 key,Vec3 side,Vec3 backward,float reach,float drop){
        arm.y+=drop;
        arm.z-=1.7f*reach;
        double x=key.dot(side)*16-arm.x;
        double y=(1.501-key.y)*16-arm.y;
        double z=key.dot(backward)*16-arm.z;
        float pitch=(float)Math.atan2(z,Math.hypot(x,y));
        float roll=(float)Math.atan2(-x,y);
        arm.xRot=Mth.lerp(reach,arm.xRot,pitch);
        arm.yRot=Mth.lerp(reach,arm.yRot,0);
        arm.zRot=Mth.lerp(reach,arm.zRot,roll);
    }
}
