package dev.raidstormfall;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

final class RemoteBunkerRepair {
    private static final Map<MinecraftServer,Map<UUID,Queue>> QUEUES=new WeakHashMap<>();
    private static final Map<MinecraftServer,Map<UUID,Highlight>> HIGHLIGHTS=new WeakHashMap<>();
    private record Highlight(BlockPos source,List<BlockPos> targets,long until){}
    private static final class Queue {
        final BunkerPanel.Session console;
        final ArrayDeque<BlockPos> remaining;
        BunkerPanel.Session session;
        BlockPos target;
        int completed;
        Queue(BunkerPanel.Session console,List<BlockPos> targets){
            this.console=console;
            remaining=new ArrayDeque<>(targets);
        }
    }

    private RemoteBunkerRepair(){}

    private static Map<UUID,Queue> queues(MinecraftServer server){
        return QUEUES.computeIfAbsent(server,key->new HashMap<>());
    }

    private static Map<UUID,Highlight> highlights(MinecraftServer server){
        return HIGHLIGHTS.computeIfAbsent(server,key->new HashMap<>());
    }

    static ItemStack kit(ServerPlayer player){
        for(int i=0;i<player.getInventory().getContainerSize();i++){
            var stack=player.getInventory().getItem(i);
            if(stack.is(BunkerSystems.KIT.get()))return stack;
        }
        return ItemStack.EMPTY;
    }

    static String help(){
        return "repair list | repair mark [all|<id>|@group] | repair unmark\n"
                +"repair start [all|<id>|@group]\n"
                +"repair group list | show <name> | save <name> <id,id,...> | delete <name>";
    }

    static String command(ServerPlayer player,BunkerPanel.Session console,String input,List<BlockPos> positions){
        String[] parts=input.strip().split("\\s+",2);
        String sub=parts[0],args=parts.length<2?"":parts[1].strip();
        var data=BunkerSystems.get(player.server);
        var source=console.source();
        if(sub.equals("group"))return groups(player,data,source,args,positions);
        if(sub.equals("unmark")){
            highlights(player.server).remove(player.getUUID());
            markers(player,new long[0]);
            return UiText.text("module.remote.unmarked");
        }
        if(!List.of("list","mark","start").contains(sub))return help();
        List<BlockPos> selected=select(data.station(source),positions,args);
        if(selected==null)return UiText.text("module.remote.invalid_target");
        var broken=selected.stream().filter(pos->broken(player,data,source,pos)).toList();
        if(broken.isEmpty())return UiText.text("module.remote.none");
        if(sub.equals("list")){
            var lines=new StringJoiner("\n").add(UiText.text("module.remote.list",broken.size()));
            broken.stream().limit(128).forEach(pos->lines.add((positions.indexOf(pos)+1)+"  "
                    +BunkerPanel.deviceName(player,pos,data.device(pos))));
            return lines.toString();
        }
        if(sub.equals("mark")){
            highlights(player.server).put(player.getUUID(),new Highlight(source,broken,BunkerPanel.now(player)+20*60));
            return UiText.text("module.remote.marked",broken.size());
        }
        if(kit(player).isEmpty())return UiText.text("module.remote.kit");
        var queue=new Queue(console,broken);
        queues(player.server).put(player.getUUID(),queue);
        next(player,data,queue);
        return UiText.text("module.remote.started",broken.size());
    }

    private static String groups(ServerPlayer player,BunkerSystems data,BlockPos source,String input,List<BlockPos> positions){
        var terminal=data.station(source);
        var groups=terminal.getCompound("RepairGroups");
        var fields=input.split("\\s+",3);
        if(input.isBlank()||fields[0].equals("list")){
            return groups.isEmpty()?UiText.text("module.remote.no_groups"):
                    String.join(", ",new java.util.TreeSet<>(groups.getAllKeys()));
        }
        if(!Bunkers.ownsTerminal(player,source))return UiText.text("module.denied");
        if(fields.length<2||!fields[1].matches("[\\p{L}\\p{N}_-]{1,24}"))return help();
        String name=fields[1];
        if(fields[0].equals("show")&&groups.contains(name)){
            var ids=new StringJoiner(", ").add("@"+name);
            for(long value:groups.getLongArray(name)){
                int index=positions.indexOf(BlockPos.of(value));
                if(index>=0)ids.add(Integer.toString(index+1));
            }
            return ids.toString();
        }
        if(fields[0].equals("save")&&fields.length==3&&(groups.size()<64||groups.contains(name))){
            if(!fields[2].matches("[0-9,\\s]+"))return help();
            var set=select(terminal,positions,fields[2].replace(" ",""));
            if(set==null||set.isEmpty())return UiText.text("module.remote.invalid_target");
            groups.putLongArray(name,set.stream().mapToLong(BlockPos::asLong).toArray());
        }else if(fields[0].equals("delete")&&groups.contains(name))groups.remove(name);
        else return help();
        terminal.put("RepairGroups",groups);
        data.setDirty();
        return UiText.text("module.remote.group_updated",name);
    }

    private static List<BlockPos> select(CompoundTag terminal,List<BlockPos> positions,String input){
        if(input.isBlank()||input.equals("all"))return positions;
        var selected=new LinkedHashSet<BlockPos>();
        if(input.startsWith("@")){
            var groups=terminal.getCompound("RepairGroups");
            String name=input.substring(1);
            if(!groups.contains(name))return null;
            for(long packed:groups.getLongArray(name)){
                var pos=BlockPos.of(packed);
                if(positions.contains(pos))selected.add(pos);
            }
        }else{
            for(String raw:input.split(",")){
                int index=Integer.parseInt(raw.strip())-1;
                if(index<0||index>=positions.size())return null;
                selected.add(positions.get(index));
            }
        }
        return List.copyOf(selected);
    }

