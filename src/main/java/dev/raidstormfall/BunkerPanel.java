package dev.raidstormfall;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import io.netty.buffer.ByteBuf;

final class BunkerPanel {
    record Session(BlockPos module, BlockPos source, BunkerSystems.Kind kind, long expires, BunkerRepair.Puzzle puzzle,
                   boolean debug) {
        boolean practice() { return debug && module==null; }
    }
    record Request(String input) implements CustomPacketPayload {
        static final Type<Request> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"bunker_panel_input"));
        static final StreamCodec<ByteBuf,Request> CODEC=ByteBufCodecs.stringUtf8(256).map(Request::new,Request::input);
        @Override public Type<Request> type(){return TYPE;}
    }
    record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"bunker_panel_view"));
        static final StreamCodec<ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data);
        @Override public Type<View> type(){return TYPE;}
    }

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar=event.registrar("1");
        registrar.playToServer(Request.TYPE,Request.CODEC,(message,context)->
                context.enqueueWork(()->{if(context.player() instanceof ServerPlayer player) handle(player,message.input());}));
        registrar.playToClient(View.TYPE,View.CODEC,(message,context)->
                context.enqueueWork(()->BunkerPanelScreen.show(message.data())));
    }

    static void open(ServerPlayer player,BlockPos module,BunkerSystems.Kind kind) {
        if (!player.level().dimension().equals(Bunkers.KEY)) return;
        var data=BunkerSystems.get(player.server);
        var source=data.source(module);
        if (source==null) { hint(player,kind.voltage()==2?"module.unwired_high":"module.unwired"); return; }
        if (!data.available(module)) { hint(player,"module.unavailable"); return; }
        if (Terminals.charge(player.serverLevel(),source)==0 && kind!=BunkerSystems.Kind.ENERGY) { hint(player,"module.no_power"); return; }
        if (!Bunkers.ownsTerminal(player,source) && !(kind==BunkerSystems.Kind.CONTROL && access(player,source,"devices",true))) {
            hint(player,"module.denied"); return;
        }
        var session=new Session(module,source,kind,now(player)+6000,null,false);
        data.sessions().put(player.getUUID(),session);
        send(player,session,kind==BunkerSystems.Kind.CONTROL?help(kind):"","",true);
    }

    static void hint(ServerPlayer player,String key) { player.sendSystemMessage(UiText.component(key)); }
    static long now(ServerPlayer player) { return player.server.overworld().getGameTime(); }

    static void send(ServerPlayer player,Session session,String text,String status,boolean open) {
        send(player,session,text,status,open,"");
    }

    static void send(ServerPlayer player,Session session,String text,String status,boolean open,String command) {
        var tag=new CompoundTag();
        tag.putString("Kind",session.kind()==null?"repair":session.kind().id);
        tag.putString("Text",text);
        if(!command.isEmpty())tag.putString("Command",command);
        tag.putString("Status",status);
        tag.putBoolean("Open",open);
        if(session.puzzle()!=null)tag.putBoolean("Remote",RemoteBunkerRepair.opening(player,session));
        var style=profile(player).getCompound("Interface").getCompound("Current");
        tag.put("Style",style.copy());
        if (BunkerModuleViews.hasForm(session.kind())) tag.put("Form",BunkerModuleViews.snapshot(player,session));
        if (session.puzzle()!=null && dataSessionActive(player,session) && (session.practice()
                || BunkerSystems.get(player.server).device(session.module()).getBoolean("Broken"))) {
            tag.putString("Puzzle",session.puzzle().game.name());
            tag.put("Board",session.puzzle().board(now(player)));
        } else if(session.puzzle()!=null && !dataSessionActive(player,session)) {
            tag.putInt("Quality",session.puzzle().quality());
            tag.putBoolean("Practice",session.practice());
        }
        PacketDistributor.sendToPlayer(player,new View(tag));
    }

    static void repairTimeout(ServerPlayer player) {
        var tag=new CompoundTag();
        tag.putString("Kind","repair");
        tag.putBoolean("Timeout",true);
        PacketDistributor.sendToPlayer(player,new View(tag));
    }

    private static boolean dataSessionActive(ServerPlayer player,Session session) {
        return BunkerSystems.get(player.server).sessions().get(player.getUUID())==session;
    }

    private static void handle(ServerPlayer player,String raw) {
        var data=BunkerSystems.get(player.server);
        var session=data.sessions().get(player.getUUID());
        if (session==null || session.expires()<now(player) || !player.isAlive() || player.isSpectator() || Knockout.down(player)
                || session.debug() && !player.hasPermissions(2)) return;
        if (session.practice()) {
            BunkerRepair.answer(player,data,session,raw.strip());
            return;
        }
        if(session.puzzle()!=null&&RemoteBunkerRepair.active(player,session)){
            RemoteBunkerRepair.answer(player,data,session,raw.strip());
            return;
        }
        if(raw.strip().equals("@repair_cancel")){
            if(session.puzzle()!=null)data.sessions().remove(player.getUUID());
            return;
        }
        if (!player.level().dimension().equals(Bunkers.KEY) || !Terminals.near(player,session.module())
                || !session.source().equals(data.source(session.module()))) {
            rejectConsole(player,session,raw,"module.console_disconnected");
            return;
        }
        if (session.puzzle()!=null) {
            BunkerRepair.answer(player,data,session,raw.strip());
            return;
        }
        if (!(player.level().getBlockState(session.module()).getBlock() instanceof BunkerSystems.Module module)
                || module.kind!=session.kind() || !data.available(session.module())
                || Terminals.charge(player.serverLevel(),session.source())==0 && session.kind()!=BunkerSystems.Kind.ENERGY) {
            rejectConsole(player,session,raw,"module.console_unpowered");
            return;
        }
        if (!Bunkers.ownsTerminal(player,session.source()) && !(session.kind()==BunkerSystems.Kind.CONTROL
                && access(player,session.source(),"devices",false))) {
            rejectConsole(player,session,raw,"module.denied");
            return;
        }
        String[] parts=raw.strip().split("\\s+",2);
        String cmd=parts[0].toLowerCase(Locale.ROOT);
        String args=parts.length==2?parts[1]:"";
        String output;
        try {
            output=switch(session.kind()) {
                case ACCESS -> permissions(player,session,cmd,args);
                case ENERGY -> energyPolicy(player,session,cmd,args);
                case CONTROL -> control(player,session,cmd,args);
                case INTERFACE -> BunkerProfiles.style(player,cmd,args);
                case LOADOUT -> BunkerProfiles.loadout(player,cmd,args);
                case LAMP, ORE_SCANNER, LABORATORY -> "";
            };
        } catch (IllegalArgumentException ex) {
            output=session.kind()==BunkerSystems.Kind.CONTROL?UiText.text("module.console_invalid",cmd):help(session.kind());
        }
        String status="";
        if(BunkerModuleViews.hasForm(session.kind())) {
            if(output.equals(help(session.kind()))) status="module.form.invalid";
            else if(session.kind()==BunkerSystems.Kind.ACCESS) {
                for(var key:List.of("module.pda_code_unknown","module.pda_code_format","module.no_group","module.pass_issued"))
                    if(output.equals(UiText.text(key))) status=key;
            } else if(session.kind()==BunkerSystems.Kind.LOADOUT && output.equals(UiText.text("module.reserved_full")))
                status="module.reserved_full";
            output="";
        }
        send(player,session,output,status,false,session.kind()==BunkerSystems.Kind.CONTROL?raw.strip():"");
    }

    private static void rejectConsole(ServerPlayer player,Session session,String command,String key) {
        if(session.kind()==BunkerSystems.Kind.CONTROL) send(player,session,UiText.text(key),"",false,command.strip());
    }

    private static String help(BunkerSystems.Kind kind) {
        return switch(kind) {
            case ACCESS -> "help | list | log\nplayer <PIR-000-000> <terminal|devices|both> <always|once|minutes>\ngroup <member PDA code> <terminal|devices|both> <always|once|minutes>\nrevoke <id>";
            case CONTROL, ENERGY -> consoleHelp("");
            case INTERFACE -> "help | show\ncolor <hex> | contrast <0–100> | text <75–125> | buttons <75–125>\ncompact <on|off> | sound <on|off> | popup <on|off> | energy <on|off>\norder <comma-separated tabs> | hide <comma-separated tabs>\nprofile <save|load|delete|list> [name]";
            case LOADOUT -> "help | list | new <name> | select <name> | delete <name>\nadd <hotbar-slot> [count] | remove <item-id> | driver <id>\ncheck | reserve <hotbar-slot> [count] | claim";
            case LAMP, ORE_SCANNER, LABORATORY -> "";
        };
    }

    private static String consoleHelp(String topic) {
        return switch(topic.toLowerCase(Locale.ROOT)) {
            case "", "all" -> "help [power|devices|modes] | clear | log [1–48]"
                    +"\nstatus | power | cells | network | diagnostics | faults"
                    +"\ncircuit <low|medium|high> [status|on|off] | locate <id> | priorities"
                    +"\ndevices [all|on|off|broken|unpowered] | find <name or type>"
                    +"\ninspect <id> | service <id> | priority <id> [0–9]"
                    +"\non <id> | off <id> | toggle <id> | name <id> <label> | unname <id>"
                    +"\nheat [on|off|status] | lights [on|off|status] | shedding [on|off|status]"
                    +"\nmode <list|save|load|show|diff|delete|rename> [name]"
                    +"\nevents <filter> | note <text> | notes | veins [page|track <id>|stop]\n"+RemoteBunkerRepair.help();
            case "repair" -> RemoteBunkerRepair.help();
            case "power" -> "power — cell charge and failed-device load\nnetwork — connections by voltage"
                    +"\ncells | diagnostics | circuit <low|medium|high> [status|on|off]"
                    +"\nheat | lights | shedding: add on/off to change or status to inspect";
            case "devices" -> "devices [all|on|off|broken|unpowered] | find <name or type>"
                    +"\nfaults | inspect <id> | service <id> | locate <id> | priorities | priority <id> [0–9]"
                    +"\non <id> | off <id> | toggle <id> | name <id> <label> | unname <id>";
            case "modes" -> "mode list | mode show <name> | mode save <name>"
                    +"\nmode load <name> | mode diff <name> | mode delete <name> | mode rename <old> -> <new>";
            default -> "Unknown help topic. Type help.";
        };
    }

    private static String permissions(ServerPlayer player,Session session,String cmd,String args) {
        var data=BunkerSystems.get(player.server);
        var source=session.source();
        var station=data.station(source);
        var passes=station.getList("Passes",10);
        if (cmd.equals("log")) return history(station,24);
        if (cmd.equals("list")) {
            var out=new StringJoiner("\n");
            for (int i=0;i<passes.size();i++) {
                var pass=passes.getCompound(i);
                out.add(pass.getString("ID")+"  "+pass.getString("Name")+"  "+pass.getString("Right")
                        +"  "+pass.getString("Mode")+(pass.getBoolean("Used")?" (used)":""));
            }
            return out.toString();
        }
        if (cmd.equals("revoke")) {
            passes.removeIf(tag->tag instanceof CompoundTag pass && pass.getString("ID").equals(args));
            data.log(source,"pass_revoked",args);
            return permissions(player,session,"list","");
        }
        if (!cmd.equals("player") && !cmd.equals("group")) return help(session.kind());
        var fields=args.split("\\s+");
        if (fields.length!=3 || !Set.of("terminal","devices","both").contains(fields[1]) ) return help(session.kind());
        String code=PdaProfile.normalizeCallSign(fields[0]);
        if(code.isEmpty()) return UiText.text("module.pda_code_format");
        UUID target=PdaProfile.get(player).ownerOfCallSign(code);
        if(target==null) return UiText.text("module.pda_code_unknown");
        String mode=fields[2];
        long until=Set.of("always","once").contains(mode)?Long.MAX_VALUE:
                System.currentTimeMillis()+Math.clamp(Long.parseLong(mode),1,525600)*60_000L;
        passes.removeIf(tag->tag instanceof CompoundTag old && old.getLong("Until")<=System.currentTimeMillis());
        if(passes.size()>=48) return help(session.kind());
        var pass=new CompoundTag();
        String id=UUID.randomUUID().toString().substring(0,8);
        pass.putString("ID",id);
        pass.putUUID("Target",target);
        pass.putString("Name",code);
        if (cmd.equals("group")) {
            UUID group=PdaTeams.get(player.server).groupId(target);
            if(group==null) return UiText.component("module.no_group").getString();
            pass.putUUID("Group",group);
        }
        pass.putString("Right",fields[1]);
        pass.putString("Mode",mode);
        pass.putLong("Until",until);
        passes.add(pass);
        station.put("Passes",passes);
        data.log(source,"pass_issued",id+" "+code+" "+fields[1]);
        return UiText.text("module.pass_issued");
    }

    static boolean useDevice(ServerPlayer player,BlockPos pos,boolean opening) {
        if(!player.level().dimension().equals(Bunkers.KEY)) return true;
        var source=BunkerSystems.get(player.server).source(pos);
        return source==null || Bunkers.ownsTerminal(player,source) || access(player,source,"devices",opening);
    }

    static boolean protectedByAccess(ServerPlayer player,BlockPos source,boolean requirePower) {
        var data=BunkerSystems.get(player.server);
        return data.devices(source).stream().anyMatch(pos->(!requirePower||data.available(pos))
                && player.level().getBlockState(pos).getBlock() instanceof BunkerSystems.Module module
                && module.kind==BunkerSystems.Kind.ACCESS);
    }

    static boolean access(ServerPlayer player,BlockPos source,String right,boolean use) {
        var data=BunkerSystems.get(player.server);
        if (!player.level().dimension().equals(Bunkers.KEY) || Terminals.charge(player.serverLevel(),source)==0) return false;
        if (!protectedByAccess(player,source,true)) return false;
        var passes=data.station(source).getList("Passes",10);
        for (int i=0;i<passes.size();i++) {
            var pass=passes.getCompound(i);
            String permission=pass.getString("Right");
            if (pass.getLong("Until")<=System.currentTimeMillis() || !pass.hasUUID("Target")
                    || !permission.equals(right) && !permission.equals("both")) continue;
            var target=pass.getUUID("Target");
            boolean matches=pass.hasUUID("Group")
                    ? pass.getUUID("Group").equals(PdaTeams.get(player.server).groupId(player.getUUID()))
                    : target.equals(player.getUUID());
            if (!matches) continue;
            if (pass.getBoolean("Used")) {
                if (!use && right.equals("devices") && pass.hasUUID("UsedBy") && pass.getUUID("UsedBy").equals(player.getUUID())
                        && pass.getLong("UsedUntil")>=now(player)) return true;
                continue;
            }
            if (use) {
                if (pass.getString("Mode").equals("once")) {
                    pass.putBoolean("Used",true);
                    pass.putUUID("UsedBy",player.getUUID());
                    pass.putLong("UsedUntil",now(player)+6000);
                }
                data.log(source,"pass_used",pass.getString("ID")+" "+player.getGameProfile().getName()+" "+right);
            }
            return true;
        }
        return false;
    }

    private static String history(CompoundTag station,int limit) {
        var log=station.getList("History",8);
        var out=new StringJoiner("\n");
        for (int i=log.size()-1;i>=Math.max(0,log.size()-limit);i--) out.add(log.getString(i));
        return out.toString();
    }

    private static String energyPolicy(ServerPlayer player,Session session,String cmd,String args) {
        if(cmd.equals("status")&&args.isEmpty())return "";
        if(!cmd.equals("shedding")||!Set.of("on","off").contains(args))return help(session.kind());
        var data=BunkerSystems.get(player.server);
        var source=session.source();
        data.station(source).putBoolean("Shedding",args.equals("on"));
        if(args.equals("off"))data.devices(source).forEach(pos->data.device(pos).remove("Shed"));
        data.log(source,"shedding",args);
        return "";
    }

    private static String control(ServerPlayer player,Session session,String cmd,String args) {
        var data=BunkerSystems.get(player.server);
        var source=session.source();
        var station=data.station(source);
        var positions=data.devices(source);
        if(cmd.equals("help")) return consoleHelp(args);
        if(cmd.equals("repair")) return RemoteBunkerRepair.command(player,session,args,positions);
        if(cmd.equals("veins")) return OreScanner.journal(player,source,args);
        if(cmd.equals("power")) {
            int charge=Terminals.charge(player.serverLevel(),source);
            long failures=positions.stream().filter(pos->data.device(pos).getBoolean("Broken")).count();
            return energySummary(player,source)+"\nPower saving: "+(station.getBoolean("Shedding")?"ON":"OFF")
                    +"\nFailed-device drain: "+(3*failures)+"/min  ·  "+(charge==0?"No cell":"Cells: "+Terminals.cellCount(player.server,source));
        }
        if(cmd.equals("network")) {
            var out=new StringJoiner("\n");
            out.add("Terminal: "+BunkerSystems.label(source));
            String[] levels={"LOW","MEDIUM","HIGH"};
            for(int voltage=0;voltage<levels.length;voltage++){
                var connected=PowerCables.connectedDevices(player.serverLevel(),source,voltage,false);
                long count=positions.stream().filter(connected::contains).count();
                out.add(levels[voltage]+": "+count+" devices");
            }
            return out.toString();
        }
        if(cmd.equals("clear")) return "";
        if(cmd.equals("cells")){
            var bays=Terminals.cellCharges(player.serverLevel(),source);
            var out=new StringJoiner("\n");
            out.add(energySummary(player,source));
            for(int i=0;i<bays.length;i++)
                out.add((i+1)+"  ·  "+(bays[i]==0?"EMPTY":bays[i]+" / "+EnergyCell.CAPACITY));
            return out.toString();
        }
        if(cmd.equals("diagnostics")){
            var counts=new java.util.TreeMap<String,Integer>();
            for(var pos:positions)counts.merge(deviceState(player,source,pos,data),1,Integer::sum);
            var out=new StringJoiner("\n");
            out.add(energySummary(player,source));
            out.add("Devices: "+positions.size()+"  ·  Power saving: "+(station.getBoolean("Shedding")?"ON":"OFF"));
            counts.forEach((state,count)->out.add(state+": "+count));
            long next=positions.stream().filter(pos->data.device(pos).getBoolean("Broken"))
                    .mapToLong(pos->data.device(pos).getLong("Drain")).min().orElse(0);
            if(next>0)out.add("Next fault drain: "+Math.ceilDiv(Math.max(0,next-now(player)),20)+" s");
            return out.toString();
        }
        if(cmd.equals("circuit")){
            var fields=args.toLowerCase(Locale.ROOT).split("\\s+");
            int voltage=switch(fields[0]){case "low"->0;case "medium"->1;case "high"->2;default->-1;};
            String action=fields.length==1?"status":fields[1];
            if(voltage<0||fields.length>2||!Set.of("status","on","off").contains(action))
                return "Usage: circuit <low|medium|high> [status|on|off]";
            var wired=PowerCables.connectedDevices(player.serverLevel(),source,voltage,false);
            var out=new StringJoiner("\n");
            int count=0;
            for(int i=0;i<positions.size();i++){
                var pos=positions.get(i);
                if(!wired.contains(pos))continue;
                if(++count>128)continue;
                var row=data.device(pos);
                if(!action.equals("status")&&!pos.equals(session.module()))row.putBoolean("Off",action.equals("off"));
                out.add((i+1)+"  "+deviceName(player,pos,row)+"  "+deviceState(player,source,pos,data));
            }
            if(!action.equals("status"))data.log(source,"circuit_"+action,fields[0]);
            return count==0?"No connected devices at this voltage.":out.toString();
        }
        if(cmd.equals("priorities")){
            var sorted=new java.util.ArrayList<>(positions);
            sorted.sort(java.util.Comparator.<BlockPos>comparingInt(pos->data.device(pos).getInt("Priority")).reversed());
            var numbers=new java.util.HashMap<BlockPos,Integer>();
            for(int i=0;i<positions.size();i++)numbers.put(positions.get(i),i+1);
            var out=new StringJoiner("\n");
            sorted.stream().limit(128).forEach(pos->out.add(numbers.get(pos)+"  P"+data.device(pos).getInt("Priority")
                    +"  "+deviceName(player,pos,data.device(pos))));
            return positions.isEmpty()?"No connected devices.":out.toString();
        }
        if(cmd.equals("note")){
            if(args.isBlank()||args.length()>100)return "Usage: note <text, up to 100 characters>";
            data.log(source,"note",args.replace('\n',' ').replace('\r',' '));
            return "Note added.";
        }
        if(cmd.equals("notes")||cmd.equals("events")){
            if(cmd.equals("events")&&args.isBlank())return "Usage: events <filter>";
            var entries=station.getList("History",8);
            var out=new StringJoiner("\n");
            String query=cmd.equals("notes")?" note ":args.toLowerCase(Locale.ROOT);
            for(int i=entries.size()-1;i>=0;i--){
                String entry=entries.getString(i);
                if(entry.toLowerCase(Locale.ROOT).contains(query))out.add(entry);
            }
            return out.length()==0?"No matching entries.":out.toString();
        }
        if(cmd.equals("lights") || cmd.equals("heat")){
            boolean report=args.isEmpty()||args.equals("status");
            if(!report&&!Set.of("on","off").contains(args)) return help(session.kind());
            int connected=0, running=0;
            for(var pos:positions){
                var block=player.level().getBlockState(pos).getBlock();
                boolean matches=cmd.equals("heat")?block==PowerCables.HEATER.get():
                        block instanceof BunkerSystems.Module module && module.kind==BunkerSystems.Kind.LAMP;
                if(!matches)continue;
                connected++;
                if(!report) data.device(pos).putBoolean("Off",args.equals("off"));
                if(data.available(pos)&&Terminals.charge(player.serverLevel(),source)>0)running++;
            }
            if(!report)data.log(source,"manual_"+cmd,args);
            return (cmd.equals("heat")?"Heaters: ":"Lights: ")+running+" / "+connected+" running";
        }
        if (cmd.equals("log")) return history(station,args.isEmpty()?24:Math.clamp(Integer.parseInt(args),1,48));
        if (cmd.equals("shedding")) {
            if(args.isEmpty()||args.equals("status"))return "Power saving: "+(station.getBoolean("Shedding")?"ON":"OFF");
            if (!Set.of("on","off").contains(args)) return help(session.kind());
            station.putBoolean("Shedding",args.equals("on"));
            if(args.equals("off")) positions.forEach(pos->data.device(pos).remove("Shed"));
            data.log(source,"shedding",args);
        } else if (Set.of("on","off","toggle","priority","inspect","service","locate","name","unname").contains(cmd)) {
            var fields=args.split("\\s+",2);
            int number=Integer.parseInt(fields[0]);
            if(number<1||number>positions.size())return help(session.kind());
            BlockPos pos=positions.get(number-1);
            var row=data.device(pos);
            var title=deviceName(player,pos,row);
            if(cmd.equals("locate")){
                long distance=Math.round(player.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(pos)));
                return title+"  ·  "+BunkerSystems.label(pos)+"  ·  "+distance+" blocks from you";
            }
            if(cmd.equals("inspect")||cmd.equals("service")) {
                boolean broken=row.getBoolean("Broken");
                long until=Math.ceilDiv(Math.max(0,row.getLong(broken?"Drain":"Check")-now(player)),20);
                return title+"  "+BunkerSystems.label(pos)+"  ·  "+deviceState(player,source,pos,data)
                        +"\nPriority: "+row.getInt("Priority")+"  ·  Repair quality: "+row.getInt("Quality")+"%"
                        +(broken?"\nFailed-device drain: 3/min. Next drain in "+until+" s."
                                :"\nFailure chance: "+Math.clamp(row.getInt("Chance"),10,100)+"%. Next check in "+until+" s.");
            }
            if(cmd.equals("name")) {
                if(fields.length!=2||fields[1].isBlank()||fields[1].length()>32)return "Usage: name <id> <label, up to 32 characters>";
                row.putString("Label",fields[1]);
            } else if(cmd.equals("unname")) {
                row.remove("Label");
            } else if(cmd.equals("priority")&&fields.length==1) {
                return title+"  ·  Priority: "+row.getInt("Priority");
            } else {
                if(pos.equals(session.module()))return "This panel cannot switch itself off or change its own priority.";
                if(cmd.equals("priority")) row.putInt("Priority",Math.clamp(Integer.parseInt(fields[1]),0,9));
                else row.putBoolean("Off",cmd.equals("toggle")?!row.getBoolean("Off"):cmd.equals("off"));
            }
            data.log(source,"manual_"+cmd,BunkerSystems.label(pos));
            return deviceName(player,pos,row)+"  ·  "+deviceState(player,source,pos,data)+"  ·  P"+row.getInt("Priority");
        } else if (cmd.equals("mode")) {
            var fields=args.split("\\s+",2);
            var modes=station.getCompound("Modes");
            if (fields[0].equals("list")||fields[0].isEmpty())
                return modes.isEmpty()?"No saved modes.":String.join(", ",new TreeSet<>(modes.getAllKeys()));
            if(fields.length!=2)return consoleHelp("modes");
            if(fields[0].equals("rename")){
                var names=fields[1].split("\\s+->\\s+",2);
                if(names.length!=2||names[1].length()>30||!modes.contains(names[0])||modes.contains(names[1]))
                    return "Usage: mode rename <existing name> -> <unused name>";
                modes.put(names[1],modes.getCompound(names[0]));
                modes.remove(names[0]);
                station.put("Modes",modes);
                data.log(source,"mode_rename",fields[1]);
                return "Mode renamed: "+fields[1];
            }
            if(fields[1].length()>30)return "Mode names are limited to 30 characters.";
            if(fields[0].equals("show")||fields[0].equals("diff")){
                if(!modes.contains(fields[1]))return "Mode not found: "+fields[1];
                var settings=modes.getCompound(fields[1]);
                var out=new StringJoiner("\n").add(fields[1]);
                for(int i=0;i<positions.size();i++){
                    var pos=positions.get(i);
                    String key=Long.toString(pos.asLong());
                    if(!settings.contains(key))continue;
                    var row=data.device(pos);
                    if(fields[0].equals("diff")){
                        if(settings.getBoolean(key)!=row.getBoolean("Off"))
                            out.add((i+1)+"  "+deviceName(player,pos,row)+"  "+(row.getBoolean("Off")?"OFF":"ON")
                                    +" → "+(settings.getBoolean(key)?"OFF":"ON"));
                    } else out.add((i+1)+"  "+deviceName(player,pos,row)+"  "+(settings.getBoolean(key)?"OFF":"ON"));
                }
                return out.toString();
            }
            if (fields[0].equals("save") && (modes.size()<12 || modes.contains(fields[1]))) {
                var settings=new CompoundTag();
                for(var pos:positions) settings.putBoolean(Long.toString(pos.asLong()),data.device(pos).getBoolean("Off"));
                modes.put(fields[1],settings);
                station.put("Modes",modes);
            } else if(fields[0].equals("delete") && modes.contains(fields[1])) {
                modes.remove(fields[1]);
                station.put("Modes",modes);
            } else if (fields[0].equals("load") && modes.contains(fields[1])) {
                var settings=modes.getCompound(fields[1]);
                for(var pos:positions) if(!pos.equals(session.module()) && settings.contains(Long.toString(pos.asLong())))
                    data.device(pos).putBoolean("Off",settings.getBoolean(Long.toString(pos.asLong())));
            } else return help(session.kind());
            data.log(source,"mode_"+fields[0],fields[1]);
            return "Mode "+fields[0]+": "+fields[1];
        } else if (!Set.of("status","devices","broken","faults","find").contains(cmd)) {
            return "Unknown command: "+cmd+". Type help.";
        }
        String filter=cmd.equals("broken")||cmd.equals("faults")?"broken":
                cmd.equals("devices")&&!args.isEmpty()?args.toLowerCase(Locale.ROOT):"all";
        if(!Set.of("all","on","off","broken","unpowered").contains(filter))
            return "Usage: devices [all|on|off|broken|unpowered]";
        if(cmd.equals("find")&&args.isBlank())return "Usage: find <device name or type>";
        String query=cmd.equals("find")?args.toLowerCase(Locale.ROOT):"";
        var out=new StringJoiner("\n");
        if(cmd.equals("status"))out.add(energySummary(player,source));
        int matches=0;
        for(int i=0;i<positions.size();i++) {
            var pos=positions.get(i);
            var row=data.device(pos);
            String state=deviceState(player,source,pos,data);
            if(!filter.equals("all")&&!filter.equalsIgnoreCase(state)) continue;
            var block=player.level().getBlockState(pos).getBlock();
            String title=deviceName(player,pos,row);
            if(!(title+" "+net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block))
                    .toLowerCase(Locale.ROOT).contains(query))continue;
            if(matches++>=128)continue;
            String cost=row.getBoolean("Broken")?"3/min":block==PowerCables.HEATER.get()?"1/min":
                    block==PowerCables.LOCKER.get()?"5/use":block==Recycler.BLOCK.get()?"1/stack":
                    block==PowerCables.ENGINEERING.get()?"1/fast craft":"—";
            out.add((i+1)+"  "+title+"  "+BunkerSystems.label(pos)+"  "+state+"  "+cost+"  P"+row.getInt("Priority"));
        }
        if(matches==0)out.add("No matching devices.");
        if(matches>128)out.add("… "+(matches-128)+" more. Use find or a status filter.");
        return out.toString();
    }

    private static String energySummary(ServerPlayer player,BlockPos source) {
        return "Energy: "+Terminals.charge(player.serverLevel(),source)+" / "+Terminals.TOTAL_CHARGE
                +"  ·  "+UiText.text("heater.title")+": "+(Terminals.heating(player.server,source)?"ON":"OFF");
    }

    private static String deviceState(ServerPlayer player,BlockPos source,BlockPos pos,BunkerSystems data) {
        if(data.device(pos).getBoolean("Broken"))return "BROKEN";
        if(!data.available(pos))return "OFF";
        return Terminals.charge(player.serverLevel(),source)==0?"UNPOWERED":"ON";
    }

    static String deviceName(ServerPlayer player,BlockPos pos,CompoundTag row) {
        String block=player.level().getBlockState(pos).getBlock().getName().getString();
        String label=row.getString("Label");
        return label.isEmpty()?block:label+" ["+block+"]";
    }

    static CompoundTag profile(ServerPlayer player) { return PdaProfile.get(player).player(player); }
}
