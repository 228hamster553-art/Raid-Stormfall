package dev.raidfrontier;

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
    private static final double STEP=.14;
    private static final int REACH_TICKS=12;

    private TerminalKeyboard(){}

    private static final class Session {
        final BlockEntity terminal;
        final Runnable open;
        final Vec3 position,keyboard,side;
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
            double center=terminal instanceof Veot.Unit?.0625:.125;
            keyboard=Vec3.atCenterOf(pos).add(front.scale(.395)).add(side.scale(center)).add(0,-.214,0);
            position=new Vec3(pos.getX()+.5,player.getY(),pos.getZ()+.5).add(front.scale(1.02)).add(side.scale(center));
            yaw=facing.getOpposite().toYRot();
            deadline=player.serverLevel().getGameTime()+60;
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

        Vec3 offset=session.position.subtract(player.position());
        Vec3 horizontal=new Vec3(offset.x,0,offset.z);
        double distance=horizontal.length();
        if(session.reach==0){
            if(distance>.09){
                Vec3 step=horizontal.scale(Math.min(STEP,distance)/distance);
                var level=player.serverLevel();
                var bounds=player.getBoundingBox().move(step);
                if(!level.noCollision(player,bounds)||level.noCollision(player,bounds.move(0,-.16,0))){
                    stop(player);
                    HudNotices.send(player,UiText.component("vant.keyboard_blocked"));
                    return;
                }
                Vec3 point=player.position().add(step);
                float desired=(float)Math.toDegrees(Math.atan2(-step.x,step.z));
                place(player,point,player.getYRot()+Mth.clamp(Mth.wrapDegrees(desired-player.getYRot()),-24,24));
                return;
            }
            session.anchor=player.position();
            player.setDeltaMovement(Vec3.ZERO);
            session.turnFrom=player.getYRot();
            sendTarget(player,session.terminal,false);
            broadcast(player,session,1,false);
        }

        float turn=(float)Mth.smoothstep(++session.reach/(float)REACH_TICKS);
        float facing=Mth.rotLerp(turn,session.turnFrom,session.yaw);
        if(player.position().distanceToSqr(session.anchor)>1.0e-6
                ||Math.abs(Mth.wrapDegrees(facing-player.getYRot()))>.05f)place(player,session.anchor,facing);
        if(session.reach>=REACH_TICKS){
            session.typing=true;
            session.open.run();
            if(sessions(player.server).get(player.getUUID())==session)broadcast(player,session,2,false);
        }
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
        if(session.reach>0&&!session.typing)sendTarget(player,session.terminal,true);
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
