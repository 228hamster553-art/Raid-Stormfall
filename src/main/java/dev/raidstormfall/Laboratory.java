package dev.raidstormfall;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.DeferredRegister;

final class Laboratory {
    enum Recipe {
        COUGH(LabPuzzle.Type.FILTER,LabPuzzle.Type.MIX,LabPuzzle.Type.VALVE),
        HAZE(LabPuzzle.Type.MAZE,LabPuzzle.Type.BALANCE,LabPuzzle.Type.LENSES),
        NUMB(LabPuzzle.Type.CIRCUIT,LabPuzzle.Type.DOSE,LabPuzzle.Type.RHYTHM),
        EYES(LabPuzzle.Type.SPECTRUM,LabPuzzle.Type.CLEAN,LabPuzzle.Type.LIGHT),
        SENSITIVE(LabPuzzle.Type.SPECTRUM,LabPuzzle.Type.MIX,LabPuzzle.Type.LIGHT),
        CRUDE(LabPuzzle.Type.MIX);
        final LabPuzzle.Type[] sequence;
        Recipe(LabPuzzle.Type... sequence){this.sequence=sequence;}
        String id(){return name().toLowerCase(java.util.Locale.ROOT);}
    }
    static final int ENERGY_COST=15;
    private static final long BREW_TICKS=5*60*20L, COOLDOWN_TICKS=60*60*20L;
    private static final Map<Recipe,net.neoforged.neoforge.registries.DeferredItem<? extends Item>> ITEMS=new EnumMap<>(Recipe.class);
    private static final Map<MinecraftServer,Map<UUID,Session>> SESSIONS=new java.util.WeakHashMap<>();
    private static final class Session{
        final long id;
        final BlockPos station;
        final boolean practice;
        Recipe recipe;
        int stage,token;
        LabPuzzle puzzle;
        String result="";
        Session(long id,BlockPos station,boolean practice){this.id=id;this.station=station;this.practice=practice;}
    }

    static void register(DeferredRegister.Items items){
        for(var recipe:Recipe.values()){
            if(recipe==Recipe.CRUDE)ITEMS.put(recipe,items.register("crude_inhibitor",()->new Toxins.Inhibitor(new Item.Properties().stacksTo(16),30)));
            else ITEMS.put(recipe,items.register("antidote_"+recipe.id(),()->new Antidote(ToxinIllness.Effect.values()[recipe.ordinal()])));
        }
    }
    static void creative(net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent event){
        for(var item:ITEMS.values())event.accept(item.get());
    }

    static boolean medicine(ItemStack stack){
        return stack.getItem() instanceof Antidote||stack.getItem() instanceof Toxins.Inhibitor
                ||stack.is(net.minecraft.world.item.Items.POTION);
    }
    private static final class Antidote extends Item {
        final ToxinIllness.Effect effect;
        Antidote(ToxinIllness.Effect effect){super(new Item.Properties().stacksTo(16));this.effect=effect;}
        @Override public int getUseDuration(ItemStack stack,LivingEntity entity){return 45;}
        @Override public UseAnim getUseAnimation(ItemStack stack){return UseAnim.DRINK;}
        @Override public InteractionResultHolder<ItemStack> use(Level level,Player player,InteractionHand hand){
            var stack=player.getItemInHand(hand);
            if(player instanceof ServerPlayer server&&(Knockout.down(server)||ToxinIllness.interrupt(server)))
                return InteractionResultHolder.fail(stack);
            player.startUsingItem(hand);
            return InteractionResultHolder.consume(stack);
        }
        @Override public ItemStack finishUsingItem(ItemStack stack,Level level,LivingEntity user){
            if(user instanceof ServerPlayer player&&!Knockout.down(player)&&!ToxinIllness.interrupt(player)){
                boolean cured=ToxinIllness.cure(player,effect);
                HudNotices.send(player,UiText.component(cured?"lab.cured":"lab.no_effect",UiText.component("illness."+effect.key())));
                if(cured&&!player.getAbilities().instabuild)stack.shrink(1);
            }
            return stack;
        }
    }

