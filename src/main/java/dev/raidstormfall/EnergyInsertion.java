package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class EnergyInsertion {
    static final int WIDTH=330, HEIGHT=208, POUCH_RIGHT=94, GATE_TOP=70, BAY_TOP=146, BAY_BOTTOM=190;
    static final int WALL=8, MOUTH=13, LANE=18;
    private static final Map<MinecraftServer,Map<UUID,Session>> SESSIONS=new WeakHashMap<>();

    record Move(long id,int operation,int slot,int x,int y) implements CustomPacketPayload {
        static final Type<Move> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"cell_insertion_move"));
        static final StreamCodec<io.netty.buffer.ByteBuf,Move> CODEC=StreamCodec.composite(
                ByteBufCodecs.VAR_LONG,Move::id,ByteBufCodecs.VAR_INT,Move::operation,
                ByteBufCodecs.VAR_INT,Move::slot,ByteBufCodecs.VAR_INT,Move::x,ByteBufCodecs.VAR_INT,Move::y,Move::new);
        @Override public Type<Move> type(){return TYPE;}
    }

    record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"cell_insertion_view"));
        static final StreamCodec<io.netty.buffer.ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data);
        @Override public Type<View> type(){return TYPE;}
    }

    private static final class Session {
        final long id,expires;
        final BlockPos terminal;
        final boolean scanner;
        int slot=-1,x,y,bay=-1,depth,steps,maxOffset,maxJump,wallLoss;
        boolean contact;
        long start;
        ItemStack cell=ItemStack.EMPTY;
        Session(long id,long expires,BlockPos terminal,boolean scanner){this.id=id;this.expires=expires;this.terminal=terminal;this.scanner=scanner;}
    }

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar=event.registrar("1");
        registrar.playToServer(Move.TYPE,Move.CODEC,(move,context)->context.enqueueWork(()->{
            if(context.player() instanceof ServerPlayer player)handle(player,move);
        }));
        registrar.playToClient(View.TYPE,View.CODEC,(view,context)->context.enqueueWork(()->EnergyInsertionScreen.show(view.data())));
    }

    static int center(int bay,boolean scanner){return scanner?212:123+bay*59;}
    static int nearest(int x,boolean scanner){return scanner?0:Math.clamp(Math.floorDiv(x-94,59),0,Terminals.CELL_BAYS-1);}

    private static int[] bays(ServerPlayer player,BlockPos pos,boolean scanner){
        return scanner?OreScanner.bays(player,pos):Terminals.insertionBays(player,pos);
    }

    static void openScanner(ServerPlayer player,BlockPos pos){ open(player,pos,true); }

    static void open(ServerPlayer player,BlockPos pos) { open(player,pos,false); }

    private static void open(ServerPlayer player,BlockPos pos,boolean scanner) {
        int[] bays=bays(player,pos,scanner);
        if(bays.length==0){BunkerPanel.hint(player,scanner?"ore_scan.disconnected":"module.denied");return;}
        player.closeContainer();
        var session=new Session(player.getRandom().nextLong(),BunkerPanel.now(player)+6000,pos.immutable(),scanner);
        SESSIONS.computeIfAbsent(player.server,key->new HashMap<>()).put(player.getUUID(),session);
        send(player,session,bays,true,"",0,0);
    }

    static void logout(ServerPlayer player){
        var sessions=SESSIONS.get(player.server);
        if(sessions!=null)sessions.remove(player.getUUID());
    }

    private static void handle(ServerPlayer player,Move move) {
        var sessions=SESSIONS.get(player.server);
        var session=sessions==null?null:sessions.get(player.getUUID());
        if(session==null||session.id!=move.id()||BunkerPanel.now(player)>session.expires)return;
        if(move.operation()==3){sessions.remove(player.getUUID());return;}
        if(Knockout.down(player))return;
        if(move.operation()==2&&ToxinIllness.interrupt(player)){
            session.slot=-1;
            send(player,session,bays(player,session.terminal,session.scanner),false,"interrupted",0,0);
            return;
        }
        if(session.scanner){
            if(!OreScanner.exists(player,session.terminal))return;
        }else if(!player.isAlive()||player.isSpectator()||!Terminals.near(player,session.terminal)
                ||!Bunkers.ownsTerminal(player,session.terminal))return;
        if(move.x()<0||move.x()>=WIDTH||move.y()<0||move.y()>=HEIGHT)return;
        if(move.operation()==0){
            if(move.slot()<0||move.slot()>=36||move.x()>=POUCH_RIGHT)return;
            var cell=player.getInventory().getItem(move.slot());
            if(!EnergyCell.isCell(cell))return;
            session.slot=move.slot();
            session.cell=cell;
            session.x=move.x();
            session.y=move.y();
            session.bay=-1;
            session.wallLoss=0;
            session.contact=false;
            session.maxOffset=0;
            session.maxJump=0;
            session.steps=0;
            session.depth=0;
            session.start=BunkerPanel.now(player);
        } else if((move.operation()==1||move.operation()==2)&&session.slot==move.slot()&&session.slot>=0){
            sample(session,move.x(),move.y());
            if(move.operation()==2)finish(player,session);
        }
    }

    private static void sample(Session session,int x,int y){
        if(y<GATE_TOP) {
            session.bay=-1;
            session.contact=false;
        } else if(session.bay<0&&session.y<GATE_TOP&&x>=POUCH_RIGHT&&y<=GATE_TOP+16) {
            int bay=nearest(x,session.scanner);
            int entryX=session.x+(x-session.x)*(GATE_TOP-session.y)/(y-session.y);
            if(Math.abs(entryX-center(bay,session.scanner))<=MOUTH&&Math.abs(x-center(bay,session.scanner))<=LANE){
                session.bay=bay;
                session.depth=y;
                session.steps=1;
            }
        }
        if(session.bay>=0) {
            int offset=Math.abs(x-center(session.bay,session.scanner));
            boolean touching=offset>=WALL;
            if(touching&&!session.contact)session.wallLoss+=8;
            if(touching&&y>session.depth)session.wallLoss+=Math.max(1,(y-session.depth)/8);
            session.contact=touching;
            session.maxOffset=Math.max(session.maxOffset,offset);
            if(offset>LANE||x<POUCH_RIGHT){
                // Only a new approach through the upper opening can re-arm this drag.
                session.bay=-1;
            } else if(session.y>=GATE_TOP){
                session.maxJump=Math.max(session.maxJump,Math.max(Math.abs(y-session.y),Math.abs(x-session.x)));
                if(y>session.depth){session.depth=y;session.steps++;}
            }
        }
        session.x=x;
        session.y=y;
    }

    private static void finish(ServerPlayer player,Session session) {
        int bay=nearest(session.x,session.scanner);
        int[] bays=bays(player,session.terminal,session.scanner);
        if(bays.length==0)return;
        int slot=session.slot;
        session.slot=-1;
        if(session.y<BAY_TOP||session.y>=BAY_BOTTOM){
            send(player,session,bays,false,"missed",0,0);
            return;
        }
        if(session.x<POUCH_RIGHT||session.bay!=bay||Math.abs(session.x-center(bay,session.scanner))>MOUTH||session.steps<3){
            send(player,session,bays,false,"top_only",0,0);
            return;
        }
        if(bays[bay]>0){send(player,session,bays,false,"occupied",0,0);return;}
        if(player.getInventory().getItem(slot)!=session.cell){
            send(player,session,bays,false,"inventory_changed",0,0);
            return;
        }
        long elapsed=BunkerPanel.now(player)-session.start;
        int penalty=(int)Math.max(0,9-elapsed)
                + Math.min(36,session.wallLoss)
                + Math.min(16,Math.max(0,session.maxJump-24)/2)
                + Math.min(18,Math.max(0,session.maxOffset-8))
                + Math.max(0,4-session.steps)*4;
        penalty+=Math.max(0,Math.abs(session.x-center(bay,session.scanner))-6)*2;
        int quality=Math.clamp(100-penalty,35,100);
        int charge=session.scanner?OreScanner.insert(player,session.terminal,slot,quality)
                :Terminals.insertCell(player,session.terminal,slot,bay,quality);
        String status=charge>0?"inserted":"inventory_changed";
        send(player,session,bays(player,session.terminal,session.scanner),false,status,quality,Math.max(0,charge));
    }

    private static void send(ServerPlayer player,Session session,int[] bays,boolean open,String status,int quality,int charge) {
        var tag=new CompoundTag();
        tag.putLong("Id",session.id);
        tag.putBoolean("Scanner",session.scanner);
        tag.putBoolean("Open",open);
        tag.putIntArray("Bays",bays);
        tag.putString("Status",status);
        tag.putInt("Quality",quality);
        tag.putInt("Charge",charge);
        var inventory=new ListTag();
        for(int i=0;i<36;i++){
            var stack=player.getInventory().getItem(i);
            if(!EnergyCell.isCell(stack))continue;
            var row=new CompoundTag();
            row.putInt("Slot",i);
            row.putInt("Charge",EnergyCell.CAPACITY-stack.getDamageValue());
            inventory.add(row);
        }
        tag.put("Inventory",inventory);
        PacketDistributor.sendToPlayer(player,new View(tag));
    }

    private EnergyInsertion(){}
}
