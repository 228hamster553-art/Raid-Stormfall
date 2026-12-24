package dev.raidstormfall;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class FieldTerminal extends SavedData {
    static final int MAX_CHANNEL = 5000;
    static final int DESKTOP_WIDTH=420, DESKTOP_HEIGHT=266, ICON_WIDTH=80, ICON_HEIGHT=55;
    private static final int ICON_X_MAX=DESKTOP_WIDTH-ICON_WIDTH-3, ICON_Y_MAX=DESKTOP_HEIGHT-ICON_HEIGHT-13;
    private static final long YEAR_TICKS = 100L * 24_000;
    private static final int RADIO_RANGE = 1000;
    private static final int GLOBAL_COOLDOWN = 15 * 60 * 20;
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final Factory<FieldTerminal> FACTORY = new Factory<>(FieldTerminal::new, FieldTerminal::load, null);
    private final CompoundTag players = new CompoundTag();
    private final Map<UUID, Link> links = new HashMap<>();
    private final Map<UUID, Long> armed = new HashMap<>();
    private final Map<UUID, Peer> peers = new HashMap<>();
    private final Map<UUID, Hound> hounds = new HashMap<>();
    private final Map<UUID, CompoundTag> visuals = new HashMap<>();
    private final Map<net.minecraft.server.level.ServerLevel,ListTag> lastCables=new HashMap<>();

    private static final class Peer {
        final UUID target;
        final boolean down;
        final String pin;
        boolean access;
        int guesses;
        final ListTag hints = new ListTag();

        Peer(ServerPlayer target, boolean down){
            this.target=target.getUUID();
            this.down=down;
            pin=Integer.toString(100+target.getRandom().nextInt(900));
        }
    }

    private static final class Hound {
        final long raid;
        final int pin;
        final ListTag traces = new ListTag();
        long seed, trackedAt;
        int stage, entity;
        UUID target;

        Hound(ServerPlayer player, long raid){
            this.raid=raid;
            seed=player.getRandom().nextLong();
            pin=100+player.getRandom().nextInt(900);
        }
    }

    private record Link(net.minecraft.server.level.ServerLevel level,BlockPos terminal,net.minecraft.core.Direction side) {}

    static FieldTerminal get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_vpft");
    }

    private static FieldTerminal load(CompoundTag tag, HolderLookup.Provider access) {
        var data = new FieldTerminal();
        data.players.merge(tag.getCompound("Players"));
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider access) {
        tag.put("Players", players.copy());
        return tag;
    }

    private CompoundTag profile(ServerPlayer player) {
        var profile=VantWorkspace.branch(players,player.getStringUUID());
        if(profile.contains("Files",Tag.TAG_COMPOUND)){
            var legacy=profile.getCompound("Files");
            for(String id:legacy.getAllKeys()){
                var file=legacy.getCompound(id).copy();
                file.remove("Parent");
                file.putString("Id",id);
                var folder=VantWorkspace.branch(profile,deviceFolder(file.getString("Kind")));
                if(!folder.contains(id))folder.put(id,file);
            }
            profile.remove("Files");
            setDirty();
        }
        if(profile.contains("IconLayout",Tag.TAG_COMPOUND)&&profile.getInt("IconLayoutWidth")!=DESKTOP_WIDTH){
            var layout=profile.getCompound("IconLayout");
            for(String key:layout.getAllKeys()){
                int[] old=layout.getIntArray(key);
                if(old.length!=2)continue;
                int x=3+Math.round((Math.clamp(old[0],3,385)-3)*(ICON_X_MAX-3)/382f);
                int y=23+Math.round((Math.clamp(old[1],23,208)-23)*(ICON_Y_MAX-23)/185f);
                layout.putIntArray(key,new int[]{x,y});
            }
            profile.putInt("IconLayoutWidth",DESKTOP_WIDTH);
            setDirty();
        }
        return profile;
    }

    static boolean ready(ServerPlayer player) {
        var profile = get(player.server).profile(player);
        return !profile.getString("Name").isEmpty() && !profile.getBoolean("Rename");
    }

    static Component name(ServerPlayer player) {
        String name = get(player.server).profile(player).getString("Name");
        return name.isEmpty() ? null : Component.literal(name);
    }

    static void login(ServerPlayer player) {
        if (!ready(player)) get(player.server).send(player, true, "");
    }

    static void requireIdentity(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent event){
        if(event.getEntity() instanceof ServerPlayer player && !ready(player) && event instanceof net.neoforged.bus.api.ICancellableEvent cancellable){
            cancellable.setCanceled(true);
            get(player.server).send(player,true,"");
        }
    }

    static void logout(ServerPlayer player) {
        get(player.server).links.remove(player.getUUID());
        get(player.server).armed.remove(player.getUUID());
        var state=get(player.server);
        state.peers.entrySet().removeIf(entry->entry.getKey().equals(player.getUUID())||entry.getValue().target.equals(player.getUUID()));
        state.hounds.remove(player.getUUID());
        state.visuals.remove(player.getUUID());
    }

    static void tick(MinecraftServer server) {
        var state = get(server);
        state.peers.entrySet().removeIf(entry -> {
            var player=server.getPlayerList().getPlayer(entry.getKey());
            return player==null||state.peer(player,entry.getValue())==null;
        });
        state.links.entrySet().removeIf(entry -> {
            var player = server.getPlayerList().getPlayer(entry.getKey());
            return player == null || state.link(player) == null;
        });
        long time=server.overworld().getGameTime();
        if(time%5==0){
            state.fieldEffects(server,time);
            state.syncCables(server,time);
        }
        if (time % 20 != 0) return;
        for (var player : server.getPlayerList().getPlayers()) {
            var profile = state.profile(player);
            if (player.isAlive() && !player.isSpectator() && profile.contains("Age")) {
                profile.putLong("Lived", profile.getLong("Lived") + 20);
                state.setDirty();
            }
        }
    }

    private void syncCables(MinecraftServer server,long time){
        var levels=new HashMap<net.minecraft.server.level.ServerLevel,ListTag>();
        var players=server.getPlayerList();
        for(var entry:links.entrySet()){
            var wearer=players.getPlayer(entry.getKey());
            if(wearer==null)continue;
            var link=entry.getValue();
            var cable=new CompoundTag();
            cable.putInt("Wearer",wearer.getId());
            cable.putLong("Block",link.terminal().asLong());
            cable.putInt("Face",link.side().get3DDataValue());
            levels.computeIfAbsent(link.level(),level->new ListTag()).add(cable);
        }
        for(var entry:peers.entrySet()){
            var wearer=players.getPlayer(entry.getKey());
            var target=players.getPlayer(entry.getValue().target);
            if(wearer==null||target==null)continue;
            var cable=new CompoundTag();
            cable.putInt("Wearer",wearer.getId());
            cable.putInt("Target",target.getId());
            levels.computeIfAbsent(wearer.serverLevel(),level->new ListTag()).add(cable);
        }
        for(var level:server.getAllLevels()){
            var next=levels.get(level);
            var prior=next==null?lastCables.remove(level):lastCables.put(level,next);
            if(next==null&&prior==null||next!=null&&next.equals(prior)&&time%20!=0)continue;
            var packet=new CompoundTag();
            packet.putString("CableLevel",level.dimension().location().toString());
            packet.put("Cables",next==null?new ListTag():next);
            PacketDistributor.sendToPlayersInDimension(level,new View(packet));
        }
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("raididentity").requires(source -> source.hasPermission(2))
                .then(Commands.literal("rename").then(Commands.argument("player", EntityArgument.player()).executes(context -> {
                    var player = EntityArgument.getPlayer(context, "player");
                    var data = get(player.server);
                    var profile = data.profile(player);
                    profile.putBoolean("Rename", true);
                    data.setDirty();
                    data.send(player, true, "");
                    context.getSource().sendSuccess(() -> UiText.component("vpft.rename_requested",
                            player.getGameProfile().getName()), false);
                    return 1;
                }))));
    }

    private static String key(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private String register(ServerPlayer player, CompoundTag request) {
        if (ready(player)) return "already";
        if(request.getString("Name").length()>96)return "bad_name";
        String display = Normalizer.normalize(request.getString("Name"), Normalizer.Form.NFKC).strip().replaceAll(" +", " ");
        if (!display.matches("[\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} '\\-]{1,23}")) return "bad_name";
        String key = key(display);
        for (String id : players.getAllKeys()) {
            if (!id.equals(player.getStringUUID()) && key.equals(players.getCompound(id).getString("NameKey"))) return "name_taken";
        }
        var profile = profile(player);
        if (!profile.contains("Age")) {
            int age = request.getInt("Age");
            if (age < 15 || age > 40) return "bad_age";
            profile.putInt("Age", age);
            profile.putString("Code", nextCode(player));
        }
        profile.putString("Name", display);
        profile.putString("NameKey", key);
        profile.remove("Rename");
        setDirty();
        player.refreshDisplayName();
        player.refreshTabListName();
        return "";
    }

    private String nextCode(ServerPlayer player) {
        while (true) {
            var code = new StringBuilder("VPC-");
            for (int i = 0; i < 6; i++) {
                if (i == 3) code.append('-');
                code.append(ALPHABET.charAt(player.getRandom().nextInt(ALPHABET.length())));
            }
            String value = code.toString();
            if (players.getAllKeys().stream().noneMatch(id -> value.equals(players.getCompound(id).getString("Code")))) return value;
        }
    }

    private static int channel(CompoundTag profile) {
        return profile.contains("Channel") ? profile.getInt("Channel") : 2900;
    }

    static boolean hasFirmware(ServerPlayer player, String id){
        return firmware(get(player.server).profile(player),id);
    }

    static String code(ServerPlayer player){
        return get(player.server).profile(player).getString("Code");
    }

    private static boolean firmware(CompoundTag profile, String id) {
        return profile.getCompound("Firmware").contains(id);
    }

    private static void displayPort(ServerPlayer player,boolean active){
        var packet=new CompoundTag();
        packet.putBoolean("ShowPort",active);
        PacketDistributor.sendToPlayer(player,new View(packet));
    }

    static void usePort(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND) return;
        var state = get(player.server);
        var until = state.armed.get(player.getUUID());
        if (until == null || until < player.server.overworld().getGameTime()) return;
        var pos = event.getPos();
        if (!player.serverLevel().getBlockState(pos).is(Vant.COMPUTER.get())) return;
        if (player.distanceToSqr(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) > 9) {
            event.setCanceled(true);
            player.sendSystemMessage(UiText.component("vpft.aim_terminal"));
            return;
        }
        if(!(player.serverLevel().getBlockEntity(pos) instanceof Vant.Machine terminal)||!terminal.powered)return;
        state.armed.remove(player.getUUID());
        displayPort(player,false);
        state.peers.remove(player.getUUID());
        state.links.put(player.getUUID(),new Link(player.serverLevel(),pos.immutable(),event.getFace()));
        event.setCanceled(true);
        var block=Vant.COMPUTER.get();
        event.setCancellationResult(block.connectPort(player,terminal));
        player.playNotifySound(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_CHIME.value(), net.minecraft.sounds.SoundSource.PLAYERS, .35f, 1.4f);
    }

    static void usePlayerPort(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract event) {
        if(!(event.getEntity() instanceof ServerPlayer player)||!(event.getTarget() instanceof ServerPlayer target)
                ||event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND||player.distanceToSqr(target)>9) return;
        var state=get(player.server);
        var until=state.armed.get(player.getUUID());
        if(until==null||until<player.server.overworld().getGameTime()||!ready(target))return;
        state.armed.remove(player.getUUID());
        displayPort(player,false);
        state.links.remove(player.getUUID());
        state.peers.put(player.getUUID(),new Peer(target,Knockout.down(target)));
        event.setCanceled(true);
        if(!Knockout.down(target))state.send(target,true,"peer_invited");
        state.send(player,true,"peer_connected");
    }

    static boolean paired(ServerPlayer first, ServerPlayer second){
        var state=get(first.server);
        var direct=state.peers.get(first.getUUID());
        var reverse=state.peers.get(second.getUUID());
        return direct!=null&&direct.target.equals(second.getUUID())&&state.peer(first,direct)==second
                ||reverse!=null&&reverse.target.equals(first.getUUID())&&state.peer(second,reverse)==first;
    }

    static boolean approvedPair(ServerPlayer first, ServerPlayer second){
        var state=get(first.server);
        var direct=state.peers.get(first.getUUID());
        var reverse=state.peers.get(second.getUUID());
        return direct!=null&&!direct.down&&direct.access&&state.peer(first,direct)==second
                ||reverse!=null&&!reverse.down&&reverse.access&&state.peer(second,reverse)==first;
    }

    private ServerPlayer peer(ServerPlayer player,Peer connection){
        if(connection==null)return null;
        var target=player.server.getPlayerList().getPlayer(connection.target);
        if(target==null||!player.isAlive()||!target.isAlive()||target.serverLevel()!=player.serverLevel()
                ||target.distanceToSqr(player)>9||connection.down&&!Knockout.down(target))return null;
        return target;
    }

    private String peerAction(ServerPlayer player, String action, CompoundTag request){
        if(action.equals("peer_accept")){
            for(var entry:peers.entrySet()){
                var sender=player.server.getPlayerList().getPlayer(entry.getKey());
                var connection=entry.getValue();
                if(sender==null||connection.down||connection.access||peer(sender,connection)!=player)continue;
                connection.access=true;
                send(sender,false,"peer_allowed");
                return "peer_allowed";
            }
            return "link_lost";
        }
        var connection=peers.get(player.getUUID());
        var other=peer(player,connection);
        if(other==null)return "link_lost";
        if(action.equals("peer_hack")){
            String guess=request.getString("Text");
            if(!connection.down||connection.access||connection.guesses>=7||profile(player).getLong("HackReady")>player.server.overworld().getGameTime()||!guess.matches("[0-9]{3}"))return "hack_unavailable";
            for(Tag hint:connection.hints)
                if(((CompoundTag)hint).getString("Guess").equals(guess))return "hack_duplicate";
            connection.guesses++;
            if(guess.equals(connection.pin)){
                connection.access=true;
                return "peer_allowed";
            }
            int exact=0,partial=0;
            int[] remaining=new int[10];
            for(int i=0;i<3;i++){
                if(guess.charAt(i)==connection.pin.charAt(i))exact++;
                else remaining[connection.pin.charAt(i)-'0']++;
            }
            for(int i=0;i<3;i++)if(guess.charAt(i)!=connection.pin.charAt(i)&&remaining[guess.charAt(i)-'0']-- > 0)partial++;
            var hint=new CompoundTag();
            hint.putString("Guess",guess);
            hint.putInt("Exact",exact);
            hint.putInt("Partial",partial);
            connection.hints.add(hint);
            if(connection.guesses>=7)profile(player).putLong("HackReady",player.server.overworld().getGameTime()+20*60);
            return "hack_retry";
        }
        if(!connection.access)return "port_required";
        String id=request.getString("Id");
        var victim=profile(other);
        var local=VantWorkspace.branch(profile(player),"Firmware");
        var remote=victim.getCompound("Firmware");
        if(!remote.contains(id)||local.contains(id))return "empty";
        long now=player.server.overworld().getGameTime(),window=3L*60*60*20;
        if(now>=victim.getLong("ExtractReset")){
            victim.putLong("ExtractReset",now+window);
            victim.putInt("ExtractCount",0);
        }
        if(victim.getInt("ExtractCount")>=3)return "extract_limit";
        victim.putInt("ExtractCount",victim.getInt("ExtractCount")+1);
        var firmware=VantFiles.file("firmware",VantFiles.firmwareTitle(id),".VPFT");
        var entries=new ListTag();
        entries.add(StringTag.valueOf(id));
        firmware.put("Items",entries);
        if(!applyFirmware(player,firmware))return "empty";
        if(connection.down){
            remote.remove(id);
            var files=victim.getCompound("FirmwareFiles");
            for(String key:java.util.List.copyOf(files.getAllKeys())){
                var file=files.getCompound(key);
                var contained=file.getList("Items",Tag.TAG_STRING);
                contained.remove(StringTag.valueOf(id));
                if(contained.isEmpty())files.remove(key);
            }
        }
        setDirty();
        return "firmware_installed";
    }

    private String hound(ServerPlayer player,String action,CompoundTag request){
        if(!hasFirmware(player,"hound"))return "empty";
        var raid=RaidState.get(player.server);
        var data=profile(player);
        if(!raid.participants.contains(player.getUUID())||raid.deadline<=0)return "outside_raid";
        if(data.getLong("HoundUsed")==raid.serial)return "hound_spent";
        if(action.equals("hound_start")){
            hounds.putIfAbsent(player.getUUID(),new Hound(player,raid.serial));
            return "";
        }
        var hound=hounds.get(player.getUUID());
        if(hound==null||hound.raid!=raid.serial)return "hound_start";
        if(action.equals("hound_tune")&&hound.stage<3){
            if(!UesSignal.matches(hound.seed,request.getIntArray("Values")))return "wave_error";
            hound.stage++;
            hound.seed=player.getRandom().nextLong();
            return "";
        }
        if(action.equals("hound_charge")&&hound.stage==3){
            if(!Integer.toString(hound.pin).equals(request.getString("Text")))return "hack_retry";
            hound.stage=4;
            return "hound_armed";
        }
        return "";
    }

    private void fieldEffects(MinecraftServer server,long now){
        var raid=RaidState.get(server);
        var groups=PdaTeams.get(server);
        for(var player:server.getPlayerList().getPlayers()){
            var id=player.getUUID();
            var effects=new CompoundTag();
            var members=groups.visible(player);
            if(members.length>0)effects.putIntArray("Teammates",members);
            var hound=hounds.get(id);
            if(hound!=null&&(hound.raid!=raid.serial||!raid.participants.contains(id)||!hasFirmware(player,"hound"))){
                hounds.remove(id);
                hound=null;
            }
            if(hound!=null&&hound.stage==4&&player.isAlive()&&!Knockout.down(player)){
                ServerPlayer nearest=null;
                double best=32*32;
                for(var candidate:player.serverLevel().players()){
                    if(candidate==player||!candidate.isAlive()||candidate.isSpectator()||groups.sameGroup(id,candidate.getUUID()))continue;
                    double distance=candidate.distanceToSqr(player);
                    if(distance<=best){nearest=candidate;best=distance;}
                }
                if(nearest!=null){
                    hound.stage=5;
                    hound.target=nearest.getUUID();
                    hound.entity=nearest.getId();
                    hound.trackedAt=now;
                    profile(player).putLong("HoundUsed",raid.serial);
                    setDirty();
                }
            }
            if(hound!=null&&hound.stage==5){
                long elapsed=now-hound.trackedAt;
                var target=server.getPlayerList().getPlayer(hound.target);
                if(target!=null&&target.serverLevel()==player.serverLevel()&&target.isAlive()&&!groups.sameGroup(id,target.getUUID())){
                    if(elapsed<100)effects.putInt("Target",hound.entity);
                    else if(elapsed<400){
                        var point=new CompoundTag();
                        point.putDouble("X",target.getX());
                        point.putDouble("Y",target.getY()+.05);
                        point.putDouble("Z",target.getZ());
                        hound.traces.add(point);
                    }
                }
                if(elapsed<1000&&!hound.traces.isEmpty())effects.put("Traces",hound.traces.copy());
                if(elapsed>=1000)hounds.remove(id);
            }
            var previous=visuals.get(id);
            if(!effects.equals(previous)){
                visuals.put(id,effects);
                PacketDistributor.sendToPlayer(player,new PdaField.Visual(effects));
            }
        }
    }

    static boolean connected(ServerPlayer player, BlockPos terminal) {
        var link = get(player.server).link(player);
        return link != null && link.terminal().equals(terminal);
    }

    private Link link(ServerPlayer player) {
        var link = links.get(player.getUUID());
        if (link == null || link.level() != player.serverLevel() || !player.isAlive()
                || player.distanceToSqr(link.terminal().getX() + .5, link.terminal().getY() + .5, link.terminal().getZ() + .5) > 9
                || !(link.level().getBlockEntity(link.terminal()) instanceof Vant.Machine terminal)||!terminal.powered) return null;
        return link;
    }

    static boolean install(ServerPlayer player,BlockPos terminal,CompoundTag file) {
        if(!connected(player,terminal))return false;
        return get(player.server).applyFirmware(player,file);
    }

    private boolean applyFirmware(ServerPlayer player,CompoundTag file){
        var entries=file.getList("Items",Tag.TAG_STRING);
        if(entries.isEmpty()||entries.stream().anyMatch(entry->!VantFiles.FIRMWARE.contains(entry.getAsString())))return false;
        var profile=profile(player);
        var installed=VantWorkspace.branch(profile,"Firmware");
        if(entries.stream().allMatch(entry->installed.contains(entry.getAsString())))return false;
        var archive=VantWorkspace.branch(profile,"FirmwareFiles");
        archive.put(file.getString("Id"),file.copy());
        for(Tag entry:entries)installed.putBoolean(entry.getAsString(),true);
        setDirty();
        return true;
    }

    private static String deviceFolder(String kind){
        return switch(kind){
            case "firmware"->"FirmwareFiles";
            case "music"->"Music";
            default->"Records";
        };
    }

    static boolean receiveFile(ServerPlayer player,BlockPos terminal,CompoundTag file){
        if(!connected(player,terminal)||!java.util.Set.of("note","music","picture").contains(file.getString("Kind")))return false;
        String id=file.getString("Id");
        if(id.isEmpty())return false;
        var state=get(player.server);
        var files=VantWorkspace.branch(state.profile(player),deviceFolder(file.getString("Kind")));
        if(!files.contains(id)&&files.size()>=24)return false;
        var stored=file.copy();
        stored.remove("Parent");
        files.put(id,stored);
        state.setDirty();
        return true;
    }

    static CompoundTag fromDevice(ServerPlayer player,BlockPos terminal,String id){
        if(!connected(player,terminal))return new CompoundTag();
        return get(player.server).profile(player).getCompound("Music").getCompound(id).copy();
    }

    static ListTag deviceFiles(ServerPlayer player,BlockPos terminal){
        var result=new ListTag();
        if(!connected(player,terminal))return result;
        var profile=get(player.server).profile(player);
        for(String folder:new String[]{"FirmwareFiles","Records","Music"}){
            var files=profile.getCompound(folder);
            for(String id:files.getAllKeys().stream().sorted().toList()){
                var file=files.getCompound(id);
                var summary=new CompoundTag();
                summary.putString("Id",id);
                summary.putString("Name",file.getString("Name"));
                summary.putString("Kind",file.getString("Kind"));
                result.add(summary);
            }
        }
        return result;
    }

    private String sendRadio(ServerPlayer sender, CompoundTag request) {
        String text = net.minecraft.util.StringUtil.filterText(request.getString("Text")).strip();
        if (text.isEmpty() || text.length() > 200) return "bad_message";
        var profile = profile(sender);
        boolean global = request.getBoolean("Global");
        boolean booster = firmware(profile, "radio");
        long now = sender.server.overworld().getGameTime();
        if (now < profile.getLong("NextMessage")) return "radio_wait";
        if (global && now < profile.getLong("GlobalReady")) return "global_wait";
        profile.putLong("NextMessage", now + 15);
        if (global) profile.putLong("GlobalReady", now + (booster ? GLOBAL_COOLDOWN / 2 : GLOBAL_COOLDOWN));
        int frequency = channel(profile);
        int range = booster ? 5000 : RADIO_RANGE;
        var message = new CompoundTag();
        String alias = booster ? profile.getString("Alias") : "";
        message.putString("From", alias.isEmpty() ? profile.getString("Code") : alias);
        message.putString("Text", text);
        message.putInt("Color", Math.clamp(request.getInt("Color"), 0, 15));
        message.putInt("Channel", frequency);
        message.putBoolean("Global", global);
        for (var receiver : sender.serverLevel().players()) {
            if (!ready(receiver) || receiver.distanceToSqr(sender) > (double) range * range) continue;
            var target = profile(receiver);
            if (!global && channel(target) != frequency) continue;
            var messages = target.getList("Messages", Tag.TAG_COMPOUND);
            messages.add(message.copy());
            int limit = firmware(target, "radio") ? 100 : 50;
            while (messages.size() > limit) messages.removeFirst();
            target.put("Messages", messages);
            if (receiver != sender) send(receiver, false, "radio_received");
        }
        setDirty();
        return "";
    }

    private void answer(ServerPlayer player, CompoundTag request) {
        String action = request.getString("Action");
        if (action.equals("register")) {
            String result = register(player, request);
            send(player, !result.isEmpty(), result);
            return;
        }
        if (!ready(player)) { send(player, true, ""); return; }
        var profile = profile(player);
        String status = "";
        switch (action) {
            case "open", "sync", "map" -> {}
            case "desktop_layout" -> {
                int app=request.getInt("App"),x=request.getInt("X"),y=request.getInt("Y");
                if(app<0||app>=10||x<3||x>ICON_X_MAX||y<23||y>ICON_Y_MAX)return;
                profile.putInt("IconLayoutWidth",DESKTOP_WIDTH);
                VantWorkspace.branch(profile,"IconLayout").putIntArray(Integer.toString(app),new int[]{x,y});
            }
            case "peer_accept", "peer_hack", "peer_extract" -> status=peerAction(player,action,request);
            case "hound_start", "hound_tune", "hound_charge" -> status=hound(player,action,request);
            case "music" -> {
                if(!firmware(profile,"music"))return;
                var file=profile.getCompound("Music").getCompound(request.getString("Id"));
                VantAudio.control(player,"VPFT:"+player.getStringUUID(),player.position(),true,file,VantAudio.queue(profile.getCompound("Music"),request),request);
                if(!request.getBoolean("Adjust"))profile.put("Playlist",request.getList("Queue",Tag.TAG_STRING).stream().limit(24).collect(ListTag::new,ListTag::add,ListTag::addAll));
            }
            case "team" -> {
                String op=request.getString("Op"), value=request.getString("Text");
                if(op.equals("invite_peer")){
                    var target=peer(player,peers.get(player.getUUID()));
                    if(target==null||!approvedPair(player,target)){status="link_lost";break;}
                    op="invite";
                    value=code(target);
                }
                PdaTeams.get(player.server).act(player,op,value);
            }
            case "channel" -> profile.putInt("Channel", Math.clamp(request.getInt("Value"), 0, firmware(profile, "radio") ? 10000 : MAX_CHANNEL));
            case "message" -> status = sendRadio(player, request);
            case "archive" -> {
                var history = profile.getList("Messages", Tag.TAG_COMPOUND);
                if (history.isEmpty()) { status = "empty"; break; }
                var files = profile.getList("Archives", Tag.TAG_COMPOUND);
                if (files.size() >= 10) files.removeFirst();
                var file = new CompoundTag();
                file.put("Messages", history.copy());
                files.add(file);
                profile.put("Archives", files);
                status = "saved";
            }
            case "addresses" -> {
                var addresses = new ListTag();
                for (String input : request.getString("Text").split("[\\s,;]+")) {
                    String value = input.toUpperCase(Locale.ROOT);
                    if (value.isEmpty()) continue;
                    if (!value.matches("UESC-[A-Z0-9]{3}-[A-Z0-9]{3}") || addresses.size() >= 5) { status = "bad_address"; break; }
                    var tag = StringTag.valueOf(value);
                    if (!addresses.contains(tag)) addresses.add(tag);
                }
                if (status.isEmpty()) { profile.put("Addresses", addresses); status = "saved"; }
            }
            case "alias" -> {
                String alias = net.minecraft.util.StringUtil.filterText(request.getString("Text")).strip();
                if (firmware(profile, "radio") && alias.length() <= 24) profile.putString("Alias", alias);
            }
            case "arm_port" -> {
                armed.put(player.getUUID(), player.server.overworld().getGameTime() + 600);
                displayPort(player,true);
                player.sendSystemMessage(UiText.component("vpft.aim_terminal"));
            }
            case "settings" -> {
                profile.putInt("Volume", Math.clamp(request.getInt("Volume"), 0, 100));
                profile.putInt("Font", Math.clamp(request.getInt("Font"),80,125));
            }
            default -> { return; }
        }
        if (!java.util.Set.of("open","sync","map").contains(action)) setDirty();
        send(player, action.equals("open"), action.equals("map") ? "map_data" : status);
    }

    static void groupInvitation(ServerPlayer player){
        HudNotices.send(player,UiText.component("vpft.group_invited"));
        get(player.server).send(player,false,"group_invited");
    }

    private void send(ServerPlayer player, boolean open, String status) {
        var profile = profile(player);
        var view = new CompoundTag();
        view.putBoolean("Open", open);
        view.putBoolean("Register", !ready(player));
        view.putBoolean("HasAge", profile.contains("Age"));
        view.putString("Name", profile.getString("Name"));
        view.putString("Status", status);
        if (ready(player)) {
            var raid = RaidState.get(player.server);
            view.putLong("Remaining", Math.max(0, raid.deadline - player.server.overworld().getGameTime()));
            view.putBoolean("InRaid", raid.participants.contains(player.getUUID()));
            if (open || !status.equals("radio_received")) {
                var lift = nearbyLift(player);
                if (lift != null) {
                    view.putInt("Lift", (int)Math.round(Math.sqrt(lift.getBlockPos().distToCenterSqr(player.position()))));
                    view.putBoolean("LiftBroken", lift.broken());
                }
            }
            view.putInt("Age", profile.getInt("Age") + (int)(profile.getLong("Lived") / YEAR_TICKS));
            view.putString("Code", profile.getString("Code"));
            view.put("Addresses", profile.getList("Addresses", Tag.TAG_STRING).copy());
            view.putInt("Channel", channel(profile));
            view.putBoolean("Booster", firmware(profile, "radio"));
            view.put("Firmware",profile.getCompound("Firmware").copy());
            view.put("IconLayout",profile.getCompound("IconLayout").copy());
            view.put("Records",profile.getCompound("Records").copy());
            view.put("Music",profile.getCompound("Music").copy());
            view.put("FirmwareFiles",profile.getCompound("FirmwareFiles").copy());
            view.put("Playlist",profile.getList("Playlist",Tag.TAG_STRING).copy());
            if(firmware(profile,"group"))view.put("Team",PdaTeams.get(player.server).view(player));
            var connection=peers.get(player.getUUID());
            var target=peer(player,connection);
            view.putBoolean("Peer",target!=null);
            if(target!=null){
                view.putBoolean("PeerDown",connection.down);
                view.putBoolean("PeerAccess",connection.access);
                view.put("Hints",connection.hints.copy());
                view.putInt("GuessesLeft",7-connection.guesses);
                if(connection.access){
                    var team=PdaTeams.get(player.server).view(player);
                    view.putBoolean("CanInvitePeer",!connection.down&&team.getBoolean("Leader")&&PdaTeams.equipped(target));
                    var remote=profile(target);
                    view.put("PeerFirmware",remote.getCompound("Firmware").copy());
                    var shared=new CompoundTag();
                    var messages=remote.getList("Messages",Tag.TAG_COMPOUND).copy();
                    for(var raw:messages){
                        var line=(CompoundTag)raw;
                        if(line.getString("From").equals(code(target)))line.putString("From","VPFT");
                    }
                    shared.put("Messages",messages);
                    view.put("PeerMessages",shared);
                    var notes=new ListTag();
                    var files=remote.getCompound("Records");
                    for(String id:files.getAllKeys()){
                        var entry=files.getCompound(id);
                        if(entry.getString("Kind").equals("note"))notes.add(entry.copy());
                    }
                    view.put("PeerNotes",notes);
                }
            }
            boolean invited=peers.entrySet().stream().anyMatch(entry->{
                var candidate=player.server.getPlayerList().getPlayer(entry.getKey());
                var incoming=entry.getValue();
                return candidate!=null&&!incoming.down&&!incoming.access&&peer(candidate,incoming)==player;
            });
            view.putBoolean("PeerInvite",invited);
            var hound=hounds.get(player.getUUID());
            if(hound!=null){
                view.putInt("HoundStage",hound.stage+1);
                if(hound.stage<3)view.putIntArray("Wave",UesSignal.target(hound.seed));
                if(hound.stage==3)view.putInt("Pin",hound.pin);
            }
            view.putBoolean("HoundSpent",profile.getLong("HoundUsed")>0&&profile.getLong("HoundUsed")==raid.serial);
            if(status.equals("map_data")&&firmware(profile,"map")){
                var maps=PdaMap.get(player.server);
                String route=player.getPersistentData().getString("RaidLocationMap");
                var map=maps.view(route).copy();
                if(!map.isEmpty()&&player.serverLevel().dimension().location().toString().equals(map.getString("World"))){
                    map.putDouble("PlayerX",(player.getX()-map.getInt("X"))/map.getInt("Width"));
                    map.putDouble("PlayerY",(player.getZ()-map.getInt("Z"))/map.getInt("Height"));
                }
                view.put("Map",map);
            }
            view.putString("Alias", profile.getString("Alias"));
            view.put("Messages", profile.getList("Messages", Tag.TAG_COMPOUND).copy());
            view.put("Archives", profile.getList("Archives", Tag.TAG_COMPOUND).copy());
            view.putBoolean("Connected", link(player) != null);
            view.putInt("Volume", profile.contains("Volume") ? profile.getInt("Volume") : 60);
            view.putInt("Font", profile.contains("Font") ? profile.getInt("Font") : 100);
        }
        PacketDistributor.sendToPlayer(player, new View(view));
    }

    private static Veot.Unit nearbyLift(ServerPlayer player) {
        Veot.Unit closest = null;
        double distance = Double.MAX_VALUE;
        var chunk = player.chunkPosition();
        var source = player.serverLevel().getChunkSource();
        for (int x = chunk.x - 6; x <= chunk.x + 6; x++) for (int z = chunk.z - 6; z <= chunk.z + 6; z++) {
            var loaded = source.getChunkNow(x, z);
            if (loaded == null) continue;
            for (var entity : loaded.getBlockEntities().values()) {
                if (!(entity instanceof Veot.Unit unit)) continue;
                double candidate = unit.getBlockPos().distToCenterSqr(player.position());
                if (candidate < distance) { distance = candidate; closest = unit; }
            }
        }
        return closest;
    }

    record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "vpft_view"));
        static final StreamCodec<io.netty.buffer.ByteBuf, View> CODEC = ByteBufCodecs.COMPOUND_TAG.map(View::new, View::data);
        @Override public Type<View> type() { return TYPE; }
    }

    record Action(CompoundTag data) implements CustomPacketPayload {
        static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "vpft_action"));
        static final StreamCodec<io.netty.buffer.ByteBuf, Action> CODEC = ByteBufCodecs.COMPOUND_TAG.map(Action::new, Action::data);
        @Override public Type<Action> type() { return TYPE; }
    }

    static void network(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(View.TYPE, View.CODEC, (packet, context) ->
                context.enqueueWork(() -> FieldTerminalScreen.receive(packet.data())));
        registrar.playToServer(Action.TYPE, Action.CODEC, (packet, context) -> context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) get(player.server).answer(player, packet.data());
        }));
    }
}
