package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.network.PacketDistributor;

final class VbotCellFit {
    static final int UP=1, DOWN=2, LEFT=4, RIGHT=8, PUSH=16;
    static final double START=-.055, ENTRY=.05, SEATED=.272;
    private static final double TOLERANCE=.016, STEP=.0045;
    private final Map<UUID,Session> sessions=new HashMap<>();

    static final class Motion {
        double x,y,z=START;
        Motion(double x,double y){this.x=x;this.y=y;}
        boolean step(int keys){
            double dx=((keys&RIGHT)!=0?STEP:0)-((keys&LEFT)!=0?STEP:0);
            double dy=((keys&UP)!=0?STEP:0)-((keys&DOWN)!=0?STEP:0);
            double limit=z>=ENTRY?TOLERANCE:.09;
            boolean hit=z>=ENTRY&&(Math.abs(x+dx)>limit||Math.abs(y+dy)>limit);
            x=Math.clamp(x+dx,-limit,limit);
            y=Math.clamp(y+dy,-limit,limit);
            if((keys&PUSH)!=0){
                double next=Math.min(SEATED,z+.014);
                if(next>=ENTRY&&(Math.abs(x)>TOLERANCE||Math.abs(y)>TOLERANCE)){
                    z=Math.min(next,ENTRY-.001);
                    return true;
                }
                z=next;
            }
            return hit;
        }
    }

    private static final class Session {
        final net.minecraft.world.level.block.entity.BlockEntity terminal;
        final int slot;
        final InteractionHand hand;
        final ItemStack cell;
        final long token;
        final Motion motion;
        long lastInput, nextImpact;
        int keys;

        Session(ServerPlayer player,net.minecraft.world.level.block.entity.BlockEntity terminal,int slot,InteractionHand hand,ItemStack cell){
            this.terminal=terminal;this.slot=slot;this.hand=hand;this.cell=cell;
            token=player.getRandom().nextLong();
            lastInput=player.serverLevel().getGameTime();
            motion=new Motion(Math.copySign(.034,player.getRandom().nextBoolean()?1:-1),.027);
        }
    }

    boolean active(ServerPlayer player){return sessions.containsKey(player.getUUID());}

    private boolean busy(net.minecraft.world.level.block.entity.BlockEntity terminal){return sessions.values().stream().anyMatch(session->session.terminal==terminal);}

    boolean begin(ServerPlayer player,Vant.Machine terminal,InteractionHand hand,ItemStack held){
        return begin(player,terminal,0,hand,held);
    }

    boolean begin(ServerPlayer player,net.minecraft.world.level.block.entity.BlockEntity terminal,int slot,InteractionHand hand,ItemStack held){
        if(busy(terminal)||active(player)||!cell(terminal,slot).isEmpty())return false;
        var session=new Session(player,terminal,slot,hand,held);
        sessions.put(player.getUUID(),session);
        if(terminal instanceof Vant.Machine machine)machine.touch();
        send(player,session,true,false);
        broadcast(player,session,false);
        return true;
    }

    static ItemStack cell(net.minecraft.world.level.block.entity.BlockEntity terminal,int slot){
        if(terminal instanceof Vant.Machine machine)return machine.cell;
        if(terminal instanceof EnergyStorage.Unit storage&&slot>=0&&slot<EnergyStorage.SLOTS)return storage.cell(slot);
        if(terminal instanceof PhysicalRecycler.Unit recycler&&slot>=0&&slot<PhysicalRecycler.SLOTS)return recycler.cell(slot);
        return ItemStack.EMPTY;
    }

    void input(ServerPlayer player,CompoundTag request){
        var session=sessions.get(player.getUUID());
        if(session==null||session.token!=request.getLong("FitToken"))return;
        if(request.getBoolean("Cancel")){end(player,session);return;}
        session.keys=request.getInt("Keys")&31;
        session.lastInput=player.serverLevel().getGameTime();
    }

    void tick(ServerPlayer player){
        var session=sessions.get(player.getUUID());
        if(session==null)return;
        long now=player.serverLevel().getGameTime();
        var terminal=session.terminal;
        if(terminal.isRemoved()||terminal.getLevel()!=player.serverLevel()||!player.isAlive()||player.isSpectator()
                ||Knockout.down(player)||!terminal.getBlockPos().closerToCenterThan(player.position(),4)
                ||player.getItemInHand(session.hand)!=session.cell||!EnergyCell.isCell(session.cell)
                ||!cell(terminal,session.slot).isEmpty()||now-session.lastInput>30){
            end(player,session);return;
        }
        if(session.keys!=0&&terminal instanceof Vant.Machine machine)machine.touch();
        boolean hit=session.motion.step(session.keys);
        if(hit&&now>=session.nextImpact){
            session.nextImpact=now+9;
            int damage=session.cell.getDamageValue()+2;
            player.serverLevel().playSound(null,terminal.getBlockPos(),SoundEvents.CHAIN_HIT,SoundSource.BLOCKS,.38f,1.25f);
            if(damage>=EnergyCell.CAPACITY){
                session.cell.shrink(1);
                end(player,session);
                return;
            }
            session.cell.setDamageValue(damage);
        }
        if(session.motion.z>=SEATED){
            if(terminal instanceof Vant.Machine machine)machine.seatCell(player,session.cell);
            else if(terminal instanceof EnergyStorage.Unit storage)storage.seat(player,session.slot,session.cell);
            else if(terminal instanceof PhysicalRecycler.Unit recycler)recycler.seat(player,session.slot,session.cell);
            end(player,session);
        }else if(now%2==0){
            send(player,session,false,false);
            if(session.keys!=0||now%10==0)broadcast(player,session,false);
        }
    }

    void logout(ServerPlayer player){
        var session=sessions.remove(player.getUUID());
        if(session!=null)broadcast(player,session,true);
    }

    private void end(ServerPlayer player,Session session){
        sessions.remove(player.getUUID());
        send(player,session,false,true);
        broadcast(player,session,true);
    }

    private static void broadcast(ServerPlayer operator,Session session,boolean end){
        if(!(session.terminal.getLevel() instanceof ServerLevel level))return;
        var pos=session.terminal.getBlockPos();
        var data=new CompoundTag();
        data.putBoolean("CellFitObserver",true);
        data.putInt("Slot",session.slot);
        data.putBoolean("End",end);
        data.putLong("Pos",pos.asLong());
        data.putLong("FitToken",session.token);
        if(!end){
            data.putUUID("Operator",operator.getUUID());
            data.putBoolean("Offhand",session.hand==InteractionHand.OFF_HAND);
        }
        data.putDouble("X",session.motion.x);
        data.putDouble("Y",session.motion.y);
        data.putDouble("Z",session.motion.z);
        PacketDistributor.sendToPlayersNear(level,operator,pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5,32,new Vant.View(data));
    }

    private static void send(ServerPlayer player,Session session,boolean start,boolean end){
        var data=new CompoundTag();
        data.putBoolean("CellFit",true);
        data.putBoolean("Start",start);
        data.putBoolean("End",end);
        data.putLong("FitToken",session.token);
        if(start){
            data.putLong("Pos",session.terminal.getBlockPos().asLong());
            data.putInt("Slot",session.slot);
            data.putBoolean("Offhand",session.hand==InteractionHand.OFF_HAND);
        }
        data.putDouble("X",session.motion.x);
        data.putDouble("Y",session.motion.y);
        data.putDouble("Z",session.motion.z);
        PacketDistributor.sendToPlayer(player,new Vant.View(data));
    }
}
