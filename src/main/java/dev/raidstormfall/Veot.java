package dev.raidstormfall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.DeferredRegister;

final class Veot {
    static final List<String> APPS=List.of("veot_send","veot_connect","veot_public","veot_settings");
    static final int VIEW_DISTANCE=7, MAX_ZONE_OFFSET=64;
    private static final int[] DEFAULT_ZONE={-2,0,-2,2,2,2};
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidStormfall.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<Lift> BLOCK=BLOCKS.register("veot",Lift::new);
    static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.BlockItem> ITEM=ITEMS.registerSimpleBlockItem(BLOCK);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Unit>> ENTITY=
            ENTITIES.register("veot",()->BlockEntityType.Builder.of(Unit::new,BLOCK.get()).build(null));

    private record Viewer(long token,Unit unit){}
    private static final Map<net.minecraft.server.MinecraftServer,Map<UUID,Viewer>> VIEWERS=new java.util.WeakHashMap<>();
    private static Map<UUID,Viewer> viewers(ServerPlayer player){return VIEWERS.computeIfAbsent(player.server,k->new HashMap<>());}
    private Veot(){}

    static void register(IEventBus bus){
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
    }

    static final class Lift extends Block implements EntityBlock {
        Lift(){
            super(BlockBehaviour.Properties.of().strength(-1f,3600000f).sound(SoundType.METAL));
            registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH).setValue(MachineFinishes.SKIN,0));
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
            builder.add(BlockStateProperties.HORIZONTAL_FACING,MachineFinishes.SKIN);
        }

        @Override public BlockState getStateForPlacement(BlockPlaceContext context){
            return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,context.getHorizontalDirection().getOpposite());
        }

        @Override public net.minecraft.world.phys.shapes.VoxelShape getShape(BlockState state,
                net.minecraft.world.level.BlockGetter level,BlockPos pos,net.minecraft.world.phys.shapes.CollisionContext context){
            var facing=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            var body=switch(facing){
                case EAST->box(0,0,0,13.1,16,16);
                case SOUTH->box(0,0,0,16,16,13.1);
                case WEST->box(2.9,0,0,16,16,16);
                default->box(0,0,2.9,16,16,16);
            };
            var keyboard=switch(facing){
                case EAST->box(13,1,5,15.5,5.6,13);
                case SOUTH->box(3,1,13,11,5.6,15.5);
                case WEST->box(.5,1,3,3,5.6,11);
                default->box(5,1,.5,13,5.6,3);
            };
            return net.minecraft.world.phys.shapes.Shapes.or(body,keyboard);
        }

        @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,Player user,InteractionHand hand,BlockHitResult hit){
            if(!(stack.getItem() instanceof DyeItem dye))return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Unit unit){
                int skin=MachineFinishes.Palette.VEOT.index(dye.getDyeColor());
                if(MachineFinishes.dye(player,pos,state,stack,skin)){
                    unit.tint=0xffffff;
                    unit.setChanged();
                    level.sendBlockUpdated(pos,state,level.getBlockState(pos),Block.UPDATE_CLIENTS);
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Unit(pos,state);}
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type){
            if(type!=ENTITY.get())return null;
            if(level.isClientSide)return (world,pos,block,value)->VbotFanAudio.tick((Unit)value);
            return (world,pos,block,value)->((Unit)value).tickTerminal();
        }
        @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player user,BlockHitResult hit){
            var front=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            var side=front.getClockWise();
            var point=hit.getLocation().subtract(net.minecraft.world.phys.Vec3.atCenterOf(pos));
            double x=8+16*(point.x*side.getStepX()+point.z*side.getStepZ());
            double y=8+16*point.y;
            double z=8-16*(point.x*front.getStepX()+point.z*front.getStepZ());
            if(z>3.04)return InteractionResult.PASS;
            boolean toggle=x>=1.9&&x<=4.1&&y>=2.9&&y<=5.1;
            boolean keyboard=x>=4.9&&x<=13.1&&y>=.95&&y<=5.7;
            if(!toggle&&!keyboard)return InteractionResult.PASS;
            if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Unit unit){
                if(toggle){
                    if(unit.operator!=null&&!unit.operator.equals(player.getUUID())||TerminalKeyboard.reserved(unit)){
                        HudNotices.send(player,UiText.component("vant.terminal_busy"));return InteractionResult.FAIL;
                    }
                    unit.setPower(!unit.powered);
                    VbotSounds.play(player.serverLevel(),pos,VbotSounds.CLICK.get(),VbotSounds.CLICK_VOLUME);
                }
                else if(!unit.powered)HudNotices.send(player,UiText.component("vant.powered_off"));
                else if(unit.operator!=null||TerminalKeyboard.reserved(unit)||TerminalKeyboard.active(player))HudNotices.send(player,UiText.component("vant.terminal_busy"));
                else if(TerminalKeyboard.begin(player,unit,()->open(player,unit)))unit.touch();
                else HudNotices.send(player,UiText.component("vant.keyboard_blocked"));
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }

    static final class Unit extends BlockEntity implements VantMonitor {
        boolean powered=true;
        int tint=0xffffff;
        private long idleUntil,nextFrame,audioPowerOn=-1;
        private UUID operator;
        private byte[] monitorFrame=new byte[0];
        private CompoundTag layout=new CompoundTag(),passive=new CompoundTag();
        @Override public boolean powered(){return powered;}
        @Override public long audioPowerOn(){return audioPowerOn;}
        @Override public int tint(){return tint;}
        @Override public byte[] frame(){return monitorFrame;}
        @Override public CompoundTag standby(){return passive;}

        private void touch(){idleUntil=now()+Vant.Machine.IDLE_TICKS;setChanged();}

        private void setPower(boolean active){
            powered=active;
            audioPowerOn=active&&level!=null?level.getGameTime():-1;
            if(active)touch();
            else{
                idleUntil=0;
                clearRoute();
                if(operator!=null){
                    var player=world().getServer().getPlayerList().getPlayer(operator);
                    if(player!=null){
                        var viewer=viewers(player).get(operator);
                        if(viewer!=null&&viewer.unit()==this)close(player,viewer);
                    }
                    operator=null;
                }
                monitorFrame=new byte[0];
            }
            refresh();
        }

        private void tickTerminal(){
            if(!powered)return;
            if(operator!=null){
                var player=world().getServer().getPlayerList().getPlayer(operator);
                var viewer=player==null?null:viewers(player).get(operator);
                if(viewer==null||viewer.unit()!=this){operator=null;monitorFrame=new byte[0];refresh();}
                else if(!canUse(player,this))close(player,viewer);
            }
            if(idleUntil==0)touch();
            else if(now()>=idleUntil&&readyAt==0){setPower(false);return;}
            if(now()%5==0)advance();
            if(now()%20==0&&(readyAt>0||calibrationAt>0))refresh();
        }

        private void refresh(){
            setChanged();
            var state=getBlockState();
            if(level!=null)level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
        }

        private CompoundTag displayState(){
            var out=new CompoundTag();
            out.putBoolean("Veot",true);
            out.putString("Name",name);
            out.putString("Code",code);
            out.putString("Pinned",pinned);
            out.putString("Public",publicNotes);
            out.putBoolean("Calibrated",calibrated);
            out.putBoolean("Called",readyAt>0);out.putBoolean("Arrived",arrived);
            out.putIntArray("Signal",code.isEmpty()?new int[0]:UesSignal.target(seed));
            if(level instanceof ServerLevel){
                out.putLong("Calibration",Math.max(0,calibrationAt-now()));
                out.putLong("WaitTicks",Math.max(0,readyAt-now()));
                out.putLong("AcceptTicks",arrived?Math.max(0,expiresAt-now()):0);
                out.putBoolean("Broken",broken());
            }
            var visible=layout.copy();
            visible.getList("Windows",Tag.TAG_COMPOUND).removeIf(raw->Set.of("veot_settings","veot_codes","veot_log").contains(((CompoundTag)raw).getString("Id")));
            out.put("WindowLayout",visible);
            return out;
        }

        @Override public CompoundTag getUpdateTag(HolderLookup.Provider access){
            var tag=new CompoundTag();
            tag.putBoolean("Powered",powered);tag.putInt("Tint",tint);
            tag.putLong("AudioPowerOn",audioPowerOn);
            tag.putByteArray("Monitor",monitorFrame);
            tag.put("PassiveDesktop",level instanceof ServerLevel?displayState():passive);
            return tag;
        }

        @Override public void handleUpdateTag(CompoundTag tag,HolderLookup.Provider access){
            powered=tag.getBoolean("Powered");tint=tag.getInt("Tint");
            audioPowerOn=tag.contains("AudioPowerOn")?tag.getLong("AudioPowerOn"):-1;
            monitorFrame=tag.getByteArray("Monitor");passive=tag.getCompound("PassiveDesktop");
        }

        @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket(){
            return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
        }

        @Override public void onDataPacket(net.minecraft.network.Connection connection,
                net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket packet,HolderLookup.Provider access){
            handleUpdateTag(packet.getTag(),access);
        }

        private final CompoundTag journal=new CompoundTag();
        private int waitSeconds=60, acceptSeconds=30, breakSeconds;
        private int[] zone=DEFAULT_ZONE.clone();
        private String name="",code="",pinned="",publicNotes="";
        private long readyAt,expiresAt,calibrationAt,seed,repairedRaid=-1,brokenRaid=-1;
        private boolean calibrated,arrived;

        Unit(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);}

        private ServerLevel world(){return (ServerLevel)getLevel();}
        long now(){return world().getServer().overworld().getGameTime();}
        private RaidState raid(){return RaidState.get(world().getServer());}

        boolean broken(){
            var raid=raid();
            return breakSeconds>0&&raid.deadline>0&&repairedRaid!=raid.serial&&now()-raid.started>=breakSeconds*20L;
        }

        private void record(String event,String detail){
            VantWorkspace.log(journal,now(),"veot_"+event,detail);
            setChanged();
        }

        private void clearRoute(){
            code="";readyAt=0;expiresAt=0;calibrationAt=0;arrived=false;calibrated=false;
            setChanged();
        }

        void advance(){
            if(getLevel()==null)return;
            long time=now();
            if(broken()){
                long serial=raid().serial;
                if(brokenRaid!=serial){
                    brokenRaid=serial;
                    clearRoute();
                    record("broken","");
                }
                return;
            }
            if(brokenRaid!=-1){
                brokenRaid=-1;
                record("repair","");
            }
            if(calibrationAt>0&&time>=calibrationAt){
                calibrationAt=0;
                calibrated=true;
                record("calibration",code);
            }
            if(expiresAt>0&&time>=expiresAt){
                record("expired",code);
                clearRoute();
            }else if(readyAt>0&&time>=readyAt&&!arrived){
                arrived=true;
                world().playSound(null,worldPosition,SoundEvents.NOTE_BLOCK_BELL.value(),SoundSource.BLOCKS,1f,.8f);
                record("arrived",code);
            }
        }

        private AABB area(){
            BlockPos a=worldPosition.offset(zone[0],zone[1],zone[2]),b=worldPosition.offset(zone[3],zone[4],zone[5]);
            return new AABB(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ()),
                    Math.max(a.getX(),b.getX())+1,Math.max(a.getY(),b.getY())+1,Math.max(a.getZ(),b.getZ())+1);
        }

        String setCode(String proposed,ServerPlayer player){
            if(readyAt>0)return "veot_busy";
            proposed=proposed.strip().toUpperCase(Locale.ROOT);
            if(code.equals(proposed))return "";
            if(!proposed.isEmpty()&&!proposed.matches("UESC-[A-Z0-9]{3}-[A-Z0-9]{3}"))return "veot_bad_code";
            clearRoute();
            if(!proposed.isEmpty()&&!Vant.hasTerminalCode(player.server,proposed))return "veot_bad_code";
            code=proposed;
            seed=player.getRandom().nextLong();
            record("code",code);
            return "veot_code_set";
        }

        String tune(int[] values){
            if(code.isEmpty())return "veot_need_code";
            if(readyAt>0||calibrationAt>0||calibrated)return "veot_busy";
            if(!UesSignal.matches(seed,values))return "veot_retry";
            calibrationAt=now()+UesSignal.HOLD_TICKS;
            setChanged();
            return "";
        }

        String call(){
            if(readyAt>0)return "veot_busy";
            if(code.isEmpty()||!calibrated)return "veot_need_calibration";
            if(!Vant.hasTerminalCode(world().getServer(),code))return "veot_bad_code";
            readyAt=now()+waitSeconds*20L;
            expiresAt=readyAt+acceptSeconds*20L;
            arrived=false;
            record("called",code);
            return "veot_called";
        }

        String transfer(ServerPlayer caller){
            if(!arrived||expiresAt<=now())return "veot_wait";
            if(!area().contains(caller.position()))return "veot_stand_in_zone";
            var target=Vant.destination(caller.server,code);
            if(target==null){clearRoute();return "veot_bad_code";}
            var riders=world().players().stream().filter(p->p.isAlive()&&!p.isSpectator()&&area().contains(p.position())).toList();
            var places=findArrivals(target,riders.size());
            if(places.size()<riders.size())return "veot_no_arrival";
            int moved=0;
            for(int i=0;i<riders.size();i++){
                var rider=riders.get(i);
                var pos=places.get(i);
                if(rider.teleportTo(target.level(),pos.getX()+.5,pos.getY(),pos.getZ()+.5,Set.of(),rider.getYRot(),rider.getXRot())){
                    moved++;
                    HudNotices.send(rider,UiText.component("vant.veot_transferred"));
                }
            }
            if(moved>0){
                record("transfer",code+" / "+moved);
                clearRoute();
            }
            return moved>0?"veot_transferred":"veot_no_arrival";
        }

        private static List<BlockPos> findArrivals(Vant.Destination target,int count){
            var level=target.level();
            var places=new ArrayList<BlockPos>();
            BlockPos center=target.pos();
            int[] heights={0,1,-1,2,-2,3};
            for(int radius=1;radius<=6&&places.size()<count;radius++){
                for(int height:heights)for(int z=-radius;z<=radius;z++)for(int x=-radius;x<=radius;x++){
                    if(Math.max(Math.abs(x),Math.abs(z))!=radius)continue;
                    var p=center.offset(x,height,z);
                    if(!level.hasChunkAt(p)||!level.getWorldBorder().isWithinBounds(p))continue;
                    var below=p.below();
                    if(!level.getBlockState(below).isFaceSturdy(level,below,Direction.UP)||
                            !level.getFluidState(p).isEmpty()||!level.getFluidState(p.above()).isEmpty())continue;
                    double px=p.getX()+.5, py=p.getY(), pz=p.getZ()+.5;
                    if(!level.noCollision(new AABB(px-.31,py,pz-.31,px+.31,py+1.85,pz+.31)))continue;
                    places.add(p);
                    if(places.size()>=count)return places;
                }
            }
            return places;
        }

        String settings(CompoundTag request){
            int[] nextZone=request.getIntArray("Zone");
            if(nextZone.length!=6)return "veot_bad_settings";
            for(int coordinate:nextZone)if(Math.abs((long)coordinate)>MAX_ZONE_OFFSET)return "veot_bad_settings";
            String nextName=request.getString("Name").strip();
            if(nextName.length()>40||nextName.chars().anyMatch(Character::isISOControl))return "veot_bad_settings";
            int wait=request.getInt("Wait"),accept=request.getInt("Accept"),failure=request.getInt("Failure");
            if(wait<1||wait>3600||accept<1||accept>600||failure<0||failure>14400)return "veot_bad_settings";
            zone=nextZone.clone();name=nextName;waitSeconds=wait;acceptSeconds=accept;breakSeconds=failure;
            record("settings",name);
            return "desktop_saved";
        }

        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.saveAdditional(tag,access);
            tag.putBoolean("Powered",powered);tag.putInt("Tint",tint);tag.putLong("IdleUntil",idleUntil);
            tag.put("WindowLayout",layout.copy());
            tag.putInt("Wait",waitSeconds);tag.putInt("Accept",acceptSeconds);tag.putInt("Failure",breakSeconds);
            tag.putIntArray("Zone",zone);
            tag.putString("Name",name);tag.putString("Code",code);
            tag.putString("Pinned",pinned);tag.putString("Public",publicNotes);
            tag.putLong("Ready",readyAt);tag.putLong("Expires",expiresAt);
            tag.putLong("Calibration",calibrationAt);tag.putLong("Seed",seed);
            tag.putLong("Repaired",repairedRaid);tag.putLong("BrokenRaid",brokenRaid);
            tag.putBoolean("Calibrated",calibrated);tag.putBoolean("Arrived",arrived);
            tag.put("Log",journal.copy());
        }

        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.loadAdditional(tag,access);
            powered=!tag.contains("Powered")||tag.getBoolean("Powered");
            tint=tag.contains("Tint")?tag.getInt("Tint"):0xffffff;
            idleUntil=tag.getLong("IdleUntil");layout=tag.getCompound("WindowLayout");
            waitSeconds=tag.contains("Wait")?Math.clamp(tag.getInt("Wait"),1,3600):60;
            acceptSeconds=tag.contains("Accept")?Math.clamp(tag.getInt("Accept"),1,600):30;
            breakSeconds=Math.clamp(tag.getInt("Failure"),0,14400);
            int[] saved=tag.getIntArray("Zone");
            zone=saved.length==6?saved:DEFAULT_ZONE.clone();
            for(int i=0;i<zone.length;i++)zone[i]=Math.clamp(zone[i],-MAX_ZONE_OFFSET,MAX_ZONE_OFFSET);
            name=tag.getString("Name");code=tag.getString("Code");
            pinned=tag.getString("Pinned");publicNotes=tag.getString("Public");
            readyAt=tag.getLong("Ready");expiresAt=tag.getLong("Expires");
            calibrationAt=tag.getLong("Calibration");seed=tag.getLong("Seed");
            repairedRaid=tag.contains("Repaired")?tag.getLong("Repaired"):-1;
            brokenRaid=tag.contains("BrokenRaid")?tag.getLong("BrokenRaid"):-1;
            calibrated=tag.getBoolean("Calibrated");arrived=tag.getBoolean("Arrived");
            journal.merge(tag.getCompound("Log"));
        }
    }

    private static boolean canUse(ServerPlayer player,Unit unit){
        return unit.powered&&!unit.isRemoved()&&unit.getLevel()==player.serverLevel()&&player.isAlive()&&!player.isSpectator()
                &&!Knockout.down(player)&&unit.getBlockPos().closerToCenterThan(player.position(),VIEW_DISTANCE);
    }

    private static void open(ServerPlayer player,Unit unit){
        if(!canUse(player,unit)||unit.operator!=null){TerminalKeyboard.stop(player,unit);return;}
        logout(player);
        unit.operator=player.getUUID();
        unit.touch();
        unit.advance();
        var viewer=new Viewer(player.getRandom().nextLong(),unit);
        viewers(player).put(player.getUUID(),viewer);
        player.closeContainer();
        send(player,viewer,true,"");
    }

    static void logout(ServerPlayer player){
        var viewer=viewers(player).remove(player.getUUID());
        if(viewer!=null&&player.getUUID().equals(viewer.unit().operator)){
            var unit=viewer.unit();
            TerminalKeyboard.stop(player,unit);
            unit.operator=null;
            unit.monitorFrame=new byte[0];
            unit.refresh();
        }
    }

    private static void send(ServerPlayer player,Viewer viewer,boolean opening,String status){
        var response=new CompoundTag();
        var unit=viewer.unit();
        long now=unit.now();
        response.putBoolean("Veot",true);response.putBoolean("Open",opening);
        response.putLong("TerminalPos",unit.getBlockPos().asLong());
        response.put("WindowLayout",unit.layout.copy());
        response.putString("DesktopId",Vant.desktopId(unit.world(),unit.getBlockPos(),"ve"));
        response.putLong("Token",viewer.token());response.putString("Status",status);
        response.putString("Name",unit.name);response.putString("Code",unit.code);
        response.putBoolean("Broken",unit.broken());response.putBoolean("Calibrated",unit.calibrated);
        response.putLong("Calibration",Math.max(0,unit.calibrationAt-now));
        response.putIntArray("Signal",unit.code.isEmpty()?new int[0]:UesSignal.target(unit.seed));
        response.putBoolean("Called",unit.readyAt>0);response.putBoolean("Arrived",unit.arrived);
        response.putLong("WaitTicks",Math.max(0,unit.readyAt-now));
        response.putLong("AcceptTicks",unit.arrived?Math.max(0,unit.expiresAt-now):0);
        response.putString("Pinned",unit.pinned);response.putString("Public",unit.publicNotes);
        response.putBoolean("Creative",player.isCreative());
        if(player.isCreative()){
            response.putInt("Wait",unit.waitSeconds);response.putInt("Accept",unit.acceptSeconds);
            response.putInt("Failure",unit.breakSeconds);response.putIntArray("Zone",unit.zone);
            var position=player.blockPosition().subtract(unit.getBlockPos());
            response.putIntArray("Here",new int[]{position.getX(),position.getY(),position.getZ()});
            response.put("Codes",Vant.knownCodes(player.server));
            response.put("Log",unit.journal.getList("Journal",Tag.TAG_COMPOUND).copy());
            response.putLong("Now",now);
        }
        PacketDistributor.sendToPlayer(player,new Vant.View(response));
    }

    static boolean receive(ServerPlayer player,CompoundTag request){
        var viewer=viewers(player).get(player.getUUID());
        if(viewer==null||viewer.token()!=request.getLong("Token"))return false;
        String action=request.getString("Action");
        Unit unit=viewer.unit();
        if(action.equals("close")||action.equals("windows")){
            if(canUse(player,unit)&&request.contains("WindowLayout",Tag.TAG_COMPOUND)){
                var layout=VbotDesktopState.validate(request.getCompound("WindowLayout"),new CompoundTag(),true);
                if(!layout.equals(unit.layout)){unit.layout=layout;unit.refresh();}
            }
            if(action.equals("close"))logout(player);
            return true;
        }
        if(!canUse(player,unit)){
            close(player,viewer);
            return true;
        }
        if(action.equals("monitor")){
            byte[] frame=request.getByteArray("Frame");
            if(VbotMonitorFrame.valid(frame)&&unit.now()>=unit.nextFrame){
                unit.monitorFrame=frame;unit.nextFrame=unit.now()+8;unit.refresh();
            }
            return true;
        }
        if(!action.equals("sync"))unit.touch();
        if(action.equals("key_tap")){
            if(TerminalKeyboard.press(player,unit))
                VbotSounds.play(player.serverLevel(),unit.getBlockPos(),VbotSounds.CLICK.get(),VbotSounds.CLICK_VOLUME);
            return true;
        }
        if(action.equals("activity"))return true;
        unit.advance();
        if(!action.equals("sync"))unit.refresh();
        boolean transport=Set.of("veot_code","veot_tune","veot_call","veot_transfer").contains(action);
        String status="";
        if(transport&&unit.broken())status="veot_broken";
        else switch(action){
            case "veot_code"->status=unit.setCode(request.getString("Code"),player);
            case "veot_tune"->status=unit.tune(request.getIntArray("Values"));
            case "veot_call"->status=unit.call();
            case "veot_transfer"->status=unit.transfer(player);
            case "veot_public","veot_pinned"->{
                String notes=request.getString("Text");
                if(notes.length()>4000)status="desktop_full";
                else if(action.equals("veot_pinned")&&!player.isCreative())status="veot_creative";
                else{
                    if(action.equals("veot_pinned"))unit.pinned=notes;else unit.publicNotes=notes;
                    unit.record("notes","");
                    status="desktop_saved";
                }
            }
            case "veot_config"->status=player.isCreative()?unit.settings(request):"veot_creative";
            case "veot_repair"->{
                if(player.isCreative()){
                    unit.repairedRaid=unit.raid().serial;
                    unit.brokenRaid=-1;
                    unit.record("repair","");
                    status="veot_repaired";
                }else status="veot_creative";
            }
            case "sync"->{}
            default->status="veot_busy";
        }
        if(action.equals("veot_transfer")&&status.equals("veot_transferred")){
            for(var entry:Map.copyOf(viewers(player)).entrySet()){
                if(entry.getValue().unit()!=unit)continue;
                var observer=player.server.getPlayerList().getPlayer(entry.getKey());
                if(observer==null){viewers(player).remove(entry.getKey());continue;}
                if(canUse(observer,unit))send(observer,entry.getValue(),false,status);
                else close(observer,entry.getValue());
            }
        }else if(canUse(player,unit))send(player,viewer,false,status);
        else close(player,viewer);
        return true;
    }

    private static void close(ServerPlayer player,Viewer viewer){
        var response=new CompoundTag();
        response.putLong("Token",viewer.token());response.putBoolean("Close",true);
        PacketDistributor.sendToPlayer(player,new Vant.View(response));
        logout(player);
    }

    static void commands(RegisterCommandsEvent event){
        event.getDispatcher().register(Commands.literal("raidveot").requires(source->source.hasPermission(2))
                .then(Commands.literal("give").executes(context->{
                    var player=context.getSource().getPlayerOrException();
                    player.getInventory().placeItemBackInInventory(new net.minecraft.world.item.ItemStack(ITEM.get()));
                    return 1;
                })));
    }
}
