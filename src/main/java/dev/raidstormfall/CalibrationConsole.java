package dev.raidstormfall;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.DeferredRegister;

final class CalibrationConsole extends Block implements EntityBlock {
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(RaidStormfall.ID);
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(RaidStormfall.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,RaidStormfall.ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<CalibrationConsole> BLOCK=
            BLOCKS.register("calibration_console",CalibrationConsole::new);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>,BlockEntityType<Unit>> ENTITY=
            ENTITIES.register("calibration_console",()->BlockEntityType.Builder.of(Unit::new,BLOCK.get()).build(null));

    static void register(IEventBus bus){
        BLOCKS.register(bus);
        ITEMS.registerSimpleBlockItem(BLOCK);
        ITEMS.register(bus);
        ENTITIES.register(bus);
    }

    static final String APP="calibration_app", MODULE_PREFIX="calibration_module_";
    static boolean window(String id){return id.equals(APP)||id.startsWith(MODULE_PREFIX)&&id.substring(MODULE_PREFIX.length()).matches("-?[0-9]{1,19}");}
    static String moduleApp(long pos){return MODULE_PREFIX+pos;}

    private CalibrationConsole(){
        super(BlockBehaviour.Properties.of().strength(3,8).sound(SoundType.METAL).noOcclusion());
        registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH)
                .setValue(BlockStateProperties.POWERED,true).setValue(MachineFinishes.SKIN,0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
        builder.add(BlockStateProperties.HORIZONTAL_FACING,BlockStateProperties.POWERED,MachineFinishes.SKIN);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context){
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,context.getHorizontalDirection().getOpposite());
    }

    @Override protected RenderShape getRenderShape(BlockState state){return RenderShape.MODEL;}

