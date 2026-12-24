package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

public final class TerminalKeyboard {
    private static final Map<MinecraftServer,Map<UUID,Session>> WORLDS=new WeakHashMap<>();
    private static final int REACH_TICKS=12;

    private TerminalKeyboard(){}

    private static final class Session {
        final BlockEntity terminal;
        final Runnable open;
        final Vec3 start,position,keyboard,side;
        final double distance;
        final int travelTicks;
        final float initialYaw,travelYaw;
        int traveled;
        Vec3 anchor;
        float turnFrom;
        final float yaw;
        final long deadline;
        long pressedAt=-10;
        int reach,taps;
        boolean typing;

        Session(ServerPlayer player,BlockEntity terminal,Runnable open){
            this.terminal=terminal;
            this.open=open;
            var facing=terminal.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
            var front=Vec3.atLowerCornerOf(facing.getNormal());
            side=Vec3.atLowerCornerOf(facing.getClockWise().getNormal());
            var pos=terminal.getBlockPos();
            double center=terminal instanceof Veot.Unit||terminal instanceof CalibrationConsole.Unit?.0625:.125;
            keyboard=terminal instanceof CalibrationConsole.Unit
                    ?EnergyStorage.facePoint(pos,terminal.getBlockState(),9/16d,3.35/16,6.9/16)
                    :Vec3.atCenterOf(pos).add(front.scale(.395)).add(side.scale(center)).add(0,-.214,0);
            position=new Vec3(pos.getX()+.5,player.getY(),pos.getZ()+.5).add(front.scale(1.02)).add(side.scale(center));
            yaw=facing.getOpposite().toYRot();
            start=player.position();
            Vec3 path=position.subtract(start);
            distance=path.horizontalDistance();
            travelTicks=distance<=.09?0:Math.max(7,(int)Math.ceil(distance/.14));
            initialYaw=player.getYRot();
            travelYaw=travelTicks==0?yaw:(float)Math.toDegrees(Math.atan2(-path.x,path.z));
            deadline=player.serverLevel().getGameTime()+travelTicks+REACH_TICKS+20;
        }
    }

    private static Map<UUID,Session> sessions(MinecraftServer server){
        return WORLDS.computeIfAbsent(server,key->new HashMap<>());
    }

    public static boolean anchored(ServerPlayer player){
        var world=WORLDS.get(player.server);
        var session=world==null?null:world.get(player.getUUID());
        return session!=null&&session.anchor!=null;
    }

    public static boolean controlsMovement(ServerPlayer player){
        var world=WORLDS.get(player.server);
        var session=world==null?null:world.get(player.getUUID());
        return session!=null&&!session.typing;
    }

    static boolean active(ServerPlayer player){return sessions(player.server).containsKey(player.getUUID());}

    static boolean reserved(BlockEntity terminal){
        if(!(terminal.getLevel() instanceof net.minecraft.server.level.ServerLevel level))return false;
        for(var session:sessions(level.getServer()).values())
            if(session.terminal==terminal&&!session.typing)return true;
        return false;
    }

    static boolean begin(ServerPlayer player,BlockEntity terminal,Runnable open){
        if(active(player)||reserved(terminal)||!eligible(player,terminal,5.5)||player.isPassenger())return false;
        sessions(player.server).put(player.getUUID(),new Session(player,terminal,open));
        return true;
    }

    private static boolean eligible(ServerPlayer player,BlockEntity terminal,double range){
        return terminal.getLevel()==player.serverLevel()&&!terminal.isRemoved()
                &&terminal instanceof VantMonitor monitor&&monitor.powered()
                &&player.isAlive()&&!player.isSpectator()&&!Knockout.down(player)
                &&terminal.getBlockPos().closerToCenterThan(player.position(),range);
    }

