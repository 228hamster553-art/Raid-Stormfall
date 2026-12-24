package dev.raidstormfall;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredItem;

final class ZoneWands {
    enum Kind {
        BARRIER(0xDB9A50), MAP(0x68C8EE), MISSILE(0xFB6666), TOXIN(0x96D473), DEBUG(0xBCB1E2);
        final int color;
        Kind(int color){this.color=color;}
        String id(){return name().toLowerCase(Locale.ROOT);}
    }
    private static final String STATE="RaidZoneWandSelection";
    private static final double PREVIEW_RANGE=160;
    private static final int WORLD_LIMIT=29_999_872;
    private static final Map<Kind,DeferredItem<Wand>> ITEMS=new EnumMap<>(Kind.class);
    private record PreviewState(ServerPlayer player,net.minecraft.server.level.ServerLevel level,CompoundTag tag) {}
    private static final Map<MinecraftServer,Map<UUID,PreviewState>> SENT=new WeakHashMap<>();
    static void registerItems(net.neoforged.neoforge.registries.DeferredRegister.Items items) {
        for(Kind kind:Kind.values())ITEMS.put(kind,items.register("zone_wand_"+kind.id(),()->new Wand(kind)));
    }
    private ZoneWands(){}
    static ItemStack item(Kind kind){return new ItemStack(ITEMS.get(kind).get());}
    static Kind held(Player player){
        if(player.getMainHandItem().getItem() instanceof Wand wand)return wand.kind;
        if(player.getOffhandItem().getItem() instanceof Wand wand)return wand.kind;
        return null;
    }
    private static Kind readKind(int id){return id<0||id>=Kind.values().length?null:Kind.values()[id];}
    static String world(Player player){return player.level().dimension().location().toString();}
    static BlockPos min(BlockPos a,BlockPos b){
        return new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ()));
    }
    static BlockPos max(BlockPos a,BlockPos b){
        return new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ()));
    }
    static AABB bounds(BlockPos a,BlockPos b){return AABB.encapsulatingFullBlocks(a,b);}
    static CompoundTag row(String key,String name,BlockPos a,BlockPos b){
        var row=new CompoundTag();
        row.putString("Key",key);row.putString("Name",name);
        row.putLong("A",a.asLong());row.putLong("B",b.asLong());
        return row;
    }
    private static boolean allowed(ServerPlayer player){return player.hasPermissions(2)&&player.isAlive()&&!player.isSpectator();}

    static final class Wand extends Item {
        final Kind kind;
        Wand(Kind kind){super(new Item.Properties().stacksTo(1));this.kind=kind;}
        @Override public InteractionResult useOn(UseOnContext context){
            var player=context.getPlayer();
            if(player instanceof ServerPlayer server&&allowed(server)&&held(server)==kind){
                if(server.isShiftKeyDown())open(server,kind,"");
                else if(kind!=Kind.DEBUG)setCorner(server,kind,"B",context.getClickedPos());
            }
            return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
        }
        @Override public InteractionResultHolder<ItemStack> use(Level level,Player player,InteractionHand hand){
            var item=player.getItemInHand(hand);
            if(player instanceof ServerPlayer server&&allowed(server)&&held(server)==kind){
                if(server.isShiftKeyDown())open(server,kind,"");
                else if(kind!=Kind.DEBUG)setCorner(server,kind,"B",server.blockPosition());
            }
            return InteractionResultHolder.sidedSuccess(item,level.isClientSide);
        }
    }

    static void leftClick(PlayerInteractEvent.LeftClickBlock event){
        Kind kind=held(event.getEntity());
        if(kind==null)return;
        if(event.getItemStack().getItem() instanceof Wand||event.getEntity().getMainHandItem().isEmpty())event.setCanceled(true);
        else return;
        if(event.getAction()==PlayerInteractEvent.LeftClickBlock.Action.START
                &&event.getEntity() instanceof ServerPlayer server&&allowed(server)&&kind!=Kind.DEBUG)
            setCorner(server,kind,"A",server.isShiftKeyDown()?server.blockPosition():event.getPos());
    }

    static void commands(RegisterCommandsEvent event){
        event.getDispatcher().register(Commands.literal("raidzone").requires(source->source.hasPermission(2))
                .executes(ctx->{
                    var player=ctx.getSource().getPlayerOrException();
                    var kind=held(player);
                    if(kind==null){ctx.getSource().sendFailure(UiText.component("zonewand.need_wand"));return 0;}
                    open(player,kind,"");return 1;
                })
                .then(positionCommand("pos1","A"))
                .then(positionCommand("pos2","B"))
                .then(Commands.literal("kit").executes(ctx->{
                    var player=ctx.getSource().getPlayerOrException();
                    for(var kind:Kind.values())give(player,kind);
                    return 1;
                }))
                .then(Commands.literal("wand").then(Commands.argument("type",StringArgumentType.word())
                        .suggests((ctx,builder)->SharedSuggestionProvider.suggest(List.of("barrier","map","missile","toxin","debug"),builder))
                        .executes(ctx->{
                            String id=StringArgumentType.getString(ctx,"type");
                            for(var kind:Kind.values())if(kind.id().equals(id)){give(ctx.getSource().getPlayerOrException(),kind);return 1;}
                            ctx.getSource().sendFailure(UiText.component("zonewand.need_type"));
                            return 0;
                        }))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> positionCommand(String command,String corner){
        return Commands.literal(command)
                .executes(ctx->commandCorner(ctx.getSource(),corner,BlockPos.containing(ctx.getSource().getPosition())))
                .then(Commands.argument("pos",BlockPosArgument.blockPos()).executes(ctx->
                        commandCorner(ctx.getSource(),corner,BlockPosArgument.getBlockPos(ctx,"pos"))));
    }

    private static int commandCorner(CommandSourceStack source,String corner,BlockPos pos)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var player=source.getPlayerOrException();
        var kind=held(player);
        if(!allowed(player)||kind==null||kind==Kind.DEBUG){
            source.sendFailure(UiText.component("zonewand.need_wand"));
            return 0;
        }
        if(!validPosition(player,pos)){
            source.sendFailure(UiText.component("zonewand.status.coords"));
            return 0;
        }
        setCorner(player,kind,corner,pos);
        return 1;
    }

    private static void give(ServerPlayer player,Kind kind){
        var stack=item(kind);
        if(!player.addItem(stack)&&!stack.isEmpty())player.drop(stack,false);
    }

    private static CompoundTag selection(ServerPlayer player,Kind kind){
        var root=player.getPersistentData().getCompound(STATE);
        var tag=root.getCompound(kind.id());
        if(!world(player).equals(tag.getString("World"))){
            tag=new CompoundTag();
            tag.putString("World",world(player));
            root.put(kind.id(),tag);
            player.getPersistentData().put(STATE,root);
        }
        return tag;
    }

    private static void setCorner(ServerPlayer player,Kind kind,String which,BlockPos pos){
        selection(player,kind).putLong(which,pos.asLong());
        HudNotices.send(player,UiText.component("zonewand.corner",which,pos.toShortString()));
        sendPreview(player,kind);
    }

    private static ListTag rows(ServerPlayer player,Kind kind) {
        return switch(kind){
            case BARRIER->Barriers.wandRows(player.server,world(player));
            case MAP->PdaMap.wandRows(player.server,world(player));
            case MISSILE->RaidOperations.get(player.server).wandRows(world(player));
            case TOXIN->ToxinZones.wandRows(player.server,world(player));
            case DEBUG->new ListTag();
        };
    }

    static void open(ServerPlayer player,Kind kind,String status){
        var view=new CompoundTag();
        view.putInt("Kind",kind.ordinal());view.putString("World",world(player));
        view.putString("Status",status);view.putBoolean("Editor",true);
        if(kind!=Kind.DEBUG){
            var state=selection(player,kind);
            var draft=state.getCompound("Original").copy();
            for(String point:List.of("A","B"))if(state.contains(point,Tag.TAG_LONG))draft.putLong(point,state.getLong(point));
            if(!state.contains("Original")){
                draft.putInt("Margin",5);draft.putInt("Delay",3);
                draft.putInt("Rate",RaidSettings.TOXIN_GAIN.get());draft.putBoolean("Enabled",true);
            }
            view.put("Draft",draft);
            view.put("Rows",rows(player,kind));
            view.putLong("Here",player.blockPosition().asLong());
        }
        PacketDistributor.sendToPlayer(player,new View(view));
    }

    private static void reset(ServerPlayer player,Kind kind){
        var state=selection(player,kind);
        state.remove("Original");state.remove("A");state.remove("B");
    }

    private static void load(ServerPlayer player,Kind kind,CompoundTag original){
        var state=selection(player,kind);
        state.put("Original",original.copy());state.putLong("A",original.getLong("A"));state.putLong("B",original.getLong("B"));
    }

    private static CompoundTag find(ListTag rows,String key){
        for(Tag item:rows)if(item instanceof CompoundTag tag&&tag.getString("Key").equals(key))return tag;
        return null;
    }

    private static String write(ServerPlayer player,Kind kind,CompoundTag input,boolean delete) {
        var state=selection(player,kind);
        var original=state.getCompound("Original");
        String key=original.getString("Key");
        boolean existing=!key.isEmpty();
        if(existing&&!original.equals(find(rows(player,kind),key)))return "stale";
        if(delete){
            if(!existing||kind==Kind.MAP)return "invalid";
            boolean removed=switch(kind){
                case BARRIER->Barriers.wandRemove(player,key);
                case TOXIN->ToxinZones.wandRemove(player.server,key);
                case MISSILE->RaidOperations.get(player.server).wandChange(player,original,true).equals("deleted");
                default->false;
            };
            if(removed)reset(player,kind);
            return removed?"deleted":"invalid";
        }
        BlockPos a=coordinate(player,input,"A"), b=coordinate(player,input,"B");
        if(a==null||b==null)return "coords";
        if(kind==Kind.MISSILE&&!RaidOperations.missileZoneFits(a.getX(),a.getZ(),b.getX(),b.getZ()))return "missile_size";
        if(kind==Kind.MAP&&(Math.abs((long)a.getX()-b.getX())<7||Math.abs((long)a.getZ()-b.getZ())<7))return "map_size";
        String name=existing&&kind!=Kind.MISSILE?original.getString("Name"):input.getString("Name").strip();
        int max=kind==Kind.MAP?48:kind==Kind.BARRIER?32:40;
        if(name.isBlank()||name.length()>max||name.chars().anyMatch(Character::isISOControl))return "name";
        if((kind==Kind.BARRIER||kind==Kind.TOXIN)&&!name.matches("[A-Za-z0-9._+\\-]+"))return "id";
        if(!existing&&kind!=Kind.MISSILE){
            key=kind==Kind.MAP?PdaMap.key(name):name;
            if(find(rows(player,kind),key)!=null)return "duplicate";
        }
        String savedKey=key;
        if(kind==Kind.MISSILE){
            var row=original.copy();
            row.putString("Name",name);
            row.putBoolean("Enabled",input.getBoolean("Enabled"));
            putCoordinates(row,"A",a);putCoordinates(row,"B",b);
            var id=RaidOperations.get(player.server).saveWandZone(player,row);
            if(id==null)return "invalid";
            savedKey=id.toString();
        }
        boolean saved=switch(kind){
            case BARRIER->integer(input,"Margin",0,48)&&integer(input,"Delay",1,120)
                    &&Barriers.wandSave(player,key,a,b,input.getInt("Margin"),input.getInt("Delay"));
            case TOXIN->integer(input,"Rate",1,10000)&&ToxinZones.wandSave(player,key,a,b,input.getInt("Rate"),existing);
            case MAP->PdaMap.wandSave(player,key,name,a,b,existing);
            case MISSILE->true;
            default->false;
        };
        if(saved){
            CompoundTag next=find(rows(player,kind),savedKey);
            if(next!=null)load(player,kind,next);
            else reset(player,kind);
        }
        return saved?(kind==Kind.MAP?"map_saved":"saved"):"invalid";
    }

    private static boolean integer(CompoundTag tag,String key,int min,int max){
        return tag.contains(key,Tag.TAG_INT)&&tag.getInt(key)>=min&&tag.getInt(key)<=max;
    }
    private static BlockPos coordinate(ServerPlayer player,CompoundTag input,String p){
        if(!input.contains(p+"X",Tag.TAG_INT)||!input.contains(p+"Y",Tag.TAG_INT)||!input.contains(p+"Z",Tag.TAG_INT))return null;
        var pos=new BlockPos(input.getInt(p+"X"),input.getInt(p+"Y"),input.getInt(p+"Z"));
        return validPosition(player,pos)?pos:null;
    }

    private static boolean validPosition(ServerPlayer player,BlockPos pos){
        return Math.abs((long)pos.getX())<=WORLD_LIMIT&&Math.abs((long)pos.getZ())<=WORLD_LIMIT
                &&!player.level().isOutsideBuildHeight(pos);
    }
    private static void putCoordinates(CompoundTag tag,String prefix,BlockPos pos){
        tag.putInt(prefix+"X",pos.getX());tag.putInt(prefix+"Y",pos.getY());tag.putInt(prefix+"Z",pos.getZ());
    }

    static void tick(MinecraftServer server){
        if(server.overworld().getGameTime()%10!=0)return;
        var sent=SENT.computeIfAbsent(server,s->new HashMap<>());
        sent.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
        for(ServerPlayer player:server.getPlayerList().getPlayers()){
            var kind=held(player);
            if(kind==null||!allowed(player)){sent.remove(player.getUUID());continue;}
            sendPreview(player,kind);
        }
    }

    private static void sendPreview(ServerPlayer player,Kind held){
        var view=new CompoundTag();view.putInt("Kind",held.ordinal());view.putString("World",world(player));
        var markers=new ListTag();
        if(held==Kind.DEBUG){
            for(Kind kind:Kind.values())if(kind!=Kind.DEBUG)addSavedPreviews(player,kind,markers);
        }else{
            var state=selection(player,held);
            if(state.contains("A",Tag.TAG_LONG)||state.contains("B",Tag.TAG_LONG)){
                var draft=new CompoundTag();
                draft.putInt("Color",held.color);
                draft.putBoolean("Draft",true);
                draft.putString("Name",state.getCompound("Original").getString("Name"));
                for(String corner:List.of("A","B"))if(state.contains(corner,Tag.TAG_LONG))draft.putLong(corner,state.getLong(corner));
                markers.add(draft);
            }
        }
        view.put("Preview",markers);
        var sent=SENT.computeIfAbsent(player.server,s->new HashMap<>());
        var previous=sent.put(player.getUUID(),new PreviewState(player,player.serverLevel(),view));
        if(previous==null||previous.player()!=player||previous.level()!=player.serverLevel()||!view.equals(previous.tag()))
            PacketDistributor.sendToPlayer(player,new View(view));
    }

    private static void addSavedPreviews(ServerPlayer player,Kind kind,ListTag markers){
        var nearby=new ArrayList<CompoundTag>();
        for(Tag raw:rows(player,kind)){
            var row=(CompoundTag)raw;
            BlockPos a=BlockPos.of(row.getLong("A")),b=BlockPos.of(row.getLong("B"));
            double distance=bounds(a,b).distanceToSqr(player.position());
            if(distance>PREVIEW_RANGE*PREVIEW_RANGE)continue;
            var entry=row("",row.getString("Name"),a,b);
            entry.putInt("Color",kind.color);
            entry.putBoolean("Off",kind==Kind.MISSILE&&!row.getBoolean("Enabled"));
            entry.putDouble("Distance",distance);
            nearby.add(entry);
        }
        nearby.stream().sorted(Comparator.comparingDouble(t->t.getDouble("Distance"))).limit(16).forEach(entry->{
            entry.remove("Distance");
            markers.add(entry);
        });
    }

    record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"zone_wand_view"));
        static final StreamCodec<FriendlyByteBuf,View> CODEC=StreamCodec.of((buf,msg)->buf.writeNbt(msg.data),
                buf->new View(read(buf,131072)));
        @Override public Type<View> type(){return TYPE;}
    }
    record Edit(int kind,String action,CompoundTag data) implements CustomPacketPayload {
        static final Type<Edit> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"zone_wand_edit"));
        static final StreamCodec<FriendlyByteBuf,Edit> CODEC=StreamCodec.of((buf,msg)->{
            buf.writeVarInt(msg.kind);buf.writeUtf(msg.action,16);buf.writeNbt(msg.data);
        },buf->new Edit(buf.readVarInt(),buf.readUtf(16),read(buf,4096)));
        @Override public Type<Edit> type(){return TYPE;}
    }
    private static CompoundTag read(FriendlyByteBuf buf,int limit){
        var tag=buf.readNbt(NbtAccounter.create(limit));
        return tag instanceof CompoundTag nbt?nbt:new CompoundTag();
    }
    static void network(RegisterPayloadHandlersEvent event){
        var registrar=event.registrar("1");
        registrar.playToClient(View.TYPE,View.CODEC,(p,ctx)->ctx.enqueueWork(()->ZoneWandClient.receive(p.data)));
        registrar.playToServer(Edit.TYPE,Edit.CODEC,(p,ctx)->ctx.enqueueWork(()->{
            var kind=readKind(p.kind);
            if(!(ctx.player() instanceof ServerPlayer player)||!allowed(player)||kind==null
                    ||kind!=held(player)||!world(player).equals(p.data.getString("World")))return;
            if(p.action.equals("editor")){open(player,kind,"");return;}
            if(kind==Kind.DEBUG)return;
            if(p.action.equals("corner_a")||p.action.equals("corner_b")){
                boolean clicked=p.data.contains("Pos",Tag.TAG_LONG);
                var pos=clicked?BlockPos.of(p.data.getLong("Pos")):player.blockPosition();
                if(validPosition(player,pos)&&(!clicked||player.canInteractWithBlock(pos,0.75)&&player.level().hasChunkAt(pos)))
                    setCorner(player,kind,p.action.equals("corner_a")?"A":"B",pos);
                return;
            }
            String status="";
            switch(p.action){
                case "new"->reset(player,kind);
                case "load"->{
                    var row=find(rows(player,kind),p.data.getString("Key"));
                    if(row==null)status="stale";else load(player,kind,row);
                }
                case "preview"->{
                    var a=coordinate(player,p.data,"A");
                    var b=coordinate(player,p.data,"B");
                    if(a==null||b==null)status="coords";
                    else{
                        var state=selection(player,kind);
                        state.putLong("A",a.asLong());
                        state.putLong("B",b.asLong());
                        status="previewed";
                    }
                }
                case "save","delete"->status=write(player,kind,p.data,p.action.equals("delete"));
                default->{return;}
            }
            sendPreview(player,kind);
            open(player,kind,status);
        }));
    }
}