    private static Map<UUID,Session> sessions(MinecraftServer server){
        return SESSIONS.computeIfAbsent(server,k->new HashMap<>());
    }

    private static String condition(ServerPlayer player,BlockPos pos){
        var level=player.serverLevel();
        if(!player.isAlive()||player.isSpectator()||Knockout.down(player)||!level.dimension().equals(Bunkers.KEY)
                ||!pos.closerToCenterThan(player.position(),7)||!level.hasChunkAt(pos)
                ||!(level.getBlockState(pos).getBlock() instanceof BunkerSystems.Module module)
                ||module.kind!=BunkerSystems.Kind.LABORATORY)return "denied";
        var network=BunkerSystems.get(player.server);
        var source=network.source(pos);
        if(source==null)return "medium";
        if(!Bunkers.ownsTerminal(player,source))return "denied";
        if(!network.available(pos))return "power";
        return "";
    }

    static void open(ServerPlayer player,BlockPos pos){
        var issue=condition(player,pos);
        if(!issue.isEmpty()){
            BunkerPanel.hint(player,"lab."+issue);
            return;
        }
        player.closeContainer();
        var session=new Session(player.getRandom().nextLong(),pos.immutable(),false);
        sessions(player.server).put(player.getUUID(),session);
        send(player,session,true);
    }

    static void practice(ServerPlayer player,Recipe recipe,int stage){
        player.closeContainer();
        var session=new Session(player.getRandom().nextLong(),player.blockPosition(),true);
        session.recipe=recipe;
        session.stage=stage;
        initialize(player,session);
        sessions(player.server).put(player.getUUID(),session);
        send(player,session,true);
    }

    private static void initialize(ServerPlayer player,Session session){
        session.puzzle=new LabPuzzle(session.recipe.sequence[session.stage],player.getRandom().nextLong(),BunkerPanel.now(player));
        session.token++;
        session.result="";
    }

    private static CompoundTag station(ServerPlayer player,Session session){
        return BunkerSystems.get(player.server).device(session.station);
    }

    private static String production(ServerPlayer player,Session session,long now){
        var row=station(player,session);
        long finish=row.getLong("LabReady");
        if(row.hasUUID("LabOwner")){
            if(now<finish)return "brewing";
            return row.getUUID("LabOwner").equals(player.getUUID())?"collect":"occupied";
        }
        return now<finish+COOLDOWN_TICKS&&row.contains("LabReady")?"cooldown":"";
    }

    static void tick(MinecraftServer server){
        var all=sessions(server);
        all.entrySet().removeIf(entry->server.getPlayerList().getPlayer(entry.getKey())==null);
        long now=server.overworld().getGameTime();
        if(now%5!=0)return;
        for(var entry:all.entrySet()){
            var session=entry.getValue();
            var player=server.getPlayerList().getPlayer(entry.getKey());
            if(player==null)continue;
            if(session.puzzle!=null&&now>=session.puzzle.deadline){
                initialize(player,session);
                session.result="expired";
                send(player,session,false);
            }else if(session.puzzle!=null&&(session.puzzle.timed()||now%20==0)||!session.practice&&now%20==0){
                send(player,session,false);
            }
        }
    }