    @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
        return switch(state.getValue(BlockStateProperties.HORIZONTAL_FACING)){
            case NORTH->Shapes.or(box(0,4,7.94,16,16,16),box(0,0,9.94,16,4,16),box(5,0,5,13,4.2,8.5));
            case EAST->Shapes.or(box(0,4,0,8.06,16,16),box(0,0,0,6.06,4,16),box(7.5,0,5,11,4.2,13));
            case SOUTH->Shapes.or(box(0,4,0,16,16,8.06),box(0,0,0,16,4,6.06),box(3,0,7.5,11,4.2,11));
            default->Shapes.or(box(7.94,4,0,16,16,16),box(9.94,0,0,16,4,16),box(5,0,3,8.5,4.2,11));
        };
    }

    static Vec3 contact(int port){return new Vec3(-.005,(1.5+2*(port/2))/16,(11.5+3*(port%2))/16);}

    static int contactAt(BlockState state,BlockHitResult hit){
        var local=EnergyStorage.local(state,hit);
        if(Math.abs(local.x)>.15)return -1;
        for(int i=0;i<4;i++){
            var point=contact(i).scale(16);
            if(Math.abs(local.y-point.y)<=.55&&Math.abs(local.z-point.z)<=.55)return i;
        }
        return -1;
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                         Player player,InteractionHand hand,BlockHitResult hit){
        if(stack.getItem() instanceof DyeItem dye){
            if(player instanceof ServerPlayer server){
                int skin=MachineFinishes.Palette.CALIBRATION_CONSOLE.index(dye.getDyeColor());
                if(skin!=state.getValue(MachineFinishes.SKIN)){
                    level.setBlockAndUpdate(pos,state.setValue(MachineFinishes.SKIN,skin));
                    if(!server.isCreative())stack.shrink(1);
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if(stack.isEmpty()&&useWithoutItem(state,level,pos,player,hit).consumesAction())return ItemInteractionResult.sidedSuccess(level.isClientSide);
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player user,BlockHitResult hit){
        var point=EnergyStorage.local(state,hit);
        boolean power=point.x>=.9&&point.x<=3.1&&point.y>=.9&&point.y<=3.1&&point.z>9.7&&point.z<10.1;
        boolean keyboard=point.x>=4.9&&point.x<=13.1&&point.y<=4.3&&point.z>=4.9&&point.z<=8.55;
        if(!power&&!keyboard)return InteractionResult.PASS;
        if(user instanceof ServerPlayer player&&level.getBlockEntity(pos) instanceof Unit unit){
            if(power){
                if(unit.session!=null&&!unit.session.player.equals(player.getUUID())){
                    EnergyStorage.hint(player,"calibration.busy");
                    return InteractionResult.CONSUME;
                }
                boolean powerOn=!unit.powered();
                level.setBlockAndUpdate(pos,state.setValue(BlockStateProperties.POWERED,powerOn));
                unit.bootedAt=powerOn?level.getGameTime():-1;
                unit.setChanged();
                unit.close((ServerLevel)level);
                unit.refreshMonitor();
                VbotSounds.play(player.serverLevel(),pos,VbotSounds.CLICK.get(),VbotSounds.CLICK_VOLUME);
            }else if(!unit.powered())EnergyStorage.hint(player,"calibration.off");
            else if(unit.session!=null||!TerminalKeyboard.begin(player,unit,()->unit.open(player)))
                EnergyStorage.hint(player,"calibration.busy");
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moving){
        if(!next.is(this)&&level instanceof ServerLevel server){
            if(level.getBlockEntity(pos) instanceof Unit unit)unit.close(server);
            EnergyWires.get(server).removeBlock(server,pos);
        }
        super.onRemove(state,level,pos,next,moving);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Unit(pos,state);}

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type){
        if(type!=ENTITY.get())return null;
        if(level.isClientSide)return (world,pos,block,entity)->VbotFanAudio.tick((Unit)entity);
        return (world,pos,block,entity)->((Unit)entity).tick((ServerLevel)world);
    }

    static void receive(ServerPlayer player,CompoundTag data){
        var pos=BlockPos.of(data.getLong("Console"));
        var level=player.serverLevel();
        if(!pos.closerToCenterThan(player.position(),5)||!level.hasChunkAt(pos))return;
        if(level.getBlockEntity(pos) instanceof Unit console)console.answer(player,data);
    }

    private static final class Session {
        final UUID player;
        final long token;
        long last,monitor;
        BlockPos target;
        BlockEntity selected;
        final Map<BlockPos,BlockEntity> inspected=new HashMap<>();
        String page="home";
        Session(ServerPlayer player,long now){
            this.player=player.getUUID();
            token=player.getRandom().nextLong();
            last=now;
        }
    }

    static final class Unit extends BlockEntity implements VantMonitor {
        private Session session;
        private byte[] frame=new byte[0];
        private long bootedAt=-1;
        private ListTag desktopModules=new ListTag();
        private CompoundTag icons=new CompoundTag();
        private CompoundTag windowLayout=new CompoundTag();

        Unit(BlockPos pos,BlockState state){super(ENTITY.get(),pos,state);}

        @Override public boolean powered(){return getBlockState().getValue(BlockStateProperties.POWERED);}
        @Override public long audioPowerOn(){return bootedAt;}
        @Override public int tint(){return 0xffffff;}
        @Override public byte[] frame(){return frame;}
        @Override public CompoundTag standby(){
            var out=new CompoundTag();
            out.putBoolean("Calibration",true);
            out.putString("Page","standby");
            var modules=desktopModules.copy();
            if(windowLayout.contains("CalibrationModule",net.minecraft.nbt.Tag.TAG_LONG)){
                long target=windowLayout.getLong("CalibrationModule");
                for(var raw:modules){
                    var row=(CompoundTag)raw;
                    if(row.getLong("Pos")==target){
                        out.put("ModuleInfo",row.copy());
                        break;
                    }
                }
            }
            out.put("Modules",modules);
            out.put("Layout",icons.copy());
            out.put("WindowLayout",windowLayout.copy());
            return out;
        }

        void open(ServerPlayer player){
            if(Knockout.down(player))return;
            if(session!=null&&!session.player.equals(player.getUUID())){
                EnergyStorage.hint(player,"calibration.busy");
                return;
            }
            session=new Session(player,player.serverLevel().getGameTime());
            if(windowLayout.contains("CalibrationModule",net.minecraft.nbt.Tag.TAG_LONG)){
                var pos=BlockPos.of(windowLayout.getLong("CalibrationModule"));
                var module=CalibrationEffects.find(CalibrationEffects.modules(player.serverLevel(),worldPosition),pos);
                if(module!=null){
                    session.target=pos;
                    session.selected=module.entity();
                    session.page="detail";
                }
            }
            send(player,true,"");
        }

        private boolean valid(ServerPlayer player){
            return session!=null&&session.player.equals(player.getUUID())&&player.serverLevel()==level&&player.isAlive()
                    &&!Knockout.down(player)&&powered()&&worldPosition.closerToCenterThan(player.position(),5);
        }

        void tick(ServerLevel server){
            if(session!=null){
                var player=server.getServer().getPlayerList().getPlayer(session.player);
                if(player==null||!valid(player)||server.getGameTime()-session.last>100)close(server);
            }
            if(powered()&&(server.getGameTime()+worldPosition.asLong())%20==0){
                var modules=new ListTag();
                for(var module:CalibrationEffects.modules(server,worldPosition))modules.add(module.row(false));
                if(!modules.equals(desktopModules)){desktopModules=modules;refreshMonitor();}
            }
        }

        private void refreshMonitor(){
            if(level!=null){
                var state=getBlockState();
                level.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
            }
        }

        void close(ServerLevel server){
            if(session==null)return;
            var player=server.getServer().getPlayerList().getPlayer(session.player);
            if(player!=null){
                TerminalKeyboard.stop(player,this);
                var data=new CompoundTag();
                data.putLong("Token",session.token);
                data.putBoolean("Close",true);
                PacketDistributor.sendToPlayer(player,new Vant.View(data));
            }
            session=null;
            frame=new byte[0];
            refreshMonitor();
        }

        private boolean match(CalibrationEffects.Module module){
            return module!=null&&module.entity()==session.selected;
        }

        private void answer(ServerPlayer player,CompoundTag data){
            if(!valid(player)||session.token!=data.getLong("Token"))return;
            var server=player.serverLevel();
            long now=server.getGameTime();
            session.last=now;
            String action=data.getString("Action");
            if(action.equals("windows")||action.equals("close")){
                if(data.contains("WindowLayout")){
                    var layout=VbotDesktopState.validate(data.getCompound("WindowLayout"),CalibrationConsole::window);
                    if(session.target!=null)layout.putLong("CalibrationModule",session.target.asLong());
                    else if(windowLayout.contains("CalibrationModule",net.minecraft.nbt.Tag.TAG_LONG))
                        layout.putLong("CalibrationModule",windowLayout.getLong("CalibrationModule"));
                    if(!layout.equals(windowLayout)){windowLayout=layout;setChanged();refreshMonitor();}
                }
                if(action.equals("close"))close(server);
                return;
            }
            if(action.equals("layout")){
                var id=data.getString("Icon");
                int[] point=data.getIntArray("Position");
                if(id.startsWith("app-")&&window(id.substring(4))&&point.length==2&&(icons.size()<128||icons.contains(id))){
                    icons.putIntArray(id,new int[]{Math.clamp(point[0],4,599),Math.clamp(point[1],22,383)});
                    setChanged();
                    refreshMonitor();
                }
                return;
            }
            if(action.equals("monitor")){
                byte[] next=data.getByteArray("Frame");
                if(now>=session.monitor&&VbotMonitorFrame.valid(next)){
                    session.monitor=now+8;
                    frame=next;
                    refreshMonitor();
                }
                return;
            }
            if(action.equals("key_tap")){
                if(TerminalKeyboard.press(player,this))
                    VbotSounds.play(server,worldPosition,VbotSounds.CLICK.get(),VbotSounds.CLICK_VOLUME);
                return;
            }
            if(action.equals("activity"))return;
            var modules=CalibrationEffects.modules(server,worldPosition);
            var active=CalibrationEffects.find(modules,session.target);
            String status="";
            switch(action){
                case "inspect"->{
                    var found=CalibrationEffects.find(modules,BlockPos.of(data.getLong("Module")));
                    if(found==null)status="disconnected";
                    else{
                        session.target=found.entity().getBlockPos();
                        session.selected=found.entity();
                        session.inspected.put(session.target,found.entity());
                        session.page="detail";
                    }
                }
                case "begin"->{
                    if(!match(active))status=session.target==null?"choose":"disconnected";
                    else if(active.calibrated())status="already";
                    else if(!active.online())status=active.status();
                    else session.page="game";
                }
                case "submit"->{
                    if(!session.page.equals("game"))return;
                    if(!match(active))status="disconnected";
                    else if(active.calibrated())status="already";
                    else if(!active.online())status=active.status();
                    else if(data.getInt("X")!=active.x()||data.getInt("Y")!=active.y())status="wrong";
                    else{
                        CalibrationEffects.calibrate(active.entity());
                        status="success";
                    }
                    if(!status.equals("wrong"))session.page="detail";
                }
                case "home"->session.page="home";
                case "sync"->{}
                default->{return;}
            }
            send(player,false,status);
        }

        private void send(ServerPlayer player,boolean opening,String status){
            var data=new CompoundTag();
            data.putBoolean("Calibration",true);
            data.putBoolean("Open",opening);
            data.putLong("TerminalPos",worldPosition.asLong());
            data.putLong("Token",session.token);
            data.putString("Page",session.page);
            data.putString("DesktopId",Vant.desktopId(player.serverLevel(),worldPosition,"calibration"));
            data.put("Layout",icons.copy());
            if(opening)data.put("WindowLayout",windowLayout.copy());
            if(!status.isEmpty())data.putString("Status",status);
            List<CalibrationEffects.Module> modules=CalibrationEffects.modules(player.serverLevel(),worldPosition);
            var rows=new ListTag();
            for(var module:modules){
                var position=module.entity().getBlockPos();
                boolean visible=!session.page.equals("game")&&session.inspected.get(position)==module.entity();
                var row=module.row(visible);
                row.putBoolean("Coordinate",visible);
                rows.add(row);
            }
            data.put("Modules",rows);
            var current=CalibrationEffects.find(modules,session.target);
            if(match(current))data.put("ModuleInfo",current.row(session.page.equals("detail")));
            else if(session.target!=null){
                var row=new CompoundTag();
                row.putString("Status","disconnected");
                data.put("ModuleInfo",row);
            }
            PacketDistributor.sendToPlayer(player,new Vant.View(data));
        }

        @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.saveAdditional(tag,access);
            tag.put("Icons",icons.copy());
            tag.put("WindowLayout",windowLayout.copy());
        }

        @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider access){
            super.loadAdditional(tag,access);
            icons=tag.getCompound("Icons");
            windowLayout=tag.getCompound("WindowLayout");
        }

        @Override public CompoundTag getUpdateTag(HolderLookup.Provider access){
            var tag=super.getUpdateTag(access);
            tag.putLong("BootedAt",bootedAt);
            tag.put("Icons",icons.copy());
            tag.put("WindowLayout",windowLayout.copy());
            tag.put("Modules",desktopModules.copy());
            if(frame.length>0)tag.putByteArray("Frame",frame);
            return tag;
        }
        @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
        @Override public void handleUpdateTag(CompoundTag tag,HolderLookup.Provider access){
            super.handleUpdateTag(tag,access);
            frame=tag.getByteArray("Frame");
            desktopModules=tag.getList("Modules",net.minecraft.nbt.Tag.TAG_COMPOUND);
            bootedAt=tag.getLong("BootedAt");
        }
        @Override public void onDataPacket(net.minecraft.network.Connection connection,ClientboundBlockEntityDataPacket packet,HolderLookup.Provider access){
            handleUpdateTag(packet.getTag(),access);
        }
    }
}