    private static boolean broken(ServerPlayer player,BunkerSystems data,BlockPos source,BlockPos target){
        return player.serverLevel().hasChunkAt(target)&&source.equals(data.source(target))&&data.device(target).getBoolean("Broken");
    }

    private static boolean atConsole(ServerPlayer player,BunkerSystems data,Queue queue){
        var module=queue.console.module();
        var source=queue.console.source();
        var level=player.serverLevel();
        return player.isAlive()&&!player.isSpectator()&&!Knockout.down(player)
                &&level.dimension().equals(Bunkers.KEY)&&Terminals.near(player,module)
                &&level.getBlockState(module).getBlock() instanceof BunkerSystems.Module control
                &&control.kind==BunkerSystems.Kind.CONTROL&&source.equals(data.source(module))
                &&data.available(module)&&Terminals.charge(level,source)>0
                &&(Bunkers.ownsTerminal(player,source)||BunkerPanel.access(player,source,"devices",false));
    }

    static boolean opening(ServerPlayer player,BunkerPanel.Session session){
        var queue=queues(player.server).get(player.getUUID());
        return queue!=null&&session.module()!=null&&session.module().equals(queue.target)
                &&(queue.session==null||queue.session==session);
    }

    static boolean active(ServerPlayer player,BunkerPanel.Session session){
        var queue=queues(player.server).get(player.getUUID());
        return queue!=null&&queue.session==session;
    }

    static void answer(ServerPlayer player,BunkerSystems data,BunkerPanel.Session session,String answer){
        var queue=queues(player.server).get(player.getUUID());
        if(!atConsole(player,data,queue)){
            finish(player,data,queue,"module.remote.disconnected",false);
            return;
        }
        if(answer.equals("@repair_cancel")){
            finish(player,data,queue,"module.remote.cancelled",true);
            return;
        }
        if(!broken(player,data,session.source(),session.module())){
            next(player,data,queue);
            return;
        }
        if(kit(player).isEmpty()){
            finish(player,data,queue,"module.remote.kit",true);
            return;
        }
        BunkerRepair.answer(player,data,session,answer);
    }

    private static void next(ServerPlayer player,BunkerSystems data,Queue queue){
        var source=queue.console.source();
        while(!queue.remaining.isEmpty()){
            var pos=queue.remaining.removeFirst();
            if(!broken(player,data,source,pos))continue;
            if(kit(player).isEmpty()){
                finish(player,data,queue,"module.remote.kit",true);
                return;
            }
            queue.target=pos;
            queue.session=null;
            queue.session=BunkerRepair.open(player,pos,source,new BunkerRepair.Puzzle(player.getRandom()),false);
            return;
        }
        finish(player,data,queue,"module.remote.done",true);
    }

    static void complete(ServerPlayer player,BunkerPanel.Session session){
        var queue=queues(player.server).get(player.getUUID());
        if(queue==null||queue.session!=session)return;
        queue.completed++;
        next(player,BunkerSystems.get(player.server),queue);
    }

    static boolean timeout(ServerPlayer player,BunkerPanel.Session session){
        var queue=queues(player.server).get(player.getUUID());
        if(queue==null||queue.session!=session)return false;
        // The power topology is rebuilt after expiry processing. Restore the console with the existing position.
        finish(player,BunkerSystems.get(player.server),queue,"module.remote.timeout",
                player.serverLevel().dimension().equals(Bunkers.KEY)&&Terminals.near(player,queue.console.module()));
        return true;
    }

    private static void finish(ServerPlayer player,BunkerSystems data,Queue queue,String key,boolean returnToConsole){
        queues(player.server).remove(player.getUUID());
        data.sessions().remove(player.getUUID());
        String message=UiText.text(key,queue.completed);
        if(!returnToConsole){
            BunkerPanel.repairTimeout(player);
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(message));
            return;
        }
        var original=queue.console;
        var console=new BunkerPanel.Session(original.module(),original.source(),original.kind(),BunkerPanel.now(player)+6000,null,false);
        data.sessions().put(player.getUUID(),console);
        BunkerPanel.send(player,console,message+"\n"+help(),"",true);
    }

    private static void markers(ServerPlayer player,long[] positions){
        var tag=new CompoundTag();
        tag.putLongArray("RepairMarks",positions);
        PacketDistributor.sendToPlayer(player,new BunkerPanel.View(tag));
    }

    static void tick(MinecraftServer server){
        long now=server.overworld().getGameTime();
        if(now%10!=0)return;
        var data=BunkerSystems.get(server);
        var online=server.getPlayerList();
        queues(server).entrySet().removeIf(entry->online.getPlayer(entry.getKey())==null
                ||data.sessions().get(entry.getKey())!=entry.getValue().session);
        for(var entry:List.copyOf(queues(server).entrySet())){
            var player=online.getPlayer(entry.getKey());
            if(!atConsole(player,data,entry.getValue()))finish(player,data,entry.getValue(),"module.remote.disconnected",false);
        }
        highlights(server).entrySet().removeIf(entry->{
            var player=online.getPlayer(entry.getKey());
            var mark=entry.getValue();
            if(player==null||now>=mark.until||!player.level().dimension().equals(Bunkers.KEY))return true;
            var targets=mark.targets.stream().filter(pos->broken(player,data,mark.source,pos)
                    &&pos.closerToCenterThan(player.position(),96))
                    .sorted(java.util.Comparator.comparingDouble(pos->pos.distToCenterSqr(player.getX(),player.getY(),player.getZ())))
                    .limit(128).mapToLong(BlockPos::asLong).toArray();
            markers(player,targets);
            return false;
        });
    }
}