    static void handle(ServerPlayer player,Action action){
        var all=sessions(player.server);
        var session=all.get(player.getUUID());
        if(session==null||session.id!=action.data.getLong("Id"))return;
        String op=action.data.getString("Op");
        if(op.equals("close")){all.remove(player.getUUID());return;}
        if(!session.practice){
            String issue=condition(player,session.station);
            if(!issue.isEmpty()){
                session.result=issue;
                send(player,session,false);
                return;
            }
        }
        if(ToxinIllness.interrupt(player))return;
        long now=BunkerPanel.now(player);
        if(!session.practice&&op.equals("collect")){
            if(!production(player,session,now).equals("collect"))return;
            var row=station(player,session);
            var recipe=Recipe.values()[Math.clamp(row.getInt("LabRecipe"),0,Recipe.values().length-1)];
            row.remove("LabOwner");
            row.remove("LabRecipe");
            BunkerSystems.get(player.server).setDirty();
            player.getInventory().placeItemBackInInventory(new ItemStack(ITEMS.get(recipe).get()));
            session.recipe=recipe;
            session.result="done";
            send(player,session,false);
            return;
        }
        if(op.equals("list")){
            session.puzzle=null;session.recipe=null;session.result="";send(player,session,false);return;
        }
        if(op.equals("select")){
            if(!session.practice&&(!production(player,session,now).isEmpty()
                    ||Terminals.charge(player.serverLevel(),BunkerSystems.get(player.server).source(session.station))<ENERGY_COST)){
                session.result=production(player,session,now).isEmpty()?"need_energy":"";
                send(player,session,false);
                return;
            }
            int n=action.data.getInt("A");
            if(n<0||n>=Recipe.values().length)return;
            session.recipe=Recipe.values()[n];session.stage=0;
            initialize(player,session);
            send(player,session,false);
            return;
        }
        if(session.puzzle==null||session.token!=action.data.getInt("Token"))return;
        if(now>=session.puzzle.deadline){initialize(player,session);session.result="expired";send(player,session,false);return;}
        session.result="";
        if(session.puzzle.action(op,action.data.getInt("A"),action.data.getInt("B"),action.data.getInt("C"),now)){
            if(session.practice||session.stage+1==session.recipe.sequence.length){
                session.puzzle=null;
                if(session.practice)session.result="practice_done";
                else if(!production(player,session,now).isEmpty())session.result="";
                else {
                    var systems=BunkerSystems.get(player.server);
                    var source=systems.source(session.station);
                    if(!PowerCables.connectedDevices(player.serverLevel(),source,1,false).contains(session.station)
                            ||!Terminals.spend(player.serverLevel(),source,ENERGY_COST))session.result="need_energy";
                    else{
                        var row=station(player,session);
                        row.putLong("LabReady",now+BREW_TICKS);
                        row.putUUID("LabOwner",player.getUUID());
                        row.putInt("LabRecipe",session.recipe.ordinal());
                        systems.setDirty();
                    }
                }
            }else{
                session.stage++;
                initialize(player,session);
            }
        }
        send(player,session,false);
    }

    private static void send(ServerPlayer player,Session session,boolean open){
        var data=new CompoundTag();
        data.putBoolean("Open",open);
        data.putLong("Id",session.id);
        data.putBoolean("Practice",session.practice);
        data.putInt("Active",ToxinIllness.active(player));
        data.putInt("Recipe",session.recipe==null?-1:session.recipe.ordinal());
        data.putInt("Stage",session.stage);
        data.putInt("Token",session.token);
        data.putString("Result",session.result);
        if(!session.practice&&session.puzzle==null){
            long now=BunkerPanel.now(player);
            String state=production(player,session,now);
            data.putString("Production",state);
            if(!state.isEmpty()){
                var row=station(player,session);
                long until=row.getLong("LabReady")+(state.equals("cooldown")?COOLDOWN_TICKS:0);
                data.putInt("Wait",(int)Math.ceilDiv(Math.max(0,until-now),20));
            }
        }
        if(session.recipe!=null)data.putInt("Stages",session.recipe.sequence.length);
        if(session.puzzle!=null)data.put("Puzzle",session.puzzle.view(BunkerPanel.now(player)));
        PacketDistributor.sendToPlayer(player,new View(data));
    }

    record View(CompoundTag data) implements CustomPacketPayload{
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"laboratory_view"));
        static final StreamCodec<io.netty.buffer.ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data);
        @Override public Type<View> type(){return TYPE;}
    }
    record Action(CompoundTag data) implements CustomPacketPayload{
        static final Type<Action> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"laboratory_action"));
        static final StreamCodec<io.netty.buffer.ByteBuf,Action> CODEC=ByteBufCodecs.COMPOUND_TAG.map(Action::new,Action::data);
        @Override public Type<Action> type(){return TYPE;}
    }
    private Laboratory(){}
}