    static void tick(ServerPlayer player){
        var session=sessions(player.server).get(player.getUUID());
        if(session==null)return;
        long now=player.serverLevel().getGameTime();
        if(!eligible(player,session.terminal,7)||player.isPassenger()
                ||!session.typing&&(player.isShiftKeyDown()||now>session.deadline)){
            stop(player);
            return;
        }
        if(session.anchor!=null){
            player.setDeltaMovement(Vec3.ZERO);
            if(player.position().distanceToSqr(session.anchor)>1.0e-6&&session.typing)place(player,session.anchor,session.yaw);
        }
        if(session.typing){
            if(now%12==0)broadcast(player,session,2,false);
            return;
        }

        if(session.traveled<session.travelTicks){
            travel(player,session);
            return;
        }
        if(session.anchor==null){
            session.anchor=player.position();
            session.turnFrom=player.getYRot();
            sendTarget(player,session.terminal,false);
            broadcast(player,session,1,false);
        }

        float turn=(float)Mth.smoothstep(++session.reach/(float)REACH_TICKS);
        float facing=Mth.rotLerp(turn,session.turnFrom,session.yaw);
        move(player,session.anchor,facing);
        if(session.reach>=REACH_TICKS){
            player.connection.resetPosition();
            session.typing=true;
            session.open.run();
            if(sessions(player.server).get(player.getUUID())==session)broadcast(player,session,2,false);
        }
    }

    private static void travel(ServerPlayer player,Session session){
        int tick=++session.traveled;
        float progress=tick/(float)session.travelTicks;
        double fraction=Mth.smoothstep(progress);
        Vec3 point=session.start.lerp(session.position,fraction);
        Vec3 step=point.subtract(player.position());
        var level=player.serverLevel();
        var bounds=player.getBoundingBox().move(step);
        if(!level.noCollision(player,bounds)||level.noCollision(player,bounds.move(0,-.16,0))){
            stop(player);
            HudNotices.send(player,UiText.component("vant.keyboard_blocked"));
            return;
        }
        float turn=(float)Mth.smoothstep(Math.min(1,tick/(float)Math.min(10,session.travelTicks)));
        float align=(float)Mth.smoothstep(Mth.clamp((progress-.65f)/.35f,0,1));
        float heading=Mth.rotLerp(turn,session.initialYaw,session.travelYaw);
        move(player,point,Mth.rotLerp(align,heading,session.yaw));
    }

    private static void move(ServerPlayer player,Vec3 point,float yaw){
        player.setPos(point.x,point.y,point.z);
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(yaw);
        player.setYBodyRot(yaw);
        player.setYHeadRot(yaw);
        var packet=new CompoundTag();
        packet.putBoolean("KeyboardStep",true);
        packet.putDouble("X",point.x);
        packet.putDouble("Y",point.y);
        packet.putDouble("Z",point.z);
        packet.putFloat("Yaw",yaw);
        PacketDistributor.sendToPlayer(player,new Vant.View(packet));
    }

    private static void place(ServerPlayer player,Vec3 point,float yaw){
        player.connection.teleport(point.x,point.y,point.z,yaw,player.getXRot());
        player.setYBodyRot(yaw);
        player.setYHeadRot(yaw);
    }

    static boolean press(ServerPlayer player,BlockEntity terminal){
        var session=sessions(player.server).get(player.getUUID());
        if(session==null||session.terminal!=terminal||!session.typing)return false;
        long now=player.serverLevel().getGameTime();
        if(now-session.pressedAt<2)return false;
        session.pressedAt=now;
        session.taps++;
        broadcast(player,session,2,true);
        return true;
    }

    static void stop(ServerPlayer player,BlockEntity terminal){
        var session=sessions(player.server).get(player.getUUID());
        if(session!=null&&session.terminal==terminal)stop(player);
    }

    static void stop(ServerPlayer player){
        var session=sessions(player.server).remove(player.getUUID());
        if(session==null)return;
        if(!session.typing)player.connection.resetPosition();
        sendTarget(player,session.terminal,true);
        broadcast(player,session,0,false);
    }

    private static void sendTarget(ServerPlayer player,BlockEntity terminal,boolean cancel){
        var packet=new CompoundTag();
        packet.putLong("KeyboardTarget",terminal.getBlockPos().asLong());
        packet.putBoolean("KeyboardCancel",cancel);
        PacketDistributor.sendToPlayer(player,new Vant.View(packet));
    }

    private static void broadcast(ServerPlayer player,Session session,int stage,boolean press){
        var packet=new CompoundTag();
        packet.putUUID("KeyboardActor",player.getUUID());
        packet.putInt("Stage",stage);
        if(stage!=0){
            packet.putDouble("KeyX",session.keyboard.x);
            packet.putDouble("KeyY",session.keyboard.y);
            packet.putDouble("KeyZ",session.keyboard.z);
            packet.putDouble("SideX",session.side.x);
            packet.putDouble("SideZ",session.side.z);
        }
        if(press)packet.putInt("TapSide",session.taps%2==0?1:-1);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player,new Vant.View(packet));
    }
}
